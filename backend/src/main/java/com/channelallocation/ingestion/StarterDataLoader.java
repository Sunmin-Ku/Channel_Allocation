package com.channelallocation.ingestion;

import com.channelallocation.domain.Model.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** Source parsing and validation only; no database or model dependency. */
public final class StarterDataLoader {
    private final ObjectMapper json;
    public StarterDataLoader(ObjectMapper json) { this.json = json; }

    public Snapshot load(Path directory) throws IOException {
        var sources = new ArrayList<SourceRow>();
        var hashes = new TreeMap<String,String>();
        var counts = new TreeMap<String,Integer>();
        var files = new HashMap<String,List<Map<String,String>>>();
        for (String name : List.of("sku_master_and_economics.csv", "dc_master_and_capacity.csv",
                "weekly_dc_supply_demand_8w.csv", "open_factory_pos.csv", "logistics_rate_card.csv",
                "retailer_sla_and_history_104w.csv", "promo_calendar_8w.csv")) {
            byte[] bytes = Files.readAllBytes(directory.resolve(name));
            hashes.put(name, hash(bytes));
            var rows = new ArrayList<Map<String,String>>();
            try (CSVParser parser = CSVParser.parse(new String(bytes, StandardCharsets.UTF_8),
                    CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setTrim(true).get())) {
                for (var record : parser) {
                    require(record.isConsistent(), name + " row " + record.getRecordNumber() + ": inconsistent columns");
                    var fields = Map.copyOf(record.toMap());
                    rows.add(fields);
                    sources.add(new SourceRow(name, Math.toIntExact(record.getRecordNumber()), fields));
                }
            }
            counts.put(name, rows.size()); files.put(name, List.copyOf(rows));
        }
        String messageFile = "ops_comms_240.jsonl";
        hashes.put(messageFile, hash(Files.readAllBytes(directory.resolve(messageFile))));
        hashes.put("NOTES.txt", hash(Files.readAllBytes(directory.resolve("NOTES.txt"))));
        var messages = new ArrayList<Map<String,String>>();
        var messageIds = new HashSet<String>();
        for (String line : Files.readAllLines(directory.resolve(messageFile))) {
            if (line.isBlank()) continue;
            Map<String,String> message = json.readValue(line, new TypeReference<>() {});
            require(messageIds.add(text(message,"msg_id")), "Duplicate message ID");
            Instant.parse(text(message,"timestamp")); text(message,"body");
            messages.add(Map.copyOf(message));
            sources.add(new SourceRow(messageFile, messages.size(), Map.copyOf(message)));
        }
        counts.put(messageFile,messages.size());

        var skus = new LinkedHashMap<String,Sku>();
        for (var r : files.get("sku_master_and_economics.csv")) {
            String id=text(r,"sku");
            BigDecimal margin=decimal(r,"unit_margin_usd");
            require(decimal(r,"wholesale_price_usd").subtract(decimal(r,"landed_cost_usd")).compareTo(margin)==0,
                    "SKU margin disagrees with price minus cost: " + id);
            int pallet=integer(r,"pallet_qty"); require(pallet>0,"Zero pallet quantity: " + id);
            unique(skus,id,new Sku(id,text(r,"name"),text(r,"category"),text(r,"series_tier"),
                    text(r,"lifecycle_status"),pallet,margin,decimal(r,"weekly_holding_cost_per_unit_usd"),
                    decimal(r,"overflow_surcharge_per_unit_usd")));
        }
        var dcs = new LinkedHashMap<String,Dc>();
        for (var r : files.get("dc_master_and_capacity.csv")) {
            String id=text(r,"dc"); BigDecimal sla=decimal(r,"otif_sla_pct");
            require(sla.compareTo(BigDecimal.ONE)<=0,"Invalid SLA: "+id);
            unique(dcs,id,new Dc(id,text(r,"primary_retailer"),sla,decimal(r,"compliance_fee_per_short_unit_usd"),
                    decimal(r,"promo_penalty_multiplier"),integer(r,"max_pallet_capacity"),integer(r,"weekly_dock_outbound_cap_units")));
        }
        var weeks = new LinkedHashMap<Key,WeekInput>();
        for (var r : files.get("weekly_dc_supply_demand_8w.csv")) {
            String sku=text(r,"sku"),dc=text(r,"dc"); refs(skus,dcs,sku,dc);
            int week=week(r,"week"); int opening=week==34?integer(r,"opening_oh_w34"):0;
            require(week==34 || r.getOrDefault("opening_oh_w34","").isBlank(),"Later weeks must cascade, not supply opening stock");
            unique(weeks,new Key(sku,dc,week),new WeekInput(sku,dc,week,opening,integer(r,"forecast_demand_units"),integer(r,"scheduled_inbound_po_units")));
        }
        require(weeks.size()==skus.size()*dcs.size()*8,"Incomplete SKU/DC/week grid");
        var pos = new LinkedHashMap<String,Po>(); var inbound = new HashMap<Key,Integer>();
        for(var r:files.get("open_factory_pos.csv")) {
            String sku=text(r,"sku"),dc=text(r,"dc");refs(skus,dcs,sku,dc);int week=week(r,"scheduled_arrival_week"),units=integer(r,"units");
            require(!skus.get(sku).lifecycle().equals("EOL") || units==0,"EOL SKU has inbound PO: "+sku);
            String id=text(r,"po_id");
            unique(pos,id,new Po(id,sku,dc,week,units,text(r,"vessel_status"),bool(r,"can_pull_forward"),bool(r,"can_defer")));
            inbound.merge(new Key(sku,dc,week),units,Math::addExact);
        }
        weeks.forEach((key,row)->require(row.inbound()==inbound.getOrDefault(key,0),"PO reconciliation failed: "+key));
        var rates = new LinkedHashMap<Lane,Rate>();
        for(var r:files.get("logistics_rate_card.csv")) {
            String from=text(r,"from_dc"),to=text(r,"to_dc"),mode=text(r,"mode");
            require(dcs.containsKey(from)&&dcs.containsKey(to)&&!from.equals(to),"Invalid route");
            int lag=integer(r,"transit_lead_time_weeks");
            require((mode.equals("Standard_LTL")&&lag==1)||(mode.equals("Expedited_Team")&&lag==0),"Unsupported mode/lag");
            unique(rates,new Lane(from,to,mode),new Rate(from,to,mode,lag,decimal(r,"freight_per_unit_usd")));
            require(decimal(r,"po_pull_forward_fee_per_unit_usd").compareTo(new BigDecimal("55"))==0,"Unexpected pull fee");
            require(decimal(r,"po_deferral_fee_per_unit_usd").compareTo(new BigDecimal("12"))==0,"Unexpected deferral fee");
        }
        require(rates.size()==dcs.size()*(dcs.size()-1)*2,"Incomplete route rate card");
        var history=files.get("retailer_sla_and_history_104w.csv");var historyKeys=new HashSet<String>();
        for(var r:history) {
            refs(skus,dcs,text(r,"sku"),text(r,"region_dc"));
            require(dcs.get(text(r,"region_dc")).retailer().equals(text(r,"retailer")),"History retailer/DC mismatch");
            require(historyKeys.add(text(r,"week")+"/"+text(r,"retailer")+"/"+text(r,"sku")),"Duplicate history observation");
            integer(r,"sell_in_units");
            if(!text(r,"edi_feed_status").equals("MISSING_FEED")) integer(r,"sell_out_units");
        }
        var promos=files.get("promo_calendar_8w.csv");var promoIds=new HashSet<String>();
        for(var r:promos){refs(skus,dcs,text(r,"sku"),text(r,"dc"));week(r,"week");bool(r,"zero_grace_otif");text(r,"placement_tier");require(promoIds.add(text(r,"promo_id")),"Duplicate promotion ID");}
        String id=hash(json.writeValueAsBytes(hashes));
        return new Snapshot(id,Map.copyOf(skus),Map.copyOf(dcs),Map.copyOf(weeks),Map.copyOf(pos),Map.copyOf(rates),
                history,promos,List.copyOf(messages),List.copyOf(sources),Map.copyOf(hashes),Map.copyOf(counts));
    }
    private static void refs(Map<String,Sku> s,Map<String,Dc> d,String sku,String dc){require(s.containsKey(sku)&&d.containsKey(dc),"Unknown SKU/DC: "+sku+"/"+dc);}
    private static <K,V> void unique(Map<K,V> map,K key,V value){require(map.putIfAbsent(key,value)==null,"Duplicate key: "+key);}
    static String text(Map<String,String> r,String key){String value=r.get(key);require(value!=null&&!value.isBlank(),"Missing "+key+" in "+r);return value;}
    static int integer(Map<String,String> r,String key){int value=Integer.parseInt(text(r,key));require(value>=0,"Negative "+key);return value;}
    static BigDecimal decimal(Map<String,String> r,String key){BigDecimal value=new BigDecimal(text(r,key));require(value.signum()>=0,"Negative "+key);return value;}
    static boolean bool(Map<String,String> r,String key){String v=text(r,key);require(v.equals("true")||v.equals("false"),"Invalid boolean "+key);return Boolean.parseBoolean(v);}
    static int week(Map<String,String> r,String key){String v=text(r,key);require(v.matches("W(3[4-9]|4[01])"),"Invalid horizon week: "+v);return Integer.parseInt(v.substring(1));}
    static void require(boolean valid,String message){if(!valid)throw new IllegalArgumentException(message);}
    static String hash(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception e){throw new IllegalStateException(e);}}
}
