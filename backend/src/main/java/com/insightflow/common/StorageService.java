package com.insightflow.common;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
@ConditionalOnProperty(name = "insightflow.storage.mode", havingValue = "local", matchIfMissing = true)
public class StorageService implements StorageGateway {

    private static final Logger log = LoggerFactory.getLogger(StorageService.class);
    public static final Pattern STORED_VERSION_NAME_PATTERN = Pattern.compile("^v(0|[1-9]\\d*)\\.csv$");
    private static final long PROMOTE_LOCK_TIMEOUT_MS = 2_000L;
    private static final long PROMOTE_LOCK_POLL_MS = 100L;

    private final Path rootRealPath;
    private final Path uploadsDir;
    private final Path trashDir;
    private final Path reportsDir;

    public enum RevocationOutcome {
        CLEANED,
        TOMBSTONED,
        LOCK_CONTENDED
    }

    public record OperationLease(
            UUID operationId,
            Path opDir,
            Path runningLock,
            Path promoteLock,
            Path revokedMarker,
            Path stagingFile,
            Path metaFile) {}

    public StorageService(@Value("${insightflow.storage.root:}") String configuredRoot) {
        Path candidate = resolveConfiguredRoot(configuredRoot);
        try {
            validateNotInsideStaticDirectory(candidate);
            Files.createDirectories(candidate.resolve("uploads"));
            Files.createDirectories(candidate.resolve(".trash"));
            Files.createDirectories(candidate.resolve("reports"));
            this.rootRealPath = candidate.toRealPath();
            this.uploadsDir = this.rootRealPath.resolve("uploads");
            this.trashDir = this.rootRealPath.resolve(".trash");
            this.reportsDir = this.rootRealPath.resolve("reports");
            if (!Files.isWritable(this.rootRealPath) || !Files.isWritable(this.uploadsDir)) {
                throw new IllegalStateException("Storage root is not writable: " + this.rootRealPath);
            }
            log.info("Resolved storage root: {}", this.rootRealPath);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to initialize storage root: " + candidate, ex);
        }
    }

    @Override
    public boolean isCloudStorage() {
        return false;
    }

