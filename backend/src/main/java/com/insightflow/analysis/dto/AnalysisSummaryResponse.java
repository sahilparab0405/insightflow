package com.insightflow.analysis.dto;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import java.time.Instant;
import java.util.UUID;

public record AnalysisSummaryResponse(
        Long id,
        UUID datasetId,
        String datasetFilename,
        int datasetVersion,
        AnalysisType type,
        AnalysisStatus status,
        String errorMessage,
        Instant startedAt,
        Instant finishedAt) {

    public static AnalysisSummaryResponse from(Analysis analysis) {
        return new AnalysisSummaryResponse(
                analysis.getId(),
                analysis.getDataset().getId(),
                analysis.getDataset().getOriginalFilename(),
                analysis.getDatasetVersion(),
                analysis.getType(),
                analysis.getStatus(),
                analysis.getErrorMessage(),
                analysis.getStartedAt(),
                analysis.getFinishedAt());
    }
}
