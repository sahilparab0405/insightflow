package com.insightflow.client.dto;

import java.util.List;

public record InternalEdaResponse(
        String datasetId,
        int datasetVersion,
        int totalRowsBeforeFilter,
        int filteredRowCount,
        int columnCount,
        int duplicateRowCount,
        List<String> excludedIdColumns,
        List<NumericStat> numericStats,
        List<CategoricalStat> categoricalStats,
        List<DistributionItem> distributions,
        CorrelationMatrix correlation) {

    public record NumericStat(
            String column,
            int count,
            int missingCount,
            double missingPercent,
            Double mean,
            Double median,
            Double mode,
            Double min,
            Double max,
            Double stdDev,
            Double q1,
            Double q2,
            Double q3,
            Double iqr,
            Double skewness,
            Double lowerFence,
            Double upperFence,
            int outlierCount,
            double outlierPercent,
            List<Double> extremeSamples,
            String note) {}

    public record CategoryCount(String value, int count, double percent) {}

    public record CategoricalStat(
            String column,
            String detectedType,
            int count,
            int missingCount,
            double missingPercent,
            int uniqueCount,
            String mode,
            List<CategoryCount> topCategories) {}

    public record HistogramBin(String label, double binStart, double binEnd, int count) {}

    public record DistributionItem(
            String column,
            String detectedType,
            String kind,
            List<HistogramBin> bins,
            List<CategoryCount> categories) {}

    public record ExcludedCorrelationColumn(String column, String reason) {}

    public record CorrelationMatrix(
            String method,
            List<String> columns,
            List<List<Double>> matrix,
            boolean truncated,
            List<ExcludedCorrelationColumn> excludedColumns) {}
}
