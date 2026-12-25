package dev.ripple.domain.analysis;

import dev.ripple.domain.contract.InputSpec;
import dev.ripple.domain.contract.InputType;
import dev.ripple.domain.contract.WorkflowContract;
import dev.ripple.domain.graph.CallEdge;
import dev.ripple.domain.graph.DependencyGraph;
import dev.ripple.domain.graph.WorkflowDefinition;
import dev.ripple.domain.workflow.CallSite;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.ParsedWorkflow;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.SecretUsage;
import dev.ripple.domain.workflow.WorkflowBehavior;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;
import dev.ripple.domain.workflow.WorkflowRef;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static dev.ripple.domain.analysis.AnalysisRequest.Scenario.*;
import static dev.ripple.domain.analysis.CompatibilityAnalyzer.Status.*;
import static dev.ripple.domain.analysis.ImpactReport.Exposure.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class ImpactAnalyzerTest {
    private static final WorkflowLocator A = locator("1", "build", "a");
    private static final WorkflowLocator B = locator("1", "build", "b");
    private static final UUID SNAPSHOT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final WorkflowBehavior SAME_BEHAVIOR = new WorkflowBehavior(Map.of("jobs", "same"), Map.of());
    private final ImpactAnalyzer analyzer = new ImpactAnalyzer();

    @Test
    void modelsOnlySelectedRefsAndExplicitUpgradesAsExposed() {
        var pinned = edge(locator("2", "ci", "a"), A, "pinned", WorkflowRef.Kind.SHA, A.commit().value());
        var moving = edge(locator("3", "ci", "a"), A, "moving", WorkflowRef.Kind.REF_LITERAL, "v1");
        var unmoved = edge(locator("4", "ci", "a"), A, "unmoved", WorkflowRef.Kind.REF_LITERAL, "stable");
        var deepPinned = edge(locator("5", "ci", "a"), pinned.caller(), "wrapper", WorkflowRef.Kind.REF_LITERAL, "main");
        var deepMoving = edge(locator("6", "ci", "a"), moving.caller(), "wrapper", WorkflowRef.Kind.REF_LITERAL, "main");
        var graph = graph(List.of(pinned, moving, unmoved, deepPinned, deepMoving));
        var report = analyze(graph, EXPOSURE_ONLY, Set.of(), Set.of("v1"));
        assertThat(report.calls()).extracting(ImpactReport.DirectCall::exposure, call -> call.comparison().status())
                .containsExactly(tuple(PINNED, REGRESSION), tuple(MOVING_REF, REGRESSION), tuple(UNMOVED_REF, REGRESSION));
        assertThat(report.counts().exposedRegressions()).isEqualTo(1);
        assertThat(report.transitiveExposures()).singleElement().satisfies(exposure -> {
            assertThat(exposure.workflow()).isEqualTo(deepMoving.caller());
            assertThat(exposure.upstreamRegression()).isEqualTo(CallId.of(moving));
            assertThat(exposure.path()).extracting(ImpactReport.CallEvidence::id).containsExactly(CallId.of(deepMoving), CallId.of(moving));
        });
        var upgrade = analyze(graph, PROPOSED_UPGRADE, Set.of(CallId.of(pinned)), Set.of());
        assertThat(upgrade.calls()).extracting(ImpactReport.DirectCall::exposure, call -> call.comparison().status())
                .containsExactly(tuple(EXPLICIT_UPGRADE, REGRESSION), tuple(UNSELECTED, NOT_APPLICABLE), tuple(UNSELECTED, NOT_APPLICABLE));
        assertThat(upgrade.counts().evaluated()).isEqualTo(1);
        assertThat(upgrade.transitiveExposures()).extracting(ImpactReport.TransitiveExposure::workflow).containsExactly(deepPinned.caller());
        assertThatThrownBy(() -> analyze(graph, PROPOSED_UPGRADE, Set.of(CallId.of(deepMoving)), Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pairsLocalCallsOnlyAtTheCandidateCommitAndFollowsObservedCandidateDependents() {
        var oldWrapper = locator("1", "wrapper", "a");
        var newWrapper = locator("1", "wrapper", "b");
        var oldJob = edge(oldWrapper, A, "local", WorkflowRef.Kind.SAME_COMMIT, "");
        var newJob = edge(newWrapper, B, "local", WorkflowRef.Kind.SAME_COMMIT, "");
        var oldConsumer = edge(locator("7", "ci", "a"), oldWrapper, "use-old", WorkflowRef.Kind.SHA, A.commit().value());
        var newConsumer = edge(locator("8", "ci", "b"), newWrapper, "use-new", WorkflowRef.Kind.SHA, B.commit().value());
        var graph = graph(List.of(oldJob, newJob, oldConsumer, newConsumer));
        assertThat(analyze(graph, EXPOSURE_ONLY, Set.of(), Set.of()).calls()).singleElement()
                .satisfies(call -> assertThat(call.comparison().status()).isEqualTo(NOT_APPLICABLE));
        var upgraded = analyze(graph, PROPOSED_UPGRADE, Set.of(CallId.of(oldJob)), Set.of());
        assertThat(upgraded.calls()).singleElement().satisfies(call -> {
            assertThat(call.exposure()).isEqualTo(LOCAL_REVISION_UPGRADE);
            assertThat(call.comparison().status()).isEqualTo(REGRESSION);
            assertThat(call.candidateCall().orElseThrow().id()).isEqualTo(CallId.of(newJob));
        });
        assertThat(upgraded.transitiveExposures()).extracting(ImpactReport.TransitiveExposure::workflow).containsExactly(newConsumer.caller());
        var missing = analyze(graph(List.of(oldJob, oldConsumer)), PROPOSED_UPGRADE, Set.of(CallId.of(oldJob)), Set.of());
        assertThat(missing.calls()).singleElement().satisfies(call -> {
            assertThat(call.comparison().status()).isEqualTo(NEEDS_REVIEW);
            assertThat(call.comparison().candidate()).extracting(Finding::code)
                    .containsExactly(Finding.Code.LOCAL_CANDIDATE_CALL_UNOBSERVED);
        });
        assertThat(missing.transitiveExposures()).isEmpty();
    }

    @Test
    void missingCandidateContractProducesReviewAndCoverageWithoutAContractDiff() {
        var caller = locator("2", "ci", "a");
        var graph = new DependencyGraph(List.of(workflow(A, Optional.of(contract(false)), SAME_BEHAVIOR),
                workflow(caller, Optional.empty(), SAME_BEHAVIOR)),
                List.of(edge(caller, A, "build", WorkflowRef.Kind.REF_LITERAL, "v1")));
        var report = analyze(graph, EXPOSURE_ONLY, Set.of(), Set.of("v1"));
        assertThat(report.changes()).isEmpty();
        assertThat(report.calls()).singleElement().satisfies(call -> {
            assertThat(call.comparison().status()).isEqualTo(NEEDS_REVIEW);
            assertThat(call.comparison().candidate()).extracting(Finding::code).containsExactly(Finding.Code.CONTRACT_UNAVAILABLE);
        });
        assertThat(report.coverage().diagnostics()).extracting(ImpactReport.Diagnostic::code)
                .containsExactly("WORKFLOW_REVISION_UNAVAILABLE");
    }

    @Test
    void changedOutputBindingRequiresReviewOnlyForCallersThatMayReadIt() {
        var reader = locator("2", "reader", "a");
        var other = locator("3", "other", "a");
        var original = edge(reader, A, "build", WorkflowRef.Kind.REF_LITERAL, "v1");
        var read = new CallSite(reader, "build", original.call().destination(), Map.of(),
                new SecretUsage(SecretUsage.Mode.NONE, Set.of()), Set.of("report"), false, Optional.empty());
        var contract = new WorkflowContract(Map.of(), Map.of(), Set.of("report"));
        var graph = new DependencyGraph(List.of(
                workflow(A, Optional.of(contract), new WorkflowBehavior(Map.of("jobs", "same"), Map.of("report", "before"))),
                workflow(B, Optional.of(contract), new WorkflowBehavior(Map.of("jobs", "same"), Map.of("report", "after"))),
                workflow(reader, Optional.empty(), SAME_BEHAVIOR), workflow(other, Optional.empty(), SAME_BEHAVIOR)),
                List.of(CallEdge.resolved(read, A), edge(other, A, "build", WorkflowRef.Kind.REF_LITERAL, "v1")));
        var report = analyze(graph, EXPOSURE_ONLY, Set.of(), Set.of("v1"));
        assertThat(report.behaviorChanges()).containsExactly(new ImpactReport.BehaviorChange(ImpactReport.BehaviorKind.OUTPUT_BINDING, "report"));
        assertThat(report.calls()).extracting(call -> call.comparison().status()).containsExactly(NEEDS_REVIEW, STATIC_PASS);
        assertThat(report.calls().getFirst().comparison().candidate()).extracting(Finding::code, Finding::field)
                .containsExactly(tuple(Finding.Code.OUTPUT_BINDING_CHANGED, "report"));
    }

    @Test
    void handlesCyclesAndReportsTruncationForLongExposureChains() {
        var root = locator("2", "wrapper", "a");
        var edges = new ArrayList<CallEdge>();
        edges.add(edge(root, A, "build", WorkflowRef.Kind.REF_LITERAL, "v1"));
        WorkflowLocator previous = root;
        for (int depth = 0; depth < 22; depth++) {
            WorkflowLocator caller = locator("3", "next-" + depth, "a");
            edges.add(edge(caller, previous, "build", WorkflowRef.Kind.REF_LITERAL, "main"));
            previous = caller;
        }
        edges.add(edge(root, previous, "cycle", WorkflowRef.Kind.REF_LITERAL, "main"));
        var report = analyze(graph(edges), EXPOSURE_ONLY, Set.of(), Set.of("v1"));
        assertThat(report.counts().transitiveWorkflows()).isEqualTo(19);
        assertThat(report.coverage().traversalTruncated()).isTrue();
        assertThat(report.coverage().partial()).isTrue();
    }

    private ImpactReport analyze(DependencyGraph graph, AnalysisRequest.Scenario scenario, Set<CallId> eligible, Set<String> moving) {
        return analyzer.analyze(new AnalysisRequest(SNAPSHOT, A, B, scenario, eligible, moving), graph, List.of(), List.of());
    }

    private static DependencyGraph graph(List<CallEdge> edges) {
        var nodes = new ArrayList<>(List.of(workflow(A, Optional.of(contract(false)), SAME_BEHAVIOR),
                workflow(B, Optional.of(contract(true)), SAME_BEHAVIOR)));
        edges.stream().flatMap(edge -> java.util.stream.Stream.of(edge.caller(), edge.target().orElseThrow()))
                .distinct().filter(locator -> !locator.equals(A) && !locator.equals(B))
                .forEach(locator -> nodes.add(workflow(locator, Optional.empty(), SAME_BEHAVIOR)));
        return new DependencyGraph(nodes, edges);
    }

    private static WorkflowDefinition workflow(WorkflowLocator locator, Optional<WorkflowContract> contract, WorkflowBehavior behavior) {
        return new WorkflowDefinition(new ParsedWorkflow(locator, contract, List.of(), List.of()), "source", Optional.of(behavior));
    }

    private static WorkflowContract contract(boolean required) {
        return new WorkflowContract(Map.of("java-version", new InputSpec("java-version", InputType.STRING, required, Optional.empty())),
                Map.of(), Set.of());
    }

    private static WorkflowLocator locator(String id, String file, String sha) {
        return new WorkflowLocator(new RepositoryId("github", id), new WorkflowPath(".github/workflows/" + file + ".yml"),
                new CommitSha(sha.repeat(40)));
    }

    private static CallEdge edge(WorkflowLocator caller, WorkflowLocator target, String job, WorkflowRef.Kind kind, String ref) {
        var destination = kind == WorkflowRef.Kind.SAME_COMMIT
                ? new WorkflowRef("./" + target.path().value(), kind, Optional.empty(), Optional.of(target.path()),
                        Optional.empty(), Optional.of(target), Optional.empty())
                : new WorkflowRef("demo/repo/" + target.path().value() + "@" + ref, kind, Optional.of("demo/repo"),
                        Optional.of(target.path()), Optional.of(ref), Optional.empty(), Optional.empty());
        var call = new CallSite(caller, job, destination, Map.of(), new SecretUsage(SecretUsage.Mode.NONE, Set.of()),
                Set.of(), false, Optional.empty());
        return CallEdge.resolved(call, target);
    }
}
