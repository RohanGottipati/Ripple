package dev.ripple.domain.graph;

import dev.ripple.domain.workflow.ParsedWorkflow;
import dev.ripple.domain.workflow.WorkflowLocator;

import java.util.Objects;

/** A parsed immutable source revision and its content fingerprint. */
public record WorkflowDefinition(ParsedWorkflow parsed, String sourceHash) {
    public WorkflowDefinition {
        Objects.requireNonNull(parsed, "parsed");
        Objects.requireNonNull(sourceHash, "sourceHash");
    }

    public WorkflowLocator locator() {
        return parsed.locator();
    }
}
