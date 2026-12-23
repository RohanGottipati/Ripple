package dev.ripple.domain.workflow;

import java.util.Locale;

/** Stable provider-assigned identity, independent of a repository's display name. */
public record RepositoryId(String provider, String id) {
    public RepositoryId {
        if (provider == null || provider.isBlank() || id == null || id.isBlank()) {
            throw new IllegalArgumentException("Repository provider and ID are required");
        }
        provider = provider.toLowerCase(Locale.ROOT);
    }
}
