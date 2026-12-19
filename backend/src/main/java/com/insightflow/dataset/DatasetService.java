package com.insightflow.dataset;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.analysis.Insight;
import com.insightflow.analysis.InsightRepository;
import com.insightflow.client.AnalyticsClient;
import com.insightflow.client.dto.InternalChartResponse;
import com.insightflow.client.dto.InternalCleanResponse;
import com.insightflow.client.dto.InternalEdaResponse;
import com.insightflow.client.dto.InternalInsightsResponse;
import com.insightflow.client.dto.InternalPreviewResponse;
import com.insightflow.client.dto.InternalProfileResponse;
import com.insightflow.common.ApiException;
import com.insightflow.common.StorageGateway;
import com.insightflow.common.StorageRecoveryService;
import com.insightflow.common.StorageService;
import com.insightflow.dataset.dto.ChartRequest;
import com.insightflow.dataset.dto.CleanDatasetRequest;
import com.insightflow.dataset.dto.DatasetProfileResponse;
import com.insightflow.dataset.dto.DatasetSummaryResponse;
import com.insightflow.dataset.dto.DatasetVersionSummaryDto;
import com.insightflow.dataset.dto.EdaRequest;
import com.insightflow.dataset.dto.FilterRuleDto;
import com.insightflow.dataset.dto.InsightsRequest;
import com.insightflow.dataset.dto.InsightsResponse;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
public class DatasetService {

