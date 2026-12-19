package com.insightflow.dataset;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DatasetVersionRepository extends JpaRepository<DatasetVersion, Long> {
    List<DatasetVersion> findByDatasetIdOrderByVersionNumberAsc(UUID datasetId);

    List<DatasetVersion> findByDatasetIdAndStatusOrderByVersionNumberAsc(UUID datasetId, DatasetStatus status);

    Optional<DatasetVersion> findByDatasetIdAndVersionNumber(UUID datasetId, int versionNumber);

    boolean existsByDatasetIdAndStatus(UUID datasetId, DatasetStatus status);

    @Query("SELECT COALESCE(MAX(v.versionNumber), -1) FROM DatasetVersion v WHERE v.dataset.id = :datasetId")
    int findMaxVersionNumber(@Param("datasetId") UUID datasetId);

    List<DatasetVersion> findByStatusAndCreatedAtBefore(DatasetStatus status, Instant cutoff);

    @Query("SELECT dv FROM DatasetVersion dv JOIN FETCH dv.dataset d JOIN FETCH d.user WHERE dv.status = :status AND dv.createdAt < :cutoff")
    List<DatasetVersion> findByStatusAndCreatedAtBeforeWithDatasetAndUser(
            @Param("status") DatasetStatus status, @Param("cutoff") Instant cutoff);

    @Query("SELECT dv.storedName FROM DatasetVersion dv WHERE dv.dataset.id = :datasetId AND dv.storedName IS NOT NULL")
    List<String> findStoredNamesByDatasetId(@Param("datasetId") UUID datasetId);

    void deleteByDatasetIdAndVersionNumber(UUID datasetId, int versionNumber);
}
