package com.channelallocation.planning;

import com.channelallocation.domain.Model.*;
import com.channelallocation.ingestion.DataService;
import com.channelallocation.rules.RuleRepository;
import com.channelallocation.simulation.*;
import java.math.BigDecimal;
import java.util.*;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class ApprovalLedger {
    public record Request(@NotNull UUID requestId,@Min(1) long draftVersion,@Min(1) long ruleVersion,
                          @NotBlank @Size(max=120) String reviewer,@NotNull @Size(max=4000) String signOff){}
    public record Line(ActionType instruction,String sku,String po,String origin,String destination,String mode,
                       int units,int actionWeek,Integer originalArrival,Integer plannedArrival,BigDecimal fee){}
    public record Audit(String engineVersion,PlanningService.Summary baseline,PlanningService.Summary planned,
                        List<Line> lines,List<CarrierPolicy.Check> carrierChecks,List<OperationalPolicy.FinanceCheck> financeChecks,
                        List<String> ruleSources){}
    public record Entry(UUID approvalId,UUID draftId,long draftVersion,long ruleVersion,String snapshotId,
                        String approvedAt,String reviewer,String signOff,BigDecimal netSavings,Audit audit){}
    private final JdbcTemplate db;
    private final RuleRepository rules;
    private final DraftRepository drafts;
    private final DataService data;
    private final PlanningService planning;
    private final ObjectMapper json;
    public ApprovalLedger(JdbcTemplate db,RuleRepository rules,DraftRepository drafts,DataService data,PlanningService planning,ObjectMapper json){
        this.db=db;this.rules=rules;this.drafts=drafts;this.data=data;this.planning=planning;this.json=json;
    }
    @Transactional
    public Entry approve(UUID id,Request input){
        long revision=rules.lockVersion();
        var prior=read("WHERE approval_id=?",input.requestId());
        if(!prior.isEmpty()){
            var e=prior.getFirst();
            if(e.draftId().equals(id) && e.draftVersion()==input.draftVersion() && e.ruleVersion()==input.ruleVersion()
                    && e.reviewer().equals(input.reviewer().strip()) && e.signOff().equals(input.signOff().strip()))return e;
            throw new Conflict("Approval request ID already used with different details.");
        }
        var versions=db.queryForList("SELECT version FROM planner_draft WHERE draft_id=? FOR UPDATE",Long.class,id);
        if(versions.isEmpty())throw new NoSuchElementException("Save the draft before approval.");
        if(versions.getFirst()!=input.draftVersion() || revision!=input.ruleVersion())
            throw new Conflict("The saved draft or its rules changed. Reopen the draft and simulate again.");
        if(!db.queryForList("SELECT approval_id FROM approved_allocation WHERE draft_id=? AND draft_version=?",UUID.class,id,input.draftVersion()).isEmpty())
            throw new Conflict("This draft version already has an approval. Open the allocation ledger.");
        var draft=drafts.get(id);
        if(draft.actions().isEmpty())throw invalid("Add at least one instruction before approval.");
        var result=planning.simulate(draft.snapshotId(),draft.version(),draft.actions());
        if(!result.ruleStatus().equals("VERIFIED"))throw invalid("Resolve pending or conflicting operational rules before approval.");
        if(!result.financeChecks().isEmpty() && input.signOff().isBlank())throw invalid("A written executive sign-off is required for expedited spend.");
        var audit=new Audit(result.engineVersion(),result.baseline(),result.planned(),draft.actions().stream().map(this::line).toList(),
                result.carrierChecks(),result.financeChecks(),rules.current().evidence.stream().map(OperationalPolicy.Evidence::source).distinct().toList());
        db.update("""
                INSERT INTO approved_allocation(approval_id,draft_id,draft_version,snapshot_id,rule_version,reviewer,sign_off,net_savings,audit)
                VALUES (?,?,?,?,?,?,?,?,?)
                """,input.requestId(),id,draft.version(),draft.snapshotId(),revision,input.reviewer().strip(),
                input.signOff().strip(),result.netSavings(),json.writeValueAsString(audit));
        return read("WHERE approval_id=?",input.requestId()).getFirst();
    }
    private Line line(Action a){
        if(a.type()==ActionType.TRANSFER){
            var rate=data.snapshot().rates().get(new Lane(a.fromDc(),a.toDc(),a.mode()));
            return new Line(a.type(),a.sku(),null,a.fromDc(),a.toDc(),a.mode(),a.units(),a.week(),null,a.week()+rate.lag(),
                    rate.freight().multiply(BigDecimal.valueOf(a.units())));
        }
        var po=data.snapshot().pos().get(a.poId());
        boolean pull=a.type()==ActionType.PULL_FORWARD;
        int week=pull?po.week()-1:po.week();
        return new Line(a.type(),po.sku(),po.id(),null,po.dc(),null,a.units(),week,po.week(),pull?week:null,
                SimulationEngine.poFee(pull,a.units()));
    }
    private static PlanValidationException invalid(String message){
        return new PlanValidationException(List.of(new Violation("APPROVAL_REQUIRED",message,null)));
    }
    public List<Entry> history(){return read("ORDER BY approved_at DESC, approval_id");}
    private List<Entry> read(String predicate,Object... args){
        return db.query("SELECT * FROM approved_allocation "+predicate,(rs,i)->new Entry(
                rs.getObject("approval_id",UUID.class),rs.getObject("draft_id",UUID.class),rs.getLong("draft_version"),
                rs.getLong("rule_version"),rs.getString("snapshot_id"),rs.getTimestamp("approved_at").toInstant().toString(),
                rs.getString("reviewer"),rs.getString("sign_off"),rs.getBigDecimal("net_savings"),
                json.readValue(rs.getString("audit"),Audit.class)),args);
    }
    public static class Conflict extends RuntimeException{public Conflict(String s){super(s);}}
}
