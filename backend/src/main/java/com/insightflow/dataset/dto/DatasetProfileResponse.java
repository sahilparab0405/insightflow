package com.insightflow.dataset.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record DatasetProfileResponse(
        UUID datasetId,
        int datasetVersion,
        String originalFilename,
        Integer rowCount,
        Integer columnCount,
        Integer duplicateCount,
        Long memoryBytes,
        String encoding,
        String delimiter,
        Map<String, Integer> typeSummary,
        List<DatasetColumnProfileDto> columns) {

    public record DatasetColumnProfileDto(
            String name,
            int position,
            String detectedType,
            int missingCount,
            int uniqueCount,
            boolean isIdLike) {}
}
