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
    public final PlanningTerms terms;
    private record Context(OperationalPolicy policy,Result baseline) {}
    private volatile Context cached;

    public PlanningService(DataService data, RuleRepository rules) throws IOException {
        this.data=data;
        this.rules=rules;
        terms = new PlanningTerms(data.snapshot());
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
        if (p.version == 0) return List.of("Starter message review is pending. Simulations are provisional until the complete rule set is available. Approval is blocked.");
        return p.conflicts().isEmpty()?List.of():List.of("Unresolved rule conflicts: "+String.join(", ",p.conflicts()));
    }
    public record PromotionRisk(String promoId, String sku, String dc, int week, int shortUnits, String placement) {}
    public record Summary(Costs costs,BigDecimal totalCost,BigDecimal fillRate,long demandUnits,long fulfilledUnits,
                          int stockoutDcWeeks,int overflowDcWeeks,int terminalInTransitUnits,int deferredUnits,List<RegionalExposure> regions,List<PromotionRisk> promotionRisks) {}
    public record Product(Sku sku,BigDecimal totalCost,int shortUnits,int shortageWeeks,int overflowWeeks,List<RegionalExposure> regions) {}
    public record Portfolio(String snapshotId,String engineVersion,String backendVersion,String ruleStatus,Summary baseline,List<Product> products,
                            List<String> dcs,List<Integer> promotionWeeks,Map<String,Integer> sourceCounts,List<String> warnings) {}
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
                result.terminalInTransitUnits(), result.deferredUnits(), regions, promotionRisks(result.balances()));
    }

    private List<PromotionRisk> promotionRisks(List<Balance> balances) {
        var shortages = new HashMap<Key, Integer>();
        for (var row : balances) {
            if (row.shortUnits() > 0) shortages.put(new Key(row.sku(), row.dc(), row.week()), row.shortUnits());
        }
        var risks = new ArrayList<PromotionRisk>();
        for (var promo : data.snapshot().promos()) {
            if (!Boolean.parseBoolean(promo.get("zero_grace_otif"))) continue;
            var key = new Key(promo.get("sku"), promo.get("dc"), Integer.parseInt(promo.get("week").substring(1)));
            var shortage = shortages.get(key);
            if (shortage != null) risks.add(new PromotionRisk(promo.get("promo_id"), key.sku(), key.dc(),
                    key.week(), shortage, promo.get("placement_tier")));
        }
        risks.sort(Comparator.comparingInt(PromotionRisk::week).thenComparing(PromotionRisk::dc)
                .thenComparing(PromotionRisk::sku).thenComparing(PromotionRisk::promoId));
        return List.copyOf(risks);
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
        return new Portfolio(data.snapshot().id(),SimulationEngine.VERSION,backendVersion,status(c.policy),summary(baseline),products,new TreeSet<>(data.snapshot().dcs().keySet()).stream().toList(),data.snapshot().promotionWeeks(),data.snapshot().counts(),warnings(c.policy));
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
        return simulate(snapshotId, version, actions, context());
    }
    private Comparison simulate(String snapshotId, long version, List<Action> actions, Context c) {
        var policy=c.policy;
        var carrierChecks=policy.validate(data.snapshot(),actions);
        Result planned=engine.simulate(data.snapshot(),actions,policy);
        if(!actions.isEmpty())com.channelallocation.simulation.CapacityChecks.validate(data.snapshot(),c.baseline,planned);
        return new Comparison(snapshotId,SimulationEngine.VERSION,version,status(policy),summary(c.baseline),summary(planned),
                c.baseline.totalCost().subtract(planned.totalCost()),planned.balances(),warnings(policy),carrierChecks,
                policy.version,policy.finance(data.snapshot(),actions));
    }
    public record TransferStep(Action action, int arrivalWeek, BigDecimal freight) {}
    public record FulfillmentPlan(List<TransferStep> steps, Comparison result) {}

    public record Candidate(String name, FulfillmentPlan plan, List<Integer> remove, long shortUnits, long transferCount) {}
    public record PlanChoice(Candidate best, List<Candidate> candidates, String searchStatus) {}

    public PlanChoice compareTransfers(List<Action> draft, Comparison start, List<Balance> rows) {
        var c = context();
        var scopes = new HashSet<Key>();
        rows.forEach(b -> scopes.add(new Key(b.sku(), b.dc(), b.week())));
        var candidates = new ArrayList<Candidate>();
        Candidate canonical = null;
        candidates.add(score("Current draft", new FulfillmentPlan(List.of(), start), List.of(), draft, scopes));
        String searchStatus = "Scoped results compare feasible transfer strategies. Ask about all products and warehouses for portfolio cost optimization.";
        if (c.policy.version == start.ruleVersion() && "VERIFIED".equals(start.ruleStatus())) {
            candidates.add(score("Freight-first", buildTransfers(draft, start, rows, c, false), List.of(), draft, scopes));
            candidates.add(score("Earlier standard replenishment", buildTransfers(draft, start, rows, c, true), List.of(), draft, scopes));
            if (rows.size() == start.balances().size()) {
                int poLines = (int) draft.stream().filter(a -> a.type() != ActionType.TRANSFER).count();
                var solution = TransferOptimizer.solve(data.snapshot(), c.policy, start.balances(), start.planned().costs().poFees(),
                        com.channelallocation.simulation.CapacityChecks.palletLimits(data.snapshot(), c.baseline), 1000 - poLines);
                searchStatus = solution.status();
                if (solution.cost() != null) {
                    var optimized = replayTransfers(solution, draft, start, scopes, c);
                    if (optimized != null) {
                        candidates.add(optimized);
                        if (solution.canonical()) canonical = optimized;
                    }
                    else searchStatus = "The solver result could not be verified against the simulation. Showing other validated plans.";
                }
            }
        } else searchStatus = "Operational rules changed or need verification. Run the comparison again.";
        var preferred = canonical;
        var ranking = Comparator.comparingLong(Candidate::shortUnits)
                .thenComparing(Comparator.comparingLong((Candidate x) -> x.plan().result().planned().fulfilledUnits()).reversed())
                .thenComparing(x -> x.plan().result().planned().totalCost())
                .thenComparingLong(Candidate::transferCount).thenComparing(x -> x != preferred).thenComparingInt(x -> x.remove().size());
        return new PlanChoice(Collections.min(candidates, ranking), candidates, searchStatus);
    }

    private Candidate score(String name, FulfillmentPlan plan, List<Integer> remove, List<Action> draft, Set<Key> scopes) {
        long missing = plan.result().balances().stream().filter(b -> scopes.contains(new Key(b.sku(), b.dc(), b.week())))
                .mapToLong(Balance::shortUnits).sum();
        long count = draft.stream().filter(a -> a.type() == ActionType.TRANSFER).count() - remove.size() + plan.steps().size();
        return new Candidate(name, plan, List.copyOf(remove), missing, count);
    }

    private Candidate replayTransfers(TransferOptimizer.Solution solution, List<Action> draft, Comparison start,
                                      Set<Key> scopes, Context c) {
        var remaining = new LinkedHashMap<Action,Integer>();
        solution.transfers().forEach(a -> remaining.merge(a, 1, Integer::sum));
        var combined = new ArrayList<Action>();
        var remove = new ArrayList<Integer>();
        for (int i = 0; i < draft.size(); i++) {
            var a = draft.get(i);
            if (a.type() == ActionType.TRANSFER) {
                int count = remaining.getOrDefault(a, 0);
                if (count == 0) { remove.add(i); continue; }
                remaining.put(a, count - 1);
            }
            combined.add(a);
        }
        var steps = new ArrayList<TransferStep>();
        remaining.forEach((a, count) -> {
            var rate = data.snapshot().rates().get(new Lane(a.fromDc(), a.toDc(), a.mode()));
            for (int i = 0; i < count; i++) {
                combined.add(a);
                steps.add(new TransferStep(a, a.week() + rate.lag(), rate.freight().multiply(BigDecimal.valueOf(a.units()))));
            }
        });
        try {
            var result = simulate(start.snapshotId(), 0, combined, c);
            if (result.planned().fulfilledUnits() != result.planned().demandUnits()
                    || result.planned().totalCost().compareTo(solution.cost()) != 0) return null;
            return score("Data-driven optimizer", new FulfillmentPlan(steps, result), remove, draft, scopes);
        } catch (com.channelallocation.simulation.PlanValidationException invalid) {
            return null;
        }
    }

    /** Cover chronological shortages with surplus that the donor can spare through W41. */
    private FulfillmentPlan buildTransfers(List<Action> draft, Comparison start, List<Balance> scopedRows, Context c, boolean batch) {
        var actions = new ArrayList<>(draft);
        var steps = new ArrayList<TransferStep>();
        var current = start;
        var rates = data.snapshot().rates().values().stream()
                .sorted(Comparator.comparing(Rate::freight).thenComparing(Rate::fromDc).thenComparing(Rate::mode)).toList();
        var shortages = scopedRows.stream().filter(b -> b.shortUnits() > 0)
                .sorted(Comparator.comparingInt(Balance::week).thenComparing(Balance::sku).thenComparing(Balance::dc)).toList();
        int attempts = 0;
        for (var gap : shortages) {
            var destination = current.balances().stream().filter(b -> b.sku().equals(gap.sku())
                    && b.dc().equals(gap.dc()) && b.week() >= gap.week()).toList();
            int remaining = destination.stream().filter(b -> b.week() == gap.week()).findFirst().orElseThrow().shortUnits();
            if (remaining == 0) continue;
            int future = batch ? destination.stream().filter(b -> b.week() > gap.week()).mapToInt(Balance::shortUnits).sum() : 0;
            for (var rate : rates) {
                if (remaining == 0 || actions.size() >= 1000) break;
                int ship = gap.week() - rate.lag();
                if (ship < 34 || !rate.toDc().equals(gap.dc())) continue;
                int surplus = current.balances().stream().filter(b -> b.sku().equals(gap.sku())
                        && b.dc().equals(rate.fromDc()) && b.week() >= ship).mapToInt(Balance::ending).min().orElse(0);
                var lane = new Lane(rate.fromDc(), rate.toDc(), rate.mode());
                int cap = c.policy.laneRule(lane, ship).map(e -> e.rule().value()).map(BigDecimal::intValueExact)
                        .orElse(Integer.MAX_VALUE);
                long booked = actions.stream().filter(a -> a.type() == ActionType.TRANSFER && a.week() == ship
                        && lane.equals(new Lane(a.fromDc(), a.toDc(), a.mode()))).mapToLong(Action::units).sum();
                int units = (int)Math.min(Math.min(remaining + (rate.lag() > 0 ? future : 0), surplus), cap - booked);
                if (units <= 0) continue;
                var move = new Action(ActionType.TRANSFER, gap.sku(), rate.fromDc(), gap.dc(), rate.mode(), ship, units, null);
                if (++attempts > 160) return new FulfillmentPlan(List.copyOf(steps), current);
                var proposed = new ArrayList<>(actions);
                proposed.add(move);
                try {
                    var next = simulate(start.snapshotId(), 0, proposed, c);
                    if (next.planned().fulfilledUnits() - current.planned().fulfilledUnits() != units) continue;
                    actions.add(move);
                    steps.add(new TransferStep(move, gap.week(), rate.freight().multiply(BigDecimal.valueOf(units))));
                    current = next;
                    future -= Math.max(0, units - remaining);
                    remaining = Math.max(0, remaining - units);
                } catch (com.channelallocation.simulation.PlanValidationException unavailable) {
                    // Try the next route if the combined plan violates a capacity or inventory rule.
                }
            }
        }
        return new FulfillmentPlan(List.copyOf(steps), current);
    }

    public String compareSellOut(String retailer, String targetWeek) {
        String dc = terms.warehouse("", retailer);
        if (!data.snapshot().dcs().containsKey(dc)) return "Please name one retailer or warehouse for the sell-out comparison.";
        String account = data.snapshot().dcs().get(dc).retailer();
        var weeks = new TreeMap<String, Map<String, Integer>>();
        for (var row : data.snapshot().history()) {
            if (!account.equals(row.get("retailer"))) continue;
            var week = weeks.computeIfAbsent(row.get("week"), k -> new HashMap<>());
            if (!"MISSING_FEED".equals(row.get("edi_feed_status")))
                week.put(row.get("sku"), Integer.parseInt(row.get("sell_out_units")));
        }
        String requested = targetWeek.strip().toUpperCase(Locale.ROOT);
        var latest = weeks.descendingKeySet().stream().filter(w -> requested.equals("LATEST")
                || w.equals(requested) || w.endsWith("-" + requested)).findFirst();
        if (latest.isEmpty() || weeks.lowerKey(latest.get()) == null) return "Choose a reported week with a preceding history week.";
        var current = weeks.get(latest.get());
        String previousWeek = weeks.lowerKey(latest.get());
        var previous = weeks.get(previousWeek);
        var matched = new HashSet<>(current.keySet());
        matched.retainAll(previous.keySet());
        if (matched.isEmpty()) return "No products reported sell-out in both weeks.";
        long before = matched.stream().mapToLong(previous::get).sum();
        long after = matched.stream().mapToLong(current::get).sum();
        int missing = data.snapshot().skus().size() - current.size();
        return "%s · retailer sell-out history. For the same %d products reporting in both weeks, sales went from %,d units in %s to %,d in %s (%+,d units). %d products had missing reports in %s.%s"
                .formatted(account, matched.size(), before, previousWeek, after, latest.get(), after-before,
                        missing, latest.get(), missing > 0 ? " The full retailer total for that week is unknown." : "");
    }

    public String shortage(String snapshotId, List<Action> actions, String sku, String dc, String question, String period) {
        var requested = PlanningTerms.weeks(question);
        var events = terms.events(question);
        if (requested.isEmpty() && events.isEmpty()) {
            requested.addAll(PlanningTerms.weeks(period));
            events = terms.events(period);
        }
        if (!events.isEmpty()) {
            var eventWeeks = new TreeSet<Integer>();
            for (var promo : data.snapshot().promos()) {
                if (events.contains(promo.get("event_name")) && (sku.equals("all") || sku.equals(promo.get("sku")))
                        && (dc.equals("all") || dc.equals(promo.get("dc"))))
                    eventWeeks.add(Integer.parseInt(promo.get("week").substring(1)));
            }
            if (requested.isEmpty()) requested.addAll(eventWeeks); else requested.retainAll(eventWeeks);
            if (requested.isEmpty()) return "No matching promotion week for that product and warehouse.";
        }
        if (requested.stream().anyMatch(w -> w < 34 || w > 41)) return "Choose a forecast week between W34 and W41.";
        if (requested.isEmpty()) {
            if (!period.equalsIgnoreCase("all")) return "Please specify a forecast week or an event in the promotion calendar.";
            for (int w = 34; w <= 41; w++) requested.add(w);
        }
        var sim = simulate(snapshotId, 0, actions);
        var rows = sim.balances().stream().filter(r -> (sku.equals("all") || r.sku().equals(sku))
                && (dc.equals("all") || r.dc().equals(dc))).toList();
        if (rows.isEmpty()) return "Please specify a matching product and warehouse.";
        String scope = (sku.equals("all") ? "All products" : sku) + " · " + (dc.equals("all") ? "all warehouses" : dc);
        var lines = new ArrayList<String>();
        for (int week : requested) {
            var weekly = rows.stream().filter(r -> r.week() == week).toList();
            lines.add("W%d · %s · %,d forecast demand, %,d units short.".formatted(week, scope,
                    weekly.stream().mapToLong(Balance::demand).sum(), weekly.stream().mapToLong(Balance::shortUnits).sum()));
        }
        lines.add("%s · W34–W41 total: %,d units short.".formatted(actions.isEmpty() ? "Baseline" : "Current draft",
                rows.stream().mapToLong(Balance::shortUnits).sum()));
        return String.join("\n", lines);
    }

    public String shippingPolicy(String question, String period) {
        var policy = rules.current();
        if (!status(policy).equals("VERIFIED")) return "Resolve pending or conflicting operational rules before relying on a shipping limit.";
        var weeks = PlanningTerms.weeks(question);
        if (weeks.isEmpty()) weeks.addAll(PlanningTerms.weeks(period));
        if (weeks.stream().anyMatch(w -> w < 34 || w > 41)) return "Choose a shipment week between W34 and W41.";
        if (weeks.isEmpty()) for (int w = 34; w <= 41; w++) weeks.add(w);
        var lines = new LinkedHashMap<String,List<String>>();
        for (int week : weeks) {
            policy.expediteThreshold(week).ifPresent(e -> lines.computeIfAbsent(
                    "Executive sign-off is required when weekly network Expedited_Team freight exceeds $%,.2f (%s)."
                            .formatted(e.rule().value(), e.source()), k -> new ArrayList<>()).add("W" + week));
            data.snapshot().rates().keySet().stream().sorted(Comparator.comparing(Lane::fromDc)
                    .thenComparing(Lane::toDc).thenComparing(Lane::mode)).forEach(lane ->
                    policy.laneRule(lane, week).ifPresent(e -> lines.computeIfAbsent(
                            "%s → %s %s: %s (%s).".formatted(lane.fromDc(), lane.toDc(), lane.mode(),
                                    e.rule().value() == null ? "uncapped" : e.rule().value().toPlainString() + " combined units", e.source()),
                            k -> new ArrayList<>()).add("W" + week)));
        }
        if (lines.isEmpty()) return "No verified freight threshold or carrier cap matched the requested weeks.";
        return lines.entrySet().stream().map(e -> String.join(", ", e.getValue()) + " · " + e.getKey())
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    public String approvalNote(String snapshotId, List<Action> actions) {
        if (actions.isEmpty()) return "Add an adjustment to the draft before requesting its approval note.";
        var c = context();
        var result = simulate(snapshotId, 0, actions);
        if (result.ruleVersion() != c.policy.version) return "The rules changed during review. Request a fresh approval note.";
        if (!result.ruleStatus().equals("VERIFIED")) return "Resolve the outstanding rule checks before drafting the approval note.";
        var base = result.baseline().costs();
        var plan = result.planned().costs();
        var lines = new LinkedHashSet<String>();
        lines.add("Draft for leadership review · W34–W41 · rules v" + result.ruleVersion());
        lines.add("With %d adjustments, projected net savings are $%,.2f. Lost margin changes from $%,.2f to $%,.2f, OTIF penalties from $%,.2f to $%,.2f, and freight from $%,.2f to $%,.2f."
                .formatted(actions.size(), result.netSavings(), base.lostMargin(), plan.lostMargin(), base.compliance(),
                        plan.compliance(), base.freight(), plan.freight()));
        for (var transfer : actions) {
            if (transfer.type() != ActionType.TRANSFER) continue;
            var modes = new LinkedHashSet<>(List.of(transfer.mode(), "Standard_LTL"));
            for (var mode : modes) {
                var lane = new Lane(transfer.fromDc(), transfer.toDc(), mode);
                c.policy.laneRule(lane, transfer.week()).ifPresent(e -> lines.add("W%d %s → %s %s: %s (%s)."
                        .formatted(transfer.week(), lane.fromDc(), lane.toDc(), mode, e.rule().value() == null
                                ? "uncapped" : "combined cap " + e.rule().value() + " units", e.source())));
            }
        }
        for (var check : result.financeChecks()) lines.add("W%d expedited spend of $%,.2f exceeds the $%,.2f sign-off threshold (%s)."
                .formatted(check.week(), check.spend(), check.threshold(), check.source()));
        return String.join("\n", lines);
    }

    private BigDecimal average(List<Map<String,String>> rows){if(rows.isEmpty())return null;return rows.stream().map(r->new BigDecimal(r.get("sell_out_units"))).reduce(BigDecimal.ZERO,BigDecimal::add).divide(BigDecimal.valueOf(rows.size()),2,RoundingMode.HALF_UP);}
    public static class StaleSnapshotException extends RuntimeException {}
}
