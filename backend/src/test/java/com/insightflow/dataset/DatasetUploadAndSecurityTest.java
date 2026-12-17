package com.insightflow.dataset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.auth.JwtService;
import com.insightflow.client.AnalyticsClient;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local-h2")
class DatasetUploadAndSecurityTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static Path testStorageRoot;

    @DynamicPropertySource
    static void registerTempStorage(DynamicPropertyRegistry registry) throws IOException {
        testStorageRoot = Files.createTempDirectory("insightflow-phase4-h2-storage");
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
    private DatasetColumnRepository datasetColumnRepository;

    @Autowired
    private AnalysisRepository analysisRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private StorageRecoveryService recoveryService;

    @MockitoSpyBean
    private StorageService storageService;

    @MockitoBean
    private AnalyticsClient analyticsClient;

    private User owner;
    private User other;
    private String ownerToken;
    private String otherToken;

    @BeforeEach
    void setup() {
        userRepository.deleteAll();
        Mockito.reset(analyticsClient, storageService);

        owner = userRepository.save(new User("u1@example.com", passwordEncoder.encode("password123"), "User One"));
        other = userRepository.save(new User("u2@example.com", passwordEncoder.encode("password123"), "User Two"));
        ownerToken = jwtService.generateToken(owner);
        otherToken = jwtService.generateToken(other);
    }

    @Test
    void uploadListProfilePreviewCrossUserAndDeleteFlow() throws Exception {
        Mockito.when(analyticsClient.profileDataset(any(UUID.class), eq(owner.getId()), eq(0)))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    return new InternalProfileResponse(
                            id.toString(),
                            0,
                            2,
                            2,
                            0,
                            256L,
                            "utf-8-sig",
                            ",",
                            Map.of("CATEGORICAL", 1, "NUMERIC", 1, "DATETIME", 0, "BOOLEAN", 0, "TEXT", 0),
                            List.of(
                                    new InternalProfileResponse.InternalColumnProfile("region", 0, "CATEGORICAL", 0, 2, false),
                                    new InternalProfileResponse.InternalColumnProfile("amount", 1, "NUMERIC", 0, 2, false)),
                            new InternalPreviewResponse(
                                    List.of("region", "amount"),
                                    List.of(Map.of("region", "North", "amount", "100")),
                                    0,
                                    25,
                                    2,
                                    1));
                });

        MockMultipartFile csvFile = new MockMultipartFile(
                "file",
                "../../evil-name.csv",
                "text/csv",
                "region,amount\nNorth,100\nSouth,200\n".getBytes(StandardCharsets.UTF_8));

        MvcResult uploadRes = mockMvc
                .perform(multipart("/api/v1/datasets")
                        .file(csvFile)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.originalFilename").value("evil-name.csv"))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.currentVersion").value(0))
                .andExpect(jsonPath("$.rowCount").value(2))
                .andExpect(jsonPath("$.columns[0].name").value("region"))
                .andReturn();

        JsonNode uploadedJson = JSON.readTree(uploadRes.getResponse().getContentAsString());
        UUID datasetId = UUID.fromString(uploadedJson.get("id").asString());

        // Stored strictly under uploads/{userId}/{datasetId}/v0.csv
        Path expectedDiskFile = storageService.getRootRealPath()
                .resolve("uploads")
                .resolve(owner.getId().toString())
                .resolve(datasetId.toString())
                .resolve("v0.csv");
        assertTrue(Files.exists(expectedDiskFile));

        // Initial DatasetVersion (v0) & PROFILE Analysis linked to exact datasetId and version 0
        DatasetVersion v0 = datasetVersionRepository.findByDatasetIdAndVersionNumber(datasetId, 0).orElseThrow();
        assertEquals(DatasetStatus.READY, v0.getStatus());
        Analysis profileAnalysis = analysisRepository
                .findFirstByDatasetIdAndDatasetVersionAndTypeOrderByStartedAtDesc(datasetId, 0, AnalysisType.PROFILE)
                .orElseThrow();
        assertEquals(datasetId, profileAnalysis.getDataset().getId());
        assertEquals(0, profileAnalysis.getDatasetVersion());

        // List + Search + Profile + Preview
        mockMvc.perform(get("/api/v1/datasets")
                        .param("search", "evil-name")
                        .param("sort", "name_asc")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(datasetId.toString()));

        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/profile")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(0))
                .andExpect(jsonPath("$.columns[1].detectedType").value("NUMERIC"));

        Mockito.when(analyticsClient.previewDataset(datasetId, owner.getId(), 0, 0, 25))
                .thenReturn(new InternalPreviewResponse(
                        List.of("region", "amount"),
                        List.of(Map.of("region", "North", "amount", "100")),
                        0,
                        25,
                        2,
                        1));
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/preview")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].region").value("North"));

        // Invalid & oversized pagination rejected with 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/preview")
                        .param("page", "-1")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/preview")
                        .param("size", "101")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // Cross-user preview, profile, and delete all return 404
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/preview")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/profile")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/v1/datasets/" + datasetId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());

        // Delete removes DB records and disk file; subsequent preview returns 404
        mockMvc.perform(delete("/api/v1/datasets/" + datasetId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNoContent());

        assertFalse(Files.exists(expectedDiskFile));
        assertTrue(datasetRepository.findById(datasetId).isEmpty());
        mockMvc.perform(get("/api/v1/datasets/" + datasetId + "/preview")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void uploadFailureLeavesZeroDbRecordsAndZeroFiles() throws Exception {
        // 1) Wrong extension rejected upfront
        MockMultipartFile txtFile = new MockMultipartFile(
                "file", "bad.txt", "text/plain", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/datasets")
                        .file(txtFile)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CSV"));

        // 2) Python rejection triggers full compensation cleanup (no DB record, no v0.csv)
        Mockito.when(analyticsClient.profileDataset(any(UUID.class), eq(owner.getId()), eq(0)))
                .thenThrow(new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CSV", "Inconsistent columns."));

        MockMultipartFile badCsv = new MockMultipartFile(
                "file", "broken.csv", "text/csv", "a,b\n1\n".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/datasets")
                        .file(badCsv)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CSV"));

        assertEquals(0, datasetRepository.count());
        assertEquals(0, datasetVersionRepository.count());
        assertEquals(0, datasetColumnRepository.count());
        assertEquals(0, analysisRepository.count());
        assertTrue(storageService.listUploadDatasetDirectories().isEmpty());
    }

    @Test
    void processingDatasetRejectsPreviewAndDeleteWith409() throws Exception {
        UUID procId = UUID.randomUUID();
        Dataset procDataset = datasetRepository.save(
                new Dataset(procId, owner, "busy.csv", "v0.csv", 100L, DatasetStatus.PROCESSING));
        datasetVersionRepository.save(
                new DatasetVersion(procDataset, 0, null, DatasetStatus.PROCESSING, "v0.csv", 100L, null, null, null));

        mockMvc.perform(get("/api/v1/datasets/" + procId + "/preview")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DATASET_NOT_READY"));

        mockMvc.perform(delete("/api/v1/datasets/" + procId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DATASET_PROCESSING"));
    }

    @Test
    void simulatedPurgeFailureReturns500AndQuarantinesForRecovery() throws Exception {
        UUID id = UUID.randomUUID();
        Dataset ds = datasetRepository.save(new Dataset(id, owner, "locked.csv", "v0.csv", 64L, DatasetStatus.READY));
        datasetVersionRepository.save(new DatasetVersion(ds, 0, null, DatasetStatus.READY, "v0.csv", 64L, 1, 1, null));
        MockMultipartFile file = new MockMultipartFile("file", "locked.csv", "text/csv", "a\n1\n".getBytes());
        storageService.writeVersionFile(owner.getId(), id, 0, file);

        Mockito.doThrow(new IOException("Simulated Windows file lock"))
                .when(storageService)
                .purgeQuarantinedDirectory(any(Path.class));

        mockMvc.perform(delete("/api/v1/datasets/" + id)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("STORAGE_CLEANUP_FAILED"));

        // Logical deletion succeeded -> retry returns 404, file isolated in .trash/
        assertTrue(datasetRepository.findById(id).isEmpty());
        mockMvc.perform(delete("/api/v1/datasets/" + id)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNotFound());
        assertFalse(storageService.listQuarantinedDirectories().isEmpty());

        // Recovery purges .trash/ once lock clears
        Mockito.doCallRealMethod().when(storageService).purgeQuarantinedDirectory(any(Path.class));
        recoveryService.retryPendingQuarantinePurges();
        assertTrue(storageService.listQuarantinedDirectories().isEmpty());
    }

    @Test
    void startupRecoveryCleansOrphanUploadsWithoutTouchingQuarantine() throws Exception {
        UUID orphanId = UUID.randomUUID();
        Path orphanDir = storageService.getRootRealPath()
                .resolve("uploads")
                .resolve(owner.getId().toString())
                .resolve(orphanId.toString());
        Files.createDirectories(orphanDir);
        Files.writeString(orphanDir.resolve("v0.csv"), "a\n1\n");

        // Also place a quarantined folder belonging to an existing dataset (simulating active state)
        UUID activeId = UUID.randomUUID();
        datasetRepository.save(new Dataset(activeId, owner, "active.csv", "v0.csv", 10L, DatasetStatus.READY));
        Path activeTrash = storageService.getRootRealPath()
                .resolve(".trash")
                .resolve(owner.getId().toString())
                .resolve(activeId + "-12345");
        Files.createDirectories(activeTrash);

        recoveryService.runRecovery();

        assertFalse(Files.exists(orphanDir));
        assertTrue(Files.exists(activeTrash));
    }
}
