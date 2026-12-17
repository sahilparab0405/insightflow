# InsightFlow – Phase 0 Report (Final): Discovery, Architecture Review & Plan

**Phase:** 0 (Discovery and Planning)  
**Date:** 2026-12-16  
**Confirmed Workspace:** `<project-root>` (`insightflow/`)  
**Application Code Written:** None (no code written, no software installed, no packages downloaded)

---

## 1. Workspace & Environment Inspection

- **Workspace:** Confirmed `<project-root>` as the dedicated project workspace (sibling directories are unrelated and untouched). Only `docs/` planning files exist.
- **Existing Software Observed (Keep & Reuse):**
  - **JDK:** `26.0.2` (`C:\Program Files\Java\jdk-26.0.2`, `JAVA_HOME` configured) — **Keep (do NOT install JDK 21)**
  - **Python / pip:** `3.12.4` / `26.3` — **Keep (use isolated `.venv`)**
  - **Node.js / npm:** `v25.2.1` / `11.6.2` — **Test temporarily in Phase 1 before deciding whether Node 26 LTS is needed**
  - **Git:** `2.51.2.windows.1`
- **Not Installed (And Not Installing Now):**
  - `mvn` (replaced by project-local **Maven Wrapper** `mvnw.cmd`)
  - `docker` (not required; no Docker Desktop installation)
  - `mysql` / `mysqld` (**deferred to a separate pre-Phase 3 setup step**)
- **Port Availability:** `5173` (Frontend), `8080` (Spring Boot), `8001` (Python FastAPI), `3306` (MySQL) — all **FREE**.

---

## 2. Final Technology Selections & Comparisons

### 2.1 Spring Boot `4.1.3` vs `4.2.0` Comparison → **Selected: `4.1.3`**
| Criterion | Spring Boot `4.1.3` *(Selected)* | Spring Boot `4.2.0` |
| :--- | :--- | :--- |
| **Release Type & Maturity** | `.3` patch/maintenance release (Nov 20, 2026) on Spring Framework `7.0.x`; bug fixes & dependency stability | Brand-new `.0` minor feature release (Nov 19, 2026) on Spring Framework `7.1.0` / Security `7.2.0`; zero patches yet |
| **OSS Support Window** | Through **July 31, 2027** | Active 4.2 line |
| **Java 26 Compatibility** | **Full support** (Java 17–27 baseline) | **Full support** (Java 17–27 baseline) |
| **Springdoc Compatibility** | **Verified with `springdoc-openapi-starter-webmvc-ui:3.3.0`** | Verified with `springdoc 3.3.0` |
| **Verdict** | **Selected:** Battle-tested `.3` stability without `.0` regressions, full JDK 26 support, no Lombok needed, uses `RestClient`. | Unnecessary `.0` risk for a student project. |

### 2.2 Vite Major Version & Node.js Strategy → **Selected: Vite `7.x` (`"^7.0.0"`)**
- **Vite `7.x` vs `8.x`:** Selected **Vite `7.x`** (`"^7.0.0"` in `package.json`, exact version locked in `package-lock.json`). Vite `7.x` uses the established esbuild + Rollup pipeline that works reliably with `react` `18.3.1`, `tailwindcss` `3.4.17` (PostCSS + `tailwind.config.js`), `recharts` `3.x`, and `vitest`, avoiding Vite `8.x`'s Rolldown bundler transition quirks.
- **Node.js `v25.2.1` vs `26 LTS`:** **Node.js 26 LTS** (`Active LTS` until Apr 2029) is the recommended target (`"engines": { "node": ">=22 <27" }`). We will **not** auto-install Node 26 LTS upfront—in Phase 1 we first verify whether existing `Node.js v25.2.1` runs Vite 7 scaffolding cleanly, keeping setup lightweight.

### 2.3 Lightweight Setup & Deferred MySQL Timing
- **JDK 26 & Python 3.12 kept:** No JDK 21 download/install. Configure `maven-surefire-plugin` with Mockito/ByteBuddy agent support (`-XX:+EnableDynamicAgentLoading` / `-javaagent` as needed on JDK 26).
- **No Docker Desktop, no global Maven:** `docker-compose.yml` remains strictly optional; `mvnw` / `mvnw.cmd` handles Maven builds inside `backend/`.
- **MySQL 8 deferred to Pre-Phase 3:** Phase 1 basic scaffolding (`React :5173`, `Spring Boot :8080` → `Python :8001` health check, plus Flyway `V1__baseline.sql` tested via H2 `MODE=MySQL` in `mvnw.cmd test`) does **not** require MySQL to be installed yet. Native **MySQL 8.4 LTS** (or `8.0`) Community Server (Server + CLI only, `~550–750 MB` binaries, `~150–400 MB` active RAM, `0 MB` when stopped) becomes a dedicated setup step right before **Phase 3 (Backend & Database Core)**.

