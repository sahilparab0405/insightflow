package com.insightflow.dataset;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DatasetColumnRepository extends JpaRepository<DatasetColumn, Long> {
    List<DatasetColumn> findByDatasetIdAndDatasetVersionOrderByPositionAsc(UUID datasetId, int datasetVersion);
}
