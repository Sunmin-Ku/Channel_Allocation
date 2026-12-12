CREATE TABLE planner_draft (
    draft_id UUID PRIMARY KEY,
    snapshot_id VARCHAR(64) NOT NULL REFERENCES data_snapshot(snapshot_id),
    version BIGINT NOT NULL CHECK (version > 0),
    actions TEXT NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
