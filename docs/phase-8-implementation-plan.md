# InsightFlow – Phase 8 Implementation Plan (Reporting & Exports)

**Date:** 2026-12-17  
**Status:** Final Revised Phase 8 Plan (Planning Only — No application code, schemas, or dependencies modified)  
**Scope:** Downloadable PDF report generation (`matplotlib` + `reportlab`), strict `D12` CSV & JSON analytical summary exports (`sanitize_csv_cell` with finite negative numeric verification), crash-safe Spring Boot `TransactionTemplate` persistence & commit-failure reconciliation, lock-coordinated dataset-deletion cleanup, ownership-aware startup report recovery, React Reports tab + Reports History page, and full H2 / live MySQL `8.4.9` / pytest / Vitest / 3-service E2E verification.

---

## 1. Approved Scope Decisions (Final & Unambiguous)

1. **Exports Strictly Follow `D12` Analytical Summary Spec:**
   - Implement **only** `POST /api/v1/datasets/{id}/exports/summary` supporting `format: "csv" | "json"`, `datasetVersion`, and `filters`.
   - Do **not** add a raw or filtered dataset-rows CSV export (`/exports/data`).
2. **Deterministic Automatic Default Charts Rule in PDF Reports:**
   - Explicit non-empty `charts[]` selections take priority and render the user's selected charts (capped at max 4 per request).
   - When `charts[]` is omitted or empty **and** `includeRawStats == true`, Python automatically includes **up to two deterministic default distribution charts**:
     1. **Chart 1:** Histogram of the **first suitable numeric non-ID column** (in dataset column order, skipping constant/all-missing columns if empty).
     2. **Chart 2:** Bar chart of the **first suitable categorical column** (in dataset column order, skipping all-missing columns).
   - If a suitable numeric non-ID or categorical column is unavailable (or after filtering has zero valid values), omit that chart cleanly and insert a **clear explanatory note** inside the PDF instead of failing.
   - When `charts[]` is omitted/empty and `includeRawStats == false`, no default charts are auto-generated (a short explanatory note states that no charts were requested).
3. **Zero Unnecessary Dependencies, Software, Infrastructure, or DB Migrations:**
   - Keep `V1__baseline.sql` unchanged (the `reports` table already matches `Report.java` completely).
   - Keep `analytics-service/requirements.txt` (`matplotlib==3.11.2`, `reportlab==5.1.3`), `backend/pom.xml`, and `frontend/package.json` unchanged.

---

## 2. Existing Workspace Findings (Already Present vs. To Be Built)

### Already Present & Reusable
- **Database Schema (`backend/src/main/resources/db/migration/V1__baseline.sql` `#L99-L114`):** `reports` table with `id` (`BIGINT AUTO_INCREMENT PK`), `dataset_id` (`CHAR(36) FK ON DELETE CASCADE`), `dataset_version` (`INT DEFAULT 0`), `analysis_id` (`BIGINT NULL FK ON DELETE SET NULL`), `user_id` (`BIGINT FK ON DELETE CASCADE`), `file_name` (`VARCHAR(255)`), `size_bytes` (`BIGINT`), `created_at`, plus indexes `idx_reports_user_created` and `idx_reports_dataset_ver`.
- **JPA Entity & Repository (`backend/src/main/java/com/insightflow/report/`):** `Report.java` (`#L18-L110`) and `ReportRepository.java` (`findByUserIdOrderByCreatedAtDesc`, `findByIdAndUserId`, `countByUserId`).
- **Database Locking Infrastructure (`backend/src/main/java/com/insightflow/dataset/DatasetRepository.java` `#L24-L26`):** `findByIdAndUserIdForUpdate(UUID id, Long userId)` with `@Lock(LockModeType.PESSIMISTIC_WRITE)` already exists and is used by `DatasetTransactionHelper.verifyNotProcessingAndLock` and `deleteDatasetRecord`.
- **Storage Directory (`StorageService.java` `#L42, #L65-L69`):** `storage/reports/` (`reportsDir`) is initialized at startup and exposed via `getReportsDir()`.
- **Python Libraries & Engines (`analytics-service/`):** `matplotlib==3.11.2`, `reportlab==5.1.3`, `profiling.py`, `statistics.py`, `correlation.py`, `charts.py`, `filtering.py`, `insights.py`, `json_sanitize.py`, and `path_resolver.py`.
- **Frontend Routes & Components (`frontend/src/`):** `/reports` route in `App.jsx`, `Reports` link in `Sidebar.jsx`, static `ReportsPage.jsx`, static `Reports` tab placeholder in `DatasetDetailPage.jsx`, and shared UI primitives (`DataTable`, `ErrorBanner`, `EmptyState`, `LoadingSkeleton`, `FilterBar`, `ToastContext`).

