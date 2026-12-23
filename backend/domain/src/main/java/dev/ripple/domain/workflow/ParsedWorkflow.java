package dev.ripple.domain.workflow;

import dev.ripple.domain.contract.WorkflowContract;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** The result of parsing one source file. A regular workflow may have no reusable contract. */
public record ParsedWorkflow(WorkflowLocator locator, Optional<WorkflowContract> contract,
                             List<CallSite> calls, List<ParseDiagnostic> diagnostics) {
    public ParsedWorkflow {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(contract, "contract");
        calls = List.copyOf(calls);
        diagnostics = List.copyOf(diagnostics);
        for (CallSite call : calls) {
            if (!locator.equals(call.caller())) {
                throw new IllegalArgumentException("Call site must belong to the parsed workflow");
            }
        }
    }
}
