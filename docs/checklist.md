# InsightFlow – Implementation Checklist

**Current Phase:** Phase 10 In Progress (GitHub Preparation & Release)  
**Workspace Directory:** `<project-root>` (`insightflow/`)

---

## Phase 0 – Discovery and Planning
- [x] Confirm project workspace (`<project-root>`)
- [x] Inspect installed tools (`java` 26.0.2, `node` 25.2.1, `npm` 11.6.2, `python` 3.12.4, `pip` 26.3, `git` 2.51.2)
- [x] Verify target ports (`5173`, `8080`, `8001`, `3306`) are free
- [x] Compare Spring Boot `4.1.3` vs `4.2.0` and select `4.1.3` (with `springdoc 3.3.0` on existing JDK 26)
- [x] Select Vite `7.x` (`^7.0.0`) + React `18.3.1` + Tailwind `3.4.17`, keeping Node.js 26 LTS as recommended target while testing existing Node 25 first
- [x] Defer MySQL 8 installation to a dedicated pre-Phase 3 step (not required for Phase 1 basic scaffolding)
- [x] Refine dataset version integrity (`v0` registration, uniqueness, version tracking, two-phase concurrency locking)
- [x] Specify CSV/JSON summary export public & internal APIs
- [x] Refine CSV formula-injection sanitizer & `pytest` edge-case matrix preserving negative numbers
- [x] Finalize exact vs range dependency policy, lockfiles, and reproducible install commands
- [x] Update `docs/DECISIONS.md`, `docs/checklist.md`, `docs/phase-0-report.md`, and `docs/walkthrough-phase-0.md`
- [x] **User Gate:** Review final Phase 0 decisions and explicitly approve start of Phase 1

## Phase 1 – Foundation (No MySQL Installation Required Yet)
- [x] Create repo root files (`.gitignore`, `.env.example`, optional `docker-compose.yml`, `README.md` skeleton)
- [x] Scaffold `analytics-service/` (FastAPI + `.venv` on Python 3.12 + exact `requirements.txt` + `/internal/v1/health`)
- [x] Scaffold `backend/` (Spring Boot `4.1.3` + Maven Wrapper on JDK 26 + `V1__baseline.sql` tested on H2 `MODE=MySQL` + `/api/v1/health` calling Python)
- [x] Scaffold `frontend/` (React `18.3.1` + Vite `7.3.8` + Tailwind `3.4.17` + Router + Axios + Recharts + `package-lock.json`, verified on existing Node `25.2.1`)
- [x] Verify all 3 services start cleanly (`:5173`, `:8080`, `:8001`) and Spring Boot calls Python `/internal/v1/health`
- [x] Write `docs/walkthrough-phase-1.md` and `docs/phase-1-report.md`
- [x] **User Gate:** Review Phase 1 report and approve start of Phase 2

## Phase 2 – Frontend Foundation
- [x] Configure design tokens in `tailwind.config.js` (`colors`, `spacing`, `radius`, `typography`) and dark/light CSS variables
- [x] Build `AppLayout`, `Sidebar`, `TopBar`, routing, and all 16 reusable UI primitives (`StatCard`, `DataTable`, `UploadDropzone`, `ColumnTypeBadge`, `FilterBar`, `ChartCard`, `CorrelationHeatmap`, `InsightCard`, `EmptyState`, `LoadingSkeleton`, `ErrorBanner`, `ConfirmDialog`, `ToastViewport`)
- [x] Build Login and Register pages (UI + client-side validation + Axios Bearer & `401` interceptor)
- [x] Configure Vitest + React Testing Library and verify tests, ESLint, Vite build, and responsive drawer/breakpoints
- [x] Write `docs/walkthrough-phase-2.md` and `docs/phase-2-report.md`
- [x] **User Gate:** Review Phase 2 report, set up MySQL 8.4 LTS, and approve start of Phase 3

## Pre-Phase 3 Setup Step – Database Installation
- [x] Install native **MySQL 8.4 LTS** (or `8.0`) Community Server (Server + CLI only, port `3306`) and create `insightflow` database/user

## Phase 3 – Backend & Database Core
- [x] Verify Flyway migrations (`users`, `datasets`, `dataset_versions`, `dataset_columns`, `analyses`, `insights`, `reports`) against live MySQL 8
- [x] Implement JPA entities, repositories, DTOs, and global `@RestControllerAdvice` error envelope
- [x] Implement BCrypt + JWT authentication (`/auth/register`, `/auth/login`, `/auth/me`)
- [x] Implement ownership checks (`404` on cross-user access) and Swagger/OpenAPI (`springdoc 3.3.0`) docs
- [x] Write MockMvc & repository tests (JUnit 5 + H2 MySQL mode) and live MySQL 8.4.9 cascade integration check
- [x] Write `docs/walkthrough-phase-3.md` and `docs/phase-3-report.md`
- [x] **User Gate:** Review Phase 3 report and approve start of Phase 4

