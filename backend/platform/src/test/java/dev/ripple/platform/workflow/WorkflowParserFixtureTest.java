package dev.ripple.platform.workflow;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import dev.ripple.domain.workflow.ParsedWorkflow;
import dev.ripple.domain.workflow.WorkflowParser;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowParserFixtureTest {
    private final WorkflowParser parser = new GitHubWorkflowParser();

    @ParameterizedTest(name = "{0}")
    @MethodSource("goldenCases")
    void parsesFileFixtureIntoExpectedDomainResult(String source, ParsedWorkflow expected) throws IOException {
        String yaml;
        try (InputStream input = fixture("/fixtures/parser/" + source)) {
            yaml = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        ParsedWorkflow actual = parser.parse(expected.locator(), yaml);
        assertThat(actual).usingRecursiveComparison().isEqualTo(expected);
        assertThat(parser.parse(expected.locator(), yaml)).isEqualTo(actual);
    }

    private static Stream<Arguments> goldenCases() throws IOException {
        var mapper = JsonMapper.builder().addModule(new Jdk8Module()).build();
        try (InputStream input = fixture("/fixtures/expected/parser/golden.json")) {
            List<GoldenCase> cases = mapper.readValue(input, new TypeReference<>() {});
            return cases.stream().map(test -> Arguments.of(test.source(), test.expected()));
        }
    }

    private static InputStream fixture(String path) throws IOException {
        InputStream input = WorkflowParserFixtureTest.class.getResourceAsStream(path);
        if (input == null) {
            throw new IOException("Missing parser fixture: " + path);
        }
        return input;
    }

    private record GoldenCase(String source, ParsedWorkflow expected) {
    }
}
