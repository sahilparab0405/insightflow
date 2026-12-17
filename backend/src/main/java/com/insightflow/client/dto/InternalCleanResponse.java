package com.insightflow.client.dto;

import java.util.List;
import java.util.Map;

public record InternalCleanResponse(
        String datasetId,
        int sourceVersion,
        int newVersion,
        String storedName,
        long sizeBytes,
        int rowsBefore,
        int rowsAfter,
        int columnsBefore,
        int columnsAfter,
        int missingCellsBefore,
        int missingCellsAfter,
        int duplicateRowsBefore,
        int duplicateRowsAfter,
        List<OperationLog> operationLogs,
        List<ColumnChange> columnChanges,
        List<Map<String, Object>> operationsApplied,
        InternalProfileResponse profile) {

    public record OperationLog(
            String operationType,
            int rowsAffected,
            int columnsAffected,
            int cellsModified,
            String message) {}

    public record ColumnChange(
            String name,
            String status,
            String typeBefore,
            String typeAfter,
            int missingBefore,
            Integer missingAfter) {}
}
