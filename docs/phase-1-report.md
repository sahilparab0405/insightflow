# InsightFlow – Phase 1 Report: Foundation

**Phase:** 1 (Foundation)  
**Date:** 2026-12-16  
**Workspace:** `<project-root>` (`insightflow/`)

---

## 1. Functionality Completed
- Created repository root configuration: `.gitignore`, `.env.example`, optional `docker-compose.yml` (MySQL 8 only), and `README.md`.
- **Analytics Service (`analytics-service/`, `:8001`):**
  - Created isolated virtual environment `analytics-service/.venv` using existing Python `3.12.4`.
  - Implemented `app/config.py`, `app/main.py` (`X-Internal-Key` constant-time verification via `hmac.compare_digest`), and `GET /internal/v1/health`.
  - Pinned exact package versions in `requirements.txt` and added `pyproject.toml` + `tests/test_health.py`.
- **Main Backend (`backend/`, `:8080`):**
  - Scaffolded Spring Boot `4.1.3` with Maven Wrapper (`mvnw` / `mvnw.cmd`) on existing JDK `26.0.2` (no JDK 21 or global Maven installed).
  - Configured `application.yml` (`local-h2` default profile for Phase 1–2 without MySQL installed; `mysql` profile ready for Phase 3+), `AnalyticsClientConfig` (`RestClient` with `X-Internal-Key` and 30s timeout), `SecurityConfig` (stateless, CORS for `:5173`), and `HealthController` (`GET /api/v1/health` calling Python `/internal/v1/health`, returning `503 ANALYTICS_UNAVAILABLE` JSON envelope when unreachable).
  - Authored `db/migration/V1__baseline.sql` (including `dataset_versions` and `dataset_version` columns across `dataset_columns`, `analyses`, `insights`, and `reports`), validated on startup via Flyway + H2 `MODE=MySQL`.
- **Frontend (`frontend/`, `:5173`):**
  - Scaffolded React `18.3.1` + Vite `7.3.8` + Tailwind CSS `3.4.17` + React Router + Axios + Recharts + ESLint + Prettier + Vitest + React Testing Library, generating `package-lock.json` on existing Node `v25.2.1`.
  - Built minimal Phase 1 connectivity UI (`src/App.jsx`, `src/api/client.js`) with Vite `/api` proxy to `:8080` and `src/App.test.jsx`.

---

## 2. Files Created or Modified
- **Root:** `.gitignore`, `.env.example`, `docker-compose.yml`, `README.md`
- **Docs:** `docs/DECISIONS.md` (synced Python pins), `docs/checklist.md`, `docs/walkthrough-phase-1.md`, `docs/phase-1-report.md`
- **Analytics Service:** `analytics-service/requirements.txt`, `analytics-service/pyproject.toml`, `analytics-service/app/__init__.py`, `analytics-service/app/config.py`, `analytics-service/app/main.py`, `analytics-service/app/routers/__init__.py`, `analytics-service/app/routers/health.py`, `analytics-service/app/schemas/__init__.py`, `analytics-service/app/services/__init__.py`, `analytics-service/app/utils/__init__.py`, `analytics-service/tests/test_health.py`
- **Backend:** `backend/pom.xml`, `backend/mvnw`, `backend/mvnw.cmd`, `backend/.mvn/wrapper/maven-wrapper.properties`, `backend/.gitignore`, `backend/.gitattributes`, `backend/HELP.md`, `backend/src/main/resources/application.yml`, `backend/src/main/resources/db/migration/V1__baseline.sql`, `backend/src/main/java/com/insightflow/InsightflowBackendApplication.java`, `backend/src/main/java/com/insightflow/config/AnalyticsClientConfig.java`, `backend/src/main/java/com/insightflow/config/SecurityConfig.java`, `backend/src/main/java/com/insightflow/health/HealthController.java`, `backend/src/test/java/com/insightflow/InsightflowBackendApplicationTests.java`, `backend/src/test/java/com/insightflow/health/HealthControllerTest.java`
- **Frontend:** `frontend/package.json`, `frontend/package-lock.json`, `frontend/vite.config.js`, `frontend/tailwind.config.js`, `frontend/postcss.config.js`, `frontend/index.html`, `frontend/.prettierrc`, `frontend/eslint.config.js`, `frontend/src/index.css`, `frontend/src/main.jsx`, `frontend/src/App.jsx`, `frontend/src/api/client.js`, `frontend/src/test/setup.js`, `frontend/src/App.test.jsx`

