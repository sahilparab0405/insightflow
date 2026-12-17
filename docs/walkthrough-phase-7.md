# Walkthrough – Phase 7: Dashboard Integration

This walkthrough explains how Phase 7 turns the InsightFlow Overview page (`DashboardPage.jsx`) into a live, data-driven command center backed strictly by MySQL queries—never hardcoded sample numbers.

---

## 1. End-to-End Dashboard Data Flow

```text
React DashboardPage (/dashboard)
   ├── On mount / after Quick Upload ──▶ GET /api/v1/dashboard/summary
   │                                       ├─ Counts READY datasets & sums active-version rowCount ("totalRecords")
   │                                       ├─ Counts COMPLETED analyses & breakdown by AnalysisType
   │                                       ├─ Resolves latest COMPLETED INSIGHTS run per READY dataset's currentVersion (SQL NOT EXISTS)
   │                                       └─ Returns severity breakdown, top 5 recent datasets, analyses, & findings
   ├── Filter change / pagination ─────▶ GET /api/v1/analyses?datasetId=&type=&status=&page=0&size=5
   │                                       └─ Runs safe JPQL DTO projection + countQuery ordered (startedAt DESC, id DESC)
   └── Quick Upload dropzone ──────────▶ POST /api/v1/datasets → stays on /dashboard, shows link & refreshes summary + history
```

---

## 2. Plain-English Walkthrough of Key Parts

