CREATE TABLE rule_head (
    snapshot_id VARCHAR(64) PRIMARY KEY REFERENCES data_snapshot(snapshot_id),
    revision BIGINT NOT NULL
);
CREATE TABLE rule_extraction (
    body_hash VARCHAR(64) NOT NULL, extractor VARCHAR(100) NOT NULL, rules TEXT NOT NULL,
    PRIMARY KEY(body_hash, extractor)
);
CREATE TABLE operational_message (
    snapshot_id VARCHAR(64) NOT NULL REFERENCES rule_head(snapshot_id), source_id VARCHAR(64) NOT NULL,
    revision BIGINT NOT NULL, sent_at TIMESTAMP WITH TIME ZONE NOT NULL, body TEXT NOT NULL,
    body_hash VARCHAR(64) NOT NULL, extractor VARCHAR(100) NOT NULL,
    PRIMARY KEY(snapshot_id, source_id),
    FOREIGN KEY(body_hash, extractor) REFERENCES rule_extraction(body_hash, extractor)
);
CREATE TABLE approved_allocation (
    approval_id UUID PRIMARY KEY, draft_id UUID NOT NULL REFERENCES planner_draft(draft_id),
    draft_version BIGINT NOT NULL, snapshot_id VARCHAR(64) NOT NULL, rule_version BIGINT NOT NULL,
    approved_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewer VARCHAR(120) NOT NULL, sign_off TEXT NOT NULL, net_savings NUMERIC(24,2) NOT NULL,
    audit TEXT NOT NULL, UNIQUE(draft_id, draft_version)
);