### What Needs Implementation
1. **Python (`analytics-service/`):**
   - `app/utils/csv_safety.py`: Shared `sanitize_csv_cell(value)` utility (`D13`) with regex + finite float verification.
   - `app/schemas/reports.py` & `app/services/exports.py`: Structured summary CSV (`PROFILE`, `NUMERIC_STATS`, `CATEGORICAL_STATS`, `CORRELATION`, `INSIGHT`) and strict JSON summary builders.
   - `app/services/reporting.py`: HTML/XML-escaped ReportLab PDF builder (`escape_pdf_text`) + thread-locked per-request `Figure`/`FigureCanvasAgg` chart renderer.
   - `app/routers/datasets.py`: Internal routes `POST /internal/v1/datasets/{dataset_id}/report` and `POST /internal/v1/datasets/{dataset_id}/export/summary`.
2. **Spring Boot (`backend/`):**
   - `ReportRepository.java`: Add `findSummaryPage` (JPQL DTO projection + explicit count query), `findIdsByDatasetId(UUID datasetId)`, `existsByIdAndUserId(Long id, Long userId)`, and `findAllReportOwnershipKeys()` (`SELECT r.id, r.user.id FROM Report r` for ownership-aware startup recovery).
   - `ReportTransactionHelper.java`: Explicit `PROPAGATION_REQUIRES_NEW` `TransactionTemplate` persistence boundary (`saveAndWriteReportPdf`) with an independent `PROPAGATION_REQUIRES_NEW` read-only commit-failure reconciliation query, `PESSIMISTIC_WRITE` dataset locking, and canonical filter matching against existing `COMPLETED INSIGHTS` `Analysis` rows.
   - `StorageService.java` & `StorageRecoveryService.java`: User/report-ID-scoped `reports/{userId}/{reportId}.pdf` path resolution (canonical + symlink checks), atomic temp-file + move write helper (`writeReportPdfAtomically`), safe deletion helper, ownership-aware `reports/` startup recovery validating exact `(reportId, userId)` pairs + `.tmp-*` cleanup, and cleanup of report PDFs during `DatasetService.deleteDataset`.
   - `AnalyticsClient.java`, `ReportService.java`, `ReportController.java`, DTOs (`CreateReportRequest`, `SummaryExportRequest`, `ReportSummaryResponse`, `ReportChartSpecDto`), and dataset sub-resource routes in `DatasetController.java`.
3. **React Frontend (`frontend/`):**
   - `src/api/reportsApi.js` (including JSON error-blob parsing on failed `blob` downloads).
   - `src/features/datasets/DatasetReportsTab.jsx` wired into `DatasetDetailPage.jsx`.
   - Connected `src/features/reports/ReportsPage.jsx`.

---

## 3. Service Responsibilities, APIs & Export/Report Formats

Think of the division of work like a kitchen and front desk:
- **Python FastAPI (`:8001`) = Analytical & Rendering Engine:** Reads the CSV at `(user_id, dataset_id, stored_name)`, applies exact `filters`, computes fresh profile/statistics/correlations/insights, neutralizes CSV cells with `sanitize_csv_cell()`, escapes untrusted PDF markup, renders charts cleanly with Matplotlib, and returns raw CSV, JSON, or PDF bytes without holding database connections.
- **Spring Boot (`:8080`) = Security, Ownership, Coordination & Storage:** Enforces JWT auth and dataset/report ownership (`404` for foreign/missing resources), coordinates database locks (`PESSIMISTIC_WRITE`), resolves optional matching `analysis_id`, calls Python outside any DB lock, persists `Report` + atomic PDF safely via `TransactionTemplate`, enforces pagination bounds (`1..100`), streams bytes with `X-Content-Type-Options: nosniff`, and cleans up PDFs on dataset deletion or startup recovery.

### A. Summary Export (`POST /api/v1/datasets/{id}/exports/summary` -> Python `POST /internal/v1/datasets/{id}/export/summary`)
- **Request (`SummaryExportRequest`):**
  - `format`: `@NotBlank @Pattern(regexp = "csv|json")`
  - `datasetVersion`: optional `@Min(0)` (defaults to `dataset.getCurrentVersion()`)
  - `filters`: optional `List<FilterRuleDto>` (`@Size(max = 20)`, validated via existing filter rules)
- **JSON Output (`format = "json"`):**
  - Built for the exact `(datasetVersion, filters)` and passed through `sanitize_json_value()` (`NaN`/`Inf` -> `null`):
    `{ datasetId, datasetName, datasetVersion, exportedAt, totalRowsBeforeFilter, filteredRowCount, filtersApplied, profile, numericStatistics, categoricalStatistics, correlations, excludedIdColumns, insights }`.
