package com.insightflow.common;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.multipart.MultipartFile;

/**
 * Storage abstraction supporting both local filesystem STORAGE_ROOT (dev/tests)
 * and private Supabase Storage buckets with short-lived signed URLs (cloud).
 */
public interface StorageGateway {

    boolean isCloudStorage();

    void validateAnalyticsStorageRoot(String remoteStorageRoot);

    Path writeVersionFile(Long userId, UUID datasetId, int version, MultipartFile file);

    String createSignedVersionReadUrl(Long userId, UUID datasetId, String storedName);

    String createSignedVersionWriteUrl(Long userId, UUID datasetId, String storedName);

    void deleteVersionFileQuietly(Long userId, UUID datasetId, String storedName);

    void deleteUploadDirectoryQuietly(Long userId, UUID datasetId);

    boolean hasActiveOperationLock(Long userId, UUID datasetId);

    StorageService.OperationLease createOperationWorkspace(
            Long userId,
            UUID datasetId,
            UUID operationId,
            int targetVersion,
            String targetStoredName,
            String pythonInstanceId);

    void deleteOperationWorkspaceSynchronously(StorageService.OperationLease lease);

    StorageService.RevocationOutcome revokeOperationTombstone(
            Long userId,
            UUID datasetId,
            Path opDir,
            String failedStoredName,
            Set<String> readyStoredNames,
            String pythonInstanceId,
            Runnable markFailedInDb);

    void collectExpiredTombstones(
            Long userId,
            UUID datasetId,
            Set<String> preservedStoredNames,
            String currentPythonInstanceId,
            Duration retentionDuration);

    void reconcileOrphanVersionFiles(Long userId, UUID datasetId, Set<String> preservedStoredNames);

    Optional<Path> quarantineUploadDirectory(Long userId, UUID datasetId);

    void restoreQuarantinedDirectory(Long userId, UUID datasetId, Optional<Path> quarantinedPath);

    void purgeQuarantinedDirectory(Path quarantinedDir) throws IOException;

    void deleteDatasetVersionFilesStrict(Long userId, UUID datasetId, Set<String> storedNames) throws IOException;

    Path writeReportPdfAtomically(Long userId, Long reportId, byte[] pdfBytes) throws IOException;

    byte[] readReportPdf(Long userId, Long reportId);

    void deleteReportPdf(Long userId, Long reportId) throws IOException;

    void deleteReportPdfQuietly(Long userId, Long reportId);

    default List<Path> listOperationDirectories(Long userId, UUID datasetId) throws IOException {
        return List.of();
    }

    default Optional<String> readMetaProperty(Path opDir, String key) {
        return Optional.empty();
    }

    default List<Path> listUploadDatasetDirectories() throws IOException {
        return List.of();
    }

    default void deleteDirectory(Path dir) throws IOException {}

    default List<Path> listReportUserDirectories() throws IOException {
        return List.of();
    }

    default List<Path> listFilesInReportUserDir(Path userDir) throws IOException {
        return List.of();
    }

    default List<Path> listQuarantinedDirectories() throws IOException {
        return List.of();
    }
}
