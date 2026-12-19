# InsightFlow — Phase M4 Cloud Deployment Plan

**Status:** Initial Cloud Deployment Complete *(see [live-deployment-status.md](live-deployment-status.md) and [deployment-checklist.md](deployment-checklist.md) for actual deployed service names/URLs and remaining end-to-end QA tasks)*.  
> **Deployed vs. Planned Naming Note:** In the live Render deployment (Singapore), the Python analytics service is named `insightflow` (`https://insightflow-3wo6.onrender.com`) rather than the planning placeholder `insightflow-analytics`, the backend is `insightflow-backend` (`https://insightflow-backend-k095.onrender.com`), Supabase PostgreSQL is in **Tokyo**, and the Vercel Hobby frontend (`insightflow`) is live at `https://insightflow-nf0cxjiwd-sahilparab0405s-projects.vercel.app`.

**Target Stack (`$0` / No Credit Card):**
- **Frontend:** Vercel Hobby (`frontend/`)
- **Main Backend:** Render Free Web Service — Docker (`backend/`)
- **Analytics Service:** Render Free Web Service — Docker (`analytics-service/`)
- **Database & File Storage:** Supabase Free (PostgreSQL + Private Storage Bucket)

**Honesty Baseline from Phase M3:**  
Local unit/integration tests (`44` Python `pytest`, `58` Java `local-h2`, `38` React Vitest + ESLint + Vite build) and live Supabase PostgreSQL `17.12` (`LiveSupabaseIT`) have passed. However, **Docker CLI is not installed locally**, so real Docker builds, `512 MB` container RSS behavior, and live private Supabase Storage round-trips are **unverified** until executed during Phase M4.

---

## 0. Role Split: Manual User Actions vs. Antigravity Actions

| Step | Who Performs It | Why |
|---|---|---|
| Review & approve `docs/phase-m4-deployment-plan.md` | **User** | Explicit gate before any push or cloud action |
| Stage clean M1–M3 files (verifying `.env`/secrets excluded), commit, push to `origin main` | **Antigravity** *(after approval)* | Render and Vercel build directly from `https://github.com/sahilparab0405/insightflow` (`main`) |
| Create private Supabase Storage bucket & verify Public = OFF | **User** (Supabase Dashboard) | Requires authenticated Supabase account access |
| Generate fresh production secrets locally (`JWT_SECRET`, `INTERNAL_API_KEY`) without sharing | **User** (or local helper script) | Secrets must never be committed or exposed in chat |
| Create & configure `insightflow-analytics` and `insightflow-backend` on Render Free + env vars | **User** (Render Dashboard) | Requires authenticated Render account & dashboard UI |
| Create & configure `insightflow-frontend` on Vercel Hobby + `VITE_API_BASE_URL` | **User** (Vercel Dashboard) | Requires authenticated Vercel account & Hobby terms acceptance |
| Update `CORS_ALLOWED_ORIGINS` on Render backend once Vercel URL is known | **User** (Render Dashboard) | Exact Vercel `.vercel.app` origin is known only after Vercel setup |
| Run end-to-end public smoke tests, security/ownership checks, and cold-start checks | **Antigravity & User** | Automated API verification (against public URL with dedicated test account) + browser UI walkthrough |
| Write `docs/phase-m4-report.md`, `walkthrough`, and `checklist` | **Antigravity** | Record actual deployed verification results and observed `512 MB` behavior |

> **Pre-Deployment Git Gate (Executed ONLY After Plan Approval):**  
> `origin main` is currently at commit `128885e` (Phase 10). M1–M3 changes exist locally and are not yet pushed. Before creating Render or Vercel services, Antigravity will inspect `git status` / `git diff` to confirm `.env`, `storage/`, `docs/*source-review*.md`, and secrets are excluded by `.gitignore`, commit M1–M3 cleanly, and push to `origin main`.

---

## 1. Real Supabase Private Bucket Creation & Verification

