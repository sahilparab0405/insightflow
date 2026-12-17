# InsightFlow – Phase 4 Report: Dataset Processing (MVP Checkpoint 1)

**Phase:** 4 (Dataset Processing)  
**Date:** 2026-12-16  
**Workspace:** `<project-root>` (`insightflow/`)

---

## 1. Functionality Completed
- **Shared Storage Root & Startup Recovery:**
  - Configured generic `STORAGE_ROOT` placeholder in `.env.example` and explicit machine-specific absolute path in local git-ignored `.env`.
  - Implemented `StorageService` (canonical realpath validation, symlink rejection, static-directory guard, startup logging) and `StorageRecoveryService` (`SmartInitializingSingleton` + `AtomicBoolean` readiness gate running before Tomcat accepts traffic, cleaning pre-startup stale `PROCESSING` records, orphaned `uploads/` directories, and `.trash/` quarantine retries under the single-instance MVP assumption).
  - Implemented `STORAGE_ROOT_MISMATCH` cross-service verification in `AnalyticsClient` + `/internal/v1/health`.
- **Python Streaming CSV Parser, Type Detector & Profiler (`analytics-service/`):**
  - Implemented `path_resolver.py` (UUID/user/version/symlink containment) and `json_sanitize.py` (`NaN`/`Inf` → `None`).
  - Implemented streaming `csv.reader` validation (`parsing.py`) supporting `utf-8-sig`, `utf-8`, and `latin-1`, `,`/`;`/`\t` delimiters, quoted thousands-separated numbers (`"1,234.56"`), empty/header-only/malformed rejection, and immediate abort above `100,000` rows / `100` columns / `25 MB`.
  - Implemented post-parse column type detection (`typing.py`: `NUMERIC`, `BOOLEAN`, `DATETIME`, `CATEGORICAL`, `TEXT`, `isIdLike > 95%`) and `/internal/v1/datasets/{id}/profile` + bounded `/preview`.
- **Spring Boot Upload, Profile, Preview & Quarantine Delete (`backend/`):**
  - Implemented `DatasetTransactionHelper` (short Txn 1 `PROCESSING` → disk write → Python HTTP → short Txn 2 `READY` + `DatasetColumn` + `PROFILE` `Analysis`, with full cleanup on failure).
  - Implemented `POST /api/v1/datasets`, `GET /api/v1/datasets` (search, sort, paging), `GET /api/v1/datasets/{id}`, `GET /api/v1/datasets/{id}/profile`, bounded `GET /api/v1/datasets/{id}/preview` (`page >= 0`, `1 <= size <= 100`), and quarantine-then-purge `DELETE /api/v1/datasets/{id}` (`500 STORAGE_CLEANUP_FAILED` on purge failure).
- **Frontend Auth & Dataset MVP Integration (`frontend/`):**
  - Reused Phase 2 `apiClient` and `authStorage.js` in `AuthContext.jsx`, `ProtectedRoute.jsx`, `LoginPage.jsx`, `RegisterPage.jsx`, `Sidebar.jsx`, and `SettingsPage.jsx`.
  - Connected `DatasetsPage.jsx` (upload progress, search, sort, delete confirmation) and `DatasetDetailPage.jsx` (`Preview` paged table + `Profile` summary cards & column badges).

---

## 2. Files Created or Modified
- **Env & Sample Data:** `.env.example`, `.env` (local only, git-ignored), `sample-datasets/sample-sales.csv`
- **Analytics Service:** `requirements.txt`, `app/config.py`, `app/main.py`, `app/routers/health.py`, `app/routers/datasets.py`, `app/schemas/dataset.py`, `app/services/parsing.py`, `app/services/typing.py`, `app/services/profiling.py`, `app/utils/path_resolver.py`, `app/utils/json_sanitize.py`, `tests/test_parsing_and_profile.py`
- **Backend:** `application.yml`, `common/StorageService.java`, `common/StorageRecoveryService.java`, `client/AnalyticsClient.java`, `client/dto/InternalProfileResponse.java`, `client/dto/InternalPreviewResponse.java`, `dataset/DatasetRepository.java`, `dataset/DatasetVersionRepository.java`, `dataset/DatasetVersion.java`, `dataset/DatasetTransactionHelper.java`, `dataset/DatasetService.java`, `dataset/DatasetController.java`, `dataset/dto/DatasetProfileResponse.java`, `analysis/AnalysisRepository.java`, `health/HealthController.java`, `test/.../HealthControllerTest.java`, `test/.../OwnershipSecurityTest.java`, `test/.../client/AnalyticsClientTest.java`, `test/.../dataset/DatasetUploadAndSecurityTest.java`, `test/.../mysql/LiveMySqlIT.java`
- **Frontend:** `eslint.config.js`, `src/api/authApi.js`, `src/api/datasetsApi.js`, `src/context/AuthContext.jsx`, `src/components/ProtectedRoute.jsx`, `src/components/Sidebar.jsx`, `src/features/auth/LoginPage.jsx`, `src/features/auth/RegisterPage.jsx`, `src/features/settings/SettingsPage.jsx`, `src/features/datasets/DatasetsPage.jsx`, `src/features/datasets/DatasetDetailPage.jsx`, `src/App.jsx`, `src/App.test.jsx`, `src/features/auth/AuthPages.test.jsx`, `src/features/datasets/DatasetsPage.test.jsx`
- **Docs:** `docs/DECISIONS.md`, `docs/checklist.md`, `docs/api-contracts.md`, `docs/phase-4-report.md`, `docs/walkthrough-phase-4.md`

