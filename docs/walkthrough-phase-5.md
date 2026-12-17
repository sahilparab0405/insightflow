# InsightFlow – Phase 5 Walkthrough (Beginner-Friendly Guide)

Phase 5 adds the core **Analytics Engine** so users can clean messy CSV data without losing the original file, explore real summary statistics with filters, view correlations and distributions, and build custom interactive charts.

---

## 1. How Immutable Cleaning & Versioning Works

- **Why keep `v0` immutable?** Raw data is your source of truth. If a cleaning step removes too many rows or uses the wrong fill strategy, you can always switch back to `v0 (Original)` in the top version dropdown.
- **Two-phase database reservation (`DatasetTransactionHelper`):**
  1. **Short Lock Transaction 1:** Spring Boot locks the dataset row (`SELECT ... FOR UPDATE`), checks no other operation is running, reserves the next monotonic version number (`v1`, `v2`, ...) as `PROCESSING`, and immediately closes the DB transaction so MySQL is never blocked during Python processing.
  2. **Cross-process Filesystem Lease (`running.lock` + `promote.lock`):** Java creates a tiny operation folder `.ops/{operationId}/` with lock files before calling Python. Python holds an OS lock on `running.lock` while computing and writing `staging.csv`, validates the CSV before promotion, and uses atomic non-overwriting `os.link()` under `promote.lock` to publish `v{N}.csv`.
  3. **Short Transaction 2:** Once Python returns the before/after report and new column profile, Spring Boot saves `v{N}` as `READY`, stores the `CLEANING` and `PROFILE` analysis records, and updates the active version.
- **What happens if something crashes or times out?** Timed-out versions transition to `FAILED` so that version number is never accidentally reused, while active `running.lock` prevents recovery from deleting an ongoing Python job's `staging.csv`.

---

## 2. How EDA, Filtering & Charts Work Together

- **Safe Filters (`filtering.py`):** All 8 filter operators (`equals`, `not_equals`, `greater`, `less`, `between`, `in_list`, `contains`, `date_range`) build parameterized `pandas` boolean masks—never `eval()` or string queries.
- **Descriptive Statistics (`statistics.py`):** Computes real counts, missing %, mean, median, deterministic mode, min, max, sample standard deviation (`ddof=1`), quartiles (`Q1`/`Q2`/`Q3`), skewness, and IQR outlier counts (`Q1 - 1.5*IQR` / `Q3 + 1.5*IQR`).
- **Pearson vs. Spearman Correlations (`correlation.py`):** Excludes high-uniqueness `ID-like` columns (`>95%` unique) and constant columns (`stdDev = 0`). Spearman rank correlation is calculated using `pandas` average-rank correlation (`df.rank(method="average").corr(method="pearson")`) without needing extra scientific packages.
- **Charts (`charts.py` & `DatasetEdaTab.jsx`):** Recharts renders real aggregated series directly inside `ChartCard`, complete with one-click PNG export. Large scatter plots deterministically sample up to `2,000` points, and dense line series bucket into calendar periods or numeric intervals (`<= 500` points) rather than dropping data.

---

## 3. Five Interview Questions & Model Answers

**Q1. Why didn't Phase 5 hold a single database transaction open during CSV cleaning?**  
*Answer:* Cleaning can take seconds on a 100,000-row dataset. Holding a MySQL row lock open during an external HTTP call to Python exhausts database connections and blocks other requests. Instead, we reserve a `PROCESSING` `DatasetVersion` in a tiny Transaction 1, release the lock while Python processes the file, and finalize `READY` in Transaction 2.

**Q2. How do you ensure concurrent cleaning requests never overwrite `v0` or produce duplicate `v1` files?**  
*Answer:* Three layers protect version integrity: (1) Transaction 1 locks the `datasets` row with `PESSIMISTIC_WRITE` (`FOR UPDATE`), blocking concurrent reservations; (2) the `uq_dataset_version (dataset_id, version_number)` unique constraint in MySQL acts as a hard database safety net (mapped to HTTP `409 Conflict`); and (3) Python rejects `target_version <= 0` and uses non-overwriting `os.link()` instead of silent overwrite.

**Q3. Why is `03/04/2025` rejected by default when converting a column to `DATETIME`?**  
*Answer:* `03/04/2025` is genuinely ambiguous between March 4 (`MM/DD/YYYY`) and April 3 (`DD/MM/YYYY`). Silently guessing would corrupt dates for half of users. Under `AUTO_STRICT`, only unambiguous formats (ISO `YYYY-MM-DD` and named months like `04-Mar-2025`) convert automatically, while slash/dash numeric dates require the user to explicitly pick Day-First (`DMY`) or Month-First (`MDY`).

**Q4. How do Java startup recovery and Python coordinate across separate OS processes without shared memory?**  
*Answer:* They coordinate through a two-lock filesystem lease (`running.lock` and `promote.lock`) inside `.ops/{operationId}/` using OS-kernel byte-range locks (`FileChannel.tryLock` in Java paired with `msvcrt.locking` / `fcntl.lockf` in Python). If Python is still executing across a backend restart, `running.lock` stays locked by the OS kernel so recovery won't delete its staging file, while `promote.lock` + the `revoked` marker fence late promotion safely.

**Q5. How do you handle large time-series or scatter plots without freezing the React browser UI?**  
*Answer:* Heavy grouping, filtering, and sampling happen inside vectorized `pandas`/`numpy` in Python before sending JSON over the wire: `scatter` plots deterministically downsample above `2,000` points via `np.linspace`, category charts group tails into `"Other"`, and `line` charts aggregate dates into `day`/`week`/`month`/`quarter`/`year` or numeric buckets capped at `500` points.