---

## 3. Final Recommended Stack & Dependency Version Policy

| Layer | Package / Tool | Version Policy (Exact vs Range) | Lock / Reproducibility |
| :--- | :--- | :--- | :--- |
| **Java Runtime** | JDK `26.0.2` (existing) | Exact local JDK (`<java.version>21</java.version>` bytecode target) | `backend/pom.xml` |
| **Node Runtime** | Node `26 LTS` recommended (`25.2.1` tested first) | Range `"node": ">=22 <27"` | `frontend/package.json` `engines` |
| **Python Runtime** | Python `3.12.4` (existing) | `>=3.11,<3.14` | `analytics-service/.venv` |
| **Database** | MySQL `8.4 LTS` (or `8.0.x`) | `8.x` series *(installed pre-Phase 3)* | Flyway `db/migration/V*.sql` |
| **Frontend** | `react`, `react-dom` | **Exact:** `"18.3.1"` | `frontend/package-lock.json` (`npm ci`) |
| **Frontend** | `vite` | **Range:** `"^7.0.0"` | `package-lock.json` |
| **Frontend** | `react-router-dom` | **Range:** `"^7.18.7"` | `package-lock.json` |
| **Frontend** | `axios` | **Range:** `"^1.22.0"` | `package-lock.json` |
| **Frontend** | `recharts`, `react-is` | **Range:** `"^3.11.3"` | `package-lock.json` |
| **Frontend** | `tailwindcss`, `postcss`, `autoprefixer` | **Range:** `"^3.4.17"` | `package-lock.json` |
| **Frontend** | `vitest`, `@testing-library/react` | **Range:** `"^5.1.2"` (Vitest) | `package-lock.json` |
| **Backend** | `spring-boot-starter-parent` | **Exact:** `4.1.3` (manages starters, Flyway, MySQL driver, H2, JUnit 5, Mockito) | `pom.xml` BOM + Maven Wrapper (`mvnw.cmd`) |
| **Backend** | `io.jsonwebtoken:jjwt-api`, `impl`, `jackson` | **Exact:** `0.13.0` | `pom.xml` |
| **Backend** | `org.springdoc:springdoc-openapi-starter-webmvc-ui` | **Exact:** `3.3.0` | `pom.xml` |
| **Analytics** | `fastapi`, `uvicorn[standard]`, `pydantic`, `pandas`, `numpy`, `matplotlib`, `reportlab`, `pytest`, `httpx` | **Exact `==` pins:** `fastapi==0.165.2`, `uvicorn[standard]==0.55.0`, `pydantic==2.14.4`, `pandas==3.1.2`, `numpy==2.5.5`, `matplotlib==3.11.2`, `reportlab==5.1.3`, `pytest==9.2.0`, `httpx==0.28.1` | `analytics-service/requirements.txt` (`pip install -r requirements.txt`) |

### Reproducible Install Commands (For Future Phases — Not Executed Now)
```powershell
# Analytics Service (Phase 1)
cd analytics-service
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt

# Frontend (Phase 1 — after initial lockfile creation, use npm ci for clean installs)
cd ..\frontend
npm ci

# Backend (Phase 1 — via Maven Wrapper, no global mvn required)
cd ..\backend
.\mvnw.cmd test
```

---

## 4. Refinements Summary (Scope & Architecture Unchanged)

- **Refinement 1 – Dataset Version Integrity (`D11`):**
  - `v0` registered atomically after Python profiling succeeds (`dataset_versions` row with `version_number = 0`, `parent_version = NULL`, `status = 'READY'`, `stored_name = 'v0.csv'`, plus `dataset_columns` and initial `PROFILE` analysis with `dataset_version = 0`). Failed uploads create no `v0` rows.
  - Uniqueness via `UNIQUE (dataset_id, version_number)` and `UNIQUE (dataset_id, dataset_version, position)`; monotonic numbering (`0, 1, 2, ...`); `v0.csv` immutable.
  - `dataset_version INT NOT NULL DEFAULT 0` + indexes on `dataset_columns`, `analyses`, `insights`, and `reports`.
  - Concurrency-safe two-phase allocation: millisecond DB lock (`PESSIMISTIC_WRITE` + `@Version`) reserves `nextVersion` as `PROCESSING` and releases the lock before Python writes `v{nextVersion}.csv`; final short txn marks `READY` (or cleans up on failure). `DELETE` returns `409 Conflict` while any version is `PROCESSING`.