    @Override
    public void validateAnalyticsStorageRoot(String remoteStorageRoot) {
        if (remoteStorageRoot == null) {
            return;
        }
        Path remoteRoot = Path.of(remoteStorageRoot).toAbsolutePath().normalize();
        if (!this.rootRealPath.equals(remoteRoot)) {
            log.error("Storage root mismatch detected! Backend={}, Analytics={}", this.rootRealPath, remoteRoot);
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "STORAGE_ROOT_MISMATCH",
                    "Backend and analytics services are configured with different STORAGE_ROOT directories.");
        }
    }

    @Override
    public String createSignedVersionReadUrl(Long userId, UUID datasetId, String storedName) {
        return null;
    }

    @Override
    public String createSignedVersionWriteUrl(Long userId, UUID datasetId, String storedName) {
        return null;
    }

    @Override
    public void deleteDatasetVersionFilesStrict(Long userId, UUID datasetId, Set<String> storedNames) {
        // Local mode handles dataset directory cleanup via quarantineUploadDirectory + purgeQuarantinedDirectory.
    }

    @Override
    public byte[] readReportPdf(Long userId, Long reportId) {
        Path filePath;
        try {
            filePath = resolveReportFilePath(userId, reportId);
        } catch (IOException ex) {
            log.error("Failed to resolve PDF storage path for reportId={} userId={}: {}", reportId, userId, ex.getMessage());
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "REPORT_FILE_MISSING",
                    "Report PDF file could not be accessed in storage.");
        }
        if (!Files.isRegularFile(filePath)) {
            log.error("Report PDF unexpectedly missing on disk: reportId={} userId={}", reportId, userId);
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "REPORT_FILE_MISSING",
                    "Report PDF file is unexpectedly missing from storage.");
        }
        try {
            return Files.readAllBytes(filePath);
        } catch (IOException ex) {
            log.error("Failed to read report PDF bytes for reportId={} userId={}: {}", reportId, userId, ex.getMessage());
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "REPORT_FILE_MISSING",
                    "Failed to read report PDF file from storage.");
        }
    }

    public static String formatVersionFilename(int version) {
        if (version < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Version must be non-negative.");
        }
        return "v" + version + ".csv";
    }

    public static void validateStoredVersionName(String storedName) {
        if (storedName == null
                || storedName.contains("/")
                || storedName.contains("\\")
                || storedName.contains("..")
                || !STORED_VERSION_NAME_PATTERN.matcher(storedName).matches()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid stored version filename.");
        }
    }

    private Path resolveConfiguredRoot(String configuredRoot) {
        String trimmed = configuredRoot == null ? "" : configuredRoot.trim();
        if (trimmed.isEmpty() || "./storage".equals(trimmed)) {
            Path cwd = Path.of("").toAbsolutePath().normalize();
            Path dirName = cwd.getFileName();
            if (dirName != null && "backend".equalsIgnoreCase(dirName.toString())) {
                return cwd.getParent().resolve("storage").normalize();
            }
            return cwd.resolve("storage").normalize();
        }
        Path path = Path.of(trimmed);
        if (!path.isAbsolute()) {
            Path cwd = Path.of("").toAbsolutePath().normalize();
            Path dirName = cwd.getFileName();
            Path base = (dirName != null && "backend".equalsIgnoreCase(dirName.toString()))
                    ? cwd.getParent()
                    : cwd;
            path = base.resolve(path);
        }
        return path.toAbsolutePath().normalize();
    }

    private void validateNotInsideStaticDirectory(Path candidate) {
        String normalized = candidate.toAbsolutePath().normalize().toString().toLowerCase();
        if (normalized.contains("frontend\\public")
                || normalized.contains("frontend/public")
                || normalized.contains("resources\\static")
                || normalized.contains("resources/static")) {
            throw new IllegalStateException(
                    "STORAGE_ROOT must not reside inside frontend/public or backend static directories: "
                            + candidate);
        }
    }

    public Path getRootRealPath() {
        return rootRealPath;
    }

    public Path getReportsDir() {
        return reportsDir;
    }

    public Path resolveDatasetDirectory(Long userId, UUID datasetId, boolean createIfMissing) throws IOException {
        if (userId == null || userId <= 0 || datasetId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid storage identifier.");
        }
        Path userDir = uploadsDir.resolve(userId.toString());
        Path datasetDir = userDir.resolve(datasetId.toString());
        if (Files.isSymbolicLink(uploadsDir) || Files.isSymbolicLink(userDir) || Files.isSymbolicLink(datasetDir)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Symbolic links are forbidden in storage.");
        }
        if (createIfMissing) {
            Files.createDirectories(datasetDir);
        } else if (!Files.exists(datasetDir)) {
            return datasetDir;
        }
        Path realDatasetDir = datasetDir.toRealPath();
        if (!realDatasetDir.startsWith(uploadsDir)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid storage path.");
        }
        return realDatasetDir;
    }

    public Path resolveVersionFilePath(Long userId, UUID datasetId, String storedName) throws IOException {
        validateStoredVersionName(storedName);
        Path realDatasetDir = resolveDatasetDirectory(userId, datasetId, false);
        Path targetFile = realDatasetDir.resolve(storedName).normalize();
        if (Files.isSymbolicLink(targetFile)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Symbolic links are forbidden in storage.");
        }
        if (!targetFile.startsWith(uploadsDir)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid storage path.");
        }
        return targetFile;
    }

    public Path writeVersionFile(Long userId, UUID datasetId, int version, MultipartFile file) {
        String storedName = formatVersionFilename(version);
        try {
            Path realDatasetDir = resolveDatasetDirectory(userId, datasetId, true);
            Path targetFile = realDatasetDir.resolve(storedName);
            if (Files.isSymbolicLink(targetFile)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Symbolic links are forbidden in storage.");
            }
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, targetFile, StandardCopyOption.REPLACE_EXISTING);
            }
            return targetFile;
        } catch (IOException ex) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "STORAGE_WRITE_FAILED",
                    "Failed to store uploaded file safely.");
        }
    }

    public void deleteVersionFileQuietly(Long userId, UUID datasetId, String storedName) {
        if (userId == null || datasetId == null || storedName == null) {
            return;
        }
        try {
            Path file = resolveVersionFilePath(userId, datasetId, storedName);
            Files.deleteIfExists(file);
        } catch (Exception ex) {
            log.warn("Best-effort cleanup failed for {} of dataset {}: {}", storedName, datasetId, ex.getMessage());
        }
    }

    public OperationLease createOperationWorkspace(
            Long userId,
            UUID datasetId,
            UUID operationId,
            int targetVersion,
            String targetStoredName,
            String pythonInstanceId) {
        validateStoredVersionName(targetStoredName);
        try {
            Path realDatasetDir = resolveDatasetDirectory(userId, datasetId, true);
            Path opsRoot = realDatasetDir.resolve(".ops");
            Files.createDirectories(opsRoot);
            Path opDir = Files.createDirectory(opsRoot.resolve(operationId.toString()));
            Path runningLock = opDir.resolve("running.lock");
            Path promoteLock = opDir.resolve("promote.lock");
            Path revokedMarker = opDir.resolve("revoked");
            Path stagingFile = opDir.resolve("staging.csv");
            Path metaFile = opDir.resolve("meta.properties");

            Files.write(runningLock, new byte[] {'0'}, StandardOpenOption.CREATE_NEW);
            Files.write(promoteLock, new byte[] {'0'}, StandardOpenOption.CREATE_NEW);
            Properties props = new Properties();
            props.setProperty("version", Integer.toString(targetVersion));
            props.setProperty("storedName", targetStoredName);
            if (pythonInstanceId != null && !pythonInstanceId.isBlank()) {
                props.setProperty("pythonInstanceId", pythonInstanceId);
            }
            try (var out = Files.newOutputStream(metaFile, StandardOpenOption.CREATE_NEW)) {
                props.store(out, "InsightFlow cleaning lease metadata");
            }
            return new OperationLease(operationId, opDir, runningLock, promoteLock, revokedMarker, stagingFile, metaFile);
        } catch (IOException ex) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "STORAGE_WRITE_FAILED",
                    "Failed to initialize cleaning operation workspace.");
        }
    }

    /**
     * Only invoked after a synchronous Python HTTP response (200 or 4xx) guarantees Python exited the operation.
     */
    public void deleteOperationWorkspaceSynchronously(OperationLease lease) {
        if (lease == null || !Files.exists(lease.opDir())) {
            return;
        }
        try {
            deleteRecursively(lease.opDir());
        } catch (IOException ex) {
            log.warn("Deferred cleanup will remove remaining files in {}: {}", lease.opDir(), ex.getMessage());
        }
    }

    /**
     * Cross-process lock-fenced revocation of an operation lease.
     * Retains running.lock continuously when acquired; never destroys files if promote.lock cannot be acquired.
     * Leaves lock files as a lightweight tombstone so delayed Python workers open the exact same file objects.
     */
    public RevocationOutcome revokeOperationTombstone(
            Long userId,
            UUID datasetId,
            Path opDir,
            String failedStoredName,
            Set<String> readyStoredNames,
            String pythonInstanceId,
            Runnable markFailedInDb) {
        if (opDir == null || !Files.isDirectory(opDir)) {
            if (markFailedInDb != null) {
                markFailedInDb.run();
            }
            return RevocationOutcome.CLEANED;
        }
        Path runningLock = opDir.resolve("running.lock");
        Path promoteLock = opDir.resolve("promote.lock");
        Path revokedMarker = opDir.resolve("revoked");
        Path stagingFile = opDir.resolve("staging.csv");

        try (FileChannel runningChannel = openExistingForLock(runningLock)) {
            FileLock runningHeld = tryAcquireSingleByteLock(runningChannel);

            // Whether running.lock is held by Python or acquired here, promote.lock is REQUIRED before any action.
            try (FileChannel promoteChannel = openExistingForLock(promoteLock)) {
                FileLock promoteHeld = acquireLockBounded(promoteChannel, PROMOTE_LOCK_TIMEOUT_MS);
                if (promoteHeld == null) {
                    if (runningHeld != null) {
                        runningHeld.release();
                    }
                    // Fail closed: zero destructive cleanup while promote.lock is contended
                    return RevocationOutcome.LOCK_CONTENDED;
                }
                try {
                    if (markFailedInDb != null) {
                        markFailedInDb.run();
                    }
                    String existingPythonId = readMetaProperty(opDir, "pythonInstanceId").orElse("");
                    if (existingPythonId.isBlank() && pythonInstanceId != null) {
                        existingPythonId = pythonInstanceId;
                    }
                    String content = Instant.now().toEpochMilli() + "|" + existingPythonId;
                    Files.writeString(
                            revokedMarker,
                            content,
                            StandardCharsets.UTF_8,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING);

                    if (failedStoredName != null
                            && !readyStoredNames.contains(failedStoredName)
                            && STORED_VERSION_NAME_PATTERN.matcher(failedStoredName).matches()) {
                        deleteVersionFileQuietly(userId, datasetId, failedStoredName);
                    }
                    if (runningHeld != null) {
                        Files.deleteIfExists(stagingFile);
                    }
                    return RevocationOutcome.TOMBSTONED;
                } finally {
                    promoteHeld.release();
                }
            } finally {
                if (runningHeld != null) {
                    runningHeld.release();
                }
            }
        } catch (IOException ex) {
            log.warn("Could not revoke operation workspace {}: {}", opDir, ex.getMessage());
            return RevocationOutcome.LOCK_CONTENDED;
        }
    }

    public boolean hasActiveOperationLock(Long userId, UUID datasetId) {
        try {
            Path datasetDir = resolveDatasetDirectory(userId, datasetId, false);
            Path opsRoot = datasetDir.resolve(".ops");
            if (!Files.isDirectory(opsRoot)) {
                return false;
            }
            try (Stream<Path> dirs = Files.list(opsRoot)) {
                for (Path opDir : dirs.filter(Files::isDirectory).toList()) {
                    if (isLockHeld(opDir.resolve("running.lock")) || isLockHeld(opDir.resolve("promote.lock"))) {
                        return true;
                    }
                }
            }
            return false;
        } catch (IOException ex) {
            return true;
        }
    }

    public void collectExpiredTombstones(
            Long userId,
            UUID datasetId,
            Set<String> preservedStoredNames,
            String currentPythonInstanceId,
            Duration retentionDuration) {
        try {
            Path datasetDir = resolveDatasetDirectory(userId, datasetId, false);
            Path opsRoot = datasetDir.resolve(".ops");
            if (!Files.isDirectory(opsRoot)) {
                return;
            }
            List<Path> opDirs;
            try (Stream<Path> dirs = Files.list(opsRoot)) {
                opDirs = dirs.filter(Files::isDirectory).toList();
            }
            for (Path opDir : opDirs) {
                Path revokedMarker = opDir.resolve("revoked");
                if (!Files.exists(revokedMarker)) {
                    continue;
                }
                RevocationInfo info = readRevocationInfo(revokedMarker);
                boolean pythonRestarted = currentPythonInstanceId != null
                        && !currentPythonInstanceId.isBlank()
                        && info.pythonInstanceId != null
                        && !info.pythonInstanceId.isBlank()
                        && !currentPythonInstanceId.equals(info.pythonInstanceId);
                boolean expired = Duration.between(info.revokedAt, Instant.now()).compareTo(retentionDuration) >= 0;
                if (!pythonRestarted && !expired) {
                    continue;
                }

                // Probe both locks and clean matching FAILED CSV before closing lock handles; delete lock files ONLY after handles close.
                boolean locksFree = false;
                try (FileChannel rc = openExistingOptional(opDir.resolve("running.lock"));
                        FileChannel pc = openExistingOptional(opDir.resolve("promote.lock"))) {
                    FileLock rLock = rc != null ? tryAcquireSingleByteLock(rc) : null;
                    if (rc != null && rLock == null) {
                        continue;
                    }
                    try {
                        FileLock pLock = pc != null ? tryAcquireSingleByteLock(pc) : null;
                        if (pc != null && pLock == null) {
                            continue;
                        }
                        try {
                            readMetaProperty(opDir, "storedName").ifPresent(failedName -> {
                                if (!preservedStoredNames.contains(failedName)
                                        && STORED_VERSION_NAME_PATTERN.matcher(failedName).matches()) {
                                    deleteVersionFileQuietly(userId, datasetId, failedName);
                                }
                            });
                            Files.deleteIfExists(opDir.resolve("staging.csv"));
                            locksFree = true;
                        } finally {
                            if (pLock != null) {
                                pLock.release();
                            }
                        }
                    } finally {
                        if (rLock != null) {
                            rLock.release();
                        }
                    }
                }
                if (locksFree) {
                    // Fail closed if Windows reports an open handle on any lock file: keep revoked tombstone intact
                    try {
                        deleteRecursively(opDir);
                    } catch (IOException ex) {
                        log.debug("Tombstone {} kept until handles clear: {}", opDir, ex.getMessage());
                    }
                }
            }
            try (Stream<Path> remaining = Files.list(opsRoot)) {
                if (remaining.findAny().isEmpty()) {
                    Files.deleteIfExists(opsRoot);
                }
            } catch (IOException ignored) {
                // Non-empty or handle busy; keep opsRoot
            }
        } catch (IOException ex) {
            log.warn("Tombstone scan skipped for dataset {}: {}", datasetId, ex.getMessage());
        }
    }

    public void reconcileOrphanVersionFiles(Long userId, UUID datasetId, Set<String> preservedStoredNames) {
        if (hasActiveOperationLock(userId, datasetId)) {
            return;
        }
        try {
            Path datasetDir = resolveDatasetDirectory(userId, datasetId, false);
            if (!Files.isDirectory(datasetDir)) {
                return;
            }
            try (Stream<Path> files = Files.list(datasetDir)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    String name = file.getFileName().toString();
                    if (STORED_VERSION_NAME_PATTERN.matcher(name).matches()
                            && !preservedStoredNames.contains(name)) {
                        Files.deleteIfExists(file);
                        log.warn("Removed orphan version file {} in dataset {}", name, datasetId);
                    }
                }
            }
        } catch (IOException ex) {
            log.warn("Orphan version reconciliation skipped for dataset {}: {}", datasetId, ex.getMessage());
        }
    }

    public List<Path> listOperationDirectories(Long userId, UUID datasetId) throws IOException {
        Path datasetDir = resolveDatasetDirectory(userId, datasetId, false);
        Path opsRoot = datasetDir.resolve(".ops");
        if (!Files.isDirectory(opsRoot)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(opsRoot)) {
            return stream.filter(Files::isDirectory).toList();
        }
    }

    public Optional<String> readMetaProperty(Path opDir, String key) {
        Path meta = opDir.resolve("meta.properties");
        if (!Files.isRegularFile(meta)) {
            return Optional.empty();
        }
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(meta)) {
            props.load(in);
            return Optional.ofNullable(props.getProperty(key));
        } catch (IOException ex) {
            return Optional.empty();
        }
    }

    private record RevocationInfo(Instant revokedAt, String pythonInstanceId) {}

    private RevocationInfo readRevocationInfo(Path revokedMarker) {
        try {
            String raw = Files.readString(revokedMarker, StandardCharsets.UTF_8).trim();
            String[] parts = raw.split("\\|", 2);
            Instant ts = Instant.ofEpochMilli(Long.parseLong(parts[0]));
            String pyId = parts.length > 1 ? parts[1].trim() : "";
            return new RevocationInfo(ts, pyId);
        } catch (Exception ex) {
            try {
                return new RevocationInfo(Files.getLastModifiedTime(revokedMarker).toInstant(), "");
            } catch (IOException ioEx) {
                return new RevocationInfo(Instant.now(), "");
            }
        }
    }

    private boolean isLockHeld(Path lockFile) {
        if (!Files.isRegularFile(lockFile)) {
            return false;
        }
        try (FileChannel ch = openExistingForLock(lockFile)) {
            FileLock lock = tryAcquireSingleByteLock(ch);
            if (lock == null) {
                return true;
            }
            lock.release();
            return false;
        } catch (IOException ex) {
            return true;
        }
    }

    private FileChannel openExistingForLock(Path lockFile) throws IOException {
        return FileChannel.open(lockFile, StandardOpenOption.READ, StandardOpenOption.WRITE);
    }

    private FileChannel openExistingOptional(Path lockFile) throws IOException {
        if (!Files.isRegularFile(lockFile)) {
            return null;
        }
        return openExistingForLock(lockFile);
    }

    public FileLock tryAcquireSingleByteLock(FileChannel channel) throws IOException {
        try {
            return channel.tryLock(0L, 1L, false);
        } catch (OverlappingFileLockException ex) {
            return null;
        }
    }

    public FileLock acquireLockBounded(FileChannel channel, long timeoutMs) throws IOException {
        long deadlineNanos = System.nanoTime() + Duration.ofMillis(timeoutMs).toNanos();
        while (true) {
            FileLock lock = tryAcquireSingleByteLock(channel);
            if (lock != null) {
                return lock;
            }
            if (System.nanoTime() >= deadlineNanos) {
                return null;
            }
            try {
                Thread.sleep(PROMOTE_LOCK_POLL_MS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    public void deleteUploadDirectoryQuietly(Long userId, UUID datasetId) {
        if (userId == null || datasetId == null) {
            return;
        }
        Path datasetDir = uploadsDir.resolve(userId.toString()).resolve(datasetId.toString());
        if (!Files.exists(datasetDir)) {
            return;
        }
        try {
            deleteRecursively(datasetDir);
        } catch (IOException ex) {
            log.warn("Best-effort cleanup failed for upload directory {}: {}", datasetDir, ex.getMessage());
        }
    }

    public Optional<Path> quarantineUploadDirectory(Long userId, UUID datasetId) {
        Path sourceDir = uploadsDir.resolve(userId.toString()).resolve(datasetId.toString());
        if (!Files.exists(sourceDir)) {
            return Optional.empty();
        }
        try {
            Path userTrash = trashDir.resolve(userId.toString());
            Files.createDirectories(userTrash);
            Path targetTrash = userTrash.resolve(datasetId + "-" + System.currentTimeMillis());
            Files.move(sourceDir, targetTrash, StandardCopyOption.REPLACE_EXISTING);
            return Optional.of(targetTrash);
        } catch (IOException ex) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "STORAGE_QUARANTINE_FAILED",
                    "Failed to prepare dataset files for deletion.");
        }
    }

    public void restoreQuarantinedDirectory(Long userId, UUID datasetId, Optional<Path> quarantinedPath) {
        if (quarantinedPath.isEmpty() || !Files.exists(quarantinedPath.get())) {
            return;
        }
        Path targetDir = uploadsDir.resolve(userId.toString()).resolve(datasetId.toString());
        try {
            Files.createDirectories(targetDir.getParent());
            Files.move(quarantinedPath.get(), targetDir, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            log.error("Failed to restore quarantined directory {} back to {}", quarantinedPath.get(), targetDir, ex);
        }
    }

    public void purgeQuarantinedDirectory(Path quarantinedDir) throws IOException {
        if (quarantinedDir == null || !Files.exists(quarantinedDir)) {
            return;
        }
        Path realTrash = trashDir.toRealPath();
        Path realTarget = quarantinedDir.toRealPath();
        if (!realTarget.startsWith(realTrash) || realTarget.equals(realTrash)) {
            throw new IOException("Refusing to purge directory outside quarantine: " + quarantinedDir);
        }
        deleteRecursively(realTarget);
    }

    public void deleteDirectory(Path dir) throws IOException {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        deleteRecursively(dir);
    }

    public Path resolveUserReportDirectory(Long userId, boolean createIfMissing) throws IOException {
        if (userId == null || userId <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid report user identifier.");
        }
        Path userDir = reportsDir.resolve(userId.toString());
        if (Files.isSymbolicLink(reportsDir) || Files.isSymbolicLink(userDir)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Symbolic links are forbidden in storage.");
        }
        if (createIfMissing) {
            Files.createDirectories(userDir);
        } else if (!Files.exists(userDir)) {
            return userDir;
        }
        Path realUserDir = userDir.toRealPath();
        if (!realUserDir.startsWith(reportsDir)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid report storage path.");
        }
        return realUserDir;
    }

    public Path resolveReportFilePath(Long userId, Long reportId) throws IOException {
        if (reportId == null || reportId <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid report identifier.");
        }
        Path realUserDir = resolveUserReportDirectory(userId, false);
        Path targetFile = realUserDir.resolve(reportId + ".pdf").normalize();
        if (Files.isSymbolicLink(targetFile)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Symbolic links are forbidden in storage.");
        }
        if (!targetFile.startsWith(reportsDir)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Invalid report storage path.");
        }
        return targetFile;
    }

    public Path writeReportPdfAtomically(Long userId, Long reportId, byte[] pdfBytes) throws IOException {
        if (reportId == null || reportId <= 0 || pdfBytes == null || pdfBytes.length == 0) {
            throw new IOException("Invalid report PDF payload or identifier.");
        }
        Path realUserDir = resolveUserReportDirectory(userId, true);
        Path targetFile = realUserDir.resolve(reportId + ".pdf").normalize();
        if (Files.isSymbolicLink(targetFile) || !targetFile.startsWith(realUserDir)) {
            throw new IOException("Unsafe target path for report PDF: " + targetFile);
        }
        Path tempFile = realUserDir.resolve(reportId + ".pdf.tmp-" + UUID.randomUUID()).normalize();
        if (!tempFile.startsWith(realUserDir)) {
            throw new IOException("Unsafe staging path for report PDF: " + tempFile);
        }
        try {
            Files.write(tempFile, pdfBytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                Files.move(tempFile, targetFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
            }
            return targetFile;
        } finally {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException ignored) {
                // Best-effort temp cleanup; startup recovery sweeps any remainder
            }
        }
    }

    public void deleteReportPdf(Long userId, Long reportId) throws IOException {
        if (userId == null || userId <= 0 || reportId == null || reportId <= 0) {
            return;
        }
        Path file = resolveReportFilePath(userId, reportId);
        Files.deleteIfExists(file);
    }

    public void deleteReportPdfQuietly(Long userId, Long reportId) {
        try {
            deleteReportPdf(userId, reportId);
        } catch (Exception ex) {
            log.warn("Best-effort cleanup failed for report {} of user {}: {}", reportId, userId, ex.getMessage());
        }
    }

    public List<Path> listReportUserDirectories() throws IOException {
        List<Path> result = new ArrayList<>();
        if (!Files.exists(reportsDir)) {
            return result;
        }
        if (Files.isSymbolicLink(reportsDir)) {
            throw new IOException("Reports root directory cannot be a symbolic link.");
        }
        try (Stream<Path> entries = Files.list(reportsDir)) {
            for (Path entry : entries.toList()) {
                if (Files.isSymbolicLink(entry)) {
                    throw new IOException("Symbolic link forbidden inside reports storage: " + entry);
                }
                if (Files.isDirectory(entry)) {
                    Path real = entry.toRealPath();
                    if (!real.startsWith(reportsDir)) {
                        throw new IOException("Report user directory escapes root: " + entry);
                    }
                    result.add(real);
                }
            }
        }
        return result;
    }

    public List<Path> listFilesInReportUserDir(Path userDir) throws IOException {
        if (userDir == null || !Files.exists(userDir)) {
            return List.of();
        }
        if (Files.isSymbolicLink(userDir)) {
            throw new IOException("Symbolic link forbidden for report user directory: " + userDir);
        }
        Path realDir = userDir.toRealPath();
        if (!realDir.startsWith(reportsDir)) {
            throw new IOException("Report user directory outside root: " + userDir);
        }
        try (Stream<Path> entries = Files.list(realDir)) {
            return entries.toList();
        }
    }

    public List<Path> listUploadDatasetDirectories() throws IOException {
        return listTwoLevelDirectories(uploadsDir);
    }

    public List<Path> listQuarantinedDirectories() throws IOException {
        return listTwoLevelDirectories(trashDir);
    }

    private List<Path> listTwoLevelDirectories(Path baseDir) throws IOException {
        List<Path> result = new ArrayList<>();
        if (!Files.exists(baseDir)) {
            return result;
        }
        try (Stream<Path> userDirs = Files.list(baseDir)) {
            for (Path userDir : userDirs.filter(Files::isDirectory).toList()) {
                try (Stream<Path> datasetDirs = Files.list(userDir)) {
                    datasetDirs.filter(Files::isDirectory).forEach(result::add);
                }
            }
        }
        return result;
    }

    private void deleteRecursively(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }
}
