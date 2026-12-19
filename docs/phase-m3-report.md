# InsightFlow — Phase M3 Report: Dockerfiles, Memory Tuning & Vercel Deployment Preparation

**Phase:** M3 (Container Packaging, Render Free Memory/Security Tuning, Vercel Frontend Prep)  
**Baseline:** Phases M1-A, M1-B (live Supabase PostgreSQL 17.12 verified), and M2 (`StorageGateway` + `SupabaseStorageService` + Python `STORAGE_MODE=url`)  
**Status:** Local implementation and unit/integration verification **COMPLETE**; Docker container runtime build (`docker` CLI absent locally) and cloud provisioning remain **PENDING for Phase M4**.

---

## 1. Summary of Implemented Changes

### 1.1 Container Packaging (Dockerfiles & `.dockerignore`)
1. **`backend/Dockerfile` & `backend/.dockerignore`**
   - Two-stage build using `eclipse-temurin:21-jdk-jammy` (`build`) -> `eclipse-temurin:21-jre-jammy` (`runtime`), matching `<java.version>21</java.version>` in `backend/pom.xml`.
   - Runs as non-root user `insightflow`, exposes `8080`, and starts via `exec java -Dserver.port=${PORT:-8080} -Dserver.address=0.0.0.0 -jar /app/app.jar`.
   - Configures Render `512 MB` cgroup JVM memory headroom: `JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+UseSerialGC -Xss512k -XX:ReservedCodeCacheSize=48m"`.
   - `.dockerignore` excludes `target/`, `.git/`, `*.log`, `.env`, `.env.*`, and `HELP.md`.
2. **`analytics-service/Dockerfile` & `analytics-service/.dockerignore`**
   - Uses `python:3.12-slim` with `PYTHONDONTWRITEBYTECODE=1`, `PYTHONUNBUFFERED=1`, and headless `MPLBACKEND=Agg`.
   - Installs pinned `requirements.txt` via `pip install --no-cache-dir`, runs as non-root `insightflow`, exposes `8001`, and runs `exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8001} --workers 1`.
   - `.dockerignore` excludes `.venv/`, `__pycache__/`, `tests/`, `.env`, `.env.*`, `.pytest_cache/`, `.ruff_cache/`, and `*.log`.

### 1.2 Backend Render Tuning, Fail-Fast Secrets & Signed-URL Notes
1. **`backend/src/main/resources/application.yml` & `.env.example`**
   - Dynamic Render port & bind: `server.port: ${PORT:${BACKEND_PORT:8080}}`, `server.address: ${SERVER_ADDRESS:0.0.0.0}`.
   - Bounded server thread pool & disabled JMX overhead: `server.tomcat.threads.max: ${TOMCAT_MAX_THREADS:20}`, `min-spare: ${TOMCAT_MIN_SPARE_THREADS:2}`, `spring.jmx.enabled: ${SPRING_JMX_ENABLED:false}`.
   - Parameterized Swagger toggle (`SPRINGDOC_ENABLED:true`) and multipart limits (`MULTIPART_MAX_FILE_SIZE:26MB`, `MULTIPART_MAX_REQUEST_SIZE:27MB`) plus `.env.example` notes for Render `5 MB` / `10,000`-row limits and `REQUIRE_PRODUCTION_SECRETS` / `ALLOWED_SIGNED_URL_HOSTS`.
2. **`backend/src/main/java/com/insightflow/config/ProductionSecretValidator.java`** (plus unit tests in `ProductionSecretValidatorTest.java`)
   - No-op when `insightflow.security.require-production-secrets=false` (preserves local `local-h2` / `mysql` dev flows).
   - When `true`, fails startup with `IllegalStateException` if `JWT_SECRET` (< 32 UTF-8 bytes or `change-me-local*`) or `INTERNAL_API_KEY` (< 32 chars or `change-me-local*`) is weak/default.
3. **`backend/src/main/java/com/insightflow/client/AnalyticsClient.java` & `ReportService.java`**
   - `AnalyticsClient` injects `@Value("${insightflow.analytics.timeout-seconds:30}")` while preserving its 2-argument constructor for tests.
   - Error messages in `ReportService` and `AnalyticsClient` use configured file-size/timeout settings rather than fixed strings.
4. **`backend/src/main/java/com/insightflow/common/SupabaseStorageService.java`**
   - Confirmed and documented Supabase's official endpoint split:
     - Read signed URLs (`POST /storage/v1/object/sign/{bucket}/{key}`) enforce configured `expiresIn` (`10..600s`, default `120s`).
     - Upload signed URLs (`POST /storage/v1/object/upload/sign/{bucket}/{key}`) send `{}` because Supabase creates a fixed 2-hour upload token (`createSignedUploadUrl`).

### 1.3 Python Analytics Production Guard & Explicit Redirect Blocking
1. **`analytics-service/app/config.py`**
   - Added `env` (`ENV`, default `development`), Render `PORT` precedence over `ANALYTICS_PORT`, and `0.0.0.0` default host when `PORT` is set.
2. **`analytics-service/app/main.py`**
   - Added `validate_production_settings(settings)` invoked during lifespan startup: when `ENV=production`, rejects default/short `INTERNAL_API_KEY` (`change-me-local*` or `< 32` chars) and requires non-empty `ALLOWED_SIGNED_URL_HOSTS` when `STORAGE_MODE=url`.
3. **`analytics-service/app/utils/remote_file.py`**
   - Added explicit `300 <= resp.status_code < 400` fail-closed handling in both `download_signed_csv` and `upload_signed_csv` (raising HTTP `502` `STORAGE_REDIRECT_BLOCKED`), closing the case where `httpx(..., follow_redirects=False)` returns a `3xx` response instead of raising.
