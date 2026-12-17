package com.insightflow.common;

import java.time.Instant;
import java.util.List;

public record ApiError(
        Instant timestamp,
        int status,
        String code,
        String message,
        List<String> details) {

    public static ApiError of(int status, String code, String message, List<String> details) {
        return new ApiError(
                Instant.now(),
                status,
                code,
                message,
                details == null ? List.of() : List.copyOf(details));
    }
}
