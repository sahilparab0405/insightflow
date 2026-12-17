package com.insightflow.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.insightflow.common.ApiException;
import com.insightflow.common.StorageService;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class AnalyticsClientTest {

    @TempDir
    Path tempStorage;

    @Test
    void detectsStorageRootMismatchOnHealthCheck() {
        StorageService storageService = new StorageService(tempStorage.toString());
        RestClient.Builder builder = RestClient.builder().baseUrl("http://127.0.0.1:8001")
                .defaultHeader("X-Internal-Key", "secret");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("http://127.0.0.1:8001/internal/v1/health"))
                .andExpect(header("X-Internal-Key", "secret"))
                .andRespond(withSuccess(
                        """
                        {"status":"UP","service":"analytics-service","storageRoot":"C:/completely/different/storage"}
                        """,
                        MediaType.APPLICATION_JSON));

        AnalyticsClient client = new AnalyticsClient(builder.build(), storageService);
        ApiException ex = assertThrows(ApiException.class, client::checkHealth);
        assertEquals("STORAGE_ROOT_MISMATCH", ex.getCode());
        assertEquals(503, ex.getStatus().value());
    }
}
