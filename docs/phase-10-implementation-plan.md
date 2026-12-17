# InsightFlow – Phase 10 Implementation Plan (GitHub Preparation & Release)

**Date:** 2026-12-17  
**Status:** Planning Only (Awaiting ChatGPT review and explicit user approval)  
**Workspace:** `<project-root>` (`insightflow/`)

---

## 1. Objective & Strict Safety Boundaries

Prepare InsightFlow for a clean, honest, reproducible GitHub release inside a **dedicated Git repository at `insightflow/` only**, without touching the unrelated parent Git repository (`<parent-dir>/.git`), leaking secrets/local artifacts, modifying runtime application behavior, or introducing unnecessary dependencies.

---

## 2. Exact Files to Create or Modify (Proposed)

| File | Action | Purpose |
|---|---|---|
| `insightflow/.git/` *(local Git repo)* | **Create via `git init`** | Isolate version control strictly inside `insightflow/`. Never touch `<parent-dir>/.git`. |
| `README.md` | **Rewrite / Update** | Complete GitHub landing page reflecting actual Phases 1–9 implementation, architecture diagram, stack versions, MySQL + H2 setup, `.env` guide, test commands, API examples, screenshots (if curated), known limitations, and AI-disclosure statement. |
| `docs/architecture.md` | **Create** | Concise architecture guide with three-tier service diagram, storage/security model (`v0` immutability, cross-process locks, `STORAGE_ROOT` isolation), and MySQL V1 schema overview matching `V1__baseline.sql`. |
| `docs/api-contracts.md` | **Update (minor)** | Update title/status from Phase 7 to Phase 9 complete; document `405 METHOD_NOT_ALLOWED`, FastAPI `422 VALIDATION_ERROR`, MVC `MissingServletRequestParameterException`/`MissingServletRequestPartException`/`NoResourceFoundException` envelopes, and `/v3/api-docs` / `/swagger-ui.html`. |
| `docs/insightflow.http` | **Create** | Lightweight, zero-dependency HTTP request collection (VS Code REST Client / IntelliJ HTTP Client compatible) covering health, auth, datasets, clean, EDA, charts, insights, dashboard, summary exports, and PDF reports using environment variables/placeholders. |
| `.gitignore` | **Verify / Refine if needed** | Confirm `.env`, `storage/`, `.venv/`, `node_modules/`, `target/`, `dist/`, `.pytest_cache/`, `*.log`, `backend/HELP.md` (if desired) stay excluded. |
| `docs/screenshots/*.png` | **Optional Create (see Section 6)** | Curated clean UI screenshots from verified local screens (Dashboard, Dataset Workspace, EDA/Charts, Insights, Reports) — only if user approves keeping clean screenshots in repo. |
| `LICENSE` | **Optional Create (see Section 6)** | Standard `MIT` (or user-selected) license file matching Master Prompt Section 18. |
| `docs/` path cleanup | **Sanitize before commit** | Replace machine-specific Windows paths and `file`-URI links in docs with relative repo links or `<project-root>` before public commit. |
| `docs/checklist.md` | **Update** | Fix stale header (`Phase 10 Complete`), check Phase 10 items, and mark Master Completion Checklist (`Section 20`) items after verification passes. |
| `docs/phase-10-report.md` & `docs/walkthrough-phase-10.md` | **Create** | Final Phase 10 completion report, clean-clone verification evidence, and beginner walkthrough with 5 interview questions & answers. |

**Unchanged by plan:** Zero modifications to `analytics-service/app/**`, `analytics-service/tests/**`, `backend/src/**`, `backend/pom.xml`, `frontend/src/**`, `frontend/package.json`, `V1__baseline.sql`, `.env`, or MySQL schema/credentials.

---

## 3. Detailed Phase 10 Plan by Workstream

### 3.1 Git Safety & Repository Initialization
1. Verify current directory has no `.git` and check `git --version`.
2. Initialize inside the workspace root **only**:
   - `git -C "<insightflow-root>" init -b main`
3. Verify repository boundary:
   - Run `git -C "<insightflow-root>" rev-parse --show-toplevel` and assert it resolves strictly to `insightflow/`.
4. Configure local repo line endings cleanly if needed without altering user/global git config unless helpful.
5. Check `git status --ignored` before **every** `git add`:
   - Confirm `.env` is ignored and NEVER tracked.
   - Confirm `storage/`, `analytics-service/.venv/`, `backend/target/`, `frontend/node_modules/`, `frontend/dist/`, `__pycache__/`, `.pytest_cache/`, and `backend/.mvn/wrapper/maven-wrapper.jar` are ignored.
