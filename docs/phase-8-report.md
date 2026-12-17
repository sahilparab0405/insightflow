# InsightFlow – Phase 8 Report (Reporting & Exports)

**Date:** 2026-12-17  
**Status:** Implemented & Verified (awaiting user review before Phase 9)  
**Scope:** Downloadable PDF report generation (`matplotlib` + `reportlab`), strict `D12`/`D13` CSV & JSON analytical summary exports, crash-safe Spring Boot `PROPAGATION_REQUIRES_NEW` persistence & commit-failure reconciliation, lock-coordinated dataset deletion cleanup, ownership-aware startup report recovery, and connected React Reports UI.

---

## 1. Summary of Files Created & Modified

### Python Analytics Service (`analytics-service/`)
- **Created:**
  - `app/utils/csv_safety.py`: Shared `sanitize_csv_cell(value)` neutralizing formula prefixes (`=`, `+`, `-`, `@`, `\t`, `\r`, `\n`) without corrupting native numbers or finite negative numeric strings (`"-42"`, `"-1.5E-3"`, `"-1e308"`), while quoting overflowing non-finite strings (`"-1e999"`, `"-1e309"`).
  - `app/schemas/reports.py`: Pydantic contracts for `ReportChartSpecSchema`, `InternalExportSummaryRequest`, and `InternalReportRequest`.
  - `app/services/exports.py`: Deterministic CSV (`PROFILE`, `NUMERIC_STATS`, `CATEGORICAL_STATS`, `CORRELATION`, `INSIGHT`) and strict finite JSON (`sanitize_json_value`) summary export builders.
  - `app/services/reporting.py`: ReportLab PDF report builder with `escape_pdf_text()` markup escaping, object-oriented Matplotlib (`Figure` + `FigureCanvasAgg`) chart rendering protected by `_MATPLOTLIB_RENDER_LOCK`, and deterministic up-to-2 automatic default chart selection when `charts[]` is omitted and `include_raw_stats=true`.
  - `tests/test_csv_safety.py`, `tests/test_reports_and_exports.py`: Unit, API, markup-escaping, missing-column default-chart, and concurrent PDF generation tests.
- **Modified:**
  - `app/routers/datasets.py`: Added `POST /internal/v1/datasets/{dataset_id}/export/summary` and `POST /internal/v1/datasets/{dataset_id}/report`.

### Spring Boot Backend (`backend/`)
- **Created:**
  - `src/main/java/com/insightflow/report/ReportOwnershipKey.java`
  - `src/main/java/com/insightflow/report/dto/ReportChartSpecDto.java`
  - `src/main/java/com/insightflow/report/dto/CreateReportRequest.java`
  - `src/main/java/com/insightflow/report/dto/SummaryExportRequest.java`
  - `src/main/java/com/insightflow/report/ReportTransactionHelper.java`: Uses separate `writeTxTemplate` (`PROPAGATION_REQUIRES_NEW`) and `reconcileTxTemplate` (`PROPAGATION_REQUIRES_NEW`, `readOnly = true`) with `PESSIMISTIC_WRITE` dataset locking.
  - `src/main/java/com/insightflow/report/ReportService.java`
  - `src/test/java/com/insightflow/report/ReportAndExportMockMvcTest.java`
- **Modified:**
  - `src/main/java/com/insightflow/report/dto/ReportSummaryResponse.java` (added `datasetName`)
  - `src/main/java/com/insightflow/report/ReportRepository.java` (added `existsByIdAndUserId`, `findIdsByDatasetId`, `findAllReportOwnershipKeys`, `findSummaryPage`)
  - `src/main/java/com/insightflow/report/ReportController.java` (added dataset-filtered `@Min(1) @Max(100)` pagination, `GET /api/v1/reports/{id}/download`, preserved `GET /api/v1/reports/{id}`)
  - `src/main/java/com/insightflow/analysis/AnalysisRepository.java`
  - `src/main/java/com/insightflow/client/AnalyticsClient.java`
  - `src/main/java/com/insightflow/common/StorageService.java` (atomic report PDF write, resolve, delete, directory listing with symlink/root checks)
  - `src/main/java/com/insightflow/common/StorageRecoveryService.java` (`reconcileReportStorageStrict` validating exact `(reportId, userId)` ownership keys and cleaning leftover `.tmp-*` files)
  - `src/main/java/com/insightflow/dataset/DatasetTransactionHelper.java` & `DatasetService.java` (captured `reportIds` under `PESSIMISTIC_WRITE` prior to cascade delete and purged PDFs post-commit)
  - `src/main/java/com/insightflow/dataset/DatasetController.java` (`POST /api/v1/datasets/{id}/reports`, `POST /api/v1/datasets/{id}/exports/summary`)
  - `src/test/java/com/insightflow/mysql/LiveMySqlIT.java`

