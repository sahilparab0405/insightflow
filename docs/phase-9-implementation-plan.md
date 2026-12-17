# InsightFlow – Phase 9 Implementation Plan (Testing, Refinement & Quality Assurance)

**Date:** 2026-12-17  
**Status:** Phase 9 Planning Only (No source code, tests, dependencies, schemas, or existing documentation modified)  
**Scope:** End-to-end bug fixing, error-contract consistency, Python 10,000-row performance benchmarking & single-pass parse optimization, comprehensive security & edge-case tests, UI accessibility/theme/responsive refinement, and final cross-service verification against the Master Prompt (Sections 5, 10, 15, 16, 17, 20).

---

## 1. Workspace Inspection Findings (Actual Codebase State)

An inspection of the live repository (`analytics-service/`, `backend/`, `frontend/`, `.gitignore`, `.env.example`, `README.md`, `sample-datasets/`, and `docs/`) confirmed:
- **Core Functionality (Phases 1–8) Is Connected & Working:** All three runtime tiers, MySQL `8.4.9` Flyway `V1` baseline, auth/ownership (`404`), versioned cleaning, EDA/charts, deterministic insights, dashboard aggregation, and PDF/CSV/JSON reporting pass current tests with zero TODO/coming-soon/stale-phase placeholders in source code.
- **Concrete Defects & Gaps Identified:** Inspection uncovered **3 Critical**, **4 High**, **3 Medium**, and **3 Optional** items that directly affect correctness, API error-contract consistency, 10,000-row latency targets, accessibility, and repo readiness.

---

## 2. Prioritized Issues, Risks & Proposed Fixes

### CRITICAL Priority (Must Fix in Phase 9)

#### C1. Broken `FilterBar` Props in `DatasetReportsTab.jsx`
- **Where:** `frontend/src/features/datasets/DatasetReportsTab.jsx` (`#L183`) vs. `frontend/src/components/FilterBar.jsx` (`#L14`)
- **Finding:** `FilterBar` requires `onAddFilter`, `onRemoveFilter`, and `onClear` (correctly used in `DatasetEdaTab.jsx` and `DatasetInsightsTab.jsx`), but `DatasetReportsTab.jsx` passes `onChange={onFiltersChange}` which `FilterBar` ignores. As a result, adding, removing, or clearing filters inside the **Reports** tab has zero effect on UI filter state or exported reports.
- **Proposed Fix:** Pass `onAddFilter={(f) => onFiltersChange?.([...filters, f])}`, `onRemoveFilter={(idx) => onFiltersChange?.(filters.filter((_, i) => i !== idx))}`, and `onClear={() => onFiltersChange?.([])}` cleanly in `DatasetReportsTab.jsx`.
- **Verification:** Add a Vitest interaction test in `DatasetReportsTab.test.jsx` that adds and removes a filter via `FilterBar` and asserts `exportDatasetSummary` and `generateDatasetReport` send the updated filter list.

#### C2. Unhandled Spring MVC Exceptions Returning `500 INTERNAL_ERROR` Instead of `400`/`404`/`405`
- **Where:** `backend/src/main/java/com/insightflow/common/GlobalExceptionHandler.java` (`#L18-L83`)
- **Finding:** Missing required query params (`MissingServletRequestParameterException`), wrong HTTP methods (`HttpRequestMethodNotSupportedException`), and non-existent routes (`NoResourceFoundException`) are not explicitly mapped and fall through to `@ExceptionHandler(Exception.class)`, returning HTTP `500 INTERNAL_ERROR` (`"An unexpected internal error occurred."`) instead of clear `400`/`405`/`404` `ApiError` JSON responses.
- **Proposed Fix:** Add explicit `@ExceptionHandler` methods in `GlobalExceptionHandler.java` returning standard `{ timestamp, status, code, message, details[] }` envelopes for `MissingServletRequestParameterException` (`400 VALIDATION_ERROR`), `HttpRequestMethodNotSupportedException` (`405 METHOD_NOT_ALLOWED`), and `NoResourceFoundException` (`404 NOT_FOUND`).
- **Verification:** Add MockMvc tests asserting `400`, `405`, and `404` standard JSON error envelopes with zero stack traces leaked.

