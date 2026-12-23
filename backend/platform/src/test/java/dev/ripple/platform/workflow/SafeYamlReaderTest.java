package dev.ripple.platform.workflow;

import dev.ripple.domain.workflow.ParseDiagnostic;
import dev.ripple.domain.workflow.SourceSpan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SafeYamlReaderTest {
    private final SafeYamlReader reader = new SafeYamlReader();

    @Test
    void preservesGithubOnKeyAndYamlScalarTypes() {
        var result = reader.read("""
                on:
                  workflow_call:
                    inputs:
                      enabled:
                        default: false
                      label:
                        default: 'false'
                      version:
                        default: 21
                      text_version:
                        default: "21"
                      fraction:
                        default: 1.5
                      explicit_null:
                        default: null
                      empty_null:
                        default:
                      absent: {}
                jobs:
                  build:
                    steps:
                      - uses: actions/checkout@v4
                """);

        assertThat(result.diagnostics()).isEmpty();
        YamlNode.Mapping root = result.root().orElseThrow();
        var on = mapping(root, "on");
        var inputs = mapping(mapping(on, "workflow_call"), "inputs");
        assertScalar(mapping(inputs, "enabled"), "default", YamlNode.ScalarKind.BOOLEAN, "false");
        assertScalar(mapping(inputs, "label"), "default", YamlNode.ScalarKind.STRING, "false");
        assertScalar(mapping(inputs, "version"), "default", YamlNode.ScalarKind.INTEGER, "21");
        assertScalar(mapping(inputs, "text_version"), "default", YamlNode.ScalarKind.STRING, "21");
        assertScalar(mapping(inputs, "fraction"), "default", YamlNode.ScalarKind.FLOAT, "1.5");
        assertScalar(mapping(inputs, "explicit_null"), "default", YamlNode.ScalarKind.NULL, "null");
        assertScalar(mapping(inputs, "empty_null"), "default", YamlNode.ScalarKind.NULL, "");
        assertThat(mapping(inputs, "absent").entries()).doesNotContainKey("default");
        var jobs = mapping(root, "jobs");
        var steps = (YamlNode.Sequence) mapping(jobs, "build").entries().get("steps");
        var step = (YamlNode.Mapping) steps.elements().getFirst();
        assertScalar(step, "uses", YamlNode.ScalarKind.STRING, "actions/checkout@v4");
    }

    @Test
    void retainsSourceCoordinatesAndKeepsTheSyntaxTreeImmutable() {
        var root = reader.read("on: workflow_call\n").root().orElseThrow();
        var on = (YamlNode.Scalar) root.entries().get("on");
        assertThat(on.span()).contains(new SourceSpan(1, 5, 1, 18));
        assertThatThrownBy(() -> root.entries().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(on.toString()).doesNotContain("workflow_call");
    }

    @Test
    void acceptsBoundedAnchorsAndAliases() {
        var result = reader.read("""
                first: &shared
                  value: true
                second: *shared
                """);

        assertThat(result.diagnostics()).isEmpty();
        var root = result.root().orElseThrow();
        assertThat(mapping(root, "first").entries()).isEqualTo(mapping(root, "second").entries());
    }

    @Test
    void duplicateKeysAreRejectedEvenWhenQuotedAndNested() {
        var result = reader.read("""
                jobs:
                  build: {}
                  "build": {}
                """);

        assertFailure(result, "YAML_DUPLICATE_KEY");
        assertThat(result.diagnostics().getFirst().sourceSpan().orElseThrow().startLine()).isEqualTo(3);
    }

    @ParameterizedTest
    @CsvSource(value = {
            "'jobs: [', INVALID_YAML",
            "'- item', YAML_ROOT_MAPPING_REQUIRED",
            "'', YAML_ROOT_MAPPING_REQUIRED",
            "'jobs: !!java.net.URL http://example.com', UNSUPPORTED_YAML_TAG",
            "'jobs: !ENV_VARIABLE value', UNSUPPORTED_YAML_TAG",
            "'true: value', YAML_STRING_KEY_REQUIRED",
            "'jobs: {<<: {build: {}}}', UNSUPPORTED_YAML_MERGE",
            "'jobs: &loop [*loop]', YAML_RECURSIVE_ALIAS"
    }, nullValues = "NULL")
    void rejectsInvalidOrUnsupportedYaml(String source, String code) {
        assertFailure(reader.read(source), code);
    }

    @Test
    void rejectsMultipleDocuments() {
        assertFailure(reader.read("jobs: {}\n---\non: push\n"), "YAML_MULTIPLE_DOCUMENTS");
    }

    @Test
    void enforcesByteDepthAndAliasLimits() {
        assertFailure(reader.read("value: " + "é".repeat(SafeYamlReader.MAX_SOURCE_BYTES / 2)),
                "YAML_SIZE_LIMIT");
        String nested = "jobs: " + "[".repeat(SafeYamlReader.MAX_DEPTH + 1)
                + "0" + "]".repeat(SafeYamlReader.MAX_DEPTH + 1);
        assertFailure(reader.read(nested), "YAML_DEPTH_LIMIT");
        String aliases = "shared: &value x\nvalues: ["
                + "*value, ".repeat(SafeYamlReader.MAX_ALIASES) + "*value]\n";
        assertFailure(reader.read(aliases), "YAML_ALIAS_LIMIT");
    }

    @Test
    void boundsExpandedAliasTreesEvenWithFewAliases() {
        StringBuilder source = new StringBuilder("level0: &level0 [value]\n");
        for (int level = 1; level <= 16; level++) {
            source.append("level").append(level).append(": &level").append(level)
                    .append(" [*level").append(level - 1).append(", *level")
                    .append(level - 1).append("]\n");
        }
        assertFailure(reader.read(source.toString()), "YAML_NODE_LIMIT");
    }

    @Test
    void boundsExpandedScalarTextEvenWhenNodeCountIsSmall() {
        String source = "large: &large " + "a".repeat(100_000) + "\nrepeated: ["
                + "*large, ".repeat(43) + "*large]\n";
        assertFailure(reader.read(source), "YAML_EXPANDED_TEXT_LIMIT");
    }

    @Test
    void boundsLargeNumbersOfSyntaxEventsBeforeComposition() {
        String source = "values: [" + "0, ".repeat(SafeYamlReader.MAX_EVENTS) + "0]";
        assertFailure(reader.read(source), "YAML_EVENT_LIMIT");
    }

    @Test
    void malformedSourceDiagnosticsNeverIncludeUntrustedValues() {
        var result = reader.read("secrets: [sensitive-example-value");

        assertFailure(result, "INVALID_YAML");
        assertThat(result.diagnostics().toString()).doesNotContain("sensitive-example-value");
        assertThat(result.diagnostics().getFirst().sourceSpan()).isPresent();
    }

    private static YamlNode.Mapping mapping(YamlNode.Mapping parent, String key) {
        return (YamlNode.Mapping) parent.entries().get(key);
    }

    private static void assertScalar(YamlNode.Mapping parent, String key, YamlNode.ScalarKind kind, String text) {
        var scalar = (YamlNode.Scalar) parent.entries().get(key);
        assertThat(scalar.kind()).isEqualTo(kind);
        assertThat(scalar.text()).isEqualTo(text);
    }

    private static void assertFailure(SafeYamlReader.Result result, String code) {
        assertThat(result.root()).isEmpty();
        assertThat(result.diagnostics()).singleElement().satisfies(diagnostic -> {
            assertThat(diagnostic.code()).isEqualTo(code);
            assertThat(diagnostic.severity()).isEqualTo(ParseDiagnostic.Severity.ERROR);
        });
    }
}
