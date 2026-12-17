# InsightFlow – Engineering & Architecture Decisions (`DECISIONS.md`)

**Project:** InsightFlow – Smart Data Analytics & Intelligence Platform  
**Workspace:** `<project-root>` (`insightflow/`)  
**Status:** Phase 0 (Discovery and Planning – Final)  
**Last Updated:** 2026-12-16

This file records all engineering decisions made to keep InsightFlow simple, deterministic, secure, lightweight, and easy for a final-year engineering student to run and explain in interviews.

---

## Core Architectural Decisions (from Blueprint Section 7.1)

- **D1 – Disk Storage for Files, MySQL for Metadata:** Uploaded CSVs and generated PDFs stay on disk under UUID-named directories (`storage/uploads/{userId}/{datasetId}/v{N}.csv`, `storage/reports/{userId}/{reportId}.pdf`). MySQL stores only metadata, version snapshots, column profiles, analysis parameters/results, insights, and report records.
- **D2 – Path Resolution by ID + Version Only:** Python never accepts filesystem paths from HTTP requests. It receives `dataset_id` (validated as UUID), `user_id`, and `version` (non-negative integer), and resolves paths strictly under the configured `STORAGE_ROOT` with path-traversal checks.
- **D3 – Internal Service Authentication & Binding:** Python FastAPI binds to `127.0.0.1:8001` only and requires the shared secret in the `X-Internal-Key` header (loaded from environment variables). React never communicates directly with Python.
- **D4 – Single CSV Parser & Serializer:** Python (`pandas` / Python `csv`) is the sole CSV parser and CSV exporter so datasets and summaries are never interpreted or serialized inconsistently across Java and Python.
- **D5 – Immutable Original & Versioned Cleaning:** Cleaning never overwrites `v0.csv`. Each cleaning run creates a new version file (`v1.csv`, `v2.csv`, ...) and users can switch between versions for profiling, EDA, charts, insights, exports, and reports.
- **D6 – Deterministic Rule-Based Insights:** Insights use fixed, documented thresholds and deterministic statistical formulas with stored numerical evidence. No LLM or paid external API is used.
- **D7 – Backend PDF Generation:** Python generates PDF reports using `matplotlib` (charts) embedded via `reportlab`. Spring Boot owns report authorization, metadata persistence, and file streaming.
- **D8 – Password Hashing & Stateless JWT:** Passwords are hashed with BCrypt. Spring Security issues signed HS256 JWT access tokens via `Authorization: Bearer <token>`.
- **D9 – Server-Side Chart Aggregation & Sampling:** Python aggregates distributions/series and caps scatter plots at 2,000 deterministic points (seeded/systematic sampling) before returning compact JSON arrays to React.
- **D10 – Synchronous Execution with 30s Timeout:** Analytics calls run synchronously with a 30-second HTTP client timeout from Spring Boot to Python, returning a clean `504` / `ANALYTICS_TIMEOUT` or `503` / `ANALYTICS_UNAVAILABLE` error on timeout/failure with no half-saved DB state.

---

## Phase 0 Refinements & Implementation Decisions

