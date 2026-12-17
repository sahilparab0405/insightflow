package com.insightflow.dataset.dto;

import com.insightflow.analysis.Insight;
import com.insightflow.analysis.InsightSeverity;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record InsightsResponse(
        UUID datasetId,
        int datasetVersion,
        Long analysisId,
        boolean generated,
        Instant generatedAt,
        List<FilterRuleDto> filters,
        List<String> excludedIdColumns,
        List<InsightItemDto> insights) {

    public record InsightItemDto(
            Long id,
            String type,
            InsightSeverity severity,
            String title,
            String description,
            List<String> columns,
            Map<String, Object> evidence,
            String suggestion) {

        public static InsightItemDto from(Insight entity) {
            return new InsightItemDto(
                    entity.getId(),
                    entity.getType(),
                    entity.getSeverity(),
                    entity.getTitle(),
                    entity.getDescription(),
                    entity.getColumnsJson() != null ? entity.getColumnsJson() : List.of(),
                    entity.getEvidenceJson() != null ? entity.getEvidenceJson() : Map.of(),
                    entity.getSuggestion());
        }
    }
}
