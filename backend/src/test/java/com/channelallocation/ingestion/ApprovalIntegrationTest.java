package com.channelallocation.ingestion;

import com.channelallocation.ai.OperationalExtractor;
import com.channelallocation.domain.Model.*;
import com.channelallocation.planning.*;
import com.channelallocation.rules.*;
import com.channelallocation.simulation.PlanValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:approval;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","spring.ai.model.chat=none"})
class ApprovalIntegrationTest {
    @Autowired DataService data;
    @Autowired DraftRepository drafts;
    @Autowired ApprovalLedger ledger;
    @Autowired PlanningService planning;
    @Autowired RuleRepository rules;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Test void approvalIsVersionedIdempotentAndRetainsOriginalCostsAfterNewBillingRule(){
        var snapshot=data.snapshot().id();
        var actions=List.of(new Action(ActionType.TRANSFER,"AP-RF01","West","Northeast","Expedited_Team",34,450,null));
        var draft=drafts.save(UUID.randomUUID(),snapshot,0,actions);
        var preview=planning.simulate(snapshot,draft.version(),actions);
        assertThat(preview.ruleStatus()).isEqualTo("VERIFIED");
        assertThat(preview.financeChecks()).singleElement().satisfies(c->assertThat(c.source()).isEqualTo("MSG-182"));
        var id=UUID.randomUUID();
        var blank=new ApprovalLedger.Request(id,1,preview.ruleVersion(),"Reviewer","");
        assertThatThrownBy(()->ledger.approve(draft.id(),blank)).isInstanceOf(PlanValidationException.class);
        var input=new ApprovalLedger.Request(id,1,preview.ruleVersion(),"Reviewer","VP reviewed avoided penalties, lost margin and dispatch timing.");
        var approved=ledger.approve(draft.id(),input);
        assertThat(approved.netSavings()).isEqualByComparingTo(preview.netSavings());
        assertThat(approved.audit().lines().getFirst().plannedArrival()).isEqualTo(34);
        assertThat(ledger.approve(draft.id(),input)).isEqualTo(approved);
        assertThatThrownBy(()->ledger.approve(draft.id(),new ApprovalLedger.Request(id,1,1,"Different","note")))
                .isInstanceOf(ApprovalLedger.Conflict.class);
        var revision=rules.current().version;
        String body="From W35 through W41 West overflow storage bills $9 per excess unit per week.";
        var item=new Directive(Directive.Kind.OVERFLOW_RATE,"*","West","*","*","*","*","*","*",35,41,new BigDecimal("9"),null,body);
        db.update("INSERT INTO rule_extraction VALUES(?,?,?)",OperationalExtractor.hash(body),OperationalExtractor.MODEL+"/"+OperationalExtractor.VERSION,
                json.writeValueAsString(new OperationalExtractor.Extraction(List.of(item))));
        UUID message=UUID.randomUUID();
        rules.add(message,body);
        assertThat(rules.add(message,body).ruleVersion()).isEqualTo(revision+1);
        var changed=planning.simulate(snapshot,2,actions);
        assertThat(changed.baseline().costs().overflow()).isGreaterThan(preview.baseline().costs().overflow());
        assertThat(changed.planned().costs().overflow()).isGreaterThan(preview.planned().costs().overflow());
        var next=drafts.save(draft.id(),snapshot,1,actions);
        assertThatThrownBy(()->ledger.approve(next.id(),new ApprovalLedger.Request(UUID.randomUUID(),2,revision,"Reviewer","OK")))
                .isInstanceOf(ApprovalLedger.Conflict.class);
        assertThat(ledger.history()).contains(approved);
    }
}