### D11 – Dataset Version Integrity: Registration, Uniqueness, Tracking & Concurrency (Refinement 1)
- **Context:** The original schema only tracked `current_version` on `datasets`, leaving `dataset_columns`, `analyses`, and `reports` without a version reference, and without protection against concurrent cleaning requests overwriting version numbers or files.
- **Decision:**
  1. **Original Version Registration (`v0`):**
     - On CSV upload (`POST /api/v1/datasets`), after `v0.csv` is written to disk and Python profiling succeeds, a single DB transaction updates `datasets` (`status = READY`, `current_version = 0`), inserts `dataset_versions` (`version_number = 0`, `parent_version = NULL`, `status = 'READY'`, `stored_name = 'v0.csv'`, `operations_json = NULL`, plus `size_bytes`, `row_count`, `column_count`), inserts `dataset_columns` with `dataset_version = 0`, and stores the initial `PROFILE` analysis with `dataset_version = 0`.
     - If Python profiling fails, no `dataset_versions` or `dataset_columns` rows are created, `datasets.status` is marked `FAILED` (with error message), and any invalid partial upload is cleaned up.
  2. **Unique Version Numbering:**
     - `dataset_versions` enforces `UNIQUE KEY uq_dataset_version (dataset_id, version_number)`.
     - `dataset_columns` enforces `UNIQUE KEY uq_dataset_version_col_pos (dataset_id, dataset_version, position)` and `(dataset_id, dataset_version, name)`.
     - `version_number` increases monotonically (`0, 1, 2, ...`) and is never reused; `v0.csv` is strictly immutable.
  3. **Analysis, Insight & Report Version Tracking:**
     - Add `dataset_version INT NOT NULL DEFAULT 0` to `dataset_columns`, `analyses`, `insights`, and `reports`, with composite indexes on `(dataset_id, dataset_version)`.
     - `datasets.current_version` stores the user's active version selection (switchable via `PATCH /api/v1/datasets/{id}/active-version` with `{ "version": N }`).
     - Public endpoints (`preview`, `profile`, `eda`, `charts`, `insights`, `reports`, `exports/summary`) accept an optional `version` / `datasetVersion` parameter defaulting to `datasets.current_version`. Internal Python requests always receive an explicit `dataset_version`.
  4. **Concurrent Operations Protection (Two-Phase Safe Allocation):**
     - Add `@Version` (`lock_version BIGINT NOT NULL DEFAULT 0`) on `datasets` and a `status` (`PROCESSING`, `READY`, `FAILED`) column on `dataset_versions`.
     - On `POST /api/v1/datasets/{id}/clean` (accepts optional `sourceVersion`, defaulting to `current_version`):
       - **Phase A (short DB transaction, <5 ms):** Lock the `datasets` row (`PESSIMISTIC_WRITE` / `FOR UPDATE`), verify `sourceVersion` exists with `status = 'READY'`, compute `nextVersion = max(version_number) + 1`, insert `dataset_versions(version_number = nextVersion, parent_version = sourceVersion, status = 'PROCESSING', stored_name = 'v' + nextVersion + '.csv')`, and commit immediately so the DB lock is released before calling Python.
       - **Phase B (HTTP call to Python, no DB lock held):** Python reads `v{sourceVersion}.csv` and writes `v{nextVersion}.csv` (guaranteed unique filename, zero race collision).
       - **Phase C (short DB transaction):** On success, update `dataset_versions` (`status = 'READY'`, row/col/byte counts, `operations_json`), insert `dataset_columns` for `nextVersion`, update `datasets.current_version = nextVersion`, and save the `CLEANING` analysis record. On failure, delete the `PROCESSING` version row and any partial `v{nextVersion}.csv` file.
     - Read/EDA/chart/insight/report/export endpoints reject any version whose `dataset_versions.status != 'READY'`, and `DELETE /datasets/{id}` is blocked with `409 Conflict` if a cleaning/upload is actively `PROCESSING`.

### D12 – Explicit CSV/JSON Summary Export API Specifications (Refinement 2)
- **Context:** FR-R2 requires downloading summaries in CSV or JSON format, which was omitted from Section 10's endpoint table.
- **Decision:**
  1. **Public Spring Boot Endpoint:** `POST /api/v1/datasets/{id}/exports/summary` with JSON body `{ "format": "csv" | "json", "datasetVersion": <optional int>, "filters": <optional array> }`.
  2. **Internal Python Endpoint:** `POST /internal/v1/datasets/{id}/export/summary` receiving `{ "user_id", "dataset_version", "format", "filters", "dataset_name", "insights" }` (protected by `X-Internal-Key`).
  3. **Response Headers:** `Content-Type: text/csv; charset=utf-8` (or `application/json; charset=utf-8`), `Content-Disposition: attachment; filename="insightflow-{safeName}-v{version}-summary.{csv|json}"`, and `X-Content-Type-Options: nosniff`.
  4. **JSON Schema:** `{ datasetId, datasetName, datasetVersion, exportedAt, filtersApplied, profile, numericStatistics, categoricalStatistics, correlations, insights }`.
  5. **CSV Schema:** Normalized tabular summary (`section,column_name,metric,value,notes`) covering `PROFILE`, `NUMERIC_STATS`, `CATEGORICAL_STATS`, `CORRELATION`, and `INSIGHT` rows, with every cell sanitized via `sanitize_csv_cell()`.

