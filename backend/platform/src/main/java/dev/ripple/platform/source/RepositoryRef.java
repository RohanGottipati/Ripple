package dev.ripple.platform.source;

import dev.ripple.domain.workflow.RepositoryId;

import java.util.Objects;

/** Canonical repository inventory metadata. */
public record RepositoryRef(RepositoryId id, String name, String defaultRef) {
    public RepositoryRef {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(defaultRef, "defaultRef");
    }
}
