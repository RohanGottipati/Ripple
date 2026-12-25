package dev.ripple.domain.workflow;

import java.util.Optional;

/** Converts workflow source at a known revision into the domain's typed model. */
public interface WorkflowParser {
    ParsedWorkflow parse(WorkflowLocator locator, String source);

    default Observation observe(WorkflowLocator locator, String source) {
        return new Observation(parse(locator, source), Optional.empty());
    }

    record Observation(ParsedWorkflow parsed, Optional<WorkflowBehavior> behavior) {}
}
