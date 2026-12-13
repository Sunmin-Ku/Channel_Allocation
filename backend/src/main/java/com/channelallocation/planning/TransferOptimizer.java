package com.channelallocation.planning;

import com.channelallocation.domain.Model.*;
import com.channelallocation.simulation.CapacityChecks.Scope;
import com.channelallocation.simulation.OperationalPolicy;
import com.google.ortools.Loader;
import com.google.ortools.linearsolver.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.TimeUnit;
import com.channelallocation.simulation.SimulationEngine.Balance;

/** Minimum-cost full-service transfers with the draft's purchase orders held fixed. */
final class TransferOptimizer {
    record Solution(List<Action> transfers, BigDecimal cost, String status, boolean minimumCost, boolean canonical) {
        Solution(List<Action> transfers, BigDecimal cost, String status, boolean minimumCost) { this(transfers,cost,status,minimumCost,false); }
        Solution(List<Action> transfers, BigDecimal cost, String status) { this(transfers, cost, status, false); }
    }
    record Stock(MPConstraint balance, MPConstraint sameWeek, MPVariable ending, MPVariable excess, int perPallet) {}
    record Shipment(String sku, Rate rate, int week, MPVariable quantity) {}
    private static final double INF = Double.POSITIVE_INFINITY;
    private static final double TOLERANCE = 0.00001;

    static Solution solve(Snapshot snapshot, OperationalPolicy policy, List<Balance> balances, BigDecimal poFees,
                          Map<Scope,Long> palletLimits, int availableLines) {
        Loader.loadNativeLibraries();
        var cost = solveCost(snapshot, policy, balances, poFees, palletLimits, availableLines);
        if (!cost.minimumCost()) return cost;
        if (cost.transfers().isEmpty()) return new Solution(List.of(), cost.cost(),
                cost.status() + " Fewest transfers at that cost: 0 (proven).", true, true);
        var relaxation = MPSolver.createSolver("GLOP");
        try {
            var dock = new HashMap<Scope,MPConstraint>();
            var stock = buildStockBalances(relaxation, snapshot, policy, balances, dock, palletLimits, Set.of());
            var shipments = addLanes(relaxation, snapshot, policy, dock, stock, false, false, availableLines);
            relaxation.setTimeLimit(4000);
            if (relaxation.solve() == MPSolver.ResultStatus.OPTIMAL)
                return TransferTieBreaker.refine(relaxation, stock, shipments, balances, palletLimits, poFees, cost);
            return new Solution(cost.transfers(), cost.cost(), cost.status() + " Minimum transfer count remains unproven.", true);
        } finally {
            relaxation.delete();
        }
    }

