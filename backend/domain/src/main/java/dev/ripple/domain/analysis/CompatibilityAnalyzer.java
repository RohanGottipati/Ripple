package dev.ripple.domain.analysis;

import dev.ripple.domain.contract.InputValue;
import dev.ripple.domain.contract.ValueKind;
import dev.ripple.domain.contract.WorkflowContract;
import dev.ripple.domain.workflow.CallSite;
import dev.ripple.domain.workflow.SecretUsage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static dev.ripple.domain.analysis.Finding.Code.*;

/** Applies the same supported checks to each version independently. */
public final class CompatibilityAnalyzer {
    public enum Status { REGRESSION, PREEXISTING_FAILURE, STATIC_PASS, NEEDS_REVIEW, NOT_APPLICABLE }

    /** Candidate-only failures were not observed in the baseline checks. Baseline review can still make their origin uncertain. */
    public record Comparison(Status status, List<Finding> baseline, List<Finding> candidate,
                             List<Finding> candidateOnlyFailures) {
        public Comparison {
            baseline = List.copyOf(baseline);
            candidate = List.copyOf(candidate);
            candidateOnlyFailures = List.copyOf(candidateOnlyFailures);
        }

        static Comparison of(List<Finding> baseline, List<Finding> candidate) {
            var before = baseline.stream().sorted(Finding.ORDER).toList();
            var after = candidate.stream().sorted(Finding.ORDER).toList();
            var knownFailures = new HashSet<RuleField>();
            before.stream().filter(CompatibilityAnalyzer::failure)
                    .forEach(finding -> knownFailures.add(new RuleField(finding.code(), finding.field())));
            var candidateOnlyFailures = after.stream().filter(CompatibilityAnalyzer::failure)
                    .filter(finding -> !knownFailures.contains(new RuleField(finding.code(), finding.field()))).toList();
            Status status;
            if (before.stream().anyMatch(CompatibilityAnalyzer::failure)) {
                status = Status.PREEXISTING_FAILURE;
            } else if (!before.isEmpty()) {
                status = Status.NEEDS_REVIEW;
            } else if (after.stream().anyMatch(CompatibilityAnalyzer::failure)) {
                status = Status.REGRESSION;
            } else {
                status = after.isEmpty() ? Status.STATIC_PASS : Status.NEEDS_REVIEW;
            }
            return new Comparison(status, before, after, candidateOnlyFailures);
        }
    }

    private record RuleField(Finding.Code code, String field) {}

    public Comparison compare(CallSite call, WorkflowContract baseline, WorkflowContract candidate) {
        var changes = new ContractDiffer().diff(baseline, candidate);
        return compare(call, call, Optional.of(baseline), Optional.of(candidate), changes, List.of(), List.of());
    }

    Comparison compare(CallSite before, CallSite after, Optional<WorkflowContract> baseline,
                       Optional<WorkflowContract> candidate, List<ContractChange> changes,
                       List<Finding> baselineNotes, List<Finding> candidateNotes) {
        var baselineFindings = new ArrayList<>(baselineNotes);
        baselineFindings.addAll(check(before, baseline));
        var candidateFindings = new ArrayList<>(candidateNotes);
        candidateFindings.addAll(check(after, candidate));
        for (ContractChange change : changes) {
            if (change.code() == ContractChange.Code.INPUT_DEFAULT_CHANGED && !after.suppliedInputs().containsKey(change.field())
                    && !candidate.orElseThrow().inputs().get(change.field()).required()) {
                candidateFindings.add(Finding.review(INPUT_DEFAULT_CHANGED, change.field(),
                        change.before().orElse("absent"), change.after().orElse("absent")));
            }
        }
        return Comparison.of(baselineFindings, candidateFindings);
    }

    List<Finding> check(CallSite call, Optional<WorkflowContract> contract) {
        var findings = new ArrayList<Finding>();
        call.limitations().forEach(limitation -> findings.add(Finding.review(CALL_LIMITATION, limitation.name(), null, null)));
        if (contract.isEmpty()) {
            findings.add(Finding.review(CONTRACT_UNAVAILABLE, "workflow_call", "valid reusable contract", null));
            return findings;
        }
        var declared = contract.orElseThrow();
        inputs(call, declared, findings);
        secrets(call, declared, findings);
        outputs(call, declared, findings);
        return findings;
    }

    private static void inputs(CallSite call, WorkflowContract contract, List<Finding> findings) {
        if (call.uncertainInputNames()) {
            findings.add(Finding.review(INPUT_NAMES_UNKNOWN, "with", "explicit input names", null));
        }
        call.suppliedInputs().forEach((name, value) -> {
            var input = contract.inputs().get(name);
            if (input == null) {
                findings.add(Finding.failure(UNDECLARED_INPUT, name, "declared input", "supplied"));
            } else if (!literal(value)) {
                findings.add(Finding.review(INPUT_VALUE_UNKNOWN, name, input.type().name(), value.kind().name()));
            } else if (!input.type().name().equals(value.kind().name())) {
                findings.add(Finding.failure(INPUT_TYPE_MISMATCH, name, input.type().name(), value.kind().name()));
            }
        });
        for (var input : contract.inputs().values()) {
            if (call.suppliedInputs().containsKey(input.name()) || call.uncertainInputNames()) {
                continue;
            }
            if (input.required()) {
                findings.add(Finding.failure(MISSING_REQUIRED_INPUT, input.name(), input.type().name(), "omitted"));
            } else if (input.defaultValue().filter(value -> !literal(value)).isPresent()) {
                findings.add(Finding.review(INPUT_DEFAULT_UNKNOWN, input.name(), input.type().name(),
                        input.defaultValue().orElseThrow().kind().name()));
            }
        }
    }

    private static void secrets(CallSite call, WorkflowContract contract, List<Finding> findings) {
        var usage = call.secrets();
        boolean uncertain = usage.mode() == SecretUsage.Mode.INHERIT || usage.mode() == SecretUsage.Mode.UNKNOWN;
        if (uncertain) {
            findings.add(Finding.review(SECRET_NAMES_UNKNOWN, "secrets", "explicit secret names", usage.mode().name()));
        }
        for (String name : usage.names()) {
            if (!contract.secrets().containsKey(name)) {
                findings.add(Finding.failure(UNDECLARED_SECRET, name, "declared secret", "supplied"));
            }
        }
        if (!uncertain) {
            contract.secrets().values().stream().filter(secret -> secret.required() && !usage.names().contains(secret.name()))
                    .forEach(secret -> findings.add(Finding.failure(MISSING_REQUIRED_SECRET, secret.name(), "supplied secret", "omitted")));
        }
    }

    private static void outputs(CallSite call, WorkflowContract contract, List<Finding> findings) {
        if (call.uncertainOutputReferences()) {
            findings.add(Finding.review(OUTPUT_REFERENCES_UNKNOWN, "outputs", "recognizable output names", null));
        }
        for (String name : call.referencedOutputs()) {
            if (!contract.outputs().contains(name)) {
                findings.add(Finding.failure(UNDECLARED_REFERENCED_OUTPUT, name, "declared output", "referenced"));
            }
        }
    }

    private static boolean literal(InputValue value) {
        return value.kind() == ValueKind.STRING || value.kind() == ValueKind.NUMBER || value.kind() == ValueKind.BOOLEAN;
    }

    private static boolean failure(Finding finding) {
        return finding.severity() == Finding.Severity.FAILURE;
    }
}
