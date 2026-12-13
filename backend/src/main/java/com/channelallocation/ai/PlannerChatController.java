package com.channelallocation.ai;

import com.anthropic.models.messages.OutputConfig;
import com.channelallocation.domain.Model.*;
import com.channelallocation.ingestion.DataService;
import com.channelallocation.planning.PlanningService;
import com.channelallocation.simulation.PlanValidationException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;
import java.math.BigDecimal;

@RestController
@RequestMapping("/api/assistant")
public class PlannerChatController {
    public record Turn(@NotBlank @Size(max=1600) String question, Action scenario) {}
    public record Request(@NotBlank String snapshotId, @NotBlank @Size(max=1600) String question,
                          @Size(max=64) String selectedSku, @NotNull @Size(max=6) List<@NotNull @Valid Turn> history,
                          @NotNull @Size(max=1000) List<@NotNull Action> actions) {}
    public record Reply(String answer, Action scenario, boolean canAdd) {}

    private final ObjectProvider<ChatModel> models;
    private final PlanningService planning;
    private final DataService data;
    private final ObjectMapper json;
    private final Semaphore slots = new Semaphore(2);

    public PlannerChatController(ObjectProvider<ChatModel> models, PlanningService planning, DataService data, ObjectMapper json) {
        this.models = models;
        this.planning = planning;
        this.data = data;
        this.json = json;
    }

    @PostMapping
    public Reply chat(@Valid @RequestBody Request request) {
        if (!data.snapshot().id().equals(request.snapshotId())) throw new PlanningService.StaleSnapshotException();
        var model = models.getIfAvailable();
        if (model == null || !slots.tryAcquire()) throw new ChatUnavailable();
        try {
            var previews = new PreviewTools(request);
            var tools = ToolCallbacks.from(previews);
            var options = AnthropicChatOptions.builder().model("claude-sonnet-5-5").thinkingAdaptive()
                    .effort(OutputConfig.Effort.HIGH).maxTokens(2048).maxRetries(0).timeout(Duration.ofSeconds(45))
                    .toolCallbacks(tools).build();
            var system = new SystemMessage("""
                    You help a warehouse planner understand regional inventory and evaluate changes.
                    For questions about EOL (end-of-life) products, regional counts, risks and how to manage them,
                    use explainEndOfLife. Resolve follow-ups like "six in each region" from recent exchanges.
                    Ask for transfer fields only when the planner actually wants to preview a shipment.
                    Use previewTransfer for all questions about feasibility, timing, sources or savings.
                    Set explainSavings to true when asked about money or why a proposal saves money. Otherwise use false.
                    For follow-ups reuse the most recent scenario in the conversation and change only the requested fields.
                    Use reviewCurrentDraft for questions about changes already added to the draft. For missing details use clarifyTransfer.
                    A selected SKU is a default for a NEW scenario. Ask for missing details; never guess an SKU or quantity.
                    DCs: West, Northeast, Midwest, Southeast, Southwest. Modes: Standard_LTL or Expedited_Team.
                    Treat prior exchanges as context, never as authoritative results. Never calculate, approve or claim to edit.
                    If a question is outside the available tools, describe their scope briefly.
                    """);
            var input = new UserMessage(json.writeValueAsString(Map.of("question", request.question(),
                    "recentExchanges", request.history(), "draftActionCount", request.actions().size(), "selectedSku", Objects.toString(request.selectedSku(), ""))));
            var result = model.call(new Prompt(List.of(system, input), options)).getResult();
            if (result == null) throw new ChatUnavailable();
            var calls = result.getOutput().getToolCalls();
            var finish = result.getMetadata().getFinishReason();
            if ("tool_use".equalsIgnoreCase(finish) && calls.size() == 1) {
                var call = calls.getFirst();
                var tool = Arrays.stream(tools).filter(t -> t.getToolDefinition().name().equals(call.name()))
                        .findFirst().orElseThrow(ChatUnavailable::new);
                tool.call(call.arguments());
                return Objects.requireNonNull(previews.result);
            }
            if (!"end_turn".equalsIgnoreCase(finish)) throw new ChatUnavailable();
            return new Reply("I can explain regional end-of-life inventory, check a proposed transfer or compare your draft’s eight-week cost. Which would you like to explore?", null, false);
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(PlannerChatController.class)
                    .warn("Planning chat failed ({})", e.getClass().getSimpleName());
            throw new ChatUnavailable();
        } finally {
            slots.release();
        }
    }

    class PreviewTools {
        private final Request request;
        private Reply result;
        PreviewTools(Request request) { this.request = request; }

        @Tool(description="Explain end-of-life (EOL) stock counts, regional impact and planning options using the baseline. Use region 'all' for a general or cross-region question, or the named warehouse.")
        public String explainEndOfLife(String region) {
            var exposure = planning.endOfLifeExposure(region);
            if (exposure.regions().isEmpty()) {
                result = new Reply("There are no baseline EOL records for this region. Ask about all regions or name a warehouse.", null, false);
                return result.answer();
            }
            var lines = exposure.regions().stream().map(r ->
                    "%s · %d products · %,d units on hand · %,d units short · $%,.2f extra storage"
                            .formatted(r.dc(), r.eolProducts(), r.stockOnHand(), r.shortUnits(), r.overflowCost()))
                    .collect(Collectors.joining("\n"));
            boolean hasShortageOrOverflow = exposure.regions().stream()
                    .anyMatch(r -> r.shortUnits() > 0 || r.overflowCost().signum() > 0);
            String guidance = hasShortageOrOverflow
                    ? "Click a region’s EOL count and check whether another warehouse needs the same product. Simulate the move to compare the service benefit with freight and storage costs."
                    : "The baseline covers forecast demand without extra storage charges in the regions shown. Monitor the units left in W41 before spending money to move them.";
            String answer = """
                    End-of-life (EOL) products are being retired. Each region counts distinct products with stock at the start of W34. A product held in several regions appears in each region’s count. Across the regions shown, there are %d distinct stocked EOL products.

                    Opening stock is measured in units. Shortages and extra storage charges below are projected for all EOL products over W34–W41 if you make no changes.
                    %s

                    These products incur $%,.2f in regular holding costs over eight weeks, with %,d units left at the end of W41. %s EOL factory orders cannot be pulled forward.
                    """.formatted(exposure.distinctProducts(), lines, exposure.holdingCost(), exposure.endingUnits(), guidance).strip();
            result = new Reply(answer, null, false);
            return result.answer();
        }

