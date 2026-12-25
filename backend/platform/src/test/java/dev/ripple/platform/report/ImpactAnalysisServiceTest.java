package dev.ripple.platform.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.ripple.domain.analysis.AnalysisRequest;
import dev.ripple.domain.analysis.CallId;
import dev.ripple.domain.analysis.ImpactReport;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;
import dev.ripple.platform.snapshot.GraphImporter;
import dev.ripple.platform.snapshot.GraphSnapshot;
import dev.ripple.platform.source.FixtureRepositorySource;
import dev.ripple.platform.workflow.GitHubWorkflowParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static dev.ripple.domain.analysis.AnalysisRequest.Scenario.*;
import static dev.ripple.domain.analysis.CompatibilityAnalyzer.Status.*;
import static dev.ripple.domain.analysis.Finding.Code.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class ImpactAnalysisServiceTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final GraphImporter importer = new GraphImporter(new GitHubWorkflowParser());
    private final ImpactAnalysisService service = new ImpactAnalysisService();

    @Test
    void matchesCompleteIndependentlySpecifiedGoldenReportAndStableHashes() throws Exception {
        Path root = fixtures();
        var source = new FixtureRepositorySource(root);
        var snapshot = importer.importSnapshot(source, source.demoSelection());
        var request = exposure(snapshot, "101");
        var document = service.analyze(snapshot, request);
        var actual = (ObjectNode) JSON.readTree(document.toJson());
        actual.remove(List.of("snapshotId", "analysisKey"));
        assertThat(actual).isEqualTo(JSON.readTree(root.resolve("expected/analysis/day4-impact.json").toFile()));
        assertThat(service.analyze(snapshot, request)).isEqualTo(document);

        var refreshed = importer.importSnapshot(source, source.demoSelection());
        var another = service.analyze(refreshed, exposure(refreshed, "101"));
        assertThat(another.normalizedResultHash()).isEqualTo(document.normalizedResultHash());
        assertThat(another.analysisKey()).isNotEqualTo(document.analysisKey());
        assertThatThrownBy(() -> service.analyze(refreshed, request)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void independentlyExercisesPassingUncertainAndPreexistingCallsWithCoverage() throws Exception {
        var source = new FixtureRepositorySource(fixtures().resolve("analysis-cases"));
        var snapshot = importer.importSnapshot(source, source.demoSelection());
        var document = service.analyze(snapshot, exposure(snapshot, "301"));
        var report = document.report();
        assertThat(report.behaviorChanges()).isEmpty();
        assertThat(report.calls()).extracting(call -> call.baselineCall().id().job(), call -> call.comparison().status())
                .containsExactly(tuple("inherited", NEEDS_REVIEW), tuple("known-regression", REGRESSION),
                        tuple("passing", STATIC_PASS), tuple("preexisting", PREEXISTING_FAILURE), tuple("uncertain-baseline", NEEDS_REVIEW));
        assertThat(report.counts()).isEqualTo(new ImpactReport.Counts(5, 1, 1, 1, 2, 0, 1, 1, 0, 0));
        assertThat(report.calls().get(0).comparison().candidate()).extracting(finding -> finding.code())
                .containsExactly(INPUT_VALUE_UNKNOWN, SECRET_NAMES_UNKNOWN);
        assertThat(report.calls().get(3).comparison().baseline()).extracting(finding -> finding.code())
                .containsExactly(INPUT_TYPE_MISMATCH);
        assertThat(report.calls().get(3).comparison().candidateOnlyFailures()).extracting(finding -> finding.code())
                .containsExactly(MISSING_REQUIRED_SECRET);
        assertThat(report.calls().get(4).comparison().candidate()).extracting(finding -> finding.code())
                .containsExactly(INPUT_VALUE_UNKNOWN, MISSING_REQUIRED_SECRET);
        assertThat(report.coverage().unresolvedCalls()).singleElement().satisfies(call -> {
            assertThat(call.call().id().job()).isEqualTo("missing");
            assertThat(call.reason()).isEqualTo("MISSING_REPOSITORY");
        });
        assertThat(report.coverage().resolvedCalls()).isEqualTo(6);
        assertThat(report.coverage().partial()).isTrue();
        assertThat(document.toJson()).doesNotContain("DEMO_CREDENTIAL", "inputs.version");
    }

    @Test
    void analysisKeyIncludesScenarioRefSelectionAndEligibleCallsInCanonicalOrder() throws Exception {
        var source = new FixtureRepositorySource(fixtures());
        var snapshot = importer.importSnapshot(source, source.demoSelection());
        var exposure = exposure(snapshot, "101");
        var base = service.analyze(snapshot, exposure);
        var noMove = service.analyze(snapshot, new AnalysisRequest(snapshot.id(), exposure.baseline(), exposure.candidate(),
                EXPOSURE_ONLY, Set.of(), Set.of()));
        assertThat(noMove.analysisKey()).isNotEqualTo(base.analysisKey());
        assertThat(noMove.normalizedResultHash()).isNotEqualTo(base.normalizedResultHash());

        var ids = base.report().calls().stream().map(call -> call.baselineCall().id()).limit(2).toList();
        var forward = new LinkedHashSet<CallId>(ids);
        var backward = new LinkedHashSet<CallId>(ids.reversed());
        var upgrade = service.analyze(snapshot, new AnalysisRequest(snapshot.id(), exposure.baseline(), exposure.candidate(),
                PROPOSED_UPGRADE, forward, Set.of()));
        assertThat(upgrade).isEqualTo(service.analyze(snapshot, new AnalysisRequest(snapshot.id(), exposure.baseline(),
                exposure.candidate(), PROPOSED_UPGRADE, backward, Set.of())));
        assertThat(upgrade.analysisKey()).isNotEqualTo(base.analysisKey());
        assertThat(upgrade.analysisKey()).isNotEqualTo(service.analyze(snapshot, new AnalysisRequest(snapshot.id(),
                exposure.baseline(), exposure.candidate(), PROPOSED_UPGRADE, Set.of(ids.getFirst()), Set.of())).analysisKey());
    }

    private static AnalysisRequest exposure(GraphSnapshot snapshot, String id) {
        return new AnalysisRequest(snapshot.id(), locator(snapshot, id, "v1"), locator(snapshot, id, "candidate"),
                EXPOSURE_ONLY, Set.of(), Set.of("v1"));
    }

    private static WorkflowLocator locator(GraphSnapshot snapshot, String id, String ref) {
        var repo = new RepositoryId("github", id);
        var sha = snapshot.refs().stream().filter(observed -> observed.repository().equals(repo) && observed.ref().equals(ref))
                .findFirst().orElseThrow().resolution().value().orElseThrow();
        return new WorkflowLocator(repo, new WorkflowPath(".github/workflows/build.yml"), sha);
    }

    private static Path fixtures() throws Exception {
        return Path.of(ImpactAnalysisServiceTest.class.getResource("/fixtures/org-manifest.json").toURI()).getParent();
    }
}
