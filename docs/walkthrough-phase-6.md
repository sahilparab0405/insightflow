# Walkthrough – Phase 6: Deterministic Insights Engine

This walkthrough explains how Phase 6 automatically turns raw statistics from your dataset into clear, plain-English observations (`INFO`, `WARNING`, `CRITICAL`) backed by exact numbers—without ever inventing claims or changing your data automatically.

---

## 1. End-to-End Request Flow

```text
React DatasetInsightsTab
   ├── On tab open / version switch ──▶ GET  /api/v1/datasets/{id}/insights?version=N
   │                                      └─ Loads latest COMPLETED INSIGHTS Analysis + stored filters + Insight rows
   └── Click "Generate Insights" ────▶ POST /api/v1/datasets/{id}/insights { version, filters }
                                          ├─ Java verifies recovery readiness (503) & user ownership (404 / 409)
                                          ├─ Java calls Python POST /internal/v1/datasets/{id}/insights
                                          ├─ Python loads version CSV, applies filters, runs 8 deterministic rules
                                          └─ Java persists 1 COMPLETED Analysis + N Insight rows & returns typed JSON
```

---

## 2. Plain-English Architecture Walkthrough

### A. Centralized Rule Thresholds (`insights_config.py`)
All numeric cutoffs live in one Python constants file (`analytics-service/app/insights_config.py`) instead of being buried inside functions:
- **Missing Data:** `> 5%` is `WARNING`, `> 30%` is `CRITICAL`.
- **Duplicate Rows:** Counts extra duplicate rows beyond the first occurrence (`duplicateCount / totalRows * 100`). Any duplicate (`> 0`) is `INFO`; `> 5%` is `WARNING`.
- **IQR Outliers:** Uses linear quartiles (`Q1 - 1.5 * IQR` to `Q3 + 1.5 * IQR`) for any non-empty numeric column. If outlier share is `>= 5%` of valid numbers, severity is `WARNING` (engineering decision `D23`); otherwise `INFO`. If fewer than `2` valid numbers exist, z-score checking is safely marked unavailable rather than dividing by zero.
- **Skewness:** Fires `INFO` when Fisher-Pearson skewness `|skew| > 1.0`, comparing mean and median to suggest median-based imputation when appropriate.
- **Correlation:** Requires at least `30` shared non-missing rows between numeric non-ID columns (capped deterministically to the first 25 numeric columns):
  - `|r| >= 0.4` → `INFO` (moderate) + explicit *"correlation does not imply causation"* reminder
  - `|r| >= 0.7` → `INFO` (strong)
  - `|r| >= 0.95` → `WARNING` (near-duplicate / potentially redundant column)
- **Time-Series Trends:** Scans `DATETIME` columns alongside numeric targets across `year`, `month`, and `day` buckets, choosing the coarsest non-empty granularity that has `6` to `60` periods. Flags `>= 10%` overall shift or `>= 30%` period spike (setting `percentChange: null` if the starting period value is `0`).
- **Category Dominance:** Computes `(topCount / totalValid) * 100` (excluding blanks) and flags `> 50%` as `INFO` and `> 80%` as `WARNING`.
- **Low Variance:** Flags single-value constant columns as `WARNING`, and near-constant numeric columns (`coefficientOfVariation < 0.01`) as `INFO`. When a column's `mean == 0`, `CV = std / |mean|` is undefined and returns `null` rather than triggering a false alert.

### B. Excluding ID-Like Columns Safely
Identifier columns (`order_id`, `customer_id`, unique surrogate integers/strings) look nearly uniform or unrelated to business metrics. Rather than emitting noisy warning cards about ID columns, Phase 6 excludes all `isIdLike` columns from statistical rules and returns their names in `excludedIdColumns` so the user still sees which columns were skipped.

