package com.insightflow.common;

import com.insightflow.client.AnalyticsClient;
import com.insightflow.dataset.Dataset;
import com.insightflow.dataset.DatasetRepository;
import com.insightflow.dataset.DatasetStatus;
import com.insightflow.dataset.DatasetVersion;
import com.insightflow.dataset.DatasetVersionRepository;
import com.insightflow.report.ReportOwnershipKey;
import com.insightflow.report.ReportRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Single-backend-instance MVP startup recovery + cross-process lease tombstone reconciliation.
 * Runs synchronously before Tomcat opens HTTP listeners (SmartInitializingSingleton).
 */
@Service
public class StorageRecoveryService implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(StorageRecoveryService.class);
    public static final Duration DEFAULT_TOMBSTONE_RETENTION = Duration.ofHours(1);

    private final Instant instanceStartedAt = Instant.now();
    private final AtomicBoolean recoveryComplete = new AtomicBoolean(false);

    private final DatasetRepository datasetRepository;
    private final DatasetVersionRepository datasetVersionRepository;
    private final ReportRepository reportRepository;
    private final StorageGateway storageService;
    private final TransactionTemplate txTemplate;
    private final ObjectProvider<AnalyticsClient> analyticsClientProvider;

    public StorageRecoveryService(
            DatasetRepository datasetRepository,
            DatasetVersionRepository datasetVersionRepository,
            ReportRepository reportRepository,
            StorageGateway storageService,
            TransactionTemplate txTemplate,
            ObjectProvider<AnalyticsClient> analyticsClientProvider) {
        this.datasetRepository = datasetRepository;
        this.datasetVersionRepository = datasetVersionRepository;
        this.reportRepository = reportRepository;
        this.storageService = storageService;
        this.txTemplate = txTemplate;
        this.analyticsClientProvider = analyticsClientProvider;
    }

    @Override
    public void afterSingletonsInstantiated() {
        runRecovery();
        if (!isReady()) {
            throw new IllegalStateException(
                    "Startup storage recovery failed; refusing to start with incomplete recovery.");
        }
    }

    public boolean isReady() {
        return recoveryComplete.get();
    }

    public Instant getInstanceStartedAt() {
        return instanceStartedAt;
    }

    public void runRecovery() {
        runRecoveryWithCutoff(instanceStartedAt, fetchCurrentPythonInstanceIdQuietly(), DEFAULT_TOMBSTONE_RETENTION);
    }

    public void runRecoveryWithInstanceId(String currentPythonInstanceId, Duration tombstoneRetention) {
        runRecoveryWithCutoff(instanceStartedAt, currentPythonInstanceId, tombstoneRetention);
    }

    public void runRecoveryWithCutoff(
            Instant staleCutoff, String currentPythonInstanceId, Duration tombstoneRetention) {
        recoveryComplete.set(false);
        try {
            if (storageService.isCloudStorage()) {
                cleanupStaleProcessingDatasetsCloud(staleCutoff);
                cleanupStaleProcessingVersionsCloud(staleCutoff);
                recoveryComplete.set(true);
                log.info("Cloud storage startup recovery completed cleanly.");
                return;
            }
            cleanupStaleProcessingDatasets(staleCutoff);
            cleanupStaleProcessingVersions(staleCutoff, currentPythonInstanceId);
            cleanupOrphanedUploadDirectories();
            reconcileExistingDatasetsStorage(currentPythonInstanceId, tombstoneRetention);
            reconcileReportStorageStrict();
            retryPendingQuarantinePurgesStrict();
            recoveryComplete.set(true);
            log.info("Startup storage recovery completed cleanly.");
        } catch (Exception ex) {
            recoveryComplete.set(false);
            log.error("Startup storage recovery failed; protected dataset operations remain blocked.", ex);
        }
    }

    private String fetchCurrentPythonInstanceIdQuietly() {
        AnalyticsClient client = analyticsClientProvider != null ? analyticsClientProvider.getIfAvailable() : null;
        if (client == null) {
            return null;
        }
        try {
            Map<String, Object> health = client.checkHealth();
            Object raw = health != null ? health.get("instanceId") : null;
            return raw != null ? raw.toString() : null;
        } catch (Exception ex) {
            // Analytics service may start after backend; startup recovery stays safe without it
            return null;
        }
    }

    private void cleanupStaleProcessingDatasetsCloud(Instant cutoff) {
        List<Dataset> stale = datasetRepository.findByStatusAndCreatedAtBeforeWithUser(
                DatasetStatus.PROCESSING, cutoff);
        for (Dataset dataset : stale) {
            UUID datasetId = dataset.getId();
            Long userId = dataset.getUser().getId();
            storageService.deleteUploadDirectoryQuietly(userId, datasetId);
            txTemplate.executeWithoutResult(status -> datasetRepository.deleteById(datasetId));
            log.warn("Cleaned up stale cloud PROCESSING dataset {} from previous instance.", datasetId);
        }
    }

    private void cleanupStaleProcessingVersionsCloud(Instant cutoff) {
        List<DatasetVersion> staleVersions = datasetVersionRepository.findByStatusAndCreatedAtBeforeWithDatasetAndUser(
                DatasetStatus.PROCESSING, cutoff);
        for (DatasetVersion stale : staleVersions) {
            if (stale.getVersionNumber() == 0) {
                continue;
            }
            UUID datasetId = stale.getDataset().getId();
            Long userId = stale.getDataset().getUser().getId();
            int versionNum = stale.getVersionNumber();
            String storedName = stale.getStoredName();

            Set<String> readyStoredNames = datasetVersionRepository
                    .findByDatasetIdAndStatusOrderByVersionNumberAsc(datasetId, DatasetStatus.READY)
                    .stream()
                    .map(DatasetVersion::getStoredName)
                    .collect(Collectors.toSet());

            txTemplate.executeWithoutResult(txStatus ->
                    datasetVersionRepository.findByDatasetIdAndVersionNumber(datasetId, versionNum)
                            .ifPresent(dv -> {
                                if (dv.getStatus() == DatasetStatus.PROCESSING) {
                                    dv.setStatus(DatasetStatus.FAILED);
                                    datasetVersionRepository.save(dv);
                                }
                            }));

            if (storedName != null && !readyStoredNames.contains(storedName)) {
                storageService.deleteVersionFileQuietly(userId, datasetId, storedName);
            }
            log.warn("Marked stale cloud PROCESSING version v{} of dataset {} FAILED.", versionNum, datasetId);
        }
    }

    private void cleanupStaleProcessingDatasets(Instant cutoff) {
        List<Dataset> stale = datasetRepository.findByStatusAndCreatedAtBeforeWithUser(
                DatasetStatus.PROCESSING, cutoff);
        for (Dataset dataset : stale) {
            UUID datasetId = dataset.getId();
            Long userId = dataset.getUser().getId();
            if (storageService.hasActiveOperationLock(userId, datasetId)) {
                log.warn("Skipping upload dir removal for PROCESSING dataset {} due to active lock.", datasetId);
                continue;
            }
            storageService.deleteUploadDirectoryQuietly(userId, datasetId);
            txTemplate.executeWithoutResult(status -> datasetRepository.deleteById(datasetId));
            log.warn("Cleaned up stale PROCESSING dataset {} from previous instance.", datasetId);
        }
    }

    private void cleanupStaleProcessingVersions(Instant cutoff, String currentPythonInstanceId) throws IOException {
        List<DatasetVersion> staleVersions = datasetVersionRepository.findByStatusAndCreatedAtBeforeWithDatasetAndUser(
                DatasetStatus.PROCESSING, cutoff);
        for (DatasetVersion stale : staleVersions) {
            if (stale.getVersionNumber() == 0) {
                continue;
            }
            UUID datasetId = stale.getDataset().getId();
            Long userId = stale.getDataset().getUser().getId();
            int versionNum = stale.getVersionNumber();
            String storedName = stale.getStoredName();

            Set<String> readyStoredNames = datasetVersionRepository
                    .findByDatasetIdAndStatusOrderByVersionNumberAsc(datasetId, DatasetStatus.READY)
                    .stream()
                    .map(DatasetVersion::getStoredName)
                    .collect(Collectors.toSet());

            Optional<Path> matchingOpDir = findOpDirForVersion(userId, datasetId, versionNum);
            Runnable markFailed = () -> txTemplate.executeWithoutResult(txStatus ->
                    datasetVersionRepository.findByDatasetIdAndVersionNumber(datasetId, versionNum)
                            .ifPresent(dv -> {
                                if (dv.getStatus() == DatasetStatus.PROCESSING) {
                                    dv.setStatus(DatasetStatus.FAILED);
                                    datasetVersionRepository.save(dv);
                                }
                            }));

            if (matchingOpDir.isPresent()) {
                StorageService.RevocationOutcome outcome = storageService.revokeOperationTombstone(
                        userId,
                        datasetId,
                        matchingOpDir.get(),
                        storedName,
                        readyStoredNames,
                        currentPythonInstanceId,
                        markFailed);
                if (outcome == StorageService.RevocationOutcome.LOCK_CONTENDED) {
                    // Fail closed on filesystem, retain FAILED version so vN cannot be reused
                    markFailed.run();
                    log.warn(
                            "promote.lock contended for stale version v{} of dataset {}; retained FAILED and deferred cleanup.",
                            versionNum,
                            datasetId);
                } else {
                    log.warn("Revoked stale PROCESSING version v{} of dataset {} ({}).", versionNum, datasetId, outcome);
                }
            } else {
                markFailed.run();
                if (!readyStoredNames.contains(storedName) && !storageService.hasActiveOperationLock(userId, datasetId)) {
                    storageService.deleteVersionFileQuietly(userId, datasetId, storedName);
                }
            }
        }
    }

    private Optional<Path> findOpDirForVersion(Long userId, UUID datasetId, int versionNumber) throws IOException {
        for (Path opDir : storageService.listOperationDirectories(userId, datasetId)) {
            Optional<String> ver = storageService.readMetaProperty(opDir, "version");
            if (ver.isPresent() && ver.get().equals(Integer.toString(versionNumber))) {
                return Optional.of(opDir);
            }
        }
        return Optional.empty();
    }

    private void cleanupOrphanedUploadDirectories() throws IOException {
        for (Path dir : storageService.listUploadDatasetDirectories()) {
            String folderName = dir.getFileName().toString();
            UUID datasetId;
            try {
                datasetId = UUID.fromString(folderName);
            } catch (IllegalArgumentException ex) {
                log.warn("Skipping non-UUID directory in uploads: {}", dir);
                continue;
            }
            if (!datasetRepository.existsById(datasetId)) {
                storageService.deleteDirectory(dir);
                log.warn("Removed orphaned upload directory without DB record: {}", dir);
            }
        }
    }

    private void reconcileExistingDatasetsStorage(String currentPythonInstanceId, Duration tombstoneRetention)
            throws IOException {
        for (Path dir : storageService.listUploadDatasetDirectories()) {
            UUID datasetId;
            try {
                datasetId = UUID.fromString(dir.getFileName().toString());
            } catch (IllegalArgumentException ex) {
                continue;
            }
            Optional<Dataset> datasetOpt = datasetRepository.findByIdWithUser(datasetId);
            if (datasetOpt.isEmpty()) {
                continue;
            }
            Dataset dataset = datasetOpt.get();
            Long userId = dataset.getUser().getId();
            List<DatasetVersion> versions = datasetVersionRepository.findByDatasetIdOrderByVersionNumberAsc(datasetId);

            Set<String> preservedNames = new HashSet<>();
            Set<Integer> failedVersionNumbers = new HashSet<>();
            for (DatasetVersion dv : versions) {
                if (dv.getStatus() == DatasetStatus.READY || dv.getStatus() == DatasetStatus.PROCESSING) {
                    preservedNames.add(dv.getStoredName());
                } else if (dv.getStatus() == DatasetStatus.FAILED && dv.getVersionNumber() > 0) {
                    failedVersionNumbers.add(dv.getVersionNumber());
                }
            }
            for (Path opDir : storageService.listOperationDirectories(userId, datasetId)) {
                if (java.nio.file.Files.exists(opDir.resolve("revoked"))) {
                    continue;
                }
                Optional<String> verOpt = storageService.readMetaProperty(opDir, "version");
                if (verOpt.isPresent()) {
                    try {
                        int opVer = Integer.parseInt(verOpt.get().trim());
                        if (failedVersionNumbers.contains(opVer)) {
                            String failedName = storageService.readMetaProperty(opDir, "storedName")
                                    .orElse(StorageService.formatVersionFilename(opVer));
                            storageService.revokeOperationTombstone(
                                    userId, datasetId, opDir, failedName, preservedNames, null, null);
                        }
                    } catch (NumberFormatException ignored) {
                        // Ignore malformed meta version property
                    }
                }
            }
            storageService.collectExpiredTombstones(
                    userId, datasetId, preservedNames, currentPythonInstanceId, tombstoneRetention);
            storageService.reconcileOrphanVersionFiles(userId, datasetId, preservedNames);
        }
    }

    private void reconcileReportStorageStrict() throws IOException {
        Set<ReportOwnershipKey> validOwnershipKeys = new HashSet<>(reportRepository.findAllReportOwnershipKeys());
        for (Path userDir : storageService.listReportUserDirectories()) {
            String dirName = userDir.getFileName().toString();
            Long dirUserId;
            try {
                dirUserId = Long.parseLong(dirName);
            } catch (NumberFormatException ex) {
                log.warn("Skipping non-numeric directory in reports storage: {}", userDir);
                continue;
            }
            for (Path entry : storageService.listFilesInReportUserDir(userDir)) {
                if (Files.isSymbolicLink(entry)) {
                    throw new IOException("Symbolic link forbidden inside report user directory: " + entry);
                }
                if (!Files.isRegularFile(entry)) {
                    continue;
                }
                Path realEntry = entry.toRealPath();
                if (!realEntry.startsWith(userDir)) {
                    throw new IOException("Report entry escapes user directory: " + entry);
                }
                String filename = entry.getFileName().toString();
                if (filename.contains(".pdf.tmp-")) {
                    Files.deleteIfExists(realEntry);
                    log.warn("Removed leftover temporary report file: {}", realEntry);
                    continue;
                }
                if (!filename.endsWith(".pdf")) {
                    Files.deleteIfExists(realEntry);
                    log.warn("Removed unexpected non-PDF file from reports storage: {}", realEntry);
                    continue;
                }
                String idPart = filename.substring(0, filename.length() - 4);
                long reportId;
                try {
                    reportId = Long.parseLong(idPart);
                } catch (NumberFormatException ex) {
                    Files.deleteIfExists(realEntry);
                    log.warn("Removed non-numeric PDF file from reports storage: {}", realEntry);
                    continue;
                }
                if (!validOwnershipKeys.contains(new ReportOwnershipKey(reportId, dirUserId))) {
                    Files.deleteIfExists(realEntry);
                    log.warn(
                            "Removed orphaned or ownership-mismatched report PDF {} under user directory {}.",
                            reportId,
                            dirUserId);
                }
            }
        }
    }

    private void retryPendingQuarantinePurgesStrict() throws IOException {
        for (Path dir : storageService.listQuarantinedDirectories()) {
            String name = dir.getFileName().toString();
            if (name.length() < 36) {
                continue;
            }
            UUID datasetId;
            try {
                datasetId = UUID.fromString(name.substring(0, 36));
            } catch (IllegalArgumentException ex) {
                continue;
            }
            if (!datasetRepository.existsById(datasetId)) {
                try {
                    storageService.purgeQuarantinedDirectory(dir);
                    log.info("Purged leftover quarantined directory: {}", dir);
                } catch (IOException ex) {
                    log.warn("Quarantined directory {} still locked; will retry on next startup: {}", dir, ex.getMessage());
                }
            }
        }
    }

    public void retryPendingQuarantinePurges() {
        try {
            retryPendingQuarantinePurgesStrict();
        } catch (IOException ex) {
            log.warn("Failed to scan quarantine directories during recovery: {}", ex.getMessage());
        }
    }
}
