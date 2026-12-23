package dev.ripple.domain.workflow;

import java.util.Objects;
import java.util.Optional;

/** A safe, source-located explanation of invalid or unsupported workflow syntax. */
public record ParseDiagnostic(Severity severity, String code, String message, Optional<SourceSpan> sourceSpan) {
    public enum Severity {
        WARNING,
        ERROR
    }

    public ParseDiagnostic {
        Objects.requireNonNull(severity, "severity");
        if (code == null || code.isBlank() || message == null || message.isBlank()) {
            throw new IllegalArgumentException("Diagnostic code and message are required");
        }
        Objects.requireNonNull(sourceSpan, "sourceSpan");
    }
}
