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
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "dataset_versions")
public class DatasetVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dataset_id", nullable = false)
    private Dataset dataset;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(name = "parent_version")
    private Integer parentVersion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 32)
    private DatasetStatus status;

    @Column(name = "stored_name", nullable = false, length = 64)
    private String storedName;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "row_count")
    private Integer rowCount;

    @Column(name = "column_count")
    private Integer columnCount;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "operations_json", columnDefinition = "json")
    private List<Map<String, Object>> operationsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DatasetVersion() {}

    public DatasetVersion(
            Dataset dataset,
            int versionNumber,
            Integer parentVersion,
            DatasetStatus status,
            String storedName,
            long sizeBytes,
            Integer rowCount,
            Integer columnCount,
            List<Map<String, Object>> operationsJson) {
        this.dataset = dataset;
        this.versionNumber = versionNumber;
        this.parentVersion = parentVersion;
        this.status = status;
        this.storedName = storedName;
        this.sizeBytes = sizeBytes;
        this.rowCount = rowCount;
        this.columnCount = columnCount;
        this.operationsJson = operationsJson;
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public Dataset getDataset() {
        return dataset;
    }

    public int getVersionNumber() {
        return versionNumber;
    }

    public Integer getParentVersion() {
        return parentVersion;
    }

    public DatasetStatus getStatus() {
        return status;
    }

    public void setStatus(DatasetStatus status) {
        this.status = status;
    }

    public String getStoredName() {
        return storedName;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public void setSizeBytes(long sizeBytes) {
        this.sizeBytes = sizeBytes;
    }

    public Integer getRowCount() {
        return rowCount;
    }

    public void setRowCount(Integer rowCount) {
        this.rowCount = rowCount;
    }

    public Integer getColumnCount() {
        return columnCount;
    }

    public void setColumnCount(Integer columnCount) {
        this.columnCount = columnCount;
    }

    public List<Map<String, Object>> getOperationsJson() {
        return operationsJson;
    }

    public void setOperationsJson(List<Map<String, Object>> operationsJson) {
        this.operationsJson = operationsJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
