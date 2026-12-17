package com.insightflow.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.auth.JwtService;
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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local-h2")
class OwnershipSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private DatasetRepository datasetRepository;

    @Autowired
    private DatasetColumnRepository datasetColumnRepository;

    @Autowired
    private DatasetVersionRepository datasetVersionRepository;

    @Autowired
    private AnalysisRepository analysisRepository;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    private String ownerToken;
    private String otherToken;
    private UUID ownerDatasetId;
    private Long ownerReportId;

    @BeforeEach
    void setupData() {
        userRepository.deleteAll();

        User owner = userRepository.save(
                new User("owner@example.com", passwordEncoder.encode("password123"), "Owner"));
        User other = userRepository.save(
                new User("other@example.com", passwordEncoder.encode("password123"), "Other"));

        ownerToken = jwtService.generateToken(owner);
        otherToken = jwtService.generateToken(other);

        ownerDatasetId = UUID.randomUUID();
        Dataset dataset = datasetRepository.save(
                new Dataset(ownerDatasetId, owner, "sales.csv", "v0.csv", 1024L, DatasetStatus.READY));
        datasetVersionRepository.save(
                new DatasetVersion(dataset, 0, null, DatasetStatus.READY, "v0.csv", 1024L, 10, 1, null));
        datasetColumnRepository.save(
                new DatasetColumn(dataset, 0, "revenue", 0, ColumnType.NUMERIC, 0, 10));
        Analysis analysis = analysisRepository.save(
                new Analysis(dataset, 0, owner, AnalysisType.PROFILE, Map.of(), Map.of("rows", 10), AnalysisStatus.COMPLETED));
        Report report = reportRepository.save(
                new Report(dataset, 0, analysis, owner, "sales-v0.pdf", 4096L));
        ownerReportId = report.getId();
    }

    @Test
    void ownerCanReadOwnResourcesWhileOtherUserReceives404AndUnauthenticatedReceives401() throws Exception {
        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/datasets"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // Owner -> 200
        mockMvc.perform(get("/api/v1/datasets/" + ownerDatasetId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.originalFilename").value("sales.csv"))
                .andExpect(jsonPath("$.columns[0].name").value("revenue"));

        mockMvc.perform(get("/api/v1/reports/" + ownerReportId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileName").value("sales-v0.pdf"));

        // Other user -> 404 (not 403) to prevent resource ID enumeration
        mockMvc.perform(get("/api/v1/datasets/" + ownerDatasetId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mockMvc.perform(get("/api/v1/analyses")
                        .param("datasetId", ownerDatasetId.toString())
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mockMvc.perform(get("/api/v1/reports/" + ownerReportId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }
}
