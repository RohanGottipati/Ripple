package dev.ripple.domain.workflow;

/** One-based source coordinates, with an exclusive end position. */
public record SourceSpan(int startLine, int startColumn, int endLine, int endColumn) {
    public SourceSpan {
        if (startLine < 1 || startColumn < 1 || endLine < startLine || endColumn < 1
                || (startLine == endLine && endColumn < startColumn)) {
            throw new IllegalArgumentException("Invalid source coordinates");
        }
    }
}
