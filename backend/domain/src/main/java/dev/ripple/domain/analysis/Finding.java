package dev.ripple.domain.analysis;

import java.util.Comparator;
import java.util.Optional;

/** Static evidence for a failure or an indeterminate check. */
public record Finding(Code code, Severity severity, String field, Optional<String> expected,
                      Optional<String> observed) {
    static final Comparator<Finding> ORDER = Comparator.comparing((Finding finding) -> finding.code().name())
            .thenComparing(Finding::field);

    public enum Severity { FAILURE, REVIEW }

    public enum Code {
        CALL_LIMITATION, CONTRACT_UNAVAILABLE, INPUT_NAMES_UNKNOWN, MISSING_REQUIRED_INPUT, UNDECLARED_INPUT,
        INPUT_TYPE_MISMATCH, INPUT_VALUE_UNKNOWN, INPUT_DEFAULT_UNKNOWN, INPUT_DEFAULT_CHANGED,
        SECRET_NAMES_UNKNOWN, MISSING_REQUIRED_SECRET, UNDECLARED_SECRET, OUTPUT_REFERENCES_UNKNOWN,
        UNDECLARED_REFERENCED_OUTPUT, OUTPUT_VALUE_UNVERIFIED, WORKFLOW_BEHAVIOR_CHANGED,
        WORKFLOW_BEHAVIOR_UNAVAILABLE, OUTPUT_BINDING_CHANGED, LOCAL_CANDIDATE_CALL_UNOBSERVED
    }

    static Finding failure(Code code, String field, String expected, String observed) {
        return new Finding(code, Severity.FAILURE, field, Optional.ofNullable(expected), Optional.ofNullable(observed));
    }

    static Finding review(Code code, String field, String expected, String observed) {
        return new Finding(code, Severity.REVIEW, field, Optional.ofNullable(expected), Optional.ofNullable(observed));
    }
}
