package com.channelallocation.api;

import com.channelallocation.planning.ApprovalLedger;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api")
public class ApprovalController {
    private final ApprovalLedger ledger;
    public ApprovalController(ApprovalLedger ledger){this.ledger=ledger;}
    @PostMapping("/drafts/{id}/approvals") public ApprovalLedger.Entry approve(@PathVariable UUID id,@Valid @RequestBody ApprovalLedger.Request input){
        return ledger.approve(id,input);
    }
    @GetMapping("/approvals") public List<ApprovalLedger.Entry> history(){return ledger.history();}
    @ExceptionHandler(ApprovalLedger.Conflict.class) @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String,String> conflict(ApprovalLedger.Conflict e){return Map.of("message",e.getMessage());}
}
