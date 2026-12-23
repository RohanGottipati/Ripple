package dev.ripple.platform.workflow;

import dev.ripple.domain.workflow.ParseDiagnostic;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;
import dev.ripple.domain.workflow.WorkflowRef;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Recognizes literal workflow destinations before repository discovery resolves remote refs. */
final class WorkflowReferenceParser {
    private static final Pattern OWNER = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern REPOSITORY = Pattern.compile("[A-Za-z0-9._-]+");
    private static final Pattern SHA = Pattern.compile("[0-9a-fA-F]{40}");
    private static final String WORKFLOW_DIRECTORY = "/.github/workflows/";

    WorkflowRef parse(WorkflowLocator caller, YamlNode.Mapping job, List<ParseDiagnostic> diagnostics) {
        YamlNode node = job.entries().get("uses");
        if (node == null) {
            return unresolved("MISSING_WORKFLOW_REFERENCE", "Reusable workflow call has no uses destination", job, diagnostics);
        }
        if (!(node instanceof YamlNode.Scalar scalar) || scalar.kind() != YamlNode.ScalarKind.STRING
                || scalar.text().isBlank()) {
            return unresolved("INVALID_WORKFLOW_REFERENCE", "Reusable workflow destination must be a literal string", node, diagnostics);
        }
        String literal = scalar.text();
        if (literal.contains("${{")) {
            return unresolved("DYNAMIC_WORKFLOW_REFERENCE", "Reusable workflow destinations cannot contain expressions", node, diagnostics);
        }
        try {
            if (literal.startsWith("./") || literal.startsWith("$/")) {
                String pathText = literal.substring(2);
                if (!pathText.contains("@")) {
                    WorkflowPath path = new WorkflowPath(pathText);
                    WorkflowLocator target = new WorkflowLocator(caller.repository(), path, caller.commit());
                    return new WorkflowRef(literal, WorkflowRef.Kind.SAME_COMMIT, Optional.empty(), Optional.of(path),
                            Optional.empty(), Optional.of(target), Optional.empty());
                }
            } else {
                Optional<WorkflowRef> remote = remoteReference(literal);
                if (remote.isPresent()) {
                    return remote.orElseThrow();
                }
            }
        } catch (IllegalArgumentException exception) {
            // Invalid paths are reported with a safe diagnostic below.
        }
        return unresolved("INVALID_WORKFLOW_REFERENCE", "Reusable workflow destination has an unsupported or invalid path or ref",
                node, diagnostics);
    }

    private Optional<WorkflowRef> remoteReference(String literal) {
        int directory = literal.indexOf(WORKFLOW_DIRECTORY);
        if (directory < 1) {
            return Optional.empty();
        }
        String repositoryName = literal.substring(0, directory);
        String[] parts = repositoryName.split("/", -1);
        if (parts.length != 2 || !OWNER.matcher(parts[0]).matches() || !REPOSITORY.matcher(parts[1]).matches()
                || parts[1].equals(".") || parts[1].equals("..")) {
            return Optional.empty();
        }
        int delimiter = literal.indexOf('@', directory + WORKFLOW_DIRECTORY.length());
        if (delimiter < 0) {
            return Optional.empty();
        }
        WorkflowPath path = new WorkflowPath(literal.substring(directory + 1, delimiter));
        String ref = literal.substring(delimiter + 1);
        if (!validRef(ref)) {
            return Optional.empty();
        }
        WorkflowRef.Kind kind = SHA.matcher(ref).matches() ? WorkflowRef.Kind.SHA : WorkflowRef.Kind.REF_LITERAL;
        return Optional.of(new WorkflowRef(literal, kind, Optional.of(repositoryName), Optional.of(path),
                Optional.of(ref), Optional.empty(), Optional.empty()));
    }

    private boolean validRef(String ref) {
        if (ref.isEmpty() || ref.equals("@") || ref.startsWith("refs/") || ref.endsWith(".")
                || ref.contains("..") || ref.contains("@{")) {
            return false;
        }
        if (ref.codePoints().anyMatch(character -> Character.isWhitespace(character)
                || Character.isISOControl(character) || "~^:?*[\\".indexOf(character) >= 0)) {
            return false;
        }
        for (String part : ref.split("/", -1)) {
            if (part.isEmpty() || part.startsWith(".") || part.endsWith(".lock")) {
                return false;
            }
        }
        return true;
    }

    private WorkflowRef unresolved(String code, String message, YamlNode node, List<ParseDiagnostic> diagnostics) {
        diagnostics.add(new ParseDiagnostic(ParseDiagnostic.Severity.ERROR, code, message, node.span()));
        // Unsupported uses values can contain arbitrary expressions or credentials.
        return new WorkflowRef("", WorkflowRef.Kind.UNRESOLVED, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.of(code));
    }
}
