package dev.ripple.platform.workflow;

import dev.ripple.domain.workflow.ParseDiagnostic;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds simple output references and flags expression shapes whose usage is uncertain. */
final class OutputReferenceScanner {
    private static final String IDENTIFIER = "[A-Za-z_][A-Za-z0-9_-]*";
    private static final Pattern JOB_ID = Pattern.compile(IDENTIFIER);
    private static final String DOT = "\\s*\\.\\s*";
    private static final Pattern SIMPLE_REFERENCE = Pattern.compile(
            "(needs|jobs)" + DOT + "(" + IDENTIFIER + ")" + DOT + "outputs" + DOT + "(" + IDENTIFIER + ")",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTEXT = Pattern.compile(
            "(?<![A-Za-z0-9_.-])(needs|jobs)(?![A-Za-z0-9_-])", Pattern.CASE_INSENSITIVE);
    private static final Pattern JOB_PROPERTY = Pattern.compile(DOT + "(" + IDENTIFIER + ")");
    private static final Pattern RESULT_PROPERTY = Pattern.compile(DOT + "result(?![A-Za-z0-9_-])",
            Pattern.CASE_INSENSITIVE);

    private final Set<String> callJobs;
    private final List<ParseDiagnostic> diagnostics;
    private final Map<String, Set<String>> outputs = new HashMap<>();
    private final Set<String> uncertainJobs = new LinkedHashSet<>();
    private final Map<String, Set<String>> caseInsensitiveJobs = new HashMap<>();

    OutputReferenceScanner(Set<String> callJobs, List<ParseDiagnostic> diagnostics) {
        this.callJobs = Set.copyOf(callJobs);
        this.diagnostics = diagnostics;
        for (String job : callJobs) {
            caseInsensitiveJobs.computeIfAbsent(job.toLowerCase(Locale.ROOT), ignored -> new LinkedHashSet<>()).add(job);
        }
    }

    void scan(YamlNode.Mapping root, YamlNode.Mapping jobs) {
        for (YamlNode node : jobs.entries().values()) {
            if (node instanceof YamlNode.Mapping job) {
                Scope scope = jobScope(job.entries().get("needs"));
                for (var field : job.entries().entrySet()) {
                    if (!field.getKey().equals("uses") && !field.getKey().equals("needs")
                            && !field.getKey().equals("steps")) {
                        scanNode(field.getValue(), scope);
                    }
                }
                scanImplicitCondition(job.entries().get("if"), scope);
                if (job.entries().get("steps") instanceof YamlNode.Sequence steps) {
                    for (YamlNode step : steps.elements()) {
                        if (step instanceof YamlNode.Mapping mapping) {
                            for (var field : mapping.entries().entrySet()) {
                                if (!field.getKey().equals("uses")) {
                                    scanNode(field.getValue(), scope);
                                }
                            }
                            scanImplicitCondition(mapping.entries().get("if"), scope);
                        }
                    }
                }
            }
        }

        // A reusable wrapper can also forward a called job's output in its own contract.
        if (root.entries().get("on") instanceof YamlNode.Mapping events
                && events.entries().get("workflow_call") instanceof YamlNode.Mapping declaration
                && declaration.entries().get("outputs") instanceof YamlNode.Mapping declaredOutputs) {
            Scope scope = new Scope("jobs", callJobs, true);
            for (YamlNode node : declaredOutputs.entries().values()) {
                if (node instanceof YamlNode.Mapping output && output.entries().get("value") != null) {
                    scanNode(output.entries().get("value"), scope);
                }
            }
        }
    }

    Set<String> referencedOutputs(String job) {
        return outputs.getOrDefault(job, Set.of());
    }

    boolean uncertain(String job) {
        return uncertainJobs.contains(job);
    }

    private Scope jobScope(YamlNode needs) {
        Set<String> dependencies = new LinkedHashSet<>();
        boolean complete = true;
        if (needs instanceof YamlNode.Scalar scalar && isJobId(scalar)) {
            dependencies.add(scalar.text());
        } else if (needs instanceof YamlNode.Sequence sequence) {
            for (YamlNode element : sequence.elements()) {
                if (element instanceof YamlNode.Scalar scalar && isJobId(scalar)) {
                    dependencies.add(scalar.text());
                } else {
                    complete = false;
                }
            }
        } else if (needs != null) {
            complete = false;
        }
        return new Scope("needs", dependencies, complete);
    }

    private boolean isJobId(YamlNode.Scalar scalar) {
        return scalar.kind() == YamlNode.ScalarKind.STRING && JOB_ID.matcher(scalar.text()).matches();
    }

    private void scanNode(YamlNode node, Scope scope) {
        switch (node) {
            case YamlNode.Mapping mapping -> {
                for (YamlNode value : mapping.entries().values()) {
                    scanNode(value, scope);
                }
            }
            case YamlNode.Sequence sequence -> {
                for (YamlNode item : sequence.elements()) {
                    scanNode(item, scope);
                }
            }
            case YamlNode.Scalar scalar -> {
                if (scalar.kind() == YamlNode.ScalarKind.STRING) {
                    scanInterpolations(scalar, scope);
                }
            }
        }
    }

    private void scanImplicitCondition(YamlNode node, Scope scope) {
        if (node instanceof YamlNode.Scalar scalar && scalar.kind() == YamlNode.ScalarKind.STRING
                && !scalar.text().contains("${{")) {
            inspectExpression(scalar.text(), true, scope, scalar);
        }
    }

    private void scanInterpolations(YamlNode.Scalar scalar, Scope scope) {
        String text = scalar.text();
        int cursor = 0;
        int start;
        while ((start = text.indexOf("${{", cursor)) >= 0) {
            int bodyStart = start + 3;
            int end = expressionEnd(text, bodyStart);
            boolean complete = end >= 0;
            inspectExpression(text.substring(bodyStart, complete ? end : text.length()), complete, scope, scalar);
            if (!complete) {
                return;
            }
            cursor = end + 2;
        }
    }

    private int expressionEnd(String text, int start) {
        boolean quoted = false;
        for (int index = start; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '\'') {
                if (quoted && index + 1 < text.length() && text.charAt(index + 1) == '\'') {
                    index++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted && text.startsWith("}}", index)) {
                return index;
            }
        }
        return -1;
    }

    private void inspectExpression(String expression, boolean complete, Scope scope, YamlNode source) {
        Matcher simple = SIMPLE_REFERENCE.matcher(expression.strip());
        if (complete && simple.matches() && simple.group(1).equalsIgnoreCase(scope.context())) {
            String job = simple.group(2);
            if (scope.complete() && callJobs.contains(job) && scope.availableJobs().contains(job)) {
                outputs.computeIfAbsent(job, ignored -> new LinkedHashSet<>()).add(simple.group(3));
            } else {
                markUncertain(matchingJobs(job), source);
            }
            return;
        }

        String unquoted = maskQuotedStrings(expression);
        Matcher context = CONTEXT.matcher(unquoted);
        while (context.find()) {
            if (!context.group(1).equalsIgnoreCase(scope.context())) {
                continue;
            }
            Matcher jobAccess = JOB_PROPERTY.matcher(unquoted).region(context.end(), unquoted.length());
            if (jobAccess.lookingAt()) {
                // Looking at a job's result alone is not an output reference.
                Matcher result = RESULT_PROPERTY.matcher(unquoted).region(jobAccess.end(), unquoted.length());
                if (!result.lookingAt()) {
                    markUncertain(matchingJobs(jobAccess.group(1)), source);
                }
                continue;
            }
            // Index access, wildcard access, or an entire context can refer to any available job.
            Set<String> possible = !scope.complete() || scope.availableJobs().isEmpty()
                    ? callJobs : scope.availableJobs();
            markUncertain(possible, source);
        }
    }

    private Set<String> matchingJobs(String name) {
        if (callJobs.contains(name)) {
            return Set.of(name);
        }
        return caseInsensitiveJobs.getOrDefault(name.toLowerCase(Locale.ROOT), Set.of());
    }

    private void markUncertain(Set<String> jobs, YamlNode source) {
        if (uncertainJobs.size() == callJobs.size()) {
            return;
        }
        boolean newlyUncertain = false;
        for (String job : jobs) {
            if (callJobs.contains(job)) {
                newlyUncertain |= uncertainJobs.add(job);
            }
        }
        if (newlyUncertain) {
            diagnostics.add(new ParseDiagnostic(ParseDiagnostic.Severity.WARNING, "UNCERTAIN_OUTPUT_REFERENCE",
                    "Workflow output usage could not be determined statically", source.span()));
        }
    }

    /** Removes string-literal contents so quoted examples do not become output evidence. */
    private String maskQuotedStrings(String expression) {
        StringBuilder unquoted = new StringBuilder(expression);
        boolean quoted = false;
        for (int index = 0; index < expression.length(); index++) {
            char character = expression.charAt(index);
            if (character == '\'') {
                unquoted.setCharAt(index, ' ');
                if (quoted && index + 1 < expression.length() && expression.charAt(index + 1) == '\'') {
                    unquoted.setCharAt(++index, ' ');
                } else {
                    quoted = !quoted;
                }
            } else if (quoted) {
                unquoted.setCharAt(index, ' ');
            }
        }
        return unquoted.toString();
    }

    private record Scope(String context, Set<String> availableJobs, boolean complete) {
    }
}
