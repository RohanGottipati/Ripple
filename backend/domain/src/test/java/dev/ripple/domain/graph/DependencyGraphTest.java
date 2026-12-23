package dev.ripple.domain.graph;

import dev.ripple.domain.workflow.CallSite;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.ParsedWorkflow;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.SecretUsage;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;
import dev.ripple.domain.workflow.WorkflowRef;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DependencyGraphTest {
    private static final RepositoryId REPO = new RepositoryId("github", "1");
    private static final CommitSha COMMIT = new CommitSha("a".repeat(40));

    @Test
    void deduplicatesIdenticalEdgesAndFreezesSortedIndexes() {
        var first = locator("a");
        var second = locator("b");
        var edge = CallEdge.resolved(call(second, first, "build"), first);
        var sourceNodes = new ArrayList<>(List.of(node(second), node(first), node(first)));
        var sourceEdges = new ArrayList<>(List.of(edge, edge));
        var graph = new DependencyGraph(sourceNodes, sourceEdges);
        sourceNodes.clear();
        sourceEdges.clear();
        assertThat(graph.nodes().keySet()).containsExactly(first, second);
        assertThat(graph.edges()).containsExactly(edge);
        assertThat(graph.incoming(first)).containsExactly(edge);
        assertThat(graph.outgoing(second)).containsExactly(edge);
        assertThatThrownBy(() -> graph.edges().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> graph.nodes().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> graph.incoming(first).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(graph.consumers(first, 0).truncated()).isTrue();
        assertThat(graph.consumers(first, 1).truncated()).isFalse();
    }

    @Test
    void unresolvedLocatorIsEvidenceButNotAConnectedNode() {
        var first = locator("a");
        var missing = locator("missing");
        var edge = CallEdge.unresolved(call(first, missing, "build"), missing, "MISSING_WORKFLOW");
        var graph = new DependencyGraph(List.of(node(first)), List.of(edge));
        assertThat(graph.unresolvedEdges()).containsExactly(edge);
        assertThat(graph.incoming(missing)).isEmpty();
        assertThat(edge.referencedLocator()).contains(missing);
        assertThatThrownBy(() -> new DependencyGraph(List.of(node(first)), List.of(CallEdge.resolved(edge.call(), missing))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void selfCycleIsRetainedWithoutReturningTargetAsItsOwnConsumer() {
        var self = locator("self");
        var edge = CallEdge.resolved(call(self, self, "self"), self);
        var graph = new DependencyGraph(List.of(node(self)), List.of(edge));
        assertThat(graph.cycleEdges()).containsExactly(edge);
        assertThat(graph.consumers(self, 2).consumers()).isEmpty();
        assertThat(graph.consumers(self, 2).truncated()).isFalse();
    }

    private static WorkflowLocator locator(String name) {
        return new WorkflowLocator(REPO, new WorkflowPath(".github/workflows/" + name + ".yml"), COMMIT);
    }

    private static WorkflowDefinition node(WorkflowLocator locator) {
        return new WorkflowDefinition(new ParsedWorkflow(locator, Optional.empty(), List.of(), List.of()), "hash");
    }

    private static CallSite call(WorkflowLocator caller, WorkflowLocator target, String jobId) {
        var ref = new WorkflowRef("./" + target.path().value(), WorkflowRef.Kind.SAME_COMMIT, Optional.empty(),
                Optional.of(target.path()), Optional.empty(), Optional.of(target), Optional.empty());
        return new CallSite(caller, jobId, ref, Map.of(), new SecretUsage(SecretUsage.Mode.NONE, Set.of()),
                Set.of(), false, Optional.empty());
    }
}