---

## 3. Tests & Checks Run (Exact Observed Results)

| Check | Command | Result |
| :--- | :--- | :--- |
| **Python unit & endpoint tests** | `.\.venv\Scripts\pytest.exe -v` | **2 passed** (`test_health_requires_internal_key`, `test_health_succeeds_with_valid_internal_key`) in `1.40s`. (1 Starlette deprecation warning about `httpx`/`httpx2`.) |
| **Backend build, Flyway & MockMvc tests** | `.\mvnw.cmd test` (JDK `26.0.2`, Spring Boot `4.1.3`) | **3 passed, 0 failures, 0 skipped** (`HealthControllerTest` x2 + `InsightflowBackendApplicationTests` context + Flyway `V1__baseline.sql` on H2 `2.4.240`). |
| **Frontend tests** | `npm test` (`vitest run` v5.1.2 on Node `v25.2.1`) | **2 passed** (`src/App.test.jsx`) in `4.08s`. |
| **Frontend lint** | `npm run lint` (`eslint .`) | **0 errors, 0 warnings**. |
| **Frontend production build** | `npm run build` (`vite v7.3.8`) | **Passed** (`99 modules transformed`, built in `2.60s`). |
| **Live 3-service integration check** | Started Python (`127.0.0.1:8001`), Spring Boot (`:8080`), Vite (`:5173`) | 1) Direct Python w/o key → `401`<br>2) Direct Python w/ `X-Internal-Key` → `200 UP`<br>3) Spring Boot `/api/v1/health` → `200 UP` (`analyticsService.status = UP`)<br>4) Vite proxy `:5173/api/v1/health` → `200 UP`<br>5) Vite `:5173/` → `200` HTML (`InsightFlow` rendered). All 3 processes stopped cleanly afterward. |

---

## 4. Decisions & Observations Made
1. **Spring Boot `4.1.3` on JDK `26.0.2`:** Worked cleanly on first real build/test run with `spring-boot-starter-webmvc`, `springdoc 3.3.0`, `jjwt 0.13.0`, Flyway, and Mockito (`-XX:+EnableDynamicAgentLoading`).
2. **Existing Node.js `v25.2.1` verification:** `npm install` emitted one non-blocking `EBADENGINE` warning on `vitest@5.1.2` (`required: ^22.12.0 || ^24.0.0 || >=26.0.0`), and all scripts (`vitest`, `eslint`, `vite build`, `vite dev`) succeeded cleanly. Keeping Node `v25.2.1` works for now; Node `26 LTS` remains the recommended target for clean installs.
3. **Python pinned versions:** Resolved and locked `fastapi==0.168.1`, `uvicorn[standard]==0.57.0`, `pydantic==2.14.4`, `pandas==3.1.2`, `numpy==2.5.5`, `matplotlib==3.11.2`, `reportlab==5.1.3`, `pytest==9.2.0`, `httpx==0.29.0` inside `.venv`.

---

## 5. Outstanding Issues / Upcoming Setup Notes
- **MySQL 8 not installed yet (by plan):** Flyway `V1__baseline.sql` is verified on H2 `MODE=MySQL`; live MySQL 8.4 LTS installation and migration verification are scheduled right before **Phase 3**.
- **Non-blocking warnings observed:**
  - `vitest@5.1.2` `EBADENGINE` warning on Node `v25.2.1`.
  - Flyway info warning that H2 `2.4.240` is newer than Flyway's verified `2.3.232` (migration succeeded cleanly).
  - Starlette `1.10.0` deprecation warning for `TestClient` with `httpx` vs `httpx2`.

---

## 6. Proposed Next Phase (Phase 2 – Frontend Foundation)
Upon approval (`Approved, start Phase 2`):
- Configure full Tailwind design tokens (navy/charcoal surface palette, blue accents, spacing, typography, dark/light theme support if practical).
- Build `AppLayout`, `Sidebar`, `TopBar`, React Router routes, and reusable UI components (`StatCard`, `DataTable`, `UploadDropzone`, `ColumnTypeBadge`, `FilterBar`, `ChartCard`, `CorrelationHeatmap`, `InsightCard`, `EmptyState`, `LoadingSkeleton`, `ErrorBanner`, `ConfirmDialog`, `Toast`).
- Build Login & Register UI screens with client-side validation and Axios `401` interceptor, plus Vitest component tests and responsive checks across desktop, tablet, and mobile breakpoints.
