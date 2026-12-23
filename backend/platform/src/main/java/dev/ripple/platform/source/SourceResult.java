package dev.ripple.platform.source;

import java.util.Objects;
import java.util.Optional;

/** A source observation with an explicit failure category. */
public record SourceResult<T>(Status status, Optional<T> value) {
    public enum Status {
        FOUND, OUT_OF_SCOPE, MISSING_REPOSITORY, INACCESSIBLE, MISSING_REF,
        MISSING_WORKFLOW, RATE_LIMITED, LIMIT_EXCEEDED, READ_ERROR
    }

    public SourceResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(value, "value");
        if ((status == Status.FOUND) != value.isPresent()) {
            throw new IllegalArgumentException("Only a found source result contains a value");
        }
    }

    public static <T> SourceResult<T> found(T value) {
        return new SourceResult<>(Status.FOUND, Optional.of(value));
    }

    public static <T> SourceResult<T> failure(Status status) {
        return new SourceResult<>(status, Optional.empty());
    }
}
