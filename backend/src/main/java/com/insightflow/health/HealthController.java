package com.insightflow.health;

import com.insightflow.client.AnalyticsClient;
import com.insightflow.common.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    private final AnalyticsClient analyticsClient;

    public HealthController(AnalyticsClient analyticsClient) {
        this.analyticsClient = analyticsClient;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> health() {
        try {
            Map<String, Object> analyticsHealth = analyticsClient.checkHealth();
            return ResponseEntity.ok(Map.of(
                    "status", "UP",
                    "service", "insightflow-backend",
                    "timestamp", Instant.now().toString(),
                    "analyticsService", analyticsHealth));
        } catch (ApiException ex) {
            return ResponseEntity.status(ex.getStatus()).body(Map.of(
                    "timestamp", Instant.now().toString(),
                    "status", ex.getStatus().value(),
                    "code", ex.getCode(),
                    "message", ex.getMessage(),
                    "details", List.of()));
        } catch (RuntimeException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                    "timestamp", Instant.now().toString(),
                    "status", HttpStatus.SERVICE_UNAVAILABLE.value(),
                    "code", "ANALYTICS_UNAVAILABLE",
                    "message", "Analytics service is unreachable.",
                    "details", List.of()));
        }
    }
}
