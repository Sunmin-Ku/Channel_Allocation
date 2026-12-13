package com.channelallocation.api;

import com.channelallocation.rules.RuleRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ops-messages")
public class OperationalController {
    private final RuleRepository rules;
    public OperationalController(RuleRepository rules){this.rules=rules;}
    public record Submission(@NotNull UUID requestId,@NotBlank @Size(max=6000) String body){}
    @PostMapping public RuleRepository.Receipt submit(@Valid @RequestBody Submission input){
        var receipt=rules.add(input.requestId(),input.body());
        return new RuleRepository.Receipt(receipt.messageId(),receipt.ruleVersion(),receipt.rules(),rules.current().conflicts());
    }
    @GetMapping("/rules") public Map<String,Object> evidence(){
        var p=rules.current();return Map.of("ruleVersion",p.version,"conflicts",p.conflicts(),"evidence",p.evidence);
    }
    @ExceptionHandler(RuleRepository.Unavailable.class) @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Map<String,String> unavailable(){return Map.of("message","Extraction is unavailable. The previous rules are still active. Retry the message.");}
}
