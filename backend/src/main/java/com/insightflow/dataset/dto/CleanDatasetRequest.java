package com.insightflow.dataset.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CleanDatasetRequest(
        @Min(0) Integer sourceVersion,
        @NotEmpty @Size(max = 25) List<@Valid CleaningOperationDto> operations) {

    public record CleaningOperationDto(
            @NotBlank
                    @Pattern(
                            regexp = "remove_duplicates|trim_whitespace|drop_rows_missing_threshold|drop_columns_missing_threshold|fill_missing_numeric|fill_missing_categorical|convert_column_type",
                            message = "Unsupported cleaning operation type.")
                    String type,
            List<@NotBlank String> subset,
            List<@NotBlank String> columns,
            Double thresholdPercent,
            String column,
            @Pattern(regexp = "mean|median|mode|constant", message = "Unsupported fill strategy.")
                    String strategy,
            Object constantValue,
            @Pattern(regexp = "NUMERIC|DATETIME|BOOLEAN|CATEGORICAL|TEXT", message = "Unsupported targetType.")
                    String targetType,
            @Pattern(regexp = "AUTO_STRICT|DMY|MDY", message = "Unsupported dateFormatPreference.")
                    String dateFormatPreference) {}
}
