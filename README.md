# InsightFlow – Smart Data Analytics & Intelligence Platform

InsightFlow is a full-stack CSV analytics platform where authenticated users upload datasets, inspect quality profiles, apply versioned data cleaning (`v0 -> v1+`), run filtered exploratory data analysis (EDA) and charts, generate deterministic rule-based insights, track live dashboard metrics, and export PDF reports alongside formula-safe CSV/JSON analytical summaries.

---

## Live Demo

**Live Website:** https://insightflow-nf0cxjiwd-sahilparab0405s-projects.vercel.app

### Try the Deployed Application
1. Open the live URL above and click **Register** to create a demo account (no email confirmation needed), then **Log in**.
2. Upload a small CSV dataset (for example, download [sample-datasets/sample-sales.csv](sample-datasets/sample-sales.csv) or use your own CSV within the free-tier `5 MB` / `10,000`-row cloud cap).
3. Explore **Profile & Preview**, create a cleaned version (`v1+`), build interactive **EDA & Charts**, generate **Insights**, and export **CSV / JSON** summaries or **PDF** reports.

> **Free-Tier Cold Start & Testing Status:** Both backend services run on Render's Free tier and spin down after 15 minutes of inactivity, so the first request after idle sleep may take ~30–60 seconds while the backend and analytics containers wake up (the login/register page warms `/api/v1/health` automatically). Initial live checks verified deployment across Vercel, Render, and Supabase plus categorical `Bar`, `Pie`, and `Donut` chart builder flows; full production end-to-end QA (including numeric chart verification) is tracked in [docs/live-deployment-status.md](docs/live-deployment-status.md).

---

## Implemented Features

