package dev.ripple.domain.contract;

import java.util.Objects;
import java.util.Optional;

public record InputSpec(String name, InputType type, boolean required, Optional<InputValue> defaultValue) {
    public InputSpec {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Input name is required");
        }
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(defaultValue, "defaultValue");
    }
}
