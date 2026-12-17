# Phase 1 Walkthrough – Foundation & Three-Service Connectivity

## 1. Request Flow (End-to-End Health Check)
When you open the frontend in your browser and click **Refresh** (or on page load):
1. **React (`frontend/src/App.jsx` on `:5173`)** calls `fetchSystemHealth()` in `frontend/src/api/client.js`, which sends `GET /api/v1/health`.
2. **Vite dev server (`frontend/vite.config.js`)** proxies `/api/*` requests to `http://localhost:8080`, avoiding CORS friction in local dev.
3. **Spring Boot (`backend/src/main/java/com/insightflow/health/HealthController.java` on `:8080`)** uses its configured `RestClient` (`AnalyticsClientConfig.java`) to call `GET http://127.0.0.1:8001/internal/v1/health`, automatically attaching the `X-Internal-Key` header and enforcing a 30-second timeout.
4. **Python FastAPI (`analytics-service/app/main.py` on `127.0.0.1:8001`)** validates `X-Internal-Key` using constant-time comparison (`hmac.compare_digest`), runs `health_check()` in `app/routers/health.py`, and returns JSON (`status`, `version`, `limits`).
5. **Spring Boot** returns combined health JSON (`200 OK`)—or a clean `503 Service Unavailable` JSON error envelope (`code: "ANALYTICS_UNAVAILABLE"`) if Python is down.

## 2. What Each Important File Does
- `.gitignore` / `.env.example` / `docker-compose.yml` / `README.md`: Root setup, secret safety, optional MySQL container definition, and quick-start guide.
- `analytics-service/requirements.txt`: Exact `==` pinned Python dependencies inside `.venv`.
- `analytics-service/app/config.py`: Reads `ANALYTICS_PORT`, `INTERNAL_API_KEY`, `STORAGE_ROOT`, and dataset size/row/column limits from environment variables.
- `analytics-service/app/main.py`: Creates the FastAPI app (disabling public `/docs` on the internal service) and enforces `X-Internal-Key` on `/internal/v1/*`.
- `backend/pom.xml` + `mvnw.cmd`: Spring Boot `4.1.3` build using Maven Wrapper (no global Maven needed) with WebMVC, Data JPA, Security, Validation, Flyway, H2, MySQL driver, `jjwt 0.13.0`, and `springdoc 3.3.0`.
- `backend/src/main/resources/application.yml`: Configures `local-h2` (Phase 1–2 lightweight dev) and `mysql` (Phase 3+) profiles, 26 MB multipart headroom, CORS origin, and analytics client timeouts.
- `backend/src/main/resources/db/migration/V1__baseline.sql`: Flyway baseline schema for `users`, `datasets`, `dataset_versions`, `dataset_columns`, `analyses`, `insights`, and `reports`.
- `backend/src/main/java/com/insightflow/config/SecurityConfig.java`: Stateless security filter permitting `/api/v1/health` and Swagger docs while locking down all other endpoints.
- `frontend/package.json` + `package-lock.json`: Exact React `18.3.1` pins + Vite `7.3.8`, Tailwind `3.4.17`, Recharts, Axios, Router, Vitest, and ESLint.

## 3. How to Run and Debug It
Run the 3 services in 3 separate PowerShell terminals from `<project-root>`:
- **Terminal 1 (Python):** `cd analytics-service; .\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8001`
- **Terminal 2 (Java):** `cd backend; .\mvnw.cmd spring-boot:run`
- **Terminal 3 (React):** `cd frontend; npm run dev`
- **Debugging tips:**
  - If Spring Boot returns `503 ANALYTICS_UNAVAILABLE`, check Terminal 1 is running on `127.0.0.1:8001` and `INTERNAL_API_KEY` matches in both services.
  - If Python returns `401 UNAUTHORIZED_INTERNAL_CALL`, verify the `X-Internal-Key` header matches `INTERNAL_API_KEY`.

## 4. Five Interview Questions & Short Answers (Phase 1)

1. **How does Spring Boot authenticate internal calls to the Python FastAPI service?**
   - *Answer:* Spring Boot's `AnalyticsClientConfig` attaches a shared secret from `INTERNAL_API_KEY` in the `X-Internal-Key` header on every `RestClient` request. FastAPI binds only to `127.0.0.1` and verifies the header with `hmac.compare_digest` (constant-time comparison to prevent timing leaks), returning `401` if missing or invalid.

2. **Why did you use `RestClient` with a `SimpleClientHttpRequestFactory` timeout in `AnalyticsClientConfig`?**
   - *Answer:* `RestClient` is Spring's modern synchronous HTTP client (replacing legacy `RestTemplate`), and setting explicit 30-second connect and read timeouts guarantees a slow or hung Python call cannot tie up Spring Boot's servlet threads indefinitely.

3. **How do you run Flyway migrations in Phase 1 without requiring MySQL to be installed yet?**
   - *Answer:* `application.yml` defines a `local-h2` profile using H2 in `MODE=MySQL;DATABASE_TO_LOWER=TRUE` alongside a `mysql` profile for Phase 3+. Flyway validates and executes `V1__baseline.sql` at startup and during `mvnw.cmd test`, proving schema syntax early while keeping Phase 1 lightweight.

4. **Why did you disable FastAPI's `/docs` and `/openapi.json` on `analytics-service`?**
   - *Answer:* The Python service is an internal computation engine, not a public API. Disabling interactive docs reduces surface area; public API documentation is served exclusively by Spring Boot's Swagger UI (`springdoc-openapi`).

5. **What did you verify when testing existing Node.js `v25.2.1` in Phase 1?**
   - *Answer:* `npm install`, `vitest run`, `eslint`, `vite build`, and the live Vite dev proxy to `:8080` all succeeded on `v25.2.1`. Only `vitest@5.1.2` emitted a non-blocking `EBADENGINE` warning requesting Node `^22.12 || ^24 || >=26`, confirming Node 25 works for scaffolding while Node 26 LTS remains the recommended target.
