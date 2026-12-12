CREATE TABLE data_snapshot (
  snapshot_id VARCHAR(64) PRIMARY KEY,
  imported_at TIMESTAMP WITH TIME ZONE NOT NULL,
  manifest TEXT NOT NULL,
  row_count INTEGER NOT NULL
);
CREATE TABLE source_record (
  snapshot_id VARCHAR(64) NOT NULL REFERENCES data_snapshot(snapshot_id),
  source_file VARCHAR(100) NOT NULL,
  row_number INTEGER NOT NULL,
  payload TEXT NOT NULL,
  PRIMARY KEY (snapshot_id, source_file, row_number)
);