- **CSV Output (`format = "csv"`):**
  - Fixed header: `section,column_name,metric,value,notes` covering `PROFILE`, `NUMERIC_STATS`, `CATEGORICAL_STATS`, `CORRELATION`, and `INSIGHT`.
  - Every cell passes through `sanitize_csv_cell(value)` (`D13`):
    - `None` / `pd.NA` / non-finite float -> `""`
    - `bool` checked before `int` -> `"True"` / `"False"`
    - Finite numeric values (`int`, `float`, `np.integer`, `np.floating`) -> plain string (`-42`, `-3.14` preserved unquoted)
    - Negative numeric strings: must satisfy **both** strict negative numeric regex `^-(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?$` **and** successful finite float conversion (`math.isfinite(float(s))`) to be preserved unchanged (`"-42"`, `"-3.14159"`, `"-.5"`, `"-1.5E-3"`, `"-1e308"`, `"-0.0"`). Strings that match the regex but overflow to non-finite values (e.g., `"-1e999"`, `"-1e309"`) fail the finiteness check and are prefixed with `'` (`"'-1e999"`, `"'-1e309"`) per `D13`.
    - Any other string whose original or `lstrip(" \t\r\n")` begins with `=`, `+`, `-`, `@`, `\t`, `\r`, or `\n` -> prefixed with `'` (`"'=1+1"`, `"'-1+1"`, `"' =1+1"`, `"'\t=1+1"`, while `"user@example.com"` and `"Item - A"` stay unchanged).
- **Zero Extra Analysis Rows:** Summary exports never insert `Analysis` or `Report` records in MySQL.
- **Response Headers:** `Content-Type: text/csv; charset=utf-8` (or `application/json; charset=utf-8`), `Content-Disposition: attachment; filename="..."` (sanitized), `X-Content-Type-Options: nosniff`.

### B. PDF Report Generation (`POST /api/v1/datasets/{id}/reports` -> Python `POST /internal/v1/datasets/{id}/report`)
- **Request (`CreateReportRequest`):**
  - `datasetVersion`: optional `@Min(0)` (defaults to `dataset.getCurrentVersion()`)
  - `title`: optional `@Size(max = 200)` (defaults to `"InsightFlow Analysis Report - {datasetName}"`)
  - `includeRawStats`: `boolean` (default `true`)
  - `includeInsights`: `boolean` (default `true`)
  - `charts`: optional `List<ReportChartSpecDto>` (`@Size(max = 4)`)
  - `filters`: optional `List<FilterRuleDto>` (`@Size(max = 20)`)
- **PDF Assembly (`app/services/reporting.py`):**
  - **Cover / Metadata Section:** Title, dataset name, dataset version (`v{N}`), generation timestamp, row counts before/after filters, active filters table, column count, duplicate count.
  - **Overview & Column Profile Table:** Column names, detected types, missing counts, unique counts, ID-like status.
  - **Statistical Summary (`includeRawStats == true`):** Numeric statistics (count, missing, mean, median, std, min, Q1, Q3, IQR, max, skewness), categorical top values, and top Pearson correlations (`r`, valid pairs, non-causation note).
  - **Charts Section:** Explicit `charts[]` if non-empty, OR up to 2 automatic default distribution charts (first suitable numeric non-ID column + first suitable categorical column, with explanatory note if unavailable) when `charts[]` is empty and `includeRawStats == true`. Uses shared Matplotlib lock + per-request `Figure`/`FigureCanvasAgg` -> PNG bytes.
  - **Deterministic Insights Section (`includeInsights == true`):** Severity (`CRITICAL`/`WARNING`/`INFO`), escaped title/description/suggestion, columns, evidence summary, plus excluded ID-like column note.
- **Public Response:** `201 Created` returning `ReportSummaryResponse`.

