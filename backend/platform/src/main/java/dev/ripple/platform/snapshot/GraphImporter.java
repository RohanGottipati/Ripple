package dev.ripple.platform.snapshot;

import dev.ripple.domain.graph.CallEdge;
import dev.ripple.domain.graph.DependencyGraph;
import dev.ripple.domain.graph.WorkflowDefinition;
import dev.ripple.domain.workflow.CallSite;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowParser;
import dev.ripple.domain.workflow.WorkflowPath;
import dev.ripple.domain.workflow.WorkflowRef;
import dev.ripple.platform.source.RepositoryRef;
import dev.ripple.platform.source.RepositorySource;
import dev.ripple.platform.source.SourceResult;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import static dev.ripple.platform.source.SourceResult.Status.*;

/** Discovers immutable source revisions, then expands their calls breadth-first within scope. */
@Service
public final class GraphImporter {
    private static final String PARSER_VERSION = "workflow-parser-v2";
    private static final String RESOLVER_VERSION = "graph-resolver-v1";
    private final WorkflowParser parser;

    public GraphImporter(WorkflowParser parser) {
        this.parser = Objects.requireNonNull(parser);
    }

    public GraphSnapshot importSnapshot(RepositorySource source, Map<RepositoryId, List<String>> selection) {
        return importSnapshot(source, selection, GraphImportLimits.defaults());
    }

    public GraphSnapshot importSnapshot(RepositorySource source, Map<RepositoryId, List<String>> selection,
                                        GraphImportLimits limits) {
        var sorted = new TreeMap<RepositoryId, List<String>>(DependencyGraph.REPOSITORY_ORDER);
        selection.forEach((repository, refs) -> {
            if (refs.isEmpty() || refs.stream().anyMatch(ref -> ref == null || ref.isBlank())) {
                throw new IllegalArgumentException("Each selected repository needs at least one nonblank ref");
            }
            sorted.put(repository, refs.stream().distinct().sorted().toList());
        });
        if (sorted.isEmpty() || sorted.size() > limits.maxRepositories()
                || sorted.values().stream().mapToLong(List::size).sum() > limits.maxNodes()) {
            throw new IllegalArgumentException("Repository or initial ref selection is outside import limits");
        }
        return new Import(source, sorted, limits).run();
    }

    private record RefKey(RepositoryId repository, String ref) {}
    private record Pending(WorkflowDefinition definition, int depth) {}

    private final class Import {
        private final RepositorySource source;
        private final Map<RepositoryId, List<String>> selection;
        private final Set<RepositoryId> scope;
        private final GraphImportLimits limits;
        private final Instant observedAt = Instant.now();
        private final long start = System.nanoTime();
        private final Map<String, SourceResult<RepositoryRef>> names = new HashMap<>();
        private final Map<RefKey, GraphSnapshot.RefObservation> refs = new HashMap<>();
        private final Map<RepositoryId, RepositoryRef> repositories = new HashMap<>();
        private final Map<WorkflowLocator, SourceResult<WorkflowDefinition>> documents = new HashMap<>();
        private final Map<WorkflowLocator, WorkflowDefinition> nodes = new LinkedHashMap<>();
        private final ArrayDeque<Pending> pending = new ArrayDeque<>();
        private final List<CallEdge> edges = new ArrayList<>();
        private final List<GraphSnapshot.ImportDiagnostic> diagnostics = new ArrayList<>();
        private long sourceBytes;
        private boolean nodeLimitReported;
        private boolean timeLimitReported;
        private boolean byteLimitReported;

        Import(RepositorySource source, Map<RepositoryId, List<String>> selection, GraphImportLimits limits) {
            this.source = Objects.requireNonNull(source);
            this.selection = selection;
            this.scope = Set.copyOf(selection.keySet());
            this.limits = limits;
        }

        GraphSnapshot run() {
            seed();
            expand();
            expired();
            var graph = new DependencyGraph(nodes.values(), edges);
            for (CallEdge edge : graph.cycleEdges()) {
                diagnostic("CYCLE", edge.caller().repository(), edge.caller(),
                        "Cycle detected through job " + edge.call().jobId());
            }
            List<GraphSnapshot.RefObservation> observations = refs.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey(Comparator.comparing(RefKey::repository, DependencyGraph.REPOSITORY_ORDER)
                            .thenComparing(RefKey::ref)))
                    .map(Map.Entry::getValue)
                    .toList();
            return new GraphSnapshot(UUID.randomUUID(), observedAt, PARSER_VERSION, RESOLVER_VERSION,
                    selection, repositories, graph, observations, diagnostics);
        }

        private void seed() {
            for (var selected : selection.entrySet()) {
                if (expired()) {
                    return;
                }
                RepositoryId repository = selected.getKey();
                var metadata = source.repository(scope, repository);
                if (metadata.value().isEmpty()) {
                    diagnostic(metadata.status().name(), repository, null, "Selected repository is unavailable");
                    continue;
                }
                var known = metadata.value().orElseThrow();
                repositories.put(repository, known);
                names.put(known.name().toLowerCase(Locale.ROOT), metadata);
                Set<CommitSha> listed = new HashSet<>();
                for (String ref : selected.getValue()) {
                    if (expired()) {
                        return;
                    }
                    var revision = resolve(repository, ref);
                    if (revision.value().isEmpty()) {
                        diagnostic(revision.status().name(), repository, null, "Selected ref could not be resolved");
                        continue;
                    }
                    CommitSha commit = revision.value().orElseThrow();
                    if (!listed.add(commit)) {
                        continue;
                    }
                    if (expired()) {
                        return;
                    }
                    var inventory = source.listWorkflows(scope, repository, commit);
                    if (inventory.value().isEmpty()) {
                        diagnostic(inventory.status().name(), repository, null, "Workflow inventory is unavailable");
                        continue;
                    }
                    for (WorkflowPath path : inventory.value().orElseThrow().stream()
                            .distinct().sorted(Comparator.comparing(WorkflowPath::value)).toList()) {
                        var locator = new WorkflowLocator(repository, path, commit);
                        if (expired() || byteLimitReported || (!documents.containsKey(locator) && documentLimit())) {
                            return;
                        }
                        var document = discover(locator, 0);
                        if (document.value().isEmpty()) {
                            diagnostic(document.status().name(), repository, locator, "Workflow source is unavailable");
                        }
                    }
                }
            }
        }

