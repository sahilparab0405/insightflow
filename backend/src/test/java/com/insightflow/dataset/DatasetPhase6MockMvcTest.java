package com.insightflow.dataset;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.isA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.analysis.InsightRepository;
import com.insightflow.auth.JwtService;
import com.insightflow.client.AnalyticsClient;
import com.insightflow.client.dto.InternalInsightsResponse;
import com.insightflow.common.StorageRecoveryService;
import com.insightflow.common.StorageService;
import com.insightflow.user.User;
import com.insightflow.user.UserRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local-h2")
class DatasetPhase6MockMvcTest {

    private static Path testStorageRoot;

    @DynamicPropertySource
    static void registerTempStorage(DynamicPropertyRegistry registry) throws IOException {
        testStorageRoot = Files.createTempDirectory("insightflow-phase6-h2-storage");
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
    private InsightRepository insightRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private StorageService storageService;

    @MockitoSpyBean
    private StorageRecoveryService recoveryService;

    @MockitoBean
    private AnalyticsClient analyticsClient;

    private User owner;
    private User other;
    private String ownerToken;
    private String otherToken;
    private UUID datasetId;

    @BeforeEach
    void setup() throws Exception {
        userRepository.deleteAll();
        Mockito.reset(analyticsClient, recoveryService);
        Mockito.doReturn(true).when(recoveryService).isReady();

        owner = userRepository.save(new User("p6owner@example.com", "hash", "Owner"));
        other = userRepository.save(new User("p6other@example.com", "hash", "Other"));
        ownerToken = jwtService.generateToken(owner);
        otherToken = jwtService.generateToken(other);

        datasetId = UUID.randomUUID();
        Dataset ds = datasetRepository.save(
                new Dataset(datasetId, owner, "sales.csv", "v0.csv", 128L, DatasetStatus.READY));
        ds.setCurrentVersion(0);
        ds.setRowCount(10);
        ds.setColumnCount(3);
        datasetRepository.save(ds);

        datasetVersionRepository.save(
                new DatasetVersion(ds, 0, null, DatasetStatus.READY, "v0.csv", 128L, 10, 3, null));
        datasetVersionRepository.save(
                new DatasetVersion(ds, 1, 0, DatasetStatus.READY, "v1.csv", 120L, 9, 3, List.of()));

        Path dsDir = storageService.resolveDatasetDirectory(owner.getId(), datasetId, true);
        Files.writeString(dsDir.resolve("v0.csv"), "order_id,region,revenue\n1,North,100\n", StandardCharsets.UTF_8);
        Files.writeString(dsDir.resolve("v1.csv"), "order_id,region,revenue\n1,North,100\n", StandardCharsets.UTF_8);
    }

    @Test
    void postAndGetInsightsReturnTypedFieldsAndTimestamp() throws Exception {
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/insights")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated").value(false))
                .andExpect(jsonPath("$.analysisId").doesNotExist())
                .andExpect(jsonPath("$.insights", hasSize(0)));

        InternalInsightsResponse pyRes = new InternalInsightsResponse(
                datasetId.toString(),
                0,
                10,
                10,
                List.of("order_id"),
                List.of(new InternalInsightsResponse.InternalInsightItem(
                        "MISSING_DATA",
                        "CRITICAL",
                        "Column 'revenue' has 40.0% missing values",
                        "4 out of 10 rows in 'revenue' are empty.",
                        List.of("revenue"),
                        Map.of("missingCount", 4, "totalRows", 10, "missingPercent", 40.0),
                        "Consider filling missing values in 'revenue'.")));

        Mockito.when(analyticsClient.generateInsights(eq(datasetId), eq(owner.getId()), eq(0), eq("v0.csv"), anyList()))
                .thenReturn(pyRes);

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/insights")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"filters\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated").value(true))
                .andExpect(jsonPath("$.analysisId").isNumber())
                .andExpect(jsonPath("$.generatedAt").isNotEmpty())
                .andExpect(jsonPath("$.excludedIdColumns[0]").value("order_id"))
                .andExpect(jsonPath("$.insights", hasSize(1)))
                .andExpect(jsonPath("$.insights[0].severity").value("CRITICAL"))
                .andExpect(jsonPath("$.insights[0].columns", isA(List.class)))
                .andExpect(jsonPath("$.insights[0].columns[0]").value("revenue"))
                .andExpect(jsonPath("$.insights[0].evidence", isA(Map.class)))
                .andExpect(jsonPath("$.insights[0].evidence.missingPercent").value(40.0));

