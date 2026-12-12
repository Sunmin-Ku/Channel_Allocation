package com.channelallocation.api;

import com.channelallocation.domain.Model.Action;
import com.channelallocation.planning.PlanningService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api")
public class PlanningController {
    private final PlanningService planning;
    public PlanningController(PlanningService planning){this.planning=planning;}
    public record SimulationRequest(@NotBlank String snapshotId,@Min(0) long draftVersion,@NotNull @Size(max=1000) List<Action> actions) {}
    @GetMapping("/portfolio") public PlanningService.Portfolio portfolio(){return planning.portfolio();}
    @GetMapping("/products/{sku}") public PlanningService.Detail detail(@PathVariable String sku){return planning.detail(sku);}
    @PostMapping("/simulations") public PlanningService.Comparison simulate(@Valid @RequestBody SimulationRequest request){return planning.simulate(request.snapshotId(),request.draftVersion(),request.actions());}
}