        private void expand() {
            while (!pending.isEmpty() && !expired()) {
                Pending current = pending.remove();
                List<CallSite> calls = current.definition().parsed().calls().stream()
                        .sorted(Comparator.comparing(CallSite::jobId)).toList();
                for (CallSite call : calls) {
                    if (expired()) {
                        return;
                    }
                    if (edges.size() == limits.maxEdges()) {
                        diagnostic("EDGE_LIMIT", null, null, "Call edge limit reached; remaining calls were not expanded");
                        return;
                    }
                    edges.add(edge(call, current.depth() + 1));
                }
            }
        }

        private CallEdge edge(CallSite call, int depth) {
            WorkflowRef destination = call.destination();
            if (destination.kind() == WorkflowRef.Kind.UNRESOLVED) {
                return CallEdge.unresolved(call, destination.unresolvedReason().orElseThrow());
            }
            WorkflowLocator target;
            if (destination.kind() == WorkflowRef.Kind.SAME_COMMIT) {
                target = new WorkflowLocator(call.caller().repository(), destination.path().orElseThrow(), call.caller().commit());
            } else {
                String name = destination.repositoryName().orElseThrow().toLowerCase(Locale.ROOT);
                var repository = names.computeIfAbsent(name, key -> source.repository(scope, key));
                if (repository.value().isEmpty()) {
                    return CallEdge.unresolved(call, repository.status().name());
                }
                RepositoryId id = repository.value().orElseThrow().id();
                if (!scope.contains(id)) {
                    return CallEdge.unresolved(call, OUT_OF_SCOPE.name());
                }
                repositories.putIfAbsent(id, repository.value().orElseThrow());
                var resolution = resolve(id, destination.ref().orElseThrow());
                if (resolution.value().isEmpty()) {
                    return CallEdge.unresolved(call, resolution.status().name());
                }
                target = new WorkflowLocator(id, destination.path().orElseThrow(), resolution.value().orElseThrow());
            }
            var document = discover(target, depth);
            return document.value().isPresent() ? CallEdge.resolved(call, target)
                    : CallEdge.unresolved(call, target, document.status().name());
        }

        private SourceResult<CommitSha> resolve(RepositoryId repository, String ref) {
            RefKey key = new RefKey(repository, ref);
            var cached = refs.get(key);
            if (cached != null) {
                return cached.resolution();
            }
            if (expired()) {
                return SourceResult.failure(LIMIT_EXCEEDED);
            }
            var resolution = source.resolve(scope, repository, ref);
            refs.put(key, new GraphSnapshot.RefObservation(repository, ref, Instant.now(), resolution));
            return resolution;
        }

        private SourceResult<WorkflowDefinition> discover(WorkflowLocator locator, int depth) {
            var cached = documents.get(locator);
            if (cached != null) {
                return cached;
            }
            if (depth > limits.maxDepth() || expired() || documentLimit() || byteLimitReported) {
                return SourceResult.failure(LIMIT_EXCEEDED);
            }
            var document = source.readWorkflow(scope, locator);
            SourceResult<WorkflowDefinition> result;
            if (document.value().isEmpty()) {
                result = SourceResult.failure(document.status());
            } else {
                String text = document.value().orElseThrow();
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                if (bytes.length > limits.maxSourceBytes() - sourceBytes) {
                    diagnostic("SOURCE_LIMIT", null, null, "Aggregate workflow source byte limit reached");
                    byteLimitReported = true;
                    result = SourceResult.failure(LIMIT_EXCEEDED);
                } else if (expired()) {
                    result = SourceResult.failure(LIMIT_EXCEEDED);
                } else {
                    sourceBytes += bytes.length;
                    var observation = parser.observe(locator, text);
                    var definition = new WorkflowDefinition(observation.parsed(), sha256(bytes), observation.behavior());
                    nodes.put(locator, definition);
                    pending.add(new Pending(definition, depth));
                    result = SourceResult.found(definition);
                }
            }
            documents.put(locator, result);
            return result;
        }

        private boolean documentLimit() {
            if (documents.size() < limits.maxNodes()) {
                return false;
            }
            if (!nodeLimitReported) {
                diagnostic("NODE_LIMIT", null, null, "Workflow document limit reached");
                nodeLimitReported = true;
            }
            return true;
        }

        private boolean expired() {
            if (System.nanoTime() - start < limits.maxDuration().toNanos()) {
                return false;
            }
            if (!timeLimitReported) {
                diagnostic("TIME_LIMIT", null, null, "Import time limit reached");
                timeLimitReported = true;
            }
            return true;
        }

        private void diagnostic(String code, RepositoryId repository, WorkflowLocator workflow, String message) {
            diagnostics.add(new GraphSnapshot.ImportDiagnostic(code, Optional.ofNullable(repository),
                    Optional.ofNullable(workflow), message));
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
