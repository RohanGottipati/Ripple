package dev.ripple.platform.snapshot;

import dev.ripple.domain.graph.DependencyGraph;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.ParseDiagnostic;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.platform.source.RepositoryRef;
import dev.ripple.platform.source.SourceResult;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/** An immutable, scoped observation of workflow revisions and dependency evidence. */
public record GraphSnapshot(UUID id, Instant observedAt, String parserVersion, String resolverVersion,
                            Map<RepositoryId, List<String>> selection, Map<RepositoryId, RepositoryRef> repositories,
                            DependencyGraph graph,
                            List<RefObservation> refs, List<ImportDiagnostic> diagnostics) {
    public GraphSnapshot {
        var sorted = new TreeMap<RepositoryId, List<String>>(DependencyGraph.REPOSITORY_ORDER);
        selection.forEach((repository, values) -> sorted.put(repository, List.copyOf(values)));
        selection = Collections.unmodifiableMap(sorted);
        var inventory = new TreeMap<RepositoryId, RepositoryRef>(DependencyGraph.REPOSITORY_ORDER);
        inventory.putAll(repositories);
        repositories = Collections.unmodifiableMap(inventory);
        refs = List.copyOf(refs);
        diagnostics = List.copyOf(diagnostics);
    }

    public record RefObservation(RepositoryId repository, String ref, Instant observedAt, SourceResult<CommitSha> resolution) {}

    public record ImportDiagnostic(String code, Optional<RepositoryId> repository,
                                   Optional<WorkflowLocator> workflow, String message) {}

    public record Coverage(int selectedRepositories, int observedRepositories, int workflowRevisions,
                           int resolvedCalls, Map<String, Integer> unresolvedReasons,
                           Map<String, Integer> importDiagnostics, long parserErrors, long parserWarnings) {}

    public Coverage coverage() {
        var unresolved = new TreeMap<String, Integer>();
        graph.unresolvedEdges().forEach(edge -> unresolved.merge(edge.unresolvedReason().orElseThrow(), 1, Integer::sum));
        var issues = new TreeMap<String, Integer>();
        diagnostics.forEach(diagnostic -> issues.merge(diagnostic.code(), 1, Integer::sum));
        var parserDiagnostics = graph.nodes().values().stream()
                .flatMap(definition -> definition.parsed().diagnostics().stream()).toList();
        long errors = parserDiagnostics.stream().filter(diagnostic -> diagnostic.severity() == ParseDiagnostic.Severity.ERROR).count();
        return new Coverage(selection.size(), repositories.size(), graph.nodes().size(),
                graph.edges().size() - graph.unresolvedEdges().size(), Collections.unmodifiableMap(unresolved),
                Collections.unmodifiableMap(issues), errors, parserDiagnostics.size() - errors);
    }

    public boolean partial() {
        return diagnostics.stream().anyMatch(diagnostic -> !diagnostic.code().equals("CYCLE"))
                || !graph.unresolvedEdges().isEmpty()
                || graph.nodes().values().stream().anyMatch(node -> !node.parsed().diagnostics().isEmpty());
    }
}