6. Run a pre-commit secret scan over staged/tracked files (`git grep` / PowerShell scan) verifying no database passwords, real `JWT_SECRET`, real `INTERNAL_API_KEY`, private keys, or personal file paths are included.
7. Make small, logical commits (e.g., foundation/config/migrations, analytics-service, backend API, frontend UI, docs/sample-datasets/README) with clear descriptive messages — **stop before any remote push** (`git remote` / `git push` is only performed if/when explicitly instructed).

### 3.2 `README.md` Content Outline (Strictly Honest & Reproducible)
1. **Overview & Implemented Features (Phases 1–9):** Clear list of what works right now (Auth/JWT, CSV Upload & Profiling, Versioned Cleaning `v0 -> v1+`, Filtered EDA & 7 Chart Types, 8 Deterministic Insight Rules, Dashboard KPIs/History, PDF Reports + Formula-Safe CSV/JSON Summary Exports).
2. **Architecture Diagram:** Clean Mermaid / ASCII diagram showing React (`:5173`) → Spring Boot (`:8080`, JWT + CORS) → MySQL `8.4` (`:3306`) & Python FastAPI (`127.0.0.1:8001`, `X-Internal-Key`) + shared `STORAGE_ROOT`.
3. **Technology Stack & Actual Verified Versions:** Java (`pom.xml` target `21`, verified runtime JDK `26.0.2`), Spring Boot `4.1.3`, Springdoc `3.3.0`, Flyway `V1`, MySQL `8.4.9`, Python `3.12` + FastAPI `0.168.1` + Pandas `3.1.2` + ReportLab `5.1.3` + Matplotlib `3.11.2`, React `18.3.1` + Vite `7.x` + Tailwind `3.4.17` + Recharts `3`.
4. **Prerequisites & Step-by-Step Local Setup:**
   - Copying `.env.example` → `.env` and filling `JWT_SECRET`, `INTERNAL_API_KEY`, `STORAGE_ROOT`, and MySQL credentials.
   - MySQL `8.4` database & split-account creation (`insightflow_app` + `insightflow_migrator`) — with H2 `local-h2` mode explained clearly for quick offline smoke/tests.
   - Exact setup & run commands for `analytics-service`, `backend`, and `frontend`, plus expected working directories (`backend/` for `../.env`).
   - Honest note on `docker-compose.yml` (optional MySQL container template provided, untested in local Windows verification which used native MySQL `8.4.9`).
5. **Testing & Benchmarks Commands:** Exact verified commands for Pytest (`41 passed` + 10k-row benchmarks), Spring Boot H2 (`46 passed`), Live MySQL (`LiveMySqlIT`), Vitest (`36 passed`), ESLint, and Vite build.
6. **API Overview & Sample Requests:** Link to [docs/api-contracts.md](docs/api-contracts.md), [docs/insightflow.http](docs/insightflow.http), Swagger UI (`/swagger-ui.html`), and `sample-datasets/sample-sales.csv`.
7. **Screenshots:** Real curated screenshots in `docs/screenshots/` (only if captured/added in Section 6).
8. **Known Limitations & AI-Assisted Development Disclosure:**
   - Document single-instance local storage assumption, Vite `~845 kB` main chunk warning (`React.lazy` deferred), Starlette `testclient` deprecation warning in pytest, optional `docker-compose.yml` not runtime-tested, and an explicit plain-language AI-assisted development acknowledgement.

### 3.3 API Documentation (`docs/api-contracts.md` + `docs/insightflow.http`)
- **Existing sufficiency:** `docs/api-contracts.md` + Springdoc OpenAPI (`/v3/api-docs`, `/swagger-ui.html`) already document every endpoint thoroughly, needing only a Phase 9 error-envelope sync.
- **Practical value addition:** Adding **`docs/insightflow.http`** (~150–200 lines) provides copy-free clickable HTTP requests for manual testing/demos in VS Code (`REST Client`) or JetBrains IDEs without installing Postman or adding repository dependencies.

### 3.4 Clean-Clone Release Verification Sequence
After local Git commits are created inside `insightflow/`:
1. Clone cleanly into a **separate temporary directory** outside `insightflow/` (e.g., `%TEMP%\insightflow-clean-clone` or `<scratch>\insightflow-verify-clone`):
   - `git clone "<insightflow-root>" "<clean-clone-path>"`
   - Verify `.env`, `storage/`, `node_modules/`, `.venv/`, and `target/` are **not** present in the clone!