### A. Real KPI Counters (`StatCard` x 4)
Instead of Phase 1 `"—"` dashes:
- **Total Datasets:** Counts only `READY` datasets belonging to the signed-in user (`PROCESSING` or `FAILED` uploads don't inflate your dashboard).
- **Total Records:** Sums `row_count` across the active version (`v0`, `v1`, etc.) of all your `READY` datasets. It is labeled **Total Records** (`totalRecords`) rather than "records analysed" because it measures active available dataset rows.
- **Completed Analyses:** Counts finished `COMPLETED` runs across profiling, cleaning, EDA, charts, and insights.
- **Generated Reports:** Counts rows in the `reports` table (`0` now, populating live in Phase 8).

### B. Active-Version Insight Counting (`NOT EXISTS` Anti-Join)
If you re-run **Generate Insights** three times on the same dataset version (`v0`), the Overview shouldn't triple-count the same warnings! Likewise, if you clean duplicates into `v1` and switch active versions, the dashboard should reflect `v1`'s findings rather than `v0`'s stale warnings:
- `AnalysisRepository.findLatestActiveInsightAnalysisIds` solves this **in SQL** using a standard `NOT EXISTS` anti-join: for each `READY` dataset owned by you, it selects the single latest `COMPLETED` `INSIGHTS` `analysis.id` on `dataset.currentVersion` (`startedAt DESC, id DESC`).
- All three insight sections (`totalInsights`, `insightSeverityBreakdown`, and `recentInsights`) query strictly from those IDs, keeping historical runs safely in `analyses` and `insights` without inflating dashboard numbers.

### C. Quick Upload & Live History Filters
- **Quick Upload (`UploadDropzone`):** Dropping a CSV right on `/dashboard` clears any earlier upload banner, uploads and profiles using the real Phase 4 endpoint, resets `UploadDropzone`'s file input so the same file can be re-selected cleanly, stays on `/dashboard` so you immediately watch KPIs and charts update, pops a toast, renders a direct **Open Dataset →** link to `/datasets/{id}`, atomically resets the activity feed (`analysesQuery`) to page `0`, and protects `loadSummary`, `loadDatasetOptions`, and `loadAnalyses` with `useRef` request-ID sequence guards so slower earlier responses never overwrite newer state.
- **Recent Analyses Filter Bar & Complete Dataset Options:** Dropdowns for **Dataset**, **Type**, and **Status** query `GET /api/v1/analyses` directly using a constructor DTO projection (`AnalysisSummaryResponse` including `datasetFilename`) paired with a separate `countQuery` so Hibernate pages strictly in SQL. Because `GET /api/v1/datasets` caps each page at `100` rows, `DashboardPage` loops cleanly across `totalPages` so zero ready datasets are omitted, surfacing a dedicated `ErrorBanner` with retry if loading dataset filter options fails.
- **Chart State & Active Insights Display:** `DashboardPage` passes `loading`, `error`, and `isEmpty` props directly to `ChartCard` so **Export PNG** hides whenever a chart has no renderable data, and **Latest Active-Version Insights** displays both column tags and a `"Dataset-wide (all columns)"` label for table-wide findings.

---

## 3. Key Technical Terms
- **Anti-Join (`NOT EXISTS`):** A SQL pattern that keeps a row only if no newer matching row exists—used here to pick one latest active-version analysis per dataset cleanly inside MySQL/H2.
- **DTO Constructor Projection (`SELECT new ...`):** Fetching exact fields needed by a table directly into a Java record (`AnalysisSummaryResponse`), skipping full JPA entity hydration and preventing N+1 lazy queries.
- **In-Memory Pagination Risk (`HHH90003004`):** What happens when Hibernate combines `JOIN FETCH` on collections with `Pageable`; avoided in Phase 7 by using scalar DTO projections for `GET /analyses` and strict to-one `JOIN FETCH` (`List`, not `Page`) for the top-5 `recentInsights`.
- **Single Source of Truth:** Making `totalInsights`, the severity donut chart, and `recentInsights` derive from the exact same `latestActiveInsightAnalysisIds` set so numbers never contradict each other across cards.

---

## 4. Five Interview Questions & Answers

**Q1: Why does `GET /api/v1/dashboard/summary` compute `latestActiveInsightAnalysisIds` with a database `NOT EXISTS` query instead of fetching all analyses and deduplicating in Java?**  
*Answer:* Fetching every historical `INSIGHTS` analysis over time wastes memory and network bandwidth as history grows. Pushing selection into SQL via `NOT EXISTS` returns at most one `Long` ID per ready dataset on its current active version, deterministically breaking timestamp ties by `id DESC` in both H2 and MySQL.

**Q2: What happens on the dashboard when a user re-runs Insights on `v0`, or cleans a dataset into `v1` and switches its active version?**  
*Answer:* Re-running Insights on `v0` produces a newer `COMPLETED` `INSIGHTS` `Analysis`, so `NOT EXISTS` switches immediately to that newer run and replaces old findings rather than double-counting. Switching `currentVersion` from `0` to `1` updates `totalRecords` to `v1.rowCount` and updates `totalInsights`/`insightSeverityBreakdown`/`recentInsights` to `v1`'s active findings while keeping all `v0` history intact in MySQL.

**Q3: Why is the record counter named `totalRecords` ("Total Records") instead of "Records Analysed"?**  
*Answer:* Summing `rowCount` across `READY` datasets' active versions measures total rows currently available across the user's datasets, which doesn't require running EDA or Insights on every single row of every version yet. Naming it accurately prevents overstating what analyses were executed.

**Q4: How did you guarantee `GET /api/v1/analyses` supports pagination and dataset filenames without Hibernate N+1 queries or `HHH90003004` in-memory pagination?**  
*Answer:* `AnalysisRepository.findSummaryPage` uses a JPQL constructor projection (`SELECT new AnalysisSummaryResponse(a.id, d.id, d.originalFilename, ...)`) over a to-one `JOIN a.dataset d` together with a dedicated `countQuery`. Because no entity collection is fetched alongside `Pageable`, MySQL executes `LIMIT/OFFSET` directly and fetches `datasetFilename` in the single query.

**Q5: How do `GET /api/v1/dashboard/summary` and `GET /api/v1/analyses` enforce user isolation against IDOR attacks?**  
*Answer:* Both endpoints read the user ID exclusively from `@AuthenticationPrincipal UserPrincipal`, scope every SQL query by `user.id = :userId`, and validate any optional `datasetId` query parameter through `datasetService.requireOwnedDataset(datasetId, principal.getId())`, returning `404 NOT_FOUND` for missing or foreign datasets.
