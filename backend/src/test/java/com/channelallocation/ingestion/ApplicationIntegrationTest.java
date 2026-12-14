package com.channelallocation.ingestion;

import com.channelallocation.planning.PlanningService;
import com.channelallocation.domain.Model.*;
import com.channelallocation.rules.Directive;
import com.channelallocation.simulation.*;
import java.time.Instant;
import com.channelallocation.ai.PlannerChatController;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.model.*;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:integration;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","spring.ai.model.chat=none","workbench.data-dir=../data/starter"})
@AutoConfigureMockMvc
class ApplicationIntegrationTest {
    @Autowired DataService data;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired PlanningService planning;
    @Test void databaseImportIsAtomicAndRepeatable() throws Exception {
        int before=db.queryForObject("SELECT COUNT(*) FROM source_record",Integer.class);
        assertThat(before).isEqualTo(data.snapshot().sources().size());
        data.initialize();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM source_record",Integer.class)).isEqualTo(before);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM data_snapshot",Integer.class)).isEqualTo(1);
    }
    @Test void manualPortfolioWorksWithoutAnyModelKey() throws Exception {
        mvc.perform(get("/api/portfolio")).andExpect(status().isOk()).andExpect(jsonPath("$.products.length()").value(120))
                .andExpect(jsonPath("$.ruleStatus").value("VERIFIED")).andExpect(header().exists("X-Request-Id"));
    }
    @Test void regionalProductBreakdownsReconcileToRegionalTotals() {
        var portfolio = planning.portfolio();
        for (var region : portfolio.baseline().regions()) {
            var contributions = portfolio.products().stream().flatMap(p -> p.regions().stream())
                    .filter(r -> r.dc().equals(region.dc())).toList();
            assertThat(contributions.stream().mapToLong(PlanningService.RegionalExposure::eolProducts).sum()).isEqualTo(region.eolProducts());
            assertThat(contributions.stream().mapToLong(PlanningService.RegionalExposure::shortUnits).sum()).isEqualTo(region.shortUnits());
            assertThat(contributions.stream().map(PlanningService.RegionalExposure::overflowCost)
                    .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add)).isEqualByComparingTo(region.overflowCost());
        }
        var product = portfolio.products().stream().filter(p -> p.sku().id().equals("AP-RF01")).findFirst().orElseThrow();
        for (var region : product.regions()) {
            var rows = planning.detail(product.sku().id()).balances().stream().filter(r -> r.dc().equals(region.dc())).toList();
            assertThat(rows.stream().mapToLong(r -> r.shortUnits()).sum()).isEqualTo(region.shortUnits());
            assertThat(rows.stream().map(r -> r.costs().overflow()).reduce(java.math.BigDecimal.ZERO,java.math.BigDecimal::add)).isEqualByComparingTo(region.overflowCost());
        }
    }
    @Test void endOfLifeCountsRequireOpeningStockInTheRegion() {
        for (var product : planning.portfolio().products()) {
            var detail = planning.detail(product.sku().id());
            for (var region : product.regions()) {
                var first = detail.balances().stream().filter(r -> r.dc().equals(region.dc()))
                        .min(java.util.Comparator.comparingInt(r -> r.week())).orElseThrow();
                assertThat(region.stockOnHand()).isEqualTo(first.opening());
                assertThat(region.eolProducts()).isEqualTo(product.sku().lifecycle().equals("EOL") && first.opening() > 0 ? 1L : 0L);
            }
        }
    }
    @Autowired ObjectMapper json;
    @Test void eolFollowUpUsesRealBaselineWithoutForwardingRegionalResultsToTheModel() {
        ChatModel model = prompt -> {
            var context = prompt.getUserMessage().getText();
            assertThat(context).contains("How can we deal with EOL products?", "6 throughout each region")
                    .doesNotContain("regular holding costs");
            var tool = new AssistantMessage.ToolCall("example", "function", "explainEndOfLife", "{\"region\":\"all\"}");
            var output = AssistantMessage.builder().toolCalls(List.of(tool)).build();
            return new ChatResponse(List.of(new Generation(output, ChatGenerationMetadata.builder().finishReason("tool_use").build())));
        };
        var beans = new StaticListableBeanFactory();
        beans.addBean("model", model);
        var chat = new PlannerChatController(beans.getBeanProvider(ChatModel.class), planning, data, json);
        var history = List.of(new PlannerChatController.Turn("How can we deal with EOL products?", null));
        var reply = chat.chat(new PlannerChatController.Request(data.snapshot().id(), "6 throughout each region", "", history, List.of()));
        assertThat(reply.answer()).contains("6 distinct stocked EOL products", "West · 6 products · 3,972 units on hand",
                "0 units short", "$0.00 extra storage", "$325,307.00 in regular holding costs", "2,364 units left", "EOL factory orders cannot be pulled forward");
        assertThat(reply.canAdd()).isFalse();
        assertThat(reply.scenario()).isNull();
        assertThat(planning.endOfLifeExposure("West").regions()).hasSize(1);
    }

    @Test void portfolioFulfillmentIgnoresWorkspaceSelectionAndUsesTheCurrentDraft() {
        ChatModel model = prompt -> {
            assertThat(prompt.getUserMessage().getText()).doesNotContain("selectedSku", "AP-CK07");
            var tool = new AssistantMessage.ToolCall("example", "function", "reviewFulfillment",
                    "{\"sku\":\"all\",\"region\":\"all\"}");
            var output = AssistantMessage.builder().toolCalls(List.of(tool)).build();
            return new ChatResponse(List.of(new Generation(output, ChatGenerationMetadata.builder().finishReason("tool_use").build())));
        };
        var beans = new StaticListableBeanFactory();
        beans.addBean("model", model);
        var chat = new PlannerChatController(beans.getBeanProvider(ChatModel.class), planning, data, json);
        var snapshot = data.snapshot().id();
        var question = "How can we reach 100% forecast fulfillment?";
        var baseline = chat.chat(new PlannerChatController.Request(snapshot, question, "AP-CK07", List.of(), List.of()));
        var move = new com.channelallocation.domain.Model.Action(com.channelallocation.domain.Model.ActionType.TRANSFER,
                "AP-RF01", "West", "Northeast", "Standard_LTL", 34, 450, null);
        var draft = chat.chat(new PlannerChatController.Request(snapshot, question, null, List.of(), List.of(move)));
        var planned = planning.simulate(snapshot, 0, List.of(move)).planned();
        assertThat(baseline.answer()).contains("Baseline · All products · all warehouses", "340,484 forecast units", "Freight-first: 71 transfers", "$6,522,107.00", "Data-driven optimizer:", "Minimum eight-week transfer-plan cost proven", "Fewest transfers at that cost: 38 (proven).", "Equal-count plans use a fixed shipment order.");
        assertThat(draft.answer()).contains("Current draft · All products", "%,d of %,d".formatted(planned.fulfilledUnits(), planned.demandUnits()));
        assertThat(draft.scenario()).isNull();
        assertThat(draft.canAdd()).isTrue();
        for (var reply : List.of(baseline, draft)) {
            var actions = new java.util.ArrayList<Action>();
            if (reply == draft && !reply.removeIndices().contains(0)) actions.add(move);
            reply.steps().forEach(step -> actions.add(step.action()));
            var result = planning.simulate(snapshot, 0, actions);
            assertThat(result.planned().fulfilledUnits()).as(reply.answer()).isEqualTo(result.planned().demandUnits());
            assertThat(reply.answer()).contains("100.00%", "0 still short");
            assertThat(actions).hasSize(38);
            assertThat(result.planned().totalCost()).isEqualByComparingTo("6457117");
        }
    }

    @Test void alreadyFullFreightFirstDraftCanSwitchPlansAndKeepItsPurchaseOrder() {
        var snapshot = data.snapshot().id();
        var baseline = planning.simulate(snapshot, 0, List.of());
        var alternatives = planning.compareTransfers(List.of(), baseline, baseline.balances());
        var old = alternatives.candidates().stream().filter(c -> c.name().equals("Freight-first")).findFirst().orElseThrow();
        var batched = alternatives.candidates().stream().filter(c -> c.name().equals("Earlier standard replenishment")).findFirst().orElseThrow();
        assertThat(old.transferCount()).isEqualTo(71);
        assertThat(batched.transferCount()).isEqualTo(26);
        assertThat(batched.plan().result().planned().costs().freight()).isEqualByComparingTo("52440");
        assertThat(batched.plan().result().planned().costs().freight()).isEqualByComparingTo(old.plan().result().planned().costs().freight());
        assertThat(batched.plan().result().planned().totalCost()).isEqualByComparingTo(old.plan().result().planned().totalCost());
        var draft = new java.util.ArrayList<Action>();
        var po = new Action(ActionType.DEFER, null, null, null, null, null, 1, "PO-2026-14022");
        draft.add(po);
        old.plan().steps().forEach(s -> draft.add(s.action()));
        var current = planning.simulate(snapshot, 0, draft);
        var comparison = planning.compareTransfers(draft, current, current.balances());
        var best = comparison.best();
        assertThat(comparison.candidates()).anyMatch(c -> !c.remove().isEmpty());
        assertThat(best.remove()).doesNotContain(0);
        var revised = new java.util.ArrayList<Action>();
        for (int i=0; i<draft.size(); i++) if (!best.remove().contains(i)) revised.add(draft.get(i));
        best.plan().steps().forEach(s -> revised.add(s.action()));
        var replay = planning.simulate(snapshot, 0, revised).planned();
        assertThat(replay.totalCost()).isEqualByComparingTo(best.plan().result().planned().totalCost())
                .isLessThan(current.planned().totalCost());
        assertThat(replay.fulfilledUnits()).isEqualTo(replay.demandUnits());
    }

    @Test void namedLockReplacementNarrowsOnlyTheReplacedMessage() {
        var snap = data.snapshot();
        var old = new OperationalPolicy.Evidence("OLD", Instant.EPOCH, new Directive(Directive.Kind.PO_LOCK,
                "*", "Northeast", "*", "AP-RF01", "*", "*", "*", "*", 34, 41, null, null, "freeze"));
        var revised = new OperationalPolicy.Evidence("NEW", Instant.EPOCH.plusSeconds(1), new Directive(Directive.Kind.PO_LOCK,
                "*", "Northeast", "*", "AP-RF01", "PO-2026-13093", "*", "*", "*", 37, 37, null, "OLD", "only this order"));
        var original = new OperationalPolicy(snap, 1, List.of(old));
        var policy = new OperationalPolicy(snap, 2, List.of(old, revised));
        var released = pull("PO-2026-13094");
        assertThatThrownBy(() -> original.validate(snap, List.of(released))).isInstanceOf(PlanValidationException.class);
        policy.validate(snap, List.of(released));
        var engine = new SimulationEngine();
        engine.simulate(snap, List.of(released), policy);
        for (String id : List.of("PO-2026-13093", "PO-2026-14022"))
            assertThatThrownBy(() -> policy.validate(snap, List.of(pull(id)))).isInstanceOf(PlanValidationException.class);
        var eol = snap.skus().values().stream().filter(sku -> sku.lifecycle().equals("EOL")).findFirst().orElseThrow();
        var pos = new java.util.HashMap<>(snap.pos());
        pos.put("EOL-TEST", new Po("EOL-TEST", eol.id(), "Northeast", 37, 10, "Factory Scheduled", true, true));
        var fixture = new Snapshot(snap.id(), snap.skus(), snap.dcs(), snap.weeks(), pos, snap.rates(),
                snap.history(), snap.promos(), snap.messages(), snap.sources(), snap.hashes(), snap.counts());
        for (String id : List.of("PO-2026-10001", "EOL-TEST"))
            assertThatThrownBy(() -> engine.simulate(fixture, List.of(pull(id)), policy))
                    .isInstanceOfSatisfying(PlanValidationException.class, e -> assertThat(e.violations().getFirst().code()).isEqualTo("PO_LOCKED"));
    }

    private static Action pull(String po) {
        return new Action(ActionType.PULL_FORWARD, null, null, null, null, null, 1, po);
    }

    @Test void executiveWalkthroughUsesMatchedHistoryAndCurrentDraftCosts() {
        assertThat(planning.compareSellOut("Coastal", "W31")).contains("same 80 products", "5,083", "5,114", "40 products", "unknown");
        var action = new Action(ActionType.TRANSFER, "AP-RF01", "West", "Northeast", "Expedited_Team", 34, 450, null);
        assertThat(planning.approvalNote(data.snapshot().id(), List.of(action)))
                .contains("Lost margin", "OTIF penalties", "$36,900.00", "MSG-168", "MSG-182", "combined cap 650");
        assertThat(planning.approvalNote(data.snapshot().id(), List.of())).contains("Add an adjustment");
    }

    @Test void chatAliasesHistoryPeriodsAndActiveFreightPoliciesComeFromTheSnapshot() {
        var terms = planning.terms;
        assertThat(terms.product("French-Door Fridge Pre-01 shortfall at Newark week 35", "all")).isEqualTo("AP-RF01");
        assertThat(terms.product("rf01 NE w35 short units?", "all")).isEqualTo("AP-RF01");
        for (String alias : List.of("Apex", "Newark", "NE"))
            assertThat(terms.warehouse(alias, "all")).isEqualTo("Northeast");
        assertThat(planning.compareSellOut("the Southeast retailer", "LATEST"))
                .contains("Coastal Appliance", "same 120 products", "7,783 units in 2026-W32", "7,781 in 2026-W33", "-2 units");
        var weekly = planning.shortage(data.snapshot().id(), List.of(), "AP-RF01", "Northeast", "week 35", "all");
        assertThat(weekly).startsWith("W35 · AP-RF01 · Northeast · 260 forecast demand, 180 units short")
                .contains("400 units short");
        var event = planning.shortage(data.snapshot().id(), List.of(), "AP-RF01", "Northeast", "Labor Day circular", "W35");
        assertThat(event).contains("W35 · AP-RF01", "W36 · AP-RF01").doesNotContain("W39 ·");
        assertThat(planning.shippingPolicy("What is the expedited sign-off threshold?", "all"))
                .contains("$18,000.00 (MSG-182)", "650 combined units (MSG-168)", "350 combined units (MSG-042)");
        assertThat(planning.shippingPolicy("W35?", "all")).doesNotContain("650 combined units (MSG-168)");
    }

    @Test void staleSnapshotAndInvalidActionsAreSafeClientErrors() throws Exception {
        mvc.perform(post("/api/simulations").contentType(MediaType.APPLICATION_JSON).content("{\"snapshotId\":\"old\",\"draftVersion\":0,\"actions\":[]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_SNAPSHOT"));
        mvc.perform(post("/api/simulations").contentType(MediaType.APPLICATION_JSON).content("{\"snapshotId\":\""+data.snapshot().id()+"\",\"draftVersion\":1,\"actions\":[{\"type\":\"TRANSFER\",\"sku\":\"AP-RF01\",\"fromDc\":\"West\",\"toDc\":\"Northeast\",\"mode\":\"Expedited_Team\",\"week\":34,\"units\":999999}]}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.violations[0].code").value("INSUFFICIENT_STOCK"));
    }
    @Test void carrierCapUsesCombinedSkuQuantityAndShipWeek() throws Exception {
        // Both products have enough West stock in either week.
        transferPlan(34, "Standard_LTL", 250).andExpect(status().isOk());
        transferPlan(34, "Standard_LTL", 251).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.violations[0].code").value("CARRIER_LANE_CAP"))
                .andExpect(jsonPath("$.violations[0].message").value(
                        "W34 West → Northeast Standard_LTL: 651 units planned across all SKUs, limit 650. Reduce by 1. Source: MSG-168."));
        transferPlan(35, "Standard_LTL", 251).andExpect(status().isOk())
                .andExpect(jsonPath("$.carrierChecks[0].source").value("MSG-231"))
                .andExpect(jsonPath("$.carrierChecks[0].units").value(651));
        transferPlan(34, "Expedited_Team", 251).andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.ResultActions transferPlan(int week, String mode, int secondUnits) throws Exception {
        String request = """
                {"snapshotId":"%s","draftVersion":1,"actions":[
                  {"type":"TRANSFER","sku":"AP-RF01","fromDc":"West","toDc":"Northeast","mode":"%s","week":%d,"units":400},
                  {"type":"TRANSFER","sku":"AP-LA01","fromDc":"West","toDc":"Northeast","mode":"%s","week":%d,"units":%d}]}
                """.formatted(data.snapshot().id(), mode, week, mode, week, secondUnits);
        return mvc.perform(post("/api/simulations").contentType(MediaType.APPLICATION_JSON).content(request));
    }

    @Test void historyAveragesExcludeMissingFeedsInsteadOfAddingZeros() {
        var sku=data.snapshot().history().stream().filter(r->r.get("edi_feed_status").equals("MISSING_FEED")).findFirst().orElseThrow().get("sku");
        var detail=planning.detail(sku);
        var summary=detail.historySummary().stream().filter(r->r.validSellOutWeeks()<104).findFirst().orElseThrow();
        var valid=detail.history().stream().filter(r->r.get("region_dc").equals(summary.dc())&&!r.get("edi_feed_status").equals("MISSING_FEED")).toList();
        var sum=valid.stream().map(r->new java.math.BigDecimal(r.get("sell_out_units"))).reduce(java.math.BigDecimal.ZERO,java.math.BigDecimal::add);
        assertThat(summary.averageSellOut()).isEqualByComparingTo(sum.divide(java.math.BigDecimal.valueOf(valid.size()),2,java.math.RoundingMode.HALF_UP));
        assertThat(summary.validSellOutWeeks()).isEqualTo(valid.size());
    }
}
