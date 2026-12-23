package dev.ripple.platform.workflow;

import dev.ripple.domain.contract.InputSpec;
import dev.ripple.domain.contract.InputType;
import dev.ripple.domain.contract.InputValue;
import dev.ripple.domain.contract.SecretSpec;
import dev.ripple.domain.contract.ValueKind;
import dev.ripple.domain.contract.WorkflowContract;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.ParseDiagnostic;
import dev.ripple.domain.workflow.ParsedWorkflow;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowParser;
import dev.ripple.domain.workflow.WorkflowPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class GitHubWorkflowParserTest {
    private static final RepositoryId REPOSITORY = new RepositoryId("fixture", "platform-1");
    private static final WorkflowPath PATH = new WorkflowPath(".github/workflows/build.yml");
    private static final WorkflowLocator BASELINE = new WorkflowLocator(REPOSITORY, PATH, new CommitSha("a".repeat(40)));
    private static final WorkflowLocator CANDIDATE = new WorkflowLocator(REPOSITORY, PATH, new CommitSha("b".repeat(40)));
    private final WorkflowParser parser = new GitHubWorkflowParser();

    @Test
    void extractsArchitectureBaselineAndCandidateContracts() {
        var baseline = parser.parse(BASELINE, """
                name: Build
                on:
                  workflow_call:
                    inputs:
                      java-version:
                        type: string
                        required: false
                        default: '17'
                      legacy-mode:
                        type: boolean
                        required: false
                        default: false
                    outputs:
                      report-id:
                        value: ${{ jobs.build.outputs.report-id }}
                jobs:
                  build:
                    runs-on: ubuntu-latest
                    outputs:
                      report-id: ${{ steps.report.outputs.id }}
                    steps:
                      - id: report
                        run: echo "id=demo" >> "$GITHUB_OUTPUT"
                """);
        var candidate = parser.parse(CANDIDATE, """
                name: Build
                on:
                  workflow_call:
                    inputs:
                      java-version:
                        type: string
                        required: true
                jobs:
                  build:
                    runs-on: ubuntu-latest
                    steps:
                      - run: echo "demo only"
                """);

        assertThat(baseline.locator()).isEqualTo(BASELINE);
        assertThat(baseline.diagnostics()).isEmpty();
        assertThat(baseline.contract()).contains(new WorkflowContract(
                Map.of(
                        "java-version", new InputSpec("java-version", InputType.STRING, false,
                                Optional.of(literal(ValueKind.STRING, "17"))),
                        "legacy-mode", new InputSpec("legacy-mode", InputType.BOOLEAN, false,
                                Optional.of(literal(ValueKind.BOOLEAN, "false")))),
                Map.of(), Set.of("report-id")));
        assertThat(candidate.locator()).isEqualTo(CANDIDATE);
        assertThat(candidate.diagnostics()).isEmpty();
        assertThat(candidate.contract()).contains(new WorkflowContract(
                Map.of("java-version", new InputSpec("java-version", InputType.STRING, true, Optional.empty())),
                Map.of(), Set.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "on: workflow_call",
            "on: [push, workflow_call]",
            "on:\n  workflow_call:",
            "'on':\n  push:\n  workflow_call: {}"
    })
    void recognizesEmptyReusableContractsInSupportedTriggerForms(String source) {
        var parsed = parser.parse(BASELINE, source);
        assertThat(parsed.diagnostics()).isEmpty();
        assertThat(parsed.contract()).contains(new WorkflowContract(Map.of(), Map.of(), Set.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "on: push",
            "on: [push, pull_request]",
            "on:\n  workflow_dispatch:\n    inputs:\n      mode:\n        type: choice"
    })
    void ordinaryWorkflowsHaveNoReusableContract(String source) {
        var parsed = parser.parse(BASELINE, source);
        assertThat(parsed.contract()).isEmpty();
        assertThat(parsed.diagnostics()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jobs: {}",
            "on: false",
            "on: []",
            "on: {}",
            "on: [workflow_call, 42]",
            "on: {workflow_call: []}",
            "on: {workflow_call: true}"
    })
    void invalidTriggersProduceDiagnosticsInsteadOfAnEmptyReusableContract(String source) {
        var parsed = parser.parse(BASELINE, source);
        assertThat(parsed.contract()).isEmpty();
        assertThat(parsed.diagnostics()).anyMatch(diagnostic ->
                diagnostic.severity() == ParseDiagnostic.Severity.ERROR);
    }

    @Test
    void distinguishesDeclaredDefaultsFromAbsentAndDynamicDefaults() {
        var parsed = parser.parse(BASELINE, """
                on:
                  workflow_call:
                    inputs:
                      missing:
                        type: string
                      explicit-null:
                        type: string
                        default: null
                      empty:
                        type: string
                        default: ""
                      literal-false:
                        type: string
                        default: 'false'
                      boolean-false:
                        type: boolean
                        default: FALSE
                      number:
                        type: number
                        default: 1.50
                      quoted-number:
                        type: string
                        default: "1.50"
                      shell-placeholder:
                        type: string
                        default: ${VERSION}
                      dynamic:
                        type: string
                        default: ${{ vars.private_example }}
                """);

        var inputs = parsed.contract().orElseThrow().inputs();
        assertThat(inputs.get("missing").defaultValue()).isEmpty();
        assertThat(inputs.get("explicit-null").defaultValue()).contains(new InputValue(ValueKind.NULL, Optional.empty()));
        assertThat(inputs.get("empty").defaultValue()).contains(literal(ValueKind.STRING, ""));
        assertThat(inputs.get("literal-false").defaultValue()).contains(literal(ValueKind.STRING, "false"));
        assertThat(inputs.get("boolean-false").defaultValue()).contains(literal(ValueKind.BOOLEAN, "false"));
        assertThat(inputs.get("number").defaultValue()).contains(literal(ValueKind.NUMBER, "1.5"));
        assertThat(inputs.get("quoted-number").defaultValue()).contains(literal(ValueKind.STRING, "1.50"));
        assertThat(inputs.get("shell-placeholder").defaultValue()).contains(literal(ValueKind.STRING, "${VERSION}"));
        assertThat(inputs.get("dynamic").defaultValue()).contains(new InputValue(ValueKind.EXPRESSION, Optional.empty()));
        assertThat(inputs.values()).allMatch(spec -> !spec.required());
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code)
                .containsExactly("NULL_INPUT_DEFAULT", "DYNAMIC_INPUT_DEFAULT");
        assertThat(parsed.toString()).doesNotContain("private_example");
    }

    @ParameterizedTest
    @CsvSource({"0x15, 21", "0o25, 21", "21.000, 21", "2.1e1, 21", "-0.0, 0"})
    void normalizesEquivalentNumericDefaults(String source, String expected) {
        var parsed = parser.parse(BASELINE, "on:\n  workflow_call:\n    inputs:\n      count:\n        type: number\n        default: " + source);
        assertThat(parsed.diagnostics()).isEmpty();
        assertThat(parsed.contract().orElseThrow().inputs().get("count").defaultValue())
                .contains(literal(ValueKind.NUMBER, expected));
    }

    @Test
    void extractsOnlySecretAndOutputNamesAndRequiredFlags() {
        var parsed = parser.parse(BASELINE, """
                on:
                  workflow_call:
                    secrets:
                      token:
                        required: true
                        description: "synthetic description"
                      optional-token: {}
                    outputs:
                      report-id:
                        value: ${{ jobs.build.outputs.internal_report }}
                """);

        assertThat(parsed.diagnostics()).isEmpty();
        assertThat(parsed.contract()).contains(new WorkflowContract(Map.of(),
                Map.of("token", new SecretSpec("token", true),
                        "optional-token", new SecretSpec("optional-token", false)),
                Set.of("report-id")));
        assertThat(parsed.toString()).doesNotContain("synthetic description", "internal_report");
    }

    @Test
    void unverifiedDefaultsAndOutputValuesRetainDeclarationsWithWarnings() {
        var parsed = parser.parse(BASELINE, """
                on:
                  workflow_call:
                    inputs:
                      counter:
                        type: number
                        default: .inf
                    outputs:
                      report-id:
                        value: unverified-value
                """);

        var contract = parsed.contract().orElseThrow();
        assertThat(contract.inputs().get("counter").defaultValue())
                .contains(new InputValue(ValueKind.UNKNOWN, Optional.empty()));
        assertThat(contract.outputs()).containsExactly("report-id");
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code)
                .containsExactly("UNSUPPORTED_NUMERIC_DEFAULT", "UNVERIFIED_OUTPUT_VALUE");
        assertThat(parsed.diagnostics()).allMatch(diagnostic -> diagnostic.severity() == ParseDiagnostic.Severity.WARNING);
    }

    @ParameterizedTest
    @CsvSource(value = {
            "'inputs: {version: {required: true}}', INVALID_INPUT_TYPE",
            "'inputs: {version: {type: choice}}', INVALID_INPUT_TYPE",
            "'inputs: {version: {type: string, required: \"true\"}}', INVALID_REQUIRED_FLAG",
            "'inputs: {version: {type: string, default: 21}}', INPUT_DEFAULT_TYPE_MISMATCH",
            "'inputs: {flag: {type: boolean, default: \"false\"}}', INPUT_DEFAULT_TYPE_MISMATCH",
            "'inputs: {version: {type: string, default: [21]}}', INVALID_INPUT_DEFAULT",
            "'inputs: [version]', INVALID_CONTRACT_SECTION",
            "'inputs: {version: string}', INVALID_CONTRACT_DEFINITION",
            "'secrets: {token: {required: \"false\"}}', INVALID_REQUIRED_FLAG",
            "'outputs: {report-id: {description: Report}}', OUTPUT_VALUE_REQUIRED",
            "'outputs: {report-id: {value: false}}', OUTPUT_VALUE_REQUIRED",
            "'unknown: {}', UNSUPPORTED_CONTRACT_FIELD"
    })
    void invalidContractsNeverPublishPartialDeclarations(String source, String diagnosticCode) {
        var parsed = parser.parse(BASELINE, "on:\n  workflow_call:\n    " + source);
        assertThat(parsed.contract()).isEmpty();
        assertThat(parsed.diagnostics()).anySatisfy(diagnostic -> {
            assertThat(diagnostic.code()).isEqualTo(diagnosticCode);
            assertThat(diagnostic.severity()).isEqualTo(ParseDiagnostic.Severity.ERROR);
            assertThat(diagnostic.sourceSpan()).isPresent();
        });
    }

    @Test
    void invalidContractAndYamlDiagnosticsDoNotEchoUntrustedContent() {
        var parsed = parser.parse(BASELINE, """
                on:
                  workflow_call:
                    secrets:
                      token:
                        value: synthetic-private-content
                """);
        assertThat(parsed.contract()).isEmpty();
        assertThat(parsed.diagnostics()).extracting(ParseDiagnostic::code)
                .containsExactly("UNSUPPORTED_CONTRACT_FIELD");
        assertThat(parsed.toString()).doesNotContain("synthetic-private-content");

        var malformed = parser.parse(BASELINE, "on: [synthetic-private-content");
        assertThat(malformed.contract()).isEmpty();
        assertThat(malformed.diagnostics()).extracting(ParseDiagnostic::code).containsExactly("INVALID_YAML");
        assertThat(malformed.toString()).doesNotContain("synthetic-private-content");
    }

    @Test
    void ordinaryWorkflowCanExposeAReusableWorkflowCall() {
        ParsedWorkflow parsed = parser.parse(BASELINE, """
                on: push
                jobs:
                  build:
                    uses: demo/platform/.github/workflows/build.yml@v1
                """);
        assertThat(parsed.contract()).isEmpty();
        assertThat(parsed.calls()).singleElement().satisfies(call -> {
            assertThat(call.jobId()).isEqualTo("build");
            assertThat(call.destination().literal()).isEqualTo("demo/platform/.github/workflows/build.yml@v1");
        });
        assertThat(parsed.diagnostics()).isEmpty();
    }

    private static InputValue literal(ValueKind kind, String value) {
        return new InputValue(kind, Optional.of(value));
    }
}
