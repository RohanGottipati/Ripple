package dev.ripple.platform.source;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.ripple.domain.workflow.CommitSha;
import dev.ripple.domain.workflow.RepositoryId;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.domain.workflow.WorkflowPath;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static dev.ripple.platform.source.SourceResult.Status.*;

/** Local immutable fixture inventory; content is always read at an exact commit. */
public final class FixtureRepositorySource implements RepositorySource {
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final int MAX_DIRECTORY_ENTRIES = 10_000;
    private final Path root;
    private final Map<RepositoryId, Entry> repositories;
    private final Map<String, Entry> byName;

    public FixtureRepositorySource(Path root) throws IOException {
        this.root = root.toRealPath();
        var mapper = new ObjectMapper();
        Manifest manifest = mapper.readValue(readBounded(inside(this.root.resolve("org-manifest.json"))), Manifest.class);
        var entries = new HashMap<RepositoryId, Entry>();
        var names = new HashMap<String, Entry>();
        var directories = new HashSet<String>();
        for (Entry entry : manifest.repositories()) {
            validate(entry);
            if (entries.putIfAbsent(entry.repository().id(), entry) != null
                    || names.putIfAbsent(normalizeName(entry.repository().name()), entry) != null
                    || !directories.add(entry.directory())) {
                throw new IllegalArgumentException("Duplicate fixture repository identity");
            }
        }
        repositories = Map.copyOf(entries);
        byName = Map.copyOf(names);
    }

    private static void validate(Entry entry) {
        String name = entry.repository().name();
        if (!name.matches("[A-Za-z0-9_-]+/[A-Za-z0-9._-]+")
                || !entry.directory().matches("[A-Za-z0-9_-][A-Za-z0-9._-]*")) {
            throw new IllegalArgumentException("Invalid fixture repository name or directory");
        }
        if (!entry.commits().containsAll(entry.tags().values()) || !entry.commits().containsAll(entry.branches().values())) {
            throw new IllegalArgumentException("Fixture refs must point to declared commits");
        }
        for (String commit : entry.commits()) {
            if (!new CommitSha(commit).value().equals(commit)) {
                throw new IllegalArgumentException("Fixture commit SHAs must be canonical lowercase");
            }
        }
        if (!Set.of(FOUND, INACCESSIBLE, RATE_LIMITED).contains(entry.availability())) {
            throw new IllegalArgumentException("Invalid fixture availability status");
        }
    }

    private static String normalizeName(String name) { return name.toLowerCase(Locale.ROOT); }

    /** The manifest's intended demo selection, including explicitly requested candidate revisions. */
    public Map<RepositoryId, List<String>> demoSelection() {
        var selected = new LinkedHashMap<RepositoryId, List<String>>();
        repositories.values().stream().sorted(Comparator.comparing(entry -> entry.repository().id().id()))
                .filter(entry -> !entry.scanRefs().isEmpty())
                .forEach(entry -> selected.put(entry.repository().id(), List.copyOf(entry.scanRefs())));
        return Map.copyOf(selected);
    }

    @Override
    public SourceResult<RepositoryRef> repository(Set<RepositoryId> scope, RepositoryId id) {
        var result = entry(scope, id);
        return result.value().map(entry -> SourceResult.found(entry.repository()))
                .orElseGet(() -> SourceResult.failure(result.status()));
    }

    @Override
    public SourceResult<RepositoryRef> repository(Set<RepositoryId> scope, String name) {
        Entry entry = byName.get(normalizeName(name));
        if (entry == null) {
            return SourceResult.failure(MISSING_REPOSITORY);
        }
        return repository(scope, entry.repository().id());
    }

    private SourceResult<Entry> entry(Set<RepositoryId> scope, RepositoryId id) {
        if (!scope.contains(id)) {
            return SourceResult.failure(OUT_OF_SCOPE);
        }
        Entry entry = repositories.get(id);
        if (entry == null) {
            return SourceResult.failure(MISSING_REPOSITORY);
        }
        return entry.availability() == FOUND ? SourceResult.found(entry) : SourceResult.failure(entry.availability());
    }

    @Override
    public SourceResult<CommitSha> resolve(Set<RepositoryId> scope, RepositoryId id, String ref) {
        var result = entry(scope, id);
        if (result.value().isEmpty()) {
            return SourceResult.failure(result.status());
        }
        Entry entry = result.value().orElseThrow();
        String sha = ref.matches("[0-9a-fA-F]{40}") ? ref.toLowerCase(Locale.ROOT)
                : entry.tags().getOrDefault(ref, entry.branches().get(ref));
        if (sha == null || !entry.commits().contains(sha)) {
            return SourceResult.failure(MISSING_REF);
        }
        return SourceResult.found(new CommitSha(sha));
    }