### D13 – Safe CSV Formula-Injection Handling Without Corrupting Negative Numbers (Refinement 3)
- **Context:** Section 15 requires neutralizing cells beginning with `=`, `+`, `-`, or `@`. Naive prefixing on `-` corrupts legitimate negative numbers (e.g., `-42`, `-3.14`) into text strings (`'-42`).
- **Decision:** Implement one shared helper `sanitize_csv_cell(value)` in `analytics-service/app/utils/csv_safety.py`:
  1. `None`, `pd.NA`, `pd.NaT`, or non-finite floats (`NaN`, `Inf`, `-Inf`) → `""`.
  2. Check `isinstance(value, bool)` **before** `int` (since `bool` subclasses `int` in Python) → `"True"` / `"False"`.
  3. Finite native numeric values (`int`, `float`, `np.integer`, `np.floating`) → plain numeric string without `'`.
  4. String values matching strict finite negative numeric regex `^-(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?$` → returned **unchanged** (preserves `"-42"`, `"-3.14"`, `"-.5"`, `"-1.2e-4"`, `"-0"`).
  5. Any other string `s` where `s` or `s.lstrip(" \t\r\n")` begins with `=`, `+`, `-`, `@`, `\t`, `\r`, or `\n` → prefixed with `"'" + s`.
  6. **Required `pytest` edge-case matrix:**
     - Native numbers & bools: `-42`, `-3.14`, `0`, `True`, `False`, `None`, `float('nan')`, `float('-inf')`.
     - Valid negative numeric strings (must stay unquoted): `"-42"`, `"-3.14159"`, `"-.5"`, `"-1e5"`, `"-1.5E-3"`, `"-0.0"`.
     - Injection payloads (must be prefixed with `'`): `"=1+1"`, `"+1+1"`, `"@SUM(1,1)"`, `"-1+1"`, `"-2*3"`, `"-A1"`, `"--5"`, `"-@SUM(1,1)"`, `"-cmd|' /C calc'!A0"`, `" =1+1"`, `" -1+1"`, `"\t=1+1"`, `"\r-1+1"`, `"\n+cmd"`.
     - Safe non-numeric strings (must stay unchanged): `"North America"`, `"Item - A"`, `"user@example.com"`, `"100%"`, `"5 + 3 = 8"`.

### D14 – Final Stack Selection, Lightweight Setup & Tooling Policy
- **Spring Boot `4.1.3` vs `4.2.0` Selection → Select `4.1.3`:**
  - Both support Java 17–27 (including existing **JDK `26.0.2`**) and `springdoc-openapi-starter-webmvc-ui` `3.3.0`.
  - **Spring Boot `4.1.3`** (released Nov 20, 2026; OSS support through **July 31, 2027**) is a mature `.3` patch release on Spring Framework `7.0.x` focused strictly on bug fixes and stability. By contrast, `4.2.0` (released Nov 19, 2026) is a brand-new `.0` minor feature release on Spring Framework `7.1.0` with no patch releases yet.
  - Choosing `4.1.3` maximizes stability while keeping **JDK `26.0.2`** (no JDK 21 install) and avoiding Lombok (plain Java records/POJOs). We will still use `RestClient` for internal Spring Boot → Python HTTP calls and configure `maven-surefire-plugin` with Mockito/ByteBuddy agent support (`-XX:+EnableDynamicAgentLoading` / `-javaagent` as needed under JDK 26).
- **Java & Python Runtime Policy:** Keep existing **JDK `26.0.2`** and existing **Python `3.12.4`** (inside project-local `analytics-service/.venv`). Do **not** install JDK 21.
- **Node.js Runtime Policy:** Target **Node.js 26 LTS** (`Active LTS` until Apr 2029) as the recommended runtime (`"engines": { "node": ">=22 <27" }`). Do **not** auto-install it now—first test whether the already-installed **Node.js `v25.2.1`** works for basic Phase 1 scaffolding and Vite dev/tests, upgrading to Node 26 LTS only if needed or recommended for clean-clone setups.
- **Vite Major Version Selection → Select Vite `7.x` (`"^7.0.0"`):**
  - **Vite `7.x`** uses the mature, well-tested esbuild + Rollup pipeline and pairs cleanly with `react` `18.3.1`, `tailwindcss` `3.4.17` (PostCSS + `tailwind.config.js`), and `recharts` `3.x`, avoiding Vite `8.x`'s Rolldown bundler transition quirks.
- **MySQL 8 Installation Timing & No-Docker Policy:**
  - Do **not** install Docker Desktop or global Maven (`mvnw.cmd` handles Maven).
  - Keep **MySQL 8.4 LTS** (or `8.0`) as the project database, but make **MySQL installation a separate setup step right before Phase 3 (Backend & Database Core)** when persistent DB schema/repositories are actually required. Phase 1 basic scaffolding and health-check verification (`React :5173`, `Spring Boot :8080` → `Python :8001`, plus Flyway `V1` DDL tested via H2 `MODE=MySQL`) do **not** require MySQL to be installed upfront.

