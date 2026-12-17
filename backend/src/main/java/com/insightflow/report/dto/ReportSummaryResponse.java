package com.insightflow.report.dto;

import com.insightflow.report.Report;
import java.time.Instant;
import java.util.UUID;

public record ReportSummaryResponse(
        Long id,
        UUID datasetId,
        String datasetName,
        int datasetVersion,
        Long analysisId,
        String fileName,
        long sizeBytes,
        Instant createdAt) {

    public static ReportSummaryResponse from(Report report) {
        return new ReportSummaryResponse(
                report.getId(),
                report.getDataset().getId(),
                report.getDataset().getOriginalFilename(),
                report.getDatasetVersion(),
                report.getAnalysis() != null ? report.getAnalysis().getId() : null,
                report.getFileName(),
                report.getSizeBytes(),
                report.getCreatedAt());
    }
}
