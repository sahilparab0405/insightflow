package com.insightflow.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.analysis.Insight;
import com.insightflow.analysis.InsightRepository;
import com.insightflow.analysis.InsightSeverity;
import com.insightflow.client.AnalyticsClient;
import com.insightflow.client.dto.InternalChartResponse;
import com.insightflow.client.dto.InternalCleanResponse;
import com.insightflow.client.dto.InternalEdaResponse;
import com.insightflow.client.dto.InternalInsightsResponse;
import com.insightflow.client.dto.InternalPreviewResponse;
import com.insightflow.client.dto.InternalProfileResponse;
import com.insightflow.common.StorageService;
import com.insightflow.dataset.ColumnType;
import com.insightflow.dataset.Dataset;
import com.insightflow.dataset.DatasetColumn;
import com.insightflow.dataset.DatasetColumnRepository;
import com.insightflow.dataset.DatasetRepository;
import com.insightflow.dataset.DatasetStatus;
import com.insightflow.dataset.DatasetVersion;
import com.insightflow.dataset.DatasetVersionRepository;
import com.insightflow.report.Report;
import com.insightflow.report.ReportRepository;
import com.insightflow.user.User;
import com.insightflow.user.UserRepository;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Live MySQL 8.4.9 verification (invoked explicitly via -Dtest=LiveMySqlIT).
 * Validates project-root .env resolution, Flyway V1 migration, Hibernate ddl-auto=validate,
 * JWT auth, ownership 404, and all three MySQL foreign-key cascade behaviors.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class LiveMySqlIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String OWNER_EMAIL = "phase3-mysql-owner@insightflow.local";
    private static final String OTHER_EMAIL = "phase3-mysql-other@insightflow.local";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private DatasetRepository datasetRepository;

    @Autowired
    private DatasetVersionRepository datasetVersionRepository;

    @Autowired
    private DatasetColumnRepository datasetColumnRepository;

    @Autowired
    private AnalysisRepository analysisRepository;

    @Autowired
    private InsightRepository insightRepository;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate txTemplate;

    @Autowired
    private StorageService storageService;

    @MockitoBean
    private AnalyticsClient analyticsClient;

    @AfterEach
    void cleanupTestUsers() {
        txTemplate.executeWithoutResult(status -> {
            userRepository.findByEmailIgnoreCase(OWNER_EMAIL).ifPresent(userRepository::delete);
            userRepository.findByEmailIgnoreCase(OTHER_EMAIL).ifPresent(userRepository::delete);
        });
    }

    @Test
    void verifiesAuthOwnershipAndMysqlForeignKeyCascades() throws Exception {
        cleanupTestUsers();

        // 1) Register two users via real HTTP + BCrypt + MySQL
        MvcResult ownerReg = mockMvc
                .perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Password123!","displayName":"MySQL Owner"}
                                """.formatted(OWNER_EMAIL)))
                .andExpect(status().isCreated())
                .andReturn();

        MvcResult otherReg = mockMvc
                .perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Password123!","displayName":"MySQL Other"}
                                """.formatted(OTHER_EMAIL)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode ownerJson = JSON.readTree(ownerReg.getResponse().getContentAsString());
        JsonNode otherJson = JSON.readTree(otherReg.getResponse().getContentAsString());
        String ownerToken = ownerJson.get("accessToken").asString();
        String otherToken = otherJson.get("accessToken").asString();
        Long ownerId = ownerJson.get("user").get("id").asLong();

        // Verify /auth/me with registration token
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(OWNER_EMAIL));

        // Verify successful POST /api/v1/auth/login against real MySQL 8.4.9 and /auth/me with login token
        MvcResult loginResult = mockMvc
                .perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Password123!"}
                                """.formatted(OWNER_EMAIL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value(OWNER_EMAIL))
                .andReturn();
        String loggedInToken = JSON.readTree(loginResult.getResponse().getContentAsString())
                .get("accessToken")
                .asString();
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(OWNER_EMAIL));

        // 2) Persist Dataset -> Version -> Column -> Analyses (2) -> Insights (2) -> Report in real MySQL
        UUID datasetId = UUID.randomUUID();
        Long[] ids = txTemplate.execute(status -> {
            User owner = userRepository.findById(ownerId).orElseThrow();
            Dataset dataset = datasetRepository.save(
                    new Dataset(datasetId, owner, "mysql-verify.csv", "v0.csv", 2048L, DatasetStatus.READY));
            datasetVersionRepository.save(
                    new DatasetVersion(dataset, 0, null, DatasetStatus.READY, "v0.csv", 2048L, 50, 1, null));
            datasetColumnRepository.save(
                    new DatasetColumn(dataset, 0, "price", 0, ColumnType.NUMERIC, 0, 50));

            Analysis analysis1 = analysisRepository.save(
                    new Analysis(dataset, 0, owner, AnalysisType.INSIGHTS, Map.of("test", true), Map.of("ok", 1), AnalysisStatus.COMPLETED));
            Insight insight1 = insightRepository.save(new Insight(
                    analysis1, dataset, 0, "TEST", InsightSeverity.INFO,
                    "Sample 1", "Desc 1", List.of("price"), Map.of("n", 50), "No action"));
            Report report = reportRepository.save(
                    new Report(dataset, 0, analysis1, owner, "mysql-verify-v0.pdf", 4096L));

            // Second Analysis + Insight kept attached to Dataset to verify Dataset deletion cascade
            Analysis analysis2 = analysisRepository.save(
                    new Analysis(dataset, 0, owner, AnalysisType.EDA, Map.of("test", true), Map.of("mean", 10), AnalysisStatus.COMPLETED));
            Insight insight2 = insightRepository.save(new Insight(
                    analysis2, dataset, 0, "EDA_CHECK", InsightSeverity.INFO,
                    "Sample 2", "Desc 2", List.of("price"), Map.of("n", 50), "No action"));

            return new Long[] {
                analysis1.getId(), insight1.getId(), report.getId(), analysis2.getId(), insight2.getId()
            };
        });
        assertNotNull(ids);
        Long analysis1Id = ids[0];
        Long insight1Id = ids[1];
        Long reportId = ids[2];
        Long analysis2Id = ids[3];
        Long insight2Id = ids[4];

        // 3) Ownership check via HTTP: owner gets 200, other user gets 404
        mockMvc.perform(get("/api/v1/datasets/" + datasetId)
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/datasets/" + datasetId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());

        // 4) Real MySQL cascade check #1: Delete analysis1 -> Report preserved with analysis_id = NULL; insight1 deleted; analysis2/insight2 remain
        txTemplate.executeWithoutResult(status -> {
            entityManager.createNativeQuery("DELETE FROM analyses WHERE id = :id")
                    .setParameter("id", analysis1Id)
                    .executeUpdate();
        });
        Report afterAnalysisDelete = reportRepository.findById(reportId).orElse(null);
        assertNotNull(afterAnalysisDelete);
        assertNull(afterAnalysisDelete.getAnalysis());
        assertTrue(insightRepository.findById(insight1Id).isEmpty());
        assertTrue(analysisRepository.findById(analysis2Id).isPresent());
        assertTrue(insightRepository.findById(insight2Id).isPresent());
        assertEquals(1, insightRepository.findByDatasetIdAndDatasetVersion(datasetId, 0).size());

        // 5) Real MySQL cascade check #2 & #3: Delete Dataset -> cascades to versions, columns, analyses, insights, reports; preserves User
        txTemplate.executeWithoutResult(status -> {
            entityManager.createNativeQuery("DELETE FROM datasets WHERE id = :id")
                    .setParameter("id", datasetId.toString())
                    .executeUpdate();
        });
        assertTrue(userRepository.findById(ownerId).isPresent());
        assertTrue(datasetRepository.findById(datasetId).isEmpty());
        assertTrue(datasetVersionRepository.findByDatasetIdOrderByVersionNumberAsc(datasetId).isEmpty());
        assertTrue(datasetColumnRepository.findByDatasetIdAndDatasetVersionOrderByPositionAsc(datasetId, 0).isEmpty());
        assertTrue(analysisRepository.findById(analysis2Id).isEmpty());
        assertTrue(insightRepository.findById(insight2Id).isEmpty());
        assertTrue(insightRepository.findByDatasetIdAndDatasetVersion(datasetId, 0).isEmpty());
        assertTrue(reportRepository.findById(reportId).isEmpty());

        // 6) Phase 4 end-to-end upload, profile, preview, and delete against real MySQL 8.4.9
        Mockito.when(analyticsClient.profileDataset(any(UUID.class), eq(ownerId), eq(0)))
                .thenAnswer(inv -> new InternalProfileResponse(
                        inv.getArgument(0).toString(),
                        0,
                        2,
                        2,
                        0,
                        128L,
                        "utf-8-sig",
                        ",",
                        Map.of("CATEGORICAL", 1, "NUMERIC", 1, "DATETIME", 0, "BOOLEAN", 0, "TEXT", 0),
                        List.of(
                                new InternalProfileResponse.InternalColumnProfile("city", 0, "CATEGORICAL", 0, 2, false),
                                new InternalProfileResponse.InternalColumnProfile("amount", 1, "NUMERIC", 0, 2, false)),
                        new InternalPreviewResponse(
                                List.of("city", "amount"),
                                List.of(Map.of("city", "Pune", "amount", "500")),
                                0,
                                25,
                                2,
                                1)));

        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "mysql-e2e.csv", "text/csv", "city,amount\nPune,500\nMumbai,900\n".getBytes(StandardCharsets.UTF_8));
        MvcResult uploadRes = mockMvc
                .perform(multipart("/api/v1/datasets")
                        .file(csvFile)
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.currentVersion").value(0))
                .andReturn();
        UUID uploadedId = UUID.fromString(
                JSON.readTree(uploadRes.getResponse().getContentAsString()).get("id").asString());
        Path diskFile = storageService.getRootRealPath()
                .resolve("uploads").resolve(ownerId.toString()).resolve(uploadedId.toString()).resolve("v0.csv");
        assertTrue(Files.exists(diskFile));

        mockMvc.perform(get("/api/v1/datasets/" + uploadedId + "/profile")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rowCount").value(2));

        // 7) Phase 5 end-to-end clean (v1), version switch, EDA, Chart, and full MySQL cascade delete
        Mockito.when(analyticsClient.getPythonInstanceIdQuietly()).thenReturn("mysql-it-py-1");
        InternalProfileResponse v1Profile = new InternalProfileResponse(
                uploadedId.toString(),
                1,
                1,
                2,
                0,
                96L,
                "utf-8",
                ",",
                Map.of("CATEGORICAL", 1, "NUMERIC", 1, "DATETIME", 0, "BOOLEAN", 0, "TEXT", 0),
                List.of(
                        new InternalProfileResponse.InternalColumnProfile("city", 0, "CATEGORICAL", 0, 1, false),
                        new InternalProfileResponse.InternalColumnProfile("amount", 1, "NUMERIC", 0, 1, false)),
                new InternalPreviewResponse(List.of("city", "amount"), List.of(), 0, 25, 1, 1));
        Mockito.when(analyticsClient.cleanDataset(
                        eq(uploadedId), eq(ownerId), eq(0), eq("v0.csv"), eq(1), eq("v1.csv"), any(UUID.class), anyInt(), anyList()))
                .thenReturn(new InternalCleanResponse(
                        uploadedId.toString(), 0, 1, "v1.csv", 64L, 2, 1, 2, 2, 0, 0, 0, 0,
                        List.of(new InternalCleanResponse.OperationLog("drop_rows_missing_threshold", 1, 0, 0, "Dropped 1 row.")),
                        List.of(),
                        List.of(Map.of("type", "drop_rows_missing_threshold", "thresholdPercent", 50.0)),
                        v1Profile));

        mockMvc.perform(post("/api/v1/datasets/" + uploadedId + "/clean")
                        .header("Authorization", "Bearer " + loggedInToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceVersion\":0,\"operations\":[{\"type\":\"drop_rows_missing_threshold\",\"thresholdPercent\":50}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.newVersion").value(1));

        assertEquals(2, datasetVersionRepository.findByDatasetIdOrderByVersionNumberAsc(uploadedId).size());

        Mockito.when(analyticsClient.runEda(eq(uploadedId), eq(ownerId), eq(1), eq("v1.csv"), eq("pearson"), anyList()))
                .thenReturn(new InternalEdaResponse(
                        uploadedId.toString(), 1, 1, 1, 2, 0, List.of(), List.of(), List.of(), List.of(),
                        new InternalEdaResponse.CorrelationMatrix("pearson", List.of(), List.of(), false, List.of())));
        mockMvc.perform(post("/api/v1/datasets/" + uploadedId + "/eda")
                        .header("Authorization", "Bearer " + loggedInToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"correlationMethod\":\"pearson\",\"filters\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(1));

        Mockito.when(analyticsClient.generateChart(eq(uploadedId), eq(ownerId), eq(1), eq("v1.csv"), any()))
                .thenReturn(new InternalChartResponse(
                        uploadedId.toString(), 1, "bar", "city", "amount", "sum",
                        1, 1, 0, null, null, 1, false, null, List.of(Map.of("label", "Pune", "value", 500.0)), List.of()));
        mockMvc.perform(post("/api/v1/datasets/" + uploadedId + "/charts")
                        .header("Authorization", "Bearer " + loggedInToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chartType\":\"bar\",\"xColumn\":\"city\",\"yColumn\":\"amount\",\"aggregation\":\"sum\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(1));

        mockMvc.perform(patch("/api/v1/datasets/" + uploadedId + "/active-version")
                        .header("Authorization", "Bearer " + loggedInToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentVersion").value(0));

        assertTrue(analysisRepository.findFirstByDatasetIdAndDatasetVersionAndTypeOrderByStartedAtDesc(
                uploadedId, 1, AnalysisType.CLEANING).isPresent());
        assertTrue(analysisRepository.findFirstByDatasetIdAndDatasetVersionAndTypeOrderByStartedAtDesc(
                uploadedId, 1, AnalysisType.EDA).isPresent());
        assertTrue(analysisRepository.findFirstByDatasetIdAndDatasetVersionAndTypeOrderByStartedAtDesc(
                uploadedId, 1, AnalysisType.CHART).isPresent());

        Mockito.when(analyticsClient.generateInsights(eq(uploadedId), eq(ownerId), eq(1), eq("v1.csv"), anyList()))
                .thenReturn(new InternalInsightsResponse(
                        uploadedId.toString(),
                        1,
                        1,
                        1,
                        List.of("id"),
                        List.of(new InternalInsightsResponse.InternalInsightItem(
                                "LOW_VARIANCE",
                                "INFO",
                                "Column 'city' has almost no variation",
                                "Only one unique city value exists in v1.",
                                List.of("city"),
                                Map.of("uniqueCount", 1, "std", 0.0),
                                "Review whether constant column 'city' should be kept."))));

        mockMvc.perform(post("/api/v1/datasets/" + uploadedId + "/insights")
                        .header("Authorization", "Bearer " + loggedInToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"filters\":[{\"column\":\"city\",\"operator\":\"equals\",\"value\":\"Pune\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated").value(true))
                .andExpect(jsonPath("$.datasetVersion").value(1))
                .andExpect(jsonPath("$.excludedIdColumns[0]").value("id"))
                .andExpect(jsonPath("$.insights[0].columns[0]").value("city"))
                .andExpect(jsonPath("$.insights[0].evidence.uniqueCount").value(1));

        mockMvc.perform(get("/api/v1/datasets/" + uploadedId + "/insights?version=1")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated").value(true))
                .andExpect(jsonPath("$.filters[0].column").value("city"))
                .andExpect(jsonPath("$.insights[0].type").value("LOW_VARIANCE"));

        Analysis insightAnalysis = analysisRepository
                .findFirstByDatasetIdAndDatasetVersionAndTypeAndStatusOrderByStartedAtDescIdDesc(
                        uploadedId, 1, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED)
                .orElseThrow();
        assertEquals(1, insightRepository.findByAnalysisIdOrderByIdAsc(insightAnalysis.getId()).size());

        // Phase 7: active version is v0 (2 rows, no INSIGHTS on v0) -> totalInsights = 0
        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalDatasets").value(1))
                .andExpect(jsonPath("$.totalRecords").value(2))
                .andExpect(jsonPath("$.totalInsights").value(0));

        // Switch active version to v1 (1 row, 1 LOW_VARIANCE insight) -> summary switches cleanly
        mockMvc.perform(patch("/api/v1/datasets/" + uploadedId + "/active-version")
                        .header("Authorization", "Bearer " + loggedInToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalDatasets").value(1))
                .andExpect(jsonPath("$.totalRecords").value(1))
                .andExpect(jsonPath("$.totalInsights").value(1))
                .andExpect(jsonPath("$.insightSeverityBreakdown.info").value(1))
                .andExpect(jsonPath("$.recentInsights[0].columns[0]").value("city"))
                .andExpect(jsonPath("$.recentInsights[0].datasetFilename").value("mysql-e2e.csv"));

        mockMvc.perform(get("/api/v1/analyses?datasetId=" + uploadedId + "&type=INSIGHTS&status=COMPLETED&page=0&size=5")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].datasetFilename").value("mysql-e2e.csv"));

        // Phase 8: Live MySQL PDF reports (matching/mismatched analysis_id), summary export, ON DELETE SET NULL, and cascade delete
        byte[] samplePdf = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
        Mockito.when(analyticsClient.generateReportPdf(
                        eq(uploadedId), eq(ownerId), eq(1), eq("v1.csv"), any(), any()))
                .thenReturn(samplePdf);
        Mockito.when(analyticsClient.exportSummary(
                        eq(uploadedId), eq(ownerId), eq(1), eq("v1.csv"), any(), any()))
                .thenReturn("section,column_name,metric,value,notes\nNUMERIC_STATS,amount,min,-42,\n"
                        .getBytes(StandardCharsets.UTF_8));

        MvcResult rMatchRes = mockMvc.perform(post("/api/v1/datasets/" + uploadedId + "/reports")
                        .header("Authorization", "Bearer " + loggedInToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"datasetVersion\":1,\"filters\":[{\"column\":\"city\",\"operator\":\"equals\",\"value\":\"Pune\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.analysisId").value(insightAnalysis.getId()))
                .andReturn();
        long reportMatchId = JSON.readTree(rMatchRes.getResponse().getContentAsString()).get("id").asLong();

        MvcResult rMismatchRes = mockMvc.perform(post("/api/v1/datasets/" + uploadedId + "/reports")
                        .header("Authorization", "Bearer " + loggedInToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"datasetVersion\":1,\"filters\":[]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.analysisId").doesNotExist())
                .andReturn();
        long reportMismatchId = JSON.readTree(rMismatchRes.getResponse().getContentAsString()).get("id").asLong();

        Path rMatchPath = storageService.resolveReportFilePath(ownerId, reportMatchId);
        Path rMismatchPath = storageService.resolveReportFilePath(ownerId, reportMismatchId);
        assertTrue(Files.isRegularFile(rMatchPath));
        assertTrue(Files.isRegularFile(rMismatchPath));

        mockMvc.perform(get("/api/v1/reports?datasetId=" + uploadedId + "&page=0&size=10")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        mockMvc.perform(get("/api/v1/reports/" + reportMatchId + "/download")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        mockMvc.perform(post("/api/v1/datasets/" + uploadedId + "/exports/summary")
                        .header("Authorization", "Bearer " + loggedInToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"csv\",\"datasetVersion\":1,\"filters\":[]}"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        // Verify MySQL ON DELETE SET NULL on reports.analysis_id preserves report and keeps PDF downloadable
        analysisRepository.deleteById(insightAnalysis.getId());
        analysisRepository.flush();
        Report preservedReport = reportRepository.findByIdAndUserId(reportMatchId, ownerId).orElseThrow();
        assertNull(preservedReport.getAnalysis());
        mockMvc.perform(get("/api/v1/reports/" + reportMatchId + "/download")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalReports").value(2));

        mockMvc.perform(delete("/api/v1/datasets/" + uploadedId)
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header("Authorization", "Bearer " + loggedInToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalDatasets").value(0))
                .andExpect(jsonPath("$.totalRecords").value(0))
                .andExpect(jsonPath("$.totalAnalyses").value(0))
                .andExpect(jsonPath("$.totalInsights").value(0))
                .andExpect(jsonPath("$.totalReports").value(0));

        assertTrue(reportRepository.findById(reportMatchId).isEmpty());
        assertTrue(reportRepository.findById(reportMismatchId).isEmpty());
        assertFalse(Files.exists(rMatchPath));
        assertFalse(Files.exists(rMismatchPath));
        assertEquals(0, insightRepository.findByAnalysisIdOrderByIdAsc(insightAnalysis.getId()).size());
        assertFalse(Files.exists(diskFile));
        assertTrue(datasetRepository.findById(uploadedId).isEmpty());
        assertTrue(datasetVersionRepository.findByDatasetIdOrderByVersionNumberAsc(uploadedId).isEmpty());
    }
}
