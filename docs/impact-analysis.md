# Workflow compatibility and impact analysis

Day 4 implementation, verified December 24, 2026. Ripple uses the version-aware graph to compare two exact revisions of a reusable GitHub Actions workflow. The report records contract changes, checks direct callers, and traces the effects of exposed regressions through the graph.

## Run the fixture report

From the repository root, build the application and run the demo.

```bash
./mvnw -B verify
java -jar backend/platform/target/ripple-platform-0.0.1-SNAPSHOT.jar impact-demo
```

The CLI prints JSON to standard output. It uses the local eight-repository fixture and models moving its `v1` tag from baseline A to candidate B. It requires no credentials or web server.

| Caller | Direct analysis | Exposure if `v1` moves |
|---|---|---|
| Catalog API | Omits newly required `java-version` | Regression |
| Payments Service | Supplies the right input type and needs review because the candidate changed its jobs | Behavior review |
| Reporting Service | Passes removed `legacy-mode` | Regression |
| Customer API | Reads removed `report-id` | Regression |
| Directory Service | Would omit required `java-version` if upgraded | SHA pin stays on A |
| Integration Wrapper | Omits newly required `java-version` | Regression |
| Notifications Service | Reaches the baseline through Integration Wrapper | Transitive exposure to the wrapper's regression |

The [golden report](../fixtures/expected/analysis/day4-impact.json) contains six evaluated direct calls, five static regressions, four exposed direct regressions across four repositories and one transitive exposure. It retains the original candidate's job changes, which is why Payments passes the contract checks and still needs behavior review.

## How it works

1. `ContractDiffer` compares declared inputs, their types, requirements and defaults, named secrets and their requirements, and output names. Values preserve the distinction between an absent default and a declared one.
2. `CompatibilityAnalyzer` checks supplied and required input names, literal types, named secret requirements, and clear output usage against each revision. It also flags inherited or unknown secret mappings, explicit nulls, expressions, uncertain output usage, and unsupported call configurations. The supported rules follow the [GitHub Actions workflow syntax reference](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax).
3. The graph import records opaque fingerprints of workflow configuration such as jobs, permissions, environment and concurrency. Changes to those sections require review. Changes to retained output bindings require review when a caller uses or might use that output. Workflow content is never executed.
4. `ImpactAnalyzer` assigns one primary outcome to each baseline call and keeps version-specific findings. Candidate-only failures are candidate violations with no matching observed baseline failure. A baseline with uncertainty can still prevent a regression classification.
5. The report preserves source locations, supported findings, repository rollups, unresolved calls and parser/import diagnostics. Transitive exposure uses the shortest observed paths to exposed direct regressions, with the upstream call ID attached. Traversal is bounded to 20 edges and reports truncation.

| Primary outcome | Meaning |
|---|---|
| `REGRESSION` | Supported baseline checks pass and the candidate has a supported violation. |
| `PREEXISTING_FAILURE` | The baseline already has a supported violation. The candidate's findings are available separately. |
| `STATIC_PASS` | Supported static checks find neither a violation nor material uncertainty. |
| `NEEDS_REVIEW` | Missing or uncertain evidence or a behavior change needs inspection. A supported candidate violation can still be present. |
| `NOT_APPLICABLE` | The selected scenario excludes the call. Evaluated counts exclude it. |

### Rollout scenarios

- `EXPOSURE_ONLY` accepts the exact tag or branch names the rollout will move. Other symbolic refs and SHA pins receive hypothetical comparisons. Same-commit calls stay with their own revisions.
- `PROPOSED_UPGRADE` accepts a set of explicit baseline call IDs. A same-commit upgrade uses the matching caller job at the candidate commit when the snapshot observes it calling the candidate. An unobserved match requires review.
- Calls already resolved to another revision are outside the baseline comparison. An unresolved call stays visible in coverage. Contract usage findings such as a removed output describe static evidence. Runtime behavior and secret values are outside the supported checks.

### Report identity

`ImpactAnalysisService.analyze(snapshot, request)` validates the request against the snapshot and emits an envelope with `snapshotId`, `analysisKey`, `normalizedResultHash` and `report`. The analysis key includes the snapshot ID, exact workflow revisions, scenario, sorted eligibility and ref selections, and analyzer version. The result hash covers the canonically ordered report and excludes the snapshot ID, observation times and background job IDs. Refreshing the same fixture creates a new analysis key with the same result hash.

Day 5 adds durable storage and jobs for this report. Day 6 adds the HTTP interface.

## Verification

`./mvnw -B clean verify` passed all 126 tests. Tests compare the complete golden report and its hash, validate scenario selection, behavior review and transitive paths, and verify against a [separate fixture organization](../fixtures/analysis-cases/org-manifest.json) with a static pass, a preexisting type mismatch, inherited secrets, expression-dependent inputs and a missing repository.
