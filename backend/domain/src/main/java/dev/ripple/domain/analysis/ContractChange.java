package dev.ripple.domain.analysis;

import java.util.Optional;

/** A supported change in a reusable workflow's declared interface. */
public record ContractChange(Code code, String field, Optional<String> before, Optional<String> after) {
    public enum Code {
        INPUT_ADDED, INPUT_REMOVED, INPUT_REQUIRED_CHANGED, INPUT_TYPE_CHANGED, INPUT_DEFAULT_CHANGED,
        SECRET_ADDED, SECRET_REMOVED, SECRET_REQUIRED_CHANGED, OUTPUT_ADDED, OUTPUT_REMOVED
    }
}
