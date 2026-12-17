package com.insightflow.dataset.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record EdaRequest(
        @Min(0) Integer version,
        @Pattern(regexp = "pearson|spearman", message = "correlationMethod must be pearson or spearman.")
                String correlationMethod,
        @Size(max = 20) List<@Valid FilterRuleDto> filters) {}
