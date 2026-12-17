# Phase 4 Walkthrough – CSV Upload, Storage Security & Profiling (MVP Checkpoint 1)

## 1. End-to-End Request Flow
1. **Authentication (`AuthContext.jsx`, `LoginPage.jsx`, `RegisterPage.jsx`):**
   - Users register or log in via `/api/v1/auth/*`. The JWT is stored via `authStorage.js` and automatically attached to all API calls by `apiClient`. Protected routes (`/datasets`, `/datasets/:id`, etc.) redirect to `/login` when unauthenticated or on HTTP `401`.
2. **CSV Upload (`POST /api/v1/datasets`):**
   - `UploadDropzone` validates `.csv` extension, non-emptiness, and `<= 25 MB` client-side, then uploads with progress tracking.
   - `DatasetService` checks `StorageRecoveryService.isReady()`, creates short Txn 1 (`Dataset` + `DatasetVersion v0` in `PROCESSING` status) and commits immediately so no DB lock is held during I/O.
   - `StorageService` writes `storage/uploads/{userId}/{datasetId}/v0.csv` using only generated UUIDs (never user-supplied filenames).
   - `AnalyticsClient` sends `{ user_id, dataset_version: 0 }` to Python `POST /internal/v1/datasets/{id}/profile`.
   - Python (`parsing.py` → `typing.py` → `profiling.py`) streams the file with `csv.reader` first (aborting immediately if `> 100,000` rows, `> 100` columns, or inconsistent columns), detects encoding (`utf-8-sig`/`utf-8`/`latin-1`) and delimiter (`,`, `;`, `\t`), parses with `pandas`, detects column types (`NUMERIC` including `"1,234.56"`, `DATETIME`, `BOOLEAN`, `CATEGORICAL`, `TEXT`), and flags ID-like columns (`> 95%` unique).
   - Short Txn 2 marks `Dataset` & `DatasetVersion v0` as `READY`, saves `DatasetColumn` rows, and persists the initial `PROFILE` `Analysis`. On any error, disk files and `PROCESSING` rows are cleaned up so zero broken records remain.
3. **Preview & Deletion:**
   - Opening a dataset fetches `/api/v1/datasets/{id}`, `/profile`, and paged `/preview` (`1 <= size <= 100`).
   - Deleting a dataset moves `uploads/{userId}/{datasetId}` to `.trash/...` (reversible quarantine), commits MySQL cascade deletion, and purges `.trash/...` (returning `500 STORAGE_CLEANUP_FAILED` if disk purge fails rather than hiding it).

## 2. Technical Terms & Decisions Explained
- **Short Transaction Boundaries:** Avoiding open database transactions during HTTP calls prevents HikariCP connection pool exhaustion and MySQL row lock timeouts if Python takes several seconds on large files.
- **Quarantine-Before-Delete:** Moving the dataset folder to `.trash/` before deleting the MySQL row guarantees we can roll back the file move if MySQL fails, preventing a live DB row from pointing to a missing file.
- **Logical vs. Physical Deletion:** Once MySQL commits the `DELETE`, the dataset is logically gone (`404` on future API calls). If physical purge of `.trash/` hits a Windows file lock, returning `500 STORAGE_CLEANUP_FAILED` alerts the caller while startup recovery sweeps `.trash/` safely on restart.
- **Startup Recovery (`SmartInitializingSingleton`):** Runs synchronously before Tomcat binds port `8080` so stale `PROCESSING` rows or orphaned upload directories from a prior crash are cleaned up before new uploads or deletes begin. Assumes a single backend instance for MVP.

## 3. How to Run and Debug
1. Ensure `MySQL84` is running (`net start MySQL84`) and `<repo-root>/.env` has your passwords and explicit `STORAGE_ROOT`.
2. Start Python (`analytics-service/`): `.\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8001`
3. Start Backend (`backend/`): `.\mvnw.cmd spring-boot:run`
4. Start Frontend (`frontend/`): `npm run dev` → open `http://localhost:5173`, register/sign in, and upload `sample-datasets/sample-sales.csv`.
5. **Debugging tip:** Call `GET http://localhost:8080/api/v1/health` first—if `STORAGE_ROOT_MISMATCH` appears, check that both terminals loaded the same `STORAGE_ROOT` from `.env`.

## 4. Five Interview Questions & Short Answers (Phase 4)

1. **Why do you stream-validate CSVs with `csv.reader` before calling `pandas.read_csv()`?**
   - *Answer:* Calling `pd.read_csv()` blindly on a malicious 500,000-row CSV loads the entire file into memory before you can inspect `len(df)`. Streaming line-by-line with `csv.reader` checks headers, column counts, and row limits (`100,000`) immediately and aborts before allocating a large DataFrame.

2. **Why avoid holding a database transaction open while Spring Boot calls Python?**
   - *Answer:* Database transactions hold HikariCP connections and row locks. Calling Python (`1–30s` HTTP I/O) inside a transaction starves the connection pool under concurrent traffic. Using two millisecond transactions (`PROCESSING` reservation, then `READY` finalization) keeps DB locks under a few milliseconds.

3. **How do you prevent path-traversal and symlink escape attacks in shared storage?**
   - *Answer:* User-supplied filenames are never used on disk. Paths are built strictly from `userId`, a validated `UUID datasetId`, and integer `version`, symlink components are rejected, and canonical `realpath` resolution asserts the target stays inside `STORAGE_ROOT/uploads`.

4. **Why move files to `.trash/` before deleting the database row instead of deleting files first or last?**
   - *Answer:* Deleting files first permanently destroys data if the DB transaction rolls back; deleting DB first leaves orphan files if disk deletion fails. Moving to `.trash/` is fast and reversible on DB error, while isolating failed post-commit purges away from active uploads.

5. **How do you ensure Java and Python never silently write to and read from different storage folders?**
   - *Answer:* Both services read an explicit absolute `STORAGE_ROOT` from `.env`, log their canonical resolved root at startup, and Python reports its `storageRoot` on `/internal/v1/health` so Spring Boot fails safely with `503 STORAGE_ROOT_MISMATCH` if they differ.
