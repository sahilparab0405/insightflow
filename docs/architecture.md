# InsightFlow Architecture

InsightFlow is built as a decoupled three-tier web platform combining a React dashboard, a Spring Boot REST API / security / persistence layer, a MySQL 8 relational database managed via Flyway, and a localhost-only Python FastAPI analytics & PDF reporting microservice.

---

## 1. High-Level System Diagram

```mermaid
flowchart LR
    Browser["React 18 + Vite UI (:5173)\nTailwind CSS · Recharts 3"]
    API["Spring Boot 4.1.3 REST API (:8080)\nJWT Auth · CORS · Ownership · Orchestration"]
    DB["MySQL 8.4 (:3306)\n(or H2 local-h2 profile for offline tests)\nFlyway V1 Schema"]
    Py["Python FastAPI Analytics (:8001)\n127.0.0.1 only · X-Internal-Key\nPandas · NumPy · Matplotlib · ReportLab"]
    Disk["Shared Local Storage (STORAGE_ROOT)\nuploads/{userId}/{datasetId}/vN.csv\nreports/{userId}/{reportId}.pdf"]

    Browser -->|"HTTP/JSON + Bearer JWT\n(Vite /api proxy in dev)"| API
    API -->|"JDBC + Flyway"| DB
    API -->|"Internal HTTP + X-Internal-Key\n(no raw paths sent)"| Py
    API -->|"Reads/Writes CSVs, Leases & PDFs"| Disk
    Py -->|"Reads/Writes validated UUID paths"| Disk
```

---

## 2. Responsibility Split Across Services

1. **React Frontend (`frontend/`, port `5173`)**
   - Handles routing, dark/light theme persistence, JWT storage + Axios 401 session cleanup, CSV upload progress, dataset workspace tabs (**Preview**, **Profile**, **Clean**, **EDA & Charts**, **Insights**, **Reports**), and live Dashboard KPIs/charts.
   - Performs zero heavy analytics calculations locally; all numbers come from Spring Boot + Python.
2. **Spring Boot Backend (`backend/`, port `8080`)**
   - Single public API gateway (`/api/v1/**`) backed by Spring Security, BCrypt (`10+`), HMAC JWTs, Bean Validation, CORS allow-listing, and unified `ApiError` JSON responses via `GlobalExceptionHandler`.
   - Enforces per-user ownership across all datasets, analyses, insights, and reports (returning `404` for foreign or missing IDs to avoid leaking existence).
   - Coordinates short transaction boundaries (`DatasetTransactionHelper`, `ReportTransactionHelper` with `PROPAGATION_REQUIRES_NEW` and `PESSIMISTIC_WRITE`), startup storage recovery (`StorageRecoveryService`), and Springdoc OpenAPI docs (`/swagger-ui.html`, `/v3/api-docs`).
3. **Python Analytics Service (`analytics-service/`, bound to `127.0.0.1:8001`)**
   - Isolated internal microservice requiring `X-Internal-Key` via constant-time HMAC comparison (`verify_internal_key`).
   - Executes streaming CSV validation (25 MB / 100,000 rows / 100 columns; UTF-8/BOM/Latin-1; `,`, `;`, `\t`), data typing & quoted-thousands parsing, immutable `v1+` cleaning pipelines with cross-process file locks, EDA summary statistics + histograms + Pearson/Spearman correlations, whitelisted filtering (`8` operators), `7` chart aggregations, `8` deterministic rule-based insights, formula-safe CSV/JSON summary exports (`sanitize_csv_cell`), and thread-safe ReportLab/Matplotlib PDF reports.

---

## 3. Database Schema Overview (`V1__baseline.sql`)

```mermaid
erDiagram
    users ||--o{ datasets : owns
    users ||--o{ analyses : initiates
    users ||--o{ reports : owns
    datasets ||--o{ dataset_versions : has_immutable_versions
    datasets ||--o{ dataset_columns : stores_profiled_columns
    datasets ||--o{ analyses : analyzed_by
    datasets ||--o{ reports : summarized_in
    analyses ||--o{ insights : generates
    analyses |o--o{ reports : optionally_links
```

Key foreign-key rules enforced in MySQL `8.4.9`:
- Deleting a `User` cascades to their `datasets`, `analyses`, and `reports`.
- Deleting a `Dataset` cascades to `dataset_versions`, `dataset_columns`, `analyses`, `insights`, and `reports`, without deleting the owning `User`.
- Deleting an `Analysis` cascades to `insights`, while setting `reports.analysis_id = NULL` (`ON DELETE SET NULL`) so exported PDFs remain intact.

---

## 4. Storage Layout & Concurrency Safeguards

- `STORAGE_ROOT` is configured once in the project-root `.env`, resolved canonically by both Java (`StorageService`) and Python (`path_resolver.py`), and verified on `/api/v1/health` (`STORAGE_ROOT_MISMATCH` if the services disagree).
- Original uploads stay permanently immutable at `storage/uploads/{userId}/{datasetId}/v0.csv`; cleaning runs create `v1.csv`, `v2.csv`, etc.
- Cross-process two-lock leases (`storage/uploads/{userId}/{datasetId}/.ops/{operationId}/running.lock` + `promote.lock`) coordinate Java (`FileChannel.tryLock`) and Python (`msvcrt.locking` on Windows / `fcntl.flock` on POSIX) so timeouts, service restarts, or concurrent dataset deletion cannot corrupt or expose partial versions.
- Dataset deletion moves files into `storage/.trash/{userId}/` prior to purging post-commit; report PDFs at `storage/reports/{userId}/{reportId}.pdf` are reconciled against `(reportId, userId)` ownership pairs during startup recovery before accepting uploads or deletions.
