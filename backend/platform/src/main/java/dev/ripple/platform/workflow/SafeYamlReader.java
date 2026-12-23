package dev.ripple.platform.workflow;

import dev.ripple.domain.workflow.ParseDiagnostic;
import dev.ripple.domain.workflow.SourceSpan;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.snakeyaml.engine.v2.api.lowlevel.Compose;
import org.snakeyaml.engine.v2.api.lowlevel.Parse;
import org.snakeyaml.engine.v2.events.CollectionStartEvent;
import org.snakeyaml.engine.v2.events.Event;
import org.snakeyaml.engine.v2.events.ScalarEvent;
import org.snakeyaml.engine.v2.exceptions.Mark;
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException;
import org.snakeyaml.engine.v2.exceptions.YamlEngineException;
import org.snakeyaml.engine.v2.nodes.MappingNode;
import org.snakeyaml.engine.v2.nodes.Node;
import org.snakeyaml.engine.v2.nodes.NodeTuple;
import org.snakeyaml.engine.v2.nodes.ScalarNode;
import org.snakeyaml.engine.v2.nodes.SequenceNode;
import org.snakeyaml.engine.v2.nodes.Tag;
import org.snakeyaml.engine.v2.resolver.CoreScalarResolver;
import org.snakeyaml.engine.v2.resolver.ScalarResolver;
import org.snakeyaml.engine.v2.schema.CoreSchema;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Reads a single, bounded YAML document without constructing application objects. */
final class SafeYamlReader {
    static final int MAX_SOURCE_BYTES = 1024 * 1024;
    static final int MAX_DEPTH = 40;
    static final int MAX_ALIASES = 50;
    static final int MAX_EVENTS = 100_000;
    static final int MAX_NODES = 50_000;
    static final int MAX_EXPANDED_SCALAR_CHARACTERS = 4 * MAX_SOURCE_BYTES;

    private static final Map<Tag, YamlNode.ScalarKind> SCALAR_KINDS = Map.of(
            Tag.STR, YamlNode.ScalarKind.STRING,
            Tag.BOOL, YamlNode.ScalarKind.BOOLEAN,
            Tag.INT, YamlNode.ScalarKind.INTEGER,
            Tag.FLOAT, YamlNode.ScalarKind.FLOAT,
            Tag.NULL, YamlNode.ScalarKind.NULL,
            // Engine recognizes shell-style placeholders, which workflow YAML preserves as text.
            Tag.ENV_TAG, YamlNode.ScalarKind.STRING);

    private static final LoadSettings SETTINGS = LoadSettings.builder()
            .setSchema(new CoreSchema() {
                @Override
                public ScalarResolver getScalarResolver() {
                    // YAML merge keys are outside the supported workflow syntax.
                    return new CoreScalarResolver(false);
                }
            })
            .setAllowDuplicateKeys(false)
            .setAllowRecursiveKeys(false)
            .setAllowNonScalarKeys(false)
            .setMaxAliasesForCollections(MAX_ALIASES)
            .setCodePointLimit(MAX_SOURCE_BYTES)
            .setUseMarks(true)
            .build();

    Result read(String source) {
        Objects.requireNonNull(source, "source");
        if (source.length() > MAX_SOURCE_BYTES
                || source.getBytes(StandardCharsets.UTF_8).length > MAX_SOURCE_BYTES) {
            return failure(diagnostic("YAML_SIZE_LIMIT", "Workflow exceeds the YAML source size limit", Optional.empty()));
        }
        try {
            inspectEvents(source);
            Optional<Node> document = new Compose(SETTINGS).composeString(source);
            if (document.isEmpty() || !(document.get() instanceof MappingNode mapping)) {
                return failure(diagnostic("YAML_ROOT_MAPPING_REQUIRED", "Workflow must be a YAML mapping",
                        document.flatMap(SafeYamlReader::span)));
            }
            YamlNode.Mapping root = (YamlNode.Mapping) convert(mapping, 1, new NodeBudget());
            return new Result(Optional.of(root), List.of());
        } catch (InvalidYaml exception) {
            return failure(exception.diagnostic);
        } catch (MarkedYamlEngineException exception) {
            return failure(diagnostic("INVALID_YAML", "Workflow contains invalid YAML",
                    exception.getProblemMark().map(SafeYamlReader::point)));
        } catch (YamlEngineException exception) {
            return failure(diagnostic("INVALID_YAML", "Workflow contains invalid YAML", Optional.empty()));
        }
    }

    // Inspect the event stream before the recursive composer can allocate a syntax tree.
    private void inspectEvents(String source) {
        int depth = 0;
        int aliases = 0;
        int events = 0;
        int documents = 0;
        for (Event event : new Parse(SETTINGS).parseString(source)) {
            if (++events > MAX_EVENTS) {
                throw invalid("YAML_EVENT_LIMIT", "Workflow exceeds the YAML event limit", event);
            }
            switch (event.getEventId()) {
                case MappingStart, SequenceStart -> {
                    if (++depth > MAX_DEPTH) {
                        throw invalid("YAML_DEPTH_LIMIT", "Workflow exceeds the YAML nesting limit", event);
                    }
                }
                case MappingEnd, SequenceEnd -> depth--;
                case Alias -> {
                    if (++aliases > MAX_ALIASES) {
                        throw invalid("YAML_ALIAS_LIMIT", "Workflow exceeds the YAML alias limit", event);
                    }
                }
                case DocumentStart -> {
                    if (++documents > 1) {
                        throw invalid("YAML_MULTIPLE_DOCUMENTS", "A workflow must contain one YAML document", event);
                    }
                }
                default -> { }
            }
            if ((event instanceof ScalarEvent scalar && scalar.getTag().isPresent())
                    || (event instanceof CollectionStartEvent collection && collection.getTag().isPresent())) {
                throw invalid("UNSUPPORTED_YAML_TAG", "Explicit YAML tags are unsupported in workflows", event);
            }
        }
    }

