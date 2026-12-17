package com.insightflow.dataset;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "dataset_columns")
public class DatasetColumn {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dataset_id", nullable = false)
    private Dataset dataset;

    @Column(name = "dataset_version", nullable = false)
    private int datasetVersion = 0;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(nullable = false)
    private int position;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "detected_type", nullable = false, length = 32)
    private ColumnType detectedType;

    @Column(name = "missing_count", nullable = false)
    private int missingCount = 0;

    @Column(name = "unique_count", nullable = false)
    private int uniqueCount = 0;

    protected DatasetColumn() {}

    public DatasetColumn(
            Dataset dataset,
            int datasetVersion,
            String name,
            int position,
            ColumnType detectedType,
            int missingCount,
            int uniqueCount) {
        this.dataset = dataset;
        this.datasetVersion = datasetVersion;
        this.name = name;
        this.position = position;
        this.detectedType = detectedType;
        this.missingCount = missingCount;
        this.uniqueCount = uniqueCount;
    }

    public Long getId() {
        return id;
    }

    public Dataset getDataset() {
        return dataset;
    }

    public int getDatasetVersion() {
        return datasetVersion;
    }

    public String getName() {
        return name;
    }

    public int getPosition() {
        return position;
    }

    public ColumnType getDetectedType() {
        return detectedType;
    }

    public int getMissingCount() {
        return missingCount;
    }

    public int getUniqueCount() {
        return uniqueCount;
    }
}