### D15 – Strict JSON Sanitization in Python
- Python's `json` module allows `NaN`/`Infinity` by default, which fails strict JSON parsing in Java. All Python Pydantic response models and JSON exporters coerce `NaN`, `Inf`, and `-Inf` to `None` (`null`).

### D16 – Upload Size & Error Boundary
- Configure Spring Boot `spring.servlet.multipart.max-file-size=26MB` and `max-request-size=27MB` so the service enforces the exact 25 MB business limit and `@RestControllerAdvice` catches `MaxUploadSizeExceededException` to return the standard `FILE_TOO_LARGE` JSON envelope.

### D17 – JWT Expiry & Session Policy
- Without a refresh-token endpoint in Section 10, set JWT expiration to configurable `JWT_EXPIRATION_MS` (default `86400000` / 24h), with Axios intercepting `401` responses to redirect to `/login`.

### D18 – PDF Report Chart Selection
- `POST /api/v1/datasets/{id}/reports` accepts `{ "datasetVersion": <int>, "title": <optional>, "includeRawStats": true, "includeInsights": true, "charts": [ ... ], "filters": [ ... ] }` so Python renders selected charts deterministically via `matplotlib` into `reportlab`.

### D19 – Final Dependency Version & Lockfile Policy
- **Backend (`backend/`):** Exact parent `4.1.3`, exact external pins `jjwt-*` (`0.13.0`) and `springdoc-openapi-starter-webmvc-ui` (`3.3.0`), Spring Boot BOM-managed starters/Flyway/MySQL/H2/JUnit 5/Mockito, and committed Maven Wrapper (`mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`).
- **Frontend (`frontend/`):** Exact `"react": "18.3.1"` and `"react-dom": "18.3.1"` in `package.json`; bounded `^` ranges for `"vite": "^7.0.0"`, `"react-router-dom": "^7.18.7"`, `"axios": "^1.22.0"`, `"recharts": "^3.11.3"`, `"tailwindcss": "^3.4.17"`, `"vitest": "^5.1.2"`; exact versions locked via committed `package-lock.json` and installed via `npm ci`.
- **Analytics Service (`analytics-service/`):** Exact `==` pins for every direct package in `requirements.txt` (`fastapi==0.168.1`, `uvicorn[standard]==0.57.0`, `pydantic==2.14.4`, `pandas==3.1.2`, `numpy==2.5.5`, `matplotlib==3.11.2`, `reportlab==5.1.3`, `pytest==9.2.0`, `httpx==0.29.0`), installed inside `.venv` via `pip install -r requirements.txt`.


### D20 – Phase 3 Database Security, JPA Mapping & Environment Conventions
- **Java Compilation Target vs Runtime:** Retain existing **JDK `26.0.2`** as the build/runtime JVM while keeping `<java.version>21</java.version>` (`--release 21`) in `backend/pom.xml` so compiled bytecode stays portable to Java 21 LTS environments.
- **Separated MySQL Credentials on `127.0.0.1`:** Use `'insightflow_app'@'127.0.0.1'` (`SELECT, INSERT, UPDATE, DELETE` only) for `spring.datasource.*` at runtime and `'insightflow_migrator'@'127.0.0.1'` (`SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES` — no `DROP`) for `spring.flyway.*`, with `spring.flyway.clean-disabled: true` permanently enforced.
- **Project-Root `.env` Resolution:** Backend commands run from `insightflow/backend/` (`spring.config.import: optional:file:.env[.properties],optional:file:../.env[.properties]`), resolving `<project-root>/.env` cleanly whether launched from `backend/` or the repo root.
- **JPA Relationship & FK Alignment:** Because `V1__baseline.sql` defines a multi-parent DAG (`analyses` -> `users`/`datasets`; `insights` -> `analyses`/`datasets`; `reports` -> `users`/`datasets`/`analyses` with `ON DELETE SET NULL` on `analysis_id`), entities use unidirectional `@ManyToOne(fetch = FetchType.LAZY)` associations without cross-parent `CascadeType.REMOVE`, letting MySQL FK rules enforce cascades without deleting `Report` rows when an `Analysis` is deleted. `Dataset.id` (`CHAR(36)`) uses `@JdbcTypeCode(SqlTypes.CHAR)`, and `*_json` columns use `@JdbcTypeCode(SqlTypes.JSON)`.


