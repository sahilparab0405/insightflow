package com.insightflow.dataset;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.analysis.Insight;
import com.insightflow.analysis.InsightRepository;
import com.insightflow.analysis.InsightSeverity;
import com.insightflow.client.dto.InternalCleanResponse;
import com.insightflow.client.dto.InternalInsightsResponse;
import com.insightflow.client.dto.InternalProfileResponse;
import com.insightflow.common.ApiException;
import com.insightflow.common.StorageService;
import com.insightflow.dataset.dto.FilterRuleDto;
import com.insightflow.dataset.dto.InsightsResponse;
import com.insightflow.report.ReportRepository;
import com.insightflow.user.User;
import com.insightflow.user.UserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Executes short, well-bounded database transactions for dataset lifecycle changes
 * so no DB connection/lock is ever held while calling Python over HTTP.
 */
@Service
public class DatasetTransactionHelper {

    private final UserRepository userRepository;
    private final DatasetRepository datasetRepository;
    private final DatasetVersionRepository datasetVersionRepository;
    private final DatasetColumnRepository datasetColumnRepository;
    private final AnalysisRepository analysisRepository;
    private final InsightRepository insightRepository;
    private final ReportRepository reportRepository;

    public record ReservedCleaningVersion(
            UUID datasetId,
            int sourceVersion,
            String sourceStoredName,
            int targetVersion,
            String targetStoredName,
            List<Map<String, Object>> operations) {}

    public record DeletedDatasetRefs(Set<String> versionStoredNames, List<Long> reportIds) {}

    public DatasetTransactionHelper(
            UserRepository userRepository,
            DatasetRepository datasetRepository,
            DatasetVersionRepository datasetVersionRepository,
            DatasetColumnRepository datasetColumnRepository,
            AnalysisRepository analysisRepository,
            InsightRepository insightRepository,
            ReportRepository reportRepository) {
        this.userRepository = userRepository;
        this.datasetRepository = datasetRepository;
        this.datasetVersionRepository = datasetVersionRepository;
        this.datasetColumnRepository = datasetColumnRepository;
        this.analysisRepository = analysisRepository;
        this.insightRepository = insightRepository;
        this.reportRepository = reportRepository;
    }

