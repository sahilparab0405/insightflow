# Phase 0 Walkthrough – Discovery, Architecture & Decisions

## 1. What Phase 0 Accomplished
Phase 0 is the engineering preparation step before writing any application code or installing dependencies. We confirmed the project workspace (`<project-root>`), audited the tools already installed on your Windows laptop, verified all four service ports are free, compared framework versions (`Spring Boot 4.1.3` vs `4.2.0`, `Vite 7.x` vs `8.x`, `Node 25` vs `26 LTS`), kept setup lightweight by avoiding Docker Desktop, global Maven, and unnecessary JDK installs, deferred MySQL 8 installation until Phase 3 actually needs it, and resolved design gaps around dataset version concurrency, CSV/JSON exports, and safe CSV formula escaping.

## 2. Planned Request & Data Flow
When InsightFlow runs, requests follow a clean three-tier path:
1. **Browser (`React` on `:5173`)** sends JSON or multipart requests with a JWT (`Authorization: Bearer ...`) to **Spring Boot (`:8080`)**. React never calls Python directly.
2. **Spring Boot (`:8080`)** validates the JWT, checks resource ownership in **MySQL (`:3306`)**, saves uploaded files under `storage/uploads/{userId}/{datasetId}/v{N}.csv`, and calls **Python FastAPI (`127.0.0.1:8001`)** with `X-Internal-Key`.
3. **Python FastAPI (`:8001`)** resolves the file strictly by UUID + version number under `STORAGE_ROOT`, performs deterministic `pandas`/`numpy`/`matplotlib`/`reportlab` computation, and returns JSON or PDF/CSV bytes to Spring Boot, which saves analysis/report metadata in MySQL.

## 3. What Each Phase 0 File Does
- `docs/DECISIONS.md`: Records architectural rules (D1–D10) and Phase 0 engineering decisions (D11–D19) covering version concurrency, export endpoints, CSV safety, Spring Boot `4.1.3` + Vite `7.x` selection, and lockfile policies.
- `docs/checklist.md`: Tracks phased milestones from Phase 0 through Phase 10, including the pre-Phase 3 MySQL setup gate and Section 20 completion criteria.
- `docs/phase-0-report.md`: Summarizes the environment audit, version comparisons, required vs optional software, disk/RAM estimates, and minimal setup sequence.
- `docs/walkthrough-phase-0.md`: This plain-English study guide for understanding and presenting Phase 0 in interviews.

## 4. How to Verify Environment Readiness
Run these checks in PowerShell before starting Phase 1:
- Check Java: `java -version` (JDK `26.0.2` installed).
- Check Node & Python: `node -v`, `python --version`.
- Check ports are free: `Get-NetTCPConnection -LocalPort 5173,8080,8001,3306 -ErrorAction SilentlyContinue`.
- *(Later, before Phase 3)* Check MySQL: `mysql --version`.

## 5. Five Interview Questions & Short Answers (Phase 0)

1. **Why did you choose Spring Boot `4.1.3` over `3.5.16` and `4.2.0`?**
   - *Answer:* Spring Boot `3.5.x` reached OSS end-of-life in June 2026 and does not officially support JDK 26. Between `4.1.3` and `4.2.0`, both support JDK 26 and `springdoc 3.3.0`, but `4.1.3` is a mature `.3` patch release focused on stability (supported until July 2027), whereas `4.2.0` is a brand-new `.0` minor release with no patches yet.

2. **Why did you defer MySQL installation until Phase 3 and avoid Docker Desktop?**
   - *Answer:* Docker Desktop on Windows adds WSL2/Hyper-V VM overhead (~1.5–3+ GB RAM) just to run one database. Phase 1 only scaffolds the three services and verifies the Spring Boot → Python health check (with Flyway SQL tested on H2 `MODE=MySQL`), so installing native MySQL 8.4 LTS right before Phase 3 keeps early setup fast and lightweight (~150–400 MB RAM when active, 0 MB when stopped).

3. **How do you prevent race conditions if a user clicks "Clean Dataset" twice at the same time?**
   - *Answer:* We use a two-phase version allocation pattern. A millisecond DB transaction locks the `datasets` row (`FOR UPDATE`) to reserve `nextVersion = max + 1` as `status = 'PROCESSING'` and immediately releases the DB lock. Python writes `v{nextVersion}.csv` without holding any DB lock, and a second short transaction marks it `READY` (or cleans up on error).

4. **Why does React talk only to Spring Boot instead of calling the Python FastAPI service directly?**
   - *Answer:* Spring Boot is the single security gateway—owning JWT authentication, BCrypt password hashing, ownership checks (`404` for other users' datasets), and MySQL persistence. Python binds to `127.0.0.1` behind a shared `X-Internal-Key` secret so no browser client can bypass authorization.

5. **How do you prevent CSV formula injection without corrupting legitimate negative numbers like `-42.5`?**
   - *Answer:* Naive escaping prefixes `'` onto anything starting with `-`, turning `-42.5` into text. Our `sanitize_csv_cell()` helper first outputs native finite numbers directly, allows strings matching a strict finite negative-number regex (`^-(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?$`) unchanged, and prefixes `'` to any other cell (or whitespace-trimmed cell) starting with `=`, `+`, `-`, `@`, `\t`, `\r`, or `\n` (such as `-1+1` or `=cmd|...`).
