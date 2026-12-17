package com.insightflow.report;

import com.insightflow.report.dto.ReportSummaryResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReportRepository extends JpaRepository<Report, Long> {
    Page<Report> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);

    Optional<Report> findByIdAndUserId(Long id, Long userId);

    boolean existsByIdAndUserId(Long id, Long userId);

    long countByUserId(Long userId);

    @Query("SELECT r.id FROM Report r WHERE r.dataset.id = :datasetId")
    List<Long> findIdsByDatasetId(@Param("datasetId") UUID datasetId);

    @Query("SELECT new com.insightflow.report.ReportOwnershipKey(r.id, r.user.id) FROM Report r")
    List<ReportOwnershipKey> findAllReportOwnershipKeys();

    @Query(
            value = """
                SELECT new com.insightflow.report.dto.ReportSummaryResponse(
                    r.id, d.id, d.originalFilename, r.datasetVersion,
                    a.id, r.fileName, r.sizeBytes, r.createdAt)
                FROM Report r
                JOIN r.dataset d
                LEFT JOIN r.analysis a
                WHERE r.user.id = :userId
                  AND (:datasetId IS NULL OR d.id = :datasetId)
                ORDER BY r.createdAt DESC, r.id DESC
                """,
            countQuery = """
                SELECT COUNT(r)
                FROM Report r
                WHERE r.user.id = :userId
                  AND (:datasetId IS NULL OR r.dataset.id = :datasetId)
                """)
    Page<ReportSummaryResponse> findSummaryPage(
            @Param("userId") Long userId, @Param("datasetId") UUID datasetId, Pageable pageable);
}
