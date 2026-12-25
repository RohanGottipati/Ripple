package dev.ripple.domain.analysis;

import dev.ripple.domain.contract.InputSpec;
import dev.ripple.domain.contract.InputType;
import dev.ripple.domain.contract.InputValue;
import dev.ripple.domain.contract.SecretSpec;
import dev.ripple.domain.contract.ValueKind;
import dev.ripple.domain.contract.WorkflowContract;
import dev.ripple.domain.workflow.CallSite;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.SecretUsage;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;
import dev.ripple.domain.workflow.WorkflowRef;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static dev.ripple.domain.analysis.CompatibilityAnalyzer.Status.*;
import static dev.ripple.domain.analysis.Finding.Code.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class CompatibilityAnalyzerTest {
    private static final WorkflowLocator CALLER = new WorkflowLocator(new RepositoryId("github", "2"),
            new WorkflowPath(".github/workflows/ci.yml"), new CommitSha("a".repeat(40)));
    private static final WorkflowPath BUILD = new WorkflowPath(".github/workflows/build.yml");
    private static final WorkflowRef REF = new WorkflowRef("demo/shared/.github/workflows/build.yml@v1",
            WorkflowRef.Kind.REF_LITERAL, Optional.of("demo/shared"), Optional.of(BUILD), Optional.of("v1"),
            Optional.empty(), Optional.empty());
    private static final SecretUsage NO_SECRETS = new SecretUsage(SecretUsage.Mode.NONE, Set.of());
    private final CompatibilityAnalyzer analyzer = new CompatibilityAnalyzer();

    @Test
    void diffsAllSupportedDeclarationsIncludingAbsentAndPresentDefaults() {
        var baseline = contract(Map.of("type", input("type", InputType.STRING, false),
                        "legacy", input("legacy", InputType.BOOLEAN, false),
                        "required", input("required", InputType.NUMBER, false)),
                Map.of("old", new SecretSpec("old", false), "shared", new SecretSpec("shared", false)), Set.of("old-out"));
        var candidate = contract(Map.of("type", input("type", InputType.BOOLEAN, false),
                        "required", new InputSpec("required", InputType.NUMBER, true, Optional.of(literal(ValueKind.NUMBER, "0"))),
                        "added", input("added", InputType.STRING, false)),
                Map.of("new", new SecretSpec("new", true), "shared", new SecretSpec("shared", true)), Set.of("new-out"));
        var changes = new ContractDiffer().diff(baseline, candidate);
        assertThat(changes).extracting(change -> change.code().name(), ContractChange::field).containsExactly(
                tuple("INPUT_ADDED", "added"), tuple("INPUT_DEFAULT_CHANGED", "required"),
                tuple("INPUT_REMOVED", "legacy"), tuple("INPUT_REQUIRED_CHANGED", "required"),
                tuple("INPUT_TYPE_CHANGED", "type"), tuple("OUTPUT_ADDED", "new-out"), tuple("OUTPUT_REMOVED", "old-out"),
                tuple("SECRET_ADDED", "new"), tuple("SECRET_REMOVED", "old"), tuple("SECRET_REQUIRED_CHANGED", "shared"));
        assertThat(changes.get(1).before()).isEmpty();
        assertThat(changes.get(1).after()).contains("NUMBER: 0");
    }

    @Test
    void reportsMultipleNewViolationsIncludingRequiredInputWithDefault() {
        var baseline = contract(Map.of("legacy", input("legacy", InputType.BOOLEAN, false),
                        "type", input("type", InputType.STRING, false)),
                Map.of("old", new SecretSpec("old", false)), Set.of("out"));
        var candidate = contract(Map.of("type", input("type", InputType.NUMBER, false),
                        "required", new InputSpec("required", InputType.STRING, true, Optional.of(literal(ValueKind.STRING, "default")))),
                Map.of("new", new SecretSpec("new", true)), Set.of());
        var result = analyzer.compare(call(Map.of("legacy", literal(ValueKind.BOOLEAN, "false"),
                        "type", literal(ValueKind.STRING, "12")), new SecretUsage(SecretUsage.Mode.NAMED, Set.of("old")), Set.of("out")),
                baseline, candidate);
        assertThat(result.status()).isEqualTo(REGRESSION);
        assertThat(result.baseline()).isEmpty();
        assertThat(result.candidateOnlyFailures()).extracting(Finding::code, Finding::field).containsExactly(
                tuple(INPUT_TYPE_MISMATCH, "type"), tuple(MISSING_REQUIRED_INPUT, "required"),
                tuple(MISSING_REQUIRED_SECRET, "new"), tuple(UNDECLARED_INPUT, "legacy"),
                tuple(UNDECLARED_REFERENCED_OUTPUT, "out"), tuple(UNDECLARED_SECRET, "old"));
    }

    @Test
    void distinguishesPreexistingMismatchAndNewCandidateFailure() {
        var baseline = contract(Map.of("version", input("version", InputType.STRING, false)), Map.of(), Set.of());
        var candidate = contract(baseline.inputs(), Map.of("key", new SecretSpec("key", true)), Set.of());
        var result = analyzer.compare(call(Map.of("version", literal(ValueKind.NUMBER, "21")), NO_SECRETS, Set.of()), baseline, candidate);
        assertThat(result.status()).isEqualTo(PREEXISTING_FAILURE);
        assertThat(result.baseline()).extracting(Finding::code).containsExactly(INPUT_TYPE_MISMATCH);
        assertThat(result.candidate()).extracting(Finding::code).containsExactly(INPUT_TYPE_MISMATCH, MISSING_REQUIRED_SECRET);
        assertThat(result.candidateOnlyFailures()).extracting(Finding::code).containsExactly(MISSING_REQUIRED_SECRET);
    }

    @Test
    void keepsCandidateFailureWhenBaselineHasUnknownValuesAndSecrets() {
        var baseline = contract(Map.of("version", input("version", InputType.STRING, false)), Map.of(), Set.of());
        var candidate = contract(Map.of("needed", input("needed", InputType.STRING, true),
                "version", input("version", InputType.STRING, false)), Map.of("key", new SecretSpec("key", true)), Set.of());
        var result = analyzer.compare(call(Map.of("version", new InputValue(ValueKind.EXPRESSION, Optional.empty())),
                new SecretUsage(SecretUsage.Mode.INHERIT, Set.of()), Set.of()), baseline, candidate);
        assertThat(result.status()).isEqualTo(NEEDS_REVIEW);
        assertThat(result.baseline()).extracting(Finding::code).containsExactly(INPUT_VALUE_UNKNOWN, SECRET_NAMES_UNKNOWN);
        assertThat(result.candidateOnlyFailures()).extracting(Finding::code).containsExactly(MISSING_REQUIRED_INPUT);
    }

    @Test
    void retainsUnknownNamesOutputReferencesAndExplicitNullWithoutInventingMissingKeys() {
        var baseline = contract(Map.of("known", input("known", InputType.STRING, false)), Map.of(), Set.of("old"));
        var candidate = contract(Map.of("known", input("known", InputType.STRING, true),
                "maybe-present", input("maybe-present", InputType.STRING, true)), Map.of(), Set.of());
        var call = new CallSite(CALLER, "build", REF, Map.of("known", new InputValue(ValueKind.NULL, Optional.empty())),
                true, NO_SECRETS, Set.of(), true, Set.of(CallSite.Limitation.MATRIX_EXECUTION), Optional.empty());
        var result = analyzer.compare(call, baseline, candidate);
        assertThat(result.status()).isEqualTo(NEEDS_REVIEW);
        assertThat(result.candidate()).extracting(Finding::code)
                .containsExactly(CALL_LIMITATION, INPUT_NAMES_UNKNOWN, INPUT_VALUE_UNKNOWN, OUTPUT_REFERENCES_UNKNOWN);
        assertThat(result.candidateOnlyFailures()).isEmpty();
    }

    @Test
    void optionalDefaultChangeMattersOnlyWhenCallerUsesIt() {
        var baseline = contract(Map.of("version", input("version", InputType.STRING, false)), Map.of(), Set.of());
        var candidate = contract(Map.of("version", new InputSpec("version", InputType.STRING, false,
                Optional.of(literal(ValueKind.STRING, "next"))), "optional", input("optional", InputType.BOOLEAN, false)), Map.of(), Set.of());
        var omitted = analyzer.compare(call(Map.of(), NO_SECRETS, Set.of()), baseline, candidate);
        var explicit = analyzer.compare(call(Map.of("version", literal(ValueKind.STRING, "21")), NO_SECRETS, Set.of()), baseline, candidate);
        assertThat(omitted.status()).isEqualTo(NEEDS_REVIEW);
        assertThat(omitted.candidate()).extracting(Finding::code).containsExactly(INPUT_DEFAULT_CHANGED);
        assertThat(explicit.status()).isEqualTo(STATIC_PASS);
    }

    @Test
    void relaxingRequirementsResolvesPreexistingViolations() {
        var baseline = contract(Map.of("version", input("version", InputType.STRING, true)),
                Map.of("key", new SecretSpec("key", true)), Set.of());
        var candidate = contract(Map.of("version", input("version", InputType.STRING, false)),
                Map.of("key", new SecretSpec("key", false)), Set.of());
        var result = analyzer.compare(call(Map.of(), NO_SECRETS, Set.of()), baseline, candidate);
        assertThat(result.status()).isEqualTo(PREEXISTING_FAILURE);
        assertThat(result.baseline()).extracting(Finding::code).containsExactly(MISSING_REQUIRED_INPUT, MISSING_REQUIRED_SECRET);
        assertThat(result.candidate()).isEmpty();
    }

    private static WorkflowContract contract(Map<String, InputSpec> inputs, Map<String, SecretSpec> secrets, Set<String> outputs) {
        return new WorkflowContract(inputs, secrets, outputs);
    }

    private static InputSpec input(String name, InputType type, boolean required) {
        return new InputSpec(name, type, required, Optional.empty());
    }

    private static InputValue literal(ValueKind kind, String value) {
        return new InputValue(kind, Optional.of(value));
    }

    private static CallSite call(Map<String, InputValue> inputs, SecretUsage secrets, Set<String> outputs) {
        return new CallSite(CALLER, "build", REF, inputs, secrets, outputs, false, Optional.empty());
    }
}
