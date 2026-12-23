package dev.ripple.domain.contract;

import java.util.Objects;
import java.util.Optional;

/** A typed scalar, explicit null, or value that cannot be resolved statically. */
public record InputValue(ValueKind kind, Optional<String> normalizedLiteral) {
    public InputValue {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(normalizedLiteral, "normalizedLiteral");
        boolean literal = switch (kind) {
            case STRING, NUMBER, BOOLEAN -> true;
            case NULL, EXPRESSION, UNKNOWN -> false;
        };
        if (literal != normalizedLiteral.isPresent()) {
            throw new IllegalArgumentException("Only literal values carry normalized scalar text");
        }
    }
}