- **Refinement 2 – CSV/JSON Summary Export APIs (`D12`):**
  - Public `POST /api/v1/datasets/{id}/exports/summary` (`format: "csv" | "json"`, optional `datasetVersion`, optional `filters`) with JWT + ownership check and `Content-Disposition` / `X-Content-Type-Options: nosniff` headers.
  - Internal `POST /internal/v1/datasets/{id}/export/summary` returning JSON (`NaN`/`Inf` → `null`) or formula-safe tabular CSV (`section,column_name,metric,value,notes`).
- **Refinement 3 – Safe CSV Formula-Injection Sanitizer (`D13`):**
  - `sanitize_csv_cell()` preserves `None`/`NaN`/non-finite → `""`, `bool` before `int`, finite native numbers unquoted, and strict finite negative numeric strings (`^-(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?$`) unchanged, while prefixing `'` to any other cell whose value or `lstrip(" \t\r\n")` begins with `=`, `+`, `-`, `@`, `\t`, `\r`, or `\n`. Covered by a full `pytest` edge-case matrix.

---

## 5. Required vs Optional Software, Resource Estimates & Setup Sequence

### Required vs Optional Software
- **Required now (already installed):** JDK `26.0.2`, Python `3.12.4`, Git `2.51.2`, Node.js `v25.2.1` (to be tested first; Node `26 LTS` is the recommended target).
- **Required later (before Phase 3):** **MySQL `8.4 LTS` (or `8.0`) Community Server** (Server + CLI only).
- **Optional (not required):** Docker Desktop, global Maven (`mvn`), Node `26 LTS` (unless Node 25 fails a Phase 1 check), MySQL Workbench, Postman.

### Estimated Local Storage & RAM *(Estimates Only)*
| Component | Estimated Disk | Estimated Active RAM |
| :--- | :--- | :--- |
| **Phase 1–2 Baseline (JDK + Python `.venv` + `node_modules` + Maven cache)** | ~1.2 – 1.7 GB | ~550 – 1,100 MB (Vite + Spring Boot + FastAPI running together) |
| **Adding MySQL 8.4 LTS (Pre-Phase 3+)** | + ~1.5 – 2.0 GB (binaries + `datadir`/logs) | + ~150 – 400 MB when active (`0 MB` when stopped) |
| **Local `storage/` (sample CSVs/PDFs)** | ~50 – 250 MB | — |
| **Total Estimated Footprint (Full Stack)** | **~2.8 – 4.0 GB disk** | **~0.7 – 1.5 GB RAM** |

### Minimal Setup Sequence
1. Approve Phase 0 plan.
2. **Phase 1 (no new global installs):** Create `.env.example`, `.gitignore`, scaffold `analytics-service/.venv`, `backend/` (Spring Boot `4.1.3` + `mvnw.cmd`), `frontend/` (React `18.3.1` + Vite `7.x` + Tailwind `3.4.17` on existing Node `25.2.1`), verify all 3 services start and `Spring Boot /api/v1/health` → `Python /internal/v1/health`.
3. **Phase 2:** Build frontend design tokens, layout shell, reusable components, and auth screens.
4. **Pre-Phase 3 Step:** Install native **MySQL 8.4 LTS** (Server + CLI only) and create the `insightflow` database before running live DB persistence and Flyway migrations in Phase 3.

---

## 6. Remaining Technical Gaps (Verified During Phase 1 / Phase 3)
1. Verify existing `Node.js v25.2.1` runs Vite `7.x` + Tailwind `3.4.17` + Vitest cleanly in Phase 1 (only upgrade to Node `26 LTS` if incompatible).
2. Verify `maven-surefire-plugin` + Mockito/ByteBuddy agent arguments under JDK `26.0.2` + Spring Boot `4.1.3` in Phase 1.
3. Verify Flyway `JSON` DDL compatibility between live MySQL `8.4 LTS` and H2 `MODE=MySQL` test runs in Phase 3.
