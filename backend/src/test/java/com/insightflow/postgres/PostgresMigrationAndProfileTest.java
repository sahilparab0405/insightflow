package com.insightflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies Phase M1-A PostgreSQL schema compatibility using H2 MODE=PostgreSQL,
 * Flyway postgresql migration location, JSON/UUID/timestamp round-trips, locking,
 * foreign-key cascades, and Spring profile configuration bindings.
 *
 * NOTE: H2 MODE=PostgreSQL validates syntax and JPA behavior locally, but does not
 * replace live Hibernate PostgreSQLDialect + Supabase Supavisor verification.
 */
@SpringBootTest
@Transactional
@ActiveProfiles("local-h2")
class PostgresMigrationAndProfileTest {

    @DynamicPropertySource
    static void postgresqlModeProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "spring.datasource.url",
                () -> "jdbc:h2:mem:insightflow_pg;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1");
        registry.add("spring.flyway.locations", () -> "classpath:db/migration/postgresql");
    }

    @Autowired
    private Flyway flyway;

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
    void postgresqlMigrationAppliesAndSupportsJsonUuidTimestampsLocksAndCascades() {
        assertNotNull(flyway.info().current());
        assertEquals("1", flyway.info().current().getVersion().getVersion());
        assertTrue(
                flyway.getConfiguration().getLocations()[0].toString().contains("db/migration/postgresql"),
                "Flyway must load postgresql migration location");

        User user = userRepository.save(new User("pg-user@example.com", "hash", "PG User"));
        UUID datasetId = UUID.randomUUID();
        Dataset dataset = datasetRepository.save(
                new Dataset(datasetId, user, "sales.csv", "v0.csv", 1024L, DatasetStatus.READY));

        List<Map<String, Object>> ops = List.of(Map.of("type", "trim_whitespace", "column", "region"));
        datasetVersionRepository.save(
                new DatasetVersion(dataset, 0, null, DatasetStatus.READY, "v0.csv", 1024L, 50, 4, ops));
        datasetColumnRepository.save(
                new DatasetColumn(dataset, 0, "revenue", 0, ColumnType.NUMERIC, 0, 45));

        Analysis analysis = new Analysis(
                dataset,
                0,
                user,
                AnalysisType.INSIGHTS,
                Map.of("filters", List.of()),
                Map.of("insightCount", 1),
                AnalysisStatus.COMPLETED);
        analysis.setFinishedAt(Instant.now());
        analysis = analysisRepository.save(analysis);

        insightRepository.save(new Insight(
                analysis,
                dataset,
                0,
                "OUTLIER",
                InsightSeverity.WARNING,
                "Outliers detected",
                "Revenue has high outliers.",
                List.of("revenue"),
                Map.of("outlierCount", 3),
                "Inspect top revenue values."));

        Report report = reportRepository.save(
                new Report(dataset, 0, analysis, user, "sales-v0-report.pdf", 4096L));

        entityManager.flush();
        entityManager.clear();

        // Verify JSON, UUID, Instant timestamps, and PESSIMISTIC_WRITE query round-trip
        Dataset locked = datasetRepository.findByIdAndUserIdForUpdate(datasetId, user.getId()).orElseThrow();
        assertEquals(datasetId, locked.getId());
        assertNotNull(locked.getCreatedAt());

        DatasetVersion reloadedVer = datasetVersionRepository.findByDatasetIdAndVersionNumber(datasetId, 0).orElseThrow();
        assertNotNull(reloadedVer.getOperationsJson());
        assertEquals("trim_whitespace", reloadedVer.getOperationsJson().get(0).get("type"));

        Analysis reloadedAnalysis = analysisRepository.findById(analysis.getId()).orElseThrow();
        assertNotNull(reloadedAnalysis.getStartedAt());
        assertNotNull(reloadedAnalysis.getFinishedAt());
        assertEquals(1, reloadedAnalysis.getResultJson().get("insightCount"));

        // Verify uq_dataset_version uniqueness constraint enforcement
        assertThrows(DataIntegrityViolationException.class, () -> {
            datasetVersionRepository.saveAndFlush(
                    new DatasetVersion(locked, 0, null, DatasetStatus.PROCESSING, "v0.csv", 0L, null, null, null));
        });
        entityManager.clear();

        // Verify deleting Analysis sets Report.analysis_id = NULL while retaining Report
        Analysis toDelete = analysisRepository.findById(analysis.getId()).orElseThrow();
        Long reportId = report.getId();
        analysisRepository.delete(toDelete);
        entityManager.flush();
        entityManager.clear();

        Report afterAnalysisDelete = reportRepository.findById(reportId).orElseThrow();
        assertNull(afterAnalysisDelete.getAnalysis());

        // Verify deleting Dataset cascades to children while preserving owning User
        Dataset datasetToDelete = datasetRepository.findById(datasetId).orElseThrow();
        datasetRepository.delete(datasetToDelete);
        entityManager.flush();
        entityManager.clear();

        assertFalse(datasetRepository.findById(datasetId).isPresent());
        assertTrue(datasetVersionRepository.findByDatasetIdOrderByVersionNumberAsc(datasetId).isEmpty());
        assertTrue(datasetColumnRepository.findByDatasetIdAndDatasetVersionOrderByPositionAsc(datasetId, 0).isEmpty());
        assertFalse(reportRepository.findById(reportId).isPresent());
        assertTrue(userRepository.findById(user.getId()).isPresent());
    }

    @Test
    void springProfilesSelectExpectedFlywayLocationsAndSupabaseTlsDefaults() throws Exception {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> docs = loader.load("application", new ClassPathResource("application.yml"));
        assertTrue(docs.size() >= 4, "application.yml should define base, local-h2, mysql, and supabase profiles");

        ConfigurableEnvironment supabaseEnv = new StandardEnvironment();
        supabaseEnv.setActiveProfiles("supabase");
        for (int i = docs.size() - 1; i >= 0; i--) {
            Object activateOn = docs.get(i).getProperty("spring.config.activate.on-profile");
            if (activateOn == null || "supabase".equals(activateOn.toString())) {
                supabaseEnv.getPropertySources().addLast(docs.get(i));
            }
        }

        assertEquals("org.postgresql.Driver", supabaseEnv.getProperty("spring.datasource.driver-class-name"));
        assertEquals("classpath:db/migration/postgresql", supabaseEnv.getProperty("spring.flyway.locations"));
        String pgUrl = supabaseEnv.getProperty("spring.datasource.url");
        assertNotNull(pgUrl);
        assertTrue(pgUrl.startsWith("jdbc:postgresql://"));
        assertTrue(pgUrl.contains(":5432/"));
        assertTrue(pgUrl.contains("sslmode=require"));
        assertEquals("5", supabaseEnv.getProperty("spring.datasource.hikari.maximum-pool-size"));
        assertEquals("", supabaseEnv.getProperty("spring.datasource.username"));
        assertEquals("", supabaseEnv.getProperty("spring.datasource.password"));

        ConfigurableEnvironment mysqlEnv = new StandardEnvironment();
        for (int i = docs.size() - 1; i >= 0; i--) {
            Object activateOn = docs.get(i).getProperty("spring.config.activate.on-profile");
            if (activateOn == null || "mysql".equals(activateOn.toString())) {
                mysqlEnv.getPropertySources().addLast(docs.get(i));
            }
        }
        assertEquals("com.mysql.cj.jdbc.Driver", mysqlEnv.getProperty("spring.datasource.driver-class-name"));
        assertEquals("classpath:db/migration/mysql", mysqlEnv.getProperty("spring.flyway.locations"));
    }
}
