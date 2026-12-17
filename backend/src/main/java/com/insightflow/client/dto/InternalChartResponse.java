package com.insightflow.client.dto;

import java.util.List;
import java.util.Map;

public record InternalChartResponse(
        String datasetId,
        int datasetVersion,
        String chartType,
        String xColumn,
        String yColumn,
        String aggregation,
        int totalRowsBeforeFilter,
        int filteredRowCount,
        int excludedMissingCount,
        String bucketGranularity,
        Integer originalDistinctPoints,
        int returnedPoints,
        boolean sampled,
        Integer totalMatchingPoints,
        List<Map<String, Object>> data,
        List<BoxSummary> boxSummaries) {

    public record BoxSummary(
            String group,
            int count,
            double min,
            double q1,
            double median,
            double q3,
            double max,
            double iqr,
            int outlierCount,
            List<Double> outliers) {}
}