### 1.1 Manual Steps in Supabase Dashboard
1. Open your existing InsightFlow Supabase project (same project verified in Phase M1-B).
2. Navigate to **Storage** -> **New bucket**.
3. Set **Bucket name** to `insightflow-storage` (must match `SUPABASE_STORAGE_BUCKET`).
4. Ensure **Public bucket** toggle is **OFF (Private)**.
5. Set optional bucket upload file size cap to `5 MB` (or `10 MB`; Supabase Free global ceiling is `50 MB` per file) and leave MIME restrictions empty or allow `text/csv`, `application/pdf`, `application/octet-stream`.
6. Click **Save / Create bucket**.
7. Under **Project Settings -> API** (or **API Keys**), locate:
   - `SUPABASE_URL`: `https://<project-ref>.supabase.co`
   - `SUPABASE_SERVICE_ROLE_KEY`: service role / secret key (**keep strictly inside Render Backend env vars — NEVER place in Python, Frontend, Git, or chat**).
8. Under **Project Settings -> Database -> Connect (Session Pooler)**, confirm the existing pooler host, port `5432`, user `postgres.<project-ref>`, and database `postgres`.

### 1.2 Verification Steps
1. **Unauthenticated Denial Check:** Attempt an unauthenticated browser/HTTP GET to `https://<project-ref>.supabase.co/storage/v1/object/public/insightflow-storage/test.csv` -> must fail (`400`/`404`, not expose any private files).
2. **Backend-to-Supabase Storage Verification:** Once `insightflow-backend` starts on Render (or via a brief local test with temporary env vars if desired before Render), verify logs contain:
   - `Initialized private Supabase Storage gateway (bucket=insightflow-storage, signedUrlTtlSeconds=120).`
   - `Cloud storage startup recovery completed cleanly.`
3. Verify uploaded datasets land under `uploads/{userId}/{datasetId}/v0.csv` and generated PDFs land under `reports/{userId}/{reportId}.pdf` in Supabase **Storage -> `insightflow-storage`**, and remain inaccessible without a short-lived signed token.

---

## 2. Required Render Services, Regions, Docker Build Settings & Start Behaviour

Deploy **both services in the same Render region** closest to your Supabase PostgreSQL region (e.g., **Singapore** if Supabase is in Asia-Pacific, or **Oregon** / **Frankfurt** matching your Supabase region) to minimize DB pooler and Storage signed-URL latency.

> **Deploy Order:** Create and verify **Service 1 (`insightflow-analytics`) FIRST**, copy its public `https://*.onrender.com` URL, and then create **Service 2 (`insightflow-backend`)** so `ANALYTICS_BASE_URL` is valid on first boot.

