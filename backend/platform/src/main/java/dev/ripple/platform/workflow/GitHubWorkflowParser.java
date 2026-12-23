package dev.ripple.platform.workflow;

import dev.ripple.domain.contract.InputSpec;
import dev.ripple.domain.contract.InputType;
import dev.ripple.domain.contract.InputValue;
import dev.ripple.domain.contract.SecretSpec;
import dev.ripple.domain.contract.ValueKind;
import dev.ripple.domain.contract.WorkflowContract;
import dev.ripple.domain.workflow.ParseDiagnostic;
import dev.ripple.domain.workflow.ParsedWorkflow;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowParser;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Extracts the declared reusable-workflow interface from GitHub Actions YAML. */
@Component
public final class GitHubWorkflowParser implements WorkflowParser {
    private static final Set<String> CONTRACT_FIELDS = Set.of("inputs", "secrets", "outputs");
    private static final Set<String> INPUT_FIELDS = Set.of("type", "required", "default", "description");
    private static final Set<String> SECRET_FIELDS = Set.of("required", "description");
    private static final Set<String> OUTPUT_FIELDS = Set.of("value", "description");
    private static final int MAX_NUMERIC_LENGTH = 256;

    private final SafeYamlReader yamlReader = new SafeYamlReader();

    @Override
    public ParsedWorkflow parse(WorkflowLocator locator, String source) {
        Objects.requireNonNull(locator, "locator");
        SafeYamlReader.Result yaml = yamlReader.read(source);
        List<ParseDiagnostic> diagnostics = new ArrayList<>(yaml.diagnostics());
        if (yaml.root().isEmpty()) {
            return new ParsedWorkflow(locator, Optional.empty(), List.of(), diagnostics);
        }

        YamlNode.Mapping root = yaml.root().orElseThrow();
        Optional<WorkflowContract> contract = extractContract(root, diagnostics);
        if (diagnostics.stream().anyMatch(diagnostic -> diagnostic.severity() == ParseDiagnostic.Severity.ERROR)) {
            contract = Optional.empty();
        }
        // Until caller extraction is implemented, surface incomplete call-site coverage.
        if (root.entries().get("jobs") instanceof YamlNode.Mapping jobs
                && jobs.entries().values().stream().anyMatch(job ->
                job instanceof YamlNode.Mapping definition && definition.entries().containsKey("uses"))) {
            warn(diagnostics, "CALL_EXTRACTION_PENDING", "Reusable workflow calls have not yet been extracted", jobs);
        }
        return new ParsedWorkflow(locator, contract, List.of(), diagnostics);
    }

    private Optional<WorkflowContract> extractContract(YamlNode.Mapping root, List<ParseDiagnostic> diagnostics) {
        YamlNode trigger = root.entries().get("on");
        if (trigger == null) {
            error(diagnostics, "WORKFLOW_TRIGGER_REQUIRED", "Workflow must declare an on trigger", root);
            return Optional.empty();
        }

        if (trigger instanceof YamlNode.Scalar scalar && isStaticName(scalar)) {
            return scalar.text().equals("workflow_call") ? Optional.of(emptyContract()) : Optional.empty();
        }
        if (trigger instanceof YamlNode.Sequence sequence) {
            boolean reusable = false;
            for (YamlNode event : sequence.elements()) {
                if (event instanceof YamlNode.Scalar scalar && isStaticName(scalar)) {
                    reusable |= scalar.text().equals("workflow_call");
                } else {
                    error(diagnostics, "INVALID_WORKFLOW_TRIGGER", "Workflow event names must be literal strings", event);
                }
            }
            if (sequence.elements().isEmpty()) {
                error(diagnostics, "INVALID_WORKFLOW_TRIGGER", "Workflow event list must not be empty", sequence);
            }
            return reusable ? Optional.of(emptyContract()) : Optional.empty();
        }
        if (!(trigger instanceof YamlNode.Mapping events)) {
            error(diagnostics, "INVALID_WORKFLOW_TRIGGER", "Expected a workflow event name, list or mapping", trigger);
            return Optional.empty();
        }
        if (events.entries().isEmpty()) {
            error(diagnostics, "INVALID_WORKFLOW_TRIGGER", "Workflow event mapping must not be empty", events);
        }
        for (var event : events.entries().entrySet()) {
            if (!isLiteralName(event.getKey())) {
                error(diagnostics, "INVALID_WORKFLOW_TRIGGER", "Workflow event names must be literal strings", event.getValue());
            }
        }
        YamlNode declaration = events.entries().get("workflow_call");
        if (declaration == null) {
            return Optional.empty();
        }
        if (declaration instanceof YamlNode.Scalar scalar && scalar.kind() == YamlNode.ScalarKind.NULL) {
            return Optional.of(emptyContract());
        }
        if (!(declaration instanceof YamlNode.Mapping workflowCall)) {
            error(diagnostics, "INVALID_WORKFLOW_CALL", "Expected a workflow_call mapping or empty declaration", declaration);
            return Optional.empty();
        }

        validateFields(workflowCall, CONTRACT_FIELDS, diagnostics);
        Map<String, InputSpec> inputs = parseInputs(workflowCall, diagnostics);
        Map<String, SecretSpec> secrets = parseSecrets(workflowCall, diagnostics);
        Set<String> outputs = parseOutputs(workflowCall, diagnostics);
        return Optional.of(new WorkflowContract(inputs, secrets, outputs));
    }