### C. Insight Consistency & `analysis_id` Association Rules
- **Fresh Deterministic Insights Always:** Both `POST /api/v1/datasets/{id}/exports/summary` and `POST /api/v1/datasets/{id}/reports` always compute insights fresh in Python (`insights.generate_insights(...)`) for the **exact requested `(dataset_version, filters)`**.
- **Never Reuse Mismatched Persisted Insights:** Persisted `Insight` rows from an earlier run (e.g., unfiltered vs. filtered) are never silently substituted into exports or PDFs.
- **No Side-Effect `Analysis` Creation:** Exporting or generating a PDF never inserts a new `Analysis` record into `analyses`.
- **Conditional `Report.analysis` Link (`analysis_id`):**
  - When `includeInsights == true`, Spring Boot inspects existing `Analysis` rows of type `INSIGHTS` and status `COMPLETED` for `(datasetId, datasetVersion)` ordered by `startedAt DESC, id DESC`.
  - It compares `analysis.getParametersJson().get("filters")` against the requested `filters` using a deterministic canonical normalizer (treat `null`/missing as empty list `[]`, compare ordered normalized `{column, operator, value}` tuples).
  - **Only** if an existing `COMPLETED INSIGHTS` analysis matches the exact `(datasetId, datasetVersion)` and canonical `filters`, set `Report.analysis` to that latest matching `Analysis`; otherwise (or if `includeInsights == false`), leave **`Report.analysis = null`** (`analysis_id = NULL` in MySQL).

### D. Report History & Download Endpoints
- **`GET /api/v1/reports?datasetId=&page=0&size=20` (`ReportController` with `@Validated`):**
  - Pagination strictly validated: `@Min(0) int page`, `@Min(1) @Max(100) int size` (maximum page size **100**; invalid values return `400 VALIDATION_ERROR`).
  - Optional `datasetId` checked via `datasetService.requireOwnedDataset(datasetId, userId)` (`404` if missing/foreign).
  - Queries `ReportRepository` via JPQL DTO projection (`ReportSummaryResponse`) with an explicit `countQuery` ordered by `r.createdAt DESC, r.id DESC`.
- **`GET /api/v1/reports/{id}/download` (`ReportController`):**
  - Calls `requireRecoveryReady()` (`503 SERVICE_UNAVAILABLE` until startup recovery passes).
  - Looks up `Report` via `reportRepository.findByIdAndUserId(id, userId)` (`404 NOT_FOUND` if absent or belongs to another user).
  - Resolves `{STORAGE_ROOT}/reports/{userId}/{reportId}.pdf` via `StorageService.resolveReportFilePath` (canonical path & symlink checks).
  - **Missing PDF Diagnostic Behavior:** If the `Report` record exists in DB (`200`-eligible owner) but the `.pdf` file is unexpectedly absent on disk, log a structured `ERROR` entry (`reportId`, `userId`, `datasetId`, `datasetVersion`) without exposing server paths in HTTP responses, and return **`500 Internal Server Error` with code `REPORT_FILE_MISSING`** (`"Report PDF file is unexpectedly missing from storage."`).
  - Otherwise streams bytes with `Content-Type: application/pdf`, sanitized ASCII `Content-Disposition: attachment; filename="..."`, `Content-Length`, and `X-Content-Type-Options: nosniff`.

---

## 4. Concurrency, Crash-Safe Persistence, PDF/Matplotlib Safety & Recovery

