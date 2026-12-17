package com.insightflow.dataset.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record FilterRuleDto(
        @NotBlank @Size(max = 255) String column,
        @NotBlank
                @Pattern(
                        regexp = "equals|not_equals|greater|less|between|in_list|contains|date_range",
                        message = "Unsupported filter operator.")
                String operator,
        @NotBlank @Size(max = 1000) String value,
        @Size(max = 1000) String valueTo) {}