    private Map<String, InputSpec> parseInputs(YamlNode.Mapping workflowCall, List<ParseDiagnostic> diagnostics) {
        Map<String, InputSpec> inputs = new LinkedHashMap<>();
        for (var entry : section(workflowCall, "inputs", diagnostics).entrySet()) {
            String name = entry.getKey();
            Optional<YamlNode.Mapping> definition = definition(name, entry.getValue(), INPUT_FIELDS, diagnostics);
            if (definition.isEmpty()) {
                continue;
            }
            YamlNode.Mapping input = definition.orElseThrow();
            Optional<InputType> type = inputType(input, diagnostics);
            boolean required = required(input, diagnostics);
            type.ifPresent(declaredType -> {
                Optional<InputValue> defaultValue = parseDefault(input, declaredType, diagnostics);
                inputs.put(name, new InputSpec(name, declaredType, required, defaultValue));
            });
        }
        return inputs;
    }

    private Map<String, SecretSpec> parseSecrets(YamlNode.Mapping workflowCall, List<ParseDiagnostic> diagnostics) {
        Map<String, SecretSpec> secrets = new LinkedHashMap<>();
        for (var entry : section(workflowCall, "secrets", diagnostics).entrySet()) {
            String name = entry.getKey();
            definition(name, entry.getValue(), SECRET_FIELDS, diagnostics).ifPresent(secret ->
                    secrets.put(name, new SecretSpec(name, required(secret, diagnostics))));
        }
        return secrets;
    }

    private Set<String> parseOutputs(YamlNode.Mapping workflowCall, List<ParseDiagnostic> diagnostics) {
        Set<String> outputs = new LinkedHashSet<>();
        for (var entry : section(workflowCall, "outputs", diagnostics).entrySet()) {
            String name = entry.getKey();
            Optional<YamlNode.Mapping> definition = definition(name, entry.getValue(), OUTPUT_FIELDS, diagnostics);
            if (definition.isEmpty()) {
                continue;
            }
            YamlNode.Mapping output = definition.orElseThrow();
            YamlNode value = output.entries().get("value");
            if (!(value instanceof YamlNode.Scalar scalar)
                    || scalar.kind() != YamlNode.ScalarKind.STRING || scalar.text().isBlank()) {
                error(diagnostics, "OUTPUT_VALUE_REQUIRED", "Workflow output must declare a nonempty string value",
                        value == null ? output : value);
                continue;
            }
            int expressionStart = scalar.text().indexOf("${{");
            if (expressionStart < 0 || scalar.text().indexOf("}}", expressionStart + 3) < 0) {
                warn(diagnostics, "UNVERIFIED_OUTPUT_VALUE", "Workflow output value does not have a recognized expression", value);
            }
            outputs.add(name);
        }
        return outputs;
    }

    private Optional<InputValue> parseDefault(YamlNode.Mapping input, InputType type, List<ParseDiagnostic> diagnostics) {
        YamlNode defaultNode = input.entries().get("default");
        if (defaultNode == null) {
            return Optional.empty();
        }
        if (!(defaultNode instanceof YamlNode.Scalar scalar)) {
            error(diagnostics, "INVALID_INPUT_DEFAULT", "Input default must be a scalar or expression", defaultNode);
            return Optional.of(new InputValue(ValueKind.UNKNOWN, Optional.empty()));
        }
        InputValue value = switch (scalar.kind()) {
            case STRING -> {
                if (scalar.text().contains("${{")) {
                    warn(diagnostics, "DYNAMIC_INPUT_DEFAULT", "Input default depends on a workflow expression", scalar);
                    yield new InputValue(ValueKind.EXPRESSION, Optional.empty());
                }
                yield literal(ValueKind.STRING, scalar.text());
            }
            case BOOLEAN -> literal(ValueKind.BOOLEAN, scalar.text().toLowerCase(Locale.ROOT));
            case INTEGER, FLOAT -> numericValue(scalar, diagnostics);
            case NULL -> {
                warn(diagnostics, "NULL_INPUT_DEFAULT", "Explicit null input default requires review", scalar);
                yield new InputValue(ValueKind.NULL, Optional.empty());
            }
        };

        ValueKind expectedKind = switch (type) {
            case STRING -> ValueKind.STRING;
            case BOOLEAN -> ValueKind.BOOLEAN;
            case NUMBER -> ValueKind.NUMBER;
        };
        if (value.normalizedLiteral().isPresent() && value.kind() != expectedKind) {
            error(diagnostics, "INPUT_DEFAULT_TYPE_MISMATCH", "Input default does not match the declared input type", scalar);
        }
        return Optional.of(value);
    }

