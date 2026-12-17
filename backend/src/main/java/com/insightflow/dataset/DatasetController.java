package com.insightflow.dataset;

import com.insightflow.auth.UserPrincipal;
import com.insightflow.client.dto.InternalChartResponse;
import com.insightflow.client.dto.InternalCleanResponse;
import com.insightflow.client.dto.InternalEdaResponse;
import com.insightflow.client.dto.InternalPreviewResponse;
import com.insightflow.dataset.dto.ChartRequest;
import com.insightflow.dataset.dto.CleanDatasetRequest;
import com.insightflow.dataset.dto.DatasetProfileResponse;
import com.insightflow.dataset.dto.DatasetSummaryResponse;
import com.insightflow.dataset.dto.DatasetVersionSummaryDto;
import com.insightflow.dataset.dto.EdaRequest;
import com.insightflow.dataset.dto.InsightsRequest;
import com.insightflow.dataset.dto.InsightsResponse;
import com.insightflow.dataset.dto.SwitchVersionRequest;
import com.insightflow.report.ReportService;
import com.insightflow.report.dto.CreateReportRequest;
import com.insightflow.report.dto.ReportSummaryResponse;
import com.insightflow.report.dto.SummaryExportRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/datasets")
@Validated
public class DatasetController {

    private final DatasetService datasetService;
    private final ReportService reportService;

    public DatasetController(DatasetService datasetService, ReportService reportService) {
        this.datasetService = datasetService;
        this.reportService = reportService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DatasetSummaryResponse> uploadDataset(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestPart("file") MultipartFile file) {
        DatasetSummaryResponse response = datasetService.uploadDataset(principal.getId(), file);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public Page<DatasetSummaryResponse> listDatasets(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "created_desc") String sort) {
        return datasetService.listDatasets(principal.getId(), page, size, search, sort);
    }

    @GetMapping("/{id}")
    public DatasetSummaryResponse getDataset(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @RequestParam(required = false) Integer version) {
        return datasetService.getDataset(id, principal.getId(), version);
    }

    @GetMapping("/{id}/versions")
    public List<DatasetVersionSummaryDto> listVersions(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id) {
        return datasetService.listVersions(id, principal.getId());
    }

    @PatchMapping("/{id}/active-version")
    public DatasetSummaryResponse switchActiveVersion(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody SwitchVersionRequest request) {
        return datasetService.switchActiveVersion(id, principal.getId(), request.version());
    }

    @GetMapping("/{id}/preview")
    public InternalPreviewResponse getPreview(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @RequestParam(required = false) Integer version,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return datasetService.getPreview(id, principal.getId(), version, page, size);
    }

    @GetMapping("/{id}/profile")
    public DatasetProfileResponse getProfile(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @RequestParam(required = false) Integer version) {
        return datasetService.getProfile(id, principal.getId(), version);
    }

    @PostMapping("/{id}/clean")
    public ResponseEntity<InternalCleanResponse> cleanDataset(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody CleanDatasetRequest request) {
        InternalCleanResponse response = datasetService.cleanDataset(id, principal.getId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/{id}/eda")
    public InternalEdaResponse runEda(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) EdaRequest request) {
        return datasetService.runEda(id, principal.getId(), request);
    }

    @PostMapping("/{id}/charts")
    public InternalChartResponse generateChart(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody ChartRequest request) {
        return datasetService.generateChart(id, principal.getId(), request);
    }

    @PostMapping("/{id}/insights")
    public InsightsResponse generateInsights(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) InsightsRequest request) {
        return datasetService.generateInsights(id, principal.getId(), request);
    }

    @GetMapping("/{id}/insights")
    public InsightsResponse getInsights(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @RequestParam(required = false) @Min(0) Integer version) {
        return datasetService.getInsights(id, principal.getId(), version);
    }

    @PostMapping("/{id}/reports")
    public ResponseEntity<ReportSummaryResponse> generateReport(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) CreateReportRequest request) {
        ReportSummaryResponse created = reportService.createReport(id, principal.getId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/{id}/exports/summary")
    public ResponseEntity<byte[]> exportSummary(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody SummaryExportRequest request) {
        ReportService.ExportedSummaryPayload exported =
                reportService.exportSummary(id, principal.getId(), request);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(exported.mediaType());
        headers.setContentLength(exported.bytes().length);
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(exported.safeDownloadFilename()).build());
        headers.set("X-Content-Type-Options", "nosniff");
        return ResponseEntity.ok().headers(headers).body(exported.bytes());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteDataset(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id) {
        datasetService.deleteDataset(id, principal.getId());
        return ResponseEntity.noContent().build();
    }
}
