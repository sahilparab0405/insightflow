package com.insightflow.report;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.client.AnalyticsClient;
import com.insightflow.common.ApiException;
import com.insightflow.common.StorageService;
import com.insightflow.dataset.Dataset;
import com.insightflow.dataset.DatasetService;
import com.insightflow.dataset.DatasetVersion;
import com.insightflow.dataset.dto.FilterRuleDto;
import com.insightflow.report.dto.CreateReportRequest;
import com.insightflow.report.dto.ReportSummaryResponse;
import com.insightflow.report.dto.SummaryExportRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ReportService {

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private final DatasetService datasetService;
    private final AnalysisRepository analysisRepository;
    private final ReportRepository reportRepository;
    private final ReportTransactionHelper reportTxHelper;
    private final AnalyticsClient analyticsClient;
    private final StorageService storageService;
    private final long maxFileSizeBytes;

    public record ExportedSummaryPayload(byte[] bytes, MediaType mediaType, String safeDownloadFilename) {}

    public record DownloadedReportPayload(byte[] bytes, String safeDownloadFilename) {}

    public ReportService(
            DatasetService datasetService,
            AnalysisRepository analysisRepository,
            ReportRepository reportRepository,
            ReportTransactionHelper reportTxHelper,
            AnalyticsClient analyticsClient,
            StorageService storageService,
            @Value("${insightflow.upload.max-file-size-bytes:26214400}") long maxFileSizeBytes) {
        this.datasetService = datasetService;
        this.analysisRepository = analysisRepository;
        this.reportRepository = reportRepository;
        this.reportTxHelper = reportTxHelper;
        this.analyticsClient = analyticsClient;
        this.storageService = storageService;
        this.maxFileSizeBytes = maxFileSizeBytes;
    }

    public ReportSummaryResponse createReport(UUID datasetId, Long userId, CreateReportRequest request) {
        datasetService.requireRecoveryReady();
        Dataset dataset = datasetService.requireOwnedReadyDataset(datasetId, userId);
        Integer requestedVersion = request != null ? request.datasetVersion() : null;
        DatasetVersion version = datasetService.resolveReadyVersionEntity(dataset, requestedVersion);

        boolean includeInsights = request == null || request.includeInsights() == null || request.includeInsights();
        List<FilterRuleDto> requestedFilters =
                (request != null && request.filters() != null) ? request.filters() : List.of();

        Long matchedAnalysisId = includeInsights
                ? findMatchingCompletedInsightsAnalysisId(datasetId, version.getVersionNumber(), requestedFilters)
                : null;

        byte[] pdfBytes = analyticsClient.generateReportPdf(
                datasetId,
                userId,
                version.getVersionNumber(),
                version.getStoredName(),
                dataset.getOriginalFilename(),
                request);

        validatePdfBytes(pdfBytes);

        String baseName = buildBaseFilename(dataset.getOriginalFilename());
        String displayFileName = sanitizeAttachmentFilename(
                baseName + "-v" + version.getVersionNumber() + "-report.pdf",
                "insightflow-report-v" + version.getVersionNumber() + ".pdf");

        return reportTxHelper.saveAndWriteReportPdf(
                datasetId,
                userId,
                version.getVersionNumber(),
                matchedAnalysisId,
                displayFileName,
                pdfBytes);
    }

    public ExportedSummaryPayload exportSummary(UUID datasetId, Long userId, SummaryExportRequest request) {
        datasetService.requireRecoveryReady();
        Dataset dataset = datasetService.requireOwnedReadyDataset(datasetId, userId);
        DatasetVersion version = datasetService.resolveReadyVersionEntity(dataset, request.datasetVersion());

        byte[] bytes = analyticsClient.exportSummary(
                datasetId,
                userId,
                version.getVersionNumber(),
                version.getStoredName(),
                dataset.getOriginalFilename(),
                request);

        if (bytes == null || bytes.length == 0) {
            throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    "ANALYTICS_ERROR",
                    "Analytics service returned an empty export payload.");
        }
        if (bytes.length > maxFileSizeBytes) {
            throw new ApiException(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "EXPORT_TOO_LARGE",
                    "Generated summary export exceeds the 25 MB size limit.");
        }

        String ext = "json".equalsIgnoreCase(request.format()) ? "json" : "csv";
        MediaType mediaType = "json".equals(ext)
                ? new MediaType("application", "json", StandardCharsets.UTF_8)
                : new MediaType("text", "csv", StandardCharsets.UTF_8);
        String baseName = buildBaseFilename(dataset.getOriginalFilename());
        String downloadName = sanitizeAttachmentFilename(
                baseName + "-v" + version.getVersionNumber() + "-summary." + ext,
                "insightflow-summary-v" + version.getVersionNumber() + "." + ext);

        return new ExportedSummaryPayload(bytes, mediaType, downloadName);
    }

    @Transactional(readOnly = true)
    public Page<ReportSummaryResponse> listReports(Long userId, UUID datasetId, int page, int size) {
        if (datasetId != null) {
            datasetService.requireOwnedDataset(datasetId, userId);
        }
        int clampedSize = Math.min(Math.max(size, 1), 100);
        return reportRepository.findSummaryPage(userId, datasetId, PageRequest.of(Math.max(page, 0), clampedSize));
    }

    @Transactional(readOnly = true)
    public ReportSummaryResponse getReport(Long reportId, Long userId) {
        Report report = reportRepository
                .findByIdAndUserId(reportId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Report not found."));
        return ReportSummaryResponse.from(report);
    }

    @Transactional(readOnly = true)
    public DownloadedReportPayload downloadReport(Long reportId, Long userId) {
        datasetService.requireRecoveryReady();
        Report report = reportRepository
                .findByIdAndUserId(reportId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Report not found."));

        Path filePath;
        try {
            filePath = storageService.resolveReportFilePath(userId, report.getId());
        } catch (IOException ex) {
            log.error(
                    "Failed to resolve PDF storage path for reportId={} userId={} datasetId={} version={}: {}",
                    report.getId(),
                    userId,
                    report.getDataset().getId(),
                    report.getDatasetVersion(),
                    ex.getMessage());
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "REPORT_FILE_MISSING",
                    "Report PDF file could not be accessed in storage.");
        }

        if (!Files.isRegularFile(filePath)) {
            log.error(
                    "Report PDF unexpectedly missing on disk: reportId={} userId={} datasetId={} datasetVersion={}",
                    report.getId(),
                    userId,
                    report.getDataset().getId(),
                    report.getDatasetVersion());
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "REPORT_FILE_MISSING",
                    "Report PDF file is unexpectedly missing from storage.");
        }

        try {
            byte[] pdfBytes = Files.readAllBytes(filePath);
            String downloadName = sanitizeAttachmentFilename(
                    report.getFileName(),
                    "insightflow-report-v" + report.getDatasetVersion() + ".pdf");
            return new DownloadedReportPayload(pdfBytes, downloadName);
        } catch (IOException ex) {
            log.error(
                    "Failed to read report PDF bytes for reportId={} userId={} datasetId={} version={}: {}",
                    report.getId(),
                    userId,
                    report.getDataset().getId(),
                    report.getDatasetVersion(),
                    ex.getMessage());
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "REPORT_FILE_MISSING",
                    "Failed to read report PDF file from storage.");
        }
    }

    private Long findMatchingCompletedInsightsAnalysisId(
            UUID datasetId, int versionNumber, List<FilterRuleDto> requestedFilters) {
        List<Map<String, Object>> normalizedRequested = normalizeFilterList(requestedFilters);
        List<Analysis> candidates =
                analysisRepository.findByDatasetIdAndDatasetVersionAndTypeAndStatusOrderByStartedAtDescIdDesc(
                        datasetId, versionNumber, AnalysisType.INSIGHTS, AnalysisStatus.COMPLETED);

        for (Analysis candidate : candidates) {
            Object storedFiltersRaw = candidate.getParametersJson() != null
                    ? candidate.getParametersJson().get("filters")
                    : null;
            List<Map<String, Object>> normalizedCandidate = normalizeStoredFilters(storedFiltersRaw);
            if (normalizedRequested.equals(normalizedCandidate)) {
                return candidate.getId();
            }
        }
        return null;
    }

    private List<Map<String, Object>> normalizeFilterList(List<FilterRuleDto> rules) {
        if (rules == null || rules.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>(rules.size());
        for (FilterRuleDto r : rules) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("column", r.column());
            m.put("operator", r.operator());
            m.put("value", r.value());
            if (r.valueTo() != null && !r.valueTo().isBlank()) {
                m.put("valueTo", r.valueTo());
            }
            result.add(m);
        }
        return result;
    }

    private List<Map<String, Object>> normalizeStoredFilters(Object rawFilters) {
        if (rawFilters == null) {
            return List.of();
        }
        List<FilterRuleDto> dtos = JSON.convertValue(rawFilters, new TypeReference<List<FilterRuleDto>>() {});
        return normalizeFilterList(dtos);
    }

    private void validatePdfBytes(byte[] pdfBytes) {
        if (pdfBytes == null || pdfBytes.length < PDF_MAGIC.length) {
            throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    "ANALYTICS_ERROR",
                    "Analytics service returned an invalid PDF report payload.");
        }
        if (pdfBytes.length > maxFileSizeBytes) {
            throw new ApiException(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "REPORT_TOO_LARGE",
                    "Generated PDF report exceeds the 25 MB limit.");
        }
        for (int i = 0; i < PDF_MAGIC.length; i++) {
            if (pdfBytes[i] != PDF_MAGIC[i]) {
                throw new ApiException(
                        HttpStatus.BAD_GATEWAY,
                        "ANALYTICS_ERROR",
                        "Analytics service did not return a valid PDF document.");
            }
        }
    }

    private String buildBaseFilename(String originalFilename) {
        String raw = originalFilename == null ? "dataset" : originalFilename;
        if (raw.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            raw = raw.substring(0, raw.length() - 4);
        }
        String clean = raw.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("_+", "_");
        clean = clean.replaceAll("^[._-]+|[._-]+$", "");
        if (clean.isEmpty()) {
            return "dataset";
        }
        return clean.length() > 64 ? clean.substring(0, 64) : clean;
    }

    public static String sanitizeAttachmentFilename(String rawFilename, String fallback) {
        if (rawFilename == null) {
            return fallback;
        }
        String clean = rawFilename
                .replaceAll("[\\r\\n\"/\\\\]", "_")
                .replaceAll("[^A-Za-z0-9._ -]", "_")
                .trim();
        if (clean.isEmpty()) {
            return fallback;
        }
        return clean.length() > 180 ? clean.substring(0, 180) : clean;
    }
}
