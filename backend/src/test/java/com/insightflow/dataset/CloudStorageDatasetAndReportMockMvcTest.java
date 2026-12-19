package com.insightflow.dataset;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.auth.JwtService;
import com.insightflow.client.AnalyticsClient;
import com.insightflow.client.dto.InternalPreviewResponse;
import com.insightflow.client.dto.InternalProfileResponse;
import com.insightflow.common.StorageRecoveryService;
import com.insightflow.common.SupabaseStorageService;
import com.insightflow.report.Report;
import com.insightflow.report.ReportRepository;
import com.insightflow.user.User;
import com.insightflow.user.UserRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local-h2")
class CloudStorageDatasetAndReportMockMvcTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @DynamicPropertySource
    static void cloudStorageProps(DynamicPropertyRegistry registry) {
        registry.add("insightflow.storage.mode", () -> "supabase");
        registry.add("insightflow.storage.supabase.url", () -> "https://cloud-test.supabase.co");
        registry.add("insightflow.storage.supabase.service-role-key", () -> "test-service-role-key");
        registry.add("insightflow.storage.supabase.bucket", () -> "insightflow-storage");
        registry.add("insightflow.limits.max-file-size-mb", () -> "1");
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
    private ReportRepository reportRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private StorageRecoveryService storageRecoveryService;

    @MockitoBean
    private SupabaseStorageService supabaseStorageService;

    @MockitoBean
    private AnalyticsClient analyticsClient;

    private User owner;
    private User other;
    private String ownerToken;
    private String otherToken;

    @BeforeEach
    void setUp() {
        Mockito.reset(supabaseStorageService, analyticsClient);
        Mockito.when(supabaseStorageService.isCloudStorage()).thenReturn(true);
        userRepository.deleteAll();
        owner = userRepository.save(new User("cloud-owner@example.com", "hash", "Cloud Owner"));
        other = userRepository.save(new User("cloud-other@example.com", "hash", "Cloud Other"));
        ownerToken = jwtService.generateToken(owner);
        otherToken = jwtService.generateToken(other);
    }

    @Test
    void enforcesConfiguredCloudUploadSizeLimit() throws Exception {
        byte[] tooBig = new byte[(1024 * 1024) + 128];
        MockMultipartFile file = new MockMultipartFile("file", "big.csv", "text/csv", tooBig);

        mockMvc.perform(multipart("/api/v1/datasets")
                        .file(file)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"))
                .andExpect(jsonPath("$.message").value("Uploaded file exceeds the 1 MB limit."));
    }

    @Test
    void cloudUploadDownloadDeleteOwnershipAndCleanupFailureBehavior() throws Exception {
        Mockito.when(analyticsClient.profileDataset(any(UUID.class), eq(owner.getId()), eq(0)))
                .thenAnswer(inv -> new InternalProfileResponse(
                        inv.getArgument(0).toString(),
                        0,
                        2,
                        1,
                        0,
                        64L,
                        "utf-8",
                        ",",
                        Map.of("NUMERIC", 1),
                        List.of(new InternalProfileResponse.InternalColumnProfile("val", 0, "NUMERIC", 0, 2, false)),
                        new InternalPreviewResponse(List.of("val"), List.of(Map.of("val", "10")), 0, 25, 2, 1)));

        MockMultipartFile file = new MockMultipartFile(
                "file", "cloud.csv", "text/csv", "val\n10\n20\n".getBytes(StandardCharsets.UTF_8));
        MvcResult upload = mockMvc.perform(multipart("/api/v1/datasets")
                        .file(file)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"))
                .andReturn();

        UUID datasetId = UUID.fromString(JSON.readTree(upload.getResponse().getContentAsString()).get("id").asString());
        Mockito.verify(supabaseStorageService).writeVersionFile(eq(owner.getId()), eq(datasetId), eq(0), any());

        // Report PDF download checks ownership and reads from cloud storage
        Dataset ds = datasetRepository.findById(datasetId).orElseThrow();
        Report report = reportRepository.save(new Report(ds, 0, null, owner, "cloud-v0-report.pdf", 12L));
        byte[] pdf = "%PDF-1.4 ok".getBytes(StandardCharsets.US_ASCII);
        Mockito.when(supabaseStorageService.readReportPdf(owner.getId(), report.getId())).thenReturn(pdf);

        byte[] downloaded = mockMvc.perform(get("/api/v1/reports/" + report.getId() + "/download")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertArrayEquals(pdf, downloaded);

        mockMvc.perform(get("/api/v1/reports/" + report.getId() + "/download")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());

        // If cloud storage delete fails after DB cascade, surface 500 STORAGE_CLEANUP_FAILED cleanly
        Mockito.doThrow(new IOException("Cloud storage timeout"))
                .when(supabaseStorageService)
                .deleteDatasetVersionFilesStrict(eq(owner.getId()), eq(datasetId), eq(Set.of("v0.csv")));

        mockMvc.perform(delete("/api/v1/datasets/" + datasetId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("STORAGE_CLEANUP_FAILED"));

        assertFalse(datasetRepository.findById(datasetId).isPresent());
        Mockito.verify(supabaseStorageService).deleteReportPdf(owner.getId(), report.getId());
    }

    @Test
    void cloudStartupRecoveryCleansStaleProcessingDatasetsAndVersions() {
        UUID staleDsId = UUID.randomUUID();
        Dataset staleDs = datasetRepository.save(
                new Dataset(staleDsId, owner, "stale.csv", "v0.csv", 100L, DatasetStatus.PROCESSING));

        UUID readyDsId = UUID.randomUUID();
        Dataset readyDs = datasetRepository.save(
                new Dataset(readyDsId, owner, "ready.csv", "v0.csv", 100L, DatasetStatus.READY));
        datasetVersionRepository.save(
                new DatasetVersion(readyDs, 0, null, DatasetStatus.READY, "v0.csv", 100L, 5, 1, null));
        datasetVersionRepository.save(
                new DatasetVersion(readyDs, 1, 0, DatasetStatus.PROCESSING, "v1.csv", 0L, null, null, null));

        storageRecoveryService.runRecoveryWithCutoff(Instant.now().plusSeconds(10), null, null);

        assertFalse(datasetRepository.findById(staleDs.getId()).isPresent());
        Mockito.verify(supabaseStorageService).deleteUploadDirectoryQuietly(owner.getId(), staleDsId);

        DatasetVersion v1 = datasetVersionRepository.findByDatasetIdAndVersionNumber(readyDsId, 1).orElseThrow();
        assertEquals(DatasetStatus.FAILED, v1.getStatus());
        Mockito.verify(supabaseStorageService).deleteVersionFileQuietly(owner.getId(), readyDsId, "v1.csv");
    }
}
