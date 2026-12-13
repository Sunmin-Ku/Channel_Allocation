package com.channelallocation.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public final class Model {
    private Model() {}
    public record Sku(String id, String name, String category, String tier, String lifecycle,
                      int palletQuantity, BigDecimal margin, BigDecimal holding, BigDecimal overflow) {}
    public record Dc(String id, String retailer, BigDecimal sla, BigDecimal penalty,
                     BigDecimal promoMultiplier, int palletCapacity, int outboundCapacity) {}
    public record Key(String sku, String dc, int week) {}
    public record WeekInput(String sku, String dc, int week, int opening, int demand, int inbound) {}
    public record Po(String id, String sku, String dc, int week, int units, String status,
                     boolean canPull, boolean canDefer) {}
    public record Lane(String fromDc, String toDc, String mode) {}
    public record Rate(String fromDc, String toDc, String mode, int lag, BigDecimal freight) {}
    public record SourceRow(String file, int row, Map<String, String> fields) {}
    public record Snapshot(String id, Map<String, Sku> skus, Map<String, Dc> dcs,
                           Map<Key, WeekInput> weeks, Map<String, Po> pos, Map<Lane, Rate> rates,
                           List<Map<String, String>> history, List<Map<String, String>> promos,
                           List<Map<String, String>> messages, List<SourceRow> sources,
                           Map<String, String> hashes, Map<String, Integer> counts) {
        public List<Integer> promotionWeeks() {
            return promos.stream().map(row -> row.get("week")).distinct()
                    .map(week -> Integer.parseInt(week.substring(1))).sorted().toList();
        }
    }

    public enum ActionType { TRANSFER, PULL_FORWARD, DEFER }
    public record Action(ActionType type, String sku, String fromDc, String toDc, String mode,
                         Integer week, Integer units, String poId) {}
    public record Violation(String code, String message, Integer actionIndex) {}
}
