-- InsightFlow Baseline Schema (Phase 1)
-- Compatible with MySQL 8.x and H2 (MODE=MySQL)

CREATE TABLE users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    display_name VARCHAR(120) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_users_email UNIQUE (email)
);

CREATE TABLE datasets (
    id CHAR(36) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    stored_name VARCHAR(64) NOT NULL,
    size_bytes BIGINT NOT NULL,
    row_count INT NULL,
    column_count INT NULL,
    status VARCHAR(32) NOT NULL,
    current_version INT NOT NULL DEFAULT 0,
    lock_version BIGINT NOT NULL DEFAULT 0,
    error_message VARCHAR(1000) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_datasets_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX idx_datasets_user_created ON datasets (user_id, created_at);

CREATE TABLE dataset_versions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    dataset_id CHAR(36) NOT NULL,
    version_number INT NOT NULL,
    parent_version INT NULL,
    status VARCHAR(32) NOT NULL,
    stored_name VARCHAR(64) NOT NULL,
    size_bytes BIGINT NOT NULL,
    row_count INT NULL,
    column_count INT NULL,
    operations_json JSON NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_dataset_version UNIQUE (dataset_id, version_number),
    CONSTRAINT fk_dataset_versions_dataset FOREIGN KEY (dataset_id) REFERENCES datasets(id) ON DELETE CASCADE
);

CREATE TABLE dataset_columns (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    dataset_id CHAR(36) NOT NULL,
    dataset_version INT NOT NULL DEFAULT 0,
    name VARCHAR(255) NOT NULL,
    position INT NOT NULL,
    detected_type VARCHAR(32) NOT NULL,
    missing_count INT NOT NULL DEFAULT 0,
    unique_count INT NOT NULL DEFAULT 0,
    CONSTRAINT uq_dataset_version_col_pos UNIQUE (dataset_id, dataset_version, position),
    CONSTRAINT fk_dataset_columns_dataset FOREIGN KEY (dataset_id) REFERENCES datasets(id) ON DELETE CASCADE
);

CREATE INDEX idx_dataset_columns_ver ON dataset_columns (dataset_id, dataset_version);

CREATE TABLE analyses (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    dataset_id CHAR(36) NOT NULL,
    dataset_version INT NOT NULL DEFAULT 0,
    user_id BIGINT NOT NULL,
    type VARCHAR(32) NOT NULL,
    parameters_json JSON NULL,
    result_json JSON NULL,
    status VARCHAR(32) NOT NULL,
    error_message VARCHAR(1000) NULL,
    started_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMP NULL,
    CONSTRAINT fk_analyses_dataset FOREIGN KEY (dataset_id) REFERENCES datasets(id) ON DELETE CASCADE,
    CONSTRAINT fk_analyses_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX idx_analyses_dataset_ver ON analyses (dataset_id, dataset_version, type);
CREATE INDEX idx_analyses_user_started ON analyses (user_id, started_at);

CREATE TABLE insights (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    analysis_id BIGINT NOT NULL,
    dataset_id CHAR(36) NOT NULL,
    dataset_version INT NOT NULL DEFAULT 0,
    type VARCHAR(64) NOT NULL,
    severity VARCHAR(32) NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT NOT NULL,
    columns_json JSON NOT NULL,
    evidence_json JSON NOT NULL,
    suggestion TEXT NOT NULL,
    CONSTRAINT fk_insights_analysis FOREIGN KEY (analysis_id) REFERENCES analyses(id) ON DELETE CASCADE,
    CONSTRAINT fk_insights_dataset FOREIGN KEY (dataset_id) REFERENCES datasets(id) ON DELETE CASCADE
);

CREATE INDEX idx_insights_dataset_ver ON insights (dataset_id, dataset_version);

CREATE TABLE reports (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    dataset_id CHAR(36) NOT NULL,
    dataset_version INT NOT NULL DEFAULT 0,
    analysis_id BIGINT NULL,
    user_id BIGINT NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    size_bytes BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_reports_dataset FOREIGN KEY (dataset_id) REFERENCES datasets(id) ON DELETE CASCADE,
    CONSTRAINT fk_reports_analysis FOREIGN KEY (analysis_id) REFERENCES analyses(id) ON DELETE SET NULL,
    CONSTRAINT fk_reports_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX idx_reports_user_created ON reports (user_id, created_at);
CREATE INDEX idx_reports_dataset_ver ON reports (dataset_id, dataset_version);
