package dev.ripple.platform.workflow;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Shared understanding of job identifiers and their declared dependencies. */
final class WorkflowJobSyntax {
    private static final Pattern JOB_ID = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");

    private WorkflowJobSyntax() {
    }

    static boolean validJobId(String name) {
        return JOB_ID.matcher(name).matches();
    }

    static Dependencies dependencies(YamlNode needs) {
        Set<String> names = new LinkedHashSet<>();
        boolean complete = true;
        if (needs instanceof YamlNode.Scalar scalar && isJobId(scalar)) {
            names.add(scalar.text());
        } else if (needs instanceof YamlNode.Sequence sequence) {
            for (YamlNode element : sequence.elements()) {
                if (element instanceof YamlNode.Scalar scalar && isJobId(scalar)) {
                    names.add(scalar.text());
                } else {
                    complete = false;
                }
            }
        } else if (needs != null) {
            complete = false;
        }
        return new Dependencies(names, complete);
    }

    private static boolean isJobId(YamlNode.Scalar scalar) {
        return scalar.kind() == YamlNode.ScalarKind.STRING && validJobId(scalar.text());
    }

    record Dependencies(Set<String> names, boolean complete) {
        Dependencies {
            names = Set.copyOf(names);
        }
    }
}
