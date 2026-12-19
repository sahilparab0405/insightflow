package com.insightflow.common;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Private Supabase Storage implementation of StorageGateway.
 * Keeps SUPABASE_SERVICE_ROLE_KEY inside Spring Boot only and mints short-lived
 * signed URLs for Python analytics requests without exposing credentials or tokens in logs.
 */
@Service
@ConditionalOnProperty(name = "insightflow.storage.mode", havingValue = "supabase")
public class SupabaseStorageService implements StorageGateway {

    private static final Logger log = LoggerFactory.getLogger(SupabaseStorageService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern BUCKET_NAME_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9._-]{1,62}$");
    private static final int MIN_TTL_SECONDS = 10;
    private static final int MAX_TTL_SECONDS = 600;

    private final String baseUrl;
    private final String bucket;
    private final int signedUrlTtlSeconds;
    private final RestClient storageRestClient;

    @Autowired
    public SupabaseStorageService(
            @Value("${insightflow.storage.supabase.url:}") String supabaseUrl,
            @Value("${insightflow.storage.supabase.service-role-key:}") String serviceRoleKey,
            @Value("${insightflow.storage.supabase.bucket:insightflow-storage}") String bucket,
            @Value("${insightflow.storage.supabase.signed-url-ttl-seconds:120}") int signedUrlTtlSeconds) {
        this(supabaseUrl, serviceRoleKey, bucket, signedUrlTtlSeconds, null, false);
    }

