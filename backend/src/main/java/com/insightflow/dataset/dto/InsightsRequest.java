package com.insightflow.dataset.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;

public record InsightsRequest(
        @Min(0) Integer version,
        @Size(max = 20) List<@Valid FilterRuleDto> filters) {}
