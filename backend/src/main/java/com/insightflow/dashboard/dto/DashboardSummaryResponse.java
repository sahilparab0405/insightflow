package com.insightflow.dashboard.dto;

import com.insightflow.analysis.AnalysisType;
import com.insightflow.analysis.Insight;
import com.insightflow.analysis.InsightSeverity;
import com.insightflow.analysis.dto.AnalysisSummaryResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DashboardSummaryResponse(
        long totalDatasets,
        long totalRecords,
        long totalAnalyses,
        long totalInsights,
        long totalReports,
        List<AnalysisTypeCountDto> analysisBreakdown,
        InsightSeverityBreakdownDto insightSeverityBreakdown,
        List<RecentDatasetDto> recentDatasets,
        List<AnalysisSummaryResponse> recentAnalyses,
        List<RecentInsightDto> recentInsights) {

    public record AnalysisTypeCountDto(AnalysisType type, long count) {}

    public record InsightSeverityBreakdownDto(long critical, long warning, long info) {}

    public record RecentDatasetDto(
            UUID id,
            String originalFilename,
            int currentVersion,
            Integer rowCount,
            Integer columnCount,
            long sizeBytes,
            Instant createdAt) {}

    public record RecentInsightDto(
            Long id,
            UUID datasetId,
            String datasetFilename,
            int datasetVersion,
            Long analysisId,
            String type,
            InsightSeverity severity,
            String title,
            List<String> columns,
            String suggestion) {

        public static RecentInsightDto from(Insight insight) {
            return new RecentInsightDto(
                    insight.getId(),
                    insight.getDataset().getId(),
                    insight.getDataset().getOriginalFilename(),
                    insight.getDatasetVersion(),
                    insight.getAnalysis().getId(),
                    insight.getType(),
                    insight.getSeverity(),
                    insight.getTitle(),
                    insight.getColumnsJson() != null ? insight.getColumnsJson() : List.of(),
                    insight.getSuggestion());
        }
    }
}
