# InsightFlow — Phase M1-B Report: Live Supabase PostgreSQL Verification

**Status:** Live Supabase PostgreSQL Verification Passed (`LiveSupabaseIT`: 1/1 passed)  
**Scope Executed:** Phase M1-B ONLY — Live connection to Supabase PostgreSQL via Session Pooler (`supabase` profile), Flyway `V1` execution, Hibernate `ddl-auto=validate`, `JSONB`/`TIMESTAMPTZ`/`CHAR(36)` verification, transaction/locking tests, and foreign-key cascade verification. Zero `src/main` source files, `.env`, local MySQL, or storage handling were modified.

---

## 1. Environment & Profile Verification

- Verified project-root `.env` contains non-empty `SUPABASE_DB_HOST`, `SUPABASE_DB_PORT`, `SUPABASE_DB_NAME`, `SUPABASE_DB_SSLMODE`, `SUPABASE_DB_USER`, and `SUPABASE_DB_PASSWORD` (without printing or logging secret values).
- Activated `SPRING_PROFILES_ACTIVE=supabase` explicitly for `LiveSupabaseIT`, leaving `.env` default `SPRING_PROFILES_ACTIVE=mysql` untouched.
- Confirmed `supabase` profile resolved `org.postgresql.Driver` and `classpath:db/migration/postgresql`, while excluding the `mysql` profile.

---

## 2. Live Supabase PostgreSQL Verification Results (`LiveSupabaseIT`)

**Command Run (in `backend/`):** `.\mvnw.cmd test "-Dtest=LiveSupabaseIT"` (with `SPRING_PROFILES_ACTIVE=supabase` and Hikari/Hibernate URL logging suppressed)  
**Result:** **1 run, 0 failures, 0 errors, 0 skipped**

### Verified Live Capabilities
1. **Session Pooler Connectivity & TLS:** Connected over TLS (`sslmode=require`, port `5432`) to **PostgreSQL 17.12**.
2. **Flyway PostgreSQL V1 Migration:** Flyway applied `classpath:db/migration/postgresql/V1__baseline.sql` cleanly (`version=1`).
3. **Hibernate `ddl-auto=validate`:** Hibernate ORM `7.4.15.Final` validated all 7 JPA entities cleanly against PostgreSQL `17.12` on startup.
4. **Resulting Schema Inspection (`information_schema.columns`):** Confirmed all 8 tables (`users`, `datasets`, `dataset_versions`, `dataset_columns`, `analyses`, `insights`, `reports`, `flyway_schema_history`) and exact PostgreSQL UDT types:
   - `datasets.id` → `bpchar` (`CHAR(36)`)
   - `dataset_versions.operations_json`, `analyses.parameters_json`, `analyses.result_json`, `insights.columns_json`, `insights.evidence_json` → `jsonb`
   - `users.created_at`, `analyses.started_at`, `analyses.finished_at`, `reports.created_at`, etc. → `timestamptz`
5. **Auth, JSONB, UUID, & Timestamp Round-Trips:** Verified `/api/v1/auth/register`, `POST /api/v1/auth/login` (`BCrypt` + JWT), `GET /api/v1/auth/me`, ownership `200` vs `404`, `JSONB` payload preservation, and microsecond `Instant` persistence via `TIMESTAMPTZ`.
6. **Transactions, Locking & Unique Constraints:**
   - `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`findByIdAndUserIdForUpdate` / `SELECT ... FOR UPDATE`) executed cleanly over the Session Pooler.
   - `@Version` optimistic `lockVersion` incremented cleanly on update.
   - Transaction rollback (`setRollbackOnly()`) reverted uncommitted writes cleanly.
   - Duplicate `(dataset_id, version_number)` triggered PostgreSQL `SQLState: 23505` citing constraint `"uq_dataset_version"`.
7. **Foreign Keys & Cascading Operations:**
   - Deleting `Analysis` via native SQL preserved `Report` and set `analysis_id = NULL` (`ON DELETE SET NULL`), while cascading to its child `Insight` rows.
   - Deleting `Dataset` via native SQL cascaded to `dataset_versions`, `dataset_columns`, `analyses`, `insights`, and `reports`, while preserving the owning `User`.
8. **Cleanup:** Test users and all child rows were removed in `@AfterEach`, leaving the live Supabase PostgreSQL database clean with the 7 empty tables and `flyway_schema_history`.

---

## 3. Distinction: Verified vs. Pending Items

| Item | Status | Notes |
| :--- | :--- | :--- |
| **Live Supabase PostgreSQL schema, Flyway `V1`, Hibernate `validate`, `JSONB`, `TIMESTAMPTZ`, `UUID`, locking & cascades** | **Verified Live (`LiveSupabaseIT`)** | Tested directly against Supabase **PostgreSQL 17.12** via Session Pooler (`:5432`, TLS). |
| **Local H2 test suite (`46` H2 + `2` `PostgresMigrationAndProfileTest`)** | **Verified (`48/48` passing)** | Tested locally under `local-h2`. |
| **Local MySQL 8.4.9 (`LiveMySqlIT`)** | **Pending local `MySQL84` start** | `MySQL84` Windows service remained `Stopped` (`Start-Service` requires Administrator elevation). |
| **Supabase Storage (CSV & PDF upload/download), Render Dockerfiles, `512 MB` container RSS, & Vercel SPA deployment** | **Pending (Phases M2–M4)** | Out of scope for Phase M1-B; intentionally untouched. |

---

## 4. Files Added in Phase M1-B

- `backend/src/test/java/com/insightflow/postgres/LiveSupabaseIT.java` (new live PostgreSQL integration test, `*IT.java` excluded from default H2 `mvnw test`)
- `docs/phase-m1b-report.md`
- `docs/phase-m1b-walkthrough.md`
- `docs/phase-m1b-checklist.md`
