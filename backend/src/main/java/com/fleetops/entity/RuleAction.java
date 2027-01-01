package com.fleetops.entity;

public enum RuleAction {
    INCIDENT_CREATED,
    INCIDENT_DEDUPLICATED,
    NO_MATCH,
    RULE_DISABLED,
    SKIPPED_DEVICE_FILTER,
    EVALUATION_ERROR,
    NOT_APPLICABLE
}
