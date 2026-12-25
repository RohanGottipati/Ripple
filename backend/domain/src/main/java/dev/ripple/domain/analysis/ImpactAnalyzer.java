package dev.ripple.domain.analysis;

import dev.ripple.domain.graph.CallEdge;
import dev.ripple.domain.graph.DependencyGraph;
import dev.ripple.domain.graph.WorkflowDefinition;
import dev.ripple.domain.workflow.ParseDiagnostic;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowRef;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static dev.ripple.domain.analysis.CompatibilityAnalyzer.Status;
import static dev.ripple.domain.analysis.ImpactReport.*;

/** Builds a version-specific report without I/O or evaluation of workflow code. */
public final class ImpactAnalyzer {
    public static final String VERSION = "compatibility-v1";
    private static final int MAX_EXPOSURE_DEPTH = 20;
    private static final Comparator<Diagnostic> DIAGNOSTIC_ORDER = Comparator
            .comparing((Diagnostic diagnostic) -> diagnostic.repository().orElse(null),
                    Comparator.nullsFirst(DependencyGraph.REPOSITORY_ORDER))
            .thenComparing(diagnostic -> diagnostic.workflow().orElse(null), Comparator.nullsFirst(DependencyGraph.LOCATOR_ORDER))
            .thenComparing(Diagnostic::code).thenComparing(Diagnostic::severity)
            .thenComparingInt(diagnostic -> diagnostic.sourceSpan().map(span -> span.startLine()).orElse(0))
            .thenComparingInt(diagnostic -> diagnostic.sourceSpan().map(span -> span.startColumn()).orElse(0))
            .thenComparingInt(diagnostic -> diagnostic.sourceSpan().map(span -> span.endLine()).orElse(0))
            .thenComparingInt(diagnostic -> diagnostic.sourceSpan().map(span -> span.endColumn()).orElse(0))
            .thenComparing(Diagnostic::message);

    private final ContractDiffer differ = new ContractDiffer();
    private final CompatibilityAnalyzer compatibility = new CompatibilityAnalyzer();

    public ImpactReport analyze(AnalysisRequest request, DependencyGraph graph, List<RepositoryScope> scope,
                                List<Diagnostic> importDiagnostics) {
        var diagnostics = new ArrayList<>(importDiagnostics);
        graph.nodes().values().forEach(definition -> definition.parsed().diagnostics().forEach(diagnostic ->
                diagnostics.add(diagnostic(definition.locator(), diagnostic))));
        var baseline = definition(graph, request.baseline(), diagnostics);
        var candidate = definition(graph, request.candidate(), diagnostics);
        var before = baseline.flatMap(workflow -> workflow.parsed().contract());
        var after = candidate.flatMap(workflow -> workflow.parsed().contract());
        var changes = before.isPresent() && after.isPresent()
                ? differ.diff(before.orElseThrow(), after.orElseThrow()) : List.<ContractChange>of();
        var behavior = behaviorChanges(baseline, candidate);
        if (before.isPresent() && after.isPresent() && behaviorUnavailable(baseline, candidate)) {
            diagnostics.add(new Diagnostic("WORKFLOW_BEHAVIOR_UNAVAILABLE", "WARNING", Optional.empty(),
                    Optional.empty(), Optional.empty(), "Behavior fingerprints are unavailable for one or both revisions."));
        }
        var incoming = graph.incoming(request.baseline());
        var observed = incoming.stream().map(CallId::of).collect(Collectors.toSet());
        if (!observed.containsAll(request.eligibleCalls())) {
            throw new IllegalArgumentException("Eligible calls must target the baseline in the selected snapshot");
        }
        List<DirectCall> calls = incoming.stream()
                .map(edge -> evaluate(request, graph, edge, baseline, candidate, changes, behavior)).toList();
        var transitive = transitive(request, graph, calls);
        var unresolved = graph.unresolvedEdges().stream()
                .map(edge -> new UnresolvedCall(evidence(edge), edge.referencedLocator(), edge.unresolvedReason().orElseThrow())).toList();
        boolean partial = transitive.truncated() || !unresolved.isEmpty()
                || diagnostics.stream().anyMatch(diagnostic -> !diagnostic.code().equals("CYCLE"))
                || calls.stream().anyMatch(call -> hasReview(call.comparison()));
        var coverage = new Coverage(scope.stream().sorted(Comparator.comparing(RepositoryScope::id, DependencyGraph.REPOSITORY_ORDER)).toList(),
                graph.nodes().size(), graph.edges().size() - unresolved.size(), unresolved,
                diagnostics.stream().sorted(DIAGNOSTIC_ORDER).toList(), transitive.truncated(), partial);
        return new ImpactReport(VERSION, request.baseline(), request.candidate(), request.scenario(),
                request.eligibleCalls().stream().sorted(CallId.ORDER).toList(), request.movingRefs().stream().sorted().toList(),
                changes, behavior, calls, transitive.exposures(), repositoryImpact(calls, transitive.exposures()),
                counts(calls, transitive.exposures()), coverage);
    }

