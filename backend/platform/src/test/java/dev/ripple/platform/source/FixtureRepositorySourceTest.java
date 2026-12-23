package dev.ripple.platform.source;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static dev.ripple.platform.source.SourceResult.Status.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FixtureRepositorySourceTest {
    private static final RepositoryId PLATFORM = new RepositoryId("github", "101");
    private static final RepositoryId CATALOG = new RepositoryId("github", "102");
    private static final Set<RepositoryId> SCOPE = Set.of(PLATFORM);
    private static final WorkflowPath BUILD = new WorkflowPath(".github/workflows/build.yml");

    @Test
    void resolvesTagsBeforeBranchesAndReadsExactRevisions() throws Exception {
        var source = new FixtureRepositorySource(root());
        var baseline = source.resolve(SCOPE, PLATFORM, "v1").value().orElseThrow();
        var candidate = source.resolve(SCOPE, PLATFORM, "main").value().orElseThrow();
        assertThat(baseline).isNotEqualTo(candidate);
        assertThat(source.resolve(SCOPE, PLATFORM, baseline.value().toUpperCase(java.util.Locale.ROOT)).value()).contains(baseline);
        assertThat(source.repository(SCOPE, "RIPPLE-DEMO/PLATFORM").value().orElseThrow().name()).isEqualTo("ripple-demo/platform");
        assertThat(source.listWorkflows(SCOPE, PLATFORM, baseline).value()).contains(List.of(BUILD));
        assertThat(source.readWorkflow(SCOPE, new WorkflowLocator(PLATFORM, BUILD, baseline)).value()).isPresent();
    }

    @Test
    void scopeAndMissingResultsAreExplicitForEveryReadOperation() throws Exception {
        var source = new FixtureRepositorySource(root());
        var baseline = source.resolve(SCOPE, PLATFORM, "v1").value().orElseThrow();
        assertThat(source.repository(SCOPE, CATALOG).status()).isEqualTo(OUT_OF_SCOPE);
        assertThat(source.repository(SCOPE, "ripple-demo/catalog-api").status()).isEqualTo(OUT_OF_SCOPE);
        assertThat(source.resolve(SCOPE, CATALOG, "main").status()).isEqualTo(OUT_OF_SCOPE);
        assertThat(source.listWorkflows(SCOPE, CATALOG, baseline).status()).isEqualTo(OUT_OF_SCOPE);
        assertThat(source.readWorkflow(SCOPE, new WorkflowLocator(CATALOG, BUILD, baseline)).status()).isEqualTo(OUT_OF_SCOPE);
        assertThat(source.repository(SCOPE, "ripple-demo/absent").status()).isEqualTo(MISSING_REPOSITORY);
        assertThat(source.resolve(SCOPE, PLATFORM, "absent").status()).isEqualTo(MISSING_REF);
        assertThat(source.readWorkflow(SCOPE, new WorkflowLocator(PLATFORM, new WorkflowPath(".github/workflows/missing.yml"), baseline)).status()).isEqualTo(MISSING_WORKFLOW);
        assertThat(source.listWorkflows(SCOPE, PLATFORM, new CommitSha("0".repeat(40))).status()).isEqualTo(MISSING_REF);
    }

    @Test
    void rejectsEscapingAndCrossRepositorySymlinksAndBoundsFileSize(@TempDir Path temp) throws Exception {
        Path fixture = temp.resolve("fixtures");
        Files.createDirectories(fixture);
        Files.copy(root().resolve("org-manifest.json"), fixture.resolve("org-manifest.json"));
        var source = new FixtureRepositorySource(fixture);
        var commit = source.resolve(SCOPE, PLATFORM, "v1").value().orElseThrow();
        Path directory = fixture.resolve("repositories/platform").resolve(commit.value()).resolve(".github/workflows");
        Files.createDirectories(directory);
        Path outside = Files.writeString(temp.resolve("outside.yml"), "outside");
        Files.createSymbolicLink(directory.resolve("outside.yml"), outside);
        Path otherRepository = fixture.resolve("repositories/catalog-api/private.yml");
        Files.createDirectories(otherRepository.getParent());
        Files.writeString(otherRepository, "private");
        Files.createSymbolicLink(directory.resolve("cross-repo.yml"), otherRepository);
        for (String file : List.of("outside.yml", "cross-repo.yml")) {
            var path = new WorkflowPath(".github/workflows/" + file);
            assertThat(source.listWorkflows(SCOPE, PLATFORM, commit).value().orElseThrow()).contains(path);
            assertThat(source.readWorkflow(SCOPE, new WorkflowLocator(PLATFORM, path, commit)).status()).isEqualTo(INACCESSIBLE);
        }
        Files.write(directory.resolve("build.yml"), new byte[1024 * 1024 + 1]);
        assertThat(source.readWorkflow(SCOPE, new WorkflowLocator(PLATFORM, BUILD, commit)).status()).isEqualTo(LIMIT_EXCEEDED);
        Files.write(directory.resolve("build.yml"), new byte[]{(byte) 0xc3, (byte) 0x28});
        assertThat(source.readWorkflow(SCOPE, new WorkflowLocator(PLATFORM, BUILD, commit)).status()).isEqualTo(READ_ERROR);
    }

    @Test
    void rejectsManifestDirectoryTraversal(@TempDir Path temp) throws Exception {
        var mapper = new ObjectMapper();
        var manifest = mapper.readTree(root().resolve("org-manifest.json").toFile());
        ((ObjectNode) manifest.get("repositories").get(0)).put("directory", "../outside");
        mapper.writeValue(temp.resolve("org-manifest.json").toFile(), manifest);
        assertThatThrownBy(() -> new FixtureRepositorySource(temp)).isInstanceOf(IllegalArgumentException.class);
    }

    private static Path root() throws Exception {
        return Path.of(FixtureRepositorySourceTest.class.getResource("/fixtures/org-manifest.json").toURI()).getParent();
    }
}
