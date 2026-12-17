package com.insightflow.report.dto;

import com.insightflow.dataset.dto.FilterRuleDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record SummaryExportRequest(
        @NotBlank
                @Pattern(regexp = "csv|json", message = "Format must be 'csv' or 'json'.")
                String format,
        @Min(0) Integer datasetVersion,
        @Size(max = 20) List<@Valid FilterRuleDto> filters) {}