### D21 – Phase 4 Upload Transactions, Recovery, Storage Root & Deletion Semantics
- **Short Transaction Boundaries (`DatasetTransactionHelper`):** CSV upload never holds a MySQL transaction or lock while calling Python over HTTP. Short Txn 1 creates `Dataset` (`PROCESSING`) and `DatasetVersion` (`v0`, `PROCESSING`); file write + Python `/profile` execute outside any DB transaction; Short Txn 2 finalizes `READY` status, `DatasetColumn` rows, and initial `PROFILE` `Analysis`. Failures clean up both disk files and `PROCESSING` rows.
- **Startup Recovery Before Traffic (`StorageRecoveryService`):** Runs synchronously inside `SmartInitializingSingleton.afterSingletonsInstantiated()` (completing before Tomcat opens port `8080`) and guards `upload`/`delete` via an `AtomicBoolean` readiness flag (`503 SERVICE_INITIALIZING` until ready). Under the documented **single-instance MVP assumption**, any `PROCESSING` `Dataset` with `createdAt < instanceStartedAt` is cleaned up along with its disk directory; orphaned UUID folders in `uploads/` without DB rows are removed; `.trash/` is never swept by upload-orphan cleanup and instead has its own DB-verified quarantine retry (`retryPendingQuarantinePurges()`).
- **Explicit Shared Absolute `STORAGE_ROOT`:** Local git-ignored `.env` specifies an explicit absolute path (while `.env.example` uses a generic placeholder). Both Spring Boot and FastAPI log their resolved canonical root at startup, forbid paths inside frontend/backend static folders, and cross-check `storageRoot` via `/internal/v1/health` (`503 STORAGE_ROOT_MISMATCH` if mismatched).
- **Quarantine-Based Deletion:** `DELETE /datasets/{id}` distinguishes (1) reversible quarantine move (`uploads/{userId}/{datasetId}` → `.trash/{userId}/{datasetId}-{ts}`), (2) logical MySQL deletion (restoring quarantine on DB failure), and (3) physical purge. If Step 3 fails, the API returns `500 STORAGE_CLEANUP_FAILED`, leaves the folder isolated in `.trash/`, and subsequent `DELETE` retries return `404 NOT_FOUND` (because logical deletion succeeded) while startup recovery purges `.trash/`.
- **Bounded Streaming CSV Validation:** Python streams the CSV via `csv.reader` first (`utf-8-sig` / `utf-8` / `latin-1`; `,` / `;` / `\t`) to reject >100 columns, inconsistent rows, header-only files, or >100,000 rows without allocating an unbounded `pandas.DataFrame`. Numeric typing runs post-parse so quoted thousands-separated values like `"1,234.56"` remain intact.

---

### D22 – Phase 5 Analytics Engine, Cross-Process Lease Fencing & Statistical Determinism
- **Authoritative `storedName` & Two-Lock Cross-Process Lease:** Java allocates unique `operationId` workspaces under `.ops/{operationId}/` with `CREATE_NEW` 1-byte lock files (`running.lock`, `promote.lock`) and `meta.properties`. Python opens existing lock files strictly in `r+b` mode (never creating locks/workspaces), holds `running.lock` (`msvcrt.locking` on Windows, `fcntl.lockf` on POSIX) during cleaning/staging validation, and promotes atomically with non-overwriting `os.link(staging, target)`. Timed-out/restarted `PROCESSING` versions retire permanently as `FAILED` in MySQL (never reusing `version_number`), and `revoked` + lock tombstones remain intact until Python restarts (`instanceId` change in `/internal/v1/health`), retention elapses, or unlocked dataset deletion removes them cleanly without violating Windows open-handle locks or risking `READY` files.
- **Targeted Database Conflict Mapping:** Only `uq_dataset_version` (`(dataset_id, version_number)`) `DataIntegrityViolationException` during `reserveCleaningVersion` maps to HTTP `409 DATASET_PROCESSING`; unrelated database integrity errors propagate with full server visibility.
- **Strict Datetime Conversion Policy:** `convert_column_type` to `DATETIME` defaults to `AUTO_STRICT` (accepting unambiguous ISO `YYYY-MM-DD`/`YYYY/MM/DD` timestamps and named-month formats) and explicitly rejects slash/dash numeric dates (such as `03/04/2025`) with `400 AMBIGUOUS_DATE_FORMAT` unless the user selects `DMY` or `MDY`.
- **No-Op Cleaning Rejection:** Pipelines producing zero row/column/cell/type changes return `400 NO_CLEANING_CHANGES` without creating duplicate version files.
- **Pure-Pandas Spearman & Deterministic Limits:** Spearman correlation uses `numeric_df.rank(method="average").corr(method="pearson", min_periods=2)` without adding `scipy`. Eligible numeric non-ID, non-constant columns are capped deterministically at the first 25 by CSV header position; scatter plots sample up to `2,000` uniformly strided points; line charts bucket dates (`day`/`week`/`month`/`quarter`/`year`) or numeric ranges deterministically into `<= 500` intervals rather than dropping observations.

