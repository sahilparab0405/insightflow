# InsightFlow — Phase M2 Walkthrough (Plain-English Summary)

## What Problem Phase M2 Solved
Locally, Spring Boot saved uploaded CSVs and generated PDFs into a `storage/` folder on your laptop, and Python read/wrote files directly from that exact same folder.

On **Render Free**, Spring Boot and Python FastAPI run in **two separate containers** with no shared hard drive—and any local files inside a Render container vanish when it sleeps.

---

## How Cloud Storage Works Without Breaking Local Development

1. **One `StorageGateway` Switch (`local` vs `supabase`):**  
   We kept your entire Phase 4–10 local `StorageService` intact for local development (`STORAGE_MODE=local` by default). When `STORAGE_MODE=supabase` is enabled, Spring Boot switches to `SupabaseStorageService` instead.

2. **Private Bucket Owned Only by Spring Boot:**  
   Only Spring Boot receives `SUPABASE_SERVICE_ROLE_KEY`. Python **never** has Supabase storage credentials. Every request from the browser must still pass Spring Boot's JWT authentication and dataset/report ownership checks before Spring Boot touches any file.

3. **Short-Lived Signed URLs for Python (`STORAGE_MODE=url`):**  
   - When Spring Boot asks Python to profile, preview, compute EDA, generate charts, extract insights, or build a PDF/export, Spring Boot asks Supabase for a temporary **signed read URL** (valid for 120 seconds by default) and passes it to Python over the private `X-Internal-Key` request.
   - Python downloads the CSV into a temporary `/tmp` file, runs the calculation, and immediately deletes the `/tmp` file in a `finally` block.
   - For **data cleaning (`v1+`)**, Spring Boot also creates a temporary **signed upload URL** (`target_upload_url`) so Python can `PUT` the validated cleaned CSV straight back into Supabase Storage before deleting both `/tmp` files.

4. **Why We Avoided Heavy Cloud SDKs:**  
   Instead of pulling large AWS S3 SDK JARs (or `boto3` in Python) into Render's tight `512 MB` RAM limit, Spring Boot uses its built-in Java 21 `HttpClient` (`RestClient`) and Python uses `httpx` (already installed).

5. **Safety Guards Built In:**  
   - **No overwrites:** Uploads use `x-upsert: false` so `v0.csv` and existing versions remain immutable.
   - **SSRF defense:** Python refuses signed URLs unless they use `https://`, match `ALLOWED_SIGNED_URL_HOSTS`, and start with `/storage/v1/object/`.
   - **No secret leaks:** Signed `?token=...` strings and service keys are stripped from logs and error messages.
   - **Hibernate Delete Fix Caught During Testing:** While wiring `DatasetTransactionHelper` to collect version filenames before cascading DB delete, Hibernate flagged a `TransientPropertyValueException` when full `DatasetVersion` entities stayed attached in the session. Switching to a scalar filename query (`findStoredNamesByDatasetId`) resolved it cleanly while keeping all existing SQL cascades intact.
