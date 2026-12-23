package dev.ripple.domain.workflow;

/** Repository-relative path to a GitHub Actions workflow file. */
public record WorkflowPath(String value) {
    private static final String DIRECTORY = ".github/workflows/";

    public WorkflowPath {
        if (value == null || !value.startsWith(DIRECTORY)) {
            throw new IllegalArgumentException("Workflow path must be under .github/workflows/");
        }
        String filename = value.substring(DIRECTORY.length());
        if (filename.contains("/") || filename.contains("\\")
                || filename.chars().anyMatch(Character::isISOControl)
                || !(filename.endsWith(".yml") || filename.endsWith(".yaml"))
                || filename.equals(".yml") || filename.equals(".yaml")) {
            throw new IllegalArgumentException("Expected a .yml or .yaml workflow file");
        }
    }
}