### 2.1 Service 1 — `insightflow-analytics` (Python FastAPI)
- **Service Type:** Web Service (`Free` — `512 MB` RAM, fractional shared CPU, **no credit card required**).
- **Repository & Branch:** `https://github.com/sahilparab0405/insightflow`, branch `main`.
- **Root Directory:** `analytics-service`
- **Language / Runtime:** `Docker`
- **Dockerfile Path:** `./Dockerfile` (relative to Root Directory `analytics-service`)
- **Docker Build Context:** `.`
- **Health Check Path:** **Leave empty** (uses Render's default TCP socket check).  
  - *Why:* Every endpoint under `/internal/v1/*` (including `/internal/v1/health`) requires `X-Internal-Key`. An unauthenticated Render HTTP health probe would get `401` and fail the deploy.
- **Expected Start Behaviour:**
  1. Image installs pinned `requirements.txt` (`fastapi`, `uvicorn[standard]`, `pandas`, `numpy`, `matplotlib`, `reportlab`, `httpx`) on `python:3.12-slim` as non-root `insightflow`.
  2. Container launches `uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8001} --workers 1` (`PORT` defaults to `10000` on Render).
  3. FastAPI `_lifespan` runs `validate_production_settings(settings)` (fails fast if `INTERNAL_API_KEY` is weak/default or `ALLOWED_SIGNED_URL_HOSTS` is missing), logs `Analytics service initialized (storageMode=url, allowedHosts=1).`, and binds `0.0.0.0:$PORT`.
  4. **First-time verification:** Confirm Render logs show Uvicorn listening and `512 MB` build/runtime succeeds without OOM during startup.

### 2.2 Service 2 — `insightflow-backend` (Spring Boot)
- **Service Type:** Web Service (`Free` — `512 MB` RAM, fractional shared CPU).
- **Repository & Branch:** `https://github.com/sahilparab0405/insightflow`, branch `main`.
- **Root Directory:** `backend`
- **Language / Runtime:** `Docker`
- **Dockerfile Path:** `./Dockerfile` (relative to Root Directory `backend`)
- **Docker Build Context:** `.`
- **Health Check Path:** **Leave empty** (uses Render's default TCP socket check).  
  - *Why:* `GET /api/v1/health` synchronously calls `insightflow-analytics`. Render's HTTP health check probe uses a `5s` timeout during deploys; if `insightflow-analytics` happens to be asleep or slow (>5s), an HTTP probe on `/api/v1/health` would mark `insightflow-backend` unhealthy and roll back the deploy. With TCP port probing, Tomcat opens `$PORT` **only after** `ProductionSecretValidator`, `SupabaseStorageService` validation, Flyway `postgresql` validation/migration, Hibernate `ddl-auto=validate`, and `StorageRecoveryService` (`SmartInitializingSingleton`) have all completed cleanly.
- **Expected Start Behaviour:**
  1. Multi-stage Docker build compiles `insightflow-backend-*.jar` in `eclipse-temurin:21-jdk-jammy` and copies only `app.jar` into `eclipse-temurin:21-jre-jammy` running as non-root `insightflow`.
  2. JVM starts with `JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+UseSerialGC -Xss512k -XX:ReservedCodeCacheSize=48m"` and Tomcat capped at `20` max threads (`2` min-spare), binding `0.0.0.0:${PORT:-8080}`.
  3. Connects to Supabase Session Pooler (`sslmode=require`, Hikari `max-pool-size=5`), verifies Flyway `postgresql/V1__baseline.sql`, runs `StorageRecoveryService` cloud cleanup, and opens `$PORT`.

---

## 3. Exact Production Environment Variables (Secrets Identified)

> **Security Rule:** Generate **new** random values for `JWT_SECRET` (64+ hex characters) and `INTERNAL_API_KEY` (32+ characters) for production; do **not** reuse local `.env` values or placeholder `change-me-local*` strings.

### 3.1 Render Service 1: `insightflow-analytics`
| Variable | Value | Secret? | Notes |
|---|---|---|---|
| `ENV` | `production` | No | Enables `validate_production_settings` fail-fast |
| `STORAGE_MODE` | `url` | No | Disables local filesystem paths; reads/writes via signed URLs |
| `ALLOWED_SIGNED_URL_HOSTS` | `<project-ref>.supabase.co` | No | Exact host of your `SUPABASE_URL` (SSRF allowlist) |
| `ALLOW_INSECURE_LOCAL_URLS` | `false` | No | Enforces HTTPS-only signed URLs |
| `INTERNAL_API_KEY` | `<fresh-32+-char-random-secret>` | **SECRET** | Must exactly match `insightflow-backend` |
| `MAX_FILE_SIZE_MB` | `5` | No | Cloud `512 MB` RAM protection |
| `MAX_ROWS` | `10000` | No | Cloud `512 MB` RAM & CPU latency protection |
| `MAX_COLUMNS` | `100` | No | Matches schema/analytics cap |

*(Do **not** set `PORT`, `SUPABASE_SERVICE_ROLE_KEY`, or database credentials on `insightflow-analytics`.)*

### 3.2 Render Service 2: `insightflow-backend`
| Variable | Value | Secret? | Notes |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `supabase` | No | Activates PostgreSQL + `db/migration/postgresql` |
| `STORAGE_MODE` | `supabase` | No | Activates `SupabaseStorageService` |
| `REQUIRE_PRODUCTION_SECRETS` | `true` | No | Activates `ProductionSecretValidator` fail-fast |
| `SPRINGDOC_ENABLED` | `false` | No | Disables public Swagger UI in production (optional `true` temporarily for debug) |
| `SUPABASE_DB_HOST` | `<session-pooler-host>` | No | Supabase Session Pooler host (IPv4-compatible) |
| `SUPABASE_DB_PORT` | `5432` | No | **Must be `5432` (Session Pooler), not `6543`** |
| `SUPABASE_DB_NAME` | `postgres` | No | Default Supabase DB name |
| `SUPABASE_DB_SSLMODE` | `require` | No | Enforces TLS to Supabase |
| `SUPABASE_DB_USER` | `postgres.<project-ref>` | No | Session Pooler username |
| `SUPABASE_DB_PASSWORD` | `<supabase-db-password>` | **SECRET** | Your Supabase PostgreSQL password |
| `DB_POOL_MAX_SIZE` | `5` | No | Matches Supabase Session Pooler friendly pool limit |
| `DB_POOL_MIN_IDLE` | `1` | No | Minimal idle connection footprint |
| `SUPABASE_URL` | `https://<project-ref>.supabase.co` | No | Base Supabase project HTTPS URL |
| `SUPABASE_SERVICE_ROLE_KEY` | `<supabase-service-role-key>` | **SECRET** | Private bucket access (Spring Boot only) |
| `SUPABASE_STORAGE_BUCKET` | `insightflow-storage` | No | Exact private bucket name |
| `SUPABASE_SIGNED_URL_TTL_SECONDS` | `120` | No | Clamped `10..600s` read URL expiry |
| `ANALYTICS_BASE_URL` | `https://<analytics-service>.onrender.com` | No | URL of Service 1 (no trailing slash) |
| `ANALYTICS_TIMEOUT_SECONDS` | `90` | No | Allows Render Free Python cold start + compute |
| `INTERNAL_API_KEY` | `<same-32+-char-random-secret>` | **SECRET** | Must match `insightflow-analytics` |
| `JWT_SECRET` | `<fresh-64-char-hex-secret>` | **SECRET** | Minimum 32 UTF-8 bytes (`HS256`) |
| `JWT_EXPIRATION_MS` | `86400000` | No | 24 hours |
| `CORS_ALLOWED_ORIGINS` | `https://<your-app>.vercel.app` | No | Set/update after Vercel creates production URL (no trailing slash) |
| `MAX_FILE_SIZE_MB` | `5` | No | Matches Python limit |
| `MAX_FILE_SIZE_BYTES` | `5242880` | No | `5 * 1024 * 1024` bytes |
| `MULTIPART_MAX_FILE_SIZE` | `6MB` | No | Spring multipart guard just above `5 MB` |
| `MULTIPART_MAX_REQUEST_SIZE` | `7MB` | No | Multipart envelope overhead |
| `JAVA_TOOL_OPTIONS` | `-XX:MaxRAMPercentage=65 -XX:+UseSerialGC -Xss512k -XX:ReservedCodeCacheSize=48m` | No | Already in `backend/Dockerfile` |

### 3.3 Vercel Project: `insightflow-frontend`
| Variable | Value | Secret? | Notes |
|---|---|---|---|
| `VITE_API_BASE_URL` | `https://<backend-service>.onrender.com` | No | Public client-side API URL (trailing slash auto-stripped by `client.js`) |

*(Never place `JWT_SECRET`, `INTERNAL_API_KEY`, DB credentials, or `SUPABASE_SERVICE_ROLE_KEY` in Vercel env vars.)*

---

## 4. Secure Service-to-Service Auth & Supabase Signed URL Handling

1. **Public Auth -> Spring Boot Only:** Browsers authenticate via `POST /api/v1/auth/register` and `POST /api/v1/auth/login` (BCrypt + `HS256` JWT). Python (`insightflow-analytics`) has no database access, no user table, and no Supabase Storage key.
2. **Spring Boot <-> Python (`X-Internal-Key`):** Every call to `/internal/v1/*` sends `X-Internal-Key`, verified in constant time via `hmac.compare_digest` (`main.py`). Both services refuse to start in production if default `change-me-local*` keys remain.
3. **Signed URL Security:**
   - **Reads (`/object/sign`):** Spring Boot generates a signed read URL expiring in `120s` (`SUPABASE_SIGNED_URL_TTL_SECONDS`).
   - **Writes for Cleaning (`v1+`) (`/object/upload/sign`):** Spring Boot generates a Supabase signed upload URL (Supabase fixed 2-hour token TTL) and passes `target_upload_url` to Python.
   - **Python SSRF & Redirect Defenses (`remote_file.py`):** Accepts only `https://` URLs whose hostname matches `ALLOWED_SIGNED_URL_HOSTS` and whose path starts with `/storage/v1/object/`. Both GET and PUT disable redirects (`follow_redirects=False`) **and** explicitly fail closed on `300 <= status_code < 400` with `502 STORAGE_REDIRECT_BLOCKED`.
   - **Log Hygiene & Immutability:** Signed `?token=` query strings are stripped from logs/errors, temporary `/tmp` CSVs are deleted in `finally`, and Supabase uploads use `x-upsert: false` so `v0.csv` and prior versions are never overwritten.

---

## 5. Vercel Project Setup, Build Settings, SPA Routing & Portfolio Compliance

1. **Hobby Plan Eligibility (Important):** Vercel Hobby is strictly for **personal, non-commercial use**. Keep the deployed InsightFlow site purely as a personal portfolio / technical demo (no commercial checkout, paid client work, SaaS signups for fees, or paid ads).
2. **Vercel Dashboard Setup:**
   - Import GitHub repository `sahilparab0405/insightflow`.
   - **Framework Preset:** `Vite`
   - **Root Directory:** `frontend`
   - **Build Command:** `npm run build` (`vite build`)
   - **Output Directory:** `dist`
   - **Install Command:** `npm install`
   - **Environment Variable:** Add `VITE_API_BASE_URL=https://<backend-service>.onrender.com`.
   - Deploy and copy the assigned `https://<your-app>.vercel.app` domain.
3. **Update Backend CORS:** Immediately set `CORS_ALLOWED_ORIGINS=https://<your-app>.vercel.app` in Render's `insightflow-backend` environment and allow it to redeploy.
4. **SPA Routing (`frontend/vercel.json`):** The rewrite `/(.*) -> /index.html` ensures hard refreshes on `/dashboard`, `/datasets`, `/datasets/:id`, and `/reports` return `200` with the React app rather than Vercel `404`.

---

## 6. CORS, Health Checks, Cold Starts & Timeout Configuration

- **CORS (`SecurityConfig.java`):** `CorsConfigurationSource` parses comma-separated `CORS_ALLOWED_ORIGINS` (`List<String>`), allows `GET, POST, PUT, PATCH, DELETE, OPTIONS`, headers `Authorization, Content-Type`, and exposes `Content-Disposition` so report/CSV/JSON downloads retain filenames in the browser. Ensure **no trailing slash** on `CORS_ALLOWED_ORIGINS` (e.g., `https://insightflow.vercel.app`, not `https://insightflow.vercel.app/`).
- **Parallel Cold-Start Warm-Up:** Opening `/login` or `/register` invokes `warmUpBackendQuietly()` -> `GET /api/v1/health`, which simultaneously wakes `insightflow-backend` and triggers `analyticsClient.checkHealth()` to wake `insightflow-analytics`.
- **Timeouts:**
  - Frontend Axios (`client.js`): `timeout: 95000` (`95s`), with a calm cold-start notice shown after `3s` on auth submit (`useAuthColdStart.js`).
  - Backend -> Python (`AnalyticsClientConfig.java`): `ANALYTICS_TIMEOUT_SECONDS=90` (`90s` connect + read).
  - **Edge Case to Test:** If both Render services are completely asleep and an authenticated user immediately uploads a CSV on `/dashboard` without first spending ~30s on `/login`, Spring Boot must wait for Python's cold start inside the `90s` budget (`95s` frontend timeout). Verify this works or document the single-retry behavior if the first cold upload exceeds `95s`.

---

## 7. Complete Public Functional Flow Test Plan

Use a **fresh non-personal test account** and a clean non-personal sample CSV (<= `5 MB`, <= `10,000` rows, e.g., synthetic retail/sales CSV) after all 3 services + Supabase are live:

1. **Auth & Cold Start:** Wait 15+ minutes for Render sleep (or verify fresh cold start after deploy), open the Vercel URL on `/login`, verify `GET /api/v1/health` wakes both services cleanly, register User A (`POST /api/v1/auth/register`), log out, log in (`POST /api/v1/auth/login`).
2. **SPA Routing:** Refresh directly on `/dashboard`, `/datasets`, `/reports` -> confirm HTTP `200` and page renders cleanly.
3. **Upload & Profiling:** Upload sample CSV (`POST /api/v1/datasets`) -> verify `201 CREATED`, `status=READY`, active version `v0`, row/column profile (`GET /api/v1/datasets/{id}/profile`), and paginated preview (`GET /api/v1/datasets/{id}/preview`).
4. **Data Cleaning & Versioning:** Run cleaning (`POST /api/v1/datasets/{id}/clean`, e.g., `trim_whitespace` + `drop_duplicates`) -> verify `v1` is created (`201`), `v0` remains intact (`GET /api/v1/datasets/{id}/versions`), switch active version between `v0` and `v1` (`PATCH /api/v1/datasets/{id}/active-version`).
5. **EDA & Charts:** Run `POST /api/v1/datasets/{id}/eda` and `POST /api/v1/datasets/{id}/charts` (with and without filter rules) -> verify charts render and theme-aware PNG export works.
6. **Insights:** Generate insights (`POST /api/v1/datasets/{id}/insights`) and re-fetch (`GET /api/v1/datasets/{id}/insights`) -> verify Dashboard KPIs update (`DashboardPage`) for the active version.
7. **Reports & Exports:**
   - Export CSV summary (`POST /api/v1/datasets/{id}/exports/summary` `format=CSV`) -> verify `Content-Disposition` filename & safe formula injection handling.
   - Export JSON summary (`format=JSON`) -> verify structured metadata, stats, and insights.
   - Generate PDF report (`POST /api/v1/datasets/{id}/reports`), inspect it on `/reports`, and download (`GET /api/v1/reports/{id}/download`) -> verify valid `%PDF-` file opens cleanly.

---

## 8. Security, Ownership, Signed URL Expiry, Deletion & Failure Testing

1. **Multi-User Isolation:** Register User B on the live site; using User B's JWT, request User A's dataset (`GET /api/v1/datasets/{id}`), preview, report (`GET /api/v1/reports/{reportId}`), and PDF download (`GET /api/v1/reports/{reportId}/download`) -> all must return `404` (never `200` or data leakage).
2. **Unauthenticated Access:** Hit protected endpoints without Bearer JWT -> `401 UNAUTHORIZED` JSON envelope. Hit `https://<analytics>.onrender.com/internal/v1/health` without `X-Internal-Key` -> `401 UNAUTHORIZED_INTERNAL_CALL`.
3. **Private Storage Check:** Copy the object key path inside `insightflow-storage` and verify unauthenticated HTTPS access to Supabase Storage returns access error (`400`/`404`), never raw CSV/PDF bytes.
4. **Signed URL Expiry Behavior (Observable Verification):** Temporarily test or inspect signed URL TTL (`120s` default); confirm Supabase Storage rejects an expired token with `403`/`400` and Spring Boot / Python maps it cleanly without exposing `?token=` in logs or API responses.
5. **Upload Limit Guard:** Attempt uploading a >`5 MB` CSV -> rejected cleanly (`413` / clear validation error), no orphan DB row or Storage object left behind.
6. **Dataset Deletion Cascade + Cloud Purge:** Delete User A's dataset (`DELETE /api/v1/datasets/{id}`) -> verify `204 No Content`, verify dataset & its reports vanish in UI (`ReportsPage`), and verify in **Supabase Storage** (`uploads/{userId}/{datasetId}/...`) and **Supabase Table Editor** that DB rows and storage objects are removed cleanly.
7. **Memory & Crash Check:** Monitor Render **Metrics / Logs** on both `insightflow-backend` and `insightflow-analytics` during a multi-thousand-row upload, clean, EDA, and PDF generation to confirm **zero OOMKilled (`137`) restarts** inside `512 MB` RAM.

---

## 9. Free-Tier Limits, Sleep Behaviour & Zero-Charge Safeguards

| Provider | Free Allowance | Sleep / Pause Rule | Overage / Billing Behavior (Verified Current Docs) |
|---|---|---|---|
| **Render Free** | `512 MB` RAM, fractional CPU, **750 free instance hours/month shared across both Render Free services** (not 750 per service), **5 GB/month** outbound bandwidth, **500 build pipeline minutes/month** | Spins down after **15 minutes** of zero inbound HTTP/WS traffic; **~30–60s** cold start | **Never add a payment method.** Exceeding 750 shared instance hours or 5 GB outbound bandwidth **suspends free services** until the next month; exceeding 500 build pipeline minutes blocks/fails further builds until monthly refresh — **zero surprise billing** |
| **Vercel Hobby** | **100 GB/month** Fast Data Transfer, **1M CDN requests/mo**, 200 projects, 100 deploys/day, 45m build limit | Static edge CDN (instant wake for UI) | **No overage billing**; pauses project on limit reset. Must remain **strictly personal, non-commercial portfolio use** |
| **Supabase Free** | **500 MB** PostgreSQL DB, **1 GB** Storage (`50 MB` max single object ceiling), **5 GB uncached egress**, **5 GB cached egress**, 50k MAUs | Database pauses after **7 days** of inactivity (manual Resume in Dashboard restores data) | Free tier enforces quotas with Spend Cap enabled and no payment method attached (grace period / warning rather than surprise billing); never upgrade or attach payment method |

**Critical Operational Rule:** **Do NOT set up UptimeRobot / cron keep-alive pingers** against Render. Running 2 services 24/7 consumes `2 x 730 = 1,460` hours/month, exhausting Render's 750-hour pool halfway through the month! Letting them sleep after 15 minutes keeps monthly usage tiny for portfolio demos. Before sharing a portfolio link with a recruiter after >7 days of inactivity, open Supabase Dashboard and confirm the project is **Active** (click **Restore / Resume** if paused).

---

## 10. Rollback & Troubleshooting Playbook

### 10.1 Troubleshooting Common Cloud Issues
- **Render `backend` deploy fails on startup:** Check Render logs.
  - `JWT_SECRET must be a non-default secret...`: replace `change-me-local*` or short key with 64-char random secret.
  - `Flyway` / `Connection refused` or IPv6 error: confirm `SUPABASE_DB_HOST` is the **Session Pooler** host (`aws-*.pooler.supabase.com`) and `SUPABASE_DB_PORT=5432`, `sslmode=require`.
- **Render `backend` or `analytics` hits `512 MB` OOM (`Exit 137`):**
  - Lower `MAX_FILE_SIZE_MB` (e.g. `5` -> `3`) and `MAX_ROWS` (`10000` -> `5000`), or adjust `JAVA_TOOL_OPTIONS` `-XX:MaxRAMPercentage=60` in Render env vars without changing source code.
- **Browser shows CORS error on Vercel:**
  - Verify `CORS_ALLOWED_ORIGINS` on `insightflow-backend` matches your exact `https://...vercel.app` origin with **no trailing slash** and **no extra spaces**.
- **`503 ANALYTICS_UNAVAILABLE` or timeout on first request:**
  - Cold start took longer than expected; wait 15–30 seconds and retry (or open `/login` first so `warmUpBackendQuietly()` wakes both Render services).
- **Supabase Storage `502` or bucket error after 7+ idle days:**
  - Check Supabase Dashboard -> project likely paused for 7-day inactivity; click **Restore project** and wait ~1–2 minutes.

### 10.2 Clean Rollback Procedure (Zero Impact on Local Dev)
1. **Service Rollback on Render:** In Render Dashboard, either **Rollback** to the previous successful deploy or **Suspend** the web service (`Settings -> Suspend Web Service`) so it stops consuming hours while keeping logs intact.
2. **Frontend Rollback on Vercel:** Under **Deployments**, promote the previous working deployment, or delete the Vercel project.
3. **Database / Bucket Cleanup (if abandoning deployment):** Truncate/clean test rows in Supabase SQL Editor and empty `insightflow-storage`; local Windows `MySQL84`, `local-h2`, `.env`, and local `storage/` remain 100% unaffected.
