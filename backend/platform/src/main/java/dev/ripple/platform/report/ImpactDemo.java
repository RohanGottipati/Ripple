package dev.ripple.platform.report;

import dev.ripple.domain.analysis.AnalysisRequest;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;
import dev.ripple.platform.snapshot.GraphImporter;
import dev.ripple.platform.snapshot.GraphSnapshot;
import dev.ripple.platform.source.FixtureRepositorySource;
import dev.ripple.platform.workflow.GitHubWorkflowParser;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;

/** Runs the fixture report without starting a web server. */
public final class ImpactDemo {
    private ImpactDemo() {}

    public static void run(Path root) throws IOException {
        var source = new FixtureRepositorySource(root);
        var snapshot = new GraphImporter(new GitHubWorkflowParser()).importSnapshot(source, source.demoSelection());
        var repository = snapshot.repositories().values().stream().filter(repo -> repo.name().equals("ripple-demo/platform"))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Demo fixture must include ripple-demo/platform"));
        var request = new AnalysisRequest(snapshot.id(), revision(snapshot, repository.id(), "v1"),
                revision(snapshot, repository.id(), "candidate"), AnalysisRequest.Scenario.EXPOSURE_ONLY, Set.of(), Set.of("v1"));
        System.out.println(new ImpactAnalysisService().analyze(snapshot, request).toJson());
    }

    private static WorkflowLocator revision(GraphSnapshot snapshot, RepositoryId repository, String ref) {
        var sha = snapshot.refs().stream().filter(observed -> observed.repository().equals(repository) && observed.ref().equals(ref))
                .flatMap(observed -> observed.resolution().value().stream()).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Demo fixture ref is unavailable: " + ref));
        return new WorkflowLocator(repository, new WorkflowPath(".github/workflows/build.yml"), sha);
    }
}
