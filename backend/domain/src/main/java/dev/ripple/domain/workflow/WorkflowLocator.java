package dev.ripple.domain.workflow;

import java.util.Objects;

/** Identifies one immutable revision of a workflow. */
public record WorkflowLocator(RepositoryId repository, WorkflowPath path, CommitSha commit) {
    public WorkflowLocator {
        Objects.requireNonNull(repository, "repository");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(commit, "commit");
    }
}
