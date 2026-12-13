package com.channelallocation.planning;

import com.channelallocation.domain.Model.*;
import com.channelallocation.planning.TransferOptimizer.*;
import com.channelallocation.simulation.CapacityChecks.Scope;
import com.channelallocation.simulation.SimulationEngine.Balance;
import com.google.ortools.linearsolver.*;
import com.google.ortools.sat.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Select a unique shipment vector on the minimum-cost face of the full-service model. */
final class TransferTieBreaker {
    private static final double EPS = 0.00001;
    private static final double HALF_CENT = 0.005;
    private final CpModel model = new CpModel();
    private final CpSolver solver = new CpSolver();
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(18);
    private final List<Move> moves = new ArrayList<>();
    private final LinearExprBuilder lines = LinearExpr.newBuilder();
    private record Move(Shipment shipment, IntVar units, long upper) {}

    static Solution refine(MPSolver lp, Map<Key,Stock> stock, List<Shipment> shipments, List<Balance> balances,
                           Map<Scope,Long> limits, BigDecimal fees, Solution incumbent) {
        var search = new TransferTieBreaker();
        try {
            search.build(lp, stock, shipments, balances, limits, incumbent.cost().subtract(fees));
            return search.select(incumbent);
        } catch (ArithmeticException unsupportedPrecision) {
            return unproven(incumbent);
        }
    }

    private static Solution unproven(Solution incumbent) {
        return new Solution(incumbent.transfers(), incumbent.cost(),
                incumbent.status() + " Minimum transfer count remains unproven.", true);
    }

    private void build(MPSolver lp, Map<Key,Stock> stock, List<Shipment> shipments, List<Balance> balances,
                       Map<Scope,Long> limits, BigDecimal budget) {
        var proto = lp.exportModelToProto();
        var originals = lp.variables();
        int n = originals.length;
        var quarter = new boolean[n];
        stock.values().forEach(s -> quarter[s.excess().index()] = true);
        long supply = balances.stream().mapToLong(b -> (b.week()==34 ? b.opening() : 0L) + b.factoryReceipts()).sum();
        var vars = new IntVar[n];
        var upper = new long[n];
        var lower = new long[n];
        double slack = Math.max(0, budget.doubleValue() + HALF_CENT - lp.objective().value()) + EPS;
        var prices = new BigDecimal[n];
        int decimals = 0;
        for (int i = 0; i < n; i++) {
            var v = originals[i];
            int scale = quarter[i] ? 4 : 1;
            double lo = v.lb(), hi = Math.min(v.ub(), supply);
            // Reduced costs bound how far a variable can move from its bound at this budget.
            double rc = v.reducedCost();
            if (rc > EPS) hi = Math.min(hi, v.lb() + slack/rc);
            if (rc < -EPS) lo = Math.max(lo, v.ub() - slack/-rc);
            upper[i] = (long)Math.floor(hi*scale + EPS);
            lower[i] = (long)Math.ceil(lo*scale - EPS);
            prices[i] = BigDecimal.valueOf(lp.objective().getCoefficient(v))
                    .divide(BigDecimal.valueOf(scale)).stripTrailingZeros();
            decimals = Math.max(decimals, prices[i].scale());
        }
        // Most products have no eligible movement at this price. Substitute their exact balances
        // once so repeated lexicographic solves only handle warehouses that can change.
        var moving = new HashSet<String>();
        shipments.stream().filter(s -> upper[s.quantity().index()] > 0).forEach(s -> moving.add(s.sku()));
        fixStationaryProducts(balances,stock,moving,lower,upper);
        var price = LinearExpr.newBuilder();
        for (int i = 0; i < n; i++) {
            vars[i] = lower[i] == upper[i] ? model.newConstant(lower[i]) : model.newIntVar(lower[i],upper[i],"");
            if (prices[i].signum() != 0) {
                long unitPrice = prices[i].movePointRight(decimals).longValueExact();
                if (lower[i] == upper[i]) price.add(Math.multiplyExact(lower[i],unitPrice));
                else price.addTerm(vars[i],unitPrice);
            }
        }
        // Include all costs that round to the same displayed cents, excluding the half-cent boundary.
        long ceiling = budget.add(new BigDecimal("0.005")).movePointRight(decimals)
                .setScale(0,RoundingMode.CEILING).longValueExact() - 1;
        model.addLessOrEqual(price, ceiling);
        var constraints = lp.constraints();
        for (int i = 0; i < constraints.length; i++) {
            var row = proto.getConstraint(i);
            var expr = LinearExpr.newBuilder();
            long fixed = 0;
            boolean variable = false;
            for (int j = 0; j < row.getVarIndexCount(); j++) {
                int id = row.getVarIndex(j);
                if (upper[id] == 0) continue;
                // The ten-week overflow threshold is 5/4 of the eight-week demand sum.
                long coeff = BigDecimal.valueOf(row.getCoefficient(j)).multiply(BigDecimal.valueOf(quarter[id] ? 1 : 4)).longValueExact();
                if (upper[id] == lower[id]) fixed = Math.addExact(fixed,Math.multiplyExact(lower[id],coeff));
                else { expr.addTerm(vars[id],coeff); variable = true; }
            }
            double lo = row.getLowerBound(), hi = row.getUpperBound(), dual = constraints[i].dualValue();
            if (dual > EPS) hi = Math.min(hi, lo + slack/dual);
            if (dual < -EPS) lo = Math.max(lo, hi - slack/-dual);
            long min = (long)Math.ceil(lo*4-EPS), max = (long)Math.floor(hi*4+EPS);
            if (variable || fixed < min || fixed > max) model.addLinearConstraint(expr.add(fixed),min,max);
        }
        var occupied = new LinkedHashMap<Scope,LinearExprBuilder>();
        stock.forEach((key,row) -> {
            int id = row.ending().index();
            var dcWeek = occupied.computeIfAbsent(new Scope(key.dc(),key.week()), k -> LinearExpr.newBuilder());
            if (upper[id] == lower[id]) {
                dcWeek.add(Math.ceilDiv(upper[id],row.perPallet()));
                return;
            }
            var pallets = model.newIntVar(0, Math.ceilDiv(upper[id],row.perPallet()), "");
            model.addLessOrEqual(vars[id], LinearExpr.term(pallets,row.perPallet()));
            dcWeek.add(pallets);
        });
        occupied.forEach((scope,count) -> model.addLessOrEqual(count,limits.get(scope)));
        for (var ship : shipments) {
            int id = ship.quantity().index();
            if (upper[id] == 0) continue;
            long maxPerLine = Math.min(1_000_000,upper[id]);
            var count = model.newIntVar(0,Math.ceilDiv(upper[id],maxPerLine),"");
            model.addLessOrEqual(vars[id], LinearExpr.term(count,maxPerLine));
            lines.add(count);
            moves.add(new Move(ship,vars[id],upper[id]));
        }
    }

