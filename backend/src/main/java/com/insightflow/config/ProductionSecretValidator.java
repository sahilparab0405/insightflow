package com.insightflow.config;

import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Fails fast on startup when production secret enforcement is enabled and default
 * local fallback secrets are still present.
 */
@Component
public class ProductionSecretValidator {

    private static final String DEFAULT_PREFIX = "change-me-local";

    private final boolean requireProductionSecrets;
    private final String jwtSecret;
    private final String internalApiKey;

    public ProductionSecretValidator(
            @Value("${insightflow.security.require-production-secrets:false}") boolean requireProductionSecrets,
            @Value("${insightflow.jwt.secret:}") String jwtSecret,
            @Value("${insightflow.analytics.internal-key:}") String internalApiKey) {
        this.requireProductionSecrets = requireProductionSecrets;
        this.jwtSecret = jwtSecret;
        this.internalApiKey = internalApiKey;
    }

    @PostConstruct
    public void validate() {
        if (!requireProductionSecrets) {
            return;
        }
        if (jwtSecret == null
                || jwtSecret.isBlank()
                || jwtSecret.startsWith(DEFAULT_PREFIX)
                || jwtSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "JWT_SECRET must be a non-default secret of at least 32 bytes in production.");
        }
        if (internalApiKey == null
                || internalApiKey.isBlank()
                || internalApiKey.startsWith(DEFAULT_PREFIX)
                || internalApiKey.length() < 32) {
            throw new IllegalStateException(
                    "INTERNAL_API_KEY must be a non-default secret of at least 32 characters in production.");
        }
    }
}
