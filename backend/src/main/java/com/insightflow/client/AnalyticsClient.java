package com.insightflow.client;

import com.insightflow.client.dto.InternalChartResponse;
import com.insightflow.client.dto.InternalCleanResponse;
import com.insightflow.client.dto.InternalEdaResponse;
import com.insightflow.client.dto.InternalInsightsResponse;
import com.insightflow.client.dto.InternalPreviewResponse;
import com.insightflow.client.dto.InternalProfileResponse;
import com.insightflow.common.ApiException;
import com.insightflow.common.StorageGateway;
import com.insightflow.common.StorageService;
import com.insightflow.dataset.dto.ChartRequest;
import com.insightflow.dataset.dto.FilterRuleDto;
import com.insightflow.report.dto.CreateReportRequest;
import com.insightflow.report.dto.SummaryExportRequest;
import java.net.SocketTimeoutException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class AnalyticsClient {

    private static final Logger log = LoggerFactory.getLogger(AnalyticsClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient analyticsRestClient;
    private final StorageGateway storageGateway;
    private final int timeoutSeconds;

    public AnalyticsClient(RestClient analyticsRestClient, StorageGateway storageGateway) {
        this(analyticsRestClient, storageGateway, 30);
    }

    @Autowired
    public AnalyticsClient(
            RestClient analyticsRestClient,
            StorageGateway storageGateway,
            @Value("${insightflow.analytics.timeout-seconds:30}") int timeoutSeconds) {
        this.analyticsRestClient = analyticsRestClient;
        this.storageGateway = storageGateway;
        this.timeoutSeconds = timeoutSeconds;
    }

    public Map<String, Object> checkHealth() {
        try {
            Map<String, Object> response = analyticsRestClient
                    .get()
                    .uri("/internal/v1/health")
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            verifyMatchingStorageRoot(response);
            return response != null ? response : Map.of("status", "UNKNOWN");
        } catch (ApiException ex) {
            throw ex;
        } catch (ResourceAccessException ex) {
            throw mapResourceAccessException(ex);
        } catch (RestClientResponseException ex) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "ANALYTICS_UNAVAILABLE",
                    "Analytics service returned an unexpected status.");
        }
    }

    public String getPythonInstanceIdQuietly() {
        try {
            Map<String, Object> health = checkHealth();
            Object id = health != null ? health.get("instanceId") : null;
            return id != null ? id.toString() : null;
        } catch (Exception ex) {
            return null;
        }
    }

    public InternalProfileResponse profileDataset(UUID datasetId, Long userId, int version) {
        return profileDataset(datasetId, userId, version, StorageService.formatVersionFilename(version));
    }

    public InternalProfileResponse profileDataset(
            UUID datasetId, Long userId, int version, String storedName) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user_id", userId);
            body.put("dataset_version", version);
            body.put("stored_name", storedName);
            String sourceUrl = storageGateway.createSignedVersionReadUrl(userId, datasetId, storedName);
            if (sourceUrl != null) {
                body.put("source_url", sourceUrl);
            }
            return analyticsRestClient
                    .post()
                    .uri("/internal/v1/datasets/{id}/profile", datasetId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(InternalProfileResponse.class);
        } catch (ResourceAccessException ex) {
            throw mapResourceAccessException(ex);
        } catch (RestClientResponseException ex) {
            throw mapPythonError(ex);
        }
    }

    public InternalPreviewResponse previewDataset(
            UUID datasetId, Long userId, int version, int page, int size) {
        return previewDataset(
                datasetId, userId, version, StorageService.formatVersionFilename(version), page, size);
    }

    public InternalPreviewResponse previewDataset(
            UUID datasetId, Long userId, int version, String storedName, int page, int size) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user_id", userId);
            body.put("dataset_version", version);
            body.put("stored_name", storedName);
            body.put("page", page);
            body.put("size", size);
            String sourceUrl = storageGateway.createSignedVersionReadUrl(userId, datasetId, storedName);
            if (sourceUrl != null) {
                body.put("source_url", sourceUrl);
            }
            return analyticsRestClient
                    .post()
                    .uri("/internal/v1/datasets/{id}/preview", datasetId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(InternalPreviewResponse.class);
        } catch (ResourceAccessException ex) {
            throw mapResourceAccessException(ex);
        } catch (RestClientResponseException ex) {
            throw mapPythonError(ex);
        }
    }

    public InternalCleanResponse cleanDataset(
            UUID datasetId,
            Long userId,
            int sourceVersion,
            String sourceStoredName,
            int targetVersion,
            String targetStoredName,
            UUID operationId,
            int executionBudgetSeconds,
            List<Map<String, Object>> operations) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user_id", userId);
            body.put("source_version", sourceVersion);
            body.put("source_stored_name", sourceStoredName);
            body.put("target_version", targetVersion);
            body.put("target_stored_name", targetStoredName);
            body.put("operation_id", operationId.toString());
            body.put("execution_budget_seconds", executionBudgetSeconds);
            body.put("operations", operations);
            String sourceUrl = storageGateway.createSignedVersionReadUrl(userId, datasetId, sourceStoredName);
            String targetUploadUrl = storageGateway.createSignedVersionWriteUrl(userId, datasetId, targetStoredName);
            if (sourceUrl != null) {
                body.put("source_url", sourceUrl);
            }
            if (targetUploadUrl != null) {
                body.put("target_upload_url", targetUploadUrl);
            }

            return analyticsRestClient
                    .post()
                    .uri("/internal/v1/datasets/{id}/clean", datasetId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(InternalCleanResponse.class);
        } catch (ResourceAccessException ex) {
            throw mapResourceAccessException(ex);
        } catch (RestClientResponseException ex) {
            throw mapPythonError(ex);
        }
    }

    public InternalEdaResponse runEda(
            UUID datasetId,
            Long userId,
            int version,
            String storedName,
            String correlationMethod,
            List<FilterRuleDto> filters) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user_id", userId);
            body.put("dataset_version", version);
            body.put("stored_name", storedName);
            body.put("correlation_method", correlationMethod != null ? correlationMethod : "pearson");
            body.put("filters", filters != null ? filters : List.of());
            String sourceUrl = storageGateway.createSignedVersionReadUrl(userId, datasetId, storedName);
            if (sourceUrl != null) {
                body.put("source_url", sourceUrl);
            }

            return analyticsRestClient
                    .post()
                    .uri("/internal/v1/datasets/{id}/eda", datasetId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(InternalEdaResponse.class);
        } catch (ResourceAccessException ex) {
            throw mapResourceAccessException(ex);
        } catch (RestClientResponseException ex) {
            throw mapPythonError(ex);
        }
    }

    public InternalChartResponse generateChart(
            UUID datasetId, Long userId, int version, String storedName, ChartRequest request) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user_id", userId);
            body.put("dataset_version", version);
            body.put("stored_name", storedName);
            body.put("chart_type", request.chartType());
            body.put("x_column", request.xColumn());
            if (request.yColumn() != null && !request.yColumn().isBlank()) {
                body.put("y_column", request.yColumn());
            }
            body.put("aggregation", request.aggregation() != null ? request.aggregation() : "count");
            body.put("bins", request.bins() != null ? request.bins() : 12);
            body.put("filters", request.filters() != null ? request.filters() : List.of());
            String sourceUrl = storageGateway.createSignedVersionReadUrl(userId, datasetId, storedName);
            if (sourceUrl != null) {
                body.put("source_url", sourceUrl);
            }

            return analyticsRestClient
                    .post()
                    .uri("/internal/v1/datasets/{id}/chart", datasetId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(InternalChartResponse.class);
        } catch (ResourceAccessException ex) {
            throw mapResourceAccessException(ex);
        } catch (RestClientResponseException ex) {
            throw mapPythonError(ex);
        }
    }

    public InternalInsightsResponse generateInsights(
            UUID datasetId, Long userId, int version, String storedName, List<FilterRuleDto> filters) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user_id", userId);
            body.put("dataset_version", version);
            body.put("stored_name", storedName);
            body.put("filters", filters != null ? filters : List.of());
            String sourceUrl = storageGateway.createSignedVersionReadUrl(userId, datasetId, storedName);
            if (sourceUrl != null) {
                body.put("source_url", sourceUrl);
            }

            return analyticsRestClient
                    .post()
                    .uri("/internal/v1/datasets/{id}/insights", datasetId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(InternalInsightsResponse.class);
        } catch (ResourceAccessException ex) {
            throw mapResourceAccessException(ex);
        } catch (RestClientResponseException ex) {
            throw mapPythonError(ex);
        }
    }

    public byte[] exportSummary(
            UUID datasetId,
            Long userId,
            int version,
            String storedName,
            String datasetName,
            SummaryExportRequest request) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user_id", userId);
            body.put("dataset_version", version);
            body.put("stored_name", storedName);
            body.put("dataset_name", datasetName);
            body.put("format", request.format());
            body.put("filters", request.filters() != null ? request.filters() : List.of());
            String sourceUrl = storageGateway.createSignedVersionReadUrl(userId, datasetId, storedName);
            if (sourceUrl != null) {
                body.put("source_url", sourceUrl);
            }

            return analyticsRestClient
                    .post()
                    .uri("/internal/v1/datasets/{id}/export/summary", datasetId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(byte[].class);
        } catch (ResourceAccessException ex) {
            throw mapResourceAccessException(ex);
        } catch (RestClientResponseException ex) {
            throw mapPythonError(ex);
        }
    }

    public byte[] generateReportPdf(
            UUID datasetId,
            Long userId,
            int version,
            String storedName,
            String datasetName,
            CreateReportRequest request) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user_id", userId);
            body.put("dataset_version", version);
            body.put("stored_name", storedName);
            body.put("dataset_name", datasetName);
            if (request != null && request.title() != null && !request.title().isBlank()) {
                body.put("title", request.title().trim());
            }
            body.put(
                    "include_raw_stats",
                    request == null || request.includeRawStats() == null || request.includeRawStats());
            body.put(
                    "include_insights",
                    request == null || request.includeInsights() == null || request.includeInsights());
            List<Map<String, Object>> charts = (request != null && request.charts() != null)
                    ? request.charts().stream()
                            .map(c -> {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("chart_type", c.chartType());
                                m.put("x_column", c.xColumn());
                                if (c.yColumn() != null && !c.yColumn().isBlank()) {
                                    m.put("y_column", c.yColumn());
                                }
                                m.put("aggregation", c.aggregation() != null ? c.aggregation() : "count");
                                m.put("bins", c.bins() != null ? c.bins() : 12);
                                return m;
                            })
                            .toList()
                    : List.of();
            body.put("charts", charts);
            body.put("filters", (request != null && request.filters() != null) ? request.filters() : List.of());
            String sourceUrl = storageGateway.createSignedVersionReadUrl(userId, datasetId, storedName);
            if (sourceUrl != null) {
                body.put("source_url", sourceUrl);
            }

            return analyticsRestClient
                    .post()
                    .uri("/internal/v1/datasets/{id}/report", datasetId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(byte[].class);
        } catch (ResourceAccessException ex) {
            throw mapResourceAccessException(ex);
        } catch (RestClientResponseException ex) {
            throw mapPythonError(ex);
        }
    }

    private void verifyMatchingStorageRoot(Map<String, Object> healthResponse) {
        if (healthResponse == null || !healthResponse.containsKey("storageRoot")) {
            return;
        }
        Object remoteRaw = healthResponse.get("storageRoot");
        if (remoteRaw == null) {
            return;
        }
        storageGateway.validateAnalyticsStorageRoot(remoteRaw.toString());
    }

    private ApiException mapResourceAccessException(ResourceAccessException ex) {
        if (ex.getCause() instanceof SocketTimeoutException) {
            return new ApiException(
                    HttpStatus.GATEWAY_TIMEOUT,
                    "ANALYTICS_TIMEOUT",
                    "Analytics processing timed out after " + timeoutSeconds + " seconds.");
        }
        return new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "ANALYTICS_UNAVAILABLE",
                "Analytics service is unreachable. Ensure analytics-service is running on port 8001.");
    }

    private ApiException mapPythonError(RestClientResponseException ex) {
        String code = "ANALYTICS_ERROR";
        String message = "Analytics service rejected the request.";
        try {
            JsonNode root = JSON.readTree(ex.getResponseBodyAsString());
            JsonNode detail = root.has("detail") ? root.get("detail") : root;
            if (detail.has("code")) {
                code = detail.get("code").asString();
            }
            if (detail.has("message")) {
                message = detail.get("message").asString();
            }
        } catch (Exception ignored) {
            // Fall back to default code/message if response is non-JSON
        }
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.BAD_REQUEST;
        }
        return new ApiException(status, code, message);
    }
}
