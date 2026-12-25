package dev.ripple.domain.analysis;

import dev.ripple.domain.workflow.WorkflowLocator;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Compares two immutable revisions of the same reusable workflow. */
public record AnalysisRequest(UUID snapshotId, WorkflowLocator baseline, WorkflowLocator candidate, Scenario scenario,
                              Set<CallId> eligibleCalls, Set<String> movingRefs) {
    public enum Scenario { EXPOSURE_ONLY, PROPOSED_UPGRADE }

    public AnalysisRequest {
        Objects.requireNonNull(snapshotId, "snapshotId");
        Objects.requireNonNull(baseline, "baseline");
        Objects.requireNonNull(candidate, "candidate");
        Objects.requireNonNull(scenario, "scenario");
        eligibleCalls = Set.copyOf(eligibleCalls);
        movingRefs = Set.copyOf(movingRefs);
        if (!baseline.repository().equals(candidate.repository()) || !baseline.path().equals(candidate.path())
                || baseline.commit().equals(candidate.commit())) {
            throw new IllegalArgumentException("Comparison requires two distinct revisions of the same workflow");
        }
        if (movingRefs.stream().anyMatch(String::isBlank)
                || scenario == Scenario.EXPOSURE_ONLY && !eligibleCalls.isEmpty()
                || scenario == Scenario.PROPOSED_UPGRADE && !movingRefs.isEmpty()) {
            throw new IllegalArgumentException("Exposure uses moving refs; proposed upgrades use explicit call IDs");
        }
    }
}