### 1. Crash-Safe PDF Persistence & Commit-Failure Reconciliation
`ReportService.createReport(datasetId, userId, request)` executes:
1. **Pre-Check (short read-only DB check):** Verify recovery readiness (`503`), verify dataset ownership and `READY` status (`404`/`409`), resolve target `DatasetVersion` (`storedName`) and matching `analysisId` (if `includeInsights == true` and normalized filters match a `COMPLETED INSIGHTS` run). Release DB connection completely.
2. **Python PDF Rendering (outside any DB transaction or lock):** Call `AnalyticsClient.generateReportPdf(...)` (`30s` timeout). Validate response is non-empty, `<= 25 MB`, and begins with `%PDF-` magic bytes; otherwise throw `502`/`504` before touching MySQL or disk.
3. **Explicit `PROPAGATION_REQUIRES_NEW` `TransactionTemplate` Persistence + Isolated Commit Reconciliation (`ReportTransactionHelper.saveAndWriteReportPdf`):**
   - **Why `PROPAGATION_REQUIRES_NEW` `TransactionTemplate` instead of `@Transactional` or `PROPAGATION_REQUIRED`:**
     - In Spring AOP, a commit exception occurs *after* a `@Transactional` method returns, outside its local `try/catch`.
     - Even with `TransactionTemplate.execute(...)`, Spring's default `PROPAGATION_REQUIRED` would join any existing caller transaction, deferring the physical commit until the outer caller exits and bypassing the outer `try/catch`.
     - Configuring **`writeTxTemplate`** explicitly with **`TransactionDefinition.PROPAGATION_REQUIRES_NEW`** guarantees an independent transaction whose physical commit occurs strictly at the boundary of `writeTxTemplate.execute(...)`, so every commit failure is caught reliably by the outer `catch` block.
   - **Inside `writeTxTemplate.execute(...)` (`PROPAGATION_REQUIRES_NEW`):**
     - Acquire `Dataset` row lock via `datasetRepository.findByIdAndUserIdForUpdate(datasetId, userId)` (`LockModeType.PESSIMISTIC_WRITE`).
     - Re-verify `Dataset` still exists (`404` if concurrently deleted), `dataset.getStatus() == DatasetStatus.READY` (`409` if `PROCESSING`), and target `DatasetVersion` is still `READY`.
     - Create `Report` entity (with nullable `analysis`), call **`reportRepository.saveAndFlush(report)`** to obtain MySQL's `AUTO_INCREMENT` `reportId`, and capture `reportId` + target path in an outer holder object.
     - Inside the same open transaction **before commit**, call `storageService.writeReportPdfAtomically(userId, reportId, pdfBytes)`:
       - Verifies `{STORAGE_ROOT}/reports/{userId}` canonically (no symlink escape).
       - Writes bytes to `{STORAGE_ROOT}/reports/{userId}/{reportId}.pdf.tmp-{uuid}`.
       - Atomically moves the temp file (`Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`, falling back to `REPLACE_EXISTING` only if the filesystem rejects `ATOMIC_MOVE`) to `{STORAGE_ROOT}/reports/{userId}/{reportId}.pdf`.
     - If `writeReportPdfAtomically` throws inside the callback: delete any leftover `.tmp-*` or `{reportId}.pdf` quietly in an inner `catch` and rethrow so `writeTxTemplate` rolls back the `Report` insert before commit.
   - **Outside `writeTxTemplate.execute(...)` — `catch (RuntimeException commitEx)`:**
     - When a commit exception occurs *after* `{reportId}.pdf` was written, reconcile against the database inside a dedicated **`reconcileTxTemplate`** configured with **`TransactionDefinition.PROPAGATION_REQUIRES_NEW`** and **`readOnly = true`** calling `reportRepository.existsByIdAndUserId(reportId, userId)` (guaranteeing a brand-new transaction completely isolated from any suspended caller transaction or rollback-only state):
       1. **Confirmed rolled back (`false`):** Database is reachable and proves `(reportId, userId)` does not exist in `reports` -> delete `{STORAGE_ROOT}/reports/{userId}/{reportId}.pdf` quietly and rethrow `commitEx`.
       2. **Confirmed committed (`true`):** Transaction actually committed despite the post-commit exception -> **preserve** `{reportId}.pdf` on disk so no valid report becomes broken (`REPORT_FILE_MISSING`).
       3. **Database unreachable / reconciliation query throws:** Never delete a potentially valid report PDF based on an uncertain commit outcome -> log `WARN` and **preserve** `{reportId}.pdf` on disk so ownership-aware startup recovery (`StorageRecoveryService`) reconciles it safely once DB connectivity returns, then rethrow `commitEx`.

### 2. Coordination Between Report Creation and Dataset Deletion
- **Shared Database-Level Lock (`LockModeType.PESSIMISTIC_WRITE`):**
  - Both `ReportTransactionHelper.saveAndWriteReportPdf(...)` and `DatasetTransactionHelper.deleteDatasetRecord(...)` acquire `datasetRepository.findByIdAndUserIdForUpdate(datasetId, userId)`.
  - Update `DatasetTransactionHelper.deleteDatasetRecord(datasetId, userId)` to:
    1. Lock `Dataset` via `findByIdAndUserIdForUpdate`.
    2. Query `List<Long> reportIds = reportRepository.findIdsByDatasetId(datasetId)` **while holding that `PESSIMISTIC_WRITE` lock** (right before `datasetRepository.delete(dataset)` cascades `reports`).
    3. Delete and flush `Dataset`, returning `reportIds`.
- **Interleaving Guarantees:**
  - **Delete runs first during Python PDF generation:** Python reading `vN.csv` fails (`404`) or finishes before DB commit -> when `saveAndWriteReportPdf` acquires `PESSIMISTIC_WRITE`, `findByIdAndUserIdForUpdate` returns `Optional.empty()` -> throws `404 NOT_FOUND` -> **zero `Report` inserted and zero PDF written**.
  - **Report creation acquires `PESSIMISTIC_WRITE` first:** `saveAndWriteReportPdf` flushes `Report`, writes `{reportId}.pdf`, and commits -> `deleteDatasetRecord` acquires `PESSIMISTIC_WRITE` next, observes `reportId` via `findIdsByDatasetId(datasetId)`, deletes `Dataset` (cascading `Report`), and returns `[..., reportId]` -> `DatasetService.deleteDataset` Step 3 deletes every `{reportId}.pdf` on disk.
  - **Disk Purge Failure Handling on Delete:** If deleting one or more `{reportId}.pdf` files fails after DB commit (e.g., OS handle lock), `DatasetService.deleteDataset` logs `ERROR` and throws `500 STORAGE_CLEANUP_FAILED` (consistent with upload-quarantine purge failure in `DatasetService.java` `#L448-L458`); orphaned `.pdf` files remain isolated safely because DB rows are gone and are cleaned up on next startup recovery.

