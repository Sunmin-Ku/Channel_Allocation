package com.channelallocation.simulation;

import com.channelallocation.domain.Model.*;
import com.channelallocation.simulation.SimulationEngine.*;
import java.util.*;

public final class CapacityChecks {
    private CapacityChecks() {}
    public record Scope(String dc,int week){}
    private static long pallets(int units,int perPallet){return (units+(long)perPallet-1)/perPallet;}
    public static Map<Scope,Long> palletLimits(Snapshot snapshot,Result baseline) {
        var starts=new HashMap<String,Long>();
        var capacity=new HashMap<String,Integer>();
        snapshot.sources().stream().filter(row->row.file().equals("dc_master_and_capacity.csv"))
                .forEach(row->capacity.put(row.fields().get("dc"),Integer.parseInt(row.fields().get("max_pallet_capacity"))
                        -Integer.parseInt(row.fields().get("current_utilized_pallets"))));
        var reference=new HashMap<Scope,Long>();
        for(var row:baseline.balances()){
            int perPallet=snapshot.skus().get(row.sku()).palletQuantity();
            if(row.week()==34) starts.merge(row.dc(),pallets(row.opening(),perPallet),Long::sum);
            reference.merge(new Scope(row.dc(),row.week()),pallets(row.ending(),perPallet),Long::sum);
        }
        reference.replaceAll((scope, count) -> Math.max(starts.get(scope.dc()) + capacity.get(scope.dc()), count));
        return reference;
    }
    public static void validate(Snapshot snapshot,Result baseline,Result planned) {
        var limits=palletLimits(snapshot,baseline);
        var used=new HashMap<Scope,Long>();var outbound=new HashMap<Scope,Long>();
        for(var row:planned.balances()){
            var scope=new Scope(row.dc(),row.week());
            used.merge(scope,pallets(row.ending(),snapshot.skus().get(row.sku()).palletQuantity()),Long::sum);
            outbound.merge(scope,(long)row.transferOut(),Long::sum);
        }
        var errors=new ArrayList<Violation>();
        used.forEach((scope,pallets)->{
            if(pallets>limits.get(scope))
                errors.add(new Violation("PALLET_CAPACITY",scope.dc()+" W"+scope.week()+" exceeds available pallet positions beyond the baseline.",null));
            if(outbound.get(scope)>snapshot.dcs().get(scope.dc()).outboundCapacity())
                errors.add(new Violation("DOCK_CAPACITY",scope.dc()+" W"+scope.week()+" exceeds the weekly transfer dock limit.",null));
        });
        if(!errors.isEmpty())throw new PlanValidationException(errors);
    }
}
