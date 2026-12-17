package com.insightflow.dataset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.auth.JwtService;
import com.insightflow.client.AnalyticsClient;
import com.insightflow.client.dto.InternalChartResponse;
import com.insightflow.client.dto.InternalCleanResponse;
import com.insightflow.client.dto.InternalEdaResponse;
import com.insightflow.client.dto.InternalPreviewResponse;
import com.insightflow.client.dto.InternalProfileResponse;
import com.insightflow.common.ApiException;
import com.insightflow.common.StorageRecoveryService;
import com.insightflow.common.StorageService;
import com.insightflow.user.User;
import com.insightflow.user.UserRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local-h2")
class DatasetPhase5MockMvcTest {

    private static Path testStorageRoot;

    @DynamicPropertySource
    static void registerTempStorage(DynamicPropertyRegistry registry) throws IOException {
        testStorageRoot = Files.createTempDirectory("insightflow-phase5-h2-storage");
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
    private JwtService jwtService;

    @MockitoSpyBean
    private StorageService storageService;

    @Autowired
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
        Mockito.reset(analyticsClient, storageService);

        owner = userRepository.save(new User("p5owner@example.com", "hash", "Owner"));
        other = userRepository.save(new User("p5other@example.com", "hash", "Other"));
        ownerToken = jwtService.generateToken(owner);
        otherToken = jwtService.generateToken(other);

        datasetId = UUID.randomUUID();
        Dataset ds = datasetRepository.save(
                new Dataset(datasetId, owner, "sales.csv", "v0.csv", 128L, DatasetStatus.READY));
        ds.setCurrentVersion(0);
        ds.setRowCount(4);
        ds.setColumnCount(2);
        datasetRepository.save(ds);

        datasetVersionRepository.save(
                new DatasetVersion(ds, 0, null, DatasetStatus.READY, "v0.csv", 128L, 4, 2, null));

        Path dsDir = storageService.resolveDatasetDirectory(owner.getId(), datasetId, true);
        Files.writeString(dsDir.resolve("v0.csv"), "region,amount\nNorth,100\nSouth,200\n", StandardCharsets.UTF_8);

        Mockito.when(analyticsClient.getPythonInstanceIdQuietly()).thenReturn("py-inst-1");
    }