4. **`analytics-service/tests/test_remote_url_storage.py`**
   - Added tests covering `302` redirect rejection on GET, `307` redirect rejection on PUT, and `validate_production_settings` failure/success cases.

### 1.4 Vercel Frontend SPA & Cold-Start Handling
1. **`frontend/vercel.json`**: Catch-all SPA rewrite `/(.*) -> /index.html` for BrowserRouter routes on Vercel.
2. **`frontend/src/api/client.js`**:
   - Strips trailing slashes from `VITE_API_BASE_URL` cleanly (`rawBaseUrl.replace(/\/+$/, '')`).
   - Raises Axios `timeout` to `95000` ms (`95s`) to tolerate Render Free cold starts.
   - Adds `warmUpBackendQuietly()` calling `/api/v1/health` silently when `VITE_API_BASE_URL` is configured.
3. **`frontend/src/features/auth/useAuthColdStart.js`, `LoginPage.jsx`, `RegisterPage.jsx`**:
   - Calls `warmUpBackendQuietly()` on mount, surfaces a slow-wake notice after `3000 ms` while submitting (`window.setTimeout` / `window.clearTimeout` compliant with ESLint browser globals), and displays a clear wake-up retry hint when no HTTP response is received.
4. **`frontend/src/api/client.test.js` & `AuthPages.test.jsx`**:
   - Verified `95000 ms` timeout, clean URL construction, Bearer header/401 redirect preservation, and cold-start UI feedback.

---

## 2. Verification Results

| Check | Command | Scope & Result | Status |
|---|---|---|---|
| Python Analytics Suite | `.\.venv\Scripts\python.exe -m pytest` | **44 passed, 0 failed** (`13.10s`) incl. `302`/`307` redirect blocks & prod settings fail-fast | **Verified** |
| Backend Unit & MockMvc Suite | `.\mvnw.cmd test` (`local-h2`) | **58 passed, 0 failed, 0 skipped** (`46.312s`) incl. `ProductionSecretValidatorTest` | **Verified** |
| Live Supabase PostgreSQL IT | `SPRING_PROFILES_ACTIVE=supabase .\mvnw.cmd test -Dtest=LiveSupabaseIT` | **1 passed, 0 failed, 0 skipped** (`65.05s` test / `01:10 min` total) against PostgreSQL `17.12` | **Verified** |
| Frontend Tests, Lint & Build | `npm test; npm run lint; npm run build` | **10 files / 38 tests passed** (`vitest`), `eslint .` passed (`0` errors), `vite build` succeeded (`6.28s`) | **Verified** |
| Docker `build` & `512 MB` RAM | `Get-Command docker` | `docker` CLI not installed on this machine | **Pending (Phase M4)** |
| Live Private Supabase Storage | Real `SUPABASE_URL` & bucket `PUT`/`GET`/`DELETE` | Bucket not provisioned in M3 | **Pending (Phase M4)** |
| Live Render Free & Vercel Deploy | Deploy & live E2E acceptance | Out of M3 scope; reserved for Phase M4 | **Pending (Phase M4)** |

---

## 3. Files Created or Modified in Phase M3

### Created
- `backend/Dockerfile`
- `backend/.dockerignore`
- `backend/src/main/java/com/insightflow/config/ProductionSecretValidator.java`
- `backend/src/test/java/com/insightflow/config/ProductionSecretValidatorTest.java`
- `analytics-service/Dockerfile`
- `analytics-service/.dockerignore`
- `frontend/vercel.json`
- `frontend/src/features/auth/useAuthColdStart.js`
- `docs/phase-m3-report.md`
- `docs/phase-m3-walkthrough.md`
- `docs/phase-m3-checklist.md`

### Modified
- `.env.example`
- `backend/src/main/resources/application.yml`
- `backend/src/main/java/com/insightflow/client/AnalyticsClient.java`
- `backend/src/main/java/com/insightflow/common/SupabaseStorageService.java`
- `backend/src/main/java/com/insightflow/report/ReportService.java`
- `analytics-service/app/config.py`
- `analytics-service/app/main.py`
- `analytics-service/app/utils/remote_file.py`
- `analytics-service/tests/test_remote_url_storage.py`
- `frontend/src/api/client.js`
- `frontend/src/api/client.test.js`
- `frontend/src/features/auth/LoginPage.jsx`
- `frontend/src/features/auth/RegisterPage.jsx`
- `frontend/src/features/auth/AuthPages.test.jsx`

---

## 4. Known Limitations & Pending Phase M4 Validation
1. **Unverified Container Build & Memory Footprint:** Because Docker Desktop/Engine is not installed on the local development laptop, neither `backend/Dockerfile` nor `analytics-service/Dockerfile` has been built or executed under a `512 MB` cgroup ceiling yet. First real image build and RSS verification will happen during Render deployment in Phase M4.
2. **Untested Live Supabase Storage Bucket Round-Trip:** Signed URL generation, object `PUT`/`GET`, and prefix cleanup remain tested via local HTTP mock servers (`SupabaseStorageServiceTest`, `CloudStorageDatasetAndReportMockMvcTest`, `test_remote_url_storage.py`) until a real private Supabase bucket is configured in Phase M4.
3. **Local `.env`, MySQL, and Git Untouched:** Local `.env` secrets, Windows `MySQL84`, and existing Git history remain unchanged; nothing has been deployed or pushed.
