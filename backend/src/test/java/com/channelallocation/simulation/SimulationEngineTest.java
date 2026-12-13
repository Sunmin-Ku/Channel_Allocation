package com.channelallocation.simulation;

import com.channelallocation.domain.Model.*;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class SimulationEngineTest {
    private final SimulationEngine engine=new SimulationEngine();
    static BigDecimal n(String value){return new BigDecimal(value);}
    static Snapshot fixture(){
        var sku=new Sku("FRIDGE","Fridge","Refrigeration","Premium","Active",2,n("100"),n("1"),n("6"));
        var dcs=Map.of("West",new Dc("West","Retail West",n(".95"),n("20"),n("1.5"),10000,10000),
                "Northeast",new Dc("Northeast","Retail East",n(".95"),n("20"),n("1.5"),10000,10000));
        var weeks=new HashMap<Key,WeekInput>();
        for(int w=34;w<=41;w++)for(String dc:dcs.keySet())weeks.put(new Key(sku.id(),dc,w),new WeekInput(sku.id(),dc,w,w==34?(dc.equals("West")?100:10):0,30,w==34?0:30));
        var rates=new HashMap<Lane,Rate>();
        for(String from:dcs.keySet())for(String to:dcs.keySet())if(!from.equals(to))for(String mode:List.of("Standard_LTL","Expedited_Team"))rates.put(new Lane(from,to,mode),new Rate(from,to,mode,mode.equals("Standard_LTL")?1:0,n(mode.equals("Standard_LTL")?"4":"10")));
        return new Snapshot("fixture",Map.of(sku.id(),sku),dcs,weeks,Map.of(),rates,List.of(),List.of(Map.of("week", "W35")),List.of(),List.of(),Map.of(),Map.of());
    }
    static Action transfer(int week,int units,String mode){return new Action(ActionType.TRANSFER,"FRIDGE","West","Northeast",mode,week,units,null);}
    @Test void expeditedTransferReproducesHandCalculatedEightWeekExample(){
        var baseline=engine.simulate(fixture(),List.of());var planned=engine.simulate(fixture(),List.of(transfer(34,20,"Expedited_Team")));
        assertThat(baseline.totalCost()).isEqualByComparingTo("2960");assertThat(planned.totalCost()).isEqualByComparingTo("600");
        assertThat(planned.fillRate()).isEqualByComparingTo("1");
        assertThat(baseline.totalCost().subtract(planned.totalCost())).isEqualByComparingTo("2360");
        planned.balances().forEach(r->assertThat(r.opening()+r.factoryReceipts()+r.transferIn()-r.transferOut()-r.fulfilled()).isEqualTo(r.ending()));
    }
    @Test void standardTransferCannotRecoverPriorWeekLostSales(){
        var result=engine.simulate(fixture(),List.of(transfer(34,20,"Standard_LTL")));
        assertThat(result.totalCost()).isEqualByComparingTo("3020");
        assertThat(result.balances().stream().filter(r->r.dc().equals("Northeast")&&r.week()==34).findFirst().orElseThrow().shortUnits()).isEqualTo(20);
    }
    @Test void duplicateActionsCannotIndividuallyBypassInventoryLimit(){
        assertThatThrownBy(()->engine.simulate(fixture(),List.of(transfer(34,60,"Expedited_Team"),transfer(34,60,"Expedited_Team"))))
                .isInstanceOf(PlanValidationException.class).satisfies(e->assertThat(((PlanValidationException)e).violations().getFirst().code()).isEqualTo("INSUFFICIENT_STOCK"));
    }
    @Test void circularSameWeekReceiptsCannotFinanceOutboundTransfers(){
        Action reverse=new Action(ActionType.TRANSFER,"FRIDGE","Northeast","West","Expedited_Team",34,20,null);
        assertThatThrownBy(()->engine.simulate(fixture(),List.of(transfer(34,20,"Expedited_Team"),reverse))).isInstanceOf(PlanValidationException.class);
    }
    @Test void terminalStandardTransferRemainsInTransit(){
        var r=engine.simulate(fixture(),List.of(transfer(41,20,"Standard_LTL")));
        assertThat(r.terminalInTransitUnits()).isEqualTo(20);assertThat(r.costs().freight()).isEqualByComparingTo("80");
        assertThat(r.balances().stream().filter(b->b.dc().equals("Northeast")&&b.week()==41).findFirst().orElseThrow().transferIn()).isZero();
    }
    @Test void zeroDemandProducesFiniteMoneyAndNullWos(){
        Snapshot f=fixture();var weeks=new HashMap<Key,WeekInput>();
        f.weeks().forEach((k,v)->weeks.put(k,new WeekInput(v.sku(),v.dc(),v.week(),v.opening(),0,0)));
        var r=engine.simulate(copy(f,weeks,Map.of()),List.of());
        assertThat(r.fillRate()).isEqualByComparingTo("1");assertThat(r.costs().overflow()).isEqualByComparingTo("5280");
        assertThat(r.balances()).allMatch(b->b.wos()==null&&b.shortUnits()==0);
    }
    @Test void promoPenaltyIsAppliedOnlyWhenAggregateDcFillMissesSla(){
        Snapshot f=fixture();var weeks=new HashMap<>(f.weeks());weeks.put(new Key("FRIDGE","Northeast",35),new WeekInput("FRIDGE","Northeast",35,0,40,30));
        var r=engine.simulate(copy(f,weeks,Map.of()),List.of());
        assertThat(r.balances().stream().filter(b->b.dc().equals("Northeast")&&b.week()==35).findFirst().orElseThrow().costs().compliance()).isEqualByComparingTo("300");
    }
    @Test void poPullMovesReceiptAndChargesEarlierActionWeek(){
        Snapshot f=fixture();Po po=new Po("PO1","FRIDGE","Northeast",36,30,"Factory Scheduled",true,true);
        var r=engine.simulate(copy(f,f.weeks(),Map.of(po.id(),po)),List.of(new Action(ActionType.PULL_FORWARD,null,null,null,null,35,10,"PO1")));
        assertThat(r.costs().poFees()).isEqualByComparingTo("550");
        assertThat(r.balances().stream().filter(b->b.dc().equals("Northeast")&&b.week()==35).findFirst().orElseThrow().factoryReceipts()).isEqualTo(40);
        assertThat(r.balances().stream().filter(b->b.dc().equals("Northeast")&&b.week()==36).findFirst().orElseThrow().factoryReceipts()).isEqualTo(20);
    }
    @Test void poAdjustmentsCannotReuseOriginalVolume(){
        Snapshot f=fixture();Po po=new Po("PO1","FRIDGE","Northeast",36,30,"Factory Scheduled",true,true);
        assertThatThrownBy(()->engine.simulate(copy(f,f.weeks(),Map.of(po.id(),po)),List.of(new Action(ActionType.PULL_FORWARD,null,null,null,null,null,20,"PO1"),new Action(ActionType.DEFER,null,null,null,null,null,20,"PO1"))))
                .isInstanceOf(PlanValidationException.class);
    }
    @Test void portLockOverridesIncorrectMutabilityFlags(){
        Snapshot f=fixture();Po po=new Po("PO1","FRIDGE","Northeast",36,30,"Port Dwell",true,true);
        assertThatThrownBy(()->engine.simulate(copy(f,f.weeks(),Map.of(po.id(),po)),List.of(new Action(ActionType.DEFER,null,null,null,null,null,10,"PO1"))))
                .isInstanceOf(PlanValidationException.class).satisfies(e->assertThat(((PlanValidationException)e).violations().getFirst().code()).isEqualTo("PO_LOCKED"));
    }
    static Snapshot copy(Snapshot f,Map<Key,WeekInput> weeks,Map<String,Po> pos){return new Snapshot(f.id(),f.skus(),f.dcs(),weeks,pos,f.rates(),f.history(),f.promos(),f.messages(),f.sources(),f.hashes(),f.counts());}
}
