package dev.ripple.domain.graph;

import dev.ripple.domain.workflow.ParsedWorkflow;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowBehavior;

import java.util.Objects;
import java.util.Optional;

/** A parsed immutable source revision and its content fingerprint. */
public record WorkflowDefinition(ParsedWorkflow parsed, String sourceHash, Optional<WorkflowBehavior> behavior) {
    public WorkflowDefinition {
        Objects.requireNonNull(parsed, "parsed");
        Objects.requireNonNull(sourceHash, "sourceHash");
        Objects.requireNonNull(behavior, "behavior");
    }

    public WorkflowDefinition(ParsedWorkflow parsed, String sourceHash) {
        this(parsed, sourceHash, Optional.empty());
    }

    public WorkflowLocator locator() {
        return parsed.locator();
    }
}
