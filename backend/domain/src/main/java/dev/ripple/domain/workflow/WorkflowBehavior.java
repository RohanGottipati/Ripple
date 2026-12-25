package dev.ripple.domain.workflow;

import java.util.Map;

/** Opaque fingerprints of executable configuration and reusable output bindings. */
public record WorkflowBehavior(Map<String, String> sections, Map<String, String> outputBindings) {
    public WorkflowBehavior {
        sections = Map.copyOf(sections);
        outputBindings = Map.copyOf(outputBindings);
    }
}
