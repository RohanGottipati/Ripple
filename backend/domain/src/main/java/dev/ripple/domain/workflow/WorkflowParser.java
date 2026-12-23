package dev.ripple.domain.workflow;

/** Converts workflow source at a known revision into the domain's typed model. */
public interface WorkflowParser {
    ParsedWorkflow parse(WorkflowLocator locator, String source);
}
