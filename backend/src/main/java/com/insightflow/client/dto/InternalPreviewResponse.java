package com.insightflow.client.dto;

import java.util.List;
import java.util.Map;

public record InternalPreviewResponse(
        List<String> columns,
        List<Map<String, Object>> rows,
        int page,
        int size,
        int totalRows,
        int totalPages) {}
