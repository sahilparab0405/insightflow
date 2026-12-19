package com.insightflow.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ProductionSecretValidatorTest {

    @Test
    void skipsValidationWhenDisabledForLocalDevelopment() {
        ProductionSecretValidator validator = new ProductionSecretValidator(
                false,
                "change-me-local-jwt-secret-key-at-least-64-characters-long-for-hs256",
                "change-me-local-internal-key-min-32-chars");
        assertDoesNotThrow(validator::validate);
    }

    @Test
    void failsFastWhenProductionSecretsAreDefaultOrShort() {
        assertThrows(
                IllegalStateException.class,
                () -> new ProductionSecretValidator(
                        true,
                        "change-me-local-jwt-secret-key-at-least-64-characters-long-for-hs256",
                        "valid-production-internal-key-at-least-32-characters")
                        .validate());

        assertThrows(
                IllegalStateException.class,
                () -> new ProductionSecretValidator(
                        true,
                        "valid-production-jwt-secret-key-at-least-32-bytes",
                        "change-me-local-internal-key-min-32-chars")
                        .validate());

        assertThrows(
                IllegalStateException.class,
                () -> new ProductionSecretValidator(
                        true,
                        "too-short",
                        "valid-production-internal-key-at-least-32-characters")
                        .validate());

        assertDoesNotThrow(() -> new ProductionSecretValidator(
                true,
                "valid-production-jwt-secret-key-at-least-32-bytes",
                "valid-production-internal-key-at-least-32-characters")
                .validate());
    }
}
