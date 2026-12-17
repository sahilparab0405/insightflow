# InsightFlow – Phase 7 Report (Dashboard Integration)

**Date:** 2026-12-16  
**Status:** Phase 7 Implemented & Verified (Awaiting Review & Phase 8 Approval)  
**Scope:** Live database-backed `GET /api/v1/dashboard/summary`, enhanced filterable `GET /api/v1/analyses`, connected React Overview (`DashboardPage.jsx`) with live KPIs, breakdown charts, stay-in-place Quick Upload, recent datasets, filterable activity table, active-version findings, plus H2, MySQL `8.4.9`, Vitest, ESLint, Vite build, and live 3-service E2E tests.

---

## 1. What Was Implemented

### Spring Boot Backend (`backend/`)
- **`dashboard/` (`DashboardController.java`, `DashboardService.java`, `DashboardSummaryResponse.java`):**
  - Exposes `GET /api/v1/dashboard/summary` secured by JWT and strictly scoped to `@AuthenticationPrincipal UserPrincipal`.
  - Computes real counts directly from MySQL (`@Transactional(readOnly = true)`):
    - `totalDatasets` (`READY` datasets count)
    - `totalRecords` (`COALESCE(SUM(d.rowCount), 0)` across active versions of `READY` datasets)
    - `totalAnalyses` (`COMPLETED` analyses count)
    - `totalReports` (`ReportRepository.countByUserId`, `0` until Phase 8 reports are generated)
    - `analysisBreakdown` (real `GROUP BY a.type` counts across all 5 `AnalysisType` entries)
    - `totalInsights`, `insightSeverityBreakdown` (`{ critical, warning, info }`), and `recentInsights` (up to 5 items ordered by parent analysis `startedAt DESC`, `analysis.id DESC`, `insight.id DESC`).
  - Resolves `latestActiveInsightAnalysisIds` purely database-side via `AnalysisRepository.findLatestActiveInsightAnalysisIds` using a standard JPQL `NOT EXISTS` anti-join across `READY` datasets matching `a.datasetVersion = d.currentVersion` and `(startedAt DESC, id DESC)`, ensuring repeated insight runs never multiply counts and active-version switching (`v0` ↔ `v1`) updates dashboard findings immediately while preserving history.
  - Fetches `recentInsights` via to-one `@ManyToOne` `JOIN FETCH` on `Insight.analysis` and `Insight.dataset` (`List<Insight>` with `PageRequest.of(0, 5)`), avoiding both collection-fetch pagination (`HHH90003004`) and `N+1` queries.
- **Enhanced Analysis History (`AnalysisRepository.java`, `AnalysisController.java`, `AnalysisSummaryResponse.java`):**
  - Added optional `type` (`AnalysisType`) and `status` (`AnalysisStatus`) query filters alongside `datasetId`, returning `datasetFilename` via JPQL DTO constructor projection (`findSummaryPage`) with an explicit `countQuery` and deterministic `(startedAt DESC, id DESC)` tie-breaking.
  - Preserved strict ownership (`404 NOT_FOUND` on foreign/missing `datasetId`, `400 VALIDATION_ERROR` on invalid enum parameters, `401 UNAUTHORIZED` when unauthenticated).
- **Updated Repositories (`DatasetRepository.java`, `InsightRepository.java`, `ReportRepository.java`, `Analysis.java`):**
  - Added scoped read-only aggregate and top-N projection queries cleanly with zero Flyway schema changes or extra dependencies.

