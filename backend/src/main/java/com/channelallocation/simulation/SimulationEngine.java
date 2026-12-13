package com.channelallocation.simulation;

import com.channelallocation.domain.Model.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Pure deterministic model; no network, database or LLM calls. */
public final class SimulationEngine {
    public static final String VERSION="1.0.0";
    private static final BigDecimal ZERO=BigDecimal.ZERO;
    public record Costs(BigDecimal lostMargin,BigDecimal compliance,BigDecimal freight,
                        BigDecimal poFees,BigDecimal holding,BigDecimal overflow) {
        public static Costs zero(){return new Costs(ZERO,ZERO,ZERO,ZERO,ZERO,ZERO);}
        public BigDecimal total(){return lostMargin.add(compliance).add(freight).add(poFees).add(holding).add(overflow).setScale(2,RoundingMode.HALF_UP);}
        public Costs add(Costs c){return new Costs(lostMargin.add(c.lostMargin),compliance.add(c.compliance),freight.add(c.freight),poFees.add(c.poFees),holding.add(c.holding),overflow.add(c.overflow));}
        public Costs withCompliance(BigDecimal value){return new Costs(lostMargin,value,freight,poFees,holding,overflow);}
    }
    public record Balance(String sku,String dc,int week,int opening,int factoryReceipts,int transferIn,int transferOut,
                          int demand,int fulfilled,int shortUnits,int ending,BigDecimal wos,BigDecimal overflowUnits,Costs costs) {
        Balance penalty(BigDecimal value){return new Balance(sku,dc,week,opening,factoryReceipts,transferIn,transferOut,demand,fulfilled,shortUnits,ending,wos,overflowUnits,costs.withCompliance(value));}
    }
    public record Result(String snapshotId,String engineVersion,Costs costs,BigDecimal totalCost,BigDecimal fillRate,
                         long demandUnits,long fulfilledUnits,int stockoutDcWeeks,int overflowDcWeeks,
                         int terminalInTransitUnits,int deferredUnits,List<Balance> balances) {}
    private record ItemDc(String sku,String dc) {}
    private record DcWeek(String dc,int week) {}

