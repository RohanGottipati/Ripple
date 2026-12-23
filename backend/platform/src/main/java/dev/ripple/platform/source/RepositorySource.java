package dev.ripple.platform.source;

import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;

import java.util.List;
import java.util.Set;

/** Read-only source port. Every operation is restricted to the selected repository IDs. */
public interface RepositorySource {
    SourceResult<RepositoryRef> repository(Set<RepositoryId> scope, RepositoryId id);
    SourceResult<RepositoryRef> repository(Set<RepositoryId> scope, String name);
    SourceResult<CommitSha> resolve(Set<RepositoryId> scope, RepositoryId id, String ref);
    SourceResult<List<WorkflowPath>> listWorkflows(Set<RepositoryId> scope, RepositoryId id, CommitSha commit);
    SourceResult<String> readWorkflow(Set<RepositoryId> scope, WorkflowLocator locator);
}
