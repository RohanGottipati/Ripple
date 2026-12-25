package dev.ripple.platform.workflow;

import dev.ripple.domain.workflow.WorkflowBehavior;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Set;
import java.util.TreeMap;

/** Fingerprints normalized syntax without publishing executable content or evaluating it. */
final class WorkflowBehaviorReader {
    private static final Set<String> NON_EXECUTABLE = Set.of("name", "run-name", "on");

    private WorkflowBehaviorReader() {}

    static WorkflowBehavior read(YamlNode.Mapping root) {
        var sections = new HashMap<String, String>();
        root.entries().forEach((key, value) -> {
            if (!NON_EXECUTABLE.contains(key)) {
                sections.put(key, fingerprint(value));
            }
        });
        var outputs = new HashMap<String, String>();
        if (root.entries().get("on") instanceof YamlNode.Mapping events
                && events.entries().get("workflow_call") instanceof YamlNode.Mapping call
                && call.entries().get("outputs") instanceof YamlNode.Mapping declarations) {
            declarations.entries().forEach((key, declaration) -> {
                if (declaration instanceof YamlNode.Mapping output && output.entries().containsKey("value")) {
                    outputs.put(key, fingerprint(output.entries().get("value")));
                }
            });
        }
        return new WorkflowBehavior(sections, outputs);
    }

    private static String fingerprint(YamlNode node) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var stream = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                write(stream, node);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Unable to fingerprint workflow configuration", exception);
        }
    }

    private static void write(DataOutputStream stream, YamlNode node) throws IOException {
        switch (node) {
            case YamlNode.Mapping mapping -> {
                stream.writeByte(1);
                stream.writeInt(mapping.entries().size());
                for (var entry : new TreeMap<>(mapping.entries()).entrySet()) {
                    text(stream, entry.getKey());
                    write(stream, entry.getValue());
                }
            }
            case YamlNode.Sequence sequence -> {
                stream.writeByte(2);
                stream.writeInt(sequence.elements().size());
                for (YamlNode item : sequence.elements()) {
                    write(stream, item);
                }
            }
            case YamlNode.Scalar scalar -> {
                stream.writeByte(3);
                text(stream, scalar.kind().name());
                text(stream, scalar.text());
            }
        }
    }

    private static void text(DataOutputStream stream, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        stream.writeInt(bytes.length);
        stream.write(bytes);
    }
}
