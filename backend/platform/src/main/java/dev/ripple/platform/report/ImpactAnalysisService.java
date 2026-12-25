package dev.ripple.platform.report;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import dev.ripple.domain.analysis.AnalysisRequest;
import dev.ripple.domain.analysis.CallId;
import dev.ripple.domain.analysis.ImpactAnalyzer;
import dev.ripple.domain.analysis.ImpactReport;
import dev.ripple.domain.workflow.WorkflowLocator;
import dev.ripple.platform.snapshot.GraphSnapshot;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Connects the pure analyzer to an immutable platform snapshot and a canonical report document. */
@Service
public final class ImpactAnalysisService {
    private static final JsonMapper JSON = JsonMapper.builder().addModule(new Jdk8Module())
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    private final ImpactAnalyzer analyzer = new ImpactAnalyzer();

    public ReportDocument analyze(GraphSnapshot snapshot, AnalysisRequest request) {
        if (!snapshot.id().equals(request.snapshotId())) {
            throw new IllegalArgumentException("Request snapshot ID must match the observed graph");
        }
        var scope = snapshot.selection().entrySet().stream().map(selection -> new ImpactReport.RepositoryScope(
                selection.getKey(), Optional.ofNullable(snapshot.repositories().get(selection.getKey())).map(repo -> repo.name()),
                selection.getValue())).toList();
        var diagnostics = snapshot.diagnostics().stream().map(diagnostic -> new ImpactReport.Diagnostic(
                diagnostic.code(), "WARNING", diagnostic.repository(), diagnostic.workflow(), Optional.empty(), diagnostic.message())).toList();
        var report = analyzer.analyze(request, snapshot.graph(), scope, diagnostics);
        var identity = new Identity(snapshot.id(), report.analyzerVersion(), report.baseline(), report.candidate(),
                report.scenario(), report.eligibleCalls(), report.movingRefs());
        return new ReportDocument(snapshot.id(), hash(identity), hash(report), report);
    }

    public record ReportDocument(UUID snapshotId, String analysisKey, String normalizedResultHash, ImpactReport report) {
        public String toJson() throws JsonProcessingException {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(this);
        }
    }

    private record Identity(UUID snapshotId, String analyzerVersion, WorkflowLocator baseline, WorkflowLocator candidate,
                            AnalysisRequest.Scenario scenario, List<CallId> eligibleCalls, List<String> movingRefs) {}

    private static String hash(Object normalized) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(normalized)));
        } catch (NoSuchAlgorithmException | JsonProcessingException exception) {
            throw new IllegalStateException("Unable to fingerprint the impact report", exception);
        }
    }
}