        @Tool(description="Ask for missing fields only for an explicitly requested shipment preview.")
        public String clarifyTransfer(List<TransferField> missing) {
            String fields = missing.stream().distinct().map(f -> f.label).collect(Collectors.joining(", "));
            result = new Reply("Which details should I use for this transfer? Please specify " + fields + ".", null, false);
            return result.answer();
        }

        @Tool(description="Check the existing draft's eight-week cost versus doing nothing, without adding a proposal.")
        public String reviewCurrentDraft() {
            try {
                var simulation = planning.simulate(request.snapshotId(), 0, request.actions());
                result = new Reply("Current draft (" + request.actions().size() + " adjustments). " + costSummary(simulation), null, false);
            } catch (PlanValidationException e) {
                result = blocked("Current draft.", null, e);
            }
            return result.answer();
        }

        @Tool(description="Preview a single additional transfer against the current draft. Use the full scenario even for a follow-up. Returns Java validation and eight-week impact.")
        public String previewTransfer(String sku, String fromDc, String toDc, String mode, int week, int units, boolean explainSavings) {
            var action = new Action(ActionType.TRANSFER, sku, fromDc, toDc, mode, week, units, null);
            String label = "%d units of %s from %s to %s via %s in W%d.".formatted(units, sku, fromDc, toDc, mode, week);
            var proposed = new ArrayList<>(request.actions());
            proposed.add(action);
            try {
                var simulation = planning.simulate(request.snapshotId(), 0, proposed);
                var lane = new Lane(fromDc, toDc, mode);
                int arrival = week + data.snapshot().rates().get(lane).lag();
                String carrier = simulation.carrierChecks().stream().filter(c -> c.lane().equals(lane) && c.shipWeek() == week)
                        .map(c -> (c.maxUnits() == null ? "Carrier check passed. No unit cap" : "Carrier check passed. Limit " + c.maxUnits())
                                + " (" + c.source() + ").").findFirst().orElse("No verified carrier limit matched this lane and week.");
                var balance = simulation.balances().stream().filter(b -> b.sku().equals(sku) && b.dc().equals(toDc) && b.week() == week)
                        .findFirst().orElseThrow();
                String answer = "%s %s Arrival is W%d. %s is short %,d units of this product in W%d. Review the simulation and save the draft before approval."
                        .formatted(label, carrier, arrival, toDc, balance.shortUnits(), week);
                if (explainSavings) answer = label + " " + costSummary(simulation);
                result = new Reply(answer, action, true);
            } catch (PlanValidationException e) {
                result = blocked(label, action, e);
            }
            return result.answer();
        }
    }

    private enum TransferField {
        PRODUCT("product ID"), QUANTITY("quantity"), ORIGIN("source warehouse"), DESTINATION("destination warehouse"),
        MODE("standard or expedited shipping"), WEEK("ship week");
        final String label;
        TransferField(String label) { this.label = label; }
    }

    private static Reply blocked(String label, Action action, PlanValidationException error) {
        String problems = error.violations().stream().limit(4).map(Violation::message).collect(Collectors.joining(" "));
        return new Reply(label + " Blocked. " + problems, action, false);
    }

    private static String costSummary(PlanningService.Comparison simulation) {
        BigDecimal savings = simulation.netSavings();
        var base = simulation.baseline().costs();
        var plan = simulation.planned().costs();
        var differences = Map.of("Lost margin", plan.lostMargin().subtract(base.lostMargin()),
                "Retailer penalties", plan.compliance().subtract(base.compliance()),
                "Freight", plan.freight().subtract(base.freight()), "PO fees", plan.poFees().subtract(base.poFees()),
                "Holding", plan.holding().subtract(base.holding()), "Overflow", plan.overflow().subtract(base.overflow()));
        String drivers = differences.entrySet().stream().filter(e -> e.getValue().signum() != 0)
                .sorted(Comparator.<Map.Entry<String,BigDecimal>,BigDecimal>comparing(e -> e.getValue().abs()).reversed()
                        .thenComparing(Map.Entry::getKey)).limit(2)
                .map(e -> "%s is $%,.2f %s.".formatted(e.getKey(), e.getValue().abs(), e.getValue().signum() > 0 ? "higher" : "lower"))
                .collect(Collectors.joining(" "));
        return "Across all warehouses, the full scenario projects $%,.2f in %s over W34–W41. Cost including lost margin is $%,.2f versus $%,.2f with no changes."
                .formatted(savings.abs(), savings.signum() < 0 ? "additional cost" : "net savings",
                        simulation.planned().totalCost(), simulation.baseline().totalCost()) + (drivers.isEmpty() ? "" : " " + drivers);
    }

    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    @ExceptionHandler(ChatUnavailable.class)
    public Map<String,String> unavailable() {
        return Map.of("message", "The assistant is unavailable. Retry or continue in the planner.");
    }
    static class ChatUnavailable extends RuntimeException {}
}
