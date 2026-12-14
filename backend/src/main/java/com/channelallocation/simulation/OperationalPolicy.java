package com.channelallocation.simulation;

import com.channelallocation.rules.Directive;
import com.channelallocation.domain.Model.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;
import static com.channelallocation.rules.Directive.Kind.*;

public final class OperationalPolicy {
    public record Evidence(String source, Instant timestamp, Directive rule) {}
    public record FinanceCheck(int week, BigDecimal spend, BigDecimal threshold, String source) {}
    public record LaneWeek(Lane lane,int week) {}
    public record DcWeek(String dc,int week) {}
    private final Map<LaneWeek,Evidence> caps=new HashMap<>();
    private final Map<DcWeek,Evidence> billing=new HashMap<>();
    private final Map<Integer,Evidence> finance=new HashMap<>();
    private final Map<Integer,List<Evidence>> locks=new HashMap<>();
    private final Set<String> conflicts=new LinkedHashSet<>();
    private final Map<String,String> ports=new HashMap<>();
    public final long version;
    public final List<Evidence> evidence;
    public OperationalPolicy(Snapshot snapshot,long version,List<Evidence> entries) {
        this.version=version; this.evidence=List.copyOf(entries);
        snapshot.sources().stream().filter(r->r.file().equals("open_factory_pos.csv"))
                .forEach(r->ports.put(r.fields().get("po_id"),r.fields().get("origin_port")));
        var valid = new ArrayList<Evidence>();
        for (var e:entries) {
            var r=e.rule();
            if (!validScope(snapshot,r) || r.kind()==CONFLICT) conflicts.add(e.source());
            else {
                valid.add(e);
            }
        }
        for(int week=34;week<=41;week++) {
            final int w=week;
            var active=valid.stream().filter(e->e.rule().firstWeek()<=w && e.rule().lastWeek()>=w).toList();
            var weeklyLocks = active.stream().filter(e -> e.rule().kind() == PO_LOCK).toList();
            var superseded = new HashSet<String>();
            for (var lock : weeklyLocks) {
                String prior = lock.rule().supersedes();
                if (prior == null) continue;
                // Only an explicit replacement of an earlier message can retire its lock set.
                if (weeklyLocks.stream().anyMatch(e -> e.source().equals(prior) && e.timestamp().isBefore(lock.timestamp())))
                    superseded.add(prior);
                else conflicts.add(lock.source());
            }
            locks.put(w, weeklyLocks.stream().filter(e -> !superseded.contains(e.source())).toList());
            resolve(active,r->r.kind()==EXPEDITE_THRESHOLD).ifPresent(e->finance.put(w,e));
            for(String dc:snapshot.dcs().keySet()) resolve(active,r->r.kind()==OVERFLOW_RATE && matches(r.dc(),dc))
                    .ifPresent(e->billing.put(new DcWeek(dc,w),e));
            for(Lane lane:snapshot.rates().keySet())
                resolve(active,r->r.kind()==LANE_CAP && matches(r.fromDc(),lane.fromDc()) && matches(r.dc(),lane.toDc()) && r.mode().equals(lane.mode()))
                        .ifPresent(e->caps.put(new LaneWeek(lane,w),e));
        }
    }
    private static boolean matches(String pattern,String value) { return "*".equals(pattern)||Objects.equals(pattern,value); }
    private boolean validScope(Snapshot s,Directive r) {
        if(r.firstWeek()<34 || r.lastWeek()>41 || r.firstWeek()>r.lastWeek() || r.kind()==null) return false;
        if(r.kind()==ADVISORY || r.kind()==CONFLICT) return true;
        if(!"*".equals(r.dc()) && !s.dcs().containsKey(r.dc())) return false;
        if(r.value()!=null && (r.value().signum()<0 || r.value().compareTo(BigDecimal.valueOf(1_000_000_000))>0)) return false;
        if(r.kind()==PO_LOCK) return ("*".equals(r.po()) || s.pos().containsKey(r.po())) && ("*".equals(r.sku()) || s.skus().containsKey(r.sku()))
                    && ("*".equals(r.port()) || ports.containsValue(r.port()))
                    && ("*".equals(r.status()) || s.pos().values().stream().anyMatch(p->p.status().equals(r.status())))
                    && Set.of("*","PULL_FORWARD","DEFER").contains(r.operation());
        if(!"*".equals(r.sku()) || !"*".equals(r.po()) || !"*".equals(r.port()) || !"*".equals(r.status())) return false;
        if(r.kind()==LANE_CAP) return (r.value()==null || r.value().stripTrailingZeros().scale()<=0) &&
                s.rates().keySet().stream().anyMatch(l->matches(r.fromDc(),l.fromDc()) && matches(r.dc(),l.toDc()) && l.mode().equals(r.mode()));
        return r.value()!=null && "*".equals(r.fromDc()) && (r.kind()!=EXPEDITE_THRESHOLD || "*".equals(r.dc()));
    }
    private boolean scopeOfPo(Directive r,Po p) {
        return matches(r.po(),p.id()) && matches(r.sku(),p.sku()) && matches(r.dc(),p.dc()) &&
                matches(r.status(),p.status()) && matches(r.port(),ports.get(p.id()));
    }
    private Optional<Evidence> resolve(List<Evidence> active,Predicate<Directive> scope) {
        var applicable=active.stream().filter(e->scope.test(e.rule())).toList();
        if(applicable.isEmpty()) return Optional.empty();
        var replaced=new HashSet<String>();
        applicable.forEach(e->replaced.add(e.rule().supersedes()));
        var ordered=applicable.stream().filter(e->!replaced.contains(e.source()))
                .sorted(Comparator.comparing(Evidence::timestamp).reversed().thenComparing(Evidence::source)).toList();
        if(ordered.isEmpty()){applicable.forEach(e->conflicts.add(e.source()));return Optional.empty();}
        var winner=ordered.getFirst();
        if(ordered.stream().anyMatch(e->e.timestamp().equals(winner.timestamp()) &&
                !Objects.equals(normalize(e.rule().value()),normalize(winner.rule().value())))){
            ordered.forEach(e->conflicts.add(e.source()));return Optional.empty();
        }
        return Optional.of(winner);
    }
    private static BigDecimal normalize(BigDecimal n){return n==null?null:n.stripTrailingZeros();}
    public Optional<Evidence> laneRule(Lane lane, int week) {
        return Optional.ofNullable(caps.get(new LaneWeek(lane, week)));
    }
    public Optional<Evidence> expediteThreshold(int week) {
        return Optional.ofNullable(finance.get(week));
    }
    public Set<String> conflicts(){return Set.copyOf(conflicts);}
    public BigDecimal overflow(String dc,int week,BigDecimal base){
        var rate=billing.get(new DcWeek(dc,week));
        return rate==null?base:rate.rule().value();
    }
    public List<CarrierPolicy.Check> validate(Snapshot snapshot,List<Action> actions) {
        var totals=new LinkedHashMap<LaneWeek,Long>();
        var errors=new ArrayList<Violation>();
        for(var a:actions) {
            if(a==null || a.units()==null || a.units()<=0)continue;
            if(a.type()==ActionType.TRANSFER && a.week()!=null)
                totals.merge(new LaneWeek(new Lane(a.fromDc(),a.toDc(),a.mode()),a.week()),a.units().longValue(),Long::sum);
            else if(a.poId()!=null) {
                var p=snapshot.pos().get(a.poId());
                if(p==null || a.type()==null)continue;
                for(var e:locks.getOrDefault(p.week(),List.of())){
                    var r=e.rule();
                    if(p.week()>=r.firstWeek() && p.week()<=r.lastWeek() && scopeOfPo(r,p) && matches(r.operation(),a.type().name()))
                        errors.add(new Violation("PO_LOCKED","PO "+p.id()+" is locked by "+e.source()+".",null));
                }
            }
        }
        var checks=new ArrayList<CarrierPolicy.Check>();
        totals.forEach((key,total)->{
            var e=caps.get(key);
            if(e==null)return;
            Integer limit=e.rule().value()==null?null:e.rule().value().intValueExact();
            checks.add(new CarrierPolicy.Check(key.lane(),key.week(),total,limit,e.source()));
            if(limit!=null && total>limit) errors.add(new Violation("CARRIER_LANE_CAP",
                    "W%d %s → %s %s: %d units planned across all SKUs, limit %d. Reduce by %d. Source: %s."
                    .formatted(key.week(),key.lane().fromDc(),key.lane().toDc(),key.lane().mode(),total,limit,total-limit,e.source()),null));
        });
        if(!errors.isEmpty())throw new PlanValidationException(errors);
        return List.copyOf(checks);
    }
    public List<FinanceCheck> finance(Snapshot snapshot,List<Action> actions){
        var spend=new TreeMap<Integer,BigDecimal>();
        for(var a:actions) if(a.type()==ActionType.TRANSFER && "Expedited_Team".equals(a.mode())) {
            var rate=snapshot.rates().get(new Lane(a.fromDc(),a.toDc(),a.mode()));
            spend.merge(a.week(),rate.freight().multiply(BigDecimal.valueOf(a.units())),BigDecimal::add);
        }
        var result=new ArrayList<FinanceCheck>();
        spend.forEach((w,dollars)->{
            var threshold=finance.get(w);
            if(threshold!=null && dollars.compareTo(threshold.rule().value())>0)
                result.add(new FinanceCheck(w,dollars,threshold.rule().value(),threshold.source()));
        });
        return List.copyOf(result);
    }
}