### 3. PDF Text Safety (ReportLab Markup & Injection Defense)
- All untrusted strings interpolated into ReportLab `Paragraph`s or `Table` cells pass through `escape_pdf_text(value, max_len=...)` in `app/services/reporting.py`:
  - Strip control characters except safe spaces/newlines, escape `&`, `<`, `>` via `xml.sax.saxutils.escape`, normalize newlines cleanly (`\n` -> `<br/>` only *after* escaping untrusted XML tags), and bound overly long strings safely with `"..."`.
  - Applied uniformly to: custom report `title`, `datasetName`, column names, categorical values, filter strings, extreme-value examples, chart titles/axis labels, and insight titles/descriptions/suggestions.

### 4. Matplotlib Thread-Safety & Memory Cleanup
- Never import or call `matplotlib.pyplot` anywhere in `analytics-service`.
- Instantiate per-request `fig = Figure(...)` and `canvas = FigureCanvasAgg(fig)` cleanly inside a `try ... finally` block guarded by a module-level `threading.RLock()` (`_MATPLOTLIB_RENDER_LOCK`).
- Export PNG to `io.BytesIO`, copy `buf.getvalue()`, and explicitly run `fig.clear()` + `buf.close()` inside `finally` so figures and buffers are immediately freed even if rendering fails.

### 5. Ownership-Aware Startup Recovery (`StorageRecoveryService`) & Pagination Limits
- Extend `StorageRecoveryService` startup pass (executed synchronously before Tomcat opens HTTP listeners while `isReady() == false`):
  - Validate canonical containment and reject symbolic links via `StorageService` while scanning `{STORAGE_ROOT}/reports/{dirUserId}/`.
  - Delete any leftover `.tmp-*` staging files from interrupted PDF writes.
  - Query exact `(reportId, userId)` ownership pairs via `ReportRepository.findAllReportOwnershipKeys()` into a `Set<ReportOwnershipKey>`.
  - For each `{reportId}.pdf` inside `{STORAGE_ROOT}/reports/{dirUserId}/`:
    - Verify exact membership `validOwnershipKeys.contains(new ReportOwnershipKey(reportId, dirUserId))`.
    - Delete any `.pdf` file whose `(reportId, dirUserId)` pair is absent from `reports` — **including** a valid `reportId` stored under the **wrong** `userId` directory (`mismatched ownership`) as well as rolled-back/unknown IDs — while keeping the legitimate owner's `{ownerUserId}/{reportId}.pdf` intact.
    - Clean up unexpected non-numeric filenames safely inside `reports/{dirUserId}/` with canonical/symlink safety preserved.
  - Do not silently swallow `reports/` directory listing `IOException`; fail closed (`recoveryComplete = false`) just like `uploads/`/`.ops` recovery.

---

## 5. React Frontend Integration Workflow

1. **`src/api/reportsApi.js`:**
   - Uses existing `apiClient` (preserving Axios auth + 401 handling).
   - `generateDatasetReport(datasetId, payload)` -> `POST /api/v1/datasets/${id}/reports`
   - `listReports({ datasetId, page, size })` -> `GET /api/v1/reports`
   - `downloadReportPdf(reportId, fallbackFilename)` & `exportDatasetSummary(datasetId, { format, datasetVersion, filters })`: call with `responseType: 'blob'`, inspect headers for filename, trigger browser `<a download>` safely, and decode JSON `Blob` error responses on `4xx`/`5xx` via `blob.text()` -> `JSON.parse` so readable backend `ApiError` messages display in `ErrorBanner` / `Toast`.
2. **`src/features/datasets/DatasetReportsTab.jsx` + `DatasetDetailPage.jsx`:**
   - Consumes shared `activeVersion`, `columns`, and active `filters` (`FilterBar`).
   - **Analytical Summary Export Card:** Buttons for **Export CSV Summary** and **Export JSON Summary** for `(activeVersion, filters)`.
   - **PDF Report Builder Card:** Custom title input, `Include Statistical Summary` checkbox, `Include Deterministic Insights` checkbox, optional chart selector (0–4 charts: `bar`, `line`, `histogram`, `scatter`, `pie`, `box`), clear note explaining auto-selected default distribution charts when 0 charts are chosen, **Generate PDF Report** action, loading indicator, and immediate PDF download trigger option.
   - **Dataset Reports History Table:** Uses `DataTable` (`fileName`, `v{datasetVersion}`, size, created timestamp, `Download PDF` button, loading/empty/error + retry states).
