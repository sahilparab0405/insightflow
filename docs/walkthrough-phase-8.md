# InsightFlow – Phase 8 Walkthrough (Reporting & Exports)

## What Phase 8 Added in Simple Language

In Phases 4–7, InsightFlow could upload CSV datasets, clean versions (`v0` -> `v1+`), run EDA/charts, generate deterministic insights, and summarize everything on the Dashboard. Phase 8 connects the final analytical output layer so users can **take their results out of the app**:
1. **Analytical Summary Exports (`CSV` and `JSON`):** Download structured summaries of dataset profile, numeric/categorical stats, correlations, and deterministic insights for any version and active filter combination.
2. **Saved PDF Reports:** Render multi-section PDF reports (metadata, active filters, profile table, stats, correlations, Matplotlib charts, and insights), save them on disk tracked in MySQL (`reports`), list them in both the dataset `Reports` tab and the global **Reports** page, and re-download them cleanly.

---

## How Each Technical Piece Works

### 1. CSV Formula-Injection Protection (`sanitize_csv_cell`)
Spreadsheet apps (Excel, LibreOffice Calc, Google Sheets) automatically execute cells starting with `=`, `+`, `-`, `@`, tab, or newline as formulas (for example `=cmd|calc` or ` -1+1`). Naively quoting every cell starting with `-` would corrupt real negative numbers like `-42`, `-3.14`, or `-1.5E-3`.
In `analytics-service/app/utils/csv_safety.py`, `sanitize_csv_cell()` solves both problems cleanly:
- Native numbers (`int`, `float`, `np.integer`, `np.floating`) are converted directly to strings (so `-42` stays numeric).
- Strings beginning with `-` are preserved **only** if they pass **both** a strict negative-number regular expression **and** Python's `math.isfinite(float(s))` check (so `"-1.5E-3"` stays numeric, while overflowing exponents like `"-1e999"` and formula strings like `"-1+1"` are prefixed with `'`).

### 2. Thread-Safe Matplotlib Charts & PDF Markup Escaping (`reporting.py`)
- FastAPI serves requests concurrently on worker threads. Standard `matplotlib.pyplot` uses global mutable figure state and can crash Windows GUI backends (`Tkinter main thread` errors). Phase 8 exclusively instantiates per-request `Figure` and `FigureCanvasAgg` objects inside a shared `threading.RLock()` (`_MATPLOTLIB_RENDER_LOCK`), renders to `BytesIO` PNG buffers, and clears/closes every figure and buffer in `finally`.
- ReportLab `Paragraph` objects parse basic XML tags (`<b>`, `<para>`, etc.). Untrusted CSV column names, category strings, or custom report titles containing `<script>`, `<para>`, `<b>unclosed`, or `&` are escaped via `escape_pdf_text()` (`xml.sax.saxutils.escape`) first so malformed markup never crashes PDF generation or injects formatting.

### 3. Crash-Safe PDF Persistence with `PROPAGATION_REQUIRES_NEW` (`ReportTransactionHelper`)
Because MySQL assigns `Report.id` (`AUTO_INCREMENT`), Spring Boot needs `reportId` to name `reports/{userId}/{reportId}.pdf`, yet must never commit a DB record without the PDF file safely on disk:
1. Python renders the PDF **outside** any DB transaction.
2. `writeTxTemplate` opens an independent `PROPAGATION_REQUIRES_NEW` transaction, locks the parent `Dataset` (`PESSIMISTIC_WRITE`), saves and flushes `Report` to obtain `reportId`, writes `{reportId}.pdf.tmp-{uuid}`, and atomically moves it to `{reportId}.pdf` **before** committing.
3. Because `PROPAGATION_REQUIRES_NEW` guarantees commit happens strictly at `writeTxTemplate.execute(...)` (even inside an outer caller transaction), any commit exception is caught reliably outside the callback. An isolated `reconcileTxTemplate` (`PROPAGATION_REQUIRES_NEW`, `readOnly = true`) checks `existsByIdAndUserId`: confirmed rollbacks delete `{reportId}.pdf`, while confirmed commits or unreachable-DB cases **preserve** the PDF so no valid report is ever deleted erroneously.

### 4. Coordination with Dataset Deletion & Ownership-Aware Startup Recovery
- Both `ReportTransactionHelper.saveAndWriteReportPdf` and `DatasetTransactionHelper.deleteDatasetRecord` lock the `Dataset` row with `LockModeType.PESSIMISTIC_WRITE`. Because `deleteDatasetRecord` collects `reportIds` while holding that lock right before cascading `Dataset` deletion, concurrent report creation and dataset deletion can never leave an untracked PDF on disk.
- During startup recovery (`StorageRecoveryService.reconcileReportStorageStrict`), Spring Boot scans `storage/reports/{userId}/` with canonical path and symlink checks, deletes leftover `.tmp-*` files, and checks every `{reportId}.pdf` against exact `(reportId, userId)` ownership pairs from MySQL—removing both orphans and misplaced files stored under another user's folder.

---

## Five Interview Questions & Answers

**Q1: Why does `sanitize_csv_cell()` require both regex validation AND `math.isfinite(float(s))` before leaving a negative string unquoted?**  
**A:** A regex matching `-(digits)(exponent)` also matches astronomically large exponents such as `"-1e999"` or `"-1e309"`. In Python (`float("-1e999") == -inf`) and spreadsheets, those represent overflowing non-finite values rather than normal numbers and could trigger formula or error-cell ambiguity. Checking `math.isfinite(float(s))` guarantees that only true finite negative numbers (`"-42"`, `"-1.5E-3"`, `"-1e308"`) remain unquoted, while overflowing strings and arithmetic payloads (`"-1+1"`, `"-cmd|..."`) are neutralized with an apostrophe prefix.

**Q2: Why wasn't `@Transactional` or default `TransactionTemplate` (`PROPAGATION_REQUIRED`) sufficient for catching commit-time failures when persisting a PDF report?**  
**A:** With `@Transactional`, commit happens inside Spring's AOP proxy *after* the Java method body returns, so a `try/catch` inside the method cannot catch a commit failure. With `TransactionTemplate` at `PROPAGATION_REQUIRED`, if a caller already has an active transaction, `execute()` joins it and defers the physical commit until the outer caller returns—again bypassing the helper's `catch`. Using `PROPAGATION_REQUIRES_NEW` for `writeTxTemplate` guarantees an independent physical commit inside `execute()`, and using a separate `PROPAGATION_REQUIRES_NEW` `reconcileTxTemplate` guarantees the rollback check never runs inside a tainted/suspended transaction.

**Q3: Why does InsightFlow compute fresh insights for exports and PDFs instead of simply reading rows from the `insights` table?**  
**A:** Saved rows in `insights` belong to whichever filters were active during that earlier run. If a user exports a summary CSV or builds a PDF report with different filters (or before running insights), reading stale persisted rows would silently serve mismatched analytics. Computing insights deterministically in Python guarantees exact consistency for `(dataset_version, filters)` while only linking `Report.analysis` when an existing `COMPLETED INSIGHTS` record has identical version and canonicalized filters.

**Q4: How do you prevent `matplotlib` from crashing or leaking memory inside a FastAPI web service?**  
**A:** Avoid `matplotlib.pyplot` entirely because its state machine (`pyplot`) binds global state and GUI backends (causing Tkinter main-loop crashes on Windows worker threads). Instead, construct isolated `Figure` + `FigureCanvasAgg` instances per chart inside a `try ... finally` block guarded by a `threading.RLock()`, write PNG bytes to an in-memory `BytesIO`, and immediately run `fig.clear()` and `buf.close()` in `finally`.

**Q5: How does Phase 8 prevent dataset deletion from racing with PDF report creation or leaving orphaned PDFs on disk?**  
**A:** Both report finalization (`ReportTransactionHelper`) and dataset deletion (`DatasetTransactionHelper`) acquire a database-level `PESSIMISTIC_WRITE` row lock on the `Dataset` (`findByIdAndUserIdForUpdate`). If deletion runs first, report creation observes `Optional.empty()` (`404`) and writes no PDF. If report creation commits first, `deleteDatasetRecord` sees the newly flushed `reportId` under the lock before cascading the DB deletion and then deletes `{reportId}.pdf` on disk. Any residual OS-locked PDF or mismatched-ownership file is cleaned safely at startup by ownership-aware `StorageRecoveryService` validating `(reportId, userId)` pairs.
