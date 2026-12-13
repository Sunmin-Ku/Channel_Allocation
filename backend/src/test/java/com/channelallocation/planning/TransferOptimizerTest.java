package com.channelallocation.planning;

import com.channelallocation.domain.Model.*;
import com.channelallocation.rules.Directive;
import com.channelallocation.simulation.*;
import com.channelallocation.simulation.CapacityChecks.Scope;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static java.math.BigDecimal.*;
import static org.assertj.core.api.Assertions.assertThat;

class TransferOptimizerTest {
    @Test void changingTheCarrierRuleChangesTheProvenOptimumAndZeroLinesMakesFullServiceImpossible() {
        // East needs one of each SKU in W36. Each partially filled SKU pallet uses a whole position.
        var items = new HashMap<String,Sku>();
        var weeks = new HashMap<Key,WeekInput>();
        var limits = new HashMap<Scope,Long>();
        var dcs = new HashMap<String,Dc>();
        for (var dc : List.of("East","West")) {
            dcs.put(dc, new Dc(dc, dc, ONE, TEN, ONE, 10, 2));
            for (var id : List.of("A","B")) {
                items.put(id, new Sku(id,id,"","","Active",2,ONE,ZERO,ZERO));
                for (int w = 34; w <= 41; w++) {
                    weeks.put(new Key(id,dc,w), new WeekInput(id,dc,w,dc.equals("West") && w==34 ? 1 : 0,
                            dc.equals("East") && w==36 ? 1 : 0,0));
                    limits.put(new Scope(dc,w), dc.equals("East") && w==35 ? 1L : 10L);
                }
            }
        }
        var rates = Map.of(new Lane("West","East","Standard_LTL"), new Rate("West","East","Standard_LTL",1,ONE),
                new Lane("West","East","Expedited_Team"), new Rate("West","East","Expedited_Team",0,TEN));
        var snapshot = new Snapshot("synthetic",items,dcs,weeks,Map.of(),rates,List.of(),List.of(),List.of(),List.of(),Map.of(),Map.of());
        var engine = new SimulationEngine();
        var balances = engine.simulate(snapshot,List.of()).balances();
        var open = new OperationalPolicy(snapshot,1,List.of());
        assertThat(TransferOptimizer.solve(snapshot,open,balances,ZERO,limits,2).cost()).isEqualByComparingTo("2");
        var closure = new Directive(Directive.Kind.LANE_CAP, "West","East","Standard_LTL","*","*","*","*","*",
                35,35,ZERO,null,"closed");
        var limited = new OperationalPolicy(snapshot,2,List.of(new OperationalPolicy.Evidence("closed",Instant.EPOCH,closure)));
        var best = TransferOptimizer.solve(snapshot,limited,balances,ZERO,limits,2);
        assertThat(best.canonical()).isTrue();
        assertThat(best.transfers()).containsExactly(
                new Action(ActionType.TRANSFER,"A","West","East","Standard_LTL",34,1,null),
                new Action(ActionType.TRANSFER,"B","West","East","Expedited_Team",36,1,null));
        assertThat(best.cost()).isEqualByComparingTo("11");
        limited.validate(snapshot,best.transfers());
        var replay = engine.simulate(snapshot,best.transfers(),limited);
        assertThat(replay.totalCost()).isEqualByComparingTo(best.cost());
        assertThat(replay.fulfilledUnits()).isEqualTo(2);
        assertThat(TransferOptimizer.solve(snapshot,limited,balances,ZERO,limits,0).status()).contains("infeasible");
    }

    @Test void roundedCostTiesUseFewestLinesThenTheFirstEligibleRoute() {
        var sku = new Sku("X","X","","","Active",1,ONE,ZERO,ZERO);
        var dcs = new LinkedHashMap<String,Dc>();
        var weeks = new HashMap<Key,WeekInput>();
        var limits = new HashMap<Scope,Long>();
        var rates = new LinkedHashMap<Lane,Rate>();
        // Insert C before B to ensure data iteration order cannot choose the winning route.
        for (var dc : List.of("C","D","B","A")) {
            dcs.put(dc,new Dc(dc,dc,ONE,TEN,ONE,20,dc.equals("A") ? 1 : 2));
            for (int w=34; w<=41; w++) {
                weeks.put(new Key("X",dc,w),new WeekInput("X",dc,w,
                        w==34 && !dc.equals("D") ? 2 : 0, w==34 && dc.equals("D") ? 2 : 0,0));
                limits.put(new Scope(dc,w),20L);
            }
            if (!dc.equals("D")) rates.put(new Lane(dc,"D","Expedited_Team"),
                    new Rate(dc,"D","Expedited_Team",0,new BigDecimal(dc.equals("A") ? ".001" : ".002")));
        }
        var snap = new Snapshot("rounding",Map.of("X",sku),dcs,weeks,Map.of(),rates,List.of(),List.of(),List.of(),List.of(),Map.of(),Map.of());
        var balances = new SimulationEngine().simulate(snap,List.of()).balances();
        var solution = TransferOptimizer.solve(snap,new OperationalPolicy(snap,1,List.of()),balances,ZERO,limits,10);
        assertThat(solution.cost()).isEqualByComparingTo("0.00");
        assertThat(solution.canonical()).isTrue();
        assertThat(solution.transfers()).containsExactly(new Action(ActionType.TRANSFER,"X","B","D","Expedited_Team",34,2,null));
    }
}
