package com.channelallocation.planning;

import com.channelallocation.domain.Model.Action;
import com.channelallocation.ingestion.DataService;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
public class DraftRepository {
    public record Draft(UUID id, String snapshotId, long version, List<Action> actions) {}
    public static class VersionConflict extends RuntimeException {}

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final DataService data;

    public DraftRepository(JdbcTemplate db, ObjectMapper json, DataService data) {
        this.db = db;
        this.json = json;
        this.data = data;
    }

    public Draft get(UUID id) {
        return db.query("SELECT snapshot_id, version, actions FROM planner_draft WHERE draft_id = ?",
                (row, index) -> new Draft(id, row.getString("snapshot_id"), row.getLong("version"),
                        json.readValue(row.getString("actions"), new TypeReference<List<Action>>() {})), id)
                .stream().findFirst().orElseThrow(() -> new NoSuchElementException("Draft was not found."));
    }

    public Draft save(UUID id, String snapshotId, long expectedVersion, List<Action> actions) {
        if (!data.snapshot().id().equals(snapshotId)) throw new PlanningService.StaleSnapshotException();
        String payload = json.writeValueAsString(actions);
        if (expectedVersion == 0) {
            try {
                db.update("INSERT INTO planner_draft(draft_id,snapshot_id,version,actions) VALUES (?,?,1,?)",
                        id, snapshotId, payload);
            } catch (org.springframework.dao.DuplicateKeyException ex) {
                throw new VersionConflict();
            }
        } else {
            int updated = db.update("""
                    UPDATE planner_draft SET actions = ?, version = version + 1, updated_at = CURRENT_TIMESTAMP
                    WHERE draft_id = ? AND version = ? AND snapshot_id = ?
                    """, payload, id, expectedVersion, snapshotId);
            if (updated != 1) throw new VersionConflict();
        }
        return new Draft(id, snapshotId, expectedVersion + 1, actions);
    }
}
