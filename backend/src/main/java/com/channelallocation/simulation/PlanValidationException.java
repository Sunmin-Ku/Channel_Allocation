package com.channelallocation.simulation;
import com.channelallocation.domain.Model.Violation;
import java.util.List;
public class PlanValidationException extends RuntimeException {
    private final List<Violation> violations;
    public PlanValidationException(List<Violation> violations){super("The proposed plan violates planning rules");this.violations=List.copyOf(violations);}
    public List<Violation> violations(){return violations;}
}