    private static final Logger log = LoggerFactory.getLogger(DatasetService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int CLEAN_EXECUTION_BUDGET_SECONDS = 27;

    private final DatasetRepository datasetRepository;
    private final DatasetVersionRepository datasetVersionRepository;
    private final DatasetColumnRepository datasetColumnRepository;
    private final AnalysisRepository analysisRepository;
    private final InsightRepository insightRepository;
    private final DatasetTransactionHelper txHelper;
    private final StorageGateway storageService;
    private final StorageRecoveryService recoveryService;
    private final AnalyticsClient analyticsClient;
    private final long maxFileSizeMb;
    private final long maxFileSizeBytes;
    private final ScheduledExecutorService cleanupExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "insightflow-lease-reconciler");
        t.setDaemon(true);
        return t;
    });

    public DatasetService(
            DatasetRepository datasetRepository,
            DatasetVersionRepository datasetVersionRepository,
            DatasetColumnRepository datasetColumnRepository,
            AnalysisRepository analysisRepository,
            InsightRepository insightRepository,
            DatasetTransactionHelper txHelper,
            StorageGateway storageService,
            StorageRecoveryService recoveryService,
            AnalyticsClient analyticsClient,
            @Value("${insightflow.limits.max-file-size-mb:25}") long maxFileSizeMb) {
        this.datasetRepository = datasetRepository;
        this.datasetVersionRepository = datasetVersionRepository;
        this.datasetColumnRepository = datasetColumnRepository;
        this.analysisRepository = analysisRepository;
        this.insightRepository = insightRepository;
        this.txHelper = txHelper;
        this.storageService = storageService;
        this.recoveryService = recoveryService;
        this.analyticsClient = analyticsClient;
        this.maxFileSizeMb = maxFileSizeMb;
        this.maxFileSizeBytes = maxFileSizeMb * 1024L * 1024L;
    }

    @PreDestroy
    void shutdownExecutor() {
        cleanupExecutor.shutdownNow();
    }

    public DatasetSummaryResponse uploadDataset(Long userId, MultipartFile file) {
        requireRecoveryReady();
        validateUploadFile(file);

        String safeFilename = sanitizeDisplayFilename(file.getOriginalFilename());
        UUID datasetId = UUID.randomUUID();
        long sizeBytes = file.getSize();

        // Short Txn 1: reserve PROCESSING state and release DB lock before file/HTTP I/O
        txHelper.createProcessingUpload(datasetId, userId, safeFilename, sizeBytes);

        try {
            storageService.writeVersionFile(userId, datasetId, 0, file);
            InternalProfileResponse profile = analyticsClient.profileDataset(datasetId, userId, 0);
            Dataset finalized = txHelper.finalizeUpload(datasetId, profile);
            List<DatasetColumn> cols = datasetColumnRepository
                    .findByDatasetIdAndDatasetVersionOrderByPositionAsc(datasetId, 0);
            return DatasetSummaryResponse.from(finalized, cols, buildReadyVersionSummaries(finalized));
        } catch (RuntimeException ex) {
            storageService.deleteUploadDirectoryQuietly(userId, datasetId);
            txHelper.cleanupFailedUpload(datasetId);
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public Page<DatasetSummaryResponse> listDatasets(
            Long userId, int page, int size, String search, String sortKey) {
        requireRecoveryReady();
        int clampedSize = Math.min(Math.max(size, 1), 100);
        Sort sort = resolveSort(sortKey);
        PageRequest pageable = PageRequest.of(Math.max(page, 0), clampedSize, sort);

        String trimmedSearch = search == null ? "" : search.trim();
        Page<Dataset> results = trimmedSearch.isEmpty()
                ? datasetRepository.findByUserId(userId, pageable)
                : datasetRepository.findByUserIdAndOriginalFilenameContainingIgnoreCase(
                        userId, trimmedSearch, pageable);

        return results.map(dataset -> DatasetSummaryResponse.from(dataset, List.of()));
    }

    @Transactional(readOnly = true)
    public DatasetSummaryResponse getDataset(UUID datasetId, Long userId, Integer requestedVersion) {
        requireRecoveryReady();
        Dataset dataset = requireOwnedReadyDataset(datasetId, userId);
        DatasetVersion version = resolveReadyVersionEntity(dataset, requestedVersion);
        List<DatasetColumn> columns = datasetColumnRepository
                .findByDatasetIdAndDatasetVersionOrderByPositionAsc(datasetId, version.getVersionNumber());
        return DatasetSummaryResponse.from(dataset, columns, buildReadyVersionSummaries(dataset));
    }

    @Transactional(readOnly = true)
    public List<DatasetVersionSummaryDto> listVersions(UUID datasetId, Long userId) {
        requireRecoveryReady();
        Dataset dataset = requireOwnedReadyDataset(datasetId, userId);
        return buildReadyVersionSummaries(dataset);
    }

    public DatasetSummaryResponse switchActiveVersion(UUID datasetId, Long userId, int targetVersion) {
        requireRecoveryReady();
        Dataset updated = txHelper.switchActiveVersion(datasetId, userId, targetVersion);
        List<DatasetColumn> columns = datasetColumnRepository
                .findByDatasetIdAndDatasetVersionOrderByPositionAsc(datasetId, targetVersion);
        return DatasetSummaryResponse.from(updated, columns, buildReadyVersionSummaries(updated));
    }

    @Transactional(readOnly = true)
    public InternalPreviewResponse getPreview(
            UUID datasetId, Long userId, Integer requestedVersion, int page, int size) {
        requireRecoveryReady();
        Dataset dataset = requireOwnedReadyDataset(datasetId, userId);
        DatasetVersion version = resolveReadyVersionEntity(dataset, requestedVersion);
        String defaultName = StorageService.formatVersionFilename(version.getVersionNumber());
        if (defaultName.equals(version.getStoredName())) {
            return analyticsClient.previewDataset(datasetId, userId, version.getVersionNumber(), page, size);
        }
        return analyticsClient.previewDataset(
                datasetId, userId, version.getVersionNumber(), version.getStoredName(), page, size);
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public DatasetProfileResponse getProfile(UUID datasetId, Long userId, Integer requestedVersion) {
        requireRecoveryReady();
        Dataset dataset = requireOwnedReadyDataset(datasetId, userId);
        int version = resolveReadyVersionEntity(dataset, requestedVersion).getVersionNumber();

        Analysis analysis = analysisRepository
                .findFirstByDatasetIdAndDatasetVersionAndTypeOrderByStartedAtDesc(
                        datasetId, version, AnalysisType.PROFILE)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Profile for dataset version not found."));

        Map<String, Object> result = analysis.getResultJson() != null ? analysis.getResultJson() : Map.of();
        Map<String, Integer> typeSummary = new LinkedHashMap<>();
        Object rawTypeSummary = result.get("typeSummary");
        if (rawTypeSummary instanceof Map<?, ?> rawMap) {
            rawMap.forEach((k, v) -> typeSummary.put(String.valueOf(k), ((Number) v).intValue()));
        }

        List<DatasetProfileResponse.DatasetColumnProfileDto> columns = List.of();
        Object rawCols = result.get("columns");
        if (rawCols instanceof List<?> colList) {
            columns = colList.stream()
                    .filter(Map.class::isInstance)
                    .map(Map.class::cast)
                    .map(m -> new DatasetProfileResponse.DatasetColumnProfileDto(
                            String.valueOf(m.get("name")),
                            ((Number) m.get("position")).intValue(),
                            String.valueOf(m.get("detectedType")),
                            ((Number) m.get("missingCount")).intValue(),
                            ((Number) m.get("uniqueCount")).intValue(),
                            Boolean.TRUE.equals(m.get("isIdLike"))))
                    .toList();
        }

        return new DatasetProfileResponse(
                dataset.getId(),
                version,
                dataset.getOriginalFilename(),
                toInteger(result.get("rowCount"), dataset.getRowCount()),
                toInteger(result.get("columnCount"), dataset.getColumnCount()),
                toInteger(result.get("duplicateCount"), 0),
                result.get("memoryBytes") instanceof Number n ? n.longValue() : 0L,
                result.get("encoding") != null ? String.valueOf(result.get("encoding")) : "utf-8",
                result.get("delimiter") != null ? String.valueOf(result.get("delimiter")) : ",",
                typeSummary,
                columns);
    }

    public InternalCleanResponse cleanDataset(UUID datasetId, Long userId, CleanDatasetRequest request) {
        requireRecoveryReady();
        List<Map<String, Object>> normalizedOps = normalizeCleaningOperations(request.operations());

        // Txn 1: lock dataset row, reserve unique PROCESSING DatasetVersion, release DB lock
        DatasetTransactionHelper.ReservedCleaningVersion reserved = txHelper.reserveCleaningVersion(
                datasetId, userId, request.sourceVersion(), normalizedOps);

        String pythonInstanceId = analyticsClient.getPythonInstanceIdQuietly();
        reconcileDatasetStorageSafely(userId, datasetId, pythonInstanceId);

        UUID operationId = UUID.randomUUID();
        StorageService.OperationLease lease = storageService.createOperationWorkspace(
                userId,
                datasetId,
                operationId,
                reserved.targetVersion(),
                reserved.targetStoredName(),
                pythonInstanceId);

        try {
            InternalCleanResponse response = analyticsClient.cleanDataset(
                    datasetId,
                    userId,
                    reserved.sourceVersion(),
                    reserved.sourceStoredName(),
                    reserved.targetVersion(),
                    reserved.targetStoredName(),
                    operationId,
                    CLEAN_EXECUTION_BUDGET_SECONDS,
                    normalizedOps);

            // Python finished synchronously and closed handles; remove lease workspace cleanly
            storageService.deleteOperationWorkspaceSynchronously(lease);
            txHelper.finalizeCleaningVersion(
                    datasetId, userId, reserved.targetVersion(), response, normalizedOps);
            return response;
        } catch (ApiException ex) {
            boolean uncertainTermination = "ANALYTICS_TIMEOUT".equals(ex.getCode())
                    || "ANALYTICS_UNAVAILABLE".equals(ex.getCode());
            if (uncertainTermination) {
                handleUncertainCleanFailure(
                        userId, datasetId, lease, reserved.targetVersion(), reserved.targetStoredName(), pythonInstanceId);
            } else {
                // Synchronous Python HTTP error: Python already exited
                storageService.deleteOperationWorkspaceSynchronously(lease);
                if (!readyStoredNames(datasetId).contains(reserved.targetStoredName())) {
                    storageService.deleteVersionFileQuietly(userId, datasetId, reserved.targetStoredName());
                }
                txHelper.cleanupFailedCleaningVersionOnHttpError(datasetId, reserved.targetVersion());
            }
            throw ex;
        } catch (RuntimeException ex) {
            handleUncertainCleanFailure(
                    userId, datasetId, lease, reserved.targetVersion(), reserved.targetStoredName(), pythonInstanceId);
            throw ex;
        }
    }

    public InternalEdaResponse runEda(UUID datasetId, Long userId, EdaRequest request) {
        requireRecoveryReady();
        Dataset dataset = requireOwnedReadyDataset(datasetId, userId);
        DatasetVersion version = resolveReadyVersionEntity(dataset, request != null ? request.version() : null);

        String method = (request != null && request.correlationMethod() != null)
                ? request.correlationMethod()
                : "pearson";
        var filters = (request != null && request.filters() != null) ? request.filters() : List.<com.insightflow.dataset.dto.FilterRuleDto>of();

        InternalEdaResponse response = analyticsClient.runEda(
                datasetId, userId, version.getVersionNumber(), version.getStoredName(), method, filters);

        Map<String, Object> paramsMap = new LinkedHashMap<>();
        paramsMap.put("datasetVersion", version.getVersionNumber());
        paramsMap.put("correlationMethod", method);
        paramsMap.put("filters", JSON.convertValue(filters, new TypeReference<List<Map<String, Object>>>() {}));
        Map<String, Object> resultMap = JSON.convertValue(response, new TypeReference<Map<String, Object>>() {});

        txHelper.recordAnalysis(
                datasetId, userId, version.getVersionNumber(), AnalysisType.EDA, paramsMap, resultMap);
        return response;
    }

    public InternalChartResponse generateChart(UUID datasetId, Long userId, ChartRequest request) {
        requireRecoveryReady();
        Dataset dataset = requireOwnedReadyDataset(datasetId, userId);
        DatasetVersion version = resolveReadyVersionEntity(dataset, request.version());

        InternalChartResponse response = analyticsClient.generateChart(
                datasetId, userId, version.getVersionNumber(), version.getStoredName(), request);

        Map<String, Object> paramsMap = JSON.convertValue(request, new TypeReference<Map<String, Object>>() {});
        paramsMap.put("datasetVersion", version.getVersionNumber());
        Map<String, Object> resultMap = JSON.convertValue(response, new TypeReference<Map<String, Object>>() {});

        txHelper.recordAnalysis(
                datasetId, userId, version.getVersionNumber(), AnalysisType.CHART, paramsMap, resultMap);
        return response;
    }

    public InsightsResponse generateInsights(UUID datasetId, Long userId, InsightsRequest request) {
        requireRecoveryReady();
        Dataset dataset = requireOwnedReadyDataset(datasetId, userId);
        DatasetVersion version = resolveReadyVersionEntity(dataset, request != null ? request.version() : null);

        List<FilterRuleDto> filters = (request != null && request.filters() != null)
                ? request.filters()
                : List.of();

        InternalInsightsResponse pythonResponse = analyticsClient.generateInsights(
                datasetId, userId, version.getVersionNumber(), version.getStoredName(), filters);

        Map<String, Object> paramsMap = new LinkedHashMap<>();
        paramsMap.put("datasetVersion", version.getVersionNumber());
        paramsMap.put("filters", JSON.convertValue(filters, new TypeReference<List<Map<String, Object>>>() {}));

        Map<String, Object> resultMap = new LinkedHashMap<>();
        resultMap.put("datasetVersion", version.getVersionNumber());
        resultMap.put("totalRowsBeforeFilter", pythonResponse.totalRowsBeforeFilter());
        resultMap.put("filteredRowCount", pythonResponse.filteredRowCount());
        resultMap.put(
                "excludedIdColumns",
                pythonResponse.excludedIdColumns() != null ? pythonResponse.excludedIdColumns() : List.of());
        resultMap.put(
                "insightCount",
                pythonResponse.insights() != null ? pythonResponse.insights().size() : 0);

        return txHelper.recordInsightsAnalysis(
                datasetId, userId, version.getVersionNumber(), paramsMap, resultMap, filters, pythonResponse);
    }

    @Transactional(readOnly = true)
    public InsightsResponse getInsights(UUID datasetId, Long userId, Integer requestedVersion) {
        requireRecoveryReady();
        Dataset dataset = requireOwnedReadyDataset(datasetId, userId);
        DatasetVersion version = resolveReadyVersionEntity(dataset, requestedVersion);

        Optional<Analysis> latestOpt = analysisRepository
                .findFirstByDatasetIdAndDatasetVersionAndTypeAndStatusOrderByStartedAtDescIdDesc(
                        datasetId, version.getVersionNumber(), AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED);
        if (latestOpt.isEmpty()) {
            return new InsightsResponse(
                    datasetId,
                    version.getVersionNumber(),
                    null,
                    false,
                    null,
                    List.of(),
                    List.of(),
                    List.of());
        }

        Analysis analysis = latestOpt.get();
        List<FilterRuleDto> filters = List.of();
        if (analysis.getParametersJson() != null && analysis.getParametersJson().get("filters") != null) {
            filters = JSON.convertValue(
                    analysis.getParametersJson().get("filters"),
                    new TypeReference<List<FilterRuleDto>>() {});
        }

        List<String> excludedIdColumns = List.of();
        if (analysis.getResultJson() != null && analysis.getResultJson().get("excludedIdColumns") != null) {
            excludedIdColumns = JSON.convertValue(
                    analysis.getResultJson().get("excludedIdColumns"),
                    new TypeReference<List<String>>() {});
        }

        List<Insight> entities = insightRepository.findByAnalysisIdOrderByIdAsc(analysis.getId());
        List<InsightsResponse.InsightItemDto> insightDtos = entities.stream()
                .map(InsightsResponse.InsightItemDto::from)
                .toList();

        return new InsightsResponse(
                datasetId,
                version.getVersionNumber(),
                analysis.getId(),
                true,
                analysis.getFinishedAt(),
                filters,
                excludedIdColumns,
                insightDtos);
    }

    public void deleteDataset(UUID datasetId, Long userId) {
        requireRecoveryReady();
        txHelper.verifyNotProcessingAndLock(datasetId, userId);

        if (storageService.isCloudStorage()) {
            DatasetTransactionHelper.DeletedDatasetRefs refs = txHelper.deleteDatasetRecordWithVersions(datasetId, userId);
            List<String> cleanupFailures = new ArrayList<>();
            try {
                storageService.deleteDatasetVersionFilesStrict(userId, datasetId, refs.versionStoredNames());
            } catch (IOException ex) {
                log.error(
                        "Logical deletion succeeded for dataset {}, but cloud CSV cleanup failed: {}",
                        datasetId,
                        ex.getMessage());
                cleanupFailures.add("dataset versions");
            }
            if (refs.reportIds() != null) {
                for (Long reportId : refs.reportIds()) {
                    try {
                        storageService.deleteReportPdf(userId, reportId);
                    } catch (IOException ex) {
                        log.error(
                                "Logical deletion succeeded for dataset {}, but cloud report PDF {} cleanup failed: {}",
                                datasetId,
                                reportId,
                                ex.getMessage());
                        cleanupFailures.add("report PDF " + reportId);
                    }
                }
            }
            if (!cleanupFailures.isEmpty()) {
                throw new ApiException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "STORAGE_CLEANUP_FAILED",
                        "Dataset record was deleted, but cloud storage cleanup failed ("
                                + String.join(", ", cleanupFailures)
                                + ").");
            }
            return;
        }

        if (storageService.hasActiveOperationLock(userId, datasetId)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DATASET_PROCESSING",
                    "Cannot delete dataset while an analytics operation is active.");
        }

        // Step 1: Reversible quarantine move before MySQL delete
        Optional<Path> quarantined = storageService.quarantineUploadDirectory(userId, datasetId);

        // Step 2: Logical MySQL deletion under PESSIMISTIC_WRITE (collects associated reportIds before cascade)
        List<Long> deletedReportIds;
        try {
            deletedReportIds = txHelper.deleteDatasetRecord(datasetId, userId);
        } catch (RuntimeException ex) {
            storageService.restoreQuarantinedDirectory(userId, datasetId, quarantined);
            throw ex;
        }

        // Step 3: Physical purge (never silently swallow cleanup failures)
        List<String> cleanupFailures = new ArrayList<>();
        if (quarantined.isPresent()) {
            try {
                storageService.purgeQuarantinedDirectory(quarantined.get());
            } catch (IOException ex) {
                log.error(
                        "Logical deletion succeeded for dataset {}, but purge of quarantine {} failed: {}",
                        datasetId,
                        quarantined.get(),
                        ex.getMessage());
                cleanupFailures.add("quarantine directory");
            }
        }
        if (deletedReportIds != null) {
            for (Long reportId : deletedReportIds) {
                try {
                    storageService.deleteReportPdf(userId, reportId);
                } catch (IOException ex) {
                    log.error(
                            "Logical deletion succeeded for dataset {}, but cleanup of report PDF {} failed: {}",
                            datasetId,
                            reportId,
                            ex.getMessage());
                    cleanupFailures.add("report PDF " + reportId);
                }
            }
        }
        if (!cleanupFailures.isEmpty()) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "STORAGE_CLEANUP_FAILED",
                    "Dataset record was deleted, but disk cleanup failed ("
                            + String.join(", ", cleanupFailures)
                            + "); remaining files will be cleaned during recovery.");
        }
    }

    private void handleUncertainCleanFailure(
            Long userId,
            UUID datasetId,
            StorageService.OperationLease lease,
            int targetVersion,
            String targetStoredName,
            String pythonInstanceId) {
        Set<String> readyNames = readyStoredNames(datasetId);
        StorageService.RevocationOutcome outcome = storageService.revokeOperationTombstone(
                userId,
                datasetId,
                lease.opDir(),
                targetStoredName,
                readyNames,
                pythonInstanceId,
                () -> txHelper.markCleaningVersionFailed(datasetId, targetVersion));
        if (outcome == StorageService.RevocationOutcome.LOCK_CONTENDED) {
            // Fail closed on disk; still retire vN in MySQL so it can never be reused
            txHelper.markCleaningVersionFailed(datasetId, targetVersion);
        }
        scheduleDeferredPostTimeoutReconcile(userId, datasetId, lease.opDir(), targetStoredName);
    }

    private void scheduleDeferredPostTimeoutReconcile(
            Long userId, UUID datasetId, Path opDir, String targetStoredName) {
        cleanupExecutor.schedule(() -> {
            try {
                Set<String> readyNames = readyStoredNames(datasetId);
                storageService.revokeOperationTombstone(
                        userId, datasetId, opDir, targetStoredName, readyNames, null, null);
                storageService.collectExpiredTombstones(
                        userId,
                        datasetId,
                        readyOrProcessingStoredNames(datasetId),
                        analyticsClient.getPythonInstanceIdQuietly(),
                        StorageRecoveryService.DEFAULT_TOMBSTONE_RETENTION);
            } catch (Exception ex) {
                log.debug("Deferred reconcile deferred for dataset {}: {}", datasetId, ex.getMessage());
            }
        }, CLEAN_EXECUTION_BUDGET_SECONDS + 15L, TimeUnit.SECONDS);
    }

    private void reconcileDatasetStorageSafely(Long userId, UUID datasetId, String currentPythonInstanceId) {
        Set<String> preserved = readyOrProcessingStoredNames(datasetId);
        storageService.collectExpiredTombstones(
                userId, datasetId, preserved, currentPythonInstanceId, StorageRecoveryService.DEFAULT_TOMBSTONE_RETENTION);
        storageService.reconcileOrphanVersionFiles(userId, datasetId, preserved);
    }

    private Set<String> readyStoredNames(UUID datasetId) {
        return datasetVersionRepository
                .findByDatasetIdAndStatusOrderByVersionNumberAsc(datasetId, DatasetStatus.READY)
                .stream()
                .map(DatasetVersion::getStoredName)
                .collect(Collectors.toSet());
    }

    private Set<String> readyOrProcessingStoredNames(UUID datasetId) {
        Set<String> preserved = new HashSet<>();
        for (DatasetVersion dv : datasetVersionRepository.findByDatasetIdOrderByVersionNumberAsc(datasetId)) {
            if (dv.getStatus() == DatasetStatus.READY || dv.getStatus() == DatasetStatus.PROCESSING) {
                preserved.add(dv.getStoredName());
            }
        }
        return preserved;
    }

    private List<DatasetVersionSummaryDto> buildReadyVersionSummaries(Dataset dataset) {
        return datasetVersionRepository
                .findByDatasetIdAndStatusOrderByVersionNumberAsc(dataset.getId(), DatasetStatus.READY)
                .stream()
                .map(dv -> new DatasetVersionSummaryDto(
                        dv.getVersionNumber(),
                        dv.getParentVersion(),
                        dv.getStatus(),
                        dv.getStoredName(),
                        dv.getSizeBytes(),
                        dv.getRowCount(),
                        dv.getColumnCount(),
                        dv.getOperationsJson() != null ? dv.getOperationsJson() : List.of(),
                        dv.getCreatedAt(),
                        dv.getVersionNumber() == dataset.getCurrentVersion()))
                .toList();
    }

    private List<Map<String, Object>> normalizeCleaningOperations(
            List<CleanDatasetRequest.CleaningOperationDto> ops) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (CleanDatasetRequest.CleaningOperationDto op : ops) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", op.type());
            if (op.subset() != null) {
                item.put("subset", op.subset());
            }
            if (op.columns() != null) {
                item.put("columns", op.columns());
            }
            if (op.thresholdPercent() != null) {
                item.put("thresholdPercent", op.thresholdPercent());
            }
            if (op.column() != null) {
                item.put("column", op.column());
            }
            if (op.strategy() != null) {
                item.put("strategy", op.strategy());
            }
            if (op.constantValue() != null) {
                item.put("constantValue", op.constantValue());
            }
            if (op.targetType() != null) {
                item.put("targetType", op.targetType());
            }
            if (op.dateFormatPreference() != null) {
                item.put("dateFormatPreference", op.dateFormatPreference());
            }
            list.add(item);
        }
        return list;
    }

    @Transactional(readOnly = true)
    public Dataset requireOwnedDataset(UUID datasetId, Long userId) {
        return datasetRepository
                .findByIdAndUserId(datasetId, userId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset not found."));
    }

    public Dataset requireOwnedReadyDataset(UUID datasetId, Long userId) {
        Dataset dataset = requireOwnedDataset(datasetId, userId);
        if (dataset.getStatus() == DatasetStatus.PROCESSING) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DATASET_NOT_READY",
                    "Dataset is currently processing and cannot be accessed yet.");
        }
        if (dataset.getStatus() == DatasetStatus.FAILED) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_CSV",
                    dataset.getErrorMessage() != null ? dataset.getErrorMessage() : "Dataset processing failed.");
        }
        return dataset;
    }

    public DatasetVersion resolveReadyVersionEntity(Dataset dataset, Integer requestedVersion) {
        int version = requestedVersion != null ? requestedVersion : dataset.getCurrentVersion();
        DatasetVersion dv = datasetVersionRepository
                .findByDatasetIdAndVersionNumber(dataset.getId(), version)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset version not found."));
        if (dv.getStatus() != DatasetStatus.READY) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DATASET_NOT_READY",
                    "Requested dataset version is not ready.");
        }
        return dv;
    }

    public void requireRecoveryReady() {
        if (!recoveryService.isReady()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SERVICE_INITIALIZING",
                    "Storage recovery is still completing. Please retry in a moment.");
        }
    }

    private void validateUploadFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CSV", "Uploaded CSV file is empty.");
        }
        String original = file.getOriginalFilename();
        if (original == null || !original.trim().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CSV", "Only .csv files are supported.");
        }
        if (file.getSize() > maxFileSizeBytes) {
            throw new ApiException(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "FILE_TOO_LARGE",
                    "Uploaded file exceeds the " + maxFileSizeMb + " MB limit.");
        }
    }

    private String sanitizeDisplayFilename(String rawFilename) {
        String base = Path.of(rawFilename == null ? "dataset.csv" : rawFilename)
                .getFileName()
                .toString()
                .replaceAll("[\\p{Cntrl}]", "")
                .trim();
        if (base.isEmpty()) {
            return "dataset.csv";
        }
        return base.length() > 255 ? base.substring(0, 255) : base;
    }

    private Sort resolveSort(String sortKey) {
        if ("created_asc".equals(sortKey)) {
            return Sort.by(Sort.Direction.ASC, "createdAt");
        }
        if ("name_asc".equals(sortKey)) {
            return Sort.by(Sort.Direction.ASC, "originalFilename");
        }
        if ("name_desc".equals(sortKey)) {
            return Sort.by(Sort.Direction.DESC, "originalFilename");
        }
        if ("rows_desc".equals(sortKey)) {
            return Sort.by(Sort.Direction.DESC, "rowCount");
        }
        if ("rows_asc".equals(sortKey)) {
            return Sort.by(Sort.Direction.ASC, "rowCount");
        }
        return Sort.by(Sort.Direction.DESC, "createdAt");
    }

    private Integer toInteger(Object raw, Integer fallback) {
        return raw instanceof Number n ? n.intValue() : fallback;
    }
}
