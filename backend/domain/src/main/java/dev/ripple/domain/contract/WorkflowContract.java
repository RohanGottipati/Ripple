package dev.ripple.domain.contract;

import java.util.Map;
import java.util.Set;

/** The normalized public interface of a reusable workflow. */
public record WorkflowContract(Map<String, InputSpec> inputs, Map<String, SecretSpec> secrets,
                               Set<String> outputs) {
    public WorkflowContract {
        inputs = Map.copyOf(inputs);
        secrets = Map.copyOf(secrets);
        outputs = Set.copyOf(outputs);
        for (var entry : inputs.entrySet()) {
            if (!entry.getKey().equals(entry.getValue().name())) {
                throw new IllegalArgumentException("Input key must match its declared name");
            }
        }
        for (var entry : secrets.entrySet()) {
            if (!entry.getKey().equals(entry.getValue().name())) {
                throw new IllegalArgumentException("Secret key must match its declared name");
            }
        }
    }
}
