package dev.ripple.platform.workflow;

import dev.ripple.domain.workflow.SourceSpan;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Internal syntax tree used before extracting workflow-specific domain information. */
sealed interface YamlNode {
    Optional<SourceSpan> span();

    record Mapping(Map<String, YamlNode> entries, Optional<SourceSpan> span) implements YamlNode {
        public Mapping {
            entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }
    }

    record Sequence(List<YamlNode> elements, Optional<SourceSpan> span) implements YamlNode {
        public Sequence {
            elements = List.copyOf(elements);
        }
    }

    record Scalar(ScalarKind kind, String text, Optional<SourceSpan> span) implements YamlNode {
        // Scalar text is transient source data and should not appear in diagnostics or logs.
        @Override
        public String toString() {
            return "Scalar[kind=" + kind + ", span=" + span + "]";
        }
    }

    enum ScalarKind {
        STRING, BOOLEAN, INTEGER, FLOAT, NULL
    }
}
