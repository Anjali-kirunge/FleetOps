-- FleetOps MySQL 8 Relational Schema
-- Strict relational constraints, unique keys, and composite indexes for reliability & concurrency safety.

CREATE TABLE IF NOT EXISTS devices (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    device_key VARCHAR(100) NOT NULL,
    name VARCHAR(160) NOT NULL,
    device_type VARCHAR(80) NOT NULL,
    location VARCHAR(160) NULL,
    firmware_version VARCHAR(60) NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    last_seen_at TIMESTAMP(3) NULL,
    last_event_at TIMESTAMP(3) NULL,
    offline_since TIMESTAMP(3) NULL,
    last_temperature DOUBLE NULL,
    offline_threshold_seconds INT NOT NULL DEFAULT 45,
    metadata_json TEXT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_devices_device_key UNIQUE (device_key),
    INDEX idx_devices_status (status),
    INDEX idx_devices_last_seen (last_seen_at),
    INDEX idx_devices_type (device_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS device_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id VARCHAR(128) NOT NULL,
    device_id BIGINT NOT NULL,
    device_key VARCHAR(100) NOT NULL,
    event_type VARCHAR(80) NOT NULL,
    source VARCHAR(120) NOT NULL,
    event_timestamp TIMESTAMP(3) NOT NULL,
    received_at TIMESTAMP(3) NOT NULL,
    payload_json TEXT NOT NULL,
    processing_status VARCHAR(24) NOT NULL DEFAULT 'RECEIVED',
    retry_count INT NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMP(3) NULL,
    last_error TEXT NULL,
    is_out_of_order BOOLEAN NOT NULL DEFAULT FALSE,
    processed_at TIMESTAMP(3) NULL,
    worker_id VARCHAR(80) NULL,
    locked_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_device_events_event_id UNIQUE (event_id),
    CONSTRAINT fk_device_events_device FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE CASCADE,
    INDEX idx_events_status_retry (processing_status, next_retry_at),
    INDEX idx_events_device_ts (device_id, event_timestamp),
    INDEX idx_events_device_key_received (device_key, received_at),
    INDEX idx_events_type (event_type),
    INDEX idx_events_received_at (received_at),
    INDEX idx_events_locked_at (processing_status, locked_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS monitoring_rules (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(160) NOT NULL,
    description TEXT NULL,
    rule_type VARCHAR(40) NOT NULL,
    severity VARCHAR(20) NOT NULL DEFAULT 'MEDIUM',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    target_device_key VARCHAR(100) NULL,
    target_device_type VARCHAR(80) NULL,
    threshold_value DOUBLE NULL,
    comparison_operator VARCHAR(10) NULL,
    event_type_match VARCHAR(80) NULL,
    payload_field VARCHAR(80) NULL,
    payload_expected_value VARCHAR(255) NULL,
    dedup_window_seconds INT NOT NULL DEFAULT 300,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_monitoring_rules_name UNIQUE (name),
    INDEX idx_rules_enabled_type (enabled, rule_type),
    INDEX idx_rules_target_device (target_device_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS incidents (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    incident_key VARCHAR(180) NOT NULL,
    device_id BIGINT NOT NULL,
    rule_id BIGINT NULL,
    rule_name_snapshot VARCHAR(160) NOT NULL,
    title VARCHAR(240) NOT NULL,
    description TEXT NULL,
    severity VARCHAR(20) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'OPEN',
    -- DB-level deduplication guarantee: non-null while OPEN/ACKNOWLEDGED, NULL once RESOLVED
    active_dedup_key VARCHAR(200) NULL,
    trigger_count INT NOT NULL DEFAULT 1,
    first_triggered_at TIMESTAMP(3) NOT NULL,
    last_triggered_at TIMESTAMP(3) NOT NULL,
    latest_event_timestamp TIMESTAMP(3) NULL,
    acknowledged_at TIMESTAMP(3) NULL,
    acknowledged_by VARCHAR(100) NULL,
    resolved_at TIMESTAMP(3) NULL,
    resolved_by VARCHAR(100) NULL,
    resolution_note TEXT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_incidents_active_dedup UNIQUE (active_dedup_key),
    CONSTRAINT fk_incidents_device FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE CASCADE,
    CONSTRAINT fk_incidents_rule FOREIGN KEY (rule_id) REFERENCES monitoring_rules(id) ON DELETE SET NULL,
    INDEX idx_incidents_status_severity (status, severity),
    INDEX idx_incidents_device (device_id, status),
    INDEX idx_incidents_last_triggered (last_triggered_at),
    INDEX idx_incidents_updated_at (updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS incident_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    incident_id BIGINT NOT NULL,
    event_id BIGINT NOT NULL,
    association_reason VARCHAR(255) NOT NULL,
    associated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_incident_events_pair UNIQUE (incident_id, event_id),
    CONSTRAINT fk_incident_events_incident FOREIGN KEY (incident_id) REFERENCES incidents(id) ON DELETE CASCADE,
    CONSTRAINT fk_incident_events_event FOREIGN KEY (event_id) REFERENCES device_events(id) ON DELETE CASCADE,
    INDEX idx_inc_events_incident (incident_id),
    INDEX idx_inc_events_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS rule_evaluations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NULL,
    device_id BIGINT NOT NULL,
    rule_id BIGINT NULL,
    rule_name VARCHAR(160) NOT NULL,
    matched BOOLEAN NOT NULL DEFAULT FALSE,
    action_taken VARCHAR(40) NOT NULL,
    reason TEXT NOT NULL,
    incident_id BIGINT NULL,
    evaluated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_rule_eval_event FOREIGN KEY (event_id) REFERENCES device_events(id) ON DELETE SET NULL,
    CONSTRAINT fk_rule_eval_device FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE CASCADE,
    CONSTRAINT fk_rule_eval_rule FOREIGN KEY (rule_id) REFERENCES monitoring_rules(id) ON DELETE SET NULL,
    CONSTRAINT fk_rule_eval_incident FOREIGN KEY (incident_id) REFERENCES incidents(id) ON DELETE SET NULL,
    INDEX idx_rule_eval_event (event_id),
    INDEX idx_rule_eval_device_time (device_id, evaluated_at),
    INDEX idx_rule_eval_incident (incident_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS notification_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    incident_id BIGINT NOT NULL,
    channel VARCHAR(32) NOT NULL DEFAULT 'WEBHOOK',
    recipient VARCHAR(200) NOT NULL,
    payload_json TEXT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    attempt_count INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 4,
    next_retry_at TIMESTAMP(3) NULL,
    last_error TEXT NULL,
    sent_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT fk_notif_logs_incident FOREIGN KEY (incident_id) REFERENCES incidents(id) ON DELETE CASCADE,
    INDEX idx_notif_status_retry (status, next_retry_at),
    INDEX idx_notif_incident (incident_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS activity_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    entity_type VARCHAR(32) NOT NULL,
    entity_id VARCHAR(100) NULL,
    action VARCHAR(64) NOT NULL,
    actor VARCHAR(100) NOT NULL DEFAULT 'SYSTEM',
    summary VARCHAR(500) NOT NULL,
    details_json TEXT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_activity_created_at (created_at),
    INDEX idx_activity_entity (entity_type, entity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