    private YamlNode convert(Node node, int depth, NodeBudget budget) {
        budget.consume(node, depth);
        return switch (node) {
            case MappingNode mapping -> convertMapping(mapping, depth, budget);
            case SequenceNode sequence -> {
                List<YamlNode> elements = new ArrayList<>();
                for (Node element : sequence.getValue()) {
                    elements.add(convert(element, depth + 1, budget));
                }
                yield new YamlNode.Sequence(elements, span(sequence));
            }
            case ScalarNode scalar -> {
                YamlNode.ScalarKind kind = SCALAR_KINDS.get(scalar.getTag());
                if (kind == null) {
                    throw invalid("UNSUPPORTED_YAML_TAG", "Unsupported YAML scalar type", scalar);
                }
                yield new YamlNode.Scalar(kind, scalar.getValue(), span(scalar));
            }
            default -> throw invalid("UNSUPPORTED_YAML_NODE", "Unsupported YAML structure", node);
        };
    }

    private YamlNode.Mapping convertMapping(MappingNode mapping, int depth, NodeBudget budget) {
        Map<String, YamlNode> entries = new LinkedHashMap<>();
        for (NodeTuple entry : mapping.getValue()) {
            Node key = entry.getKeyNode();
            budget.consume(key, depth + 1);
            if (!(key instanceof ScalarNode scalar) || SCALAR_KINDS.get(key.getTag()) != YamlNode.ScalarKind.STRING) {
                throw invalid("YAML_STRING_KEY_REQUIRED", "Workflow mapping keys must be strings", key);
            }
            String name = scalar.getValue();
            if (scalar.isPlain() && name.equals("<<")) {
                throw invalid("UNSUPPORTED_YAML_MERGE", "YAML merge keys are unsupported in workflows", key);
            }
            // Duplicate-key settings apply to object construction, so check composed mappings too.
            if (entries.containsKey(name)) {
                throw invalid("YAML_DUPLICATE_KEY", "Workflow contains a duplicate YAML mapping key", key);
            }
            entries.put(name, convert(entry.getValueNode(), depth + 1, budget));
        }
        return new YamlNode.Mapping(entries, span(mapping));
    }

    private static Optional<SourceSpan> span(Node node) {
        return node.getStartMark().map(start -> {
            Mark end = node.getEndMark().orElse(start);
            return new SourceSpan(start.getLine() + 1, start.getColumn() + 1,
                    end.getLine() + 1, end.getColumn() + 1);
        });
    }

    private static SourceSpan point(Mark mark) {
        return new SourceSpan(mark.getLine() + 1, mark.getColumn() + 1,
                mark.getLine() + 1, mark.getColumn() + 1);
    }

    private static InvalidYaml invalid(String code, String message, Event event) {
        return new InvalidYaml(diagnostic(code, message, event.getStartMark().map(SafeYamlReader::point)));
    }

    private static InvalidYaml invalid(String code, String message, Node node) {
        return new InvalidYaml(diagnostic(code, message, span(node)));
    }

    private static ParseDiagnostic diagnostic(String code, String message, Optional<SourceSpan> span) {
        return new ParseDiagnostic(ParseDiagnostic.Severity.ERROR, code, message, span);
    }

    private static Result failure(ParseDiagnostic diagnostic) {
        return new Result(Optional.empty(), List.of(diagnostic));
    }

    record Result(Optional<YamlNode.Mapping> root, List<ParseDiagnostic> diagnostics) {
        Result {
            diagnostics = List.copyOf(diagnostics);
        }
    }

    private static final class InvalidYaml extends RuntimeException {
        private final ParseDiagnostic diagnostic;

        private InvalidYaml(ParseDiagnostic diagnostic) {
            super(diagnostic.message());
            this.diagnostic = diagnostic;
        }
    }

    private static final class NodeBudget {
        private int remaining = MAX_NODES;
        private int remainingScalarCharacters = MAX_EXPANDED_SCALAR_CHARACTERS;

        void consume(Node node, int depth) {
            if (node.isRecursive()) {
                throw invalid("YAML_RECURSIVE_ALIAS", "Recursive YAML aliases are unsupported", node);
            }
            if (depth > MAX_DEPTH) {
                throw invalid("YAML_DEPTH_LIMIT", "Workflow exceeds the YAML nesting limit", node);
            }
            if (--remaining < 0) {
                throw invalid("YAML_NODE_LIMIT", "Workflow exceeds the expanded YAML node limit", node);
            }
            // Aliases can repeat long scalar strings even when the number of expanded nodes is small.
            if (node instanceof ScalarNode scalar) {
                remainingScalarCharacters -= scalar.getValue().length();
                if (remainingScalarCharacters < 0) {
                    throw invalid("YAML_EXPANDED_TEXT_LIMIT", "Workflow exceeds the expanded YAML text limit", node);
                }
            }
        }
    }
}
