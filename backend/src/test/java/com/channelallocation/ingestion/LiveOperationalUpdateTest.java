package com.channelallocation.ingestion;

import com.channelallocation.domain.Model.*;
import com.channelallocation.planning.PlanningService;
import com.channelallocation.rules.RuleRepository;
import com.channelallocation.simulation.PlanValidationException;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties={"spring.ai.model.chat=anthropic","spring.datasource.url=jdbc:h2:mem:liveupdates;MODE=PostgreSQL"})
@EnabledIfEnvironmentVariable(named="LIVE_OPS_UPDATE",matches="true")
class LiveOperationalUpdateTest {
    @Autowired RuleRepository rules;
    @Autowired PlanningService planning;
    @Autowired DataService data;

    @Test void unseenParaphraseAndRevisionApplyOnlyToTheSpecifiedShipmentWeek(){
        var first=rules.add(UUID.randomUUID(),"For week 35 only, dispatch has room for a combined 600 pieces on standard LTL trucks from West to Northeast. All products share that allowance.");
        var actions=List.of(new Action(ActionType.TRANSFER,"AP-RF01","West","Northeast","Standard_LTL",35,651,null));
        String snapshot=data.snapshot().id();
        assertThatThrownBy(()->planning.simulate(snapshot,1,actions)).isInstanceOfSatisfying(PlanValidationException.class,
                e->assertThat(e.violations().getFirst().message()).contains(first.messageId(),"600"));
        var next=rules.add(UUID.randomUUID(),"Replacing "+first.messageId()+", the West to Northeast Standard_LTL allowance in W35 is now 700 total units across products. All other weeks stay as previously scheduled.");
        var result=planning.simulate(snapshot,1,actions);
        assertThat(result.ruleStatus()).isEqualTo("VERIFIED");
        assertThat(result.carrierChecks().getFirst().source()).isEqualTo(next.messageId());
        assertThat(result.carrierChecks().getFirst().maxUnits()).isEqualTo(700);
    }
}
