package dev.ripple.domain.workflow;

import java.util.Locale;
import java.util.regex.Pattern;

/** An exact Git commit identity. */
public record CommitSha(String value) {
    private static final Pattern SHA = Pattern.compile("[0-9a-fA-F]{40}");

    public CommitSha {
        if (value == null || !SHA.matcher(value).matches()) {
            throw new IllegalArgumentException("Expected a 40-character hexadecimal commit SHA");
        }
        value = value.toLowerCase(Locale.ROOT);
    }
}
