# InsightFlow — Phase M1-B Walkthrough (Plain-English Summary)

## What Phase M1-B Tested
In Phase M1-A, we only tested PostgreSQL behavior using H2's PostgreSQL simulation mode. In Phase M1-B, we connected **Spring Boot 4.1.3** directly from your laptop to your real **Supabase PostgreSQL 17.12** database in the cloud over an encrypted TLS Session Pooler connection.

---

## Step-by-Step Verification Story

1. **Zero-Leak Secret Check:**  
   First, we checked that all `SUPABASE_DB_*` keys existed in your local `.env` file without printing any passwords, usernames, hosts, or connection URLs. We kept `SPRING_PROFILES_ACTIVE=mysql` inside `.env` untouched and activated the `supabase` profile only for the verification run.

2. **Flyway Created the Cloud Database Tables:**  
   When `LiveSupabaseIT` started with the `supabase` profile, **Flyway 12.4.0** read `classpath:db/migration/postgresql/V1__baseline.sql` and created all 7 application tables (`users`, `datasets`, `dataset_versions`, `dataset_columns`, `analyses`, `insights`, `reports`) plus `flyway_schema_history`.

3. **Hibernate Confirmed Exact Schema Alignment (`ddl-auto=validate`):**  
   Hibernate `7.4.15.Final` inspected the live PostgreSQL tables against our Java `@Entity` classes and validated every column cleanly—proving that removing `columnDefinition = "json"` worked as planned with `JSONB` columns, `CHAR(36)` (`bpchar`) UUIDs, and `TIMESTAMPTZ` timestamps.

4. **Confirmed Supabase Session Pooler Supports Prepared Statements & Row Locks:**  
   Supabase's Session Pooler (`port 5432`) worked cleanly with:
   - `BCrypt` user registration and JWT login (`POST /api/v1/auth/register`, `/login`, `GET /api/v1/auth/me`)
   - `JSONB` map/list storage and microsecond `Instant` round-trips
   - `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`SELECT ... FOR UPDATE`), optimistic `@Version` increments, transaction rollbacks, and PostgreSQL unique constraint `uq_dataset_version` (`SQLState 23505`)
   - PostgreSQL native foreign-key actions (`ON DELETE SET NULL` when deleting an `Analysis` linked to a `Report`, and full `ON DELETE CASCADE` when deleting a `Dataset` while keeping its owning `User`)

5. **Clean Database State Afterward:**  
   At the end of the test, `@AfterEach` deleted both synthetic test users (`phase-m1b-pg-owner@insightflow.local` and `phase-m1b-pg-other@insightflow.local`), leaving your live Supabase database clean and ready for Phase M2.

---

## Important Note for Later Deployment (Phase M4)
When we later deploy `backend/` and `analytics-service/` to **Render**, be sure to choose the **Render region matching your Supabase project region** so network round-trips between Render and Supabase stay fast.
