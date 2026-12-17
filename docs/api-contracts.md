# InsightFlow – API Contracts (Implemented Through Phase 9)

**Base Public Path:** `/api/v1` (Spring Boot `:8080`, JWT `Authorization: Bearer <token>` except health/auth)  
**Base Internal Path:** `/internal/v1` (Python FastAPI `127.0.0.1:8001`, `X-Internal-Key` required)

---

## Standard Error Envelope (All Services)
```json
{
  "timestamp": "2026-12-16T13:55:00Z",
  "status": 400,
  "code": "INVALID_CSV",
  "message": "Row 4 has 2 columns, expected 3.",
  "details": []
}
```
Common codes: `VALIDATION_ERROR` (400 in Spring Boot; 422 on Python FastAPI Pydantic schema errors), `INVALID_CSV` (400), `CONVERSION_FAILED` (400), `AMBIGUOUS_DATE_FORMAT` (400), `NO_CLEANING_CHANGES` (400), `UNAUTHORIZED` (401), `INVALID_CREDENTIALS` (401), `FORBIDDEN` (403), `NOT_FOUND` (404), `METHOD_NOT_ALLOWED` (405), `EMAIL_ALREADY_EXISTS` (409), `DATASET_NOT_READY` (409), `DATASET_PROCESSING` (409), `OPERATION_REVOKED` (409), `FILE_TOO_LARGE` (413), `INTERNAL_ERROR` (500), `STORAGE_CLEANUP_FAILED` (500), `ANALYTICS_UNAVAILABLE` (503), `STORAGE_ROOT_MISMATCH` (503), `SERVICE_INITIALIZING` (503), `ANALYTICS_TIMEOUT` (504).

Spring MVC parameter/part/method/route errors (`MissingServletRequestParameterException`, `MissingServletRequestPartException`, `HttpRequestMethodNotSupportedException`, `NoResourceFoundException`) and FastAPI `RequestValidationError` / unexpected exceptions all map to this envelope without stack trace disclosure. SpringDoc interactive OpenAPI documentation is available at `/swagger-ui.html` and `/v3/api-docs`.

---

## 1. Health & Auth Endpoints
- `GET /api/v1/health` → `{ status, service, timestamp, analyticsService: { status, service, version, instanceId, storageRoot, limits } }`
- `POST /api/v1/auth/register` & `POST /api/v1/auth/login` → `{ accessToken, tokenType, expiresInMs, user }`
- `GET /api/v1/auth/me` → `{ id, email, displayName, createdAt }`

---

## 2. Dataset & Versioning Endpoints (Phases 4–5)
- `POST /api/v1/datasets` (`multipart/form-data`, part `file`) → `201 Created` (`DatasetSummaryResponse`)
- `GET /api/v1/datasets?page=0&size=10&search=&sort=created_desc` → `Page<DatasetSummaryResponse>`
- `GET /api/v1/datasets/{id}?version=0` → `DatasetSummaryResponse` (includes `columns[]` for requested/active version and `versions[]` list of `READY` versions)
- `GET /api/v1/datasets/{id}/versions` → `[{ versionNumber, parentVersion, status, storedName, sizeBytes, rowCount, columnCount, operations, createdAt, active }]`
- `PATCH /api/v1/datasets/{id}/active-version` (`{ "version": 0 }`) → switches active `currentVersion` cleanly (`DatasetSummaryResponse`; `409` if processing)
- `GET /api/v1/datasets/{id}/profile?version=0` → `DatasetProfileResponse`
- `GET /api/v1/datasets/{id}/preview?version=0&page=0&size=25` → `InternalPreviewResponse`
- `DELETE /api/v1/datasets/{id}` → `204 No Content` (`409` if processing or active operation lock held)

---

## 3. Cleaning, EDA & Chart Endpoints (Phase 5)

