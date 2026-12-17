package com.insightflow.analysis;

import com.insightflow.analysis.dto.AnalysisSummaryResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AnalysisRepository extends JpaRepository<Analysis, Long> {
    Page<Analysis> findByUserIdOrderByStartedAtDesc(Long userId, Pageable pageable);

    Page<Analysis> findByUserIdAndDatasetIdOrderByStartedAtDesc(Long userId, UUID datasetId, Pageable pageable);

    Optional<Analysis> findFirstByDatasetIdAndDatasetVersionAndTypeOrderByStartedAtDesc(
            UUID datasetId, int datasetVersion, AnalysisType type);

    Optional<Analysis> findFirstByDatasetIdAndDatasetVersionAndTypeAndStatusOrderByStartedAtDescIdDesc(
            UUID datasetId, int datasetVersion, AnalysisType type, AnalysisStatus status);

    List<Analysis> findByDatasetIdAndDatasetVersionAndTypeAndStatusOrderByStartedAtDescIdDesc(
            UUID datasetId, int datasetVersion, AnalysisType type, AnalysisStatus status);

    @Query(
            value = """
                SELECT new com.insightflow.analysis.dto.AnalysisSummaryResponse(
                    a.id, d.id, d.originalFilename, a.datasetVersion,
                    a.type, a.status, a.errorMessage, a.startedAt, a.finishedAt)
                FROM Analysis a
                JOIN a.dataset d
                WHERE a.user.id = :userId
                  AND (:datasetId IS NULL OR d.id = :datasetId)
                  AND (:type IS NULL OR a.type = :type)
                  AND (:status IS NULL OR a.status = :status)
                ORDER BY a.startedAt DESC, a.id DESC
                """,
            countQuery = """
                SELECT COUNT(a)
                FROM Analysis a
                WHERE a.user.id = :userId
                  AND (:datasetId IS NULL OR a.dataset.id = :datasetId)
                  AND (:type IS NULL OR a.type = :type)
                  AND (:status IS NULL OR a.status = :status)
                """)
    Page<AnalysisSummaryResponse> findSummaryPage(
            @Param("userId") Long userId,
            @Param("datasetId") UUID datasetId,
            @Param("type") AnalysisType type,
            @Param("status") AnalysisStatus status,
            Pageable pageable);

    long countByUserIdAndStatus(Long userId, AnalysisStatus status);

    @Query("""
        SELECT a.type, COUNT(a)
        FROM Analysis a
        WHERE a.user.id = :userId
          AND a.status = :status
        GROUP BY a.type
        """)
    List<Object[]> countTypeBreakdownByUserIdAndStatus(
            @Param("userId") Long userId, @Param("status") AnalysisStatus status);

    @Query("""
        SELECT new com.insightflow.analysis.dto.AnalysisSummaryResponse(
            a.id, d.id, d.originalFilename, a.datasetVersion,
            a.type, a.status, a.errorMessage, a.startedAt, a.finishedAt)
        FROM Analysis a
        JOIN a.dataset d
        WHERE a.user.id = :userId
        ORDER BY a.startedAt DESC, a.id DESC
        """)
    List<AnalysisSummaryResponse> findRecentSummaries(@Param("userId") Long userId, Pageable pageable);

    @Query("""
        SELECT a.id
        FROM Analysis a
        JOIN a.dataset d
        WHERE d.user.id = :userId
          AND d.status = com.insightflow.dataset.DatasetStatus.READY
          AND a.type = com.insightflow.analysis.AnalysisType.INSIGHTS
          AND a.status = com.insightflow.analysis.AnalysisStatus.COMPLETED
          AND a.datasetVersion = d.currentVersion
          AND NOT EXISTS (
              SELECT a2.id
              FROM Analysis a2
              WHERE a2.dataset.id = d.id
                AND a2.datasetVersion = d.currentVersion
                AND a2.type = com.insightflow.analysis.AnalysisType.INSIGHTS
                AND a2.status = com.insightflow.analysis.AnalysisStatus.COMPLETED
                AND (a2.startedAt > a.startedAt OR (a2.startedAt = a.startedAt AND a2.id > a.id))
          )
        """)
    List<Long> findLatestActiveInsightAnalysisIds(@Param("userId") Long userId);
}
