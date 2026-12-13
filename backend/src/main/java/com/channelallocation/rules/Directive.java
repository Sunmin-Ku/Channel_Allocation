package com.channelallocation.rules;

import java.math.BigDecimal;

public record Directive(Kind kind, String fromDc, String dc, String mode, String sku, String po,
                        String port, String status, String operation, int firstWeek, int lastWeek,
                        BigDecimal value, String supersedes, String quote) {
    public enum Kind { LANE_CAP, EXPEDITE_THRESHOLD, OVERFLOW_RATE, PO_LOCK, ADVISORY, CONFLICT }
}