### `POST /api/v1/datasets/{id}/clean`
Request:
```json
{
  "sourceVersion": 0,
  "operations": [
    { "type": "trim_whitespace" },
    { "type": "remove_duplicates" },
    { "type": "drop_rows_missing_threshold", "thresholdPercent": 50 },
    { "type": "fill_missing_numeric", "column": "amount", "strategy": "median" },
    { "type": "fill_missing_categorical", "column": "region", "strategy": "mode" },
    { "type": "convert_column_type", "column": "order_date", "targetType": "DATETIME", "dateFormatPreference": "DMY" }
  ]
}
```
Response `201 Created`:
```json
{
  "datasetId": "24701ffa-0915-4de7-ba0c-05d5733d9fa8",
  "sourceVersion": 0,
  "newVersion": 1,
  "storedName": "v1.csv",
  "sizeBytes": 148,
  "rowsBefore": 4,
  "rowsAfter": 3,
  "columnsBefore": 4,
  "columnsAfter": 4,
  "missingCellsBefore": 1,
  "missingCellsAfter": 0,
  "duplicateRowsBefore": 0,
  "duplicateRowsAfter": 0,
  "operationLogs": [{ "operationType": "trim_whitespace", "rowsAffected": 0, "columnsAffected": 1, "cellsModified": 2, "message": "..." }],
  "columnChanges": [{ "name": "region", "status": "retained", "typeBefore": "CATEGORICAL", "typeAfter": "CATEGORICAL", "missingBefore": 0, "missingAfter": 0 }],
  "operationsApplied": [],
  "profile": { "...": "full ProfileResponseSchema for v1" }
}
```

### `POST /api/v1/datasets/{id}/eda`
Request:
```json
{
  "version": 1,
  "correlationMethod": "pearson",
  "filters": [{ "column": "region", "operator": "equals", "value": "South" }]
}
```
Response `200 OK`: `{ datasetId, datasetVersion, totalRowsBeforeFilter, filteredRowCount, columnCount, duplicateRowCount, excludedIdColumns[], numericStats[], categoricalStats[], distributions[], correlation: { method, columns[], matrix[][], truncated, excludedColumns[] } }`

### `POST /api/v1/datasets/{id}/charts`
Request:
```json
{
  "version": 1,
  "chartType": "bar",
  "xColumn": "region",
  "yColumn": "amount",
  "aggregation": "sum",
  "bins": 12,
  "filters": []
}
```
Supported `chartType`: `bar`, `line`, `histogram`, `scatter` (<= 2,000 sampled points), `pie`, `donut`, `box`.  
Response `200 OK`: `{ datasetId, datasetVersion, chartType, xColumn, yColumn, aggregation, totalRowsBeforeFilter, filteredRowCount, excludedMissingCount, bucketGranularity, originalDistinctPoints, returnedPoints, sampled, totalMatchingPoints, data[], boxSummaries[] }`

### `POST /api/v1/datasets/{id}/insights`
Request (optional body):
```json
{
  "version": 1,
  "filters": [{ "column": "region", "operator": "equals", "value": "North" }]
}
```
Response `200 OK`: `{ datasetId, datasetVersion, analysisId, generated: true, generatedAt, filters[], excludedIdColumns[], insights: [{ id, type, severity, title, description, columns[], evidence: {}, suggestion }] }`

### `GET /api/v1/datasets/{id}/insights?version={n}`
Returns the latest `COMPLETED` `INSIGHTS` analysis for `(datasetId, version)` (or `active` version when `version` omitted), including persisted `filters[]` and typed `columns[]`/`evidence{}` fields (`generated: false` when none has run yet).

---

## 4. Dashboard & Analysis History Endpoints (Phase 7)