- **Authentication & Per-User Ownership Isolation:** JWT authentication, BCrypt password hashing, CORS allow-list enforcement, and strict resource isolation (`404 Not Found` on foreign or non-existent dataset, analysis, and report IDs).
- **Hardened CSV Ingestion (`v0` Immutable Baseline):** Streaming validation (`25 MB`, `100,000` rows, `100` columns), delimiter detection (`,`, `;`, `\t`), UTF-8/BOM and Latin-1 decoding, quoted thousands parsing (`"1,234.56"`), UUID storage under `STORAGE_ROOT` outside web static directories, startup recovery, and quarantine-safe cascading deletion.
- **Versioned Data Cleaning (`v1+`):** Preserves `v0.csv` permanently while applying ordered pipelines (`trim_whitespace`, `remove_duplicates`, `drop_rows_missing_threshold`, numeric/categorical imputation, and explicit ambiguity-checked `DATETIME`/`NUMERIC`/`BOOLEAN`/`TEXT` type conversions) coordinated via cross-process file locks.
- **Filtered EDA & Visualizations:** Summary statistics (mean, median, mode, min, max, std dev, Q1/Q3/IQR, skewness, IQR outlier fences), histograms, category frequencies, Pearson & Spearman correlations (capped at 25 non-ID numeric columns), `8` whitelisted filter operators, and `7` chart types (`bar`, `line`, `histogram`, `scatter`, `pie`, `donut`, `box`) with theme-aware PNG export.
- **Deterministic Insights Engine:** `8` documented rules (missing data, duplicates, IQR/z-score outliers, skewness, category dominance, low variance/constant detection, moderate/strong/redundant correlation, and linear time-series trend detection), excluding ID-like columns (`> 95%` unique) automatically.
- **Live Dashboard:** Per-user KPIs, active-version insight counts (latest completed run per dataset's active version), filterable analysis execution feed, recent datasets, and Quick Upload.
- **PDF Reports & Formula-Safe Summary Exports:** Single-pass analytical CSV/JSON summaries (`sanitize_csv_cell` neutralizing `=`, `+`, `-`, `@`, `\t`, `\r`, `\n` while preserving finite negative numbers like `-45.50`), ReportLab + thread-safe Matplotlib PDF reports with XML markup escaping and `PROPAGATION_REQUIRES_NEW` crash-safe persistence.

---

## Architecture

### Cloud Deployment Architecture (Live)

InsightFlow is deployed across free-tier managed cloud infrastructure with strict service boundaries:

- **Frontend — Vercel Hobby (`insightflow`, root `frontend/`):** React + Vite SPA deployed from `main`, configured with `VITE_API_BASE_URL` pointing to `https://insightflow-backend-k095.onrender.com` and `frontend/vercel.json` SPA routing.
- **Main Backend — Render Free, Singapore (`insightflow-backend`, Docker):** Java / Spring Boot API at `https://insightflow-backend-k095.onrender.com`. Handles JWT auth, `CORS_ALLOWED_ORIGINS` enforcement for the Vercel frontend, ownership checks, Flyway migrations, and orchestration.
- **Analytics Service — Render Free, Singapore (`insightflow`, Docker):** Python / FastAPI microservice at `https://insightflow-3wo6.onrender.com`. The browser does not communicate with Python directly; backend-to-Python requests from `insightflow-backend` (`ANALYTICS_BASE_URL`) are authenticated using `INTERNAL_API_KEY` through the `X-Internal-Key` header.
- **Database — Supabase Free, Tokyo (PostgreSQL):** Connected from `insightflow-backend` via the Supabase Session Pooler (`SPRING_PROFILES_ACTIVE=supabase`) with credentials managed in Render environment variables.
- **File Storage — Supabase Storage (Private Bucket `insightflow-storage`):** Backend-controlled access (`STORAGE_MODE=supabase` on Spring Boot, `STORAGE_MODE=url` on Python). `SUPABASE_SERVICE_ROLE_KEY` remains exclusively on `insightflow-backend`, which mints short-lived signed URLs for Python processing.

Production secrets (`JWT_SECRET`, `INTERNAL_API_KEY`, database credentials, `SUPABASE_SERVICE_ROLE_KEY`) and cloud caps (`MAX_FILE_SIZE_MB`, `MAX_ROWS`) are stored only in Render and Vercel environment settings — never in GitHub or `.env.example`. See [docs/live-deployment-status.md](docs/live-deployment-status.md) for the full configuration and verification matrix.

### Local Development Architecture

```mermaid
flowchart LR
    UI["React 18 + Vite UI (:5173)\nTailwind CSS · Recharts 3"]
    API["Spring Boot 4.1.3 API (:8080)\nJWT · CORS · Ownership · Flyway"]
    DB["MySQL 8.4 (:3306)\n(or H2 local-h2 for offline tests)"]
    Py["Python FastAPI Analytics (:8001)\n127.0.0.1 only · X-Internal-Key\nPandas · NumPy · Matplotlib · ReportLab"]
    Disk["Shared STORAGE_ROOT\nuploads/{userId}/{datasetId}/vN.csv\nreports/{userId}/{reportId}.pdf"]

    UI -->|"HTTP/JSON + Bearer JWT"| API
    API -->|"JDBC"| DB
    API -->|"Internal HTTP + X-Internal-Key"| Py
    API --- Disk
    Py --- Disk
```

See [docs/architecture.md](docs/architecture.md) for the service responsibility matrix, `V1__baseline.sql` ER relationships, and cross-process locking details.

---

## Tech Stack

| Layer | Technology & Versions |
|---|---|
| **Frontend** | React `18.3.1`, Vite `7.x`, React Router `7`, Tailwind CSS `3.4.17`, Axios, Recharts `3`, Vitest `5.1.2`, ESLint `9` |
| **Backend API** | Java (Maven compilation target `21`, runtime verified on JDK `26.0.2`), Spring Boot `4.1.3`, Spring Security + JJWT `0.13.0`, Flyway (`flyway-mysql`, `flyway-database-postgresql`), Springdoc OpenAPI `3.3.0`, Maven Wrapper |
| **Analytics Service** | Python `3.12`, FastAPI `0.168.1`, Uvicorn `0.57.0`, Pydantic `2.14.4`, Pandas `3.1.2`, NumPy `2.5.5`, Matplotlib `3.11.2`, ReportLab `5.1.3`, `httpx 0.29.0`, Pytest `9.2.0` |
| **Database & Storage** | Supabase PostgreSQL + Private Storage (`supabase` cloud profile); MySQL `8.4.9` LTS + local `STORAGE_ROOT` (`mysql` local profile); H2 `MODE=MySQL` (`local-h2` test/smoke profile) |

---

## Prerequisites

- **Java JDK 21+** (verified with JDK 26.0.2; Maven is **not** required globally — `backend/mvnw` / `backend/mvnw.cmd` is included)
- **Python 3.11+** (verified with Python 3.12.4 + `venv`)
- **Node.js 22–26 & npm** (verified with Node 25.2.1; Node 26 LTS recommended)
- **MySQL Server 8.4** *(required for `mysql` persistent mode; optional if running quick tests/smoke mode with `local-h2`)*

---

## Environment Configuration

1. Copy the template file at the repository root:
   ```powershell
   Copy-Item .env.example .env
   ```
2. Edit `.env` locally and replace placeholders before running with MySQL or exposing locally:

| Variable | Description | Example / Default |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `mysql` (persistent MySQL 8.4) or `local-h2` (in-memory demo/test mode) | `mysql` |
| `FRONTEND_PORT`, `BACKEND_PORT`, `ANALYTICS_PORT` | Local service ports | `5173`, `8080`, `8001` |
| `CORS_ALLOWED_ORIGINS` | Allowed browser origin for Spring Boot CORS | `http://localhost:5173` |
| `ANALYTICS_BASE_URL` | Base URL for Spring Boot → Python calls | `http://127.0.0.1:8001` |
| `INTERNAL_API_KEY` | Shared secret header (`X-Internal-Key`, min 32 chars recommended) | *(replace placeholder)* |
| `STORAGE_ROOT` | **Explicit absolute path** shared by Java and Python outside `frontend/public` and Git | `/abs/path/to/insightflow/storage` |
| `JWT_SECRET` | HMAC-SHA signing secret (64+ characters recommended) | *(replace placeholder)* |
| `JWT_EXPIRATION_MS` | JWT validity duration in ms | `86400000` (24h) |
| `MAX_FILE_SIZE_MB`, `MAX_ROWS`, `MAX_COLUMNS`, `ANALYTICS_TIMEOUT_SECONDS` | CSV limits and sync HTTP timeout | `25`, `100000`, `100`, `30` |
| `MYSQL_HOST`, `MYSQL_PORT`, `MYSQL_DB` | MySQL server coordinates | `127.0.0.1`, `3306`, `insightflow` |
| `MYSQL_USER`, `MYSQL_PASSWORD` | Runtime least-privilege MySQL user (`SELECT, INSERT, UPDATE, DELETE`) | `insightflow_app` |
| `FLYWAY_DB_USER`, `FLYWAY_DB_PASSWORD` | Migration MySQL user (`+ CREATE, ALTER, INDEX, REFERENCES`) | `insightflow_migrator` |
| `VITE_API_BASE_URL` | Leave empty in dev to proxy `/api` to `http://localhost:8080` via Vite | *(empty)* |

> **Important working directory note:** `backend/src/main/resources/application.yml` resolves `.env` via `optional:file:.env[.properties],optional:file:../.env[.properties]`. Run backend commands from inside `backend/`.

---

## Database Setup

### Option A: Native MySQL 8.4 (Recommended Full Setup)
Create the schema and least-privilege accounts in MySQL (never use `root` at runtime):

```sql
CREATE DATABASE IF NOT EXISTS insightflow CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

CREATE USER 'insightflow_app'@'127.0.0.1' IDENTIFIED BY 'replace-with-strong-app-password';
GRANT SELECT, INSERT, UPDATE, DELETE ON insightflow.* TO 'insightflow_app'@'127.0.0.1';

CREATE USER 'insightflow_migrator'@'127.0.0.1' IDENTIFIED BY 'replace-with-strong-migrator-password';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON insightflow.* TO 'insightflow_migrator'@'127.0.0.1';
FLUSH PRIVILEGES;
```

Flyway automatically runs `V1__baseline.sql` on backend startup.

> **Optional Docker Compose Note:** [docker-compose.yml](docker-compose.yml) is provided as an optional MySQL 8.4 container template for convenience (note its default fallback username is `insightflow_user` rather than the split `insightflow_app`/`insightflow_migrator` setup). Local verification used native MySQL `8.4.9`; `docker-compose.yml` was not runtime-tested.

### Option B: Quick Offline H2 Mode (`local-h2`)
Set `SPRING_PROFILES_ACTIVE=local-h2` in `.env` (or pass `-Dspring-boot.run.profiles=local-h2`) to run an in-memory H2 database (`MODE=MySQL`) without installing MySQL. Data resets when the backend stops.

---

## Running the Application Locally

Start the three services in **three separate terminals** (Windows PowerShell examples; on macOS/Linux use `.venv/bin/activate` and `./mvnw`):

1. **Terminal 1 – Python Analytics Service (`127.0.0.1:8001`):**
   ```powershell
   cd analytics-service
   python -m venv .venv
   .\.venv\Scripts\Activate.ps1
   pip install -r requirements.txt
   uvicorn app.main:app --host 127.0.0.1 --port 8001
   ```
2. **Terminal 2 – Spring Boot Backend (`localhost:8080`):**
   ```powershell
   cd backend
   .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=mysql"
   ```
   *(Or use `-Dspring-boot.run.profiles=local-h2` for H2 mode.)*
3. **Terminal 3 – React Frontend (`http://localhost:5173`):**
   ```powershell
   cd frontend
   npm ci
   npm run dev
   ```

Open `http://localhost:5173`, register an account, and upload [sample-datasets/sample-sales.csv](sample-datasets/sample-sales.csv) (`12` rows, including quoted thousands `"1,234.56"`, negative currency `-45.50`, missing values, dates, and boolean flags).

---

## Testing & Performance Verification

### Verified Automated & Integration Tests

| Layer | Command | Latest Verified Result |
|---|---|---|
| **Python Analytics & Benchmarks** | `cd analytics-service; .\.venv\Scripts\python.exe -m pytest` | **44 passed, 0 failed** (`13.10s`; includes `STORAGE_MODE=url` & redirect-blocking tests) |
| **Spring Boot H2 Suite** | `cd backend; .\mvnw.cmd test` | **58 passed, 0 failed, 0 skipped** (`46.312s`; includes cloud storage MockMvc & secret validator tests) |
| **Live Supabase PostgreSQL Integration** | `cd backend; $env:SPRING_PROFILES_ACTIVE="supabase"; .\mvnw.cmd test -Dtest=LiveSupabaseIT` | **1 passed, 0 failed, 0 skipped** (`65.05s`; PostgreSQL `17.12` Session Pooler) |
| **Frontend Vitest + Lint + Build** | `cd frontend; npm test; npm run lint; npm run build` | **38 passed** (10 files), **0 lint errors**, Vite production build succeeded (`6.28s`) |
| **Live MySQL 8.4 Integration** | `cd backend; .\mvnw.cmd test -Dtest=LiveMySqlIT` | **1 passed** in Phase 10 pre-cloud verification *(not re-run after M1–M3 cloud changes while local `MySQL84` remained stopped)* |

**Live Deployment Verification Summary:**
- Render (`insightflow` Python analytics + `insightflow-backend` Spring Boot) and Vercel (`insightflow`) deployed cleanly and CORS redeploy succeeded.
- Interactive Chart Builder verified live for categorical `Bar Chart + Category + Count`, `Pie Chart + Category + Count`, and `Donut Chart + Category + Count`; numeric chart types and full production E2E flows remain pending verification in [docs/live-deployment-status.md](docs/live-deployment-status.md).

**10,000-Row Warm Analytics Benchmarks (`test_performance_benchmarks.py`):**
- Profile: `0.152s` (`< 3.0s` target)
- EDA: `0.260s` (`< 2.0s` target)
- Chart Aggregation: `0.057s` (`< 2.0s` target)
- Single-Pass CSV Summary Export: `0.485s`
- Single-Pass Multi-Section PDF Report: `0.810s`

---

## API Overview

All public routes live under `/api/v1` and require `Authorization: Bearer <token>` (except `/api/v1/health`, `/api/v1/auth/register`, `/api/v1/auth/login`, `/v3/api-docs`, and `/swagger-ui.html`). Interactive HTTP documentation is documented in:
- [docs/api-contracts.md](docs/api-contracts.md)
- [docs/insightflow.http](docs/insightflow.http) (VS Code REST Client / IntelliJ HTTP Client requests)
- Live Swagger UI: `http://localhost:8080/swagger-ui.html` (when backend is running)

Example quick login & upload via curl:
```bash
curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"demo.analyst@insightflow.local","password":"DemoPassword123!"}'

curl -s -X POST http://localhost:8080/api/v1/datasets \
  -H "Authorization: Bearer <JWT_TOKEN>" \
  -F "file=@sample-datasets/sample-sales.csv"
```

---

## Screenshots

Captured locally using a fresh demo account and [sample-datasets/sample-sales.csv](sample-datasets/sample-sales.csv):

- **Dashboard Overview:** ![Dashboard Overview](docs/screenshots/dashboard.png)
- **Dataset Profile & Preview:** ![Dataset Profile](docs/screenshots/dataset-profile.png)
- **EDA & Chart Builder:** ![EDA and Charts](docs/screenshots/eda-charts.png)
- **Deterministic Insights:** ![Deterministic Insights](docs/screenshots/insights.png)
- **Reports & Analytical Exports:** ![Reports and Exports](docs/screenshots/reports.png)

---

## Known Limitations

- **Single-Instance MVP Storage:** `STORAGE_ROOT` locks and startup recovery assume a single backend + single local filesystem instance rather than distributed multi-node object storage.
- **Frontend Bundle Size Warning:** `vite build` reports a single main JS chunk (`~845 kB > 500 kB`); route-level `React.lazy` code splitting was deferred.
- **Test-Only Library Warning:** `pytest` emits 1 `StarletteDeprecationWarning` (`httpx` in `starlette.testclient`) internal to FastAPI's test client.
- **Optional `docker-compose.yml` Untested:** The MySQL-only Docker Compose file was created for optional contributor convenience and has not been runtime-tested against Docker Desktop.

---

## Documentation & Phase Walkthroughs

- [Live Deployment Status](docs/live-deployment-status.md) · [Deployment Checklist](docs/deployment-checklist.md) · [Architecture Guide](docs/architecture.md) · [Architecture Decisions](docs/DECISIONS.md) · [API Contracts](docs/api-contracts.md) · [Checklist](docs/checklist.md)
- Cloud Migration Reports (M1–M4): [M1-A](docs/phase-m1a-report.md) · [M1-B](docs/phase-m1b-report.md) · [M2](docs/phase-m2-report.md) · [M3](docs/phase-m3-report.md) · [M4 Plan](docs/phase-m4-deployment-plan.md)
- Phase Reports: [0](docs/phase-0-report.md) · [1](docs/phase-1-report.md) · [2](docs/phase-2-report.md) · [3](docs/phase-3-report.md) · [4](docs/phase-4-report.md) · [5](docs/phase-5-report.md) · [6](docs/phase-6-report.md) · [7](docs/phase-7-report.md) · [8](docs/phase-8-report.md) · [9](docs/phase-9-report.md) · [10](docs/phase-10-report.md)
- Walkthroughs & Interview Q&A: [0](docs/walkthrough-phase-0.md) · [1](docs/walkthrough-phase-1.md) · [2](docs/walkthrough-phase-2.md) · [3](docs/walkthrough-phase-3.md) · [4](docs/walkthrough-phase-4.md) · [5](docs/walkthrough-phase-5.md) · [6](docs/walkthrough-phase-6.md) · [7](docs/walkthrough-phase-7.md) · [8](docs/walkthrough-phase-8.md) · [9](docs/walkthrough-phase-9.md) · [10](docs/walkthrough-phase-10.md)

---

## AI-Assisted Development Disclosure

AI-assisted coding and review tools were used iteratively during the architecture planning, implementation, test generation, and documentation refinement of InsightFlow. All analytics logic, security boundaries, schemas, and tests were reviewed and verified against local execution and automated test suites.

---

## License

Released under the [MIT License](LICENSE).