    private DirectCall evaluate(AnalysisRequest request, DependencyGraph graph, CallEdge edge,
                                Optional<WorkflowDefinition> baseline, Optional<WorkflowDefinition> candidate,
                                List<ContractChange> changes, List<BehaviorChange> behavior) {
        var exposure = exposure(request, edge);
        var evidence = evidence(edge);
        if (exposure == Exposure.UNSELECTED || exposure == Exposure.SAME_COMMIT) {
            return new DirectCall(evidence, Optional.empty(), exposure,
                    new CompatibilityAnalyzer.Comparison(Status.NOT_APPLICABLE, List.of(), List.of(), List.of()));
        }

        var before = baseline.flatMap(workflow -> workflow.parsed().contract());
        var after = candidate.flatMap(workflow -> workflow.parsed().contract());
        var candidateEdge = exposure == Exposure.LOCAL_REVISION_UPGRADE ? localCandidate(request, graph, edge) : Optional.of(edge);
        var baselineNotes = outputNotes(edge, baseline);
        if (candidateEdge.isEmpty()) {
            var findings = new ArrayList<>(baselineNotes);
            findings.addAll(compatibility.check(edge.call(), before));
            var review = Finding.review(Finding.Code.LOCAL_CANDIDATE_CALL_UNOBSERVED, edge.call().jobId(),
                    "same job calling the candidate at its commit", null);
            return new DirectCall(evidence, Optional.empty(), exposure,
                    CompatibilityAnalyzer.Comparison.of(findings, List.of(review)));
        }

        var compared = candidateEdge.orElseThrow();
        var candidateNotes = new ArrayList<>(outputNotes(compared, candidate));
        for (BehaviorChange change : behavior) {
            if (change.kind() == BehaviorKind.CONFIGURATION) {
                candidateNotes.add(Finding.review(Finding.Code.WORKFLOW_BEHAVIOR_CHANGED, change.field(), null, null));
            } else if (compared.call().referencedOutputs().contains(change.field()) || compared.call().uncertainOutputReferences()) {
                candidateNotes.add(Finding.review(Finding.Code.OUTPUT_BINDING_CHANGED, change.field(), null, null));
            }
        }
        if (before.isPresent() && after.isPresent() && behaviorUnavailable(baseline, candidate)) {
            candidateNotes.add(Finding.review(Finding.Code.WORKFLOW_BEHAVIOR_UNAVAILABLE, "configuration", null, null));
        }
        var comparison = compatibility.compare(edge.call(), compared.call(), before, after, changes, baselineNotes, candidateNotes);
        return new DirectCall(evidence, exposure == Exposure.LOCAL_REVISION_UPGRADE ? Optional.of(evidence(compared)) : Optional.empty(),
                exposure, comparison);
    }

    private static Exposure exposure(AnalysisRequest request, CallEdge edge) {
        var reference = edge.call().destination();
        if (request.scenario() == AnalysisRequest.Scenario.PROPOSED_UPGRADE) {
            if (!request.eligibleCalls().contains(CallId.of(edge))) {
                return Exposure.UNSELECTED;
            }
            return reference.kind() == WorkflowRef.Kind.SAME_COMMIT ? Exposure.LOCAL_REVISION_UPGRADE : Exposure.EXPLICIT_UPGRADE;
        }
        return switch (reference.kind()) {
            case SHA -> Exposure.PINNED;
            case REF_LITERAL -> reference.ref().filter(request.movingRefs()::contains).isPresent()
                    ? Exposure.MOVING_REF : Exposure.UNMOVED_REF;
            case SAME_COMMIT -> Exposure.SAME_COMMIT;
            case UNRESOLVED -> throw new IllegalArgumentException("An unresolved call cannot target a known revision");
        };
    }

