package com.channelallocation.planning;

import com.channelallocation.domain.Model.*;
import com.channelallocation.ingestion.DataService;
import com.channelallocation.simulation.SimulationEngine;
import com.channelallocation.simulation.CarrierPolicy;
import org.springframework.core.io.ClassPathResource;
import com.channelallocation.simulation.OperationalPolicy;
import com.channelallocation.rules.RuleRepository;
import java.io.IOException;
import com.channelallocation.simulation.SimulationEngine.*;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

@Service
public class PlanningService {
    private final DataService data;
    private final SimulationEngine engine=new SimulationEngine();
    private final String backendVersion;
    private final RuleRepository rules;
    private record Context(OperationalPolicy policy,Result baseline) {}
    private volatile Context cached;

    public PlanningService(DataService data, RuleRepository rules) throws IOException {
        this.data=data;
        this.rules=rules;
        var build = new Properties();
        try (var input = new ClassPathResource("META-INF/workbench-version.properties").getInputStream()) {
            build.load(input);
        }
        backendVersion = build.getProperty("version") + " · " + build.getProperty("source").substring(0, 10);
    }
    private Context context(){
        var policy=rules.current(); var c=cached;
        if(c==null || c.policy.version!=policy.version){
            c=new Context(policy,engine.simulate(data.snapshot(),List.of(),policy)); cached=c;
        }
        return c;
    }
    private String status(OperationalPolicy p){return p.version==0?"PENDING_EXTRACTION":p.conflicts().isEmpty()?"VERIFIED":"CONFLICT";}
    private List<String> warnings(OperationalPolicy p){
        return p.conflicts().isEmpty()?List.of():List.of("Unresolved rule conflicts: "+String.join(", ",p.conflicts()));
    }
    public record Summary(Costs costs,BigDecimal totalCost,BigDecimal fillRate,long demandUnits,long fulfilledUnits,
                          int stockoutDcWeeks,int overflowDcWeeks,int terminalInTransitUnits,int deferredUnits,List<RegionalExposure> regions) {}
    public record Product(Sku sku,BigDecimal totalCost,int shortUnits,int shortageWeeks,int overflowWeeks,List<RegionalExposure> regions) {}
    public record Portfolio(String snapshotId,String engineVersion,String backendVersion,String ruleStatus,Summary baseline,List<Product> products,
                            List<String> dcs,Map<String,Integer> sourceCounts,List<String> warnings) {}
    public record HistorySummary(String dc,int observations,int validSellOutWeeks,BigDecimal averageSellOut,
                                 BigDecimal recentSixWeekAverageSellOut,int recentValidWeeks) {}
    public record Detail(Sku sku,List<Balance> balances,List<Po> purchaseOrders,List<Map<String,String>> history,
                         List<HistorySummary> historySummary,List<Map<String,String>> promotions,List<Rate> routes) {}
    public record Comparison(String snapshotId,String engineVersion,long draftVersion,String ruleStatus,Summary baseline,
                             Summary planned,BigDecimal netSavings,List<Balance> balances,List<String> warnings,List<CarrierPolicy.Check> carrierChecks,long ruleVersion,List<OperationalPolicy.FinanceCheck> financeChecks) {}
    public record RegionalExposure(String dc, long shortUnits, BigDecimal overflowCost, long eolProducts, long stockOnHand) {}

    public Summary summary(Result result) {
        var regions = regionalExposure(result.balances());
        return new Summary(result.costs(), result.totalCost(), result.fillRate(), result.demandUnits(),
                result.fulfilledUnits(), result.stockoutDcWeeks(), result.overflowDcWeeks(),
                result.terminalInTransitUnits(), result.deferredUnits(), regions);
    }

    private List<RegionalExposure> regionalExposure(List<Balance> balances) {
        var byRegion = balances.stream().collect(
                java.util.stream.Collectors.groupingBy(Balance::dc, TreeMap::new, java.util.stream.Collectors.toList()));
        return byRegion.entrySet().stream().map(entry -> {
            var rows = entry.getValue();
            long shortUnits = rows.stream().mapToLong(Balance::shortUnits).sum();
            BigDecimal overflowCost = rows.stream().map(row -> row.costs().overflow())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            int firstWeek = rows.stream().mapToInt(Balance::week).min().orElse(34);
            long eolProducts = rows.stream().filter(r -> r.week() == firstWeek && r.opening() > 0
                    && data.snapshot().skus().get(r.sku()).lifecycle().equals("EOL"))
                    .map(Balance::sku).distinct().count();
            long stockOnHand = rows.stream().filter(r -> r.week() == firstWeek).mapToLong(Balance::opening).sum();
            return new RegionalExposure(entry.getKey(), shortUnits, overflowCost, eolProducts, stockOnHand);
        }).toList();

    }
    public record EndOfLifeExposure(long distinctProducts, BigDecimal holdingCost, long endingUnits, List<RegionalExposure> regions) {}

