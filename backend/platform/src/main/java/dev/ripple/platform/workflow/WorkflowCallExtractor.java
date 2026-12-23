package dev.ripple.platform.workflow;

import dev.ripple.domain.contract.InputValue;
import dev.ripple.domain.workflow.CallSite;
import dev.ripple.domain.workflow.ParseDiagnostic;
import dev.ripple.domain.workflow.SecretUsage;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowRef;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Extracts one call site per recognized reusable-workflow job. */
final class WorkflowCallExtractor {
    private static final Set<String> CALL_JOB_FIELDS = Set.of(
            "name", "uses", "with", "secrets", "strategy", "needs", "if", "concurrency", "permissions", "cache-mode");
    private final WorkflowReferenceParser referenceParser = new WorkflowReferenceParser();

    List<CallSite> extract(WorkflowLocator locator, YamlNode.Mapping root, List<ParseDiagnostic> diagnostics) {
        YamlNode jobsNode = root.entries().get("jobs");
        if (jobsNode == null) {
            return List.of();
        }
        if (!(jobsNode instanceof YamlNode.Mapping jobs)) {
            error(diagnostics, "INVALID_JOBS", "Workflow jobs must be a mapping", jobsNode);
            return List.of();
        }

        Map<String, YamlNode.Mapping> callJobs = new LinkedHashMap<>();
        for (var entry : jobs.entries().entrySet()) {
            if (!WorkflowJobSyntax.validJobId(entry.getKey())) {
                error(diagnostics, "INVALID_JOB_ID", "Workflow job must have a valid literal identifier", entry.getValue());
                continue;
            }
            if (!(entry.getValue() instanceof YamlNode.Mapping job)) {
                error(diagnostics, "INVALID_JOB_DEFINITION", "Workflow job must be a mapping", entry.getValue());
                continue;
            }
            if (job.entries().isEmpty()) {
                error(diagnostics, "EMPTY_JOB_DEFINITION", "Workflow job definition is empty", job);
                continue;
            }
            if (job.entries().containsKey("uses") || job.entries().containsKey("with")
                    || job.entries().containsKey("secrets")) {
                callJobs.put(entry.getKey(), job);
            }
        }
        if (callJobs.isEmpty()) {
            return List.of();
        }

        OutputReferenceScanner outputScanner = new OutputReferenceScanner(callJobs.keySet(), diagnostics);
        outputScanner.scan(root, jobs);
        List<CallSite> calls = new ArrayList<>();
        for (var entry : callJobs.entrySet()) {
            String jobId = entry.getKey();
            YamlNode.Mapping job = entry.getValue();
            WorkflowRef destination = referenceParser.parse(locator, job, diagnostics);
            SuppliedInputs inputs = parseInputs(job.entries().get("with"), diagnostics);
            SecretUsage secrets = parseSecrets(job.entries().get("secrets"), diagnostics);
            Set<CallSite.Limitation> limitations = validateCallJob(job, diagnostics);
            YamlNode source = job.entries().getOrDefault("uses", job);
            calls.add(new CallSite(locator, jobId, destination, inputs.values(), inputs.uncertainNames(), secrets,
                    outputScanner.referencedOutputs(jobId), outputScanner.uncertain(jobId), limitations, source.span()));
        }
        return List.copyOf(calls);
    }

    private Set<CallSite.Limitation> validateCallJob(YamlNode.Mapping job, List<ParseDiagnostic> diagnostics) {
        Set<CallSite.Limitation> limitations = EnumSet.noneOf(CallSite.Limitation.class);
        for (var field : job.entries().entrySet()) {
            if (!CALL_JOB_FIELDS.contains(field.getKey())) {
                error(diagnostics, "UNSUPPORTED_CALL_JOB_FIELD", "Job-level reusable workflow call contains an unsupported field",
                        field.getValue());
                limitations.add(CallSite.Limitation.INVALID_JOB_CONFIGURATION);
            }
        }

        YamlNode condition = job.entries().get("if");
        if (condition != null) {
            limitations.add(CallSite.Limitation.CONDITIONAL_EXECUTION);
            if (condition instanceof YamlNode.Scalar scalar
                    && (scalar.kind() == YamlNode.ScalarKind.BOOLEAN
                    || (scalar.kind() == YamlNode.ScalarKind.STRING && !scalar.text().isBlank()))) {
                warn(diagnostics, "CONDITIONAL_CALL", "Workflow call execution depends on a condition", condition);
            } else {
                error(diagnostics, "INVALID_CALL_CONDITION", "Workflow call condition must be a boolean or expression", condition);
                limitations.add(CallSite.Limitation.INVALID_JOB_CONFIGURATION);
            }
        }

        YamlNode strategy = job.entries().get("strategy");
        if (strategy instanceof YamlNode.Mapping mapping) {
            YamlNode matrix = mapping.entries().get("matrix");
            if (matrix != null) {
                limitations.add(CallSite.Limitation.MATRIX_EXECUTION);
                if (matrix instanceof YamlNode.Mapping
                        || (matrix instanceof YamlNode.Scalar scalar && scalar.kind() == YamlNode.ScalarKind.STRING
                        && scalar.text().contains("${{") && scalar.text().contains("}}"))) {
                    warn(diagnostics, "MATRIX_CALL", "Workflow call matrix expansion is outside static analysis", matrix);
                } else {
                    error(diagnostics, "INVALID_CALL_MATRIX", "Workflow call matrix must be a mapping or expression", matrix);
                    limitations.add(CallSite.Limitation.INVALID_JOB_CONFIGURATION);
                }
            }
        } else if (strategy != null) {
            error(diagnostics, "INVALID_CALL_STRATEGY", "Workflow call strategy must be a mapping", strategy);
            limitations.add(CallSite.Limitation.INVALID_JOB_CONFIGURATION);
        }

        YamlNode needs = job.entries().get("needs");
        if (!WorkflowJobSyntax.dependencies(needs).complete()) {
            error(diagnostics, "INVALID_CALL_NEEDS", "Workflow call dependencies must be literal job identifiers", needs);
            limitations.add(CallSite.Limitation.INVALID_JOB_CONFIGURATION);
        }
        return limitations;
    }

