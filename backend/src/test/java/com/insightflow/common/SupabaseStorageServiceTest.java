package com.insightflow.common;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.insightflow.client.AnalyticsClient;
import com.insightflow.client.dto.InternalCleanResponse;
import com.insightflow.client.dto.InternalProfileResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SupabaseStorageServiceTest {

    private static final String SUPABASE_URL = "https://demo-proj.supabase.co";
    private static final String BUCKET = "insightflow-storage";

    private SupabaseStorageService createGateway(MockRestServiceServer[] serverOut) {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(SUPABASE_URL + "/storage/v1")
                .defaultHeader("Authorization", "Bearer service-role-secret")
                .defaultHeader("apikey", "service-role-secret");
        serverOut[0] = MockRestServiceServer.bindTo(builder).build();
        return new SupabaseStorageService(SUPABASE_URL, "service-role-secret", BUCKET, 120, builder.build(), false);
    }

    @Test
    void validatesConfigurationFailFast() {
        assertThrows(
                IllegalStateException.class,
                () -> new SupabaseStorageService("", "key", BUCKET, 120, null, false));
        assertThrows(
                IllegalStateException.class,
                () -> new SupabaseStorageService("http://insecure.supabase.co", "key", BUCKET, 120, null, false));
        assertThrows(
                IllegalStateException.class,
                () -> new SupabaseStorageService(SUPABASE_URL, "", BUCKET, 120, null, false));
        assertThrows(
                IllegalStateException.class,
                () -> new SupabaseStorageService(SUPABASE_URL, "key", "INVALID BUCKET!", 120, null, false));
    }

    @Test
    void rejectsUnsafeIdentifiersAndTraversalPaths() {
        MockRestServiceServer[] holder = new MockRestServiceServer[1];
        SupabaseStorageService svc = createGateway(holder);
        UUID dsId = UUID.randomUUID();

        assertThrows(ApiException.class, () -> SupabaseStorageService.datasetObjectKey(0L, dsId, "v0.csv"));
        assertThrows(ApiException.class, () -> SupabaseStorageService.datasetObjectKey(1L, null, "v0.csv"));
        assertThrows(ApiException.class, () -> SupabaseStorageService.datasetObjectKey(1L, dsId, "../v0.csv"));
        assertThrows(ApiException.class, () -> SupabaseStorageService.reportObjectKey(1L, 0L));
        assertNotNull(svc);
    }

    @Test
    void uploadsVersionFileAndCreatesSignedReadAndWriteUrls() {
        MockRestServiceServer[] holder = new MockRestServiceServer[1];
        SupabaseStorageService svc = createGateway(holder);
        MockRestServiceServer server = holder[0];

        UUID dsId = UUID.randomUUID();
        String expectedKey = "uploads/7/" + dsId + "/v0.csv";

        server.expect(requestTo(SUPABASE_URL + "/storage/v1/object/" + BUCKET + "/" + expectedKey))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-upsert", "false"))
                .andExpect(header("Authorization", "Bearer service-role-secret"))
                .andRespond(withSuccess("{\"Key\":\"" + BUCKET + "/" + expectedKey + "\"}", MediaType.APPLICATION_JSON));

        server.expect(requestTo(SUPABASE_URL + "/storage/v1/object/sign/" + BUCKET + "/" + expectedKey))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"signedURL\":\"/object/sign/" + BUCKET + "/" + expectedKey + "?token=read-tok\"}",
                        MediaType.APPLICATION_JSON));

        String cleanKey = "uploads/7/" + dsId + "/v1.csv";
        server.expect(requestTo(SUPABASE_URL + "/storage/v1/object/upload/sign/" + BUCKET + "/" + cleanKey))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"url\":\"/object/upload/sign/" + BUCKET + "/" + cleanKey + "?token=put-tok\",\"token\":\"put-tok\"}",
                        MediaType.APPLICATION_JSON));

        MockMultipartFile file = new MockMultipartFile(
                "file", "sales.csv", "text/csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));
        svc.writeVersionFile(7L, dsId, 0, file);

        String readUrl = svc.createSignedVersionReadUrl(7L, dsId, "v0.csv");
        String writeUrl = svc.createSignedVersionWriteUrl(7L, dsId, "v1.csv");

        assertEquals(SUPABASE_URL + "/storage/v1/object/sign/" + BUCKET + "/" + expectedKey + "?token=read-tok", readUrl);
        assertEquals(SUPABASE_URL + "/storage/v1/object/upload/sign/" + BUCKET + "/" + cleanKey + "?token=put-tok", writeUrl);
        server.verify();
    }

    @Test
    void mapsMissingObjectsAndDeletesDatasetAndReportObjects() throws Exception {
        MockRestServiceServer[] holder = new MockRestServiceServer[1];
        SupabaseStorageService svc = createGateway(holder);
        MockRestServiceServer server = holder[0];

        UUID dsId = UUID.randomUUID();
        byte[] pdfBytes = "%PDF-1.4 sample".getBytes(StandardCharsets.US_ASCII);

        server.expect(requestTo(SUPABASE_URL + "/storage/v1/object/" + BUCKET + "/reports/9/12.pdf"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-upsert", "false"))
                .andRespond(withSuccess("{\"Key\":\"" + BUCKET + "/reports/9/12.pdf\"}", MediaType.APPLICATION_JSON));

        server.expect(requestTo(SUPABASE_URL + "/storage/v1/object/" + BUCKET + "/reports/9/12.pdf"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(pdfBytes, MediaType.APPLICATION_PDF));

        server.expect(requestTo(SUPABASE_URL + "/storage/v1/object/" + BUCKET + "/reports/9/99.pdf"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withResourceNotFound());

        server.expect(requestTo(SUPABASE_URL + "/storage/v1/object/" + BUCKET))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(content().json("{\"prefixes\":[\"uploads/9/" + dsId + "/v0.csv\"]}"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        server.expect(requestTo(SUPABASE_URL + "/storage/v1/object/" + BUCKET))
                .andExpect(method(HttpMethod.DELETE))
                .andRespond(withServerError());

        svc.writeReportPdfAtomically(9L, 12L, pdfBytes);
        assertArrayEquals(pdfBytes, svc.readReportPdf(9L, 12L));

        ApiException missingPdf = assertThrows(ApiException.class, () -> svc.readReportPdf(9L, 99L));
        assertEquals("REPORT_FILE_MISSING", missingPdf.getCode());

        svc.deleteDatasetVersionFilesStrict(9L, dsId, Set.of("v0.csv"));
        assertThrows(IOException.class, () -> svc.deleteReportPdf(9L, 12L));
        server.verify();
    }

    @Test
    void analyticsClientForwardsSignedUrlsAndIgnoresNullStorageRootInCloudMode() {
        MockRestServiceServer[] storageHolder = new MockRestServiceServer[1];
        SupabaseStorageService storage = createGateway(storageHolder);
        MockRestServiceServer storageServer = storageHolder[0];

        RestClient.Builder analyticsBuilder = RestClient.builder()
                .baseUrl("https://analytics.example")
                .defaultHeader("X-Internal-Key", "internal-secret");
        MockRestServiceServer analyticsServer = MockRestServiceServer.bindTo(analyticsBuilder).build();

        UUID dsId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        String v0Key = "uploads/5/" + dsId + "/v0.csv";
        String v1Key = "uploads/5/" + dsId + "/v1.csv";

        analyticsServer.expect(requestTo("https://analytics.example/internal/v1/health"))
                .andRespond(withSuccess(
                        "{\"status\":\"UP\",\"storageMode\":\"url\",\"storageRoot\":null}",
                        MediaType.APPLICATION_JSON));

        storageServer.expect(requestTo(SUPABASE_URL + "/storage/v1/object/sign/" + BUCKET + "/" + v0Key))
                .andRespond(withSuccess(
                        "{\"signedURL\":\"/object/sign/" + BUCKET + "/" + v0Key + "?token=r1\"}",
                        MediaType.APPLICATION_JSON));
        analyticsServer.expect(requestTo("https://analytics.example/internal/v1/datasets/" + dsId + "/profile"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("source_url")))
                .andRespond(withSuccess(
                        """
                        {"datasetId":"%s","datasetVersion":0,"rowCount":2,"columnCount":1,"duplicateCount":0,"memoryBytes":100,"encoding":"utf-8","delimiter":",","typeSummary":{"NUMERIC":1},"columns":[],"preview":{"columns":["a"],"rows":[],"page":0,"size":25,"totalRows":2,"totalPages":1}}
                        """.formatted(dsId),
                        MediaType.APPLICATION_JSON));

        storageServer.expect(requestTo(SUPABASE_URL + "/storage/v1/object/sign/" + BUCKET + "/" + v0Key))
                .andRespond(withSuccess(
                        "{\"signedURL\":\"/object/sign/" + BUCKET + "/" + v0Key + "?token=r2\"}",
                        MediaType.APPLICATION_JSON));
        storageServer.expect(requestTo(SUPABASE_URL + "/storage/v1/object/upload/sign/" + BUCKET + "/" + v1Key))
                .andRespond(withSuccess(
                        "{\"url\":\"/object/upload/sign/" + BUCKET + "/" + v1Key + "?token=w1\"}",
                        MediaType.APPLICATION_JSON));
        analyticsServer.expect(requestTo("https://analytics.example/internal/v1/datasets/" + dsId + "/clean"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("source_url")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("target_upload_url")))
                .andRespond(withSuccess(
                        """
                        {"datasetId":"%s","sourceVersion":0,"newVersion":1,"storedName":"v1.csv","sizeBytes":80,"rowsBefore":2,"rowsAfter":2,"columnsBefore":1,"columnsAfter":1,"missingCellsBefore":0,"missingCellsAfter":0,"duplicateRowsBefore":0,"duplicateRowsAfter":0,"operationLogs":[],"columnChanges":[],"operationsApplied":[],"profile":{"datasetId":"%s","datasetVersion":1,"rowCount":2,"columnCount":1,"duplicateCount":0,"memoryBytes":80,"encoding":"utf-8","delimiter":",","typeSummary":{"NUMERIC":1},"columns":[],"preview":{"columns":["a"],"rows":[],"page":0,"size":25,"totalRows":2,"totalPages":1}}}
                        """.formatted(dsId, dsId),
                        MediaType.APPLICATION_JSON));

        AnalyticsClient client = new AnalyticsClient(analyticsBuilder.build(), storage);
        Map<String, Object> health = client.checkHealth();
        assertEquals("url", health.get("storageMode"));

        InternalProfileResponse prof = client.profileDataset(dsId, 5L, 0);
        assertEquals(2, prof.rowCount());

        InternalCleanResponse cleaned = client.cleanDataset(
                dsId, 5L, 0, "v0.csv", 1, "v1.csv", opId, 27, List.of(Map.of("type", "remove_duplicates")));
        assertEquals(1, cleaned.newVersion());
        assertTrue(storage.isCloudStorage());

        storageServer.verify();
        analyticsServer.verify();
    }
}