    private static Optional<CallEdge> localCandidate(AnalysisRequest request, DependencyGraph graph, CallEdge edge) {
        var caller = new WorkflowLocator(edge.caller().repository(), edge.caller().path(), request.candidate().commit());
        return graph.outgoing(caller).stream().filter(observed -> observed.call().jobId().equals(edge.call().jobId())
                && observed.call().destination().kind() == WorkflowRef.Kind.SAME_COMMIT
                && observed.target().filter(request.candidate()::equals).isPresent()).findFirst();
    }

    private static Optional<WorkflowDefinition> definition(DependencyGraph graph, WorkflowLocator locator, List<Diagnostic> diagnostics) {
        var definition = Optional.ofNullable(graph.nodes().get(locator));
        if (definition.isEmpty() || definition.orElseThrow().parsed().contract().isEmpty()) {
            diagnostics.add(new Diagnostic(definition.isEmpty() ? "WORKFLOW_REVISION_UNAVAILABLE" : "CONTRACT_UNAVAILABLE",
                    "ERROR", Optional.of(locator.repository()), Optional.of(locator), Optional.empty(),
                    definition.isEmpty() ? "The selected revision was not observed in this snapshot."
                            : "The selected revision has no valid reusable workflow contract."));
        }
        return definition;
    }

    private static List<Finding> outputNotes(CallEdge edge, Optional<WorkflowDefinition> definition) {
        if (edge.call().referencedOutputs().isEmpty() && !edge.call().uncertainOutputReferences()) {
            return List.of();
        }
        return definition.filter(workflow -> workflow.parsed().diagnostics().stream()
                        .anyMatch(diagnostic -> diagnostic.code().equals("UNVERIFIED_OUTPUT_VALUE")))
                .map(workflow -> List.of(Finding.review(Finding.Code.OUTPUT_VALUE_UNVERIFIED, "outputs", null, null)))
                .orElse(List.of());
    }

    private static boolean behaviorUnavailable(Optional<WorkflowDefinition> baseline, Optional<WorkflowDefinition> candidate) {
        return baseline.flatMap(WorkflowDefinition::behavior).isEmpty() || candidate.flatMap(WorkflowDefinition::behavior).isEmpty();
    }

    private static List<BehaviorChange> behaviorChanges(Optional<WorkflowDefinition> baseline, Optional<WorkflowDefinition> candidate) {
        if (behaviorUnavailable(baseline, candidate)) {
            return List.of();
        }
        var before = baseline.orElseThrow().behavior().orElseThrow();
        var after = candidate.orElseThrow().behavior().orElseThrow();
        var changes = new ArrayList<BehaviorChange>();
        var sections = new TreeSet<>(before.sections().keySet());
        sections.addAll(after.sections().keySet());
        for (String section : sections) {
            if (!Objects.equals(before.sections().get(section), after.sections().get(section))) {
                // Retain a safe top-level field label without hashing or displaying arbitrary source text.
                String field = switch (section) {
                    case "jobs", "permissions", "env", "defaults", "concurrency" -> section;
                    default -> "other configuration";
                };
                changes.add(new BehaviorChange(BehaviorKind.CONFIGURATION, field));
            }
        }
        new TreeSet<>(before.outputBindings().keySet()).stream().filter(after.outputBindings()::containsKey)
                .filter(output -> !before.outputBindings().get(output).equals(after.outputBindings().get(output)))
                .forEach(output -> changes.add(new BehaviorChange(BehaviorKind.OUTPUT_BINDING, output)));
        return changes.stream().distinct().sorted(Comparator.comparing(BehaviorChange::kind).thenComparing(BehaviorChange::field)).toList();
    }

    private record Traversal(List<TransitiveExposure> exposures, boolean truncated) {}

    private static Traversal transitive(AnalysisRequest request, DependencyGraph graph, List<DirectCall> calls) {
        var queue = new ArrayDeque<TransitiveExposure>();
        var visited = new HashSet<WorkflowLocator>();
        var boundary = new HashSet<WorkflowLocator>();
        var results = new ArrayList<TransitiveExposure>();
        visited.add(request.baseline());
        visited.add(request.candidate());
        for (DirectCall call : calls) {
            if (exposedRegression(call)) {
                var root = call.candidateCall().orElse(call.baselineCall());
                if (visited.add(root.id().workflow())) {
                    queue.add(new TransitiveExposure(root.id().workflow(), call.baselineCall().id(), List.of(root)));
                }
            }
        }
        while (!queue.isEmpty()) {
            var downstream = queue.remove();
            for (CallEdge edge : graph.incoming(downstream.workflow())) {
                if (downstream.path().size() == MAX_EXPOSURE_DEPTH) {
                    boundary.add(edge.caller());
                } else if (visited.add(edge.caller())) {
                    var path = new ArrayList<CallEvidence>();
                    path.add(evidence(edge));
                    path.addAll(downstream.path());
                    var exposure = new TransitiveExposure(edge.caller(), downstream.upstreamRegression(), path);
                    results.add(exposure);
                    queue.add(exposure);
                }
            }
        }
        boundary.removeAll(visited);
        return new Traversal(results.stream().sorted(Comparator.comparing(TransitiveExposure::workflow, DependencyGraph.LOCATOR_ORDER)).toList(),
                !boundary.isEmpty());
    }