---

### D23 – Phase 6 Deterministic Insights Rules, Outliers, Variance & Filter Tracking
- **Centralized Thresholds & Phase 6 Outlier Severity Boundary:** All thresholds live in `analytics-service/app/insights_config.py`. Because the original Master Prompt specifies IQR outlier detection without prescribing a severity split, Phase 6 defines `outlierPercent >= 5.0` as `WARNING` and `< 5.0` (with at least 1 outlier) as `INFO`, keeping both `MISSING_DATA` (`>5% WARNING`, `>30% CRITICAL`) and `DUPLICATES` (`>0 INFO`, `>5% WARNING`) precedence strict.
- **Duplicate Rate Formula & ID-Like Exclusion:** Duplicate detection measures extra duplicate rows beyond the first occurrence (`duplicateCount / totalRows * 100`). Columns detected as `isIdLike` are excluded from all analytical insight rules and returned as `excludedIdColumns` metadata instead of generating spurious ID warning cards.
- **Small-Sample Outliers, Zero-Mean CV & Trend Boundaries:** Numeric quartile computation uses the Phase 5 linear interpolation convention (`Q1`, `Q3`); z-score evidence omits values when valid observations `< 2` (`zScoreUnavailable: true`) and never emits `NaN`/`Infinity`. Extreme outlier samples are bounded (`<= 5`) and deterministically ordered. Coefficient of variation (`CV = std / abs(mean)`) returns `null` when `mean == 0`, preventing false near-zero-CV triggers from an undefined ratio while still flagging single-unique-value constant columns as `LOW_VARIANCE`. Time-series trend detection selects the coarsest granularity among `day`/`month`/`year` yielding `[6, 60]` non-empty valid date periods, setting `percentChange: null` when `firstValue == 0`.
- **Insight Analysis History & Filter Transparency:** Every successful insight generation run (including 0-insight runs) persists its own `COMPLETED` `INSIGHTS` `Analysis` row with `finishedAt` mapped directly to `generatedAt`, alongside typed `columns` (`List<String>`) and `evidence` (`Map<String, Object>`) JSON structures in `insights`. `GET /api/v1/datasets/{id}/insights?version=N` deterministically returns only the latest completed analysis (`OrderByStartedAtDescIdDesc`) together with its stored `filters`, which `DatasetInsightsTab.jsx` explicitly compares against the user's current active `FilterBar` selection with one-click filter restore or re-run actions.

---

### D24 – Phase 7 Dashboard Aggregation, Active-Version Insights & Query Safety
- **Database-Side Active-Version Insight Resolution (`NOT EXISTS` Anti-Join):** `DashboardService` resolves `latestActiveInsightAnalysisIds` completely in the database (`AnalysisRepository.findLatestActiveInsightAnalysisIds`) using a standard JPQL `NOT EXISTS` anti-join across `READY` datasets owned by the user matching `a.datasetVersion = d.currentVersion` and `a.type = INSIGHTS`, `a.status = COMPLETED`, selecting the unique maximum `(startedAt, id)` analysis per dataset without fetching historical rows into Java. All three dashboard insight fields (`totalInsights`, `insightSeverityBreakdown`, `recentInsights`) share this exact ID set, preventing repeat runs from inflating counts and updating automatically on `switchActiveVersion`.
- **Deterministic `recentInsights` Ordering & To-One Fetching:** `InsightRepository.findRecentByAnalysisIds` orders strictly by `a.startedAt DESC, a.id DESC, i.id DESC` with `PageRequest.of(0, 5)` returning `List<Insight>` via to-one `@ManyToOne` `JOIN FETCH` on `analysis` and `dataset` (no collection joins, avoiding `HHH90003004` in-memory pagination and `N+1` queries while preserving native `@JdbcTypeCode(SqlTypes.JSON)` `columnsJson` deserialization).
- **`totalRecords` Semantics & Safe Paginated History:** `totalRecords` computes `COALESCE(SUM(d.rowCount), 0)` across the user's `READY` datasets (representing active-version rows available across ready datasets, labeled **"Total Records"** in `DashboardPage.jsx`). `GET /api/v1/analyses` uses a JPQL constructor DTO projection (`AnalysisSummaryResponse`) with an explicit `countQuery`, adding `datasetFilename`, `type`, and `status` filters plus deterministic `(startedAt DESC, id DESC)` ordering.
- **Dashboard Quick Upload Stay-in-Place Behavior:** `DashboardPage.jsx` connects `UploadDropzone` directly to `uploadDataset`, displays a progress bar, toast, and direct `/datasets/{id}` link without navigating away automatically, and refreshes `/dashboard/summary` and filtered `/analyses` live.