## Phase 4 – Dataset Processing (MVP Checkpoint 1)
- [x] Implement CSV upload (`POST /datasets`), short transaction boundaries (`DatasetTransactionHelper`), UUID disk storage, and multipart limit handling
- [x] Implement Python streaming CSV parser (encoding/delimiter detection, validation, limits), post-parse typing, and profiler + preview
- [x] Register `v0` transactionally in `dataset_versions`, `dataset_columns`, and `PROFILE` analysis
- [x] Implement startup recovery (`StorageRecoveryService` before traffic), shared `STORAGE_ROOT` mismatch detection, and quarantine-then-purge delete
- [x] Implement dataset list (search, sort, paging), detail, bounded preview, profile, and cascade delete
- [x] Connect React auth (`AuthContext`, `ProtectedRoute`, `LoginPage`, `RegisterPage`) and `DatasetsPage` / `DatasetDetailPage` Preview & Profile tabs
- [x] Write and run Python `pytest`, Java H2 + `LiveMySqlIT`, frontend Vitest/ESLint/Vite build, and live 3-service E2E + restart persistence tests
- [x] Write `docs/api-contracts.md`, `docs/walkthrough-phase-4.md`, and `docs/phase-4-report.md`
- [x] **User Gate:** Review Phase 4 report and approve start of Phase 5

## Phase 5 – Analytics Engine (MVP Checkpoint 2)
- [x] Implement Python cleaning engine (whitelisted ops, `v{N}` file creation, before/after summary)
- [x] Implement concurrency-safe two-phase version allocation & active-version switching (`v0` vs `v1`+)
- [x] Implement EDA statistics, distributions, Pearson/Spearman correlations, and whitelisted filters
- [x] Implement chart data engine (bar, line, histogram, scatter ≤ 2,000 pts, pie/donut, box summary)
- [x] Connect React Profile, Cleaning, and EDA/Charts tabs + PNG export
- [x] Write pytest fixture tests (hand-calculated stats, cleaning, filters, charts)
- [x] Write `docs/walkthrough-phase-5.md` and Phase 5 report
- [x] **User Gate:** Review Phase 5 report and approve start of Phase 6

## Phase 6 – Insights
- [x] Implement deterministic insight rules (Section 14) with documented thresholds config
- [x] Persist and retrieve `insights` linked to `analysis_id` and `dataset_version`
- [x] Connect `InsightCard` UI with evidence and suggested actions
- [x] Write pytest fixture tests (one per rule + no-insight case)
- [x] Write `docs/walkthrough-phase-6.md` and Phase 6 report
- [x] **User Gate:** Review Phase 6 report and close Phase 6 (Phase 7 awaiting explicit approval)

## Phase 7 – Dashboard Integration
- [x] Implement `GET /dashboard/summary` and `GET /analyses` from live database records
- [x] Connect React Dashboard (`StatCard`, recent analyses, activity, quick upload, empty state)
- [x] Verify zero hardcoded/mock values anywhere in frontend or backend
- [x] Write `docs/walkthrough-phase-7.md` and Phase 7 report
- [x] **User Gate:** Review Phase 7 report and approve start of Phase 8

## Phase 8 – Reporting & Exports
- [x] Implement Python `reportlab` + `matplotlib` PDF report generator (`POST /internal/v1/datasets/{id}/report`)
- [x] Implement `POST /datasets/{id}/reports`, `GET /reports`, `GET /reports/{id}/download` with version tracking
- [x] Implement CSV/JSON summary export (`POST /datasets/{id}/exports/summary`) using `sanitize_csv_cell()`
- [x] Connect React Reports tab and Reports History page
- [x] Write pytest & MockMvc tests for PDF content, CSV formula injection, and negative number preservation
- [x] Write `docs/walkthrough-phase-8.md` and Phase 8 report
- [ ] **User Gate:** Review Phase 8 report and approve start of Phase 9

## Phase 9 – Testing & Refinement
- [x] Run performance benchmarks (10,000-row profile < 3s, EDA/charts < 2s)
- [x] Run security checks (IDOR, path traversal, malformed CSV, formula injection, CORS, internal key)
- [x] Verify accessibility (keyboard nav, contrast, labels) and responsive breakpoints
- [x] Close all outstanding issues
- [x] Write `docs/walkthrough-phase-9.md` and Phase 9 report

## Phase 10 – GitHub Preparation
- [x] Finalize `docs/architecture.md`, `docs/api-contracts.md`, Postman/`.http` collection, `sample-datasets/`
- [x] Complete `README.md` with honest status, setup guide, screenshots, diagrams, and AI-disclosure statement
- [ ] Verify clean-clone setup from README and full test suite pass
- [ ] Write `docs/walkthrough-phase-10.md` and Phase 10 report

---

## Master Completion Checklist (Section 20)
- [x] Upload works with valid files and gives clear errors for invalid ones
- [x] CSV parsing handles real datasets (delimiters, encodings, missing values)
- [x] Statistics match known examples
- [x] Charts reflect the selected columns, and filters change the results
- [x] Cleaning produces versions and correct before-and-after summaries
- [x] Insights come from real calculations and show their evidence
- [x] PDF reports contain actual analysis
- [x] Data persists correctly, including after a restart
- [x] Frontend, backend, database and Python service are connected
- [x] No fake or hardcoded numbers anywhere
- [x] Authentication and ownership checks are verified
- [x] All test suites pass and responsive layouts are verified
- [x] README, diagrams, screenshots and sample datasets are complete
- [ ] A fresh clone runs by following the README
- [x] The owner can explain every phase using the walkthrough documents (Phases 0–9 complete; Phase 10 in progress)
