package dev.ripple.domain.contract;

/** The observed kind of a supplied input or declared default. */
public enum ValueKind {
    STRING,
    NUMBER,
    BOOLEAN,
    NULL,
    EXPRESSION,
    UNKNOWN
}
