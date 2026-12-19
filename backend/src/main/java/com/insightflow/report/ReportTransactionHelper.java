package com.insightflow.report;

import com.insightflow.analysis.Analysis;
import com.insightflow.analysis.AnalysisRepository;
import com.insightflow.common.ApiException;
import com.insightflow.common.StorageGateway;
import com.insightflow.dataset.Dataset;
import com.insightflow.dataset.DatasetRepository;
import com.insightflow.dataset.DatasetStatus;
import com.insightflow.dataset.DatasetVersion;
import com.insightflow.dataset.DatasetVersionRepository;
import com.insightflow.report.dto.ReportSummaryResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Coordinates crash-safe Report persistence and atomic PDF writes using independent
 * PROPAGATION_REQUIRES_NEW transactions so commit failures can be safely reconciled.
 */
@Service
public class ReportTransactionHelper {

    private static final Logger log = LoggerFactory.getLogger(ReportTransactionHelper.class);

    private final DatasetRepository datasetRepository;
    private final DatasetVersionRepository datasetVersionRepository;
    private final AnalysisRepository analysisRepository;
    private final ReportRepository reportRepository;
    private final StorageGateway storageService;
    private final TransactionTemplate writeTxTemplate;
    private final TransactionTemplate reconcileTxTemplate;

    public ReportTransactionHelper(
            DatasetRepository datasetRepository,
            DatasetVersionRepository datasetVersionRepository,
            AnalysisRepository analysisRepository,
            ReportRepository reportRepository,
            StorageGateway storageService,
            PlatformTransactionManager transactionManager) {
        this.datasetRepository = datasetRepository;
        this.datasetVersionRepository = datasetVersionRepository;
        this.analysisRepository = analysisRepository;
        this.reportRepository = reportRepository;
        this.storageService = storageService;

        this.writeTxTemplate = new TransactionTemplate(transactionManager);
        this.writeTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.reconcileTxTemplate = new TransactionTemplate(transactionManager);
        this.reconcileTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.reconcileTxTemplate.setReadOnly(true);
    }

    public ReportSummaryResponse saveAndWriteReportPdf(
            UUID datasetId,
            Long userId,
            int versionNumber,
            Long matchedAnalysisId,
            String safeFileName,
            byte[] pdfBytes) {
        AtomicReference<Long> persistedReportId = new AtomicReference<>();
        AtomicBoolean pdfWritten = new AtomicBoolean(false);

        try {
            return writeTxTemplate.execute(status -> {
                Dataset dataset = datasetRepository
                        .findByIdAndUserIdForUpdate(datasetId, userId)
                        .orElseThrow(() -> new ApiException(
                                HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset not found."));

                if (dataset.getStatus() == DatasetStatus.PROCESSING) {
                    throw new ApiException(
                            HttpStatus.CONFLICT,
                            "DATASET_NOT_READY",
                            "Dataset is currently processing and cannot be accessed yet.");
                }
                if (dataset.getStatus() == DatasetStatus.FAILED) {
                    throw new ApiException(
                            HttpStatus.BAD_REQUEST,
                            "INVALID_CSV",
                            "Cannot generate report for a failed dataset.");
                }

                DatasetVersion dv = datasetVersionRepository
                        .findByDatasetIdAndVersionNumber(datasetId, versionNumber)
                        .orElseThrow(() -> new ApiException(
                                HttpStatus.NOT_FOUND, "NOT_FOUND", "Dataset version not found."));
                if (dv.getStatus() != DatasetStatus.READY) {
                    throw new ApiException(
                            HttpStatus.CONFLICT,
                            "DATASET_NOT_READY",
                            "Requested dataset version is not ready.");
                }

                Analysis linkedAnalysis = matchedAnalysisId != null
                        ? analysisRepository.findById(matchedAnalysisId).orElse(null)
                        : null;

                Report saved = reportRepository.saveAndFlush(new Report(
                        dataset,
                        versionNumber,
                        linkedAnalysis,
                        dataset.getUser(),
                        safeFileName,
                        pdfBytes.length));
                Long reportId = saved.getId();
                persistedReportId.set(reportId);

                try {
                    storageService.writeReportPdfAtomically(userId, reportId, pdfBytes);
                    pdfWritten.set(true);
                } catch (IOException | RuntimeException writeEx) {
                    status.setRollbackOnly();
                    storageService.deleteReportPdfQuietly(userId, reportId);
                    pdfWritten.set(false);
                    if (writeEx instanceof ApiException apiEx) {
                        throw apiEx;
                    }
                    throw new ApiException(
                            HttpStatus.INTERNAL_SERVER_ERROR,
                            "STORAGE_WRITE_FAILED",
                            "Failed to store generated report PDF safely.");
                }

                return new ReportSummaryResponse(
                        saved.getId(),
                        dataset.getId(),
                        dataset.getOriginalFilename(),
                        saved.getDatasetVersion(),
                        linkedAnalysis != null ? linkedAnalysis.getId() : null,
                        saved.getFileName(),
                        saved.getSizeBytes(),
                        saved.getCreatedAt());
            });
        } catch (RuntimeException commitOrWriteEx) {
            Long reportId = persistedReportId.get();
            if (reportId != null && pdfWritten.get()) {
                reconcileAfterOuterFailure(userId, reportId);
            }
            throw commitOrWriteEx;
        }
    }

    private void reconcileAfterOuterFailure(Long userId, Long reportId) {
        try {
            Boolean exists = reconcileTxTemplate.execute(
                    st -> reportRepository.existsByIdAndUserId(reportId, userId));
            if (Boolean.FALSE.equals(exists)) {
                storageService.deleteReportPdfQuietly(userId, reportId);
                log.warn("Transaction rolled back for Report {}; cleaned up temporary PDF cleanly.", reportId);
            } else {
                log.warn(
                        "Post-commit error occurred, but Report {} is committed in database; preserving PDF.",
                        reportId);
            }
        } catch (RuntimeException reconcileEx) {
            // Fail closed on uncertain commit outcome: preserve PDF for ownership-aware startup recovery
            log.warn(
                    "Unable to verify commit state for Report {}; preserving PDF for startup recovery.",
                    reportId,
                    reconcileEx);
        }
    }
}
