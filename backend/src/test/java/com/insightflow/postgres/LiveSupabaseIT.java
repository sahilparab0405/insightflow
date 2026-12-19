package com.insightflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Live Supabase PostgreSQL verification (invoked explicitly via -Dtest=LiveSupabaseIT
 * with SPRING_PROFILES_ACTIVE=supabase).
 *
 * Verifies Session Pooler TLS connectivity, Flyway PostgreSQL V1 migration,
 * Hibernate ddl-auto=validate, JSONB, TIMESTAMPTZ, CHAR(36) UUID, transactions,
 * PESSIMISTIC_WRITE locking, and foreign-key cascades without exposing secrets.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("supabase")
class LiveSupabaseIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String OWNER_EMAIL = "phase-m1b-pg-owner@insightflow.local";
    private static final String OTHER_EMAIL = "phase-m1b-pg-other@insightflow.local";

    @Autowired
    private Environment environment;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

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
    void verifiesSupabasePostgresFlywayHibernateJsonbLocksAndCascades() throws Exception {
        cleanupTestUsers();

        // 1) Profile & PostgreSQL connection checks (never print host, user, URL, or password)
        assertTrue(environment.acceptsProfiles(Profiles.of("supabase")));
        assertFalse(environment.acceptsProfiles(Profiles.of("mysql")));
        assertEquals("org.postgresql.Driver", environment.getProperty("spring.datasource.driver-class-name"));
        assertEquals("classpath:db/migration/postgresql", environment.getProperty("spring.flyway.locations"));

        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            assertEquals("PostgreSQL", meta.getDatabaseProductName());
            System.out.println("VERIFIED_DB_PRODUCT=" + meta.getDatabaseProductName()
                    + " VERSION=" + meta.getDatabaseMajorVersion() + "." + meta.getDatabaseMinorVersion());
        }

        // 2) Flyway migration verification
        assertNotNull(flyway.info().current());
        assertEquals("1", flyway.info().current().getVersion().getVersion());
        assertEquals("V1__baseline.sql", flyway.info().current().getScript());

        // 3) Inspect PostgreSQL information_schema to confirm resulting schema & JSONB/TIMESTAMPTZ/CHAR(36)
        @SuppressWarnings("unchecked")
        List<Object[]> columnRows = txTemplate.execute(st -> entityManager.createNativeQuery("""
                SELECT table_name, column_name, data_type, udt_name
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name IN (
                    'users', 'datasets', 'dataset_versions', 'dataset_columns',
                    'analyses', 'insights', 'reports', 'flyway_schema_history'
                  )
                ORDER BY table_name, ordinal_position
                """).getResultList());
        assertNotNull(columnRows);

        Set<String> tables = columnRows.stream().map(r -> r[0].toString()).collect(Collectors.toSet());
        assertTrue(tables.containsAll(Set.of(
                "users", "datasets", "dataset_versions", "dataset_columns",
                "analyses", "insights", "reports", "flyway_schema_history")));

        Map<String, String> udtByTableCol = new LinkedHashMap<>();
        for (Object[] row : columnRows) {
            udtByTableCol.put(row[0] + "." + row[1], row[3].toString());
        }
        assertEquals("bpchar", udtByTableCol.get("datasets.id"));
        assertEquals("jsonb", udtByTableCol.get("dataset_versions.operations_json"));
        assertEquals("jsonb", udtByTableCol.get("analyses.parameters_json"));
        assertEquals("jsonb", udtByTableCol.get("analyses.result_json"));
        assertEquals("jsonb", udtByTableCol.get("insights.columns_json"));
        assertEquals("jsonb", udtByTableCol.get("insights.evidence_json"));
        assertEquals("timestamptz", udtByTableCol.get("users.created_at"));
        assertEquals("timestamptz", udtByTableCol.get("analyses.finished_at"));
        System.out.println("VERIFIED_SCHEMA_TABLES=" + tables.size());

        // 4) Auth register, login, /auth/me, and ownership via HTTP against live Supabase PostgreSQL
        MvcResult ownerReg = mockMvc
                .perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Password123!","displayName":"Supabase Owner"}
                                """.formatted(OWNER_EMAIL)))
                .andExpect(status().isCreated())
                .andReturn();

        MvcResult otherReg = mockMvc
                .perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Password123!","displayName":"Supabase Other"}
                                """.formatted(OTHER_EMAIL)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode ownerJson = JSON.readTree(ownerReg.getResponse().getContentAsString());
        JsonNode otherJson = JSON.readTree(otherReg.getResponse().getContentAsString());
        Long ownerId = ownerJson.get("user").get("id").asLong();
        String otherToken = otherJson.get("accessToken").asString();

        MvcResult loginRes = mockMvc
                .perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Password123!"}
                                """.formatted(OWNER_EMAIL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();
        String ownerToken = JSON.readTree(loginRes.getResponse().getContentAsString()).get("accessToken").asString();

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(OWNER_EMAIL));

        // 5) Persist UUID CHAR(36), JSONB, and TIMESTAMPTZ Instant precision round-trip
        UUID datasetId = UUID.randomUUID();
        Instant explicitFinishedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        List<Map<String, Object>> ops = List.of(Map.of("type", "drop_duplicates", "columns", List.of("id")));

        Long[] ids = txTemplate.execute(status -> {
            User owner = userRepository.findById(ownerId).orElseThrow();
            Dataset dataset = datasetRepository.save(
                    new Dataset(datasetId, owner, "pg-verify.csv", "v0.csv", 1500L, DatasetStatus.READY));
            datasetVersionRepository.save(
                    new DatasetVersion(dataset, 0, null, DatasetStatus.READY, "v0.csv", 1500L, 40, 2, ops));
            datasetColumnRepository.save(
                    new DatasetColumn(dataset, 0, "revenue", 0, ColumnType.NUMERIC, 1, 35));

            Analysis analysis1 = new Analysis(
                    dataset,
                    0,
                    owner,
                    AnalysisType.INSIGHTS,
                    Map.of("filters", List.of(Map.of("column", "revenue", "operator", "gt", "value", "10"))),
                    Map.of("insightCount", 1, "mean", 125.5),
                    AnalysisStatus.COMPLETED);
            analysis1.setFinishedAt(explicitFinishedAt);
            analysis1 = analysisRepository.save(analysis1);

            Insight insight1 = insightRepository.save(new Insight(
                    analysis1,
                    dataset,
                    0,
                    "OUTLIER",
                    InsightSeverity.WARNING,
                    "Outliers",
                    "Detected numeric outliers.",
                    List.of("revenue"),
                    Map.of("outlierCount", 2, "ratio", 0.05),
                    "Inspect upper tail."));

            Report report = reportRepository.save(
                    new Report(dataset, 0, analysis1, owner, "pg-verify-v0.pdf", 8192L));

            Analysis analysis2 = analysisRepository.save(
                    new Analysis(dataset, 0, owner, AnalysisType.EDA, Map.of("method", "pearson"), Map.of("rows", 40), AnalysisStatus.COMPLETED));
            Insight insight2 = insightRepository.save(new Insight(
                    analysis2,
                    dataset,
                    0,
                    "CORRELATION",
                    InsightSeverity.INFO,
                    "Correlation",
                    "Sample correlation.",
                    List.of("revenue"),
                    Map.of("r", 0.8),
                    "None."));

            return new Long[] {analysis1.getId(), insight1.getId(), report.getId(), analysis2.getId(), insight2.getId()};
        });
        assertNotNull(ids);
        Long analysis1Id = ids[0];
        Long insight1Id = ids[1];
        Long reportId = ids[2];
        Long analysis2Id = ids[3];
        Long insight2Id = ids[4];

        // Verify ownership 200 vs 404 via HTTP
        mockMvc.perform(get("/api/v1/datasets/" + datasetId).header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(datasetId.toString()));
        mockMvc.perform(get("/api/v1/datasets/" + datasetId).header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());

        // Verify JSONB & TIMESTAMPTZ values round-trip cleanly from live Postgres
        DatasetVersion reloadedVer = datasetVersionRepository.findByDatasetIdAndVersionNumber(datasetId, 0).orElseThrow();
        assertEquals("drop_duplicates", reloadedVer.getOperationsJson().get(0).get("type"));
        Analysis reloadedAnalysis1 = analysisRepository.findById(analysis1Id).orElseThrow();
        assertEquals(explicitFinishedAt, reloadedAnalysis1.getFinishedAt());
        assertEquals(125.5, ((Number) reloadedAnalysis1.getResultJson().get("mean")).doubleValue());

        // 6) Transaction, @Version optimistic lock, PESSIMISTIC_WRITE FOR UPDATE, rollback, and uq_dataset_version
        long beforeVersion = datasetRepository.findById(datasetId).orElseThrow().getLockVersion();
        txTemplate.executeWithoutResult(status -> {
            Dataset locked = datasetRepository.findByIdAndUserIdForUpdate(datasetId, ownerId).orElseThrow();
            locked.setRowCount(41);
            datasetRepository.saveAndFlush(locked);
        });
        long afterVersion = datasetRepository.findById(datasetId).orElseThrow().getLockVersion();
        assertEquals(beforeVersion + 1, afterVersion);

        // Verify explicit rollback reverts DB changes
        txTemplate.executeWithoutResult(status -> {
            Dataset locked = datasetRepository.findByIdAndUserIdForUpdate(datasetId, ownerId).orElseThrow();
            locked.setRowCount(999);
            datasetRepository.saveAndFlush(locked);
            status.setRollbackOnly();
        });
        assertEquals(41, datasetRepository.findById(datasetId).orElseThrow().getRowCount());

        // Verify duplicate (dataset_id, version_number) triggers PostgreSQL uq_dataset_version conflict
        DataIntegrityViolationException conflictEx = assertThrows(DataIntegrityViolationException.class, () -> {
            txTemplate.executeWithoutResult(status -> {
                Dataset ds = datasetRepository.findById(datasetId).orElseThrow();
                datasetVersionRepository.saveAndFlush(
                        new DatasetVersion(ds, 0, null, DatasetStatus.PROCESSING, "v0.csv", 0L, null, null, null));
            });
        });
        assertTrue(hasConstraintReference(conflictEx, "uq_dataset_version"));

        // 7) Native PostgreSQL cascade checks
        // Check #1: Delete analysis1 -> Report preserved with analysis_id = NULL; insight1 cascaded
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

        // Check #2 & #3: Delete dataset -> cascades versions, columns, analyses, insights, reports; preserves User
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
        assertTrue(reportRepository.findById(reportId).isEmpty());
    }

    private static boolean hasConstraintReference(Throwable ex, String needle) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof org.hibernate.exception.ConstraintViolationException cve
                    && cve.getConstraintName() != null
                    && cve.getConstraintName().toLowerCase().contains(needle)) {
                return true;
            }
            if (cursor.getMessage() != null && cursor.getMessage().toLowerCase().contains(needle)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