3. **`src/features/reports/ReportsPage.jsx`:**
   - Connected paged `DataTable` (`size = 10`, max `100` enforced on backend), clickable dataset links -> `/datasets/{datasetId}`, version badge (`v{datasetVersion}`), size, timestamp, `Download PDF` button, plus `LoadingSkeleton`, `ErrorBanner` retry, and `EmptyState`.

---

## 6. Testing Strategy

1. **Python (`pytest`):**
   - `tests/test_csv_safety.py`: Exact `D13` matrix — native numbers/bools (`-42`, `-3.14`, `0`, `True`, `False`, `None`, `NaN`, `-Inf`), valid finite negative numeric strings unquoted (`"-42"`, `"-3.14159"`, `"-.5"`, `"-1e5"`, `"-1.5E-3"`, `"-1e308"`, `"-0.0"`), **overflowing non-finite negative exponents apostrophe-prefixed** (`"-1e999"` -> `"'-1e999"`, `"-1e309"` -> `"'-1e309"`), all injection payloads prefixed with `'` (`=1+1`, `+1+1`, `@SUM(1,1)`, `-1+1`, `-2*3`, `-A1`, `--5`, `-cmd|' /C calc'!A0`, `" =1+1"`, `"\t=1+1"`, `"\r-1+1"`, `"\n+cmd"`), and non-numeric safe strings unchanged (`"user@example.com"`, `"Item - A"`, `"5 + 3 = 8"`).
   - `tests/test_reports_and_exports.py`:
     - `POST /internal/v1/datasets/{id}/export/summary`: `json` schema & strict finite values (`NaN`/`Inf` -> `null`), `csv` sections + `sanitize_csv_cell` preservation of `-42` / `"-1.5E-3"` and neutralization of `=1+1` / `"-1e999"`, filter application, and ID-column exclusion.
     - `POST /internal/v1/datasets/{id}/report`: Valid `%PDF-` bytes (> 1 KB), automatic 2 default charts when `charts[]` omitted & `includeRawStats == true`, clean explanatory note when numeric/categorical column absent (no failure), explicit `charts[]` priority, **PDF markup/text-safety test** (`<script>alert(1)</script>`, `<b>unclosed`, `<para color="red">x`, `A & B < C > D` in title, dataset name, columns, category values, and insights), **concurrent multi-threaded PDF rendering test** (`ThreadPoolExecutor`, 4 concurrent calls succeeding cleanly with zero errors/leakage), and fresh filter-exact insight computation verification.
2. **Backend H2 MockMvc (`ReportAndExportMockMvcTest.java`):**
   - Crash-safe PDF persistence & `PROPAGATION_REQUIRES_NEW` commit-failure reconciliation:
     - Valid `%PDF-` saved + flushed -> atomic file written -> DB committed.
     - Simulated disk-write `IOException` inside callback rolls back `Report` DB row (`count == 0`, zero `.tmp-*` or `.pdf` left).
     - Simulated transaction-commit failure where isolated `reconcileTxTemplate` (`PROPAGATION_REQUIRES_NEW`) confirms rollback (`existsByIdAndUserId == false`) -> deletes `{reportId}.pdf` cleanly.
     - Simulated transaction-commit failure where `reconcileTxTemplate` fails / DB is unreachable -> **preserves** `{reportId}.pdf` rather than deleting a potentially committed file.
     - **Ambient caller transaction test:** Wrap `saveAndWriteReportPdf` inside an active caller transaction (e.g., via an outer `TransactionTemplate`) and trigger a commit failure -> verify `writeTxTemplate` (`PROPAGATION_REQUIRES_NEW`) still commits independently, triggers outer catch, reconciles cleanly in `reconcileTxTemplate`, and deletes the rolled-back PDF without tainting or reusing the outer transaction.
   - Coordination / Concurrency test: concurrent `createReport` vs `deleteDataset` leaves zero orphan `.pdf` files and zero dangling DB rows (and verifies `404` if delete commits first, or report PDF cleanup if report commits first).
   - `analysis_id` linking: linked ONLY when `(datasetId, datasetVersion)` has an existing `COMPLETED INSIGHTS` `Analysis` with matching canonical `filters`; remains `null` when filters differ or no `INSIGHTS` analysis exists; zero extra `Analysis` rows created by `/reports` or `/exports/summary`.
   - Download & diagnostics: `GET /reports/{id}/download` returns `application/pdf` + `nosniff` + sanitized `Content-Disposition`; unexpected missing `.pdf` on disk logs `ERROR` and returns `500 REPORT_FILE_MISSING`; pagination size `> 100` or `< 1` rejected (`400 VALIDATION_ERROR`).
   - Delete cleanup failure & ownership-aware startup recovery tests:
     - Simulate report-PDF deletion failure during `DELETE /datasets/{id}` returning `500 STORAGE_CLEANUP_FAILED`.
     - Verify `StorageRecoveryService` startup pass preserves valid `reports/{ownerUserId}/{reportId}.pdf`, **deletes mismatched-ownership `reports/{otherUserId}/{reportId}.pdf`**, and deletes orphan `{missingId}.pdf` and `.tmp-*` files while enforcing canonical/symlink checks.