    public static BigDecimal poFee(boolean pull,int units){ return BigDecimal.valueOf(pull?55:12).multiply(BigDecimal.valueOf(units)); }
    public Result simulate(Snapshot snapshot,List<Action> actions) {
        return simulate(snapshot, actions, null);
    }
    public Result simulate(Snapshot snapshot,List<Action> actions,OperationalPolicy policy) {
        if(actions==null)actions=List.of();
        var errors=new ArrayList<Violation>();
        if(actions.size()>1000)throw new PlanValidationException(List.of(new Violation("TOO_MANY_ACTIONS","At most 1,000 actions per simulation",null)));
        var out=new HashMap<Key,Integer>();var expeditedIn=new HashMap<Key,Integer>();var standardIn=new HashMap<Key,Integer>();
        var poDelta=new HashMap<Key,Integer>();var freight=new HashMap<Key,BigDecimal>();var poFees=new HashMap<Key,BigDecimal>();
        var poUsed=new HashMap<String,Integer>();int terminal=0,deferred=0;
        for(int i=0;i<actions.size();i++) {
            Action a=actions.get(i);
            if(a==null||a.type()==null||a.units()==null||a.units()<=0||a.units()>1_000_000){errors.add(new Violation("INVALID_ACTION","Type and positive integer quantity up to 1,000,000 are required",i));continue;}
            if(a.type()==ActionType.TRANSFER){
                if(!snapshot.skus().containsKey(a.sku()==null?"":a.sku())||a.week()==null||a.week()<34||a.week()>41){errors.add(new Violation("INVALID_SCOPE","Known SKU and ship week W34–W41 required",i));continue;}
                Rate rate=snapshot.rates().get(new Lane(a.fromDc(),a.toDc(),a.mode()));
                if(rate==null){errors.add(new Violation("INVALID_ROUTE","Choose different known DCs and a valid transport mode",i));continue;}
                Key source=new Key(a.sku(),a.fromDc(),a.week());Key dest=new Key(a.sku(),a.toDc(),a.week()+rate.lag());
                out.merge(source,a.units(),Math::addExact);
                if(dest.week()>41)terminal=Math.addExact(terminal,a.units());
                else (rate.lag()==0?expeditedIn:standardIn).merge(dest,a.units(),Math::addExact);
                freight.merge(source,rate.freight().multiply(BigDecimal.valueOf(a.units())),BigDecimal::add);
            } else {
                Po po=snapshot.pos().get(a.poId()==null?"":a.poId());
                if(po==null){errors.add(new Violation("UNKNOWN_PO","Select a known factory PO line",i));continue;}
                if((a.sku()!=null&&!a.sku().equals(po.sku()))||(a.fromDc()!=null&&!a.fromDc().equals(po.dc()))){errors.add(new Violation("PO_SCOPE_MISMATCH","PO line determines its SKU and DC",i));continue;}
                int used=poUsed.merge(po.id(),a.units(),Math::addExact);
                if(used>po.units()){errors.add(new Violation("PO_VOLUME_EXCEEDED","Combined adjustments exceed original units for "+po.id(),i));continue;}
                boolean locked=po.status().equals("On Water")||po.status().equals("Port Dwell");
                boolean pull=a.type()==ActionType.PULL_FORWARD;
                if(locked || (pull&&(!po.canPull()||snapshot.skus().get(po.sku()).lifecycle().equals("EOL"))) || (!pull&&!po.canDefer())){
                    errors.add(new Violation("PO_LOCKED","PO status, lifecycle or mutability blocks this change: "+po.id(),i));continue;
                }
                int actionWeek=pull?po.week()-1:po.week();
                if(actionWeek<34){errors.add(new Violation("BEFORE_HORIZON","Cannot pull a receipt before W34",i));continue;}
                if(a.week()!=null&&a.week()!=actionWeek){errors.add(new Violation("INVALID_ACTION_WEEK","This PO action is billed in W"+actionWeek,i));continue;}
                poDelta.merge(new Key(po.sku(),po.dc(),po.week()),-a.units(),Math::addExact);
                if(pull)poDelta.merge(new Key(po.sku(),po.dc(),actionWeek),a.units(),Math::addExact);else deferred=Math.addExact(deferred,a.units());
                poFees.merge(new Key(po.sku(),po.dc(),actionWeek),poFee(pull,a.units()),BigDecimal::add);
            }
        }
        if(!errors.isEmpty())throw new PlanValidationException(errors);
        var averages=new HashMap<ItemDc,BigDecimal>();
        snapshot.weeks().values().forEach(w->averages.merge(new ItemDc(w.sku(),w.dc()),BigDecimal.valueOf(w.demand()),BigDecimal::add));
        averages.replaceAll((k,v)->v.divide(BigDecimal.valueOf(8)));
        var last=new HashMap<ItemDc,Integer>();var balances=new ArrayList<Balance>();
        var skuIds=new TreeSet<>(snapshot.skus().keySet());var dcIds=new TreeSet<>(snapshot.dcs().keySet());
        var promoWeeks = snapshot.promotionWeeks();
        for(int week=34;week<=41;week++) {
            var weekRows=new ArrayList<Balance>();
            for(String skuId:skuIds)for(String dcId:dcIds){
                Key key=new Key(skuId,dcId,week);ItemDc itemDc=new ItemDc(skuId,dcId);WeekInput input=snapshot.weeks().get(key);Sku sku=snapshot.skus().get(skuId);
                int opening=week==34?input.opening():last.get(itemDc);
                int receipts=input.inbound()+poDelta.getOrDefault(key,0),priorArrivals=standardIn.getOrDefault(key,0),departures=out.getOrDefault(key,0);
                int available=Math.addExact(Math.addExact(opening,receipts),priorArrivals);
                if(receipts<0||departures>available){errors.add(new Violation("INSUFFICIENT_STOCK",skuId+" / "+dcId+" / W"+week+": requested "+departures+" outbound; "+available+" available before same-week transfers",null));continue;}
                int sameWeek=expeditedIn.getOrDefault(key,0);int forRetail=Math.addExact(available-departures,sameWeek);
                int fulfilled=Math.min(input.demand(),forRetail),shortUnits=input.demand()-fulfilled,ending=forRetail-fulfilled;
                BigDecimal avg=averages.get(itemDc),excess=BigDecimal.valueOf(ending).subtract(avg.multiply(BigDecimal.TEN)).max(ZERO);
                BigDecimal wos=avg.signum()==0?null:BigDecimal.valueOf(ending).divide(avg,4,RoundingMode.HALF_UP);
                Costs costs=new Costs(sku.margin().multiply(BigDecimal.valueOf(shortUnits)),ZERO,freight.getOrDefault(key,ZERO),poFees.getOrDefault(key,ZERO),
                        sku.holding().multiply(BigDecimal.valueOf(ending)),(policy==null?sku.overflow():policy.overflow(dcId,week,sku.overflow())).multiply(excess));
                weekRows.add(new Balance(skuId,dcId,week,opening,receipts,priorArrivals+sameWeek,departures,input.demand(),fulfilled,shortUnits,ending,wos,excess,costs));
                last.put(itemDc,ending);
            }
            // Do not cascade an invalid week or fabricate replacement balances.
            if(!errors.isEmpty())throw new PlanValidationException(errors);
            var demandByDc=new HashMap<String,Long>();var fulfilledByDc=new HashMap<String,Long>();
            weekRows.forEach(r->{demandByDc.merge(r.dc(),(long)r.demand(),Long::sum);fulfilledByDc.merge(r.dc(),(long)r.fulfilled(),Long::sum);});
            for(Balance r:weekRows){
                Dc dc=snapshot.dcs().get(r.dc());long demand=demandByDc.get(r.dc());
                boolean breach=BigDecimal.valueOf(fulfilledByDc.get(r.dc())).compareTo(dc.sla().multiply(BigDecimal.valueOf(demand)))<0;
                BigDecimal multiplier=promoWeeks.contains(week)?dc.promoMultiplier():BigDecimal.ONE;
                balances.add(r.penalty(breach?dc.penalty().multiply(multiplier).multiply(BigDecimal.valueOf(r.shortUnits())):ZERO));
            }
        }
        Costs costs=Costs.zero();long demand=0,filled=0;var stockouts=new HashSet<DcWeek>();var overflow=new HashSet<DcWeek>();
        for(Balance r:balances){costs=costs.add(r.costs());demand+=r.demand();filled+=r.fulfilled();if(r.shortUnits()>0)stockouts.add(new DcWeek(r.dc(),r.week()));if(r.overflowUnits().signum()>0)overflow.add(new DcWeek(r.dc(),r.week()));}
        BigDecimal fillRate=demand==0?BigDecimal.ONE:BigDecimal.valueOf(filled).divide(BigDecimal.valueOf(demand),6,RoundingMode.HALF_UP);
        return new Result(snapshot.id(),VERSION,costs,costs.total(),fillRate,demand,filled,stockouts.size(),overflow.size(),terminal,deferred,List.copyOf(balances));
    }
}