    private static Solution solveCost(Snapshot snapshot, OperationalPolicy policy, List<Balance> balances,
                                      BigDecimal poFees, Map<Scope,Long> palletLimits, int availableLines) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(18);
        var constrainedPallets = new HashSet<Scope>();
        boolean integer = false, enforceLines = false;
        // First solve a lower bound. If its optimum is integral and passes every omitted
        // constraint, it also proves the constrained optimum. Otherwise tighten and solve again.
        while (System.nanoTime() < deadline) {
            var solver = MPSolver.createSolver(integer ? "SCIP" : "GLOP");
            try {
                if (integer) solver.setSolverSpecificParametersAsString("limits/memory = 192\nlimits/gap = 0");
                var dock = new HashMap<Scope,MPConstraint>();
                var stock = buildStockBalances(solver, snapshot, policy, balances, dock, palletLimits, constrainedPallets);
                var shipments = addLanes(solver, snapshot, policy, dock, stock, integer, enforceLines, availableLines);
                solver.objective().setMinimization();
                solver.setTimeLimit(Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
                var status = solver.solve();
                if (status == MPSolver.ResultStatus.INFEASIBLE)
                    return new Solution(List.of(), null, "100% portfolio fulfillment is infeasible with the current purchase orders and rules.");
                if (status != MPSolver.ResultStatus.OPTIMAL && status != MPSolver.ResultStatus.FEASIBLE) break;
                var actions = new ArrayList<Action>();
                boolean fractional = false;
                for (var shipment : shipments) {
                    double value = shipment.quantity().solutionValue();
                    int units = (int)Math.round(value);
                    if (Math.abs(units - value) > TOLERANCE) { fractional = true; break; }
                    var r = shipment.rate();
                    while (units > 0) {
                        int part = Math.min(units, 1_000_000);
                        actions.add(new Action(ActionType.TRANSFER, shipment.sku(), r.fromDc(), r.toDc(), r.mode(),
                                shipment.week(), part, null));
                        units -= part;
                    }
                }
                if (fractional) { integer = true; continue; }
                var occupied = new HashMap<Scope,Long>();
                stock.forEach((key, row) -> occupied.merge(new Scope(key.dc(), key.week()),
                        Math.ceilDiv(Math.round(row.ending().solutionValue()), row.perPallet()), Long::sum));
                boolean tighten = false;
                for (var entry : occupied.entrySet())
                    if (entry.getValue() > palletLimits.get(entry.getKey())) tighten |= constrainedPallets.add(entry.getKey());
                if (actions.size() > availableLines && !enforceLines) { enforceLines = true; tighten = true; }
                if (tighten) { integer = true; continue; }
                var cost = BigDecimal.valueOf(solver.objective().value()).add(poFees)
                        .setScale(2, RoundingMode.HALF_UP);
                boolean optimal = status == MPSolver.ResultStatus.OPTIMAL;
                if (optimal && integer) {
                    double bound = solver.objective().bestBound();
                    optimal = Double.isFinite(bound) && BigDecimal.valueOf(bound).add(poFees)
                            .setScale(2, RoundingMode.HALF_UP).compareTo(cost) == 0;
                }
                return new Solution(List.copyOf(actions), cost, optimal
                        ? "Minimum eight-week transfer-plan cost proven for 100% portfolio fulfillment with the draft’s purchase orders fixed."
                        : "Feasible full-service plan found. A lower cost may still be possible.", optimal);
            } finally {
                solver.delete();
            }
        }
        return new Solution(List.of(), null, "The solver did not establish a minimum within the search limit.");
    }

    private static Map<Key,Stock> buildStockBalances(MPSolver solver, Snapshot snapshot, OperationalPolicy policy,
            List<Balance> balances, Map<Scope,MPConstraint> dock, Map<Scope,Long> palletLimits, Set<Scope> constrainedPallets) {
        var stock = new LinkedHashMap<Key,Stock>();
        var palletCaps = new HashMap<Scope,MPConstraint>();
        for (var scope : constrainedPallets)
            palletCaps.put(scope, solver.makeConstraint(0, palletLimits.get(scope)));
        var demandBySku = new HashMap<String,Map<String,Long>>();
        for (var b : balances)
            demandBySku.computeIfAbsent(b.sku(), k -> new HashMap<>()).merge(b.dc(), (long)b.demand(), Long::sum);
        for (var b : balances) {
            var key = new Key(b.sku(), b.dc(), b.week());
            var sku = snapshot.skus().get(b.sku());
            var scope = new Scope(b.dc(), b.week());
            dock.computeIfAbsent(scope, k -> solver.makeConstraint(0, snapshot.dcs().get(k.dc()).outboundCapacity()));
            int supply = b.factoryReceipts() + (b.week() == 34 ? b.opening() : 0) - b.demand();
            var balance = solver.makeConstraint(supply, supply);
            var end = solver.makeNumVar(0, INF, "");
            balance.setCoefficient(end, 1);
            var previous = stock.get(new Key(b.sku(), b.dc(), b.week()-1));
            if (previous != null) balance.setCoefficient(previous.ending(), -1);
            var sameWeek = solver.makeConstraint(-INF, b.demand());
            sameWeek.setCoefficient(end, -1);
            solver.objective().setCoefficient(end, sku.holding().doubleValue());
            double threshold = demandBySku.get(b.sku()).get(b.dc()) * 10.0 / 8;
            var extra = solver.makeNumVar(0, INF, "");
            stock.put(key, new Stock(balance, sameWeek, end, extra, sku.palletQuantity()));
            var excess = solver.makeConstraint(-INF, threshold);
            excess.setCoefficient(end, 1);
            excess.setCoefficient(extra, -1);
            // Convex envelope of overflow charges at whole-unit ending stocks.
            double slope = Math.ceil(threshold) - threshold;
            if (slope > 0) {
                var kink = solver.makeConstraint(-INF, slope * Math.floor(threshold));
                kink.setCoefficient(end, slope);
                kink.setCoefficient(extra, -1);
            }
            solver.objective().setCoefficient(extra, policy.overflow(b.dc(), b.week(), sku.overflow()).doubleValue());
            if (palletCaps.containsKey(scope)) {
                var pallets = solver.makeIntVar(0, palletLimits.get(scope), "");
                var fits = solver.makeConstraint(-INF, 0);
                fits.setCoefficient(end, 1);
                fits.setCoefficient(pallets, -sku.palletQuantity());
                palletCaps.get(scope).setCoefficient(pallets, 1);
            }
        }
        return stock;
    }