---

### D25 – Phase 8 Reporting, Summary Exports, Transaction Boundaries & Ownership Recovery
- **Crash-Safe `PROPAGATION_REQUIRES_NEW` Persistence & Reconciliation (`ReportTransactionHelper`):** PDF rendering completes in Python before opening any database transaction. Persistence runs inside `writeTxTemplate` configured with `TransactionDefinition.PROPAGATION_REQUIRES_NEW` so physical commits occur strictly at the template boundary even if called inside an outer transaction: `Report` is saved/flushed (`AUTO_INCREMENT` ID obtained) under a `PESSIMISTIC_WRITE` lock on the parent `Dataset`, and `{reportId}.pdf` is written atomically via `.pdf.tmp-{uuid}` + `ATOMIC_MOVE` before commit. Any outer commit failure triggers `reconcileTxTemplate` (`PROPAGATION_REQUIRES_NEW`, `readOnly = true`): confirmed rollbacks delete `{reportId}.pdf`, whereas confirmed commits or unreachable DB checks preserve `{reportId}.pdf` on disk.
- **Lock-Coordinated Dataset Deletion Cleanup:** `DatasetTransactionHelper.deleteDatasetRecord` collects `reportIds` via `ReportRepository.findIdsByDatasetId` under the same `PESSIMISTIC_WRITE` `Dataset` lock immediately before cascading `Dataset` deletion, and `DatasetService.deleteDataset` purges every `{reportId}.pdf` post-commit (returning `500 STORAGE_CLEANUP_FAILED` if cleanup fails).
- **Ownership-Aware Startup Report Recovery (`StorageRecoveryService`):** Startup recovery scans `{STORAGE_ROOT}/reports/{dirUserId}/` with canonical containment and symlink rejection, deletes leftover `.tmp-*` files, and validates exact `(reportId, dirUserId)` ownership pairs via `ReportRepository.findAllReportOwnershipKeys()`—removing both orphan `.pdf` files and mismatched-ownership files stored under another user's directory.
- **Strict D12/D13 Export & PDF Text/Matplotlib Safety:** Exports are strictly analytical summary CSV/JSON (`POST /api/v1/datasets/{id}/exports/summary`) using `sanitize_csv_cell()`, requiring both regex match and `math.isfinite(float(s))` so overflowing literals like `"-1e999"` and `"-1e309"` are apostrophe-quoted while finite negative numbers (`-42`, `"-1.5E-3"`) remain unquoted. ReportLab paragraphs escape all untrusted text via `escape_pdf_text()`, Matplotlib uses per-request `Figure`/`FigureCanvasAgg` guarded by `_MATPLOTLIB_RENDER_LOCK` without `pyplot`, and omitted `charts[]` with `includeRawStats=true` auto-selects up to 2 default distribution charts.
- **Insight Consistency & Missing-PDF Diagnostics:** Exports and PDFs compute fresh insights for the requested `(dataset_version, filters)` without creating side-effect `Analysis` rows, linking `Report.analysis` only to an existing `COMPLETED INSIGHTS` run whose canonicalized filters match. `GET /api/v1/reports` caps page size at `100`, and `GET /api/v1/reports/{id}/download` logs `ERROR` diagnostics and returns `500 REPORT_FILE_MISSING` if a DB-backed PDF is missing on disk.
