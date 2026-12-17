package com.insightflow.client.dto;

import java.util.List;
import java.util.Map;

public record InternalProfileResponse(
        String datasetId,
        int datasetVersion,
        int rowCount,
        int columnCount,
        int duplicateCount,
        long memoryBytes,
        String encoding,
        String delimiter,
        Map<String, Integer> typeSummary,
        List<InternalColumnProfile> columns,
        InternalPreviewResponse preview) {

    public record InternalColumnProfile(
            String name,
            int position,
            String detectedType,
            int missingCount,
            int uniqueCount,
            boolean isIdLike) {}
}
