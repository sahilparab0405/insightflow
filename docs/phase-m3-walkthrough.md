# InsightFlow — Phase M3 Walkthrough (Plain-English Summary)

## What Phase M3 Prepared
Phases M1 and M2 gave InsightFlow PostgreSQL support and private Supabase Storage support, **but the services still ran only on your laptop**.  
Phase M3 packages both backend services into lightweight **Docker containers**, tunes memory and timeouts for **Render Free (`512 MB` RAM per service)**, closes a subtle redirect gap in signed-URL handling, and prepares the React frontend for **Vercel Hobby** hosting.

> **Important honesty note:** Because Docker CLI is not installed on this local machine and cloud hosting services are not provisioned yet, container builds, `512 MB` RAM execution, and live Vercel/Render/Supabase Storage round-trips are **prepared and locally code-tested, not yet executed in live containers**. That live check happens in **Phase M4**.

---

## 1. Two Lightweight Dockerfiles (`backend/` and `analytics-service/`)

### Spring Boot (`backend/Dockerfile`)
- **Multi-stage build:** Stage 1 (`eclipse-temurin:21-jdk-jammy`) compiles the Spring Boot JAR using the Maven Wrapper (`./mvnw`). Stage 2 (`eclipse-temurin:21-jre-jammy`) copies **only** the compiled `app.jar` into a slimmer JRE-only runtime image, avoiding compiler/build bloat inside the running container.
- **Non-root user:** Runs as the unprivileged system user `insightflow`.
- **Render port & bind address:** Reads Render's assigned `PORT` environment variable (`-Dserver.port=${PORT:-8080}`) and binds to `0.0.0.0` so Render's router can reach it.
- **512 MB JVM budget (`JAVA_TOOL_OPTIONS`):**
  - `-XX:MaxRAMPercentage=65` caps JVM heap around `~330 MB` so heap + metaspace + thread stacks + code cache stay under `512 MB`.
  - `-XX:+UseSerialGC` avoids G1GC's heavier background memory overhead on single-CPU / low-RAM containers.
  - `-Xss512k` shrinks per-thread stack memory, paired with Tomcat `max-threads: 20` and `spring.jmx.enabled=false`.
  - `-XX:ReservedCodeCacheSize=48m` caps JIT code-cache growth.
- **`.dockerignore`:** Excludes `target/`, `.git/`, `*.log`, `.env`, `.env.*`, and `HELP.md` so local secrets or compiled targets are never sent into the image.

### Python Analytics (`analytics-service/Dockerfile`)
- **Base image:** `python:3.12-slim` with `PYTHONDONTWRITEBYTECODE=1`, `PYTHONUNBUFFERED=1`, and headless `MPLBACKEND=Agg` for `matplotlib`.
- **Single Uvicorn worker (`--workers 1`):** Multiple Python worker processes would duplicate Pandas, NumPy, Matplotlib, and ReportLab in memory and exceed `512 MB`. One worker handles `5 MB` / `10,000`-row cloud caps within a single process.
- **Non-root user & Render port:** Runs as `insightflow`, binds `0.0.0.0:${PORT:-8001}`.
- **`.dockerignore`:** Excludes `.venv/`, `__pycache__/`, `tests/`, `.env`, `.env.*`, and caches.

---

## 2. Production Secret Guards & Signed-URL Hardening

- **Java fail-fast (`ProductionSecretValidator.java`):** When `REQUIRE_PRODUCTION_SECRETS=true` (cloud deployment), Spring Boot refuses to start if `JWT_SECRET` or `INTERNAL_API_KEY` is blank, shorter than 32 bytes/characters, or still starts with the local placeholder prefix `change-me-local`. Local `local-h2` / `mysql` modes leave this off (`false`) so existing local workflows keep working untouched.
- **Python fail-fast (`validate_production_settings` in `analytics-service/app/main.py`):** When `ENV=production`, startup fails immediately if `INTERNAL_API_KEY` still uses `change-me-local` (or is under 32 chars), or if `STORAGE_MODE=url` without `ALLOWED_SIGNED_URL_HOSTS`.
- **Explicit HTTP redirect blocking (`remote_file.py`):** Setting `follow_redirects=False` in `httpx` prevents automatically following a `3xx`, **but `httpx` still returns the `3xx` response object instead of raising an error**. Phase M3 adds an explicit `300 <= status_code < 400` check in both `download_signed_csv` and `upload_signed_csv`, failing closed with HTTP `502` (`STORAGE_REDIRECT_BLOCKED`).
- **Signed URL expiry clarification (`SupabaseStorageService.java`):**
  - Read URLs (`POST /storage/v1/object/sign/{bucket}/{key}`) honor our clamped `10..600s` `expiresIn` setting (`120s` default).
  - Upload URLs (`POST /storage/v1/object/upload/sign/{bucket}/{key}`) use Supabase's fixed 2-hour upload token policy (`{}` body).
