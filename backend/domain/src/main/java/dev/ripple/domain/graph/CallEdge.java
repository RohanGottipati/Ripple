package dev.ripple.domain.graph;

import dev.ripple.domain.workflow.CallSite;
import dev.ripple.domain.workflow.WorkflowLocator;

import java.util.Objects;
import java.util.Optional;

/** One observed job-level call, including calls whose destinations could not be loaded. */
public record CallEdge(CallSite call, Optional<WorkflowLocator> referencedLocator, Optional<String> unresolvedReason) {
    public CallEdge {
        Objects.requireNonNull(call, "call");
        Objects.requireNonNull(referencedLocator, "referencedLocator");
        Objects.requireNonNull(unresolvedReason, "unresolvedReason");
        if (referencedLocator.isEmpty() && unresolvedReason.isEmpty()) {
            throw new IllegalArgumentException("An edge requires an observed locator or an unresolved reason");
        }
        if (unresolvedReason.filter(String::isBlank).isPresent()) {
            throw new IllegalArgumentException("Unresolved reason must be nonblank");
        }
    }

    public static CallEdge resolved(CallSite call, WorkflowLocator target) {
        return new CallEdge(call, Optional.of(target), Optional.empty());
    }

    public static CallEdge unresolved(CallSite call, String reason) {
        return new CallEdge(call, Optional.empty(), Optional.of(reason));
    }

    public static CallEdge unresolved(CallSite call, WorkflowLocator locator, String reason) {
        return new CallEdge(call, Optional.of(locator), Optional.of(reason));
    }

    /** Only successfully loaded targets participate in graph adjacency. */
    public Optional<WorkflowLocator> target() {
        return unresolvedReason.isEmpty() ? referencedLocator : Optional.empty();
    }

    public WorkflowLocator caller() {
        return call.caller();
    }
}