    SupabaseStorageService(
            String supabaseUrl,
            String serviceRoleKey,
            String bucket,
            int signedUrlTtlSeconds,
            RestClient customRestClient,
            boolean allowInsecureTestUrl) {
        this.baseUrl = validateBaseUrl(supabaseUrl, allowInsecureTestUrl);
        if (serviceRoleKey == null || serviceRoleKey.isBlank()) {
            throw new IllegalStateException("SUPABASE_SERVICE_ROLE_KEY must be configured when STORAGE_MODE=supabase.");
        }
        String trimmedBucket = bucket == null ? "" : bucket.trim();
        if (!BUCKET_NAME_PATTERN.matcher(trimmedBucket).matches()) {
            throw new IllegalStateException("Invalid SUPABASE_STORAGE_BUCKET name: " + trimmedBucket);
        }
        this.bucket = trimmedBucket;
        this.signedUrlTtlSeconds = Math.min(Math.max(signedUrlTtlSeconds, MIN_TTL_SECONDS), MAX_TTL_SECONDS);

        if (customRestClient != null) {
            this.storageRestClient = customRestClient;
        } else {
            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(15))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
            JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
            requestFactory.setReadTimeout(Duration.ofSeconds(45));
            this.storageRestClient = RestClient.builder()
                    .baseUrl(this.baseUrl + "/storage/v1")
                    .requestFactory(requestFactory)
                    .defaultHeader("Authorization", "Bearer " + serviceRoleKey.trim())
                    .defaultHeader("apikey", serviceRoleKey.trim())
                    .build();
        }
        log.info(
                "Initialized private Supabase Storage gateway (bucket={}, signedUrlTtlSeconds={}).",
                this.bucket,
                this.signedUrlTtlSeconds);
    }

    private static String validateBaseUrl(String rawUrl, boolean allowInsecureTestUrl) {
        String trimmed = rawUrl == null ? "" : rawUrl.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalStateException("SUPABASE_URL must be configured when STORAGE_MODE=supabase.");
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("SUPABASE_URL is not a valid URI.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !(allowInsecureTestUrl && "http".equals(scheme))) {
            throw new IllegalStateException("SUPABASE_URL must use https:// in production.");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalStateException("SUPABASE_URL must specify a valid host.");
        }
        return trimmed;
    }

    public String getBucket() {
        return bucket;
    }

    public int getSignedUrlTtlSeconds() {
        return signedUrlTtlSeconds;
    }

    public static String datasetObjectKey(Long userId, UUID datasetId, String storedName) {
        if (userId == null || userId <= 0 || datasetId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid storage identifier.");
        }
        StorageService.validateStoredVersionName(storedName);
        return "uploads/" + userId + "/" + datasetId + "/" + storedName;
    }

    public static String reportObjectKey(Long userId, Long reportId) {
        if (userId == null || userId <= 0 || reportId == null || reportId <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid report identifier.");
        }
        return "reports/" + userId + "/" + reportId + ".pdf";
    }

    @Override
    public boolean isCloudStorage() {
        return true;
    }

    @Override
    public void validateAnalyticsStorageRoot(String remoteStorageRoot) {
        // Cloud mode uses short-lived signed URLs rather than a shared local STORAGE_ROOT.
    }

    @Override
    public Path writeVersionFile(Long userId, UUID datasetId, int version, MultipartFile file) {
        String storedName = StorageService.formatVersionFilename(version);
        String key = datasetObjectKey(userId, datasetId, storedName);
        try {
            byte[] payload = file.getBytes();
            uploadObject(key, payload, MediaType.parseMediaType("text/csv"));
            return null;
        } catch (IOException | RuntimeException ex) {
            log.error("Failed to upload dataset version object {}: {}", key, safeMessage(ex));
            if (ex instanceof ApiException apiEx) {
                throw apiEx;
            }
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "STORAGE_WRITE_FAILED",
                    "Failed to store uploaded file safely in cloud storage.");
        }
    }

    /**
     * Generates a short-lived signed download URL via /object/sign with custom expiresIn TTL.
     * Kept separate from signed upload URLs (/object/upload/sign), which use Supabase's fixed 2-hour token.
     */
    @Override
    public String createSignedVersionReadUrl(Long userId, UUID datasetId, String storedName) {
        String key = datasetObjectKey(userId, datasetId, storedName);
        try {
            String responseBody = storageRestClient
                    .post()
                    .uri("/object/sign/" + bucket + "/" + key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("expiresIn", signedUrlTtlSeconds))
                    .retrieve()
                    .body(String.class);

            JsonNode root = JSON.readTree(responseBody == null ? "{}" : responseBody);
            String signedPath = firstNonBlankText(root, "signedURL", "signedUrl");
            if (signedPath == null) {
                throw new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "STORAGE_UNAVAILABLE",
                        "Cloud storage did not return a signed read URL.");
            }
            return resolveStorageUrl(signedPath);
        } catch (ApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            if (isObjectMissingResponse(ex)) {
                throw new ApiException(
                        HttpStatus.NOT_FOUND,
                        "STORAGE_OBJECT_NOT_FOUND",
                        "Dataset file was not found in cloud storage.");
            }
            log.error("Failed to create signed read URL for {} (status={})", key, ex.getStatusCode().value());
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "STORAGE_UNAVAILABLE",
                    "Cloud storage failed while authorizing dataset access.");
        } catch (ResourceAccessException ex) {
            log.error("Cloud storage unreachable while signing read URL for {}: {}", key, safeMessage(ex));
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "STORAGE_UNAVAILABLE",
                    "Cloud storage is temporarily unreachable.");
        }
    }

    @Override
    public String createSignedVersionWriteUrl(Long userId, UUID datasetId, String storedName) {
        String key = datasetObjectKey(userId, datasetId, storedName);
        try {
            String responseBody = storageRestClient
                    .post()
                    .uri("/object/upload/sign/" + bucket + "/" + key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of())
                    .retrieve()
                    .body(String.class);

            JsonNode root = JSON.readTree(responseBody == null ? "{}" : responseBody);
            String uploadPath = firstNonBlankText(root, "url", "signedURL", "signedUrl");
            if (uploadPath == null) {
                throw new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "STORAGE_UNAVAILABLE",
                        "Cloud storage did not return a signed upload URL.");
            }
            return resolveStorageUrl(uploadPath);
        } catch (ApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            log.error("Failed to create signed upload URL for {} (status={})", key, ex.getStatusCode().value());
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "STORAGE_UNAVAILABLE",
                    "Cloud storage failed while preparing cleaned dataset upload.");
        } catch (ResourceAccessException ex) {
            log.error("Cloud storage unreachable while signing upload URL for {}: {}", key, safeMessage(ex));
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "STORAGE_UNAVAILABLE",
                    "Cloud storage is temporarily unreachable.");
        }
    }

    @Override
    public void deleteVersionFileQuietly(Long userId, UUID datasetId, String storedName) {
        if (userId == null || datasetId == null || storedName == null) {
            return;
        }
        try {
            String key = datasetObjectKey(userId, datasetId, storedName);
            deleteObjectsBestEffort(List.of(key));
        } catch (Exception ex) {
            log.warn("Best-effort cloud cleanup skipped for {} of dataset {}: {}", storedName, datasetId, safeMessage(ex));
        }
    }

    @Override
    public void deleteUploadDirectoryQuietly(Long userId, UUID datasetId) {
        if (userId == null || userId <= 0 || datasetId == null) {
            return;
        }
        String prefix = "uploads/" + userId + "/" + datasetId + "/";
        try {
            List<String> keys = listObjectKeysByPrefix(prefix);
            if (!keys.isEmpty()) {
                deleteObjectsBestEffort(keys);
            } else {
                // Fallback for v0.csv in case listing returned empty before eventual consistency
                deleteObjectsBestEffort(List.of(prefix + "v0.csv"));
            }
        } catch (Exception ex) {
            log.warn("Best-effort cloud prefix cleanup failed for dataset {}: {}", datasetId, safeMessage(ex));
        }
    }

    @Override
    public boolean hasActiveOperationLock(Long userId, UUID datasetId) {
        // Cloud mode relies on PostgreSQL PESSIMISTIC_WRITE row locks and PROCESSING status.
        return false;
    }

    @Override
    public StorageService.OperationLease createOperationWorkspace(
            Long userId,
            UUID datasetId,
            UUID operationId,
            int targetVersion,
            String targetStoredName,
            String pythonInstanceId) {
        StorageService.validateStoredVersionName(targetStoredName);
        return new StorageService.OperationLease(operationId, null, null, null, null, null, null);
    }

    @Override
    public void deleteOperationWorkspaceSynchronously(StorageService.OperationLease lease) {
        // No local .ops directory in cloud mode.
    }

    @Override
    public StorageService.RevocationOutcome revokeOperationTombstone(
            Long userId,
            UUID datasetId,
            Path opDir,
            String failedStoredName,
            Set<String> readyStoredNames,
            String pythonInstanceId,
            Runnable markFailedInDb) {
        if (markFailedInDb != null) {
            markFailedInDb.run();
        }
        if (failedStoredName != null && (readyStoredNames == null || !readyStoredNames.contains(failedStoredName))) {
            deleteVersionFileQuietly(userId, datasetId, failedStoredName);
        }
        return StorageService.RevocationOutcome.CLEANED;
    }

    @Override
    public void collectExpiredTombstones(
            Long userId,
            UUID datasetId,
            Set<String> preservedStoredNames,
            String currentPythonInstanceId,
            Duration retentionDuration) {
        // No local .ops tombstones in cloud mode.
    }

    @Override
    public void reconcileOrphanVersionFiles(Long userId, UUID datasetId, Set<String> preservedStoredNames) {
        // Handled via explicit DB failure cleanup and best-effort object deletion.
    }

    @Override
    public Optional<Path> quarantineUploadDirectory(Long userId, UUID datasetId) {
        // Cloud mode deletes DB record first under PESSIMISTIC_WRITE, then purges Supabase objects.
        return Optional.empty();
    }

    @Override
    public void restoreQuarantinedDirectory(Long userId, UUID datasetId, Optional<Path> quarantinedPath) {
        // No local quarantine move in cloud mode.
    }

    @Override
    public void purgeQuarantinedDirectory(Path quarantinedDir) {
        // No local quarantine dir in cloud mode.
    }

    @Override
    public void deleteDatasetVersionFilesStrict(Long userId, UUID datasetId, Set<String> storedNames)
            throws IOException {
        List<String> keysToDelete = new ArrayList<>();
        if (storedNames != null) {
            for (String name : storedNames) {
                if (name != null && !name.isBlank()) {
                    keysToDelete.add(datasetObjectKey(userId, datasetId, name));
                }
            }
        }
        if (keysToDelete.isEmpty()) {
            return;
        }
        deleteObjectsStrict(keysToDelete);
    }

    @Override
    public Path writeReportPdfAtomically(Long userId, Long reportId, byte[] pdfBytes) throws IOException {
        if (userId == null || userId <= 0 || reportId == null || reportId <= 0
                || pdfBytes == null || pdfBytes.length == 0) {
            throw new IOException("Invalid report PDF payload or identifier.");
        }
        String key = reportObjectKey(userId, reportId);
        try {
            uploadObject(key, pdfBytes, MediaType.APPLICATION_PDF);
            return null;
        } catch (RuntimeException ex) {
            throw new IOException("Failed to upload report PDF to cloud storage (" + safeMessage(ex) + ").");
        }
    }

    @Override
    public byte[] readReportPdf(Long userId, Long reportId) {
        String key = reportObjectKey(userId, reportId);
        try {
            byte[] bytes = storageRestClient
                    .get()
                    .uri("/object/" + bucket + "/" + key)
                    .retrieve()
                    .body(byte[].class);
            if (bytes == null || bytes.length == 0) {
                throw new ApiException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "REPORT_FILE_MISSING",
                        "Report PDF file is empty in cloud storage.");
            }
            return bytes;
        } catch (ApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            log.error("Failed to read report PDF {} (status={})", key, ex.getStatusCode().value());
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "REPORT_FILE_MISSING",
                    isObjectMissingResponse(ex)
                            ? "Report PDF file is missing from cloud storage."
                            : "Report PDF file could not be retrieved from cloud storage.");
        } catch (ResourceAccessException ex) {
            log.error("Cloud storage unreachable while reading report PDF {}: {}", key, safeMessage(ex));
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "STORAGE_UNAVAILABLE",
                    "Cloud storage is temporarily unreachable.");
        }
    }

    @Override
    public void deleteReportPdf(Long userId, Long reportId) throws IOException {
        if (userId == null || userId <= 0 || reportId == null || reportId <= 0) {
            return;
        }
        deleteObjectsStrict(List.of(reportObjectKey(userId, reportId)));
    }

    @Override
    public void deleteReportPdfQuietly(Long userId, Long reportId) {
        if (userId == null || userId <= 0 || reportId == null || reportId <= 0) {
            return;
        }
        try {
            deleteObjectsBestEffort(List.of(reportObjectKey(userId, reportId)));
        } catch (Exception ex) {
            log.warn("Best-effort cleanup failed for report {} of user {}: {}", reportId, userId, safeMessage(ex));
        }
    }

    private void uploadObject(String key, byte[] payload, MediaType contentType) {
        storageRestClient
                .post()
                .uri("/object/" + bucket + "/" + key)
                .header("x-upsert", "false")
                .contentType(contentType)
                .body(payload)
                .retrieve()
                .toBodilessEntity();
    }

    private List<String> listObjectKeysByPrefix(String prefix) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("prefix", prefix);
        body.put("limit", 1000);
        body.put("offset", 0);
        String raw = storageRestClient
                .post()
                .uri("/object/list/" + bucket)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);

        JsonNode arr = JSON.readTree(raw == null ? "[]" : raw);
        List<String> keys = new ArrayList<>();
        if (arr.isArray()) {
            for (JsonNode item : arr) {
                if (item.hasNonNull("id") && item.hasNonNull("name")) {
                    String name = item.get("name").asString();
                    if (!name.isBlank()) {
                        keys.add(prefix + name);
                    }
                }
            }
        }
        return keys;
    }

    private void deleteObjectsStrict(Collection<String> keys) throws IOException {
        List<String> prefixList = List.copyOf(keys);
        if (prefixList.isEmpty()) {
            return;
        }
        try {
            storageRestClient
                    .method(HttpMethod.DELETE)
                    .uri("/object/" + bucket)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("prefixes", prefixList))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (isObjectMissingResponse(ex)) {
                return;
            }
            throw new IOException("Cloud storage delete failed with status " + ex.getStatusCode().value());
        } catch (ResourceAccessException ex) {
            throw new IOException("Cloud storage delete failed: " + safeMessage(ex));
        }
    }

    private void deleteObjectsBestEffort(Collection<String> keys) {
        try {
            deleteObjectsStrict(keys);
        } catch (IOException ex) {
            log.warn("Best-effort Supabase delete failed ({}): {}", keys.size(), ex.getMessage());
        }
    }

    private String resolveStorageUrl(String returnedPathOrUrl) {
        if (returnedPathOrUrl.startsWith("https://") || returnedPathOrUrl.startsWith("http://")) {
            return returnedPathOrUrl;
        }
        String normalizedPath = returnedPathOrUrl.startsWith("/") ? returnedPathOrUrl : "/" + returnedPathOrUrl;
        if (normalizedPath.startsWith("/storage/v1/")) {
            return baseUrl + normalizedPath;
        }
        return baseUrl + "/storage/v1" + normalizedPath;
    }

    private static String firstNonBlankText(JsonNode node, String... keys) {
        for (String key : keys) {
            if (node.hasNonNull(key)) {
                String value = node.get(key).asString().trim();
                if (!value.isEmpty()) {
                    return value;
                }
            }
        }
        return null;
    }

    private static boolean isObjectMissingResponse(RestClientResponseException ex) {
        if (ex.getStatusCode().value() == 404) {
            return true;
        }
        String body = ex.getResponseBodyAsString();
        return body != null && (body.contains("\"404\"") || body.toLowerCase(Locale.ROOT).contains("not_found"));
    }

    private static String safeMessage(Throwable ex) {
        if (ex instanceof RestClientResponseException rce) {
            return "HTTP " + rce.getStatusCode().value();
        }
        return ex.getClass().getSimpleName();
    }
}
