package com.insightflow.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.insightflow.dataset.Dataset;
import com.insightflow.dataset.DatasetRepository;
import com.insightflow.dataset.DatasetStatus;
import com.insightflow.dataset.DatasetVersion;
import com.insightflow.dataset.DatasetVersionRepository;
import com.insightflow.user.User;
import com.insightflow.user.UserRepository;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest
@ActiveProfiles("local-h2")
class StorageRecoveryServicePhase5Test {

    private static Path tempStorageRoot;

    @DynamicPropertySource
    static void registerTempStorage(DynamicPropertyRegistry registry) throws Exception {
        tempStorageRoot = Files.createTempDirectory("insightflow-recovery-phase5");
        registry.add("insightflow.storage.root", () -> tempStorageRoot.toString());
    }

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private DatasetRepository datasetRepository;

    @Autowired
    private DatasetVersionRepository datasetVersionRepository;

    @MockitoSpyBean
    private StorageService storageService;

    @Autowired
    private StorageRecoveryService recoveryService;

    private User owner;

    @BeforeEach
    void setUp() {
        Mockito.reset(storageService);
        userRepository.deleteAll();
        owner = userRepository.save(new User("rec@example.com", "hash", "Recovery User"));
    }

    private Dataset seedReadyV0WithProcessingV1(UUID datasetId, UUID opId, boolean withV1OnDisk) throws Exception {
        Dataset ds = datasetRepository.save(
                new Dataset(datasetId, owner, "sales.csv", "v0.csv", 100L, DatasetStatus.READY));
        DatasetVersion v0 = new DatasetVersion(
                ds, 0, null, DatasetStatus.READY, "v0.csv", 100L, 5, 2, null);
        DatasetVersion v1 = new DatasetVersion(
                ds, 1, 0, DatasetStatus.PROCESSING, "v1.csv", 0L, null, null, null);
        datasetVersionRepository.save(v0);
        datasetVersionRepository.save(v1);

        Path dsDir = storageService.resolveDatasetDirectory(owner.getId(), datasetId, true);
        Files.writeString(dsDir.resolve("v0.csv"), "a,b\n1,2\n", StandardCharsets.UTF_8);
        if (withV1OnDisk) {
            Files.writeString(dsDir.resolve("v1.csv"), "a,b\n1,2\n", StandardCharsets.UTF_8);
        }
        StorageService.OperationLease lease = storageService.createOperationWorkspace(
                owner.getId(), datasetId, opId, 1, "v1.csv", "py-instance-A");
        Files.writeString(lease.stagingFile(), "a,b\n1,2\n", StandardCharsets.UTF_8);
        return ds;
    }