    public EndOfLifeExposure endOfLifeExposure(String region) {
        var rows = context().baseline.balances().stream()
                .filter(b -> "all".equalsIgnoreCase(region) || b.dc().equalsIgnoreCase(region))
                .filter(b -> "EOL".equals(data.snapshot().skus().get(b.sku()).lifecycle()))
                .toList();
        long stockedProducts = rows.stream().filter(b -> b.week() == 34 && b.opening() > 0)
                .map(Balance::sku).distinct().count();
        var holding = rows.stream().map(b -> b.costs().holding()).reduce(BigDecimal.ZERO, BigDecimal::add);
        long ending = rows.stream().filter(b -> b.week() == 41).mapToLong(Balance::ending).sum();
        return new EndOfLifeExposure(stockedProducts, holding, ending, regionalExposure(rows));
    }

    public Portfolio portfolio(){
        var c=context(); var baseline=c.baseline;
        var grouped=new HashMap<String,List<Balance>>();baseline.balances().forEach(b->grouped.computeIfAbsent(b.sku(),k->new ArrayList<>()).add(b));
        List<Product> products=data.snapshot().skus().values().stream().map(s->{var rows=grouped.get(s.id());
            return new Product(s,rows.stream().map(b->b.costs().total()).reduce(BigDecimal.ZERO,BigDecimal::add),rows.stream().mapToInt(Balance::shortUnits).sum(),
                    (int)rows.stream().filter(b->b.shortUnits()>0).count(),(int)rows.stream().filter(b->b.overflowUnits().signum()>0).count(),regionalExposure(rows));
        }).sorted(Comparator.comparing(Product::totalCost).reversed().thenComparing(p->p.sku().id())).toList();
        return new Portfolio(data.snapshot().id(),SimulationEngine.VERSION,backendVersion,status(c.policy),summary(baseline),products,new TreeSet<>(data.snapshot().dcs().keySet()).stream().toList(),data.snapshot().counts(),warnings(c.policy));
    }
    public Detail detail(String sku){
        Sku item=data.snapshot().skus().get(sku);if(item==null)throw new NoSuchElementException("Unknown SKU");
        var history=data.snapshot().history().stream().filter(r->r.get("sku").equals(sku)).sorted(Comparator.comparing((Map<String,String> r)->r.get("week")).thenComparing(r->r.get("region_dc"))).toList();
        List<HistorySummary> summaries=new TreeSet<>(data.snapshot().dcs().keySet()).stream().map(dc->{
            var rows=history.stream().filter(r->r.get("region_dc").equals(dc)).toList();
            var valid=rows.stream().filter(r->!r.get("edi_feed_status").equals("MISSING_FEED")).toList();
            var recent=rows.subList(Math.max(0,rows.size()-6),rows.size()).stream().filter(r->!r.get("edi_feed_status").equals("MISSING_FEED")).toList();
            return new HistorySummary(dc,rows.size(),valid.size(),average(valid),average(recent),recent.size());
        }).toList();
        return new Detail(item,context().baseline.balances().stream().filter(b->b.sku().equals(sku)).toList(),
                data.snapshot().pos().values().stream().filter(p->p.sku().equals(sku)).sorted(Comparator.comparingInt(Po::week).thenComparing(Po::id)).toList(),
                history,summaries,data.snapshot().promos().stream().filter(r->r.get("sku").equals(sku)).toList(),
                data.snapshot().rates().values().stream().sorted(Comparator.comparing(Rate::fromDc).thenComparing(Rate::toDc).thenComparing(Rate::mode)).toList());
    }
    public Comparison simulate(String snapshotId,long version,List<Action> actions){
        if(!data.snapshot().id().equals(snapshotId))throw new StaleSnapshotException();
        var c=context(); var policy=c.policy;
        var carrierChecks=policy.validate(data.snapshot(),actions);
        Result planned=engine.simulate(data.snapshot(),actions,policy);
        if(!actions.isEmpty())com.channelallocation.simulation.CapacityChecks.validate(data.snapshot(),c.baseline,planned);
        return new Comparison(snapshotId,SimulationEngine.VERSION,version,status(policy),summary(c.baseline),summary(planned),
                c.baseline.totalCost().subtract(planned.totalCost()),planned.balances(),warnings(policy),carrierChecks,
                policy.version,policy.finance(data.snapshot(),actions));
    }
    private BigDecimal average(List<Map<String,String>> rows){if(rows.isEmpty())return null;return rows.stream().map(r->new BigDecimal(r.get("sell_out_units"))).reduce(BigDecimal.ZERO,BigDecimal::add).divide(BigDecimal.valueOf(rows.size()),2,RoundingMode.HALF_UP);}
    public static class StaleSnapshotException extends RuntimeException {}
}
