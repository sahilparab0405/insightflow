package com.insightflow.client.dto;

import java.util.List;
import java.util.Map;

public record InternalInsightsResponse(
        String datasetId,
        int datasetVersion,
        int totalRowsBeforeFilter,
        int filteredRowCount,
        List<String> excludedIdColumns,
        List<InternalInsightItem> insights) {

    public record InternalInsightItem(
            String type,
            String severity,
            String title,
            String description,
            List<String> columns,
            Map<String, Object> evidence,
            String suggestion) {}
}