### React Frontend (`frontend/`)
- **Created:**
  - `src/api/reportsApi.js`
  - `src/features/datasets/DatasetReportsTab.jsx`
  - `src/features/reports/ReportsPage.test.jsx`, `src/features/datasets/DatasetReportsTab.test.jsx`
- **Modified:**
  - `src/features/reports/ReportsPage.jsx`
  - `src/features/datasets/DatasetDetailPage.jsx`
  - `src/App.test.jsx`

### Documentation
- `docs/DECISIONS.md` (`D25`), `docs/api-contracts.md`, `docs/checklist.md`, `docs/phase-8-report.md`, `docs/walkthrough-phase-8.md`.

---

## 2. Key Implementation Decisions & Deviations

- **Strict Adherence to Approved Plan (`docs/phase-8-implementation-plan.md`):** Zero new dependencies, zero schema/Flyway migrations, and strictly `D12` summary exports (no `/exports/data`).
- **Minor Existing Scaffold Preserved:** `ReportController.java` already contained `GET /api/v1/reports/{id}` from earlier scaffolding; preserved it inside `ReportService.getReport` (`@Transactional(readOnly = true)`) alongside `GET /api/v1/reports/{id}/download` so existing security tests remain untouched.
- **Browser & JSDOM Blob Error Parsing:** `extractApiErrorMessage` checks `blob.text()`, falls back cleanly to `window.FileReader` / `globalThis.Response` when `Blob.prototype.text` is unavailable in JSDOM, ensuring failed binary downloads surface readable JSON error messages in both Vitest and browsers.

---

## 3. Verification Results

| Suite | Scope | Result |
|---|---|---|
| Python `pytest -v` (`analytics-service`) | 37 tests (`test_csv_safety.py`, `test_reports_and_exports.py`, + Phase 4–6 suites) | **37 passed, 0 failed** |
| Backend H2 (`.\mvnw.cmd test`) | 41 tests (`ReportAndExportMockMvcTest` [9], + Phase 3–7 suites) | **41 passed, 0 failed, 0 errors, 0 skipped** |
| Live MySQL `8.4.9` (`.\mvnw.cmd test -Dtest=LiveMySqlIT`) | Full Flyway `V1` validation, JPA `validate`, Phase 3–8 E2E incl. `ON DELETE SET NULL` & `Dataset` cascade PDF deletion | **1 passed, 0 failed, 0 errors, 0 skipped** |
| Frontend (`npm test -- --run`, `npm run lint`, `npm run build`) | 10 test files / 31 tests (`ReportsPage.test.jsx`, `DatasetReportsTab.test.jsx`, `App.test.jsx`, + Phase 2–7 suites), ESLint, Vite 7 build | **31 passed**, ESLint **0 errors/warnings**, Vite build **succeeded (`dist/` built in 8.24s)** |
| Live 3-Service E2E (`uvicorn :8001` + Spring Boot `mysql` `:8080` + MySQL `8.4.9`) | Live register -> upload CSV (`-42`, `=1+1`, `-1e999`, `=cmd\|calc`, `-1.5E-3`) -> clean `v1` -> insights -> CSV & JSON summary export -> PDF report generation (`64,085` bytes) -> `/reports` & `/download` & `/dashboard/summary` `totalReports=1` -> delete dataset (`totalReports=0`) | **Passed** |

---

## 4. Known Limitations

- Single-instance MVP assumption remains active for startup storage recovery (`StorageRecoveryService` reconciles local `STORAGE_ROOT` at startup before HTTP listeners open).
- Large multi-chart datasets rely on `ANALYTICS_TIMEOUT` (`30s`) bounded by max 4 charts per PDF, `2,000` sampled scatter points, and `500` line buckets.
