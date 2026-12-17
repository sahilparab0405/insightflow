package com.insightflow.report;

import com.insightflow.auth.UserPrincipal;
import com.insightflow.report.dto.ReportSummaryResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
@Validated
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping
    public Page<ReportSummaryResponse> listReports(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(required = false) UUID datasetId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return reportService.listReports(principal.getId(), datasetId, page, size);
    }

    @GetMapping("/{id}")
    public ReportSummaryResponse getReport(
            @AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
        return reportService.getReport(id, principal.getId());
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<byte[]> downloadReport(
            @AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
        ReportService.DownloadedReportPayload payload = reportService.downloadReport(id, principal.getId());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentLength(payload.bytes().length);
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(payload.safeDownloadFilename()).build());
        headers.set("X-Content-Type-Options", "nosniff");
        return ResponseEntity.ok().headers(headers).body(payload.bytes());
    }
}
