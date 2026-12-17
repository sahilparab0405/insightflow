package com.insightflow.analysis;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InsightRepository extends JpaRepository<Insight, Long> {
    List<Insight> findByDatasetIdAndDatasetVersion(UUID datasetId, int datasetVersion);

    List<Insight> findByAnalysisIdOrderByIdAsc(Long analysisId);

    @Query("SELECT i.severity, COUNT(i) FROM Insight i WHERE i.analysis.id IN :analysisIds GROUP BY i.severity")
    List<Object[]> countSeverityByAnalysisIds(@Param("analysisIds") List<Long> analysisIds);

    @Query("""
        SELECT i
        FROM Insight i
        JOIN FETCH i.analysis a
        JOIN FETCH i.dataset d
        WHERE a.id IN :analysisIds
        ORDER BY a.startedAt DESC, a.id DESC, i.id DESC
        """)
    List<Insight> findRecentByAnalysisIds(@Param("analysisIds") List<Long> analysisIds, Pageable pageable);
}
