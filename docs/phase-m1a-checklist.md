# InsightFlow — Phase M1-A Checklist

**Phase Goal:** Add PostgreSQL & Supabase profile compatibility while preserving existing local H2 and MySQL behavior untouched.

## Implementation Items
- [x] Inspect `pom.xml`, `application.yml`, `V1__baseline.sql`, all 7 JPA entities, and all 7 repositories.
- [x] Add `org.postgresql:postgresql` and `org.flywaydb:flyway-database-postgresql` to `backend/pom.xml` while retaining `flyway-mysql` and `mysql-connector-j`.
- [x] Separate Flyway migrations into `db/migration/mysql/V1__baseline.sql` (unchanged original) and `db/migration/postgresql/V1__baseline.sql` (identity columns, `TIMESTAMP WITH TIME ZONE`, `JSONB`, `CHAR(36)`, matching constraints/indexes).
- [x] Remove hardcoded `columnDefinition = "json"` on `DatasetVersion.java`, `Analysis.java`, and `Insight.java` while retaining `@JdbcTypeCode(SqlTypes.JSON)`.
- [x] Update `application.yml` with per-profile `flyway.locations` and add the `supabase` profile (`org.postgresql.Driver`, `?sslmode=require` default, port `5432`, bounded Hikari pool `max=5`, zero hardcoded secrets).
- [x] Keep local MySQL installation, database, users, `.env`, and storage handling completely untouched.
- [x] Add `PostgresMigrationAndProfileTest.java` verifying H2 `MODE=PostgreSQL` migration, JSON/UUID/timestamp round-trips, `PESSIMISTIC_WRITE`, `uq_dataset_version`, cascades (`SET NULL` & `CASCADE`), and YAML profile resolution.

## Verification Items
- [x] Run complete backend H2 suite + new PostgreSQL-mode tests (`.\mvnw.cmd test` -> **48/48 passed, 0 failures, 0 skipped**).
- [ ] Run `LiveMySqlIT` against local `MySQL84` *(blocked in this shell because Windows service `MySQL84` is stopped and starting it requires Administrator elevation — run `Start-Service MySQL84` as Admin, then `.\mvnw.cmd test -Dtest=LiveMySqlIT`)*.
- [ ] Verify Flyway `V1`, Hibernate `PostgreSQLDialect` `ddl-auto=validate`, cascades, and Supavisor Session Pooler (`:5432`, TLS) against a live Supabase PostgreSQL instance *(deferred to Phase M1-B / Supabase provisioning)*.
