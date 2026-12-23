package dev.ripple.platform.snapshot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.ripple.domain.contract.ValueKind;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.SecretUsage;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;
import dev.ripple.platform.source.FixtureRepositorySource;
import dev.ripple.platform.workflow.GitHubWorkflowParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class GraphImporterTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final GraphImporter importer = new GraphImporter(new GitHubWorkflowParser());

    @Test
    void importsGoldenOrganizationAndPrintsConsumerEvidence() throws Exception {
        Path root = fixtureRoot();
        var source = new FixtureRepositorySource(root);
        var snapshot = importer.importSnapshot(source, source.demoSelection());
        JsonNode expected = JSON.readTree(root.resolve("expected/day3-graph.json").toFile());
        WorkflowLocator baseline = locator(expected.get("baseline"));
        WorkflowLocator candidate = locator(expected.get("candidate"));
        var graph = snapshot.graph();
        var traversal = graph.consumers(baseline, 20);
        var actual = JSON.createObjectNode();
        actual.put("nodes", graph.nodes().size());
        actual.put("edges", graph.edges().size());
        actual.put("unresolved", graph.unresolvedEdges().size());
        actual.set("baseline", expected.get("baseline"));
        actual.set("candidate", expected.get("candidate"));
        var direct = actual.putArray("directCalls");
        traversal.directCalls().forEach(edge -> direct.addObject()
                .put("repo", edge.caller().repository().id()).put("job", edge.call().jobId())
                .put("refKind", edge.call().destination().kind().name()));
        var consumers = actual.putArray("consumers");
        traversal.consumers().forEach(consumer -> {
            var node = consumers.addObject().put("repo", consumer.workflow().repository().id()).put("depth", consumer.depth());
            var path = node.putArray("path");
            path.add(consumer.workflow().repository().id());
            consumer.path().forEach(edge -> path.add(edge.target().orElseThrow().repository().id()));
        });
        var candidateConsumers = actual.putArray("candidateConsumers");
        graph.consumers(candidate, 20).consumers().forEach(consumer -> candidateConsumers.add(consumer.workflow().repository().id()));
        assertThat(actual).isEqualTo(expected);
        assertThat(snapshot.partial()).isFalse();
        assertThat(snapshot.selection()).hasSize(8);
        assertThat(snapshot.coverage().resolvedCalls()).isEqualTo(7);
        assertThat(snapshot.coverage().unresolvedReasons()).isEmpty();
        assertThat(snapshot.coverage().parserErrors()).isZero();
        assertThat(snapshot.coverage().parserWarnings()).isZero();
        assertThat(graph.nodes().get(baseline).parsed().contract().orElseThrow().inputs().get("java-version").required()).isFalse();
        assertThat(graph.nodes().get(candidate).parsed().contract().orElseThrow().inputs().get("java-version").required()).isTrue();
        assertThat(traversal.byRepository().get(repo("108")).transitiveWorkflows()).isEqualTo(1);
        assertThat(traversal.byRepository().get(repo("102")).directCalls()).isEqualTo(1);
        assertThat(traversal.truncated()).isFalse();
        System.out.println("Day 3 demo: " + graph.nodes().size() + " workflow revisions, " + graph.edges().size() + " call edges");
        traversal.consumers().forEach(consumer -> System.out.println(
                (consumer.direct() ? "DIRECT " : "TRANSITIVE ") + snapshot.repositories().get(consumer.workflow().repository()).name()
                        + " via " + consumer.path().stream().map(edge -> edge.call().jobId()).toList()));

        var repeated = importer.importSnapshot(source, source.demoSelection());
        assertThat(repeated.graph().nodes()).isEqualTo(graph.nodes());
        assertThat(repeated.graph().edges()).isEqualTo(graph.edges());
        assertThat(repeated.refs()).usingRecursiveFieldByFieldElementComparatorIgnoringFields("observedAt").containsExactlyElementsOf(snapshot.refs());
        assertThat(repeated.repositories()).isEqualTo(snapshot.repositories());
        assertThat(repeated.graph().consumers(baseline, 20)).isEqualTo(traversal);
        assertThat(repeated.id()).isNotEqualTo(snapshot.id());
    }

    @Test
    void preservesCyclesDiamondPathsParallelCallsAndUnresolvedEvidence() throws Exception {
        var source = new FixtureRepositorySource(fixtureRoot().resolve("graph-cases"));
        var snapshot = importer.importSnapshot(source, source.demoSelection());
        var graph = snapshot.graph();
        WorkflowLocator baseline = target(snapshot, "201", "v1", "build.yml");
        var traversal = graph.consumers(baseline, 20);
        assertThat(traversal.directCalls()).hasSize(4);
        assertThat(traversal.consumers()).hasSize(4);
        var diamond = traversal.consumers().stream().filter(consumer -> consumer.workflow().path().value().endsWith("diamond.yml")).findFirst().orElseThrow();
        assertThat(diamond.depth()).isEqualTo(2);
        assertThat(diamond.path()).extracting(edge -> edge.call().jobId()).containsExactly("left", "alias");
        assertThat(graph.cycleEdges()).hasSize(1);
        assertThat(snapshot.diagnostics()).extracting(GraphSnapshot.ImportDiagnostic::code).contains("CYCLE", "INACCESSIBLE", "RATE_LIMITED");
        assertThat(graph.unresolvedEdges()).extracting(edge -> edge.unresolvedReason().orElseThrow())
                .containsExactlyInAnyOrder("OUT_OF_SCOPE", "MISSING_REPOSITORY", "INACCESSIBLE", "MISSING_REF", "MISSING_WORKFLOW", "DYNAMIC_WORKFLOW_REFERENCE", "RATE_LIMITED");
        assertThat(graph.edges().stream().filter(edge -> edge.call().jobId().equals("unknown")).findFirst().orElseThrow().call())
                .satisfies(call -> {
                    assertThat(call.suppliedInputs().get("java-version").kind()).isEqualTo(ValueKind.EXPRESSION);
                    assertThat(call.secrets().mode()).isEqualTo(SecretUsage.Mode.INHERIT);
                });
        assertThat(graph.consumers(baseline, 1).consumers()).hasSize(3);
        assertThat(graph.consumers(baseline, 1).truncated()).isTrue();
        assertThat(graph.consumers(baseline, 2).truncated()).isFalse();
        assertThat(snapshot.partial()).isTrue();
        assertThat(snapshot.coverage().unresolvedReasons()).containsEntry("INACCESSIBLE", 1).containsEntry("RATE_LIMITED", 1);
        assertThat(snapshot.coverage().importDiagnostics()).containsEntry("INACCESSIBLE", 1).containsEntry("RATE_LIMITED", 1);
        assertThat(graph.unresolvedEdges().stream().filter(edge -> edge.call().jobId().equals("missing-path")).findFirst().orElseThrow().referencedLocator()).isPresent();
        System.out.println("Unresolved demo calls: " + graph.unresolvedEdges().stream().map(edge -> edge.unresolvedReason().orElseThrow()).toList());
    }

    @Test
    void cachesResolutionsInventoriesAndDocumentsPerImport() throws Exception {
        var source = spy(new FixtureRepositorySource(fixtureRoot()));
        var selection = new java.util.HashMap<>(source.demoSelection());
        selection.put(repo("101"), List.of("v1", "candidate", "main", "v1"));
        var snapshot = importer.importSnapshot(source, selection);
        var scope = selection.keySet();
        WorkflowLocator baseline = target(snapshot, "101", "v1", "build.yml");
        WorkflowLocator candidate = target(snapshot, "101", "candidate", "build.yml");
        verify(source, times(1)).resolve(scope, repo("101"), "v1");
        verify(source, times(1)).listWorkflows(scope, repo("101"), candidate.commit());
        verify(source, times(1)).readWorkflow(scope, baseline);
        verify(source, times(1)).readWorkflow(scope, candidate);
        assertThat(snapshot.graph().nodes()).hasSize(9);
        assertThat(snapshot.graph().edges()).hasSize(7);
    }

    @Test
    void movingSymbolicRefChangesNewSnapshotButShaPinAndPriorSnapshotStayStable(@TempDir Path temp) throws Exception {
        copyFixtures(fixtureRoot(), temp);
        var source = new FixtureRepositorySource(temp);
        var prior = importer.importSnapshot(source, source.demoSelection());
        WorkflowLocator baseline = target(prior, "101", "v1", "build.yml");
        WorkflowLocator candidate = target(prior, "101", "candidate", "build.yml");
        var manifest = JSON.readTree(temp.resolve("org-manifest.json").toFile());
        ((ObjectNode) manifest.get("repositories").get(0).get("tags")).put("v1", candidate.commit().value());
        JSON.writeValue(temp.resolve("org-manifest.json").toFile(), manifest);
        var updatedSource = new FixtureRepositorySource(temp);
        var updated = importer.importSnapshot(updatedSource, updatedSource.demoSelection());
        assertThat(prior.graph().incoming(baseline)).hasSize(6);
        assertThat(updated.graph().incoming(baseline)).hasSize(1);
        assertThat(updated.graph().incoming(baseline).getFirst().caller().repository()).isEqualTo(repo("106"));
        assertThat(updated.graph().incoming(candidate)).hasSize(5);
        assertThat(target(updated, "101", "v1", "build.yml")).isEqualTo(candidate);
    }

    @Test
    void boundsExpansionDepthAndDocumentsWithoutInventingTargets() throws Exception {
        var source = new FixtureRepositorySource(fixtureRoot());
        var selection = Map.of(repo("101"), List.of("candidate"), repo("102"), List.of("main"));
        var shallow = importer.importSnapshot(source, selection, limits(10, 10, 0, 1_000_000));
        assertThat(shallow.graph().nodes()).hasSize(2);
        assertThat(shallow.graph().unresolvedEdges()).singleElement().satisfies(edge ->
                assertThat(edge.unresolvedReason()).contains("LIMIT_EXCEEDED"));
        var deep = importer.importSnapshot(source, selection, limits(10, 10, 1, 1_000_000));
        assertThat(deep.graph().nodes()).hasSize(3);
        assertThat(deep.graph().unresolvedEdges()).isEmpty();
        var capped = importer.importSnapshot(source, selection, limits(2, 10, 1, 1_000_000));
        assertThat(capped.graph().nodes()).hasSize(2);
        assertThat(capped.diagnostics()).extracting(GraphSnapshot.ImportDiagnostic::code).contains("NODE_LIMIT");
        assertThat(capped.graph().unresolvedEdges()).hasSize(1);
    }

    @Test
    void boundsEdgesBytesAndTimeAndValidatesScopeLimit() throws Exception {
        var source = new FixtureRepositorySource(fixtureRoot());
        var edgeLimited = importer.importSnapshot(source, source.demoSelection(), limits(20, 2, 20, 1_000_000));
        assertThat(edgeLimited.graph().edges()).hasSize(2);
        assertThat(edgeLimited.diagnostics()).extracting(GraphSnapshot.ImportDiagnostic::code).contains("EDGE_LIMIT");
        var byteLimited = importer.importSnapshot(source, source.demoSelection(), limits(20, 20, 20, 1));
        assertThat(byteLimited.graph().nodes()).isEmpty();
        assertThat(byteLimited.partial()).isTrue();
        var timed = importer.importSnapshot(source, source.demoSelection(), new GraphImportLimits(20, 20, 20, 20, 1_000_000, Duration.ofNanos(1)));
        assertThat(timed.diagnostics()).extracting(GraphSnapshot.ImportDiagnostic::code).contains("TIME_LIMIT");
        assertThatThrownBy(() -> importer.importSnapshot(source, source.demoSelection(),
                new GraphImportLimits(1, 20, 20, 20, 1_000_000, Duration.ofSeconds(1))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void leavesOutOfScopeTargetsUnresolvedAndRetainsMissingSelection() throws Exception {
        var source = new FixtureRepositorySource(fixtureRoot());
        var snapshot = importer.importSnapshot(source, Map.of(repo("102"), List.of("main"), repo("999"), List.of("main")));
        assertThat(snapshot.graph().nodes()).hasSize(1);
        assertThat(snapshot.graph().unresolvedEdges()).singleElement().satisfies(edge ->
                assertThat(edge.unresolvedReason()).contains("OUT_OF_SCOPE"));
        assertThat(snapshot.diagnostics()).extracting(GraphSnapshot.ImportDiagnostic::code).containsExactly("MISSING_REPOSITORY");
    }

    private static GraphImportLimits limits(int nodes, int edges, int depth, long bytes) {
        return new GraphImportLimits(20, nodes, edges, depth, bytes, Duration.ofSeconds(10));
    }

    private static WorkflowLocator locator(JsonNode node) {
        return new WorkflowLocator(repo(node.get("repo").asText()), new WorkflowPath(node.get("path").asText()),
                new CommitSha(node.get("commit").asText()));
    }

    private static WorkflowLocator target(GraphSnapshot snapshot, String id, String ref, String file) {
        var sha = snapshot.refs().stream().filter(observation -> observation.repository().equals(repo(id)) && observation.ref().equals(ref))
                .findFirst().orElseThrow().resolution().value().orElseThrow();
        return new WorkflowLocator(repo(id), new WorkflowPath(".github/workflows/" + file), sha);
    }

    private static RepositoryId repo(String id) { return new RepositoryId("github", id); }

    private static Path fixtureRoot() throws Exception {
        return Path.of(GraphImporterTest.class.getResource("/fixtures/org-manifest.json").toURI()).getParent();
    }

    private static void copyFixtures(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : paths.toList()) {
                Path destination = to.resolve(from.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(destination);
                } else {
                    Files.copy(path, destination);
                }
            }
        }
    }
}
