package com.insightflow.health;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.auth.JwtAuthenticationFilter;
import com.insightflow.auth.JwtService;
import com.insightflow.client.AnalyticsClient;
import com.insightflow.common.ApiException;
import com.insightflow.config.SecurityConfig;
import com.insightflow.user.UserRepository;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(HealthController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class HealthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AnalyticsClient analyticsClient;

    @MockitoBean
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @Test
    void healthReturnsUpWhenAnalyticsResponds() throws Exception {
        Mockito.when(analyticsClient.checkHealth())
                .thenReturn(Map.of("status", "UP", "service", "analytics-service"));

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.service").value("insightflow-backend"))
                .andExpect(jsonPath("$.analyticsService.status").value("UP"));
    }

    @Test
    void healthReturns503EnvelopeWhenAnalyticsUnavailableOrStorageMismatched() throws Exception {
        Mockito.doThrow(new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "ANALYTICS_UNAVAILABLE",
                        "Analytics service is unreachable."))
                .when(analyticsClient)
                .checkHealth();

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value("ANALYTICS_UNAVAILABLE"));

        Mockito.doThrow(new ApiException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "STORAGE_ROOT_MISMATCH",
                        "Storage mismatch."))
                .when(analyticsClient)
                .checkHealth();

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STORAGE_ROOT_MISMATCH"));
    }
}
