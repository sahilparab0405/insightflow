package com.insightflow.analysis;

import com.insightflow.analysis.dto.AnalysisSummaryResponse;
import com.insightflow.auth.UserPrincipal;
import com.insightflow.dataset.DatasetService;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/analyses")
public class AnalysisController {

    private final AnalysisRepository analysisRepository;
    private final DatasetService datasetService;

    public AnalysisController(AnalysisRepository analysisRepository, DatasetService datasetService) {
        this.analysisRepository = analysisRepository;
        this.datasetService = datasetService;
    }

    @GetMapping
    public Page<AnalysisSummaryResponse> listAnalyses(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(required = false) UUID datasetId,
            @RequestParam(required = false) AnalysisType type,
            @RequestParam(required = false) AnalysisStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        int clampedSize = Math.min(Math.max(size, 1), 100);
        PageRequest pageable = PageRequest.of(Math.max(page, 0), clampedSize);
        if (datasetId != null) {
            datasetService.requireOwnedDataset(datasetId, principal.getId());
        }
        return analysisRepository.findSummaryPage(principal.getId(), datasetId, type, status, pageable);
    }
}
