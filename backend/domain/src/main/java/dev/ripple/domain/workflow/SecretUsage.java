package dev.ripple.domain.workflow;

import java.util.Objects;
import java.util.Set;

/** How a caller supplies secrets. Stores names only. */
public record SecretUsage(Mode mode, Set<String> names) {
    public enum Mode {
        NONE,
        NAMED,
        INHERIT,
        UNKNOWN
    }

    public SecretUsage {
        Objects.requireNonNull(mode, "mode");
        names = Set.copyOf(names);
        if ((mode == Mode.NONE || mode == Mode.INHERIT) && !names.isEmpty()) {
            throw new IllegalArgumentException("Only named or partially understood secret usage can carry names");
        }
    }
}
