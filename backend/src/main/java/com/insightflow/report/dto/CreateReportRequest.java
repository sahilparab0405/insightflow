package com.insightflow.report.dto;

import com.insightflow.dataset.dto.FilterRuleDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CreateReportRequest(
        @Min(0) Integer datasetVersion,
        @Size(max = 200) String title,
        Boolean includeRawStats,
        Boolean includeInsights,
        @Size(max = 4) List<@Valid ReportChartSpecDto> charts,
        @Size(max = 20) List<@Valid FilterRuleDto> filters) {}