    @Test
    void cleanCreatesV1PreservesV0SwitchesVersionsAndRecordsAnalyses() throws Exception {
        Path v0Path = storageService.resolveVersionFilePath(owner.getId(), datasetId, "v0.csv");
        String v0ShaBefore = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(v0Path)));

        InternalProfileResponse v1Profile = new InternalProfileResponse(
                datasetId.toString(),
                1,
                3,
                2,
                0,
                192L,
                "utf-8",
                ",",
                Map.of("CATEGORICAL", 1, "NUMERIC", 1, "DATETIME", 0, "BOOLEAN", 0, "TEXT", 0),
                List.of(
                        new InternalProfileResponse.InternalColumnProfile("region", 0, "CATEGORICAL", 0, 2, false),
                        new InternalProfileResponse.InternalColumnProfile("amount", 1, "NUMERIC", 0, 3, false)),
                new InternalPreviewResponse(List.of("region", "amount"), List.of(), 0, 25, 3, 1));

        InternalCleanResponse cleanRes = new InternalCleanResponse(
                datasetId.toString(),
                0,
                1,
                "v1.csv",
                96L,
                4,
                3,
                2,
                2,
                1,
                0,
                1,
                0,
                List.of(new InternalCleanResponse.OperationLog("remove_duplicates", 1, 0, 0, "Removed 1 duplicate.")),
                List.of(new InternalCleanResponse.ColumnChange("region", "retained", "CATEGORICAL", "CATEGORICAL", 0, 0)),
                List.of(Map.of("type", "remove_duplicates")),
                v1Profile);

        Mockito.when(analyticsClient.cleanDataset(
                        eq(datasetId), eq(owner.getId()), eq(0), eq("v0.csv"), eq(1), eq("v1.csv"), any(UUID.class), anyInt(), anyList()))
                .thenReturn(cleanRes);

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/clean")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceVersion":0,"operations":[{"type":"remove_duplicates"}]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.newVersion").value(1))
                .andExpect(jsonPath("$.rowsBefore").value(4))
                .andExpect(jsonPath("$.rowsAfter").value(3));

        // v0.csv byte-for-byte untouched
        String v0ShaAfter = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(v0Path)));
        assertEquals(v0ShaBefore, v0ShaAfter);

        // Run EDA & Chart on v1 and verify versions & historical Analysis records
        Mockito.when(analyticsClient.runEda(
                        eq(datasetId), eq(owner.getId()), eq(1), eq("v1.csv"), eq("spearman"), anyList()))
                .thenReturn(new InternalEdaResponse(
                        datasetId.toString(), 1, 3, 3, 2, 0, List.of(), List.of(), List.of(), List.of(),
                        new InternalEdaResponse.CorrelationMatrix("spearman", List.of(), List.of(), false, List.of())));

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/eda")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"correlationMethod":"spearman","filters":[]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(1));

        Mockito.when(analyticsClient.generateChart(
                        eq(datasetId), eq(owner.getId()), eq(1), eq("v1.csv"), any()))
                .thenReturn(new InternalChartResponse(
                        datasetId.toString(), 1, "bar", "region", "amount", "sum",
                        3, 3, 0, null, null, 1, false, null, List.of(Map.of("label", "North", "value", 100.0)), List.of()));

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/charts")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"chartType":"bar","xColumn":"region","yColumn":"amount","aggregation":"sum"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(1));

        // Switch active version back to v0; v1 EDA analysis remains intact
        mockMvc.perform(patch("/api/v1/datasets/" + datasetId + "/active-version")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":0}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentVersion").value(0))
                .andExpect(jsonPath("$.versions.length()").value(2));

        assertTrue(analysisRepository
                .findFirstByDatasetIdAndDatasetVersionAndTypeOrderByStartedAtDesc(datasetId, 1, AnalysisType.EDA)
                .isPresent());

        // Cross-user requests return 404
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/versions")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/clean")
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"operations":[{"type":"trim_whitespace"}]}
                                """))
                .andExpect(status().isNotFound());
    }

    @Test
    void timeoutRetiresVersionAndAdvancesNextCleanToV2AndProcessingConflictBlocksMutations() throws Exception {
        Mockito.when(analyticsClient.cleanDataset(
                        eq(datasetId), eq(owner.getId()), eq(0), eq("v0.csv"), eq(1), eq("v1.csv"), any(UUID.class), anyInt(), anyList()))
                .thenThrow(new ApiException(HttpStatus.GATEWAY_TIMEOUT, "ANALYTICS_TIMEOUT", "Timed out"));

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/clean")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceVersion":0,"operations":[{"type":"trim_whitespace"}]}
                                """))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("ANALYTICS_TIMEOUT"));

        DatasetVersion v1 = datasetVersionRepository.findByDatasetIdAndVersionNumber(datasetId, 1).orElseThrow();
        assertEquals(DatasetStatus.FAILED, v1.getStatus());

        // Subsequent clean must allocate v2 (never reuse timed-out v1)
        InternalProfileResponse v2Profile = new InternalProfileResponse(
                datasetId.toString(), 2, 2, 2, 0, 128L, "utf-8", ",",
                Map.of("CATEGORICAL", 1, "NUMERIC", 1, "DATETIME", 0, "BOOLEAN", 0, "TEXT", 0),
                List.of(), new InternalPreviewResponse(List.of("region", "amount"), List.of(), 0, 25, 2, 1));
        Mockito.when(analyticsClient.cleanDataset(
                        eq(datasetId), eq(owner.getId()), eq(0), eq("v0.csv"), eq(2), eq("v2.csv"), any(UUID.class), anyInt(), anyList()))
                .thenReturn(new InternalCleanResponse(
                        datasetId.toString(), 0, 2, "v2.csv", 64L, 2, 2, 2, 2, 0, 0, 0, 0,
                        List.of(), List.of(), List.of(), v2Profile));

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/clean")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceVersion":0,"operations":[{"type":"trim_whitespace"}]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.newVersion").value(2));

        // Active PROCESSING version returns 409 on clean, switch, and delete
        Dataset ds = datasetRepository.findById(datasetId).orElseThrow();
        datasetVersionRepository.save(
                new DatasetVersion(ds, 3, 0, DatasetStatus.PROCESSING, "v3.csv", 0L, null, null, null));

        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/clean")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"operations":[{"type":"trim_whitespace"}]}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DATASET_PROCESSING"));

        mockMvc.perform(patch("/api/v1/datasets/" + datasetId + "/active-version")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":0}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DATASET_PROCESSING"));

        mockMvc.perform(delete("/api/v1/datasets/" + datasetId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DATASET_PROCESSING"));
    }

    @Test
    void onlyUniqueDatasetVersionConstraintMapsToConflict() {
        DataIntegrityViolationException versionUniqueEx = new DataIntegrityViolationException(
                "duplicate",
                new ConstraintViolationException("dup", null, "uq_dataset_version"));
        assertTrue(DatasetTransactionHelper.isUniqueDatasetVersionViolation(versionUniqueEx));

        DataIntegrityViolationException unrelatedEx = new DataIntegrityViolationException(
                "fk failed",
                new ConstraintViolationException("fk", null, "fk_dataset_versions_dataset"));
        assertFalse(DatasetTransactionHelper.isUniqueDatasetVersionViolation(unrelatedEx));

        DataIntegrityViolationException nullNameUnrelated = new DataIntegrityViolationException("Column cannot be null");
        assertFalse(DatasetTransactionHelper.isUniqueDatasetVersionViolation(nullNameUnrelated));
        assertThrows(AssertionError.class, () -> assertTrue(DatasetTransactionHelper.isUniqueDatasetVersionViolation(unrelatedEx)));
    }

    @Test
    void incompleteRecoveryBlocksAllProtectedDatasetOperationsWith503UntilRecovered() throws Exception {
        Mockito.doThrow(new IOException("Simulated unreadable uploads root"))
                .when(storageService)
                .listUploadDatasetDirectories();

        recoveryService.runRecovery();
        assertFalse(recoveryService.isReady());

        mockMvc.perform(get("/api/v1/datasets").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        mockMvc.perform(get("/api/v1/datasets/" + datasetId).header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/versions").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/preview").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/profile").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "test.csv", "text/csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/datasets").file(csvFile).header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/clean")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"operations\":[{\"type\":\"trim_whitespace\"}]}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/eda")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        mockMvc.perform(post("/api/v1/datasets/" + datasetId + "/charts")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chartType\":\"bar\",\"xColumn\":\"region\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        mockMvc.perform(patch("/api/v1/datasets/" + datasetId + "/active-version")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));
        mockMvc.perform(delete("/api/v1/datasets/" + datasetId).header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_INITIALIZING"));

        // Restore healthy storage, re-run recovery -> endpoints accept requests cleanly
        Mockito.doCallRealMethod().when(storageService).listUploadDatasetDirectories();
        recoveryService.runRecovery();
        assertTrue(recoveryService.isReady());

        mockMvc.perform(get("/api/v1/datasets/" + datasetId).header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(datasetId.toString()));
    }
}
