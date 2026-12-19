# InsightFlow — Phase M1-B Checklist

**Phase Goal:** Verify live Supabase PostgreSQL 17 connectivity, Flyway `V1`, Hibernate `ddl-auto=validate`, `JSONB`/`TIMESTAMPTZ`/UUID mappings, transactions/locks, and foreign-key cascades without modifying `src/main`, storage handling, or local configs.

## Checks Completed
- [x] Inspected M1-A implementation (`application.yml`, `postgresql/V1__baseline.sql`, `phase-m1a-report.md`) and `LiveMySqlIT.java`.
- [x] Verified `SUPABASE_DB_*` keys are present in project-root `.env` without printing secrets.
- [x] Created `backend/src/test/java/com/insightflow/postgres/LiveSupabaseIT.java` (`@ActiveProfiles("supabase")`).
- [x] Verified live **PostgreSQL 17.12** connection via Supabase Session Pooler (`port 5432`, `sslmode=require`).
- [x] Verified Flyway executed `db/migration/postgresql/V1__baseline.sql` cleanly (`flyway_schema_history` version `1`).
- [x] Verified Hibernate `ddl-auto=validate` passed with `PostgreSQL 17.12`.
- [x] Verified `information_schema.columns` types (`bpchar` `CHAR(36)`, `jsonb`, `timestamptz`).
- [x] Verified registration, login, `/auth/me`, ownership (`200` vs `404`), `JSONB` & `Instant` round-trips.
- [x] Verified `@Lock(PESSIMISTIC_WRITE)`, `@Version` increment, rollback, and `uq_dataset_version` conflict (`SQLState 23505`).
- [x] Verified foreign-key `ON DELETE SET NULL` (`Report.analysis_id`) and `ON DELETE CASCADE` (`Dataset` → children, preserving `User`).
- [x] Confirmed test data cleaned up cleanly in `@AfterEach`.
- [x] Created `docs/phase-m1b-report.md`, `docs/phase-m1b-walkthrough.md`, and `docs/phase-m1b-checklist.md`.

## Remaining Items Outside M1-B Scope
- [ ] Start Windows service `MySQL84` (elevated shell) and run `.\mvnw.cmd test -Dtest=LiveMySqlIT` if live local MySQL re-check is desired.
- [ ] Proceed to **Phase M2** (Supabase Storage integration + Python URL mode) upon user approval.