    @Override
    public SourceResult<List<WorkflowPath>> listWorkflows(Set<RepositoryId> scope, RepositoryId id, CommitSha commit) {
        var result = entry(scope, id);
        if (result.value().isEmpty()) {
            return SourceResult.failure(result.status());
        }
        Entry entry = result.value().orElseThrow();
        if (!entry.commits().contains(commit.value())) {
            return SourceResult.failure(MISSING_REF);
        }
        try {
            Path revision = inside(revision(entry, commit));
            Path directory = inside(revision.resolve(".github/workflows"));
            try (var files = Files.list(directory)) {
                var paths = files.limit(MAX_DIRECTORY_ENTRIES + 1L).toList();
                if (paths.size() > MAX_DIRECTORY_ENTRIES) {
                    return SourceResult.failure(LIMIT_EXCEEDED);
                }
                var workflows = new ArrayList<WorkflowPath>();
                for (Path file : paths) {
                    if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file)) {
                        try {
                            workflows.add(new WorkflowPath(".github/workflows/" + file.getFileName()));
                        } catch (IllegalArgumentException ignored) {
                            // Non-workflow files are outside the inventory.
                        }
                    }
                }
                return SourceResult.found(workflows.stream().sorted(Comparator.comparing(WorkflowPath::value)).toList());
            } catch (NoSuchFileException missingDirectory) {
                return SourceResult.found(List.of());
            }
        } catch (NoSuchFileException exception) {
            // A declared revision with no directory is incomplete fixture data.
            if (Files.isDirectory(revision(entry, commit))) {
                return SourceResult.found(List.of());
            }
            return SourceResult.failure(MISSING_REF);
        } catch (AccessDeniedException exception) {
            return SourceResult.failure(INACCESSIBLE);
        } catch (IOException | UncheckedIOException exception) {
            return SourceResult.failure(READ_ERROR);
        }
    }

    @Override
    public SourceResult<String> readWorkflow(Set<RepositoryId> scope, WorkflowLocator locator) {
        var result = entry(scope, locator.repository());
        if (result.value().isEmpty()) {
            return SourceResult.failure(result.status());
        }
        Entry entry = result.value().orElseThrow();
        if (!entry.commits().contains(locator.commit().value())) {
            return SourceResult.failure(MISSING_REF);
        }
        try {
            byte[] bytes = readBounded(inside(revision(entry, locator.commit()).resolve(locator.path().value())));
            return SourceResult.found(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        } catch (NoSuchFileException exception) {
            return SourceResult.failure(MISSING_WORKFLOW);
        } catch (AccessDeniedException exception) {
            return SourceResult.failure(INACCESSIBLE);
        } catch (SizeLimitException exception) {
            return SourceResult.failure(LIMIT_EXCEEDED);
        } catch (IOException exception) {
            return SourceResult.failure(READ_ERROR);
        }
    }

    private Path revision(Entry entry, CommitSha commit) {
        return root.resolve("repositories").resolve(entry.directory()).resolve(commit.value());
    }

    private Path inside(Path path) throws IOException {
        if (!path.normalize().startsWith(root)) {
            throw new AccessDeniedException("Path is outside the fixture root");
        }
        // A symlink inside the root could also bypass the selected repository or exact commit.
        Path current = root;
        for (Path part : root.relativize(path.normalize())) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) {
                throw new AccessDeniedException("Symbolic links are outside the fixture source model");
            }
        }
        Path real = path.toRealPath();
        if (!real.startsWith(root)) {
            throw new AccessDeniedException("Path is outside the fixture root");
        }
        return real;
    }

    private static byte[] readBounded(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            throw new IOException("Expected a regular fixture file");
        }
        try (InputStream input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_FILE_BYTES + 1);
            if (bytes.length > MAX_FILE_BYTES) {
                throw new SizeLimitException();
            }
            return bytes;
        }
    }

    private record Manifest(List<Entry> repositories) {}
    private record Entry(RepositoryRef repository, String directory, SourceResult.Status availability, Set<String> commits,
                         Map<String, String> branches, Map<String, String> tags, List<String> scanRefs) {}
    private static final class SizeLimitException extends IOException {}
}