### `GET /api/v1/dashboard/summary`
Returns live, per-user aggregated dashboard data from MySQL:
- `totalDatasets`, `totalRecords` (sum of active-version `rowCount` across `READY` datasets), `totalAnalyses` (`COMPLETED`), `totalInsights` (sum across latest `COMPLETED` `INSIGHTS` run per ready dataset's active version), `totalReports`
- `analysisBreakdown[]` (`{ type, count }` across `PROFILE`, `CLEANING`, `EDA`, `CHART`, `INSIGHTS`)
- `insightSeverityBreakdown` (`{ critical, warning, info }`)
- `recentDatasets[]` (top 5 `READY`), `recentAnalyses[]` (top 5), `recentInsights[]` (top 5 ordered by parent `startedAt DESC, analysis.id DESC, insight.id DESC` with typed `columns[]`)

### `GET /api/v1/analyses?datasetId=&type=&status=&page=0&size=20`
Returns `Page<AnalysisSummaryResponse>` (`{ id, datasetId, datasetFilename, datasetVersion, type, status, errorMessage, startedAt, finishedAt }`) ordered by `(startedAt DESC, id DESC)`, verifying ownership (`404` for foreign/missing `datasetId`, `400 VALIDATION_ERROR` for invalid enum parameters).

---

## 5. Reports & Analytical Summary Exports (Phase 8)

### `POST /api/v1/datasets/{id}/reports`
Generates and persists a downloadable PDF report for a `READY` dataset version (up to 4 explicit charts, or up to 2 deterministic default distribution charts when `charts` is omitted/empty and `includeRawStats=true`):
```json
{
  "datasetVersion": 1,
  "title": "Q4 Analysis Report",
  "includeRawStats": true,
  "includeInsights": true,
  "charts": [
    { "chartType": "bar", "xColumn": "region", "yColumn": "amount", "aggregation": "sum", "bins": 12 }
  ],
  "filters": []
}
```
Response `201 Created`: `ReportSummaryResponse` (`{ id, datasetId, datasetName, datasetVersion, analysisId, fileName, sizeBytes, createdAt }`). Links `analysisId` only when `includeInsights=true` and an existing `COMPLETED` `INSIGHTS` analysis matches `(datasetId, datasetVersion, filters)`.

### `GET /api/v1/reports?datasetId=&page=0&size=20`
Returns `Page<ReportSummaryResponse>` (`size` bounded `1..100`) ordered by `(createdAt DESC, id DESC)`. Verifies dataset ownership (`404`) when `datasetId` is supplied.

### `GET /api/v1/reports/{id}/download`
Streams the persisted PDF (`Content-Type: application/pdf`, `Content-Disposition: attachment`, `X-Content-Type-Options: nosniff`) if owned by the caller (`404` if missing/foreign; `500 REPORT_FILE_MISSING` if unexpectedly absent from storage).

### `POST /api/v1/datasets/{id}/exports/summary`
Computes and streams a fresh analytical summary CSV or JSON (`format: "csv" | "json"`) for `{ datasetVersion, filters[] }` without persisting `Report` or `Analysis` rows. CSV cells pass through `sanitize_csv_cell()`, preserving finite negative numbers and quoting formula payloads (`X-Content-Type-Options: nosniff`).

---

## 6. Internal Python Endpoints (`/internal/v1`, `X-Internal-Key` Required)
- `GET /internal/v1/health` → `{ status, service, version, instanceId, timestamp, storageRoot, limits }`
- `POST /internal/v1/datasets/{id}/profile` (`{ user_id, dataset_version, stored_name? }`)
- `POST /internal/v1/datasets/{id}/preview` (`{ user_id, dataset_version, stored_name?, page, size }`)
- `POST /internal/v1/datasets/{id}/clean` (`{ user_id, source_version, source_stored_name, target_version, target_stored_name, operation_id, execution_budget_seconds, operations[] }`)
- `POST /internal/v1/datasets/{id}/eda` (`{ user_id, dataset_version, stored_name?, correlation_method, filters[] }`)
- `POST /internal/v1/datasets/{id}/chart` (`{ user_id, dataset_version, stored_name?, chart_type, x_column, y_column?, aggregation, bins, filters[] }`)
- `POST /internal/v1/datasets/{id}/insights` (`{ user_id, dataset_version, stored_name?, filters[] }`)
- `POST /internal/v1/datasets/{id}/export/summary` (`{ user_id, dataset_version, stored_name?, dataset_name, format, filters[] }`)
- `POST /internal/v1/datasets/{id}/report` (`{ user_id, dataset_version, stored_name?, dataset_name, title?, include_raw_stats, include_insights, charts[], filters[] }`)
