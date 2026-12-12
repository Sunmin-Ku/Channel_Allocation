package com.channelallocation.ingestion;

import com.channelallocation.domain.Model.Snapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;

@Service
public class DataService {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Path directory;
    private Snapshot snapshot;
    public DataService(JdbcTemplate db,TransactionTemplate tx,ObjectMapper json,@Value("${workbench.data-dir}") String directory){
        this.db=db;this.tx=tx;this.json=json;this.directory=Path.of(directory);
    }
    @PostConstruct void initialize() throws Exception {
        var loaded=new StarterDataLoader(json).load(directory);
        String manifest=json.writeValueAsString(loaded.hashes());
        tx.executeWithoutResult(status->{
            if(db.queryForObject("SELECT COUNT(*) FROM data_snapshot WHERE snapshot_id=?",Integer.class,loaded.id())>0)return;
            db.update("INSERT INTO data_snapshot(snapshot_id,imported_at,manifest,row_count) VALUES (?,?,?,?)",
                    loaded.id(),Timestamp.from(Instant.now()),manifest,loaded.sources().size());
            db.batchUpdate("INSERT INTO source_record(snapshot_id,source_file,row_number,payload) VALUES (?,?,?,?)",
                    loaded.sources(),500,(ps,row)->{
                        ps.setString(1,loaded.id());ps.setString(2,row.file());ps.setInt(3,row.row());
                        try{ps.setString(4,json.writeValueAsString(row.fields()));}catch(Exception e){throw new IllegalStateException(e);}
                    });
        });
        snapshot=loaded;
    }
    public Snapshot snapshot(){return snapshot;}
}
