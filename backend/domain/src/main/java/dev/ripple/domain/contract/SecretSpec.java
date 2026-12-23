package dev.ripple.domain.contract;

/** Declared secret requirements, without secret values. */
public record SecretSpec(String name, boolean required) {
    public SecretSpec {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Secret name is required");
        }
    }
}
