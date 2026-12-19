# InsightFlow — Phase M2 Report: Supabase Storage & Cloud Storage Adapter

**Status:** Phase M2 Implementation & Local/Mocked Cloud Verification Complete *(Pending live Supabase Storage bucket creation & end-to-end cloud storage test in M3/M4)*  
**Scope Executed:** Phase M2 ONLY — Private Supabase Storage REST adapter in Spring Boot (`SupabaseStorageService`), `StorageGateway` abstraction preserving local `StorageService` untouched, short-lived signed URL generation (`POST /object/sign/...` and `/object/upload/sign/...`), and Python `STORAGE_MODE=url` streaming via existing `httpx` with SSRF & size guards. Render Dockerfiles (`M3`), Vercel config (`M3`), and live cloud deployment (`M4`) were NOT started.

---

## 1. Architecture & Inspection Findings

### Every Place Previously Assuming Shared Local Disk
1. `AnalyticsClient.verifyMatchingStorageRoot` threw `503 STORAGE_ROOT_MISMATCH` if Python's `storageRoot` differed from Java's `STORAGE_ROOT`.
2. `StorageService` wrote `v0.csv` locally, managed `.ops/{operationId}/` lock workspaces (`running.lock`, `promote.lock`, `revoked`, `staging.csv`), quarantined deletions into `.trash/`, and read/wrote `reports/{userId}/{reportId}.pdf` on disk.
3. `StorageRecoveryService` scanned local `uploads/`, `.ops/`, `reports/`, and `.trash/` at startup.
4. Python `analytics-service` (`routers/datasets.py`, `services/cleaning.py`) resolved local `STORAGE_ROOT/uploads/{userId}/{datasetId}/v{version}.csv`, while Python `/export/summary` and `/report` already returned CSV/JSON/PDF bytes over HTTP without writing report files to disk.

### Implemented Zero-Bloat Cloud Storage Flow
- **Private Bucket Ownership:** `SUPABASE_SERVICE_ROLE_KEY` lives **exclusively inside Spring Boot** (`SupabaseStorageService`, activated only when `STORAGE_MODE=supabase`). Python never holds Supabase keys or AWS SDK dependencies.
- **No Heavy S3 SDKs Needed:** Spring Boot uses `RestClient` with Java 21's built-in `JdkClientHttpRequestFactory` (`java.net.http.HttpClient`, supporting `DELETE` with JSON `{"prefixes": [...]}` cleanly). Python uses already-installed `httpx==0.29.0`.
- **Short-Lived Signed URLs:**
  - For read endpoints (`profile`, `preview`, `eda`, `chart`, `insights`, `export/summary`, `report`), Spring Boot validates JWT + DB dataset ownership, calls `POST /storage/v1/object/sign/{bucket}/uploads/{userId}/{datasetId}/{storedName}` (`expiresIn` clamped `10..600s`, default `120s`), and attaches `source_url` to the `X-Internal-Key` request to Python.
  - For `/clean`, Spring Boot additionally mints a signed upload URL (`POST /storage/v1/object/upload/sign/{bucket}/uploads/{userId}/{datasetId}/{targetStoredName}`) as `target_upload_url`; Python validates cleaned CSV size + profile before streaming `PUT` (without `Authorization`/`apikey` headers) and removes temp files in `finally`.
- **Security & Secret Hygiene:**
  - Object keys are always constructed server-side from verified `(userId, datasetId, storedName)` or `(userId, reportId)` with `validateStoredVersionName` checks.
  - `x-upsert: false` enforces immutability on `v0.csv` and report PDFs.
  - Python `remote_file.py` enforces `https://` (except explicit local test flag), host allowlist (`ALLOWED_SIGNED_URL_HOSTS`), `/storage/v1/object/` path prefix check (blocking SSRF), and streaming byte-limit enforcement before completing download.
  - Signed URLs, `?token=...` query strings, service-role keys, and file contents are never logged or returned in error payloads.

---

## 2. Files Created & Modified