### React Frontend (`frontend/`)
- **`src/api/dashboardApi.js`:** Added `getDashboardSummary()` and `listAnalyses({ datasetId, type, status, page, size })`.
- **`src/components/UploadDropzone.jsx`:** Resets `e.target.value = ''` inside `<input type="file" onChange>` after capturing the selected file so re-selecting the exact same file path triggers `onChange`.
- **`src/features/dashboard/DashboardPage.jsx`:**
  - Replaced all Phase 1–2 `"—"` placeholders and quick-check toast stubs with live backend integration:
    - **KPI Strip (`StatCard` x 4):** `Total Datasets`, `Total Records`, `Completed Analyses`, `Generated Reports` (rendering real `0`s for fresh users and skeleton shimmers during loading).
    - **Live Breakdown Charts (`Recharts` inside `ChartCard`):** *Analyses by Type* (`BarChart`) and *Active Insights by Severity* (`PieChart` + counts), passing `loading`, `error`, `onRetry`, and `isEmpty` props directly to `ChartCard` so `Export PNG` hides automatically whenever charts are loading, errored, or empty.
    - **Quick Upload (`UploadDropzone`):** Clears prior `lastUploaded` and `uploadError` at upload start, uploads CSV files via `uploadDataset(file, setUploadProgress)`, stays on `/dashboard`, shows progress percentage, toast confirmation, and a direct `<Link to="/datasets/{id}">Open Dataset →</Link>` banner, resets activity pagination atomically via `analysesQuery` (`page: 0`, `refreshTick`), and reloads summary + dataset filter options.
    - **Race Protection (`useRef` Sequence Guards):** `loadSummary` (`latestSummaryReqIdRef`), `loadDatasetOptions` (`latestDatasetOptionsReqIdRef`, checked after page `0` and every subsequent page loop), and `loadAnalyses` (`latestAnalysesReqIdRef`) each invalidate older overlapping requests so stale responses or errors cannot overwrite newer data, error, or loading states.
    - **Recent Datasets & Filterable Activity History:** Links directly into `/datasets/{id}`; loads all ready dataset filter options cleanly across `GET /api/v1/datasets` pages (`size=100` loop over `totalPages`) with explicit `Dataset filter unavailable` `ErrorBanner` + retry state; filters `GET /api/v1/analyses` by Dataset, Type, and Status with server pagination (`DataTable`).
    - **Latest Active-Version Insights:** Renders severity badges, associated column pills (or `"Dataset-wide (all columns)"` when empty), suggestions, and dataset links.
- **Updated Tests (`src/features/dashboard/DashboardPage.test.jsx`, `src/App.test.jsx`):** Verified `Export PNG` hiding during loading/error/empty states, live populated metrics, multi-page dataset options and error/retry, Quick Upload from `page > 0` without stale overwrite, summary & multi-page dataset-options request-race hardening (including loading and error state control), progress indicator, cleared success banner on failed retry, re-selecting the same CSV file, `columns` vs dataset-wide pill rendering, and analyses pagination/retry.

### Documentation Updates
- Updated [DECISIONS.md](DECISIONS.md) (`D24`), [api-contracts.md](api-contracts.md), and [checklist.md](checklist.md).
- Created [phase-7-report.md](phase-7-report.md) and [walkthrough-phase-7.md](walkthrough-phase-7.md).

---

## 2. Verification & Test Results

- **Backend H2 & Unit Tests (`backend\mvnw.cmd test`):**
  - **`Tests run: 32, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)**, with zero `HHH90003004` Hibernate warnings, including 4 comprehensive suites in `DashboardAndAnalysesMockMvcTest.java`.
- **Live MySQL `8.4.9` Integration (`backend\mvnw.cmd test "-Dtest=LiveMySqlIT"`):**
  - **`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)** verifying empty/active-version switching (`v0` ↔ `v1`), filtered `GET /api/v1/analyses` against MySQL `8.4.9`, and cascade reset to `0` after dataset deletion.
- **Frontend (`frontend\`):**
  - `npm test -- --run`: **8 test files passed (`26 passed`)**, including 8 tests in `DashboardPage.test.jsx`.
  - `npm run lint`: Passed (`0` errors).
  - `npm run build`: Built cleanly (`dist/` bundle via Vite `v7.3.8`).
- **Live 3-Service E2E Verification (`uvicorn` `8001` + Spring Boot `mysql` profile `8080` + MySQL `8.4.9`):**
  - Verified empty `0`s → Quick Upload CSV (`1` dataset, `5` records, `1` analysis) → repeated `INSIGHTS` runs on `v0` (`totalInsights` stayed accurate without doubling) → `clean` + switch active version to `v1` (`totalRecords=4`, `totalInsights=0`) → filtered `GET /api/v1/analyses` (`totalElements=2`, `datasetFilename` present) → `DELETE` dataset returning dashboard cleanly to all `0`s.

---

## 3. Known Limitations & Next Phase Readiness
- `totalReports` accurately reads `0` from `reports` until Phase 8 introduces PDF report generation (`POST /api/v1/datasets/{id}/reports`).
- Phase 7 is complete and verified; Phase 8 (**Reporting & Exports**) awaits explicit user review and approval.
