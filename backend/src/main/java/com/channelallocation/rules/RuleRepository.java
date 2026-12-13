package com.channelallocation.rules;

import com.channelallocation.ai.OperationalExtractor;
import com.channelallocation.ai.OperationalExtractor.*;
import com.channelallocation.ingestion.DataService;
import com.channelallocation.simulation.OperationalPolicy;
import com.channelallocation.simulation.OperationalPolicy.Evidence;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.Semaphore;

@Service
public class RuleRepository {
    private static final String FORMAT=OperationalExtractor.MODEL+"/"+OperationalExtractor.VERSION;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final DataService data;
    private final OperationalExtractor extractor;
    private final ObjectMapper json;
    private final Semaphore slots=new Semaphore(2);
    private volatile OperationalPolicy cached;
    private Map<String, Extraction> packaged = Map.of();
    public RuleRepository(JdbcTemplate db,TransactionTemplate tx,DataService data,OperationalExtractor extractor,ObjectMapper json){
        this.db=db;this.tx=tx;this.data=data;this.extractor=extractor;this.json=json;
    }
    private String snapshot(){return data.snapshot().id();}
    @PostConstruct void initialize() throws Exception {
        Bundle bundle;
        try(var in=new ClassPathResource("rules/operations.json").getInputStream()){
            bundle=json.readValue(in,Bundle.class);
        }
        if (bundle.model().equals(OperationalExtractor.MODEL) && bundle.version().equals(OperationalExtractor.VERSION))
            packaged = bundle.byBody();
        tx.executeWithoutResult(ignored->{
            db.queryForObject("SELECT snapshot_id FROM data_snapshot WHERE snapshot_id=? FOR UPDATE",String.class,snapshot());
            if(!db.queryForList("SELECT revision FROM rule_head WHERE snapshot_id=?",Long.class,snapshot()).isEmpty()) return;
            db.update("INSERT INTO rule_head VALUES (?,0)", snapshot());
            if (!packaged.isEmpty() && bundle.messageHash().equals(data.snapshot().hashes().get("ops_comms_240.jsonl"))) {
                for (var body : distinctBodies().entrySet()) {
                    cache(body.getKey(), OperationalExtractor.validate(body.getValue(), packaged.get(body.getKey())));
                }
                activateStarter();
            }
        });
    }

    private Map<String, String> distinctBodies() {
        var bodies = new LinkedHashMap<String, String>();
        for (var message : data.snapshot().messages()) {
            String body = message.get("body");
            bodies.putIfAbsent(OperationalExtractor.hash(body), body);
        }
        return bodies;
    }

    // The caller holds the head lock. IDs and timestamps come from this import, even for reused text.
    private void activateStarter() {
        for (var message : data.snapshot().messages()) {
            String body = message.get("body");
            insert(message.get("msg_id"), Instant.parse(message.get("timestamp")), body, OperationalExtractor.hash(body), 1);
        }
        db.update("UPDATE rule_head SET revision=1 WHERE snapshot_id=?", snapshot());
    }

    @Scheduled(fixedDelayString="${workbench.starter-retry-delay:PT5M}", initialDelayString="${workbench.starter-initial-delay:PT1S}")
    public void recoverStarter() {
        if (db.queryForObject("SELECT revision FROM rule_head WHERE snapshot_id=?", Long.class, snapshot()) != 0) return;
        for (var entry : distinctBodies().entrySet()) {
            String hash = entry.getKey(), body = entry.getValue();
            try {
                var saved = find(hash);
                if (saved.isPresent()) {
                    OperationalExtractor.validate(body, saved.get());
                    continue;
                }
                var result = packaged.containsKey(hash) ? packaged.get(hash) : extractor.extract(body);
                OperationalExtractor.validate(body, result);
                tx.executeWithoutResult(ignored -> {
                    lockVersion();
                    cache(hash, result);
                });
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(RuleRepository.class).warn(
                        "Starter extraction pending for snapshot {} and body {} ({}). Will retry.",
                        snapshot(), hash, e.getClass().getSimpleName());
                return;
            }
        }
        tx.executeWithoutResult(ignored -> {
            if (lockVersion() == 0) activateStarter();
        });
    }
    private void cache(String hash,Extraction extraction){
        if(find(hash).isEmpty()) db.update("INSERT INTO rule_extraction VALUES (?,?,?)",hash,FORMAT,json.writeValueAsString(extraction));
    }
    private Optional<Extraction> find(String hash){
        return db.queryForList("SELECT rules FROM rule_extraction WHERE body_hash=? AND extractor=?",String.class,hash,FORMAT)
                .stream().findFirst().map(v->json.readValue(v,Extraction.class));
    }
    private void insert(String id,Instant sent,String body,String hash,long version){
        db.update("INSERT INTO operational_message VALUES (?,?,?,?,?,?,?)",snapshot(),id,version,Timestamp.from(sent),body,hash,FORMAT);
    }
    public long lockVersion(){
        return db.queryForObject("SELECT revision FROM rule_head WHERE snapshot_id=? FOR UPDATE",Long.class,snapshot());
    }
    public OperationalPolicy current(){
        long revision=db.queryForObject("SELECT revision FROM rule_head WHERE snapshot_id=?",Long.class,snapshot());
        var value=cached;
        if(value!=null && value.version==revision)return value;
        var evidence=new ArrayList<Evidence>();
        db.query("""
            SELECT m.source_id,m.sent_at,x.rules FROM operational_message m JOIN rule_extraction x
              ON m.body_hash=x.body_hash AND m.extractor=x.extractor
            WHERE m.snapshot_id=? AND m.revision<=? ORDER BY m.source_id
            """,rs->{var extracted=json.readValue(rs.getString(3),Extraction.class);
                for(var rule:extracted.rules()) evidence.add(new Evidence(rs.getString(1),rs.getTimestamp(2).toInstant(),rule));},
                snapshot(),revision);
        value=new OperationalPolicy(data.snapshot(),revision,evidence); cached=value; return value;
    }
    public record Receipt(String messageId,long ruleVersion,List<Directive> rules,Set<String> conflicts){}
    public Receipt add(UUID requestId,String body) {
        String id="OPS-"+requestId,hash=OperationalExtractor.hash(body);
        Instant received=Instant.now();
        var existing=find(hash);
        Extraction out;
        if(existing.isPresent())out=existing.get();
        else {
            if(!slots.tryAcquire()) throw new Unavailable();
            try{out=extractor.extract(body);}catch(RuntimeException e){throw new Unavailable();}finally{slots.release();}
        }
        return tx.execute(ignored->{
            long revision=lockVersion();
            if(revision==0)throw new IllegalStateException("Starter extraction required before publishing messages.");
            var saved=db.queryForList("SELECT body_hash FROM operational_message WHERE snapshot_id=? AND source_id=?",String.class,snapshot(),id);
            if(!saved.isEmpty()){
                if(!saved.getFirst().equals(hash))throw new com.channelallocation.planning.DraftRepository.VersionConflict();
            }else{
                cache(hash,out); revision++;
                insert(id,received,body,hash,revision);
                db.update("UPDATE rule_head SET revision=? WHERE snapshot_id=?",revision,snapshot());
            }
            // Build from the transaction's own rows. Never publish an uncommitted policy into the cache.
            return new Receipt(id,revision,find(hash).orElseThrow().rules(),Set.of());
        });
    }
    public static class Unavailable extends RuntimeException {}
}
