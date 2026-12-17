# InsightFlow – Phase 9 Report (Testing, Refinement & Quality Assurance)

**Date:** 2026-12-17  
**Status:** Implemented & Verified (awaiting user / ChatGPT review before Phase 10)  
**Scope:** Critical bugfixes (`C1`, `C2`, `C3`), High-priority single-pass export optimization & 10,000-row benchmarks (`H1`), theme-aware PNG export backgrounds (`H2`), explicit security/validation boundary tests (`H3`), keyboard & ARIA accessibility improvements (`H4`), Medium dataset pagination delete fix (`M1`), and full-stack live responsive + Dark/Light theme verification at `1280px`, `768px`, and `375px` (`M2`).

---

## 1. Summary of Implemented Items & Changed Files

### Critical (`C1`–`C3`)
- **C1 (`FilterBar` prop mismatch in Reports tab):**
  - `frontend/src/features/datasets/DatasetReportsTab.jsx`: Replaced mismatched `onChange={onFiltersChange}` on `<FilterBar>` with `onAddFilter`, `onRemoveFilter`, and `onClear` handlers mapped to `onFiltersChange`.
  - `frontend/src/features/datasets/DatasetReportsTab.test.jsx`: Added regression tests verifying filter addition, removal, clearing, and updated-filter + active-version propagation into both CSV summary export (`exportDatasetSummary`) and PDF report generation (`generateDatasetReport`).
- **C2 (Spring Boot MVC exception handling):**
  - `backend/src/main/java/com/insightflow/common/GlobalExceptionHandler.java`: Added `@ExceptionHandler` methods for `MissingServletRequestParameterException` (`400 VALIDATION_ERROR`), `MissingServletRequestPartException` (`400 VALIDATION_ERROR`), `HttpRequestMethodNotSupportedException` (`405 METHOD_NOT_ALLOWED`), and `NoResourceFoundException` (`404 NOT_FOUND`) using the standard `ApiError` envelope.
- **C3 (FastAPI validation & fallback exception handling):**
  - `analytics-service/app/main.py`: Added `@app.exception_handler(RequestValidationError)` (`422 VALIDATION_ERROR`) and `@app.exception_handler(Exception)` (`500 INTERNAL_ERROR`) returning `{ timestamp, status, code, message, details[] }`, while keeping domain `HTTPException` responses untouched.

### High (`H1`–`H4`)
- **H1 (Single-pass CSV parsing for exports & PDFs + 10k benchmarks):**
  - `analytics-service/app/services/filtering.py`, `profiling.py`, `statistics.py`, `insights.py`, `charts.py`: Added optional internal pass-through parameters (`parsed_csv`, `column_meta`, `type_cache`/`column_types`, `filtered_df`) without breaking existing default function signatures or skipping analytical calculations.
  - `analytics-service/app/services/exports.py` & `analytics-service/app/services/reporting.py`: Updated `build_summary_export` and `build_pdf_report` to parse, profile, and filter the CSV once per request and share cached data structures across statistics, insights, and Matplotlib charts.
  - `analytics-service/tests/test_performance_benchmarks.py`: Added single-pass parsing verification (`parse_and_validate_csv` call count `== 1` on multi-chart PDF reports and summary exports) and warm 10,000-row performance benchmarks.
- **H2 (Theme-aware PNG chart export background):**
  - `frontend/src/utils/chartExport.js`: Added exported `resolveChartExportBackground()`, returning `#111827` when `document.documentElement.classList.contains('dark')` is true and `#ffffff` in Light mode, applied in `exportChartContainerAsPng`.
  - `frontend/src/components/Components.test.jsx`: Added unit test verifying Light (`#ffffff`) and Dark (`#111827`) background resolution.
