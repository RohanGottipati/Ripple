package dev.ripple.platform.workflow;

import dev.ripple.domain.contract.InputValue;
import dev.ripple.domain.contract.ValueKind;
import dev.ripple.domain.workflow.CallSite;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.ParseDiagnostic;
import dev.ripple.domain.workflow.ParsedWorkflow;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.SecretUsage;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowParser;
import dev.ripple.domain.workflow.WorkflowPath;
import dev.ripple.domain.workflow.WorkflowRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowCallExtractionTest {
    private static final RepositoryId REPOSITORY = new RepositoryId("fixture", "catalog-api-1");
    private static final CommitSha COMMIT = new CommitSha("c".repeat(40));
    private static final WorkflowLocator CALLER = new WorkflowLocator(REPOSITORY,
            new WorkflowPath(".github/workflows/ci.yml"), COMMIT);
    private final WorkflowParser parser = new GitHubWorkflowParser();

    @Test
    void extractsJobLevelCallsAndIgnoresStepLevelActions() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  release:
                    uses: demo/platform/.github/workflows/build.yml@release/v1
                    with:
                      java-version: "21"
                  local:
                    uses: ./.github/workflows/local.yml
                  self:
                    uses: $/.github/workflows/local.yaml
                  ordinary:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v4
                      - uses: ./.github/actions/setup
                """);

        assertThat(parsed.diagnostics()).isEmpty();
        assertThat(parsed.calls()).extracting(CallSite::jobId).containsExactly("release", "local", "self");
        CallSite remote = call(parsed, "release");
        assertThat(remote.caller()).isEqualTo(CALLER);
        assertThat(remote.destination().literal()).isEqualTo("demo/platform/.github/workflows/build.yml@release/v1");
        assertThat(remote.destination().kind()).isEqualTo(WorkflowRef.Kind.REF_LITERAL);
        assertThat(remote.destination().repositoryName()).contains("demo/platform");
        assertThat(remote.destination().path()).contains(new WorkflowPath(".github/workflows/build.yml"));
        assertThat(remote.destination().ref()).contains("release/v1");
        assertThat(remote.destination().resolvedLocator()).isEmpty();
        assertThat(remote.suppliedInputs()).containsEntry("java-version", literal(ValueKind.STRING, "21"));
        assertThat(remote.sourceSpan().orElseThrow().startLine()).isEqualTo(4);
        assertThat(remote.secrets().mode()).isEqualTo(SecretUsage.Mode.NONE);

        assertThat(call(parsed, "local").destination().kind()).isEqualTo(WorkflowRef.Kind.SAME_COMMIT);
        assertThat(call(parsed, "local").destination().resolvedLocator()).contains(
                new WorkflowLocator(REPOSITORY, new WorkflowPath(".github/workflows/local.yml"), COMMIT));
        assertThat(call(parsed, "self").destination().resolvedLocator()).contains(
                new WorkflowLocator(REPOSITORY, new WorkflowPath(".github/workflows/local.yaml"), COMMIT));
    }

    @Test
    void recognizesFullCommitShaAndPreservesRawReference() {
        String sha = "A".repeat(40);
        String literal = "demo/platform/.github/workflows/build.yml@" + sha;
        var parsed = parser.parse(CALLER, "on: push\njobs:\n  pinned:\n    uses: " + literal);
        var ref = call(parsed, "pinned").destination();
        assertThat(parsed.diagnostics()).isEmpty();
        assertThat(ref.kind()).isEqualTo(WorkflowRef.Kind.SHA);
        assertThat(ref.ref()).contains(sha.toLowerCase(java.util.Locale.ROOT));
        assertThat(ref.literal()).isEqualTo(literal);
        assertThat(ref.resolvedLocator()).isEmpty();
    }

    @Test
    void preservesInputTypesNullsAndUnknownsAndOnlySecretNames() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  build:
                    uses: demo/platform/.github/workflows/build.yml@v1
                    with:
                      flag: false
                      text-flag: "false"
                      number: 21.0
                      text-number: "21"
                      null-value: null
                      dynamic: ${{ vars.private_example }}
                      structured: [1, 2]
                    secrets:
                      access-token: ${{ secrets.PRIVATE_EXAMPLE }}
                      another-token: synthetic-secret-literal
                  inherited:
                    uses: ./.github/workflows/build.yml
                    secrets: inherit
                """);

        var build = call(parsed, "build");
        assertThat(build.suppliedInputs()).containsEntry("flag", literal(ValueKind.BOOLEAN, "false"))
                .containsEntry("text-flag", literal(ValueKind.STRING, "false"))
                .containsEntry("number", literal(ValueKind.NUMBER, "21"))
                .containsEntry("text-number", literal(ValueKind.STRING, "21"))
                .containsEntry("null-value", new InputValue(ValueKind.NULL, Optional.empty()))
                .containsEntry("dynamic", new InputValue(ValueKind.EXPRESSION, Optional.empty()))
                .containsEntry("structured", new InputValue(ValueKind.UNKNOWN, Optional.empty()))
                .doesNotContainKey("absent");
        assertThat(build.uncertainInputNames()).isFalse();
        assertThat(build.secrets()).isEqualTo(new SecretUsage(SecretUsage.Mode.NAMED,
                Set.of("access-token", "another-token")));
        assertThat(call(parsed, "inherited").secrets()).isEqualTo(new SecretUsage(SecretUsage.Mode.INHERIT, Set.of()));
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code).containsExactlyInAnyOrder(
                "NULL_CALL_INPUT", "DYNAMIC_CALL_INPUT", "UNSUPPORTED_CALL_INPUT", "INHERITED_CALL_SECRETS");
        assertThat(parsed.toString()).doesNotContain("private_example", "PRIVATE_EXAMPLE", "synthetic-secret-literal");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "actions/checkout@v4",
            "demo/platform/.github/workflows/build.yml",
            "demo/platform/.github/workflows/build.yml@",
            "demo/platform/.github/workflows/build.yml@refs/heads/main",
            "demo/platform/.github/workflows/build.yml@release/../v1",
            "demo/platform/.github/workflows/build.yml@release//v1",
            "demo/platform/.github/workflows/build.yml@v1.lock",
            "demo/platform/.github/workflows/build.yml@v1^",
            "demo/platform/.github/workflows/subdirectory/build.yml@v1",
            "./.github/workflows/../build.yml",
            "./.github/workflows/build.yml@v1",
            "$/.github/workflows/build.yml@v1",
            "https://user:private-token@example.com/build.yml@v1"
    })
    void preservesUnresolvedCallWithInvalidLiteralDestination(String uses) {
        var parsed = parser.parse(CALLER, "on: push\njobs:\n  build:\n    uses: '" + uses + "'");
        var ref = call(parsed, "build").destination();
        assertThat(ref.kind()).isEqualTo(WorkflowRef.Kind.UNRESOLVED);
        assertThat(ref.unresolvedReason()).contains("INVALID_WORKFLOW_REFERENCE");
        assertThat(ref.resolvedLocator()).isEmpty();
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code).contains("INVALID_WORKFLOW_REFERENCE");
        assertThat(parsed.toString()).doesNotContain("private-token");
    }

    @Test
    void rejectsDynamicAndMissingTargetsWithoutInventingDependencies() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  dynamic:
                    uses: demo/platform/.github/workflows/build.yml@${{ secrets.PRIVATE_REF }}
                  missing:
                    with:
                      java-version: "21"
                  null-target:
                    uses:
                  "":
                    uses: ./.github/workflows/build.yml
                """);

        assertThat(parsed.calls()).extracting(CallSite::jobId).containsExactly("dynamic", "missing", "null-target");
        assertThat(parsed.calls()).allMatch(call -> call.destination().kind() == WorkflowRef.Kind.UNRESOLVED);
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code).containsExactlyInAnyOrder(
                "DYNAMIC_WORKFLOW_REFERENCE", "MISSING_WORKFLOW_REFERENCE", "INVALID_WORKFLOW_REFERENCE", "INVALID_JOB_ID");
        assertThat(parsed.toString()).doesNotContain("PRIVATE_REF");
    }

    @Test
    void keepsUnknownInputMappingAndSecretUsageExplicit() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  unknown:
                    uses: ./.github/workflows/build.yml
                    with: ${{ vars.input_map }}
                    secrets: ${{ secrets.PRIVATE_MAPPING }}
                  partial:
                    uses: ./.github/workflows/build.yml
                    with:
                      java-version: '21'
                      '${{ vars.input_name }}': true
                    secrets:
                      good-token: ${{ secrets.PRIVATE_VALUE }}
                      unknown-token: null
                """);

        assertThat(call(parsed, "unknown").uncertainInputNames()).isTrue();
        assertThat(call(parsed, "unknown").suppliedInputs()).isEmpty();
        assertThat(call(parsed, "unknown").secrets().mode()).isEqualTo(SecretUsage.Mode.UNKNOWN);
        assertThat(call(parsed, "partial").uncertainInputNames()).isTrue();
        assertThat(call(parsed, "partial").suppliedInputs()).containsOnlyKeys("java-version");
        assertThat(call(parsed, "partial").secrets()).isEqualTo(new SecretUsage(SecretUsage.Mode.UNKNOWN,
                Set.of("good-token", "unknown-token")));
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code).containsExactlyInAnyOrder(
                "INVALID_CALL_INPUTS", "INVALID_CALL_SECRETS", "INVALID_CALL_INPUT_NAME", "UNSUPPORTED_CALL_SECRET_VALUE");
        assertThat(parsed.toString()).doesNotContain("PRIVATE_MAPPING", "PRIVATE_VALUE", "input_name");
    }

    @Test
    void linksClearNeedsOutputReferencesToTheCorrectCall() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  build:
                    uses: ./.github/workflows/build.yml
                  test:
                    uses: ./.github/workflows/test.yml
                  publish:
                    needs: [build, test]
                    if: needs.build.outputs.enabled
                    runs-on: ubuntu-latest
                    steps:
                      - run: echo "${{ needs.build.outputs.report-id }} ${{ needs.test.outputs.result_id }}"
                      - if: needs.test.result == 'success'
                        run: echo "needs.test.outputs.quoted-example"
                      - run: echo "${{ 'needs.build.outputs.string-literal' }}"
                """);

        assertThat(parsed.diagnostics()).isEmpty();
        assertThat(call(parsed, "build").referencedOutputs()).containsExactlyInAnyOrder("enabled", "report-id");
        assertThat(call(parsed, "test").referencedOutputs()).containsExactly("result_id");
        assertThat(parsed.calls()).noneMatch(CallSite::uncertainOutputReferences);
    }

    @Test
    void unsupportedOutputExpressionsRemainUncertainWithoutInventingNames() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  build:
                    uses: ./.github/workflows/build.yml
                  test:
                    uses: ./.github/workflows/test.yml
                  unaffected:
                    uses: ./.github/workflows/other.yml
                  publish:
                    needs: [build, test]
                    runs-on: ubuntu-latest
                    steps:
                      - run: echo "${{ needs.build.outputs['report-id'] }}"
                      - run: echo "${{ format('{0}', needs.test.outputs.result_id) }}"
                """);

        assertThat(call(parsed, "build").referencedOutputs()).isEmpty();
        assertThat(call(parsed, "build").uncertainOutputReferences()).isTrue();
        assertThat(call(parsed, "test").referencedOutputs()).isEmpty();
        assertThat(call(parsed, "test").uncertainOutputReferences()).isTrue();
        assertThat(call(parsed, "unaffected").uncertainOutputReferences()).isFalse();
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code).containsOnly("UNCERTAIN_OUTPUT_REFERENCE");
    }

    @Test
    void dynamicJobIndexMarksOnlyAvailableCallJobsUncertain() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  build:
                    uses: ./.github/workflows/build.yml
                  other:
                    uses: ./.github/workflows/other.yml
                  publish:
                    needs: build
                    runs-on: ubuntu-latest
                    steps:
                      - run: echo "${{ needs[vars.job].outputs.report }}"
                """);

        assertThat(call(parsed, "build").uncertainOutputReferences()).isTrue();
        assertThat(call(parsed, "other").uncertainOutputReferences()).isFalse();
    }

    @Test
    void missingDirectNeedsDoesNotProduceDefiniteOutputUsage() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  build:
                    uses: ./.github/workflows/build.yml
                  publish:
                    runs-on: ubuntu-latest
                    steps:
                      - run: echo "${{ needs.build.outputs.report }}"
                """);

        assertThat(call(parsed, "build").referencedOutputs()).isEmpty();
        assertThat(call(parsed, "build").uncertainOutputReferences()).isTrue();
    }

    @Test
    void malformedNeedsKeepsDynamicOutputUsageUncertain() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  build:
                    uses: ./.github/workflows/build.yml
                  publish:
                    needs: ${{ vars.dependencies }}
                    runs-on: ubuntu-latest
                    steps:
                      - run: echo "${{ needs[vars.job].outputs.report }}"
                """);

        assertThat(call(parsed, "build").referencedOutputs()).isEmpty();
        assertThat(call(parsed, "build").uncertainOutputReferences()).isTrue();
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code)
                .contains("INVALID_JOB_NEEDS", "UNCERTAIN_OUTPUT_REFERENCE");
    }

    @Test
    void invalidDestinationExpressionIsNotTreatedAsOutputConsumption() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  build:
                    uses: ./.github/workflows/build.yml
                  invalid:
                    needs: build
                    uses: ${{ needs.build.outputs.workflow }}
                """);

        assertThat(call(parsed, "build").referencedOutputs()).isEmpty();
        assertThat(call(parsed, "invalid").destination().kind()).isEqualTo(WorkflowRef.Kind.UNRESOLVED);
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code).containsExactly("DYNAMIC_WORKFLOW_REFERENCE");
    }

    @Test
    void malformedJobsStructureProducesDiagnostic() {
        var parsed = parser.parse(CALLER, "on: push\njobs: [build]");

        assertThat(parsed.calls()).isEmpty();
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code).containsExactly("INVALID_JOBS");
    }

    @Test
    void conditionalMatrixCallPreservesDependencyAndExecutionLimitations() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  build:
                    if: false
                    strategy:
                      matrix:
                        java: ['17', '21']
                    uses: demo/platform/.github/workflows/build.yml@v1
                    with:
                      java-version: ${{ matrix.java }}
                    permissions:
                      contents: read
                    concurrency: demo-build
                """);

        CallSite call = call(parsed, "build");
        assertThat(call.destination().kind()).isEqualTo(WorkflowRef.Kind.REF_LITERAL);
        assertThat(call.limitations()).containsExactlyInAnyOrder(
                CallSite.Limitation.CONDITIONAL_EXECUTION, CallSite.Limitation.MATRIX_EXECUTION);
        assertThat(call.suppliedInputs()).containsEntry("java-version", new InputValue(ValueKind.EXPRESSION, Optional.empty()));
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code)
                .containsExactlyInAnyOrder("CONDITIONAL_CALL", "MATRIX_CALL", "DYNAMIC_CALL_INPUT");
        assertThat(parsed.diagnostics()).allMatch(diagnostic -> diagnostic.severity() == ParseDiagnostic.Severity.WARNING);
    }

    @Test
    void invalidCallConfigurationPreservesKnownDestinationAndContract() {
        var parsed = parser.parse(CALLER, """
                on: workflow_call
                jobs:
                  build:
                    uses: ./.github/workflows/build.yml
                    runs-on: ubuntu-latest
                    if: [invalid]
                    strategy:
                      matrix: 42
                    needs: ${{ vars.jobs }}
                """);

        CallSite call = call(parsed, "build");
        assertThat(parsed.contract()).isPresent();
        assertThat(call.destination().kind()).isEqualTo(WorkflowRef.Kind.SAME_COMMIT);
        assertThat(call.limitations()).containsExactlyInAnyOrder(CallSite.Limitation.INVALID_JOB_CONFIGURATION,
                CallSite.Limitation.CONDITIONAL_EXECUTION, CallSite.Limitation.MATRIX_EXECUTION);
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code).containsExactlyInAnyOrder(
                "UNSUPPORTED_CALL_JOB_FIELD", "INVALID_CALL_CONDITION", "INVALID_CALL_MATRIX", "INVALID_CALL_NEEDS");
        assertThat(parsed.diagnostics()).allMatch(diagnostic -> diagnostic.severity() == ParseDiagnostic.Severity.ERROR);
    }

    @Test
    void malformedDownstreamStepsMakeOutputCoverageUncertain() {
        var parsed = parser.parse(CALLER, """
                on: push
                jobs:
                  build:
                    uses: ./.github/workflows/build.yml
                  publish:
                    needs: build
                    steps:
                      run: echo "${{ needs.build.outputs.report }}"
                """);

        assertThat(call(parsed, "build").referencedOutputs()).isEmpty();
        assertThat(call(parsed, "build").uncertainOutputReferences()).isTrue();
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code)
                .containsExactly("INVALID_JOB_STEPS", "UNCERTAIN_OUTPUT_REFERENCE");
    }

    @Test
    void reusableWrapperCanForwardAReferencedWorkflowOutput() {
        var parsed = parser.parse(CALLER, """
                on:
                  workflow_call:
                    outputs:
                      result:
                        value: ${{ jobs.build.outputs.report-id }}
                jobs:
                  build:
                    uses: demo/platform/.github/workflows/build.yml@v1
                """);

        assertThat(parsed.diagnostics()).isEmpty();
        assertThat(parsed.contract().orElseThrow().outputs()).containsExactly("result");
        assertThat(call(parsed, "build").referencedOutputs()).containsExactly("report-id");
        assertThat(call(parsed, "build").uncertainOutputReferences()).isFalse();
    }

    private static CallSite call(ParsedWorkflow parsed, String id) {
        return parsed.calls().stream().filter(call -> call.jobId().equals(id)).findFirst().orElseThrow();
    }

    private static InputValue literal(ValueKind kind, String value) {
        return new InputValue(kind, Optional.of(value));
    }
}
