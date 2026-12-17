package com.insightflow.dataset;

import com.insightflow.dashboard.dto.DashboardSummaryResponse;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DatasetRepository extends JpaRepository<Dataset, UUID> {
    Page<Dataset> findByUserId(Long userId, Pageable pageable);

    Page<Dataset> findByUserIdAndOriginalFilenameContainingIgnoreCase(
            Long userId, String search, Pageable pageable);

    Optional<Dataset> findByIdAndUserId(UUID id, Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Dataset d WHERE d.id = :id AND d.user.id = :userId")
    Optional<Dataset> findByIdAndUserIdForUpdate(@Param("id") UUID id, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Dataset d WHERE d.id = :id")
    Optional<Dataset> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT d FROM Dataset d JOIN FETCH d.user WHERE d.status = :status AND d.createdAt < :cutoff")
    List<Dataset> findByStatusAndCreatedAtBeforeWithUser(
            @Param("status") DatasetStatus status, @Param("cutoff") Instant cutoff);

    @Query("SELECT d FROM Dataset d JOIN FETCH d.user WHERE d.id = :id")
    Optional<Dataset> findByIdWithUser(@Param("id") UUID id);

    List<Dataset> findByStatusAndCreatedAtBefore(DatasetStatus status, Instant cutoff);

    long countByUserIdAndStatus(Long userId, DatasetStatus status);

    @Query("SELECT COALESCE(SUM(d.rowCount), 0) FROM Dataset d WHERE d.user.id = :userId AND d.status = :status")
    long sumRowCountByUserIdAndStatus(@Param("userId") Long userId, @Param("status") DatasetStatus status);

    @Query("""
        SELECT new com.insightflow.dashboard.dto.DashboardSummaryResponse$RecentDatasetDto(
            d.id, d.originalFilename, d.currentVersion, d.rowCount, d.columnCount, d.sizeBytes, d.createdAt)
        FROM Dataset d
        WHERE d.user.id = :userId
          AND d.status = :status
        ORDER BY d.createdAt DESC, d.id DESC
        """)
    List<DashboardSummaryResponse.RecentDatasetDto> findRecentReadyDatasets(
            @Param("userId") Long userId, @Param("status") DatasetStatus status, Pageable pageable);
}
