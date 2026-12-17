package com.insightflow.dataset.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ChartRequest(
        @Min(0) Integer version,
        @NotBlank
                @Pattern(
                        regexp = "bar|line|histogram|scatter|pie|donut|box",
                        message = "Unsupported chartType.")
                String chartType,
        @NotBlank @Size(max = 255) String xColumn,
        @Size(max = 255) String yColumn,
        @Pattern(regexp = "count|sum|mean|min|max", message = "Unsupported aggregation.")
                String aggregation,
        @Min(5) @Max(50) Integer bins,
        @Size(max = 20) List<@Valid FilterRuleDto> filters) {}
