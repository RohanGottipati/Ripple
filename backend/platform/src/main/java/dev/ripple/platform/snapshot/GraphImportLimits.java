package dev.ripple.platform.snapshot;

import java.time.Duration;
import java.util.Objects;

/** Per-import bounds, including the aggregate UTF-8 source budget. */
public record GraphImportLimits(int maxRepositories, int maxNodes, int maxEdges, int maxDepth,
                                long maxSourceBytes, Duration maxDuration) {
    public GraphImportLimits {
        Objects.requireNonNull(maxDuration, "maxDuration");
        if (maxRepositories <= 0 || maxNodes <= 0 || maxEdges <= 0 || maxDepth < 0 || maxSourceBytes <= 0
                || maxDuration.isNegative() || maxDuration.isZero()) {
            throw new IllegalArgumentException("Import limits must be positive; depth may be zero");
        }
        maxDuration.toNanos();
    }

    public static GraphImportLimits defaults() {
        return new GraphImportLimits(200, 1_000, 5_000, 20, 64L * 1024 * 1024, Duration.ofSeconds(30));
    }
}