### C. Database Persistence & Filter Transparency (Spring Boot + MySQL)
- **Every completed run is recorded:** Even when a clean dataset produces `0` insights, Java creates a `COMPLETED` row in `analyses` (`type = INSIGHTS`, `finished_at = Instant.now()`), followed by child rows in `insights`.
- **Deterministic latest lookup:** `GET /api/v1/datasets/{id}/insights?version=N` orders by `started_at DESC, id DESC` so rapid re-runs within the same millisecond always return the latest completed analysis for that specific version (`v0` never collides with `v1`).
- **Typed JSON output:** `columns_json` and `evidence_json` deserialize cleanly into a real JSON array (`List<String>`) and JSON object (`Map<String, Object>`) rather than raw escaped strings.
- **Filter history:** Each analysis saves the exact `FilterRuleDto[]` list used during execution. The React UI compares saved filters against your active workspace `FilterBar` and warns you if they differ—never misleading you into thinking filtered insights describe the whole dataset.

---

## 3. Key Technical Terms
- **Coefficient of Variation (`CV`):** Standard deviation divided by the absolute mean (`std / |mean|`), measuring spread relative to scale. Undefined (`null`) when the mean is zero.
- **Deterministic Rule Engine:** Logic that always produces the exact same findings, numbers, and severity for the same input data and thresholds—no randomness or generative AI guesswork.
- **Severity Precedence:** Ensuring stricter rules (for example, `> 30%` `CRITICAL` missingness) override milder rules (`> 5%` `WARNING`) instead of emitting duplicate cards for one condition.
- **Typed JSON Deserialization:** Converting stored MySQL JSON columns back into structured lists and key-value maps in the API response instead of serialized text blobs.
- **Advisory vs. Mutating Actions:** Insight cards recommend cleaning steps (e.g., median imputation) for human review, keeping immutable versions `v0`, `v1`, ... untouched unless the user explicitly runs a cleaning pipeline.

---

## 4. Five Interview Questions & Answers

**Q1: Why exclude ID-like columns instead of generating `LOW_VARIANCE` or `SKEWNESS` insight cards for them?**  
*Answer:* Surrogate IDs have 100% unique values by design, so running correlation, distribution, or outlier rules on them produces false positives (e.g., spurious numeric correlation or outlier flags on sequential keys). Excluding `isIdLike` columns from statistical checks while surfacing them in `excludedIdColumns` keeps findings trustworthy and transparent.

**Q2: How do you ensure `GET /api/v1/datasets/{id}/insights` never returns stale filtered insights as if they were unfiltered?**  
*Answer:* `POST /insights` stores the exact `filters[]` array inside `analyses.parameters_json`, and `GET /insights` returns those persisted filters alongside `analysisId` and `generatedAt` (`finishedAt`). In `DatasetInsightsTab.jsx`, we normalize and compare stored filters against the active `FilterBar` state and display an explicit mismatch banner offering one-click **"Restore Saved Filters"** or **"Re-run With Current Filters"** actions.

**Q3: Why does a zero-insight run still create a `COMPLETED` row in `analyses`?**  
*Answer:* Recording a `COMPLETED` `INSIGHTS` analysis when zero rules breach their thresholds distinguishes *"analysis was run and the dataset looks healthy"* (`generated: true, insights: []`) from *"insights have never been run for this version"* (`generated: false`). This avoids confusing users after they clean away all warnings on `v1`.

**Q4: How are zero-mean columns and zero starting trend periods handled safely without dividing by zero or emitting `NaN`?**  
*Answer:* For `LOW_VARIANCE`, if a numeric column's mean is `0`, coefficient of variation (`std / |mean|`) is explicitly set to `null` instead of computing `inf` or skipping constant detection—constant columns (`uniqueCount == 1`) are still flagged independently. Similarly, `TREND` computes `percentChange` only when `firstValue != 0` and passes all numeric outputs through a finite-number sanitizer before JSON serialization.

**Q5: How do `LiveMySqlIT` and `DatasetPhase6MockMvcTest` verify both database determinism and schema cascades?**  
*Answer:* `DatasetPhase6MockMvcTest` tests rapid sequential runs (ensuring `OrderByStartedAtDescIdDesc` tie-breaking returns the latest run), typed JSON serialization of `columns` and `evidence`, version isolation (`v0` vs `v1`), `404` cross-user isolation, `409` on `PROCESSING`, and `503` when recovery is incomplete. `LiveMySqlIT` runs the full `POST`/`GET /insights` flow against real MySQL `8.4.9` and verifies that deleting the owning `Dataset` cascades cleanly to delete child `insights` rows via foreign-key constraints.