| File | Action | Purpose |
| :--- | :--- | :--- |
| `backend/.../common/StorageGateway.java` | Created | Interface decoupling local disk `StorageService` and cloud `SupabaseStorageService` |
| `backend/.../common/StorageService.java` | Modified | Annotated `@ConditionalOnProperty(mode=local)` and implements `StorageGateway` without changing local disk behavior or existing test signatures |
| `backend/.../common/SupabaseStorageService.java` | Created | Private Supabase Storage REST client (`POST /object`, `GET`, `DELETE`, `sign`, `upload/sign`, `list`) with fail-fast config validation and safe logging |
| `backend/.../common/StorageRecoveryService.java` | Modified | Depends on `StorageGateway`; runs cloud stale-`PROCESSING` cleanup when `isCloudStorage()` is true |
| `backend/.../client/AnalyticsClient.java` | Modified | Depends on `StorageGateway`; attaches `source_url`/`target_upload_url` in cloud mode and delegates root check |
| `backend/.../dataset/DatasetVersionRepository.java` | Modified | Added scalar `findStoredNamesByDatasetId` query avoiding JPA cascade flush errors during delete |
| `backend/.../dataset/DatasetTransactionHelper.java` | Modified | Added `deleteDatasetRecordWithVersions` using scalar `storedName` + `reportId` queries |
| `backend/.../dataset/DatasetService.java` | Modified | Depends on `StorageGateway`; cloud deletion deletes DB record first under `PESSIMISTIC_WRITE`, then purges Supabase objects strictly (`STORAGE_CLEANUP_FAILED` on failure); dynamic MB limit message |
| `backend/.../report/ReportService.java` | Modified | Reads PDFs via `StorageGateway.readReportPdf` |
| `backend/.../report/ReportTransactionHelper.java` | Modified | Depends on `StorageGateway` for `PROPAGATION_REQUIRES_NEW` PDF write + rollback cleanup |
| `backend/src/main/resources/application.yml` | Modified | Added `insightflow.storage.mode`, `insightflow.storage.supabase.*`, and `insightflow.limits.max-file-size-mb` |
| `.env.example` | Modified | Added example placeholders for `STORAGE_MODE`, `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, `SUPABASE_STORAGE_BUCKET`, `SUPABASE_SIGNED_URL_TTL_SECONDS` |
| `analytics-service/app/config.py` | Modified | Added `STORAGE_MODE` (`local` \| `url`), `ALLOWED_SIGNED_URL_HOSTS`, `ALLOW_INSECURE_LOCAL_URLS` |
| `analytics-service/app/utils/remote_file.py` | Created | SSRF-guarded signed URL validation, streaming CSV download with size cap, signed `PUT` upload, zero-token error mapping |
| `analytics-service/app/schemas/*.py` (6 files) | Modified | Optional `source_url` (and `target_upload_url` on `InternalCleanRequest`) |
| `analytics-service/app/routers/datasets.py`, `health.py`, `main.py` | Modified | Request-scoped `/tmp` CSV context manager with `finally` unlink + `url` mode health metadata |
| `analytics-service/app/services/cleaning.py` | Modified | Supports both local `.ops` lease mode and stateless `url` `/tmp` + `PUT` mode sharing transform pipeline |
| `backend/.../common/SupabaseStorageServiceTest.java` | Created | Unit tests (`MockRestServiceServer`) for config validation, path checks, upload, signed read/write URLs, PDF CRUD, missing files, cleanup failure, and `AnalyticsClient` |
| `backend/.../dataset/CloudStorageDatasetAndReportMockMvcTest.java` | Created | Full `@SpringBootTest` MockMvc + H2 cloud-mode tests (`1 MB` cap, ownership `404`, PDF read, `STORAGE_CLEANUP_FAILED`, cloud startup recovery) |
| `analytics-service/tests/test_remote_url_storage.py` | Created | Live local-HTTP `url`-mode tests (`health`, `profile`, `clean` PUT without auth headers, SSRF rejection, expired URL token redaction, `404` missing object, `413` oversize abort) |

---

## 3. Executed Tests vs. Pending Cloud Tests

### Tests Actually Executed & Passing (After Final Edit)

| Suite | Command | Result | What Was Proven |
| :--- | :--- | :--- | :--- |
| **Backend (`mvnw test`, `local-h2`)** | `.\mvnw.cmd test` | **56 passed, 0 failed, 0 skipped** | All **48** existing tests (46 H2 + 2 Postgres-mode/profile) + **8** new tests (`SupabaseStorageServiceTest` & `CloudStorageDatasetAndReportMockMvcTest`) pass cleanly. |
| **Python Analytics (`pytest`)** | `.\.venv\Scripts\python.exe -m pytest` | **43 passed, 0 failed** | All **41** existing local-mode tests + **2** comprehensive `test_remote_url_storage.py` HTTP streaming tests pass cleanly. |
| **Live Supabase PostgreSQL (`LiveSupabaseIT`)** | `.\mvnw.cmd test "-Dtest=LiveSupabaseIT"` (`supabase` profile) | **1 passed, 0 failed, 0 skipped** | Confirmed `StorageGateway` / `DatasetTransactionHelper` M2 changes preserve live Supabase PostgreSQL 17.12 compatibility (`Flyway V1`, `ddl-auto=validate`, cascades, locking). |

### Still Pending (Requires Live Supabase Storage Bucket in M3/M4)
- End-to-end upload, cleaning `v1`, report PDF write/download, signed URL expiry (`ttl`), and dataset deletion against a **live private Supabase Storage bucket** using real `SUPABASE_URL` and `SUPABASE_SERVICE_ROLE_KEY`.
- Local MySQL `LiveMySqlIT` (still waiting on elevated Windows `MySQL84` service start).
- Containerized `--memory=512m` Docker verification (`Phase M3`) and Render + Vercel deployment (`Phase M4`).