    @Transactional
    public Dataset createProcessingUpload(
            UUID datasetId, Long userId, String safeFilename, long sizeBytes) {
        User owner = userRepository
                .findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "User not found."));

        String v0Name = StorageService.formatVersionFilename(0);
        Dataset dataset = datasetRepository.save(
                new Dataset(datasetId, owner, safeFilename, v0Name, sizeBytes, DatasetStatus.PROCESSING));
        datasetVersionRepository.save(new DatasetVersion(
                dataset, 0, null, DatasetStatus.PROCESSING, v0Name, sizeBytes, null, null, null));
        return dataset;
    }

    @Transactional
    public Dataset finalizeUpload(UUID datasetId, InternalProfileResponse profile) {
        Dataset dataset = datasetRepository
                .findByIdForUpdate(datasetId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset upload record disappeared."));

        dataset.setStatus(DatasetStatus.READY);
        dataset.setCurrentVersion(0);
        dataset.setRowCount(profile.rowCount());
        dataset.setColumnCount(profile.columnCount());
        dataset.setErrorMessage(null);
        datasetRepository.save(dataset);

        DatasetVersion version = datasetVersionRepository
                .findByDatasetIdAndVersionNumber(datasetId, 0)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Missing v0 version record."));
        version.setStatus(DatasetStatus.READY);
        version.setRowCount(profile.rowCount());
        version.setColumnCount(profile.columnCount());
        datasetVersionRepository.save(version);

        saveVersionColumnsAndProfile(dataset, 0, profile);
        return dataset;
    }

    @Transactional
    public ReservedCleaningVersion reserveCleaningVersion(
            UUID datasetId, Long userId, Integer requestedSourceVersion, List<Map<String, Object>> operations) {
        Dataset dataset = datasetRepository
                .findByIdAndUserIdForUpdate(datasetId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset not found."));

        if (dataset.getStatus() == DatasetStatus.PROCESSING) {
            throw new ApiException(
                    HttpStatus.CONFLICT, "DATASET_PROCESSING", "Dataset is currently processing.");
        }
        if (dataset.getStatus() == DatasetStatus.FAILED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CSV", "Cannot clean a failed dataset.");
        }
        if (datasetVersionRepository.existsByDatasetIdAndStatus(datasetId, DatasetStatus.PROCESSING)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DATASET_PROCESSING",
                    "Another cleaning operation is already in progress on this dataset.");
        }

        int sourceVer = requestedSourceVersion != null ? requestedSourceVersion : dataset.getCurrentVersion();
        DatasetVersion sourceDv = datasetVersionRepository
                .findByDatasetIdAndVersionNumber(datasetId, sourceVer)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Requested source dataset version not found."));
        if (sourceDv.getStatus() != DatasetStatus.READY) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DATASET_NOT_READY",
                    "Requested source dataset version is not ready.");
        }

        int nextVersion = datasetVersionRepository.findMaxVersionNumber(datasetId) + 1;
        String targetStoredName = StorageService.formatVersionFilename(nextVersion);

        DatasetVersion reserved = new DatasetVersion(
                dataset,
                nextVersion,
                sourceVer,
                DatasetStatus.PROCESSING,
                targetStoredName,
                0L,
                null,
                null,
                operations);

        try {
            datasetVersionRepository.saveAndFlush(reserved);
        } catch (DataIntegrityViolationException ex) {
            if (isUniqueDatasetVersionViolation(ex)) {
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "DATASET_PROCESSING",
                        "Version allocation conflicted with another request; please retry.");
            }
            throw ex;
        }

        return new ReservedCleaningVersion(
                datasetId,
                sourceVer,
                sourceDv.getStoredName(),
                nextVersion,
                targetStoredName,
                operations);
    }

    @Transactional
    public Dataset finalizeCleaningVersion(
            UUID datasetId,
            Long userId,
            int newVersion,
            InternalCleanResponse cleanResponse,
            List<Map<String, Object>> operations) {
        Dataset dataset = datasetRepository
                .findByIdAndUserIdForUpdate(datasetId, userId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset record disappeared during finalization."));

        DatasetVersion version = datasetVersionRepository
                .findByDatasetIdAndVersionNumber(datasetId, newVersion)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Reserved dataset version disappeared."));

        if (version.getStatus() != DatasetStatus.PROCESSING) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "OPERATION_REVOKED",
                    "Cleaning version is no longer in PROCESSING state and cannot be finalized.");
        }

        version.setStatus(DatasetStatus.READY);
        version.setSizeBytes(cleanResponse.sizeBytes());
        version.setRowCount(cleanResponse.rowsAfter());
        version.setColumnCount(cleanResponse.columnsAfter());
        version.setOperationsJson(operations);
        datasetVersionRepository.save(version);

        dataset.setCurrentVersion(newVersion);
        dataset.setRowCount(cleanResponse.rowsAfter());
        dataset.setColumnCount(cleanResponse.columnsAfter());
        datasetRepository.save(dataset);

        saveVersionColumnsAndProfile(dataset, newVersion, cleanResponse.profile());

        Map<String, Object> cleanParams = new LinkedHashMap<>();
        cleanParams.put("sourceVersion", cleanResponse.sourceVersion());
        cleanParams.put("newVersion", newVersion);
        cleanParams.put("operations", operations);

        Map<String, Object> cleanResult = new LinkedHashMap<>();
        cleanResult.put("sourceVersion", cleanResponse.sourceVersion());
        cleanResult.put("newVersion", newVersion);
        cleanResult.put("rowsBefore", cleanResponse.rowsBefore());
        cleanResult.put("rowsAfter", cleanResponse.rowsAfter());
        cleanResult.put("columnsBefore", cleanResponse.columnsBefore());
        cleanResult.put("columnsAfter", cleanResponse.columnsAfter());
        cleanResult.put("missingCellsBefore", cleanResponse.missingCellsBefore());
        cleanResult.put("missingCellsAfter", cleanResponse.missingCellsAfter());
        cleanResult.put("duplicateRowsBefore", cleanResponse.duplicateRowsBefore());
        cleanResult.put("duplicateRowsAfter", cleanResponse.duplicateRowsAfter());
        cleanResult.put("operationLogs", cleanResponse.operationLogs());
        cleanResult.put("columnChanges", cleanResponse.columnChanges());

        Analysis cleanAnalysis = new Analysis(
                dataset,
                newVersion,
                dataset.getUser(),
                AnalysisType.CLEANING,
                cleanParams,
                cleanResult,
                AnalysisStatus.COMPLETED);
        cleanAnalysis.setFinishedAt(Instant.now());
        analysisRepository.save(cleanAnalysis);

        return dataset;
    }

    @Transactional
    public void cleanupFailedCleaningVersionOnHttpError(UUID datasetId, int versionNumber) {
        datasetVersionRepository
                .findByDatasetIdAndVersionNumber(datasetId, versionNumber)
                .ifPresent(dv -> {
                    if (dv.getStatus() == DatasetStatus.PROCESSING) {
                        datasetVersionRepository.delete(dv);
                        datasetVersionRepository.flush();
                    }
                });
    }

    @Transactional
    public void markCleaningVersionFailed(UUID datasetId, int versionNumber) {
        datasetVersionRepository
                .findByDatasetIdAndVersionNumber(datasetId, versionNumber)
                .ifPresent(dv -> {
                    if (dv.getStatus() == DatasetStatus.PROCESSING) {
                        dv.setStatus(DatasetStatus.FAILED);
                        datasetVersionRepository.save(dv);
                    }
                });
    }

    @Transactional
    public Dataset switchActiveVersion(UUID datasetId, Long userId, int targetVersion) {
        Dataset dataset = datasetRepository
                .findByIdAndUserIdForUpdate(datasetId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset not found."));

        if (dataset.getStatus() == DatasetStatus.PROCESSING
                || datasetVersionRepository.existsByDatasetIdAndStatus(datasetId, DatasetStatus.PROCESSING)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DATASET_PROCESSING",
                    "Cannot switch active version while processing is in progress.");
        }

        DatasetVersion dv = datasetVersionRepository
                .findByDatasetIdAndVersionNumber(datasetId, targetVersion)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset version not found."));

        if (dv.getStatus() != DatasetStatus.READY) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DATASET_NOT_READY",
                    "Requested dataset version is not ready.");
        }

        dataset.setCurrentVersion(targetVersion);
        dataset.setRowCount(dv.getRowCount());
        dataset.setColumnCount(dv.getColumnCount());
        return datasetRepository.save(dataset);
    }

    @Transactional
    public void recordAnalysis(
            UUID datasetId,
            Long userId,
            int datasetVersion,
            AnalysisType type,
            Map<String, Object> parameters,
            Map<String, Object> result) {
        Dataset dataset = datasetRepository
                .findByIdAndUserId(datasetId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset not found."));
        Analysis analysis = new Analysis(
                dataset,
                datasetVersion,
                dataset.getUser(),
                type,
                parameters,
                result,
                AnalysisStatus.COMPLETED);
        analysis.setFinishedAt(Instant.now());
        analysisRepository.save(analysis);
    }

    @Transactional
    public InsightsResponse recordInsightsAnalysis(
            UUID datasetId,
            Long userId,
            int datasetVersion,
            Map<String, Object> parameters,
            Map<String, Object> result,
            List<FilterRuleDto> filters,
            InternalInsightsResponse pythonResponse) {
        Dataset dataset = datasetRepository
                .findByIdAndUserId(datasetId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset not found."));

        Analysis analysis = new Analysis(
                dataset,
                datasetVersion,
                dataset.getUser(),
                AnalysisType.INSIGHTS,
                parameters,
                result,
                AnalysisStatus.COMPLETED);
        analysis.setFinishedAt(Instant.now());
        Analysis savedAnalysis = analysisRepository.saveAndFlush(analysis);

        List<InternalInsightsResponse.InternalInsightItem> items =
                pythonResponse.insights() != null ? pythonResponse.insights() : List.of();
        List<Insight> entities = new ArrayList<>(items.size());
        for (InternalInsightsResponse.InternalInsightItem item : items) {
            entities.add(new Insight(
                    savedAnalysis,
                    dataset,
                    datasetVersion,
                    item.type(),
                    InsightSeverity.valueOf(item.severity()),
                    item.title(),
                    item.description(),
                    item.columns() != null ? item.columns() : List.of(),
                    item.evidence() != null ? item.evidence() : Map.of(),
                    item.suggestion()));
        }
        List<Insight> savedInsights = entities.isEmpty()
                ? List.of()
                : insightRepository.saveAllAndFlush(entities);

        List<InsightsResponse.InsightItemDto> insightDtos = savedInsights.stream()
                .map(InsightsResponse.InsightItemDto::from)
                .toList();
        List<String> excludedIdColumns = pythonResponse.excludedIdColumns() != null
                ? pythonResponse.excludedIdColumns()
                : List.of();

        return new InsightsResponse(
                datasetId,
                datasetVersion,
                savedAnalysis.getId(),
                true,
                savedAnalysis.getFinishedAt(),
                filters != null ? filters : List.of(),
                excludedIdColumns,
                insightDtos);
    }

    @Transactional
    public void cleanupFailedUpload(UUID datasetId) {
        datasetRepository.findById(datasetId).ifPresent(dataset -> {
            datasetRepository.delete(dataset);
            datasetRepository.flush();
        });
    }

    @Transactional
    public void verifyNotProcessingAndLock(UUID datasetId, Long userId) {
        Dataset dataset = datasetRepository
                .findByIdAndUserIdForUpdate(datasetId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset not found."));

        if (dataset.getStatus() == DatasetStatus.PROCESSING
                || datasetVersionRepository.existsByDatasetIdAndStatus(datasetId, DatasetStatus.PROCESSING)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DATASET_PROCESSING",
                    "Cannot delete dataset while processing is in progress.");
        }
    }

    @Transactional
    public List<Long> deleteDatasetRecord(UUID datasetId, Long userId) {
        return deleteDatasetRecordWithVersions(datasetId, userId).reportIds();
    }

    @Transactional
    public DeletedDatasetRefs deleteDatasetRecordWithVersions(UUID datasetId, Long userId) {
        Dataset dataset = datasetRepository
                .findByIdAndUserIdForUpdate(datasetId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset not found."));
        Set<String> storedNames = new HashSet<>(datasetVersionRepository.findStoredNamesByDatasetId(datasetId));
        List<Long> reportIds = reportRepository.findIdsByDatasetId(datasetId);
        datasetRepository.delete(dataset);
        datasetRepository.flush();
        return new DeletedDatasetRefs(storedNames, reportIds);
    }

    static boolean isUniqueDatasetVersionViolation(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof ConstraintViolationException cve) {
                String constraintName = cve.getConstraintName();
                if (constraintName != null && constraintName.toLowerCase(Locale.ROOT).contains("uq_dataset_version")) {
                    return true;
                }
            }
            String msg = cursor.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("uq_dataset_version")
                        || (lower.contains("dataset_id") && lower.contains("version_number"))) {
                    return true;
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private void saveVersionColumnsAndProfile(Dataset dataset, int versionNumber, InternalProfileResponse profile) {
        List<DatasetColumn> columns = new ArrayList<>();
        for (InternalProfileResponse.InternalColumnProfile col : profile.columns()) {
            columns.add(new DatasetColumn(
                    dataset,
                    versionNumber,
                    col.name(),
                    col.position(),
                    ColumnType.valueOf(col.detectedType()),
                    col.missingCount(),
                    col.uniqueCount()));
        }
        datasetColumnRepository.saveAll(columns);

        Map<String, Object> profileResult = new LinkedHashMap<>();
        profileResult.put("datasetVersion", versionNumber);
        profileResult.put("rowCount", profile.rowCount());
        profileResult.put("columnCount", profile.columnCount());
        profileResult.put("duplicateCount", profile.duplicateCount());
        profileResult.put("memoryBytes", profile.memoryBytes());
        profileResult.put("encoding", profile.encoding());
        profileResult.put("delimiter", profile.delimiter());
        profileResult.put("typeSummary", profile.typeSummary());
        profileResult.put(
                "columns",
                profile.columns().stream()
                        .map(c -> Map.<String, Object>of(
                                "name", c.name(),
                                "position", c.position(),
                                "detectedType", c.detectedType(),
                                "missingCount", c.missingCount(),
                                "uniqueCount", c.uniqueCount(),
                                "isIdLike", c.isIdLike()))
                        .toList());

        Analysis profileAnalysis = new Analysis(
                dataset,
                versionNumber,
                dataset.getUser(),
                AnalysisType.PROFILE,
                Map.of("datasetVersion", versionNumber),
                profileResult,
                AnalysisStatus.COMPLETED);
        profileAnalysis.setFinishedAt(Instant.now());
        analysisRepository.save(profileAnalysis);
    }
}
