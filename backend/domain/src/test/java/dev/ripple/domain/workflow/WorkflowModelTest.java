package dev.ripple.domain.workflow;

import dev.ripple.domain.contract.InputSpec;
import dev.ripple.domain.contract.InputType;
import dev.ripple.domain.contract.InputValue;
import dev.ripple.domain.contract.SecretSpec;
import dev.ripple.domain.contract.ValueKind;
import dev.ripple.domain.contract.WorkflowContract;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowModelTest {
    private static final CommitSha BASELINE = new CommitSha("a".repeat(40));
    private static final WorkflowPath BUILD = new WorkflowPath(".github/workflows/build.yml");
    private static final RepositoryId PLATFORM = new RepositoryId("fixture", "platform-1");
    private static final WorkflowLocator LOCATOR = new WorkflowLocator(PLATFORM, BUILD, BASELINE);

    @Test
    void workflowIdentityIncludesItsExactRevision() {
        assertThat(new CommitSha("A".repeat(40))).isEqualTo(BASELINE);
        assertThat(new WorkflowLocator(PLATFORM, BUILD, BASELINE)).isEqualTo(LOCATOR);
        assertThat(new WorkflowLocator(PLATFORM, BUILD, new CommitSha("b".repeat(40))))
                .isNotEqualTo(LOCATOR);
        assertThatIllegalArgumentException().isThrownBy(() -> new CommitSha("main"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new WorkflowPath(".github/workflows/../build.yml"));
    }

    @Test
    void inputValuesPreserveTypeAndDistinguishMissingFromNull() {
        InputValue booleanValue = new InputValue(ValueKind.BOOLEAN, Optional.of("false"));
        InputValue stringValue = new InputValue(ValueKind.STRING, Optional.of("false"));
        InputValue explicitNull = new InputValue(ValueKind.NULL, Optional.empty());

        assertThat(booleanValue).isNotEqualTo(stringValue);
        assertThat(new InputSpec("flag", InputType.BOOLEAN, false, Optional.empty()))
                .isNotEqualTo(new InputSpec("flag", InputType.BOOLEAN, false, Optional.of(explicitNull)));
        assertThat(Map.of("flag", explicitNull)).containsKey("flag");
        assertThatIllegalArgumentException().isThrownBy(
                () -> new InputValue(ValueKind.EXPRESSION, Optional.of("expression text")));
    }

    @Test
    void contractCollectionsAreImmutableCopies() {
        Map<String, InputSpec> inputs = new HashMap<>();
        inputs.put("java-version", new InputSpec("java-version", InputType.STRING, true, Optional.empty()));
        Map<String, SecretSpec> secrets = new HashMap<>();
        secrets.put("build-token", new SecretSpec("build-token", true));
        Set<String> outputs = new HashSet<>(Set.of("build-id"));
        WorkflowContract contract = new WorkflowContract(inputs, secrets, outputs);

        inputs.clear();
        secrets.clear();
        outputs.clear();

        assertThat(contract.inputs()).containsOnlyKeys("java-version");
        assertThat(contract.secrets()).containsOnlyKeys("build-token");
        assertThat(contract.outputs()).containsExactly("build-id");
        assertThatThrownBy(() -> contract.inputs().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void parsedWorkflowRetainsCallEvidenceAndDiagnostic() {
        WorkflowRef ref = new WorkflowRef(
                "demo/platform/.github/workflows/build.yml@release/v1",
                WorkflowRef.Kind.REF_LITERAL, Optional.of("demo/platform"), Optional.of(BUILD),
                Optional.of("release/v1"), Optional.empty(), Optional.empty());
        Map<String, InputValue> inputs = new HashMap<>();
        inputs.put("java-version", new InputValue(ValueKind.EXPRESSION, Optional.empty()));
        Set<String> outputNames = new HashSet<>(Set.of("build-id"));
        SourceSpan span = new SourceSpan(3, 5, 3, 62);
        CallSite call = new CallSite(LOCATOR, "build", ref, inputs,
                new SecretUsage(SecretUsage.Mode.INHERIT, Set.of()), outputNames, false, Optional.of(span));
        ParseDiagnostic diagnostic = new ParseDiagnostic(ParseDiagnostic.Severity.WARNING,
                "DYNAMIC_INPUT", "Input value depends on an expression", Optional.of(span));
        List<CallSite> calls = new ArrayList<>(List.of(call));
        List<ParseDiagnostic> diagnostics = new ArrayList<>(List.of(diagnostic));
        ParsedWorkflow workflow = new ParsedWorkflow(LOCATOR, Optional.empty(), calls, diagnostics);

        inputs.clear();
        outputNames.clear();
        calls.clear();
        diagnostics.clear();

        assertThat(workflow.contract()).isEmpty();
        assertThat(workflow.calls()).containsExactly(call);
        assertThat(call.suppliedInputs()).containsOnlyKeys("java-version");
        assertThat(call.referencedOutputs()).containsExactly("build-id");
        assertThat(call.secrets().mode()).isEqualTo(SecretUsage.Mode.INHERIT);
        assertThat(ref.ref()).contains("release/v1");
        assertThat(ref.resolvedLocator()).isEmpty();
        assertThat(workflow.diagnostics()).containsExactly(diagnostic);
    }
}