#### C3. Python FastAPI Validation / Error Envelope Alignment
- **Where:** `analytics-service/app/main.py` (`#L40-L60`)
- **Finding:** Master Prompt Section 10 specifies `{ timestamp, status, code, message, details[] }` across all services, yet `analytics-service/app/main.py` has no global handlers for `RequestValidationError` (Pydantic `422`), `HTTPException`, or unhandled `Exception`—emitting FastAPI's raw `{"detail": [...]}` format on internal schema errors.
- **Proposed Fix:** Register exception handlers in `main.py` for `RequestValidationError` (`400` or `422` with `code: "VALIDATION_ERROR"`, readable field details in `details[]`), `HTTPException` (preserving existing `detail.code`/`detail.message` in `{"timestamp", "status", "code", "message", "details"}` plus backward-compatible handling in `AnalyticsClient.mapPythonError`), and unexpected `Exception` (`500 INTERNAL_ERROR`, generic safe message, no tracebacks).
- **Verification:** Add FastAPI pytest assertions verifying `{ timestamp, status, code, message, details[] }` on invalid payloads, missing auth key, and invalid CSVs.

---

### HIGH Priority (Performance, Security, Theme Legibility & Accessibility)

#### H1. Redundant Multi-Pass CSV Parsing During Exports & PDF Reports + 10k-Row Performance Benchmarks
- **Where:** `analytics-service/app/services/exports.py` (`#L18-L62`), `reporting.py` (`#L230-L315`), `profiling.py`, `statistics.py`, `charts.py`, `insights.py`
- **Finding:** `build_summary_export()` and `build_pdf_report()` separately call `profile_dataset()`, `compute_eda()`, `generate_insights()`, and up to 4× `build_chart_data()`, each of which independently runs `parse_and_validate_csv()` (`_stream_validate()` + `pd.read_csv()`) and `detect_column_type()` over every column. A single PDF report can re-parse a 10,000–100,000 row CSV **up to 7 times** sequentially, creating unnecessary CPU/memory load toward the Section 5 / `D10` latency targets (10,000-row profile < 3s, EDA/charts < 2s, all calls < 30s).
- **Proposed Fix:** Factor an internal `parsed_csv` / `column_meta` pass-through parameter cleanly (default `None` so every existing public function/test signature remains 100% compatible) so `exports.py` and `reporting.py` stream-validate, parse into `DataFrame`, and detect column types **once per request**.
- **Verification:** Add deterministic **10,000-row benchmark tests** in `analytics-service/tests/test_performance_benchmarks.py` measuring warm timing for:
  - `profile_dataset()` (< 3.0s target)
  - `compute_eda()` (< 2.0s target)
  - `build_chart_data()` (< 2.0s target)
  - `build_pdf_report()` & `build_summary_export()` (comfortably well within the 30s synchronous budget)

#### H2. Light-Mode PNG Chart Export Background Defect (`chartExport.js`)
- **Where:** `frontend/src/utils/chartExport.js` (`#L24-L26`)
- **Finding:** `exportChartContainerAsPng()` hardcodes `ctx.fillStyle = '#111827';` even when Light Mode is active, producing dark-mode PNG backgrounds in Light Mode and risking low-contrast text where Recharts styles reference CSS variables (`var(--color-ink-muted)`).
- **Proposed Fix:** Read the active theme (`document.documentElement.classList.contains('dark')`) cleanly and resolve canvas background (`#ffffff` in Light Mode, `#111827` in Dark Mode) before drawing the serialized SVG.
- **Verification:** Unit test `chartExport.js` (or `ChartCard`) under Light and Dark document classes verifying expected canvas fill behavior without throwing.

#### H3. Security & Validation Boundary Test Matrix Completion
- **Where:** `backend/src/test/java/com/insightflow/security/`, `backend/src/test/java/com/insightflow/dataset/`, `analytics-service/tests/`
- **Finding:** Phase 9 explicitly requires closing and proving edge-case test coverage across every layer:
  1. **Backend Security (`SecurityChecksTest.java`):** Expired JWT rejection (`401`), tampered JWT signature (`401`), CORS preflight/request enforcement (`CORS_ALLOWED_ORIGINS` `http://localhost:5173` allowed vs `https://evil.example` rejected), non-existent UUID ownership/IDOR (`404`), path-like UUID rejection (`400`), `.exe`/`.txt`/empty-CSV/101-column upload rejections without leftover DB or disk artifacts, and `swagger-ui`/`v3/api-docs` availability check.
  2. **Python Validation & Filter Edge Cases:** Exact `100`-column accept vs `101`-column reject, `date_range` (`YYYY-MM-DD` bounds vs invalid dates), `between` with `valueTo` vs comma-separated bounds and reversed bounds (`min > max`), unknown filter column (`400 VALIDATION_ERROR`), quoted formula cells in exports (`sanitize_csv_cell`).

