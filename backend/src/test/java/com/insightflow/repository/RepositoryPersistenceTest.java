package com.insightflow.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.analysis.Insight;
import com.insightflow.analysis.InsightRepository;
import com.insightflow.analysis.InsightSeverity;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
@ActiveProfiles("local-h2")
class RepositoryPersistenceTest {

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

    @Test
    void deletingAnalysisSetsReportAnalysisIdNullAndDeletingDatasetPreservesUser() {
        User user = userRepository.save(new User("cascade@example.com", "hash", "Cascade User"));
        UUID datasetId = UUID.randomUUID();
        Dataset dataset = datasetRepository.save(
                new Dataset(datasetId, user, "orders.csv", "v0.csv", 512L, DatasetStatus.READY));
        datasetVersionRepository.save(
                new DatasetVersion(dataset, 0, null, DatasetStatus.READY, "v0.csv", 512L, 10, 2, null));
        datasetColumnRepository.save(
                new DatasetColumn(dataset, 0, "amount", 0, ColumnType.NUMERIC, 0, 10));

        Analysis analysis = analysisRepository.save(
                new Analysis(dataset, 0, user, AnalysisType.INSIGHTS, Map.of(), Map.of("count", 1), AnalysisStatus.COMPLETED));
        insightRepository.save(new Insight(
                analysis,
                dataset,
                0,
                "OUTLIER",
                InsightSeverity.WARNING,
                "Outliers detected",
                "Amount has extreme values.",
                List.of("amount"),
                Map.of("count", 2),
                "Review extreme values."));
        Report report = reportRepository.save(
                new Report(dataset, 0, analysis, user, "orders-v0.pdf", 2048L));

        entityManager.flush();
        entityManager.clear();

        // 1) Delete Analysis via native/DB FK or repository -> Report preserved with analysis = null, Insight cascaded
        entityManager.createNativeQuery("DELETE FROM analyses WHERE id = :id")
                .setParameter("id", analysis.getId())
                .executeUpdate();
        entityManager.flush();
        entityManager.clear();

        Report reloadedReport = reportRepository.findById(report.getId()).orElse(null);
        assertNotNull(reloadedReport);
        assertNull(reloadedReport.getAnalysis());
        assertEquals(0, insightRepository.findByDatasetIdAndDatasetVersion(datasetId, 0).size());

        // 2) Delete Dataset -> cascades to versions, columns, reports without deleting User
        entityManager.createNativeQuery("DELETE FROM datasets WHERE id = :id")
                .setParameter("id", datasetId.toString())
                .executeUpdate();
        entityManager.flush();
        entityManager.clear();

        assertTrue(userRepository.findById(user.getId()).isPresent());
        assertTrue(datasetRepository.findById(datasetId).isEmpty());
        assertTrue(datasetVersionRepository.findByDatasetIdOrderByVersionNumberAsc(datasetId).isEmpty());
        assertTrue(datasetColumnRepository.findByDatasetIdAndDatasetVersionOrderByPositionAsc(datasetId, 0).isEmpty());
        assertTrue(reportRepository.findById(report.getId()).isEmpty());
    }
}
