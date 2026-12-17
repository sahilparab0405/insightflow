package com.insightflow.dataset.dto;

import com.insightflow.dataset.DatasetStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record DatasetVersionSummaryDto(
        int versionNumber,
        Integer parentVersion,
        DatasetStatus status,
        String storedName,
        long sizeBytes,
        Integer rowCount,
        Integer columnCount,
        List<Map<String, Object>> operations,
        Instant createdAt,
        boolean active) {}
