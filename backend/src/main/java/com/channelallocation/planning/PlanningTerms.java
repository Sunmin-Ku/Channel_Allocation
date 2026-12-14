package com.channelallocation.planning;

import com.channelallocation.domain.Model.Snapshot;
import java.util.*;
import java.util.regex.Pattern;

/** Resolve mentions against this import. Keep multi-match and unknown selectors out of calculations. */
public final class PlanningTerms {
    private final Map<String, Set<String>> products = new LinkedHashMap<>(), warehouses = new LinkedHashMap<>(),
            promotions = new LinkedHashMap<>();
    private static final Pattern WEEK = Pattern.compile("(?i)\\b(?:week\\s*|w)(\\d{1,2})\\b");
    private static final Pattern RANGE = Pattern.compile("(?i)\\b(?:week(?:s)?\\s*|w)(\\d{1,2})\\s*(?:[-–—]|through|to)\\s*(?:week\\s*|w)?(\\d{1,2})\\b");
    private static final Pattern LATEST = Pattern.compile("(?i)\\b(?:last|latest|most recent|past)\\s+(?:(?:two|2)\\s+(?:reported\\s+)?weeks?|(?:reported\\s+)?week)\\b");

    public PlanningTerms(Snapshot data) {
        for (var sku : data.skus().values()) {
            add(products, sku.id(), sku.id(), sku.id().replaceFirst("^AP-", ""), sku.name());
        }
        for (var dc : data.dcs().values()) {
            add(warehouses, dc.id(), dc.id(), dc.retailer(), dc.retailer().split(" ")[0]);
        }
        for (var row : data.sources()) {
            if (row.file().equals("dc_master_and_capacity.csv")) {
                String city = row.fields().get("city_state");
                add(warehouses, row.fields().get("dc"), city, city.split(",")[0]);
            }
        }
        Map.of("Northeast","NE","Southeast","SE","Midwest","MW","Southwest","SW")
                .forEach((dc, abbreviation) -> { if (data.dcs().containsKey(dc)) add(warehouses, dc, abbreviation); });
        for (var row : data.promos()) {
            String event = row.get("event_name");
            add(promotions, event, event, event.replaceFirst("(?i) (event|circular)$", ""));
        }
    }

    private static String normalize(String text) {
        return " " + Objects.toString(text, "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip() + " ";
    }
    private static void add(Map<String, Set<String>> index, String id, String... names) {
        for (String name : names) {
            if (!name.isBlank()) index.computeIfAbsent(normalize(name), k -> new TreeSet<>()).add(id);
        }
    }
    private static Set<String> mentions(Map<String, Set<String>> index, String input) {
        String text = normalize(input);
        var matches = new TreeSet<String>();
        index.forEach((key, ids) -> { if (text.contains(key)) matches.addAll(ids); });
        return matches;
    }
    private static String resolve(Map<String, Set<String>> index, String question, String selector) {
        var found = mentions(index, question);
        if (found.isEmpty()) found = mentions(index, selector);
        if (found.size() == 1) return found.iterator().next();
        if (found.isEmpty() && "all".equalsIgnoreCase(selector)) return "all";
        return "";
    }

    public String product(String question, String selector) { return resolve(products, question, selector); }
    public String warehouse(String question, String selector) { return resolve(warehouses, question, selector); }
    public Set<String> events(String phrase) { return mentions(promotions, phrase); }
    public static boolean asksForLatest(String question) { return LATEST.matcher(question).find(); }
    public static SortedSet<Integer> weeks(String phrase) {
        var values = new TreeSet<Integer>();
        var matcher = WEEK.matcher(phrase);
        while (matcher.find()) values.add(Integer.parseInt(matcher.group(1)));
        var ranges = RANGE.matcher(phrase);
        while (ranges.find()) {
            int first = Integer.parseInt(ranges.group(1)), last = Integer.parseInt(ranges.group(2));
            for (int week = Math.min(first, last); week <= Math.max(first, last); week++) values.add(week);
        }
        return values;
    }
}
