# InsightFlow — Phase M3 Checklist

**Phase Goal:** Prepare production Dockerfiles, Render `512 MB` memory/port tuning, production secret guards, signed-URL redirect blocking, and Vercel SPA + cold-start frontend configuration while keeping local profiles (`local-h2`, `mysql`), `.env`, and Git history untouched.

## Implemented Items
- [x] **Spring Boot Dockerfile & `.dockerignore`** (`backend/Dockerfile`, `backend/.dockerignore`): multi-stage build (`eclipse-temurin:21-jdk-jammy` -> `eclipse-temurin:21-jre-jammy`), non-root `insightflow` user, Render `${PORT:-8080}` + `0.0.0.0` binding, `JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+UseSerialGC -Xss512k -XX:ReservedCodeCacheSize=48m"`.
- [x] **Python Analytics Dockerfile & `.dockerignore`** (`analytics-service/Dockerfile`, `analytics-service/.dockerignore`): `python:3.12-slim`, `MPLBACKEND=Agg`, non-root `insightflow` user, single Uvicorn worker (`--workers 1`) on `0.0.0.0:${PORT:-8001}`.
- [x] **Spring Boot Render & Production Hardening**:
  - [x] Bound `server.port: ${PORT:${BACKEND_PORT:8080}}` and `server.address: ${SERVER_ADDRESS:0.0.0.0}` in `backend/src/main/resources/application.yml`.
  - [x] Set `server.tomcat.threads.max: ${TOMCAT_MAX_THREADS:20}`, `min-spare: ${TOMCAT_MIN_SPARE_THREADS:2}`, `spring.jmx.enabled: ${SPRING_JMX_ENABLED:false}`, `springdoc.*: ${SPRINGDOC_ENABLED:true}`, and configurable `MULTIPART_MAX_FILE_SIZE` / `MULTIPART_MAX_REQUEST_SIZE`.
  - [x] Created `ProductionSecretValidator.java` + `ProductionSecretValidatorTest.java` (`REQUIRE_PRODUCTION_SECRETS=true` rejects missing, short, or `change-me-local*` `JWT_SECRET` / `INTERNAL_API_KEY`).
  - [x] Parameterized dynamic timeout/size error messages in `AnalyticsClient.java` and `ReportService.java`.
  - [x] Documented Supabase read (`/object/sign` `expiresIn`) vs upload (`/object/upload/sign` fixed 2h token) endpoint differences in `SupabaseStorageService.java`.
  - [x] Updated `.env.example` with production/Render variables (`REQUIRE_PRODUCTION_SECRETS`, `SPRINGDOC_ENABLED`, `ALLOWED_SIGNED_URL_HOSTS`, `5 MB` cloud example comments).
- [x] **Python Render & Redirect Hardening**:
  - [x] Added `ENV`, Render `PORT`, and `0.0.0.0` bind defaults in `analytics-service/app/config.py`.
  - [x] Added `validate_production_settings` fail-fast check in `analytics-service/app/main.py` (`ENV=production`).
  - [x] Added explicit `300 <= resp.status_code < 400` fail-closed `502 STORAGE_REDIRECT_BLOCKED` check in `analytics-service/app/utils/remote_file.py` (`download_signed_csv` & `upload_signed_csv`).
  - [x] Added redirect-block (`302` GET, `307` PUT) and `validate_production_settings` tests in `analytics-service/tests/test_remote_url_storage.py`.
- [x] **Vercel SPA & Cold-Start Frontend Prep**:
  - [x] Added `frontend/vercel.json` SPA rewrite (`/(.*) -> /index.html`).
  - [x] Updated `frontend/src/api/client.js`: trailing-slash normalization for `VITE_API_BASE_URL`, `timeout: 95000`, `warmUpBackendQuietly()`.
  - [x] Created `frontend/src/features/auth/useAuthColdStart.js` and integrated cold-start hint + error messaging in `LoginPage.jsx` and `RegisterPage.jsx`.
  - [x] Updated `frontend/src/api/client.test.js` and `frontend/src/features/auth/AuthPages.test.jsx`.

## Executed Verification vs. Pending Container / Cloud Checks
- [x] Python analytics suite (`.\.venv\Scripts\python.exe -m pytest`): **44 passed, 0 failed** (`13.10s`).
- [x] Backend local-H2 suite (`.\mvnw.cmd test`): **58 passed, 0 failed, 0 skipped** (`46.312s`).
- [x] Live Supabase PostgreSQL (`SPRING_PROFILES_ACTIVE=supabase .\mvnw.cmd test -Dtest=LiveSupabaseIT`): **1/1 passed, 0 failed, 0 skipped** (`65.05s` test / `01:10 min` Maven total) after final M3 backend edits.
- [x] Frontend Vitest, ESLint & Vite production build (`npm test; npm run lint; npm run build`): **38/38 tests passed** across 10 test files, ESLint clean (`0` errors), production bundle built cleanly (`6.28s`).
- [ ] **Docker image builds (`docker build`) & `512 MB` container RSS verification** *(Docker CLI is not installed on this local machine; pending remote Docker build/deployment in Phase M4)*.
- [ ] **Live private Supabase Storage bucket integration** *(pending bucket provisioning and live signed URL round-trip in Phase M4)*.
- [ ] **Live Render Free + Vercel Hobby deployment & end-to-end verification** *(scheduled for Phase M4 after review)*.
