package com.insightflow.dashboard;

import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.analysis.AnalysisStatus;
import com.insightflow.analysis.AnalysisType;
import com.insightflow.analysis.Insight;
import com.insightflow.analysis.InsightRepository;
import com.insightflow.analysis.InsightSeverity;
import com.insightflow.analysis.dto.AnalysisSummaryResponse;
import com.insightflow.dashboard.dto.DashboardSummaryResponse;
import com.insightflow.dashboard.dto.DashboardSummaryResponse.AnalysisTypeCountDto;
import com.insightflow.dashboard.dto.DashboardSummaryResponse.InsightSeverityBreakdownDto;
import com.insightflow.dashboard.dto.DashboardSummaryResponse.RecentDatasetDto;
import com.insightflow.dashboard.dto.DashboardSummaryResponse.RecentInsightDto;
import com.insightflow.dataset.DatasetRepository;
import com.insightflow.dataset.DatasetStatus;
import com.insightflow.report.ReportRepository;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DashboardService {

    private static final int RECENT_LIMIT = 5;

    private final DatasetRepository datasetRepository;
    private final AnalysisRepository analysisRepository;
    private final InsightRepository insightRepository;
    private final ReportRepository reportRepository;

    public DashboardService(
            DatasetRepository datasetRepository,
            AnalysisRepository analysisRepository,
            InsightRepository insightRepository,
            ReportRepository reportRepository) {
        this.datasetRepository = datasetRepository;
        this.analysisRepository = analysisRepository;
        this.insightRepository = insightRepository;
        this.reportRepository = reportRepository;
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getSummary(Long userId) {
        long totalDatasets = datasetRepository.countByUserIdAndStatus(userId, DatasetStatus.READY);
        long totalRecords = datasetRepository.sumRowCountByUserIdAndStatus(userId, DatasetStatus.READY);
        long totalAnalyses = analysisRepository.countByUserIdAndStatus(userId, AnalysisStatus.COMPLETED);
        long totalReports = reportRepository.countByUserId(userId);

        Map<AnalysisType, Long> typeCounts = new EnumMap<>(AnalysisType.class);
        for (AnalysisType type : AnalysisType.values()) {
            typeCounts.put(type, 0L);
        }
        for (Object[] row : analysisRepository.countTypeBreakdownByUserIdAndStatus(userId, AnalysisStatus.COMPLETED)) {
            AnalysisType type = (AnalysisType) row[0];
            long count = ((Number) row[1]).longValue();
            typeCounts.put(type, count);
        }
        List<AnalysisTypeCountDto> analysisBreakdown = new ArrayList<>(AnalysisType.values().length);
        for (AnalysisType type : AnalysisType.values()) {
            analysisBreakdown.add(new AnalysisTypeCountDto(type, typeCounts.get(type)));
        }

        List<Long> latestActiveInsightAnalysisIds = analysisRepository.findLatestActiveInsightAnalysisIds(userId);
        long criticalCount = 0L;
        long warningCount = 0L;
        long infoCount = 0L;
        List<RecentInsightDto> recentInsights = List.of();

        if (!latestActiveInsightAnalysisIds.isEmpty()) {
            for (Object[] row : insightRepository.countSeverityByAnalysisIds(latestActiveInsightAnalysisIds)) {
                InsightSeverity sev = (InsightSeverity) row[0];
                long count = ((Number) row[1]).longValue();
                if (sev == InsightSeverity.CRITICAL) {
                    criticalCount = count;
                } else if (sev == InsightSeverity.WARNING) {
                    warningCount = count;
                } else if (sev == InsightSeverity.INFO) {
                    infoCount = count;
                }
            }
            List<Insight> topInsights = insightRepository.findRecentByAnalysisIds(
                    latestActiveInsightAnalysisIds, PageRequest.of(0, RECENT_LIMIT));
            recentInsights = topInsights.stream().map(RecentInsightDto::from).toList();
        }

        long totalInsights = criticalCount + warningCount + infoCount;
        InsightSeverityBreakdownDto severityBreakdown =
                new InsightSeverityBreakdownDto(criticalCount, warningCount, infoCount);

        List<RecentDatasetDto> recentDatasets = datasetRepository.findRecentReadyDatasets(
                userId, DatasetStatus.READY, PageRequest.of(0, RECENT_LIMIT));
        List<AnalysisSummaryResponse> recentAnalyses = analysisRepository.findRecentSummaries(
                userId, PageRequest.of(0, RECENT_LIMIT));

        return new DashboardSummaryResponse(
                totalDatasets,
                totalRecords,
                totalAnalyses,
                totalInsights,
                totalReports,
                analysisBreakdown,
                severityBreakdown,
                recentDatasets,
                recentAnalyses,
                recentInsights);
    }
}