2. Follow `README.md` step-by-step inside the clean clone:
   - Copy `.env.example` → `.env` with fresh local H2 / temporary storage path (`local-h2` + temporary `STORAGE_ROOT` outside the repo, avoiding touching the main `.env` or production MySQL data!).
   - Create fresh Python venv (`pip install -r requirements.txt`) and run `pytest -v`.
   - Run `.\mvnw.cmd test` (`local-h2`, proving Maven wrapper bootstrap + tests succeed from clean clone).
   - Run `npm ci`, `npm test -- --run`, `npm run lint`, and `npm run build` in `frontend/`.
   - Optionally smoke-boot Python (`:8001`) + Spring Boot `local-h2` (`:8080`) on free verification or stopped ports cleanly after shutting down, checking `/api/v1/health`, upload, and clean shutdown.
3. Also verify existing workspace test suites remain green and delete the temporary clean-clone verification directory afterward (without touching any project caches/installers).

---

## 4. Ordered Implementation Sequence

1. Confirm user decisions (Section 6 below).
2. Finalize documentation: write `docs/architecture.md`, update `docs/api-contracts.md`, write `docs/insightflow.http`, update `README.md`, sanitize local paths in `docs/` (if approved), optionally capture/commit `docs/screenshots/*.png` and add `LICENSE`.
3. Update `docs/checklist.md` (header + Phase 10 items once ready + Section 20 verified items).
4. Initialize dedicated `insightflow/.git` repo (`git -C ... init`), verify `rev-parse --show-toplevel`, stage cleanly in small logical commits, verify `git status --ignored` and secret-free diff (`git log`, `git grep` check).
5. Run clean-clone verification from a fresh clone of `insightflow/.git` following `README.md` and record exact commands and outputs.
6. Write `docs/phase-10-report.md` and `docs/walkthrough-phase-10.md` (5 interview Q&As) and commit the final Phase 10 documentation cleanly.
7. Stop and present complete Phase 10 verification evidence.

---

## 5. Security Checklist Before Commit

- [ ] `git rev-parse --show-toplevel` points strictly to `<project-root>` (never `<parent-dir>`).
- [ ] `.env` does not appear in `git ls-files` or any commit tree.
- [ ] `storage/` (CSVs, PDFs, `.trash/`, `.ops/`) does not appear in `git ls-files`.
- [ ] Zero real passwords, `JWT_SECRET`, `INTERNAL_API_KEY`, or OS-specific secrets exist in any tracked file.
- [ ] `node_modules/`, `analytics-service/.venv/`, `backend/target/`, `frontend/dist/`, and logs remain ignored.

---

## 6. Decisions Requiring User / ChatGPT Approval Before Execution

1. **`LICENSE` File:** Should Phase 10 add a standard **MIT License** file at `insightflow/LICENSE` (recommended for portfolio/student GitHub repos), another license, or omit `LICENSE`?
2. **UI Screenshots (`docs/screenshots/`):** Should Phase 10 capture 4–5 clean screenshots (`Dashboard`, `Datasets/Profile`, `EDA & Charts`, `Insights`, `Reports`) from a fresh test account running locally and commit them in `docs/screenshots/` for `README.md`? (Recommended: **Yes**, using non-personal test user data so zero personal emails/data appear.)
3. **Sanitizing Personal OS Paths in Historical Docs (`docs/`):** Several Phase 0–9 docs contain machine-specific absolute paths or `file`-URI links. Should Phase 10 replace those paths/links in `docs/` with relative links (`./...` or `<project-root>/...`) before publishing? *(Approved: Yes.)*
4. **Source-Review Bundle Files (`docs/phase-7-frontend-source-review.md`, `docs/phase-9-source-review*.md`):** Together these 5 ChatGPT review files total ~`324 KB` of pasted source listings. Should they be kept in `docs/`, moved/excluded via `.gitignore`, or deleted before the initial GitHub commit while preserving all phase plans, reports, and walkthroughs? (Recommended: remove the temporary ChatGPT source-review dumps so `docs/` stays focused and clean, OR keep if you want the full audit log in Git.)
5. **`.http` Request Collection vs. Postman JSON:** Is a dependency-free **`docs/insightflow.http`** file approved in place of a separate Postman v2.1 JSON export (or do you want both)?

---

**Strict Confirmation:** Planning and inspection only. No Git commands were run, and no source code, tests, dependencies, `.env`, or database state were modified. Awaiting ChatGPT review and your explicit approval before beginning Phase 10 execution.