- **Dynamic limit messages & Swagger toggle:** Error messages in `AnalyticsClient.java` and `ReportService.java` now read configured limits (`insightflow.analytics.timeout-seconds`, `insightflow.limits.max-file-size-mb`) instead of hardcoding `30s` or `25 MB`. `SPRINGDOC_ENABLED` lets production turn Swagger UI off cleanly.

---

## 3. Vercel SPA Routing & Cold-Start UX (`frontend/`)

- **`frontend/vercel.json`:** Routes any client path (`/(.*)`) to `/index.html` so refreshing `/dashboard`, `/datasets`, `/datasets/:id`, or `/reports` on Vercel does not return a `404`.
- **`frontend/src/api/client.js`:**
  - Strips trailing slashes from `VITE_API_BASE_URL` so `https://api.example.com/` never creates double-slash URLs like `//api/v1/...`.
  - Raises Axios timeout from `30,000 ms` to `95,000 ms` so Render Free cold starts (typically 30–60s) can succeed without premature client timeouts.
  - Adds `warmUpBackendQuietly()` which pings `/api/v1/health` quietly on Login/Register mount when `VITE_API_BASE_URL` is configured.
- **`useAuthColdStart.js`, `LoginPage.jsx`, `RegisterPage.jsx`:** If login or registration takes longer than 3 seconds while Render wakes up, the form displays a calm status notice ("Waking up the backend server...") instead of looking frozen, and replaces raw network errors with a clear retry message.

---

## 4. Five Interview Questions & Answers

1. **Why did you use a multi-stage Dockerfile for Spring Boot instead of a single `FROM openjdk` image?**  
   A single-stage build ships the full JDK, Maven wrapper cache, and Java source files into the deployed container, bloating image size and attack surface. A multi-stage build compiles `app.jar` in `eclipse-temurin:21-jdk-jammy` and copies only the runnable JAR into `eclipse-temurin:21-jre-jammy`, producing a smaller runtime image with no build toolchain inside.

2. **Why choose `-XX:+UseSerialGC` and `-XX:MaxRAMPercentage=65` on a `512 MB` container?**  
   JVM heap (`-Xmx`) is only part of container memory—the JVM also needs memory for metaspace, thread stacks, JIT code cache, and native buffers. Setting heap to ~65% leaves ~180 MB for non-heap memory and OS overhead, while SerialGC uses smaller internal structures and fewer GC threads than G1GC on small single-vCPU containers.

3. **Why wasn't `httpx(..., follow_redirects=False)` alone enough to block redirects on signed storage URLs?**  
   With `follow_redirects=False`, `httpx` stops following `Location` headers, **but it still returns the HTTP `302` or `307` response normally** rather than raising an error. Without explicitly checking `300 <= resp.status_code < 400`, downstream logic could misinterpret a `302`/`307` or fail ambiguously; explicitly rejecting `3xx` enforces fail-closed SSRF protection.

4. **Why does a React + Vite app need `vercel.json` rewrites when deployed to static hosting?**  
   BrowserRouter uses paths like `/dashboard` or `/datasets/123` that do not exist as physical files inside `dist/`. Without a catch-all rewrite to `/index.html`, refreshing those URLs asks Vercel's static server for `/dashboard/index.html` and returns HTTP `404`.

5. **Why keep `workers=1` on Uvicorn in Python when Render serves multiple endpoints?**  
   Each Uvicorn worker forks an independent Python interpreter process, multiplying Pandas, NumPy, Matplotlib, and ReportLab base memory footprint across workers. On a `512 MB` container, even two workers risk hitting the cgroup OOM killer during concurrent CSV/PDF processing; one worker with bounded `5 MB` / `10,000`-row inputs stays predictable.