#### H4. Accessibility (Keyboard Navigation, Focus, Labels) & Modal Escape Handling
- **Where:** `frontend/src/components/ConfirmDialog.jsx`, `frontend/src/components/Sidebar.jsx`, `frontend/src/components/FilterBar.jsx`, `frontend/src/components/ChartCard.jsx`
- **Finding:**
  - `ConfirmDialog.jsx` sets `role="dialog"` and `aria-modal="true"` cleanly, but lacks `Escape`-key dismissal and initial focus placement (`autoFocus` on Cancel button) when opened.
  - `Sidebar.jsx` mobile drawer lacks `Escape`-key close when `isOpen` is true.
  - `FilterBar.jsx` line 15 (`useState(columns[0]?.name || '')`) stays `''` if `columns` arrive asynchronously after initial mount, keeping React state out of sync with the `<select>`'s displayed first option until manual change.
  - `ChartCard.jsx` chart container lacks `role="img"` / `aria-label={title}` for screen-reader chart labeling (Master Prompt Section 5).
- **Proposed Fix:** Add `Escape` key listeners to `ConfirmDialog.jsx` and `Sidebar.jsx`, add `autoFocus` on Cancel in `ConfirmDialog`, derive `effectiveColumn = column || columns[0]?.name || ''` in `FilterBar.jsx`, and add `role="img" aria-label={title}` on the chart wrapper in `ChartCard.jsx`.
- **Verification:** Add Vitest keyboard/accessibility assertions in `Components.test.jsx` (`Escape` closes `ConfirmDialog`, `FilterBar` async column default, chart accessible label).

---

### MEDIUM Priority (Pagination Edge Case, Live UI Verification & Repo Hygiene)

#### M1. Pagination Clamping After Deleting Last Item on `page > 0` (`DatasetsPage.jsx`)
- **Where:** `frontend/src/features/datasets/DatasetsPage.jsx` (`#L76-L91`)
- **Finding:** If a user is viewing `page > 0` with only 1 remaining dataset and deletes it, `loadDatasets()` re-fetches `page` and displays an empty table instead of stepping back to `page - 1`.
- **Proposed Fix:** Check `if (datasets.length === 1 && page > 0) setPage((p) => p - 1); else await loadDatasets();`.
- **Verification:** Add targeted test in `DatasetsPage.test.jsx`.

#### M2. Live Responsive Verification (`1280px`, `768px`, `375px`) Across Real Running Stack
- **Where:** Full stack (`Vite :5173` + `Spring Boot :8080` + `FastAPI :8001` + `MySQL 8.4.9`)
- **Proposed Verification:** Start all services cleanly against real MySQL `8.4.9`, open/inspect interactive flows (`Login`, `Dashboard`, `Datasets`, `DatasetDetail` tabs, `Reports`, `Settings`) in both Light and Dark themes at desktop (`1280×800`), tablet (`768×1024`), and mobile (`375×812`) viewports, and verify zero console errors, zero clipped tables/overflows, working drawer toggle, PNG export, CSV/JSON summary download, and PDF download.

#### M3. Repository Git & Artifact Hygiene Inspection Finding
- **Where:** Project root (`<project-root>/`)
- **Finding:** `insightflow/` currently does **not** have its own `.git` directory; running `git status` resolves to an unrelated parent `.git` above the workspace. Meanwhile `.gitignore`, `.env.example`, and `sample-datasets/sample-sales.csv` already exist cleanly inside `insightflow/`.
- **Action:** Report clearly to user (`Section 5` decision below) — do **not** run `git init` or alter Git history without explicit approval. Actual `README.md` finalization, screenshots, and clean-clone verification belong in Phase 10 (or prepped after user approval).

---

### OPTIONAL Improvements (Low Risk / Non-Blocking — Require Explicit Approval If Desired)

1. **Route-Level Code Splitting (`React.lazy` in `App.jsx`):** Vite production build currently emits a single `~844 kB` JS bundle warning (> 500 kB due to Recharts + all routes). Lazy-loading heavy pages (`DashboardPage`, `DatasetDetailPage`, `ReportsPage`) reduces initial bundle size, though localhost performance is already fast.
2. **Additional Sample CSVs in `sample-datasets/`:** Add 1–2 small clean fixtures (e.g., `sample-dirty-customers.csv` with missing values/duplicates) alongside `sample-sales.csv` (or keep strictly for Phase 10).
3. **Code Formatting Standardization:** Explicitly document/check Python (`ruff` / `black` optional) or backend Google Java Format check without adding heavy build plugins unless desired.

---

## 3. Comprehensive Phase 9 Testing Matrix