- **H3 (Security & validation boundary tests):**
  - `backend/src/test/java/com/insightflow/security/SecurityChecksTest.java`: Added 5 integration tests covering expired and tampered JWT tokens (`401 UNAUTHORIZED`), CORS preflight (`http://localhost:5173` allowed vs `https://evil.example` without `Access-Control-Allow-Origin`), missing multipart part (`400`), missing required `@RequestParam` via a test-scoped controller against `GlobalExceptionHandler` (`400 VALIDATION_ERROR`, noting all production endpoints declare optional or defaulted `@RequestParam` parameters), unsupported HTTP method (`405`), unknown endpoint (`404`), non-existent UUID (`404`), malformed UUID segment (`400`), encoded path-traversal URI (`%2e%2e%2f%2e%2e%2fetc%2fpasswd` rejected with HTTP `400` by Spring Security `StrictHttpFirewall` before MVC routing without filesystem access), `.exe` / empty CSV upload rejection (`400`), and `/v3/api-docs` availability (`200`).
  - `analytics-service/tests/test_phase9_validation_and_errors.py`: Added 3 tests covering FastAPI `422` validation and `500` error envelopes, exact `100` vs `101` column bounds, and `date_range`, `between`, `in_list`, and unknown-column filter boundaries.
- **H4 (Keyboard accessibility & ARIA labels):**
  - `frontend/src/components/ConfirmDialog.jsx`: Added `Escape` key handler calling `onCancel` while open and `autoFocus` on Cancel button.
  - `frontend/src/components/Sidebar.jsx`: Added `Escape` key handler calling `onClose` while mobile drawer `isOpen` is true.
  - `frontend/src/components/FilterBar.jsx`: Derived `effectiveColumn` so `<select>` and `handleSubmit` automatically bind to the first loaded column when columns arrive asynchronously.
  - `frontend/src/components/ChartCard.jsx`: Added `role="img"` and `aria-label={title}` to the rendered chart wrapper.
  - `frontend/src/components/Components.test.jsx` & `frontend/src/App.test.jsx`: Added regression tests for `ConfirmDialog` focus/Escape, `ChartCard` role/label, async `FilterBar` column selection, and `Sidebar` Escape dismissal.

### Medium (`M1`–`M2`)
- **M1 (Dataset pagination clamp on delete):**
  - `frontend/src/features/datasets/DatasetsPage.jsx`: When deleting the last remaining dataset on `page > 0`, decrement `page` (`page - 1`) instead of leaving the user stranded on an empty page.
  - `frontend/src/features/datasets/DatasetsPage.test.jsx`: Added test confirming navigation back from page 1 to page 0 after deleting page 1's sole dataset.
- **M2 (Live responsive & theme verification + live-resize grid fix):**
  - During live browser verification at `375x812`, dynamically shrinking `/dashboard` from `768x1024` down to `375x812` without reload exposed a `344px` horizontal overflow caused by CSS Grid tracks (`min-width: auto`) holding onto Recharts SVG widths.
  - Applied `min-w-0` on `ChartCard.jsx` (`<section>` and chart container) and `DashboardPage.jsx` (`h-64`, `h-56`, `Quick Upload`, and `Recent Datasets` grid panels). Re-testing confirmed `0px` horizontal overflow (`horizScrollDelta = 0`) across both fresh renders and live `768px -> 375px` shrinks.

---

## 2. Verification Results

