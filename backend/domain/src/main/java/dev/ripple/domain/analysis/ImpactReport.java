package dev.ripple.domain.analysis;

import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.SourceSpan;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowRef;

import java.util.List;
import java.util.Optional;

import static dev.ripple.domain.analysis.CompatibilityAnalyzer.Status;

/** Stable report evidence, independent of import timestamps and background job identity. */
public record ImpactReport(String analyzerVersion, WorkflowLocator baseline, WorkflowLocator candidate,
                           AnalysisRequest.Scenario scenario, List<CallId> eligibleCalls, List<String> movingRefs,
                           List<ContractChange> changes, List<BehaviorChange> behaviorChanges, List<DirectCall> calls,
                           List<TransitiveExposure> transitiveExposures, List<RepositoryImpact> repositories,
                           Counts counts, Coverage coverage) {
    public ImpactReport {
        eligibleCalls = List.copyOf(eligibleCalls);
        movingRefs = List.copyOf(movingRefs);
        changes = List.copyOf(changes);
        behaviorChanges = List.copyOf(behaviorChanges);
        calls = List.copyOf(calls);
        transitiveExposures = List.copyOf(transitiveExposures);
        repositories = List.copyOf(repositories);
    }

    public enum Exposure {
        MOVING_REF(true), EXPLICIT_UPGRADE(true), LOCAL_REVISION_UPGRADE(true),
        PINNED(false), UNMOVED_REF(false), SAME_COMMIT(false), UNSELECTED(false);

        private final boolean exposed;
        Exposure(boolean exposed) { this.exposed = exposed; }
        public boolean exposed() { return exposed; }
    }

    public enum BehaviorKind { CONFIGURATION, OUTPUT_BINDING }

    public record BehaviorChange(BehaviorKind kind, String field) {}

    public record CallEvidence(CallId id, String declaredRef, WorkflowRef.Kind refKind,
                               Optional<WorkflowLocator> observedTarget, Optional<SourceSpan> sourceSpan) {}

    public record DirectCall(CallEvidence baselineCall, Optional<CallEvidence> candidateCall, Exposure exposure,
                             CompatibilityAnalyzer.Comparison comparison) {}

    public record TransitiveExposure(WorkflowLocator workflow, CallId upstreamRegression, List<CallEvidence> path) {
        public TransitiveExposure { path = List.copyOf(path); }
    }

    public record Counts(int evaluated, int regressions, int preexistingFailures, int staticPasses, int needsReview,
                         int notApplicable, int exposedRegressions, int affectedRepositories,
                         int transitiveWorkflows, int transitiveRepositories) {}

    public record RepositoryImpact(RepositoryId repository, Status primaryStatus, int directCalls,
                                   int exposedRegressions, int transitiveWorkflows) {}

    public record RepositoryScope(RepositoryId id, Optional<String> name, List<String> refs) {
        public RepositoryScope { refs = refs.stream().distinct().sorted().toList(); }
    }

    public record Diagnostic(String code, String severity, Optional<RepositoryId> repository,
                             Optional<WorkflowLocator> workflow, Optional<SourceSpan> sourceSpan, String message) {}

    public record UnresolvedCall(CallEvidence call, Optional<WorkflowLocator> referencedLocator, String reason) {}

    public record Coverage(List<RepositoryScope> scope, int workflowRevisions, int resolvedCalls,
                           List<UnresolvedCall> unresolvedCalls, List<Diagnostic> diagnostics,
                           boolean traversalTruncated, boolean partial) {
        public Coverage {
            scope = List.copyOf(scope);
            unresolvedCalls = List.copyOf(unresolvedCalls);
            diagnostics = List.copyOf(diagnostics);
        }
    }
}
