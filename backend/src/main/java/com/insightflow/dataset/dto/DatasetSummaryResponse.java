package com.insightflow.dataset.dto;

import com.insightflow.dataset.ColumnType;
import com.insightflow.dataset.Dataset;
import com.insightflow.dataset.DatasetColumn;
import com.insightflow.dataset.DatasetStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DatasetSummaryResponse(
        UUID id,
        String originalFilename,
        long sizeBytes,
        Integer rowCount,
        Integer columnCount,
        DatasetStatus status,
        int currentVersion,
        Instant createdAt,
        List<DatasetColumnDto> columns,
        List<DatasetVersionSummaryDto> versions) {

    public record DatasetColumnDto(
            Long id,
            String name,
            int position,
            ColumnType detectedType,
            int missingCount,
            int uniqueCount) {

        public static DatasetColumnDto from(DatasetColumn col) {
            return new DatasetColumnDto(
                    col.getId(),
                    col.getName(),
                    col.getPosition(),
                    col.getDetectedType(),
                    col.getMissingCount(),
                    col.getUniqueCount());
        }
    }

    public static DatasetSummaryResponse from(Dataset dataset, List<DatasetColumn> columns) {
        return from(dataset, columns, List.of());
    }

    public static DatasetSummaryResponse from(
            Dataset dataset, List<DatasetColumn> columns, List<DatasetVersionSummaryDto> versions) {
        return new DatasetSummaryResponse(
                dataset.getId(),
                dataset.getOriginalFilename(),
                dataset.getSizeBytes(),
                dataset.getRowCount(),
                dataset.getColumnCount(),
                dataset.getStatus(),
                dataset.getCurrentVersion(),
                dataset.getCreatedAt(),
                columns.stream().map(DatasetColumnDto::from).toList(),
                versions);
    }
}
