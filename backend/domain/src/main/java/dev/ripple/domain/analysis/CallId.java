package dev.ripple.domain.analysis;

import dev.ripple.domain.graph.CallEdge;
import dev.ripple.domain.graph.DependencyGraph;
import dev.ripple.domain.workflow.WorkflowLocator;

import java.util.Comparator;
import java.util.Objects;

/** Stable job identity within one observed workflow revision. */
public record CallId(WorkflowLocator workflow, String job) {
    public static final Comparator<CallId> ORDER = Comparator.comparing(CallId::workflow, DependencyGraph.LOCATOR_ORDER)
            .thenComparing(CallId::job);

    public CallId {
        Objects.requireNonNull(workflow, "workflow");
        if (job == null || job.isBlank()) {
            throw new IllegalArgumentException("Call ID requires a job name");
        }
    }

    public static CallId of(CallEdge edge) {
        return new CallId(edge.caller(), edge.call().jobId());
    }
}
