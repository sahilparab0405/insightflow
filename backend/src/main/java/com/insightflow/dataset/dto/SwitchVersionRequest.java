package com.insightflow.dataset.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record SwitchVersionRequest(@NotNull @Min(0) Integer version) {}