| Layer | Suite / File | Coverage & Acceptance Criteria |
|---|---|---|
| **Python Analytics & Benchmarks** | `analytics-service/tests/` (`test_csv_safety.py`, `test_reports_and_exports.py`, `test_performance_benchmarks.py` [new], + existing suites) | All Section 14 rules, all 8 filter operators (incl. `date_range`, `between`, `in_list` edge cases), exact 100 vs 101 col rejection, standardized `{ timestamp, status, code, message, details[] }` errors, **10k-row benchmarks**: profile `< 3.0s`, EDA `< 2.0s`, chart `< 2.0s`, PDF/export single-parse `< 30s` |
| **Spring Boot Security & APIs (H2)** | `backend/src/test/java/com/insightflow/` (`SecurityChecksTest.java` [new], `GlobalExceptionHandler` checks + all 41 existing tests) | Expired/tampered JWT -> `401`, CORS origin allow/deny, IDOR `404`, path traversal `400`, missing param `400`, method not allowed `405`, unknown route `404`, `.exe`/empty/oversized upload rejections (`400`/`413`) with 0 partial DB/disk records |
| **Live MySQL `8.4.9`** | `LiveMySqlIT.java` (`-Dtest=LiveMySqlIT`) | Empty/Flyway `V1` validation, Hibernate `ddl-auto=validate`, full Auth + Dataset + Clean v1 + Insights + Dashboard + PDF Reports + Summary Exports + `ON DELETE SET NULL` + full cascade delete |
| **React Frontend & A11y** | `frontend/src/**/*.test.*` + ESLint + Vite Build | Fixed `DatasetReportsTab` `FilterBar` add/remove/clear, `ConfirmDialog` & `Sidebar` `Escape` key closing, `FilterBar` async default selection, Light-mode `chartExport.js` PNG background, `DatasetsPage` last-item-on-page delete, `npm run lint` (`0` errors), `npm run build` |
| **Live Full-Stack E2E (Browser + 3 Services + MySQL)** | Live servers (`:8001`, `:8080`, `:5173`, `MySQL84`) | Interactive UI flow + REST E2E verification across desktop (`1280px`), tablet (`768px`), and mobile (`375px`), dark & light mode, zero console errors, persistent data across service restart |

---

## 4. Implementation Steps & Verification Criteria

1. **Step 1 – Python Fixes & Performance Benchmarks:** Implement single-pass parse sharing in `exports.py`/`reporting.py`, global error handlers in `main.py`, filter/error edge tests, and `test_performance_benchmarks.py` (verify `pytest -v` passes 100%).
2. **Step 2 – Backend Error & Security Hardening:** Update `GlobalExceptionHandler.java`, verify `AnalyticsClient.mapPythonError`, add `SecurityChecksTest.java` (`GlobalExceptionHandler` + JWT + CORS + upload/traversal edge cases), and run both `.\mvnw.cmd test` and `.\mvnw.cmd test -Dtest=LiveMySqlIT`.
3. **Step 3 – Frontend Fixes, Accessibility & Tests:** Fix `DatasetReportsTab.jsx` `FilterBar` wiring, `chartExport.js` theme background, `ConfirmDialog.jsx`/`Sidebar.jsx` `Escape` handling, `FilterBar.jsx` async column default, `ChartCard.jsx` chart `aria-label`, and `DatasetsPage.jsx` page clamp; run `npm test -- --run`, `npm run lint`, and `npm run build`.
4. **Step 4 – Live Full-Stack & Responsive Verification:** Boot all three services against live MySQL `8.4.9`, verify real interactive browser flows across 3 widths (`1280px`, `768px`, `375px`) and light/dark themes, and confirm service restart persistence + clean shutdown.
5. **Step 5 – Phase 9 Documentation:** Update `docs/DECISIONS.md`, `docs/api-contracts.md` (if error details changed), `docs/checklist.md` (Phase 9 items), `docs/phase-9-report.md`, and `docs/walkthrough-phase-9.md` (with 5 interview Q&As).

---

## 5. Decisions Requiring Your Approval Before Phase 9 Implementation

1. **Scope of Phase 9 Refinements (Recommended Core vs. Optional):**
   - Do you approve fixing all **Critical (C1–C3)**, **High (H1–H4)**, and **Medium (M1–M2)** items above while leaving the 3 **Optional** items (`React.lazy` code-splitting, extra sample datasets, formatter config) deferred to Phase 10 (or tell me which optional items, if any, you want included in Phase 9)?
2. **Dedicated Git Repository (`insightflow/.git` vs. Waiting Until Phase 10):**
   - Inspection showed `insightflow/` currently sits inside an unrelated parent directory Git repo (`<parent-dir>/.git`) and does not have its own `insightflow/.git`.
   - Should we keep Git untouched during Phase 9 and let you/Phase 10 initialize `insightflow/.git`, or prepare for initializing a clean repo in Phase 10? *(Recommended: leave Git untouched during Phase 9 testing and handle clean Git initialization explicitly as planned in Phase 10.)*

---

**Strict Confirmation:** Planning only — only [docs/phase-9-implementation-plan.md](phase-9-implementation-plan.md) was created. Zero source code, tests, dependencies, database schemas, or other documentation files were modified. Waiting for your review and explicit approval before starting Phase 9 implementation.
