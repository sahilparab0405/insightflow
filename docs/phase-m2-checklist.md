# InsightFlow — Phase M2 Checklist

**Phase Goal:** Implement private Supabase Storage support (`STORAGE_MODE=supabase` / Python `STORAGE_MODE=url`) while keeping local filesystem storage, MySQL, H2, and PostgreSQL intact.

## Implementation Items
- [x] Inspected all upload, preview, clean, analysis, report, deletion, and startup-recovery storage callers.
- [x] Created `StorageGateway` interface and adapted `StorageService` (`mode=local`) without breaking existing signatures or `@MockitoSpyBean` tests.
- [x] Implemented `SupabaseStorageService` (`mode=supabase`) using Java 21 `HttpClient` + `RestClient` against private Supabase Storage REST API (`x-upsert: false`, signed read/upload URLs, batch prefix deletion, fail-fast config validation).
- [x] Updated `AnalyticsClient`, `DatasetService`, `DatasetTransactionHelper`, `DatasetVersionRepository`, `ReportService`, `ReportTransactionHelper`, and `StorageRecoveryService` to use `StorageGateway`.
- [x] Configured dynamic `MAX_FILE_SIZE_MB` limit handling in `DatasetService` and `application.yml`, plus `.env.example` documentation.
- [x] Implemented Python `STORAGE_MODE=url` (`config.py`, `remote_file.py`, schemas, `datasets.py`, `cleaning.py`, `health.py`, `main.py`) with SSRF allowlist validation, streaming byte limit enforcement, and `finally` `/tmp` cleanup.
- [x] Kept `.env`, local MySQL, H2, Supabase DB, and Git history untouched.

## Executed Verification vs. Pending Cloud Tests
- [x] Backend test suite (`.\mvnw.cmd test` -> **56/56 passed, 0 failed, 0 skipped**, including `SupabaseStorageServiceTest` and `CloudStorageDatasetAndReportMockMvcTest`).
- [x] Python analytics suite (`pytest` -> **43/43 passed, 0 failed**, including live local-HTTP `test_remote_url_storage.py`).
- [x] Live Supabase PostgreSQL (`LiveSupabaseIT` -> **1/1 passed** after final M2 edit).
- [ ] Live private **Supabase Storage bucket** end-to-end verification with real `SUPABASE_URL` & `SUPABASE_SERVICE_ROLE_KEY` *(scheduled once private bucket is provisioned in Phase M3/M4)*.
- [ ] Local MySQL `LiveMySqlIT` *(requires starting stopped Windows service `MySQL84` as Administrator)*.
