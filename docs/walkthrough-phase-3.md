# Phase 3 Walkthrough – Backend, JWT Auth & MySQL 8.4.9 Persistence

## 1. Request & Security Flow
1. **Registration (`POST /api/v1/auth/register`) & Login (`POST /api/v1/auth/login`):**
   - `AuthController` validates incoming JSON using Bean Validation (`@Valid`, `@Email`, `@Size`). Invalid payloads trigger `GlobalExceptionHandler` (`@RestControllerAdvice`), returning a standardized `ApiError` (`{ timestamp, status, code, message, details }`) with HTTP `400 VALIDATION_ERROR`.
   - `AuthService.register()` normalizes email to lowercase, rejects duplicates with `409 EMAIL_ALREADY_EXISTS`, hashes the password with `BCryptPasswordEncoder`, saves the `User` in MySQL `users`, and returns a signed HS256 JWT (`JwtService`).
   - `AuthService.login()` delegates credential verification to Spring Security's `AuthenticationManager` + `CustomUserDetailsService`. Wrong passwords return `401 INVALID_CREDENTIALS`.
2. **Protected Requests (`GET /api/v1/auth/me`, `/api/v1/datasets/**`, `/api/v1/analyses/**`, `/api/v1/reports/**`):**
   - `JwtAuthenticationFilter` reads `Authorization: Bearer <token>`, verifies signature & expiration via `JwtService`, loads the user from `UserRepository`, and populates `SecurityContextHolder`.
   - Missing or invalid tokens hit `SecurityConfig`'s custom `AuthenticationEntryPoint`, returning `401 UNAUTHORIZED` JSON.
   - `DatasetService` and `ReportController` always filter by `(id, currentUserId)` (`findByIdAndUserId(...)`) and return **`404 NOT_FOUND`** if a resource belongs to another user, preventing dataset ID enumeration.

## 2. Key Technical Decisions Explained
- **JDK `26.0.2` Runtime + Java 21 Compilation Target:** `backend/pom.xml` sets `<java.version>21</java.version>` (`--release 21`) so compiled bytecode targets Java 21 LTS portability while building and running on the installed JDK `26.0.2`.
- **Separated Least-Privilege MySQL Users (`127.0.0.1`):**
  - `insightflow_migrator`@`127.0.0.1` runs Flyway migrations (`CREATE, ALTER, INDEX, REFERENCES, SELECT, INSERT, UPDATE, DELETE` — no `DROP`, and `spring.flyway.clean-disabled=true`).
  - `insightflow_app`@`127.0.0.1` executes runtime JPA queries (`SELECT, INSERT, UPDATE, DELETE` only).
- **JPA Associations Matching `V1__baseline.sql`:** Child entities hold `@ManyToOne(fetch = FetchType.LAZY)` references without cross-parent `CascadeType.REMOVE`, preserving MySQL's `ON DELETE SET NULL` rule on `reports.analysis_id` while cascading `Dataset` deletions cleanly without deleting `User`.
- **UUID (`CHAR(36)`) & `JSON` Column Mapping:** `Dataset.id` uses `@JdbcTypeCode(SqlTypes.CHAR)` so Hibernate 7 validates against `CHAR(36)` (instead of `BINARY(16)`), and JSON columns use `@JdbcTypeCode(SqlTypes.JSON)`.

## 3. How to Run and Debug
- **Expected working directory:** `<project-root>/backend`
- **Start backend against MySQL `8.4.9`:** Ensure Windows service `MySQL84` is running (`net start MySQL84`) and run:
  ```powershell
  cd backend
  .\mvnw.cmd spring-boot:run
  ```
  (`application.yml` automatically loads `../.env` with `SPRING_PROFILES_ACTIVE=mysql`.)
- **Run fast offline H2 test suite:** `.\mvnw.cmd test`
- **Run live MySQL integration test:** `.\mvnw.cmd test -Dtest=LiveMySqlIT`
- **Inspect API Docs:** Open `http://localhost:8080/swagger-ui/index.html`

## 4. Five Interview Questions & Short Answers (Phase 3)

1. **Why did you separate `insightflow_app` and `insightflow_migrator` MySQL accounts instead of using `root`?**
   - *Answer:* Following least privilege, the running web app only needs `SELECT, INSERT, UPDATE, DELETE` (`insightflow_app`). Separating `insightflow_migrator` for Flyway startup migrations guarantees that even an application compromise cannot alter or drop database tables, and `root` is never used by application code.

2. **Why return `404 Not Found` instead of `403 Forbidden` when User B requests User A's dataset ID?**
   - *Answer:* Returning `403` confirms that the dataset UUID exists, leaking resource existence to an attacker. Querying `findByIdAndUserId(id, currentUserId)` and returning `404` hides whether an ID exists at all.

3. **How do your JPA mappings respect `reports.analysis_id` having `ON DELETE SET NULL`?**
   - *Answer:* Instead of putting `CascadeType.REMOVE` on `Analysis -> Report` (which would delete reports when an analysis is removed), we use unidirectional `@ManyToOne(LAZY)` on `Report` with `analysis` nullable and let MySQL's foreign-key `ON DELETE SET NULL` constraint null out `analysis_id` while preserving the `Report` row.

4. **Why did `Dataset.id` need `@JdbcTypeCode(SqlTypes.CHAR)` in Hibernate 7?**
   - *Answer:* Hibernate 7 maps `java.util.UUID` to `BINARY(16)` on MySQL by default. Because `V1__baseline.sql` defines `datasets.id` as `CHAR(36)` for human-readable UUIDs, `@JdbcTypeCode(SqlTypes.CHAR)` aligns JPA validation (`ddl-auto: validate`) with MySQL `8.4.9`.

5. **How does Spring Boot pick up `<project-root>/.env` without extra third-party dotenv libraries?**
   - *Answer:* `application.yml` uses Spring Boot's built-in `spring.config.import: optional:file:.env[.properties],optional:file:../.env[.properties]`. When running from `insightflow/backend/`, `../.env` resolves directly to `<project-root>/.env` and binds `MYSQL_*`, `FLYWAY_*`, and `JWT_*` environment properties.