### Suite Summary
| Check | Command | Scope | Result |
|---|---|---|---|
| Python `pytest` + Benchmarks | `.\.venv\Scripts\python.exe -m pytest -v -s` | Phase 4–8 suites + `test_phase9_validation_and_errors.py` + `test_performance_benchmarks.py` | **41 passed, 0 failed** (`7.04s`; 1 warning: `StarletteDeprecationWarning` from Starlette `testclient` / `httpx`) |
| Spring Boot H2 suite | `.\mvnw.cmd test` | 16 test classes (`SecurityChecksTest` [5], Auth, Dataset, Cleaning, Insights, Reports, Repository) | **46 passed, 0 failed, 0 errors, 0 skipped** (`36.138s`) |
| Live MySQL `8.4.9` integration | `.\mvnw.cmd test -Dtest=LiveMySqlIT` | Flyway `V1` validation, JPA `ddl-auto=validate`, live MySQL E2E & FK cascade checks | **1 passed, 0 failed, 0 errors, 0 skipped** (`18.952s`) |
| Frontend unit/component tests | `npm test -- --run` | 10 Vitest files (`DashboardPage`, `DatasetsPage`, `DatasetReportsTab` [5], `Components` [7], `App`, `Auth`, `Reports`, `Phase5`, `Phase6`, `client`) | **36 passed, 0 failed** (`7.84s`) |
| Frontend lint | `npm run lint` | ESLint across `frontend/` | **0 errors, 0 warnings** |
| Frontend production build | `npm run build` | Vite `7.3.8` (`750 modules transformed`) | **Succeeded in `6.62s`** (`dist/assets/index-BD1GWF38.css 18.36 kB`, `dist/assets/index-Cmpo89-C.js 844.87 kB`; pre-existing chunk size warning `> 500 kB`, code splitting deferred per scope) |
| Live 3-service E2E + responsive browser QA (`M2`) | Python `:8001` + Spring Boot `mysql` `:8080` + MySQL `8.4.9` + Vite `:5173` | Full UI flow (register, upload `sample-sales.csv`, Preview, Profile, Cleaning v0→v1, EDA+Chart PNG export, Insights, Reports FilterBar/CSV/JSON/PDF, Dark & Light modes, drawer Escape dismissal, delete cleanup) at `1280x800`, `768x1024`, `375x812` | **Passed**, zero console/page errors, zero unexpected HTTP `>= 400`, **0px horizontal overflow** after `min-w-0` fix (including live `768 -> 375` resize) |

### 10,000-Row Performance Benchmarks (`test_performance_benchmarks.py`, warm timing)
- **Profile (10,000 rows, 8 columns):** `0.152s` *(target `< 3.0s`)*
- **EDA (statistics + correlations + default distribution):** `0.260s` *(target `< 2.0s`)*
- **Chart (aggregated bar chart):** `0.057s` *(target `< 2.0s`)*
- **Analytical Summary CSV Export (single-pass):** `0.485s`
- **Multi-Section PDF Report (`matplotlib` + `reportlab`, single-pass):** `0.810s`

### Live Responsive & Theme Measurements (`M2`)
- **Desktop `1280x800` (Dark & Light):** `/dashboard`, `/datasets`, `/datasets/:id` — `horizScrollDelta = 0px` in both themes.
- **Tablet `768x1024` (Light & Dark):** `/dashboard`, `/datasets`, `/datasets/:id`, navigation drawer open & Escape close — `horizScrollDelta = 0px` in both themes.
- **Mobile `375x812` (Dark & Light):**
  - Fresh navigation (`/dashboard`, `/datasets`, `/datasets/:id`, drawer open & Escape close) — `horizScrollDelta = 0px` in both themes; wide data tables scroll within internal `overflow-x-auto` containers.
  - Live viewport shrink `768x1024 -> 375x812` without reload on `/dashboard`: prior to fix `horizScrollDelta = 344px`; **after `min-w-0` fix**, `.recharts-responsive-container` scaled cleanly from `663.2px` to `286.4px` (`svg.recharts-surface` `663px -> 286px`) with `horizScrollDelta = 0px`.

---

## 3. Known Limitations & Notes

- **Chunk Size Warning (`vite build`):** Vite reports the main JS bundle at `844.87 kB` (`> 500 kB`); route-based `React.lazy` code splitting was intentionally excluded from Phase 9 approved scope.
- **Starlette Deprecation Warning:** Python `pytest` emits 1 `StarletteDeprecationWarning` internal to FastAPI/Starlette multipart parsing and does not affect request handling or tests.
- **Registration Redirect Target:** During live E2E testing, submitting `/register` redirected cleanly into the authenticated app at `/datasets` (existing AuthContext/RegisterPage navigation behavior preserved).
- **Phase 10 Work Untouched:** Git repository setup (`git init`), finalized `README.md`, Postman/`.http` collections, and documentation cleanup remain reserved for Phase 10.