    private InputValue numericValue(YamlNode.Scalar scalar, List<ParseDiagnostic> diagnostics) {
        String text = scalar.text();
        if (text.length() <= MAX_NUMERIC_LENGTH) {
            try {
                BigDecimal number;
                if (text.startsWith("0x")) {
                    number = new BigDecimal(new BigInteger(text.substring(2), 16));
                } else if (text.startsWith("0o")) {
                    number = new BigDecimal(new BigInteger(text.substring(2), 8));
                } else {
                    number = new BigDecimal(text);
                }
                return literal(ValueKind.NUMBER, number.stripTrailingZeros().toString());
            } catch (NumberFormatException | ArithmeticException exception) {
                // Nonfinite or excessively large values cannot be normalized reliably.
            }
        }
        warn(diagnostics, "UNSUPPORTED_NUMERIC_DEFAULT", "Numeric input default could not be normalized", scalar);
        return new InputValue(ValueKind.UNKNOWN, Optional.empty());
    }

    private Optional<InputType> inputType(YamlNode.Mapping input, List<ParseDiagnostic> diagnostics) {
        YamlNode node = input.entries().get("type");
        if (node instanceof YamlNode.Scalar scalar && scalar.kind() == YamlNode.ScalarKind.STRING) {
            InputType type = switch (scalar.text()) {
                case "string" -> InputType.STRING;
                case "number" -> InputType.NUMBER;
                case "boolean" -> InputType.BOOLEAN;
                default -> null;
            };
            if (type != null) {
                return Optional.of(type);
            }
        }
        error(diagnostics, "INVALID_INPUT_TYPE", "Workflow input must declare string, number or boolean type",
                node == null ? input : node);
        return Optional.empty();
    }

    private boolean required(YamlNode.Mapping definition, List<ParseDiagnostic> diagnostics) {
        YamlNode node = definition.entries().get("required");
        if (node == null) {
            return false;
        }
        if (node instanceof YamlNode.Scalar scalar && scalar.kind() == YamlNode.ScalarKind.BOOLEAN) {
            return Boolean.parseBoolean(scalar.text());
        }
        error(diagnostics, "INVALID_REQUIRED_FLAG", "Required flag must be a YAML boolean", node);
        return false;
    }

    private Map<String, YamlNode> section(YamlNode.Mapping workflowCall, String name, List<ParseDiagnostic> diagnostics) {
        YamlNode node = workflowCall.entries().get(name);
        if (node == null) {
            return Map.of();
        }
        if (node instanceof YamlNode.Mapping mapping) {
            return mapping.entries();
        }
        error(diagnostics, "INVALID_CONTRACT_SECTION", "Workflow contract section must be a mapping", node);
        return Map.of();
    }

    private Optional<YamlNode.Mapping> definition(String name, YamlNode node, Set<String> fields,
                                                  List<ParseDiagnostic> diagnostics) {
        if (!isLiteralName(name)) {
            error(diagnostics, "INVALID_CONTRACT_NAME", "Contract declaration name must be a nonempty literal", node);
            return Optional.empty();
        }
        if (!(node instanceof YamlNode.Mapping mapping)) {
            error(diagnostics, "INVALID_CONTRACT_DEFINITION", "Contract declaration must be a mapping", node);
            return Optional.empty();
        }
        validateFields(mapping, fields, diagnostics);
        YamlNode description = mapping.entries().get("description");
        if (description != null && !(description instanceof YamlNode.Scalar scalar
                && scalar.kind() == YamlNode.ScalarKind.STRING)) {
            error(diagnostics, "INVALID_CONTRACT_DESCRIPTION", "Contract description must be a string", description);
        }
        return Optional.of(mapping);
    }

    private void validateFields(YamlNode.Mapping mapping, Set<String> allowed, List<ParseDiagnostic> diagnostics) {
        for (var field : mapping.entries().entrySet()) {
            if (!allowed.contains(field.getKey())) {
                error(diagnostics, "UNSUPPORTED_CONTRACT_FIELD", "Workflow contract contains an unsupported field", field.getValue());
            }
        }
    }

    private static boolean isStaticName(YamlNode.Scalar scalar) {
        return scalar.kind() == YamlNode.ScalarKind.STRING && isLiteralName(scalar.text());
    }

    private static boolean isLiteralName(String name) {
        return !name.isBlank() && !name.contains("${{");
    }

    private static WorkflowContract emptyContract() {
        return new WorkflowContract(Map.of(), Map.of(), Set.of());
    }

    private static InputValue literal(ValueKind kind, String text) {
        return new InputValue(kind, Optional.of(text));
    }

    private static void error(List<ParseDiagnostic> diagnostics, String code, String message, YamlNode node) {
        diagnostics.add(new ParseDiagnostic(ParseDiagnostic.Severity.ERROR, code, message, node.span()));
    }

    private static void warn(List<ParseDiagnostic> diagnostics, String code, String message, YamlNode node) {
        diagnostics.add(new ParseDiagnostic(ParseDiagnostic.Severity.WARNING, code, message, node.span()));
    }
}