    private static boolean exposedRegression(DirectCall call) {
        return call.exposure().exposed() && call.comparison().status() == Status.REGRESSION;
    }

    private static boolean hasReview(CompatibilityAnalyzer.Comparison comparison) {
        return comparison.status() == Status.NEEDS_REVIEW || Stream
                .concat(comparison.baseline().stream(), comparison.candidate().stream())
                .anyMatch(finding -> finding.severity() == Finding.Severity.REVIEW);
    }

    private static Counts counts(List<DirectCall> calls, List<TransitiveExposure> exposures) {
        var statuses = new EnumMap<Status, Integer>(Status.class);
        var affected = new HashSet<RepositoryId>();
        int exposed = 0;
        for (DirectCall call : calls) {
            statuses.merge(call.comparison().status(), 1, Integer::sum);
            if (exposedRegression(call)) {
                exposed++;
                affected.add(call.baselineCall().id().workflow().repository());
            }
        }
        int skipped = statuses.getOrDefault(Status.NOT_APPLICABLE, 0);
        long transitiveRepositories = exposures.stream().map(exposure -> exposure.workflow().repository()).distinct().count();
        return new Counts(calls.size() - skipped, statuses.getOrDefault(Status.REGRESSION, 0),
                statuses.getOrDefault(Status.PREEXISTING_FAILURE, 0), statuses.getOrDefault(Status.STATIC_PASS, 0),
                statuses.getOrDefault(Status.NEEDS_REVIEW, 0), skipped, exposed, affected.size(), exposures.size(), (int) transitiveRepositories);
    }

    private static List<RepositoryImpact> repositoryImpact(List<DirectCall> calls, List<TransitiveExposure> exposures) {
        var impacts = new TreeMap<RepositoryId, RepositoryImpact>(DependencyGraph.REPOSITORY_ORDER);
        for (DirectCall call : calls) {
            var repo = call.baselineCall().id().workflow().repository();
            impacts.compute(repo, (id, previous) -> {
                var current = previous == null ? new RepositoryImpact(id, Status.NOT_APPLICABLE, 0, 0, 0) : previous;
                var status = call.comparison().status();
                return new RepositoryImpact(id, worst(current.primaryStatus(), status), current.directCalls() + 1,
                        current.exposedRegressions() + (exposedRegression(call) ? 1 : 0), current.transitiveWorkflows());
            });
        }
        for (TransitiveExposure exposure : exposures) {
            var repo = exposure.workflow().repository();
            impacts.compute(repo, (id, previous) -> {
                var current = previous == null ? new RepositoryImpact(id, Status.NOT_APPLICABLE, 0, 0, 0) : previous;
                return new RepositoryImpact(id, current.primaryStatus(), current.directCalls(),
                        current.exposedRegressions(), current.transitiveWorkflows() + 1);
            });
        }
        return List.copyOf(impacts.values());
    }

    private static Status worst(Status first, Status second) {
        return rank(first) >= rank(second) ? first : second;
    }

    private static int rank(Status status) {
        return switch (status) {
            case REGRESSION -> 4;
            case PREEXISTING_FAILURE -> 3;
            case NEEDS_REVIEW -> 2;
            case STATIC_PASS -> 1;
            case NOT_APPLICABLE -> 0;
        };
    }

    private static Diagnostic diagnostic(WorkflowLocator locator, ParseDiagnostic diagnostic) {
        return new Diagnostic(diagnostic.code(), diagnostic.severity().name(), Optional.of(locator.repository()),
                Optional.of(locator), diagnostic.sourceSpan(), diagnostic.message());
    }

    private static CallEvidence evidence(CallEdge edge) {
        return new CallEvidence(CallId.of(edge), edge.call().destination().literal(), edge.call().destination().kind(),
                edge.target(), edge.call().sourceSpan());
    }
}
