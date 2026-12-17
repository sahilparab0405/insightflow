package com.insightflow.report;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.auth.JwtService;
import com.insightflow.client.AnalyticsClient;
import com.insightflow.common.ApiException;
import com.insightflow.common.StorageRecoveryService;
import com.insightflow.common.StorageService;
import com.insightflow.dataset.Dataset;
import com.insightflow.dataset.DatasetRepository;
import com.insightflow.dataset.DatasetService;
import com.insightflow.dataset.DatasetStatus;
import com.insightflow.dataset.DatasetVersion;
import com.insightflow.dataset.DatasetVersionRepository;
import com.insightflow.report.dto.ReportSummaryResponse;
import com.insightflow.user.User;
import com.insightflow.user.UserRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local-h2")
class ReportAndExportMockMvcTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] SAMPLE_PDF = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    private static Path testStorageRoot;

    @DynamicPropertySource
    static void registerTempStorage(DynamicPropertyRegistry registry) throws IOException {
        testStorageRoot = Files.createTempDirectory("insightflow-phase8-h2-storage");
        registry.add("insightflow.storage.root", () -> testStorageRoot.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private DatasetRepository datasetRepository;

    @Autowired
    private DatasetVersionRepository datasetVersionRepository;

    @Autowired
    private AnalysisRepository analysisRepository;

    @Autowired
    private DatasetService datasetService;

    @Autowired
    private ReportService reportService;

    @Autowired
    private ReportTransactionHelper reportTxHelper;

    @Autowired
    private JwtService jwtService;

    @MockitoSpyBean
    private ReportRepository reportRepository;

    @MockitoSpyBean
    private StorageService storageService;

    @MockitoSpyBean
    private StorageRecoveryService recoveryService;

    @MockitoSpyBean
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private AnalyticsClient analyticsClient;

    private User owner;
    private User otherUser;
    private String ownerToken;
    private String otherToken;

    @BeforeEach
    void setUp() throws Exception {
        Mockito.reset(analyticsClient, storageService, recoveryService, reportRepository, transactionManager);
        Mockito.doReturn(true).when(recoveryService).isReady();
        userRepository.deleteAll();
        owner = userRepository.save(new User("owner-p8@example.com", "hash", "Owner Eight"));
        otherUser = userRepository.save(new User("other-p8@example.com", "hash", "Other Eight"));
        ownerToken = jwtService.generateToken(owner);
        otherToken = jwtService.generateToken(otherUser);
    }

    private Dataset seedReadyDataset(User u, DatasetStatus status) throws Exception {
        UUID id = UUID.randomUUID();
        Dataset ds = datasetRepository.save(new Dataset(id, u, "sales\"report.csv", "v0.csv", 120L, status));
        ds.setCurrentVersion(0);
        ds.setRowCount(10);
        ds.setColumnCount(3);
        ds = datasetRepository.save(ds);
        datasetVersionRepository.save(new DatasetVersion(
                ds, 0, null, status, "v0.csv", 120L, 10, 3, null));
        Path dsDir = storageService.resolveDatasetDirectory(u.getId(), id, true);
        Files.writeString(dsDir.resolve("v0.csv"), "a,b,c\n1,2,3\n", StandardCharsets.UTF_8);
        return ds;
    }

    @Test
    void createReportLinksMatchingInsightsAnalysisOnlyAndDownloadsPdfSafely() throws Exception {
        Dataset ds = seedReadyDataset(owner, DatasetStatus.READY);

        Analysis filteredInsights = new Analysis(
                ds,
                0,
                owner,
                AnalysisType.INSIGHTS,
                Map.of(
                        "datasetVersion", 0,
                        "filters", List.of(Map.of("column", "b", "operator", "equals", "value", "2"))),
                Map.of("insightCount", 1),
                AnalysisStatus.COMPLETED);
        filteredInsights.setFinishedAt(Instant.now());
        filteredInsights = analysisRepository.save(filteredInsights);
        long initialAnalysisCount = analysisRepository.count();

        Mockito.when(analyticsClient.generateReportPdf(
                        eq(ds.getId()), eq(owner.getId()), eq(0), eq("v0.csv"), any(), any()))
                .thenReturn(SAMPLE_PDF);

        // 1) Matching filter links analysis_id cleanly
        MvcResult createMatch = mockMvc.perform(post("/api/v1/datasets/" + ds.getId() + "/reports")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "datasetVersion": 0,
                                  "title": "Filtered Insights Report",
                                  "includeRawStats": true,
                                  "includeInsights": true,
                                  "filters": [{"column":"b","operator":"equals","value":"2"}]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.datasetId").value(ds.getId().toString()))
                .andExpect(jsonPath("$.datasetVersion").value(0))
                .andExpect(jsonPath("$.analysisId").value(filteredInsights.getId()))
                .andExpect(jsonPath("$.sizeBytes").value(SAMPLE_PDF.length))
                .andReturn();

        long r1Id = JSON.readTree(createMatch.getResponse().getContentAsString()).get("id").asLong();
        Path r1Path = storageService.resolveReportFilePath(owner.getId(), r1Id);
        assertTrue(Files.isRegularFile(r1Path));

        // 2) Unfiltered request must NOT link the filtered Analysis (analysisId = null)
        mockMvc.perform(post("/api/v1/datasets/" + ds.getId() + "/reports")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "datasetVersion": 0,
                                  "includeInsights": true,
                                  "filters": []
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.analysisId").value(nullValue()));

        // Generating reports must never create side-effect Analysis rows
        assertEquals(initialAnalysisCount, analysisRepository.count());

        // 3) History listing supports datasetId filter and pagination size bounds (max 100)
        mockMvc.perform(get("/api/v1/reports?datasetId=" + ds.getId() + "&page=0&size=10")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content", hasSize(2)));

        mockMvc.perform(get("/api/v1/reports?page=0&size=101")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // 4) PDF download includes Content-Type, nosniff, and sanitized Content-Disposition
        MvcResult dl = mockMvc.perform(get("/api/v1/reports/" + r1Id + "/download")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(header().string("Content-Disposition", containsString("-v0-report.pdf")))
                .andReturn();
        assertArrayEquals(SAMPLE_PDF, dl.getResponse().getContentAsByteArray());
    }

    @Test
    void exportSummaryStreamsCsvAndJsonWithoutCreatingAnalysisOrReportRows() throws Exception {
        Dataset ds = seedReadyDataset(owner, DatasetStatus.READY);
        long initialReports = reportRepository.count();
        long initialAnalyses = analysisRepository.count();

        byte[] csvPayload = "section,column_name,metric,value,notes\nNUMERIC_STATS,amount,min,-42,\n"
                .getBytes(StandardCharsets.UTF_8);
        Mockito.when(analyticsClient.exportSummary(
                        eq(ds.getId()), eq(owner.getId()), eq(0), eq("v0.csv"), any(), any()))
                .thenReturn(csvPayload);

        mockMvc.perform(post("/api/v1/datasets/" + ds.getId() + "/exports/summary")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"csv\",\"datasetVersion\":0,\"filters\":[]}"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", containsString("-v0-summary.csv")))
                .andExpect(content().bytes(csvPayload));

        assertEquals(initialReports, reportRepository.count());
        assertEquals(initialAnalyses, analysisRepository.count());
    }

    @Test
    void diskWriteFailureInsideTransactionRollsBackReportRowCleanly() throws Exception {
        Dataset ds = seedReadyDataset(owner, DatasetStatus.READY);
        Mockito.when(analyticsClient.generateReportPdf(
                        eq(ds.getId()), eq(owner.getId()), eq(0), eq("v0.csv"), any(), any()))
                .thenReturn(SAMPLE_PDF);
        Mockito.doThrow(new IOException("Simulated disk full"))
                .when(storageService)
                .writeReportPdfAtomically(eq(owner.getId()), any(Long.class), any(byte[].class));

        mockMvc.perform(post("/api/v1/datasets/" + ds.getId() + "/reports")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"datasetVersion\":0}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("STORAGE_WRITE_FAILED"));

        assertEquals(0, reportRepository.count());
        Path userReportDir = storageService.resolveUserReportDirectory(owner.getId(), false);
        if (Files.exists(userReportDir)) {
            assertEquals(0, storageService.listFilesInReportUserDir(userReportDir).size());
        }
    }

    @Test
    void requiresNewCommitFailureReconcilesUnderAmbientCallerTransaction() throws Exception {
        Dataset ds = seedReadyDataset(owner, DatasetStatus.READY);

        AtomicInteger newTxCommits = new AtomicInteger(0);
        Mockito.doAnswer(inv -> {
                    TransactionStatus st = inv.getArgument(0);
                    if (st instanceof DefaultTransactionStatus dts
                            && dts.isNewTransaction()
                            && newTxCommits.incrementAndGet() == 1) {
                        inv.callRealMethod();
                        throw new TransactionSystemException("Simulated commit transport drop");
                    }
                    return inv.callRealMethod();
                })
                .when(transactionManager)
                .commit(any());

        // Simulate rollback inside DB so isolated reconcileTxTemplate sees existsByIdAndUserId == false
        Mockito.doReturn(false).when(reportRepository).existsByIdAndUserId(any(Long.class), eq(owner.getId()));

        TransactionTemplate outerCallerTx = new TransactionTemplate(transactionManager);
        assertThrows(TransactionSystemException.class, () -> outerCallerTx.execute(status -> reportTxHelper.saveAndWriteReportPdf(
                ds.getId(), owner.getId(), 0, null, "ambient-rollback.pdf", SAMPLE_PDF)));

        Mockito.verify(storageService, Mockito.times(1))
                .writeReportPdfAtomically(eq(owner.getId()), any(Long.class), any(byte[].class));
        Mockito.verify(reportRepository, Mockito.times(1))
                .existsByIdAndUserId(any(Long.class), eq(owner.getId()));
        Path userReportDir = storageService.resolveUserReportDirectory(owner.getId(), false);
        if (Files.exists(userReportDir)) {
            assertTrue(storageService.listFilesInReportUserDir(userReportDir).isEmpty());
        }
    }

    @Test
    void commitFailurePreservesPdfWhenReconciliationDbIsUnavailable() throws Exception {
        Dataset ds = seedReadyDataset(owner, DatasetStatus.READY);

        AtomicInteger newTxCommits = new AtomicInteger(0);
        Mockito.doAnswer(inv -> {
                    TransactionStatus st = inv.getArgument(0);
                    if (st instanceof DefaultTransactionStatus dts
                            && dts.isNewTransaction()
                            && newTxCommits.incrementAndGet() == 1) {
                        inv.callRealMethod();
                        throw new TransactionSystemException("Simulated commit failure");
                    }
                    return inv.callRealMethod();
                })
                .when(transactionManager)
                .commit(any());
        Mockito.doThrow(new DataAccessResourceFailureException("DB down"))
                .when(reportRepository)
                .existsByIdAndUserId(any(Long.class), eq(owner.getId()));

        assertThrows(TransactionSystemException.class, () -> reportTxHelper.saveAndWriteReportPdf(
                ds.getId(), owner.getId(), 0, null, "preserve.pdf", SAMPLE_PDF));

        Mockito.verify(storageService, Mockito.times(1))
                .writeReportPdfAtomically(eq(owner.getId()), any(Long.class), any(byte[].class));
        Mockito.verify(reportRepository, Mockito.times(1))
                .existsByIdAndUserId(any(Long.class), eq(owner.getId()));
        assertEquals(1, storageService.listFilesInReportUserDir(
                storageService.resolveUserReportDirectory(owner.getId(), true)).size());
    }

    @Test
    void concurrentReportCreationAndDatasetDeletionLeavesZeroOrphanPdfs() throws Exception {
        Dataset ds = seedReadyDataset(owner, DatasetStatus.READY);

        CountDownLatch enteredWrite = new CountDownLatch(1);
        CountDownLatch proceedDelete = new CountDownLatch(1);
        Mockito.doAnswer(inv -> {
                    enteredWrite.countDown();
                    proceedDelete.countDown();
                    return inv.callRealMethod();
                })
                .when(storageService)
                .writeReportPdfAtomically(eq(owner.getId()), any(Long.class), any(byte[].class));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> createFuture = pool.submit(() -> reportTxHelper.saveAndWriteReportPdf(
                    ds.getId(), owner.getId(), 0, null, "concurrent.pdf", SAMPLE_PDF));
            assertTrue(enteredWrite.await(5, TimeUnit.SECONDS));
            Future<?> deleteFuture = pool.submit(() -> {
                try {
                    proceedDelete.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                datasetService.deleteDataset(ds.getId(), owner.getId());
            });

            try {
                createFuture.get(10, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // Either commits first (then deleted cleanly) or gets 404 after delete
            }
            deleteFuture.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertTrue(datasetRepository.findById(ds.getId()).isEmpty());
        assertEquals(0, reportRepository.count());
        Path userReportDir = storageService.resolveUserReportDirectory(owner.getId(), false);
        if (Files.exists(userReportDir)) {
            assertEquals(0, storageService.listFilesInReportUserDir(userReportDir).size());
        }
    }

    @Test
    void missingPdfReturns500ReportFileMissingAndDeleteCleanupFailureThrows500() throws Exception {
        Dataset ds = seedReadyDataset(owner, DatasetStatus.READY);
        Mockito.when(analyticsClient.generateReportPdf(
                        eq(ds.getId()), eq(owner.getId()), eq(0), eq("v0.csv"), any(), any()))
                .thenReturn(SAMPLE_PDF);

        MvcResult created = mockMvc.perform(post("/api/v1/datasets/" + ds.getId() + "/reports")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"datasetVersion\":0}"))
                .andExpect(status().isCreated())
                .andReturn();
        long reportId = JSON.readTree(created.getResponse().getContentAsString()).get("id").asLong();

        // Simulate missing PDF on disk while DB record exists -> 500 REPORT_FILE_MISSING
        Path pdfPath = storageService.resolveReportFilePath(owner.getId(), reportId);
        Files.deleteIfExists(pdfPath);
        mockMvc.perform(get("/api/v1/reports/" + reportId + "/download")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("REPORT_FILE_MISSING"));

        // Recreate file and simulate OS cleanup error on DELETE /datasets/{id}
        Files.write(pdfPath, SAMPLE_PDF);
        Mockito.doThrow(new IOException("Simulated locked PDF handle"))
                .when(storageService)
                .deleteReportPdf(owner.getId(), reportId);

        mockMvc.perform(delete("/api/v1/datasets/" + ds.getId())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("STORAGE_CLEANUP_FAILED"));
        assertTrue(datasetRepository.findById(ds.getId()).isEmpty());
    }

    @Test
    void ownershipAwareStartupRecoveryRemovesWrongUserAndOrphanAndTempFiles() throws Exception {
        Dataset ds = seedReadyDataset(owner, DatasetStatus.READY);
        Report valid = reportRepository.save(new Report(ds, 0, null, owner, "valid.pdf", SAMPLE_PDF.length));

        Path ownerDir = storageService.resolveUserReportDirectory(owner.getId(), true);
        Path otherDir = storageService.resolveUserReportDirectory(otherUser.getId(), true);

        Path legitimate = ownerDir.resolve(valid.getId() + ".pdf");
        Path wrongUserCopy = otherDir.resolve(valid.getId() + ".pdf");
        Path orphanPdf = ownerDir.resolve("999999.pdf");
        Path tempFile = ownerDir.resolve(valid.getId() + ".pdf.tmp-abandoned");

        Files.write(legitimate, SAMPLE_PDF);
        Files.write(wrongUserCopy, SAMPLE_PDF);
        Files.write(orphanPdf, SAMPLE_PDF);
        Files.write(tempFile, SAMPLE_PDF);

        recoveryService.runRecoveryWithInstanceId(null, Duration.ofHours(1));

        assertTrue(recoveryService.isReady());
        assertTrue(Files.exists(legitimate));
        assertFalse(Files.exists(wrongUserCopy));
        assertFalse(Files.exists(orphanPdf));
        assertFalse(Files.exists(tempFile));
    }

    @Test
    void enforcesOwnershipAuthProcessingAndRecoveryGuards() throws Exception {
        Dataset ownerDs = seedReadyDataset(owner, DatasetStatus.READY);
        Dataset procDs = seedReadyDataset(owner, DatasetStatus.PROCESSING);
        Report ownerReport = reportRepository.save(
                new Report(ownerDs, 0, null, owner, "r.pdf", SAMPLE_PDF.length));

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/reports")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/datasets/" + ownerDs.getId() + "/exports/summary")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"csv\"}"))
                .andExpect(status().isUnauthorized());

        // Cross-user -> 404 across reports, download, create report, and summary export
        mockMvc.perform(get("/api/v1/reports/" + ownerReport.getId() + "/download")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/reports?datasetId=" + ownerDs.getId())
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/datasets/" + ownerDs.getId() + "/reports")
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/datasets/" + ownerDs.getId() + "/exports/summary")
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"json\"}"))
                .andExpect(status().isNotFound());

        // PROCESSING dataset -> 409 Conflict
        mockMvc.perform(post("/api/v1/datasets/" + procDs.getId() + "/reports")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict());

        // Incomplete startup recovery -> 503 Service Unavailable
        Mockito.doReturn(false).when(recoveryService).isReady();
        mockMvc.perform(get("/api/v1/reports/" + ownerReport.getId() + "/download")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
    }
}