    private static void fixStationaryProducts(List<Balance> balances, Map<Key,Stock> stock, Set<String> moving,
                                              long[] lower, long[] upper) {
        record ItemDc(String sku,String dc) {}
        var demand = new HashMap<ItemDc,Long>();
        for (var b : balances) demand.merge(new ItemDc(b.sku(),b.dc()),(long)b.demand(),Long::sum);
        var ending = new HashMap<ItemDc,Long>();
        for (var b : balances) {
            if (moving.contains(b.sku())) continue;
            var id = new ItemDc(b.sku(),b.dc());
            long end = ending.getOrDefault(id,(long)b.opening()) + b.factoryReceipts() - b.demand();
            ending.put(id,end);
            var row = stock.get(new Key(b.sku(),b.dc(),b.week()));
            lower[row.ending().index()] = upper[row.ending().index()] = end;
            lower[row.excess().index()] = upper[row.excess().index()] = Math.max(0,4*end-5*demand.get(id));
        }
    }

    private Solution select(Solution incumbent) {
        model.addLessOrEqual(lines,incumbent.transfers().size());
        model.minimize(lines);
        solver.getParameters().setNumSearchWorkers(1).setRandomSeed(1);
        var status = solve();
        if (status != CpSolverStatus.OPTIMAL && status != CpSolverStatus.FEASIBLE) return unproven(incumbent);
        var plan = actions();
        if (status != CpSolverStatus.OPTIMAL)
            return unproven(new Solution(plan,incumbent.cost(),incumbent.status(),true));
        long minimum = solver.value(lines);
        model.addEquality(lines,minimum);
        String proven = incumbent.status() + " Fewest transfers at that cost: " + minimum + " (proven).";
        // Fix successive blocks of the vector lexicographically. Mixed-radix weights give
        // every combination in a block a distinct rank without giant floating-point weights.
        for (int start = 0; start < moves.size();) {
            long radix = 1;
            int end = start;
            while (end < moves.size() && radix <= 1_000_000_000_000L / (moves.get(end).upper()+1))
                radix *= moves.get(end++).upper()+1;
            if (end == start) end++;
            var block = LinearExpr.newBuilder();
            long weight = 1;
            for (int j = end-1; j >= start; j--) {
                var move = moves.get(j);
                block.addTerm(move.units(),weight);
                weight *= move.upper()+1;
            }
            model.maximize(block);
            if (solve() != CpSolverStatus.OPTIMAL)
                return new Solution(plan,incumbent.cost(),proven + " Shipment tie-break unfinished.",true);
            plan = actions();
            for (int j = start; j < end; j++) {
                var units = moves.get(j).units();
                model.addEquality(units,solver.value(units));
            }
            start = end;
        }
        return new Solution(plan,incumbent.cost(),proven + " Equal-count plans use a fixed shipment order.",true,true);
    }

    private CpSolverStatus solve() {
        double seconds = (deadline-System.nanoTime()) / 1e9;
        if (seconds <= 0) return CpSolverStatus.UNKNOWN;
        solver.getParameters().setMaxTimeInSeconds(seconds);
        return solver.solve(model);
    }

    private List<Action> actions() {
        var actions = new ArrayList<Action>();
        for (var move : moves) {
            var s = move.shipment();
            for (long units = solver.value(move.units()); units > 0; units -= 1_000_000) {
                actions.add(new Action(ActionType.TRANSFER,s.sku(),s.rate().fromDc(),s.rate().toDc(),
                        s.rate().mode(),s.week(),(int)Math.min(units,1_000_000),null));
            }
        }
        return List.copyOf(actions);
    }
}
