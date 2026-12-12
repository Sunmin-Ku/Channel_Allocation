package com.channelallocation.simulation;

import com.channelallocation.domain.Model.*;
import java.time.Instant;
import java.util.*;

public final class CarrierPolicy {
    public record Rule(String source,String from,String to,String mode,int firstWeek,int lastWeek,
                       Integer maxUnits,String supersedes,String quote) {}
    public record Bundle(String messageHash,String model,String promptVersion,List<Rule> rules) {}
    public record Check(Lane lane, int shipWeek, long units, Integer maxUnits, String source) {}
    private record Scope(Lane lane,int shipWeek) {}
    private final Map<Scope,Rule> limits = new HashMap<>();

    public CarrierPolicy(Snapshot snapshot, Bundle bundle) {
        if (!Objects.equals(bundle.messageHash(), snapshot.hashes().get("ops_comms_240.jsonl")))
            throw new IllegalArgumentException("Carrier extraction is stale for this message set.");
        Map<String,Map<String,String>> messages = new HashMap<>();
        snapshot.messages().forEach(m -> messages.put(m.get("msg_id"), m));
        Map<Scope,List<Rule>> byScope = new HashMap<>();
        for (Rule rule : bundle.rules()) {
            var message = messages.get(rule.source());
            if (message == null || rule.quote() == null || rule.quote().isBlank() || !message.get("body").contains(rule.quote())
                    || rule.firstWeek() < 34 || rule.lastWeek() > 41 || rule.firstWeek() > rule.lastWeek()
                    || (rule.maxUnits() != null && rule.maxUnits() < 0))
                throw new IllegalArgumentException("Invalid carrier evidence: " + rule.source());
            var lanes = snapshot.rates().keySet().stream().filter(lane -> lane.mode().equals(rule.mode())
                    && ("*".equals(rule.from()) || lane.fromDc().equals(rule.from()))
                    && ("*".equals(rule.to()) || lane.toDc().equals(rule.to()))).toList();
            if (lanes.isEmpty()) throw new IllegalArgumentException("Unknown carrier lane: " + rule.source());
            for (Lane lane : lanes) for (int week = rule.firstWeek(); week <= rule.lastWeek(); week++)
                byScope.computeIfAbsent(new Scope(lane, week), ignored -> new ArrayList<>()).add(rule);
        }
        byScope.forEach((scope, rules) -> {
            Set<String> superseded = new HashSet<>();
            rules.forEach(r -> superseded.add(r.supersedes()));
            var active = rules.stream().filter(r -> !superseded.contains(r.source()))
                    .sorted(Comparator.comparing((Rule r) -> Instant.parse(messages.get(r.source()).get("timestamp"))).reversed()).toList();
            if (active.isEmpty()) throw new IllegalArgumentException("Cyclic carrier revisions for " + scope);
            Rule latest = active.get(0);
            for (Rule other : active) {
                if (messages.get(other.source()).get("timestamp").equals(messages.get(latest.source()).get("timestamp"))
                        && !Objects.equals(other.maxUnits(), latest.maxUnits()))
                    throw new IllegalArgumentException("Conflicting carrier limits for " + scope);
            }
            limits.put(scope, latest);
        });
    }

    public List<Check> validate(List<Action> actions) {
        var totals = new LinkedHashMap<Scope,Long>();
        for (Action action : actions) {
            if (action == null || action.type() != ActionType.TRANSFER || action.units() == null
                    || action.units() <= 0 || action.week() == null) continue;
            Scope scope = new Scope(new Lane(action.fromDc(), action.toDc(), action.mode()), action.week());
            totals.merge(scope, action.units().longValue(), Long::sum);
        }
        var errors = new ArrayList<Violation>();
        var checks = new ArrayList<Check>();
        totals.forEach((scope, units) -> {
            Rule rule = limits.get(scope);
            if (rule == null) return;
            checks.add(new Check(scope.lane(), scope.shipWeek(), units, rule.maxUnits(), rule.source()));
            if (rule.maxUnits() != null && units > rule.maxUnits()) {
                String message = "W%d %s → %s %s: %d units planned across all SKUs, limit %d. Reduce by %d. Source: %s."
                        .formatted(scope.shipWeek(), scope.lane().fromDc(), scope.lane().toDc(), scope.lane().mode(),
                                units, rule.maxUnits(), units-rule.maxUnits(), rule.source());
                errors.add(new Violation("CARRIER_LANE_CAP", message, null));
            }
        });
        if (!errors.isEmpty()) throw new PlanValidationException(errors);
        return List.copyOf(checks);
    }
}
