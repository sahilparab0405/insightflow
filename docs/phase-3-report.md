# InsightFlow – Phase 3 Report: Backend & Database Core

**Phase:** 3 (Backend & Database Core)  
**Date:** 2026-12-16  
**Workspace:** `<project-root>` (`insightflow/`)

---

## 1. Functionality Completed
- **Configuration & `.env` Resolution:**
  - Updated `.env.example` with `FLYWAY_DB_USER` / `FLYWAY_DB_PASSWORD` and created git-ignored `.env` with CSPRNG `JWT_SECRET` and `INTERNAL_API_KEY` (paired locally with the user's `insightflow_app` and `insightflow_migrator` passwords).
  - Updated `application.yml` with `spring.config.import: optional:file:.env[.properties],optional:file:../.env[.properties]`, `spring.flyway.clean-disabled: true`, `spring.flyway.user/password` separation, and `insightflow.jwt.*` configuration.
- **Error Envelope & OpenAPI Documentation:**
  - Implemented `ApiError`, `ApiException`, and `GlobalExceptionHandler` (`@RestControllerAdvice`) returning `{ timestamp, status, code, message, details[] }` across `400`, `401`, `403`, `404`, `409`, `413`, and `500` (zero stack traces exposed).
  - Configured `OpenApiConfig` (`springdoc 3.3.0`) with Bearer JWT `SecurityScheme` (`bearerAuth`).
- **JPA Entities & Repositories:**
  - Implemented `User`, `Dataset`, `DatasetVersion`, `DatasetColumn`, `Analysis`, `Insight`, `Report` and enums (`DatasetStatus`, `ColumnType`, `AnalysisType`, `AnalysisStatus`, `InsightSeverity`) plus all 7 Spring Data JPA repositories.
  - Resolved `CHAR(36)` UUID mapping (`@JdbcTypeCode(SqlTypes.CHAR)`), `JSON` mapping (`@JdbcTypeCode(SqlTypes.JSON)`), and unidirectional `@ManyToOne(LAZY)` associations matching `V1__baseline.sql`'s multi-parent FKs (`ON DELETE CASCADE` and `ON DELETE SET NULL` on `reports.analysis_id`).
- **BCrypt & JWT Auth + Protected Ownership Endpoints:**
  - Implemented `UserPrincipal`, `CustomUserDetailsService`, `JwtService` (`jjwt 0.13.0`), `JwtAuthenticationFilter`, `AuthService`, and `AuthController` (`POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `GET /api/v1/auth/me`).
  - Updated `SecurityConfig` with `BCryptPasswordEncoder`, stateless JWT filter chain, public `/api/v1/auth/register` & `/login` + `/api/v1/health` + Swagger routes, and JSON `401`/`403` security handlers.
  - Implemented ownership-scoped metadata endpoints (`GET /api/v1/datasets`, `GET /api/v1/datasets/{id}`, `GET /api/v1/analyses`, `GET /api/v1/reports`, `GET /api/v1/reports/{id}`) returning `404 NOT_FOUND` for cross-user IDs.

---

## 2. Files Created or Modified
- **Modified:** `.env.example`, `backend/src/main/resources/application.yml`, `backend/src/main/java/com/insightflow/config/SecurityConfig.java`, `backend/src/test/java/com/insightflow/health/HealthControllerTest.java`, `backend/src/test/java/com/insightflow/InsightflowBackendApplicationTests.java`, `docs/DECISIONS.md`, `docs/checklist.md`
- **Created (Local Secret File, Git-Ignored):** `.env`
- **Created (`backend/src/main/java/com/insightflow/`):**
  - `config/OpenApiConfig.java`
  - `common/`: `ApiError.java`, `ApiException.java`, `GlobalExceptionHandler.java`
  - `user/`: `User.java`, `UserRepository.java`
  - `auth/`: `UserPrincipal.java`, `CustomUserDetailsService.java`, `JwtService.java`, `JwtAuthenticationFilter.java`, `AuthService.java`, `AuthController.java`, `dto/RegisterRequest.java`, `dto/LoginRequest.java`, `dto/UserResponse.java`, `dto/AuthResponse.java`
  - `dataset/`: `DatasetStatus.java`, `ColumnType.java`, `Dataset.java`, `DatasetVersion.java`, `DatasetColumn.java`, `DatasetRepository.java`, `DatasetVersionRepository.java`, `DatasetColumnRepository.java`, `DatasetService.java`, `DatasetController.java`, `dto/DatasetSummaryResponse.java`
  - `analysis/`: `AnalysisType.java`, `AnalysisStatus.java`, `InsightSeverity.java`, `Analysis.java`, `Insight.java`, `AnalysisRepository.java`, `InsightRepository.java`, `AnalysisController.java`, `dto/AnalysisSummaryResponse.java`
  - `report/`: `Report.java`, `ReportRepository.java`, `ReportController.java`, `dto/ReportSummaryResponse.java`
- **Created (`backend/src/test/java/com/insightflow/`):**
  - `auth/JwtServiceTest.java`, `auth/AuthControllerTest.java`, `security/OwnershipSecurityTest.java`, `repository/RepositoryPersistenceTest.java`, `mysql/LiveMySqlIT.java`
- **Created (`docs/`):** `docs/walkthrough-phase-3.md`, `docs/phase-3-report.md`

---

## 3. Test & Verification Results (Observed After Final Code Edits)

| Verification | Command / Target | Observed Result |
| :--- | :--- | :--- |
| **Offline H2 Suite** | `.\mvnw.cmd test` (`local-h2` profile, JDK `26.0.2`, `--release 21`) | **10 tests passed, 0 failures, 0 errors, 0 skipped** (`AuthControllerTest` x2 incl. `/v3/api-docs`, `JwtServiceTest` x3, `HealthControllerTest` x2, `OwnershipSecurityTest` x1, `RepositoryPersistenceTest` x1, `InsightflowBackendApplicationTests` x1). |
| **Live MySQL `8.4.9` Migration & Cascades** | `.\mvnw.cmd test -Dtest=LiveMySqlIT` from `insightflow\backend` (`mysql` profile via `../.env`) | **1 test passed, 0 failures, 0 skipped.** Confirmed:<br>• Project-root `.env` resolved from `insightflow\backend`<br>• `insightflow_migrator` applied/validated Flyway `V1__baseline.sql` (`v1`) on `insightflow` (`MySQL 8.4`)<br>• `insightflow_app` + Hibernate `7.4.15` `ddl-auto: validate` passed on MySQL `8.4.9`<br>• Register (`201`), `POST /api/v1/auth/login` (`200` + Bearer JWT), `/auth/me` (`200`), ownership (`200` owner / `404` other user)<br>• Real MySQL FK cascades: deleting `analysis1` set `Report.analysis_id = NULL` (Report preserved, `insight1` deleted, `analysis2`/`insight2` preserved); deleting `Dataset` cascaded `dataset_versions`, `dataset_columns`, `analyses`, `insights`, and `reports` while preserving `User`. Test users cleaned up afterward. |
| **Live Server HTTP & Swagger Smoke Check** | `.\mvnw.cmd spring-boot:run` from `insightflow\backend` (`mysql` profile via `../.env`) | • `GET /v3/api-docs` → `200`<br>• `GET /swagger-ui/index.html` → `200`<br>• `GET /api/v1/datasets` (no token) → `401`<br>• `POST /api/v1/auth/login` (invalid creds) → `401`<br>Server stopped cleanly after check. |

---

## 4. Known Issues & Notes
- **Non-blocking Maven metadata warnings:** Maven logs `HTTP Status: 401` prefix metadata warnings for third-party Flyway repositories (`flyway-community-db-support` / `MavenFeed`) inherited from Flyway's parent metadata; dependencies resolve cleanly from Maven Central.
- **Frontend Auth Connection:** `LoginPage` and `RegisterPage` remain Phase 2 UI + client validation shells until frontend auth wiring / Phase 4 dataset integration.
- **MySQL Service StartType:** Remember `MySQL84` is set to `Manual` startup on Windows (`net start MySQL84` when starting local backend dev).

---

## 5. Proposed Next Phase (Phase 4 – Dataset Processing, MVP Checkpoint 1)
Upon your approval (`Approved, start Phase 4`):
1. Implement Python CSV parser (UTF-8 / UTF-8-BOM / Latin-1 detection; comma/semicolon/tab delimiter detection; validation for empty/malformed/oversized files; type detection & ID-like >95% flagging) + `/internal/v1/datasets/{id}/profile` and `/preview`.
2. Implement Spring Boot CSV upload (`POST /api/v1/datasets`), UUID disk storage (`storage/uploads/{userId}/{datasetId}/v0.csv`), `v0` registration in `dataset_versions` + `dataset_columns` + `PROFILE` analysis, paged `GET /datasets/{id}/preview`, `GET /datasets/{id}/profile`, and `DELETE /datasets/{id}` (removing disk files & DB records).
3. Connect React `DatasetsPage`, `UploadDropzone`, and `DatasetDetailPage` Preview tab end-to-end.
