package com.insightflow.dashboard;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.analysis.Insight;
import com.insightflow.analysis.InsightRepository;
import com.insightflow.analysis.InsightSeverity;
import com.insightflow.auth.JwtService;
import com.insightflow.dataset.Dataset;
import com.insightflow.dataset.DatasetRepository;
import com.insightflow.dataset.DatasetStatus;
import com.insightflow.dataset.DatasetVersion;
import com.insightflow.dataset.DatasetVersionRepository;
import com.insightflow.report.Report;
import com.insightflow.report.ReportRepository;
import com.insightflow.user.User;
import com.insightflow.user.UserRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local-h2")
class DashboardAndAnalysesMockMvcTest {

    private static Path testStorageRoot;

    @DynamicPropertySource
    static void registerTempStorage(DynamicPropertyRegistry registry) throws IOException {
        testStorageRoot = Files.createTempDirectory("insightflow-phase7-h2-storage");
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
    private ReportRepository reportRepository;

    @Autowired
    private JwtService jwtService;

    private User owner;
    private User other;
    private String ownerToken;

    @BeforeEach
    void setup() {
        userRepository.deleteAll();
        owner = userRepository.save(new User("p7owner@example.com", "hash", "Phase7 Owner"));
        other = userRepository.save(new User("p7other@example.com", "hash", "Phase7 Other"));
        ownerToken = jwtService.generateToken(owner);
    }

    @Test
    void emptyUserReturnsZerosAndUnauthenticatedReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/dashboard/summary")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/analyses")).andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalDatasets").value(0))
                .andExpect(jsonPath("$.totalRecords").value(0))
                .andExpect(jsonPath("$.totalAnalyses").value(0))
                .andExpect(jsonPath("$.totalInsights").value(0))
                .andExpect(jsonPath("$.totalReports").value(0))
                .andExpect(jsonPath("$.analysisBreakdown", hasSize(5)))
                .andExpect(jsonPath("$.analysisBreakdown[0].count").value(0))
                .andExpect(jsonPath("$.insightSeverityBreakdown.critical").value(0))
                .andExpect(jsonPath("$.insightSeverityBreakdown.warning").value(0))
                .andExpect(jsonPath("$.insightSeverityBreakdown.info").value(0))
                .andExpect(jsonPath("$.recentDatasets", hasSize(0)))
                .andExpect(jsonPath("$.recentAnalyses", hasSize(0)))
                .andExpect(jsonPath("$.recentInsights", hasSize(0)));

        mockMvc.perform(get("/api/v1/analyses")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void countsReadyDatasetsLatestActiveInsightsAndUpdatesOnVersionSwitch() throws Exception {
        UUID ds1Id = UUID.randomUUID();
        Dataset ds1 = new Dataset(ds1Id, owner, "sales.csv", "v0.csv", 200L, DatasetStatus.READY);
        ds1.setCurrentVersion(0);
        ds1.setRowCount(100);
        ds1.setColumnCount(4);
        ds1 = datasetRepository.save(ds1);

        datasetVersionRepository.save(new DatasetVersion(ds1, 0, null, DatasetStatus.READY, "v0.csv", 200L, 100, 4, List.of()));
        datasetVersionRepository.save(new DatasetVersion(ds1, 1, 0, DatasetStatus.READY, "v1.csv", 150L, 60, 4, List.of()));

        // Non-READY dataset should be excluded from totalDatasets & totalRecords
        Dataset processingDs = new Dataset(UUID.randomUUID(), owner, "pending.csv", "v0.csv", 500L, DatasetStatus.PROCESSING);
        processingDs.setRowCount(500);
        datasetRepository.save(processingDs);

        // Other user's dataset + insights should never appear for owner
        Dataset otherDs = new Dataset(UUID.randomUUID(), other, "foreign.csv", "v0.csv", 300L, DatasetStatus.READY);
        otherDs.setRowCount(999);
        otherDs = datasetRepository.save(otherDs);
        Analysis otherAnalysis = createAnalysis(otherDs, other, 0, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED,
                Instant.parse("2026-12-16T10:10:00Z"));
        insightRepository.save(new Insight(otherAnalysis, otherDs, 0, "MISSING_DATA", InsightSeverity.CRITICAL,
                "Foreign", "Desc", List.of("a"), Map.of(), "Fix"));

        // Older v0 INSIGHTS run (2 findings) + newer v0 INSIGHTS run on same timestamp (1 INFO finding) -> tie-break by id DESC!
        Instant sameInstant = Instant.parse("2026-12-16T10:05:00Z");
        Analysis olderV0Insights = createAnalysis(ds1, owner, 0, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED, sameInstant);
        insightRepository.save(new Insight(olderV0Insights, ds1, 0, "MISSING_DATA", InsightSeverity.CRITICAL,
                "Old critical", "Desc", List.of("rev"), Map.of(), "Fix"));
        insightRepository.save(new Insight(olderV0Insights, ds1, 0, "DUPLICATES", InsightSeverity.WARNING,
                "Old warn", "Desc", List.of(), Map.of(), "Fix"));

        Analysis newerV0Insights = createAnalysis(ds1, owner, 0, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED, sameInstant);
        insightRepository.save(new Insight(newerV0Insights, ds1, 0, "SKEWNESS", InsightSeverity.INFO,
                "New v0 skewness", "Desc", List.of("rev"), Map.of(), "Log"));

        // Completed v1 INSIGHTS run (2 WARNING findings) -> should NOT count while active version is v0
        Analysis v1Insights = createAnalysis(ds1, owner, 1, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED,
                Instant.parse("2026-12-16T10:06:00Z"));
        insightRepository.save(new Insight(v1Insights, ds1, 1, "OUTLIERS", InsightSeverity.WARNING,
                "v1 outlier", "Desc", List.of("rev"), Map.of(), "Check"));
        insightRepository.save(new Insight(v1Insights, ds1, 1, "LOW_VARIANCE", InsightSeverity.WARNING,
                "v1 constant", "Desc", List.of("flag"), Map.of(), "Drop"));

        // Completed PROFILE + failed EDA + 1 report
        createAnalysis(ds1, owner, 0, AnalysisType.PROFILE, AnalysisStatus.COMPLETED, Instant.parse("2026-12-16T10:00:00Z"));
        createAnalysis(ds1, owner, 0, AnalysisType.EDA, AnalysisStatus.FAILED, Instant.parse("2026-12-16T10:01:00Z"));
        reportRepository.save(new Report(ds1, 0, olderV0Insights, owner, "report.pdf", 1024L));

        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalDatasets").value(1))
                .andExpect(jsonPath("$.totalRecords").value(100))
                .andExpect(jsonPath("$.totalAnalyses").value(4))
                .andExpect(jsonPath("$.totalInsights").value(1))
                .andExpect(jsonPath("$.totalReports").value(1))
                .andExpect(jsonPath("$.insightSeverityBreakdown.critical").value(0))
                .andExpect(jsonPath("$.insightSeverityBreakdown.warning").value(0))
                .andExpect(jsonPath("$.insightSeverityBreakdown.info").value(1))
                .andExpect(jsonPath("$.recentInsights", hasSize(1)))
                .andExpect(jsonPath("$.recentInsights[0].title").value("New v0 skewness"))
                .andExpect(jsonPath("$.recentInsights[0].columns[0]").value("rev"))
                .andExpect(jsonPath("$.recentDatasets", hasSize(1)))
                .andExpect(jsonPath("$.recentDatasets[0].originalFilename").value("sales.csv"));

        // Switch active version to v1 -> totalRecords becomes 60, insights switch to v1's 2 warnings, historical rows stay preserved
        mockMvc.perform(patch("/api/v1/datasets/" + ds1Id + "/active-version")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRecords").value(60))
                .andExpect(jsonPath("$.totalInsights").value(2))
                .andExpect(jsonPath("$.insightSeverityBreakdown.critical").value(0))
                .andExpect(jsonPath("$.insightSeverityBreakdown.warning").value(2))
                .andExpect(jsonPath("$.insightSeverityBreakdown.info").value(0))
                .andExpect(jsonPath("$.recentInsights", hasSize(2)));

        // All historical insights & analyses remain preserved
        assertEquals(5, insightRepository.findByDatasetIdAndDatasetVersion(ds1Id, 0).size()
                + insightRepository.findByDatasetIdAndDatasetVersion(ds1Id, 1).size());
    }

    @Test
    void recentInsightsOrdersByParentStartedAtIdAndInsightIdLimitedToFive() throws Exception {
        Dataset dsA = datasetRepository.save(new Dataset(UUID.randomUUID(), owner, "a.csv", "v0.csv", 10L, DatasetStatus.READY));
        Dataset dsB = datasetRepository.save(new Dataset(UUID.randomUUID(), owner, "b.csv", "v0.csv", 10L, DatasetStatus.READY));

        Analysis aOlder = createAnalysis(dsA, owner, 0, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED,
                Instant.parse("2026-12-16T09:00:00Z"));
        Insight a1 = insightRepository.save(new Insight(aOlder, dsA, 0, "MISSING_DATA", InsightSeverity.INFO, "A1", "D", List.of(), Map.of(), "S"));
        Insight a2 = insightRepository.save(new Insight(aOlder, dsA, 0, "MISSING_DATA", InsightSeverity.INFO, "A2", "D", List.of(), Map.of(), "S"));
        Insight a3 = insightRepository.save(new Insight(aOlder, dsA, 0, "MISSING_DATA", InsightSeverity.INFO, "A3", "D", List.of(), Map.of(), "S"));

        Analysis bNewer = createAnalysis(dsB, owner, 0, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED,
                Instant.parse("2026-12-16T11:00:00Z"));
        Insight b1 = insightRepository.save(new Insight(bNewer, dsB, 0, "OUTLIERS", InsightSeverity.WARNING, "B1", "D", List.of(), Map.of(), "S"));
        Insight b2 = insightRepository.save(new Insight(bNewer, dsB, 0, "OUTLIERS", InsightSeverity.WARNING, "B2", "D", List.of(), Map.of(), "S"));
        Insight b3 = insightRepository.save(new Insight(bNewer, dsB, 0, "OUTLIERS", InsightSeverity.WARNING, "B3", "D", List.of(), Map.of(), "S"));
        Insight b4 = insightRepository.save(new Insight(bNewer, dsB, 0, "OUTLIERS", InsightSeverity.WARNING, "B4", "D", List.of(), Map.of(), "S"));

        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalInsights").value(7))
                .andExpect(jsonPath("$.recentInsights", hasSize(5)))
                .andExpect(jsonPath("$.recentInsights[0].id").value(b4.getId()))
                .andExpect(jsonPath("$.recentInsights[1].id").value(b3.getId()))
                .andExpect(jsonPath("$.recentInsights[2].id").value(b2.getId()))
                .andExpect(jsonPath("$.recentInsights[3].id").value(b1.getId()))
                .andExpect(jsonPath("$.recentInsights[4].id").value(a3.getId()));
    }

    @Test
    void analysesEndpointFiltersSafelyPaginatesAndEnforcesOwnership() throws Exception {
        Dataset ds1 = datasetRepository.save(new Dataset(UUID.randomUUID(), owner, "one.csv", "v0.csv", 10L, DatasetStatus.READY));
        Dataset ds2 = datasetRepository.save(new Dataset(UUID.randomUUID(), owner, "two.csv", "v0.csv", 10L, DatasetStatus.READY));
        Dataset otherDs = datasetRepository.save(new Dataset(UUID.randomUUID(), other, "other.csv", "v0.csv", 10L, DatasetStatus.READY));

        Instant t = Instant.parse("2026-12-16T12:00:00Z");
        createAnalysis(ds1, owner, 0, AnalysisType.PROFILE, AnalysisStatus.COMPLETED, t);
        createAnalysis(ds1, owner, 0, AnalysisType.EDA, AnalysisStatus.FAILED, t.plusSeconds(1));
        Analysis latest = createAnalysis(ds2, owner, 0, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED, t.plusSeconds(2));

        // Combined filter by type & status
        mockMvc.perform(get("/api/v1/analyses?type=INSIGHTS&status=COMPLETED&page=0&size=2")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(latest.getId()))
                .andExpect(jsonPath("$.content[0].datasetFilename").value("two.csv"));

        // Dataset filter + paging
        mockMvc.perform(get("/api/v1/analyses?datasetId=" + ds1.getId() + "&page=0&size=1")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].type").value("EDA"));

        // Invalid enum -> 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/v1/analyses?type=BOGUS")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // Foreign datasetId -> 404 NOT_FOUND
        mockMvc.perform(get("/api/v1/analyses?datasetId=" + otherDs.getId())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isNotFound());
    }

    private Analysis createAnalysis(
            Dataset ds, User user, int version, AnalysisType type, AnalysisStatus status, Instant startedAt) {
        Analysis a = new Analysis(ds, version, user, type, Map.of(), Map.of(), status);
        a.setStartedAt(startedAt);
        if (status == AnalysisStatus.COMPLETED) {
            a.setFinishedAt(startedAt.plusSeconds(1));
        }
        return analysisRepository.save(a);
    }
}