    private SuppliedInputs parseInputs(YamlNode node, List<ParseDiagnostic> diagnostics) {
        if (node == null) {
            return new SuppliedInputs(Map.of(), false);
        }
        if (!(node instanceof YamlNode.Mapping inputs)) {
            error(diagnostics, "INVALID_CALL_INPUTS", "Supplied workflow inputs must be a mapping", node);
            return new SuppliedInputs(Map.of(), true);
        }
        Map<String, InputValue> values = new LinkedHashMap<>();
        boolean uncertainNames = false;
        for (var entry : inputs.entries().entrySet()) {
            String name = entry.getKey();
            YamlNode valueNode = entry.getValue();
            if (!isLiteralName(name)) {
                error(diagnostics, "INVALID_CALL_INPUT_NAME", "Supplied input name must be a nonempty literal", valueNode);
                uncertainNames = true;
                continue;
            }
            InputValue value = YamlInputValues.read(valueNode);
            switch (value.kind()) {
                case EXPRESSION -> warn(diagnostics, "DYNAMIC_CALL_INPUT", "Supplied input depends on a workflow expression", valueNode);
                case NULL -> warn(diagnostics, "NULL_CALL_INPUT", "Supplied input is explicitly null", valueNode);
                case UNKNOWN -> warn(diagnostics, "UNSUPPORTED_CALL_INPUT", "Supplied input value could not be normalized", valueNode);
                default -> { }
            }
            values.put(name, value);
        }
        return new SuppliedInputs(values, uncertainNames);
    }

    private SecretUsage parseSecrets(YamlNode node, List<ParseDiagnostic> diagnostics) {
        if (node == null) {
            return new SecretUsage(SecretUsage.Mode.NONE, Set.of());
        }
        if (node instanceof YamlNode.Scalar scalar && scalar.kind() == YamlNode.ScalarKind.STRING
                && scalar.text().equals("inherit")) {
            warn(diagnostics, "INHERITED_CALL_SECRETS", "Inherited secret availability cannot be determined statically", node);
            return new SecretUsage(SecretUsage.Mode.INHERIT, Set.of());
        }
        if (!(node instanceof YamlNode.Mapping secrets)) {
            error(diagnostics, "INVALID_CALL_SECRETS", "Workflow secrets must be a named mapping or inherit", node);
            return new SecretUsage(SecretUsage.Mode.UNKNOWN, Set.of());
        }
        Set<String> names = new LinkedHashSet<>();
        boolean uncertain = false;
        for (var entry : secrets.entries().entrySet()) {
            YamlNode value = entry.getValue();
            if (!isLiteralName(entry.getKey())) {
                error(diagnostics, "INVALID_CALL_SECRET_NAME", "Supplied secret name must be a nonempty literal", value);
                uncertain = true;
                continue;
            }
            names.add(entry.getKey());
            if (!(value instanceof YamlNode.Scalar scalar) || scalar.kind() != YamlNode.ScalarKind.STRING) {
                warn(diagnostics, "UNSUPPORTED_CALL_SECRET_VALUE", "Supplied secret has an unsupported value shape", value);
                uncertain = true;
            }
        }
        return new SecretUsage(uncertain ? SecretUsage.Mode.UNKNOWN : SecretUsage.Mode.NAMED, names);
    }

    private static boolean isLiteralName(String name) {
        return !name.isBlank() && !name.contains("${{");
    }

    private static void error(List<ParseDiagnostic> diagnostics, String code, String message, YamlNode node) {
        diagnostics.add(new ParseDiagnostic(ParseDiagnostic.Severity.ERROR, code, message, node.span()));
    }

    private static void warn(List<ParseDiagnostic> diagnostics, String code, String message, YamlNode node) {
        diagnostics.add(new ParseDiagnostic(ParseDiagnostic.Severity.WARNING, code, message, node.span()));
    }

    private record SuppliedInputs(Map<String, InputValue> values, boolean uncertainNames) {
    }
}