---

## 3. Tests & Verification Results (Observed After Final Code Edits)

| Layer / Check | Command | Observed Result |
| :--- | :--- | :--- |
| **Python Analytics Suite** | `.\.venv\Scripts\pytest.exe -v` | **7 passed, 0 failed** (`test_health.py` x2, `test_parsing_and_profile.py` x5 covering quoted `"1,234.56"`, semicolon, tab, UTF-8 BOM, Latin-1, empty/header-only/malformed/row-limit/col-limit, path traversal, `X-Internal-Key`, `NaN` JSON sanitization). |
| **Backend H2 Suite** | `.\mvnw.cmd test` (`local-h2`) | **16 passed, 0 failures, 0 errors, 0 skipped** (incl. `DatasetUploadAndSecurityTest` x5, `AnalyticsClientTest` x1, `HealthControllerTest` x2, `OwnershipSecurityTest` x1, `AuthControllerTest` x2, `JwtServiceTest` x3, `RepositoryPersistenceTest` x1, `InsightflowBackendApplicationTests` x1). |
| **Live MySQL `8.4.9` Integration** | `.\mvnw.cmd test -Dtest=LiveMySqlIT` (`mysql` profile via `../.env`) | **1 passed, 0 failures, 0 skipped** (validating MySQL `8.4.9` schema, auth/login/me, ownership `404`, all 3 FK cascades, plus Phase 4 upload/profile/delete end-to-end). |
| **Frontend Tests, Lint & Build** | `npm test`, `npm run lint`, `npm run build` | **5 files / 12 tests passed**, **0 ESLint errors/warnings**, Vite `7.3.8` production build succeeded (`130 modules`, `3.37s`). |
| **Live 3-Service E2E + Restart Persistence** | Live `:8001` + `:8080` (`mysql` profile) + `:5173` | 1. Health `UP` with matching `STORAGE_ROOT`<br>2. Registered E2E user (`id=7`)<br>3. Uploaded `sample-sales.csv` (`12` rows, `6` cols, `v0`)<br>4. Profile (`amount=NUMERIC`, `utf-8-sig`, `,`)<br>5. Preview (`totalRows=12`, `row0.amount="1,234.56"`)<br>6. Restarted both Python & Spring Boot<br>7. Re-authenticated & read persisted dataset + preview page 1 (`5` rows)<br>8. Deleted dataset (`204`) & confirmed post-delete preview returns `404`. |

---

## 4. Known Issues & Notes
- **Single-instance MVP assumption:** `StorageRecoveryService` assumes one backend instance owns `STORAGE_ROOT` at startup.
- **E2E test user:** The live 3-service E2E script created one test account (`e2e-phase4-*@insightflow.local`) in MySQL whose uploaded dataset was deleted (`DELETE -> 204`).
- **Non-blocking warnings:** Maven logs third-party Flyway metadata `401` warnings; `vitest` logs Node `v25.2.1` `EBADENGINE` warning; Starlette logs `httpx2` deprecation warning in `TestClient`.

---

## 5. Proposed Next Phase (Phase 5 – Analytics Engine, MVP Checkpoint 2)
Upon your approval (`Approved, start Phase 5`):
1. Implement Python cleaning engine (whitelisted ops from FR-P4, creating immutable `v1+` files + before-and-after summaries).
2. Implement Spring Boot concurrency-safe two-phase version allocation (`POST /datasets/{id}/clean`) and active-version switching (`PATCH /datasets/{id}/active-version`).
3. Implement Python EDA engine (descriptive stats, distributions, Pearson/Spearman correlation matrix, whitelisted filters) and chart data engine (bar, line, histogram, scatter ≤ 2,000 points, pie/donut, box summary).
4. Connect React `Cleaning` and `EDA` tabs + PNG chart export, and test all stats/cleaning/filters against hand-calculated fixtures.
