package com.channelallocation.api;

import com.channelallocation.domain.Model.Action;
import com.channelallocation.planning.DraftRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/drafts")
public class DraftController {
    public record SaveDraft(@NotBlank String snapshotId, @Min(0) long expectedVersion,
                            @NotNull @Size(max=1000) List<@NotNull Action> actions) {}
    private final DraftRepository drafts;

    public DraftController(DraftRepository drafts) { this.drafts = drafts; }

    @GetMapping("/{id}")
    public DraftRepository.Draft get(@PathVariable UUID id) { return drafts.get(id); }

    @PutMapping("/{id}")
    public DraftRepository.Draft save(@PathVariable UUID id, @Valid @RequestBody SaveDraft request) {
        return drafts.save(id, request.snapshotId(), request.expectedVersion(), request.actions());
    }
}
