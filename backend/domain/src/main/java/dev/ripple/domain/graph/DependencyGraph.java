package dev.ripple.domain.graph;

import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Immutable version-qualified graph with indexes for forward and reverse traversal. */
public final class DependencyGraph {
    public static final Comparator<RepositoryId> REPOSITORY_ORDER = Comparator
            .comparing(RepositoryId::provider).thenComparing(RepositoryId::id);
    public static final Comparator<WorkflowLocator> LOCATOR_ORDER = Comparator
            .comparing(WorkflowLocator::repository, REPOSITORY_ORDER)
            .thenComparing(locator -> locator.path().value())
            .thenComparing(locator -> locator.commit().value());
    private static final Comparator<CallEdge> EDGE_ORDER = Comparator
            .comparing(CallEdge::caller, LOCATOR_ORDER).thenComparing(edge -> edge.call().jobId());

    private final Map<WorkflowLocator, WorkflowDefinition> nodes;
    private final List<CallEdge> edges;
    private final Map<WorkflowLocator, List<CallEdge>> incoming;
    private final Map<WorkflowLocator, List<CallEdge>> outgoing;

    public DependencyGraph(Collection<WorkflowDefinition> definitions, Collection<CallEdge> edges) {
        var sortedNodes = new TreeMap<WorkflowLocator, WorkflowDefinition>(LOCATOR_ORDER);
        for (WorkflowDefinition definition : definitions) {
            var previous = sortedNodes.putIfAbsent(definition.locator(), definition);
            if (previous != null && !previous.equals(definition)) {
                throw new IllegalArgumentException("Conflicting definitions for the same workflow revision");
            }
        }
        this.nodes = Collections.unmodifiableMap(sortedNodes);
        var sortedEdges = new TreeMap<CallEdge, CallEdge>(EDGE_ORDER);
        for (CallEdge edge : edges) {
            if (!nodes.containsKey(edge.caller()) || edge.target().filter(target -> !nodes.containsKey(target)).isPresent()) {
                throw new IllegalArgumentException("Observed edges must reference graph nodes");
            }
            var previous = sortedEdges.putIfAbsent(edge, edge);
            if (previous != null && !previous.equals(edge)) {
                throw new IllegalArgumentException("Conflicting edges for the same call site");
            }
        }
        this.edges = List.copyOf(sortedEdges.values());
        var reverse = new HashMap<WorkflowLocator, List<CallEdge>>();
        var forward = new HashMap<WorkflowLocator, List<CallEdge>>();
        for (CallEdge edge : this.edges) {
            forward.computeIfAbsent(edge.caller(), ignored -> new ArrayList<>()).add(edge);
            edge.target().ifPresent(target -> reverse.computeIfAbsent(target, ignored -> new ArrayList<>()).add(edge));
        }
        incoming = freeze(reverse);
        outgoing = freeze(forward);
    }

    private static Map<WorkflowLocator, List<CallEdge>> freeze(Map<WorkflowLocator, List<CallEdge>> index) {
        index.replaceAll((key, value) -> List.copyOf(value));
        return Map.copyOf(index);
    }

    public Map<WorkflowLocator, WorkflowDefinition> nodes() { return nodes; }
    public List<CallEdge> edges() { return edges; }
    public List<CallEdge> incoming(WorkflowLocator locator) { return incoming.getOrDefault(locator, List.of()); }
    public List<CallEdge> outgoing(WorkflowLocator locator) { return outgoing.getOrDefault(locator, List.of()); }
    public List<CallEdge> unresolvedEdges() { return edges.stream().filter(edge -> edge.target().isEmpty()).toList(); }

    /** Breadth-first search visits each revision once, with one deterministic shortest path per caller. */
    public ConsumerTraversal consumers(WorkflowLocator target, int maxDepth) {
        if (!nodes.containsKey(target) || maxDepth < 0) {
            throw new IllegalArgumentException("Expected a discovered target and nonnegative traversal depth");
        }
        var visited = new HashSet<WorkflowLocator>();
        var queue = new ArrayDeque<ConsumerTraversal.Consumer>();
        var results = new ArrayList<ConsumerTraversal.Consumer>();
        var boundary = new HashSet<WorkflowLocator>();
        visited.add(target);
        queue.add(new ConsumerTraversal.Consumer(target, List.of()));
        while (!queue.isEmpty()) {
            var current = queue.remove();
            for (CallEdge edge : incoming(current.workflow())) {
                if (current.path().size() == maxDepth) {
                    boundary.add(edge.caller());
                } else if (visited.add(edge.caller())) {
                    var path = new ArrayList<CallEdge>();
                    path.add(edge);
                    path.addAll(current.path());
                    var consumer = new ConsumerTraversal.Consumer(edge.caller(), path);
                    results.add(consumer);
                    queue.add(consumer);
                }
            }
        }
        boundary.removeAll(visited);
        results.sort(Comparator.comparingInt(ConsumerTraversal.Consumer::depth)
                .thenComparing(ConsumerTraversal.Consumer::workflow, LOCATOR_ORDER));
        return new ConsumerTraversal(results, maxDepth == 0 ? List.of() : incoming(target), !boundary.isEmpty());
    }

    /** Iterative depth-first search records back edges as cycle evidence, in deterministic order. */
    public List<CallEdge> cycleEdges() {
        Set<WorkflowLocator> visited = new HashSet<>();
        Set<WorkflowLocator> active = new HashSet<>();
        var cycles = new ArrayList<CallEdge>();
        var stack = new ArrayDeque<Frame>();
        for (WorkflowLocator start : nodes.keySet()) {
            if (!visited.add(start)) {
                continue;
            }
            active.add(start);
            stack.push(new Frame(start, outgoing(start).iterator()));
            while (!stack.isEmpty()) {
                Frame frame = stack.peek();
                if (!frame.edges().hasNext()) {
                    active.remove(stack.pop().workflow());
                    continue;
                }
                CallEdge edge = frame.edges().next();
                if (edge.target().isEmpty()) {
                    continue;
                }
                WorkflowLocator next = edge.target().orElseThrow();
                if (active.contains(next)) {
                    cycles.add(edge);
                } else if (visited.add(next)) {
                    active.add(next);
                    stack.push(new Frame(next, outgoing(next).iterator()));
                }
            }
        }
        return cycles.stream().sorted(EDGE_ORDER).toList();
    }

    private record Frame(WorkflowLocator workflow, Iterator<CallEdge> edges) {}
}