    private static List<Shipment> addLanes(MPSolver solver, Snapshot snapshot, OperationalPolicy policy,
            Map<Scope,MPConstraint> dock, Map<Key,Stock> stock, boolean integer, boolean enforceLines, int availableLines) {
        var shipments = new ArrayList<Shipment>();
        var lines = enforceLines ? solver.makeConstraint(0, availableLines) : null;
        var skus = new TreeSet<>(snapshot.skus().keySet());
        var rates = snapshot.rates().values().stream().sorted(Comparator.comparing(Rate::fromDc)
                .thenComparing(Rate::toDc).thenComparing(Rate::mode)).toList();
        for (int week = 34; week <= 41; week++) for (var rate : rates) {
            var lane = new Lane(rate.fromDc(), rate.toDc(), rate.mode());
            int capacity = snapshot.dcs().get(rate.fromDc()).outboundCapacity();
            var cap = policy.laneRule(lane, week).map(e -> e.rule().value());
            if (cap.isPresent()) capacity = Math.min(capacity, cap.get().intValueExact());
            if (capacity == 0) continue;
            var laneCap = cap.isPresent() ? solver.makeConstraint(0, capacity) : null;
            var dockCap = dock.get(new Scope(rate.fromDc(), week));
            for (var sku : skus) {
                var quantity = integer ? solver.makeIntVar(0, capacity, "") : solver.makeNumVar(0, capacity, "");
                stock.get(new Key(sku, rate.fromDc(), week)).balance().setCoefficient(quantity, 1);
                var arrival = stock.get(new Key(sku, rate.toDc(), week + rate.lag()));
                if (arrival != null) {
                    arrival.balance().setCoefficient(quantity, -1);
                    if (rate.lag() == 0) arrival.sameWeek().setCoefficient(quantity, 1);
                }
                if (laneCap != null) laneCap.setCoefficient(quantity, 1);
                dockCap.setCoefficient(quantity, 1);
                if (lines != null) {
                    int perLine = Math.min(capacity, 1_000_000);
                    var count = solver.makeIntVar(0, Math.ceil((double)capacity / perLine), "");
                    var link = solver.makeConstraint(-INF, 0);
                    link.setCoefficient(quantity, 1);
                    link.setCoefficient(count, -perLine);
                    lines.setCoefficient(count, 1);
                }
                solver.objective().setCoefficient(quantity, rate.freight().doubleValue());
                shipments.add(new Shipment(sku, rate, week, quantity));
            }
        }
        return shipments;
    }
}
