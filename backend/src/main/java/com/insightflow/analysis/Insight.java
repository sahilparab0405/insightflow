package com.insightflow.analysis;

import com.insightflow.dataset.Dataset;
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
import java.util.List;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "insights")
public class Insight {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_id", nullable = false)
    private Analysis analysis;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dataset_id", nullable = false)
    private Dataset dataset;

    @Column(name = "dataset_version", nullable = false)
    private int datasetVersion = 0;

    @Column(nullable = false, length = 64)
    private String type;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 32)
    private InsightSeverity severity;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String description;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "columns_json", columnDefinition = "json", nullable = false)
    private List<String> columnsJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evidence_json", columnDefinition = "json", nullable = false)
    private Map<String, Object> evidenceJson;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String suggestion;

    protected Insight() {}

    public Insight(
            Analysis analysis,
            Dataset dataset,
            int datasetVersion,
            String type,
            InsightSeverity severity,
            String title,
            String description,
            List<String> columnsJson,
            Map<String, Object> evidenceJson,
            String suggestion) {
        this.analysis = analysis;
        this.dataset = dataset;
        this.datasetVersion = datasetVersion;
        this.type = type;
        this.severity = severity;
        this.title = title;
        this.description = description;
        this.columnsJson = columnsJson;
        this.evidenceJson = evidenceJson;
        this.suggestion = suggestion;
    }

    public Long getId() {
        return id;
    }

    public Analysis getAnalysis() {
        return analysis;
    }

    public Dataset getDataset() {
        return dataset;
    }

    public int getDatasetVersion() {
        return datasetVersion;
    }

    public String getType() {
        return type;
    }

    public InsightSeverity getSeverity() {
        return severity;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public List<String> getColumnsJson() {
        return columnsJson;
    }

    public Map<String, Object> getEvidenceJson() {
        return evidenceJson;
    }

    public String getSuggestion() {
        return suggestion;
    }
}
