package dev.ripple.domain.workflow;

import dev.ripple.domain.contract.InputValue;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** A job-level call and the statically recognizable evidence about its usage. */
public record CallSite(WorkflowLocator caller, String jobId, WorkflowRef destination,
                       Map<String, InputValue> suppliedInputs, boolean uncertainInputNames, SecretUsage secrets,
                       Set<String> referencedOutputs, boolean uncertainOutputReferences,
                       Set<Limitation> limitations, Optional<SourceSpan> sourceSpan) {
    public enum Limitation {
        CONDITIONAL_EXECUTION,
        MATRIX_EXECUTION,
        INVALID_JOB_CONFIGURATION
    }

    public CallSite {
        Objects.requireNonNull(caller, "caller");
        if (jobId == null || jobId.isBlank()) {
            throw new IllegalArgumentException("Job ID is required");
        }
        Objects.requireNonNull(destination, "destination");
        suppliedInputs = Map.copyOf(suppliedInputs);
        Objects.requireNonNull(secrets, "secrets");
        referencedOutputs = Set.copyOf(referencedOutputs);
        limitations = Set.copyOf(limitations);
        Objects.requireNonNull(sourceSpan, "sourceSpan");
    }

    public CallSite(WorkflowLocator caller, String jobId, WorkflowRef destination,
                    Map<String, InputValue> suppliedInputs, boolean uncertainInputNames, SecretUsage secrets,
                    Set<String> referencedOutputs, boolean uncertainOutputReferences,
                    Optional<SourceSpan> sourceSpan) {
        this(caller, jobId, destination, suppliedInputs, uncertainInputNames, secrets, referencedOutputs,
                uncertainOutputReferences, Set.of(), sourceSpan);
    }

    public CallSite(WorkflowLocator caller, String jobId, WorkflowRef destination,
                    Map<String, InputValue> suppliedInputs, SecretUsage secrets,
                    Set<String> referencedOutputs, boolean uncertainOutputReferences,
                    Optional<SourceSpan> sourceSpan) {
        this(caller, jobId, destination, suppliedInputs, false, secrets, referencedOutputs,
                uncertainOutputReferences, sourceSpan);
    }
}
