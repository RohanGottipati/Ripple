package dev.ripple.domain.workflow;

import java.util.Objects;
import java.util.Optional;

/** The declared reference and any observed resolution to an immutable workflow. */
public record WorkflowRef(String literal, Kind kind, Optional<String> repositoryName,
                          Optional<WorkflowPath> path, Optional<String> ref,
                          Optional<WorkflowLocator> resolvedLocator, Optional<String> unresolvedReason) {
    public enum Kind {
        SAME_COMMIT,
        SHA,
        REF_LITERAL,
        UNRESOLVED
    }

    public WorkflowRef {
        Objects.requireNonNull(literal, "literal");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(repositoryName, "repositoryName");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(ref, "ref");
        Objects.requireNonNull(resolvedLocator, "resolvedLocator");
        Objects.requireNonNull(unresolvedReason, "unresolvedReason");

        if (resolvedLocator.isPresent() && unresolvedReason.isPresent()) {
            throw new IllegalArgumentException("A resolved reference cannot have an unresolved reason");
        }
        switch (kind) {
            case SAME_COMMIT -> {
                if (path.isEmpty() || repositoryName.isPresent() || ref.isPresent()) {
                    throw new IllegalArgumentException("A same-commit reference requires only a workflow path");
                }
            }
            case SHA, REF_LITERAL -> {
                if (repositoryName.isEmpty() || path.isEmpty() || ref.isEmpty()) {
                    throw new IllegalArgumentException("A remote reference requires a repository, path and ref");
                }
                if (kind == Kind.SHA) {
                    ref = Optional.of(new CommitSha(ref.orElseThrow()).value());
                }
            }
            case UNRESOLVED -> {
                if (resolvedLocator.isPresent() || unresolvedReason.isEmpty()) {
                    throw new IllegalArgumentException("An unrecognized reference requires a reason");
                }
            }
        }
    }
}