        Analysis saved = analysisRepository
                .findFirstByDatasetIdAndDatasetVersionAndTypeAndStatusOrderByStartedAtDescIdDesc(
                        datasetId, 0, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED)
                .orElseThrow();
        assertNotNull(saved.getFinishedAt());

        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/insights?version=0")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated").value(true))
                .andExpect(jsonPath("$.analysisId").value(saved.getId()))
                .andExpect(jsonPath("$.generatedAt").value(saved.getFinishedAt().toString()))
                .andExpect(jsonPath("$.excludedIdColumns[0]").value("order_id"))
                .andExpect(jsonPath("$.insights[0].columns[0]").value("revenue"))
                .andExpect(jsonPath("$.insights[0].evidence.missingCount").value(4));
    }

    @Test
    void zeroInsightRunPersistsAndRerunRetrievesLatestWithFiltersAndVersionsIsolated() throws Exception {
        Mockito.when(analyticsClient.generateInsights(eq(datasetId), eq(owner.getId()), eq(0), eq("v0.csv"), anyList()))
                .thenReturn(new InternalInsightsResponse(
                        datasetId.toString(), 0, 10, 10, List.of("order_id"), List.of()))
                .thenReturn(new InternalInsightsResponse(
                        datasetId.toString(),
                        0,
                        10,
                        5,
                        List.of("order_id"),
                        List.of(new InternalInsightsResponse.InternalInsightItem(
                                "CATEGORY_DOMINANCE",
                                "WARNING",
                                "Column 'region' is dominated by 'North' (80.0%)",
                                "North dominates after filtering.",
                                List.of("region"),
                                Map.of("topValue", "North", "topCount", 4, "totalValid", 5, "topPercent", 80.0),
                                "Group smaller categories when summarizing."))));

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/insights")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"filters\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated").value(true))
                .andExpect(jsonPath("$.insights", hasSize(0)));

        Long firstAnalysisId = analysisRepository
                .findFirstByDatasetIdAndDatasetVersionAndTypeAndStatusOrderByStartedAtDescIdDesc(
                        datasetId, 0, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED)
                .orElseThrow()
                .getId();

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/insights")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"filters\":[{\"column\":\"region\",\"operator\":\"equals\",\"value\":\"North\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.insights", hasSize(1)))
                .andExpect(jsonPath("$.filters[0].column").value("region"));

        Long secondAnalysisId = analysisRepository
                .findFirstByDatasetIdAndDatasetVersionAndTypeAndStatusOrderByStartedAtDescIdDesc(
                        datasetId, 0, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED)
                .orElseThrow()
                .getId();
        assertNotEquals(firstAnalysisId, secondAnalysisId);

        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/insights?version=0")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisId").value(secondAnalysisId))
                .andExpect(jsonPath("$.filters", hasSize(1)))
                .andExpect(jsonPath("$.filters[0].value").value("North"))
                .andExpect(jsonPath("$.insights", hasSize(1)));

        // Version 1 has not been analyzed yet -> still ungenerated even though version 0 has analyses
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/insights?version=1")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(1))
                .andExpect(jsonPath("$.generated").value(false))
                .andExpect(jsonPath("$.insights", hasSize(0)));

        Mockito.when(analyticsClient.generateInsights(eq(datasetId), eq(owner.getId()), eq(1), eq("v1.csv"), anyList()))
                .thenReturn(new InternalInsightsResponse(
                        datasetId.toString(), 1, 9, 9, List.of(), List.of()));
        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/insights")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"filters\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(1))
                .andExpect(jsonPath("$.generated").value(true));

        assertEquals(2, analysisRepository.findAll().stream()
                .filter(a -> datasetId.equals(a.getDataset().getId())
                        && a.getDatasetVersion() == 0
                        && a.getType() == AnalysisType.INSIGHTS)
                .count());
        assertEquals(1, insightRepository.findByAnalysisIdOrderByIdAsc(secondAnalysisId).size());
    }

    @Test
    void enforcesOwnership404Processing409AndRecoveryNotReady503() throws Exception {
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/insights")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/insights")
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0}"))
                .andExpect(status().isNotFound());

        UUID processingId = UUID.randomUUID();
        datasetRepository.save(new Dataset(processingId, owner, "pending.csv", "v0.csv", 10L, DatasetStatus.PROCESSING));

        mockMvc.perform(post("/api/v1/datasets/" + processingId + "/insights")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DATASET_NOT_READY"));

        Mockito.doReturn(false).when(recoveryService).isReady();
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/insights")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
    }
}