3. **Live MySQL `8.4.9` (`LiveMySqlIT.java`):**
   - Verify `Report` creation (`v1`), `GET /reports`, `GET /reports/{id}/download`, `POST /exports/summary`, `ON DELETE SET NULL` when linked `Analysis` is deleted (keeping report downloadable!), and `Dataset` deletion cascading `reports` rows + removing physical `.pdf` files.
4. **Frontend (`Vitest` + `ESLint` + `Vite build`):**
   - `ReportsPage.test.jsx` + `DatasetReportsTab.test.jsx` covering PDF generation, chart specs, CSV/JSON export triggers, Blob JSON error decoding, loading/empty/retry states, and `App.test.jsx`.
5. **Live 3-Service E2E Verification (`uvicorn :8001` + Spring Boot `:8080` + MySQL `8.4.9`):**
   - Full flow with negative numbers, overflowing negative exponent strings, & formula payload CSV: upload -> clean `v1` -> run Insights -> export CSV & JSON summaries -> generate PDF report -> download from `/reports` -> verify dashboard `totalReports` -> delete dataset cleanly and verify physical `.pdf` removal.

---

## 7. Expected Files to Create or Modify

- **Python (`analytics-service/`):**
  - *Create:* `app/utils/csv_safety.py`, `app/schemas/reports.py`, `app/services/exports.py`, `app/services/reporting.py`, `tests/test_csv_safety.py`, `tests/test_reports_and_exports.py`.
  - *Modify:* `app/routers/datasets.py`.
- **Backend (`backend/`):**
  - *Create:* `report/dto/CreateReportRequest.java`, `report/dto/ReportChartSpecDto.java`, `report/dto/SummaryExportRequest.java`, `report/dto/ReportSummaryResponse.java`, `report/ReportOwnershipKey.java`, `report/ReportTransactionHelper.java`, `report/ReportService.java`, `report/ReportController.java`, `src/test/java/com/insightflow/report/ReportAndExportMockMvcTest.java`.
  - *Modify:* `report/ReportRepository.java`, `common/StorageService.java`, `common/StorageRecoveryService.java`, `client/AnalyticsClient.java`, `dataset/DatasetTransactionHelper.java`, `dataset/DatasetService.java`, `dataset/DatasetController.java`, `src/test/java/com/insightflow/mysql/LiveMySqlIT.java`.
- **Frontend (`frontend/src/`):**
  - *Create:* `api/reportsApi.js`, `features/datasets/DatasetReportsTab.jsx`, `features/reports/ReportsPage.test.jsx`, `features/datasets/DatasetReportsTab.test.jsx`.
  - *Modify:* `features/reports/ReportsPage.jsx`, `features/datasets/DatasetDetailPage.jsx`, `App.test.jsx`.
- **Documentation (only after Phase 8 verification):**
  - `docs/api-contracts.md`, `docs/DECISIONS.md` (`D25`), `docs/checklist.md`, `docs/phase-8-report.md`, `docs/walkthrough-phase-8.md`.

---

## 8. Remaining Risks & Mitigations

- **Windows File Handle Locks During Cleanup:** A virus scanner or preview reader holding `{reportId}.pdf` during `DELETE /datasets/{id}` could block deletion. **Mitigation:** Surface `500 STORAGE_CLEANUP_FAILED` explicitly after DB cascade commits and sweep orphaned `{reportId}.pdf` files safely during ownership-aware `StorageRecoveryService` startup.
- **Large Multi-Chart PDF Latency:** Rendering complex figures could approach the 30s Spring-to-Python timeout under concurrency. **Mitigation:** Cap charts at `4` per PDF, reuse deterministic `charts.py` sampling (`2,000` scatter points, `500` line buckets), and guard Matplotlib cleanly with `_MATPLOTLIB_RENDER_LOCK` + immediate figure/buffer disposal.
- **No Unresolved Scope Questions:** All Phase 8 scope decisions and technical safeguards above are now unified. Ready for final review and explicit implementation approval.
