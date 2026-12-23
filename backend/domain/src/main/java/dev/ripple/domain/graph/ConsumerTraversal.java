package dev.ripple.domain.graph;

import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Reverse traversal evidence. Each path starts at the consumer and ends at the selected target. */
public record ConsumerTraversal(List<Consumer> consumers, List<CallEdge> directCalls, boolean truncated) {
    public ConsumerTraversal {
        consumers = List.copyOf(consumers);
        directCalls = List.copyOf(directCalls);
    }

    public record Consumer(WorkflowLocator workflow, List<CallEdge> path) {
        public Consumer {
            path = List.copyOf(path);
        }
        public int depth() { return path.size(); }
        public boolean direct() { return depth() == 1; }
    }

    public record RepositoryCounts(int directWorkflows, int transitiveWorkflows, int directCalls) {}

    public Map<RepositoryId, RepositoryCounts> byRepository() {
        var counts = new TreeMap<RepositoryId, RepositoryCounts>(DependencyGraph.REPOSITORY_ORDER);
        for (Consumer consumer : consumers) {
            counts.compute(consumer.workflow().repository(), (repository, previous) -> {
                var current = previous == null ? new RepositoryCounts(0, 0, 0) : previous;
                return new RepositoryCounts(current.directWorkflows() + (consumer.direct() ? 1 : 0),
                        current.transitiveWorkflows() + (consumer.direct() ? 0 : 1), current.directCalls());
            });
        }
        for (CallEdge edge : directCalls) {
            counts.compute(edge.caller().repository(), (repository, previous) -> {
                var current = previous == null ? new RepositoryCounts(0, 0, 0) : previous;
                return new RepositoryCounts(current.directWorkflows(), current.transitiveWorkflows(), current.directCalls() + 1);
            });
        }
        return Collections.unmodifiableMap(counts);
    }
}