    @Test
    void recoveryPreservesActiveStagingWhileRunningLockHeldAndWritesRevoked() throws Exception {
        UUID datasetId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        seedReadyV0WithProcessingV1(datasetId, opId, true);

        Path dsDir = storageService.resolveDatasetDirectory(owner.getId(), datasetId, false);
        Path opDir = dsDir.resolve(".ops").resolve(opId.toString());
        Path runningLock = opDir.resolve("running.lock");
        Path staging = opDir.resolve("staging.csv");

        // Hold running.lock simulating live Python process across backend restart
        try (FileChannel ch = FileChannel.open(runningLock, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            FileLock runningHeld = storageService.tryAcquireSingleByteLock(ch);
            assertTrue(runningHeld != null);

            recoveryService.runRecoveryWithCutoff(
                    java.time.Instant.now().plusSeconds(1), "py-instance-A", Duration.ofHours(1));

            // v1 retired as FAILED; FAILED v1.csv reconciled under promote.lock; READY v0.csv & active staging preserved!
            DatasetVersion v1After = datasetVersionRepository.findByDatasetIdAndVersionNumber(datasetId, 1).orElseThrow();
            assertEquals(DatasetStatus.FAILED, v1After.getStatus());
            assertTrue(Files.exists(dsDir.resolve("v0.csv")));
            assertFalse(Files.exists(dsDir.resolve("v1.csv")));
            assertTrue(Files.exists(opDir.resolve("revoked")));
            assertTrue(Files.exists(staging), "Active staging.csv must NOT be deleted while running.lock is held");

            runningHeld.release();
        }
    }

    @Test
    void recoveryFailsClosedWhenPromoteLockContendedAndCleansOnNextUnlockedRun() throws Exception {
        UUID datasetId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        seedReadyV0WithProcessingV1(datasetId, opId, false);

        Path dsDir = storageService.resolveDatasetDirectory(owner.getId(), datasetId, false);
        Path opDir = dsDir.resolve(".ops").resolve(opId.toString());
        Path promoteLock = opDir.resolve("promote.lock");
        Path staging = opDir.resolve("staging.csv");

        // External process holds promote.lock > 2s bound -> recovery must perform zero destructive cleanup
        try (FileChannel ch = FileChannel.open(promoteLock, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            FileLock promoteHeld = storageService.tryAcquireSingleByteLock(ch);
            assertTrue(promoteHeld != null);

            recoveryService.runRecoveryWithCutoff(
                    java.time.Instant.now().plusSeconds(1), "py-instance-A", Duration.ofHours(1));

            DatasetVersion v1After = datasetVersionRepository.findByDatasetIdAndVersionNumber(datasetId, 1).orElseThrow();
            assertEquals(DatasetStatus.FAILED, v1After.getStatus());
            assertFalse(Files.exists(opDir.resolve("revoked")));
            assertTrue(Files.exists(staging));

            promoteHeld.release();
        }

        // Next recovery run with Python restarted ("py-instance-B") revokes and cleans tombstone completely
        recoveryService.runRecoveryWithCutoff(
                java.time.Instant.now().plusSeconds(1), "py-instance-B", Duration.ofHours(1));
        assertTrue(Files.exists(dsDir.resolve("v0.csv")));
        assertFalse(Files.exists(opDir), "Expired/new-instance tombstone must be removed cleanly once locks are free");
    }

    @Test
    void recoveryFailureKeepsReadinessFalseFailsStartupAndUnblocksWhenRecoverySucceeds() throws Exception {
        Mockito.doThrow(new IOException("Simulated storage scan failure"))
                .when(storageService)
                .listUploadDatasetDirectories();

        recoveryService.runRecovery();
        assertFalse(recoveryService.isReady(), "isReady() must remain false when recovery fails");

        assertThrows(
                IllegalStateException.class,
                () -> recoveryService.afterSingletonsInstantiated(),
                "Cold startup hook must fail if recovery remains incomplete");
        assertFalse(recoveryService.isReady());

        Mockito.doCallRealMethod().when(storageService).listUploadDatasetDirectories();
        recoveryService.runRecovery();
        assertTrue(recoveryService.isReady(), "isReady() must become true only after recovery genuinely succeeds");
    }

    @Test
    void opsDirectoryListingFailureKeepsRecoveryNotReadyAndPreservesVersionFilesAndState() throws Exception {
        UUID datasetId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        seedReadyV0WithProcessingV1(datasetId, opId, true);

        Path dsDir = storageService.resolveDatasetDirectory(owner.getId(), datasetId, false);
        Path opDir = dsDir.resolve(".ops").resolve(opId.toString());
        Path targetV1 = dsDir.resolve("v1.csv");
        Path staging = opDir.resolve("staging.csv");

        Mockito.doThrow(new IOException("Simulated unreadable .ops directory"))
                .when(storageService)
                .listOperationDirectories(owner.getId(), datasetId);

        recoveryService.runRecoveryWithCutoff(
                java.time.Instant.now().plusSeconds(1), "py-instance-A", Duration.ofHours(1));

        assertFalse(recoveryService.isReady(), "Recovery must remain Not Ready when .ops listing fails");
        assertTrue(Files.exists(dsDir.resolve("v0.csv")), "READY v0.csv must be preserved");
        assertTrue(Files.exists(targetV1), "Target v1.csv must not be deleted on .ops listing failure");
        assertTrue(Files.exists(staging), "Staging file must not be deleted on .ops listing failure");
        assertTrue(Files.isDirectory(opDir), "Operation workspace must not be deleted on .ops listing failure");
        assertFalse(Files.exists(opDir.resolve("revoked")), "No revocation should proceed past failed .ops listing");

        DatasetVersion v1After = datasetVersionRepository.findByDatasetIdAndVersionNumber(datasetId, 1).orElseThrow();
        assertEquals(DatasetStatus.PROCESSING, v1After.getStatus(), "Database version must stay PROCESSING");

        // Verify fail-closed startup behavior when listUploadDatasetDirectories fails or recovery remains incomplete
        Mockito.doThrow(new IOException("Simulated unreadable .ops directory"))
                .when(storageService)
                .listUploadDatasetDirectories();
        assertThrows(
                IllegalStateException.class,
                () -> recoveryService.afterSingletonsInstantiated(),
                "Startup hook must fail closed when recovery does not complete");

        // Restore real methods and verify recovery succeeds cleanly once readable
        Mockito.doCallRealMethod().when(storageService).listOperationDirectories(owner.getId(), datasetId);
        Mockito.doCallRealMethod().when(storageService).listUploadDatasetDirectories();
        recoveryService.runRecovery();
        assertTrue(recoveryService.isReady());
    }
}
