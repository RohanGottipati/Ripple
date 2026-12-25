package dev.ripple.platform.workflow;

import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowBehaviorReaderTest {
    private static final WorkflowLocator WORKFLOW = new WorkflowLocator(new RepositoryId("github", "1"),
            new WorkflowPath(".github/workflows/build.yml"), new CommitSha("a".repeat(40)));
    private final GitHubWorkflowParser parser = new GitHubWorkflowParser();

    @Test
    void hashesJobsPermissionsAndOutputBindingsWithoutRetainingSource() {
        String baseline = """
                permissions:
                  contents: read
                on:
                  workflow_call:
                    outputs:
                      result:
                        value: ${{ jobs.build.outputs.first }}
                jobs:
                  build:
                    runs-on: ubuntu-latest
                    steps:
                      - run: echo example
                """;
        var original = parser.observe(WORKFLOW, baseline).behavior().orElseThrow();
        var changed = parser.observe(WORKFLOW, baseline.replace("contents: read", "contents: write")
                .replace("ubuntu-latest", "windows-latest").replace(".first", ".second")).behavior().orElseThrow();
        assertThat(original.sections().get("permissions")).isNotEqualTo(changed.sections().get("permissions"));
        assertThat(original.sections().get("jobs")).isNotEqualTo(changed.sections().get("jobs"));
        assertThat(original.outputBindings().get("result")).isNotEqualTo(changed.outputBindings().get("result"));
        assertThat(original.toString()).doesNotContain("ubuntu-latest", "echo example", "jobs.build.outputs");
    }

    @Test
    void ignoresCommentsMappingOrderAndContractOnlyEdits() {
        String baseline = """
                on: workflow_call
                jobs:
                  build:
                    runs-on: ubuntu-latest
                    steps:
                      - run: echo demo
                """;
        String equivalent = """
                name: Renamed workflow
                jobs:
                  build:
                    # This comment does not affect execution.
                    steps:
                      - run: echo demo
                    runs-on: ubuntu-latest
                on:
                  workflow_call:
                    inputs:
                      option:
                        type: boolean
                """;
        assertThat(parser.observe(WORKFLOW, baseline).behavior()).isEqualTo(parser.observe(WORKFLOW, equivalent).behavior());
        assertThat(parser.observe(WORKFLOW, baseline).parsed().contract()).isNotEqualTo(parser.observe(WORKFLOW, equivalent).parsed().contract());
    }
}
