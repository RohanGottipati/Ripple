# Workflow parser

Day 2 implementation, verified December 23, 2026. This component reads the source of a workflow at a supplied repository revision and returns an immutable Java representation of its reusable contract, call sites and diagnostics.

## Data flow

1. A caller supplies a `WorkflowLocator` (repository ID, workflow path, exact commit SHA) and the YAML content to `WorkflowParser.parse`.
2. The Spring-managed `GitHubWorkflowParser` uses `SafeYamlReader` to check document limits and create an internal typed `YamlNode` tree with source locations.
3. The parser extracts the contract from `on.workflow_call`. `YamlInputValues` normalizes recognized scalar defaults.
4. `WorkflowCallExtractor` reads job-level calls, using `WorkflowReferenceParser` for destinations, `YamlInputValues` for supplied inputs, and `OutputReferenceScanner` for output usage.
5. The result is a domain `ParsedWorkflow` containing the original locator, an optional `WorkflowContract`, a list of `CallSite` records and diagnostics. The domain module has no runtime library dependencies.

The parser is callable from Java and tested through the `WorkflowParser` interface. Day 3 uses it during [scoped graph import](dependency-graph.md). The Spring Boot application currently exposes its health endpoint; import and analysis endpoints arrive in later milestones.

## Supported syntax

| Construct | Behavior |
|---|---|
| `on: workflow_call`, event lists, event maps | Detects reusable declarations, including empty contracts. Ordinary triggers have no reusable contract. |
| `on.workflow_call.inputs` | Extracts names, required boolean flags, declared string/number/boolean types and optional typed defaults. Missing required flags default to false. |
| `on.workflow_call.secrets` | Extracts declared names and requirements. |
| `on.workflow_call.outputs` | Extracts declared names and requires a nonempty string value. Unrecognized value expressions receive a warning. |
| `jobs.<job_id>.uses` | Produces one call per recognized job, with its source location. Step-level action references are outside the reusable-workflow analysis scope. |
| `./.github/workflows/file.yml` and `$/.github/workflows/file.yml` | Sets the target locator to the caller's repository and commit. The graph importer verifies file availability. |
| `owner/repo/.github/workflows/file.yml@ref` | Keeps the literal ref and recognizes a full 40-character SHA or a symbolic branch/tag name. The graph importer resolves repository identities and symbolic refs. |
| Call-site `with` | Records explicitly supplied input names and typed values; includes missing-versus-null distinctions. |
| Call-site `secrets` | Represents no secrets, named secrets, inherited secrets or unknown usage. Only explicitly supplied names are retained. |
| Direct `${{ needs.build.outputs.report-id }}` expression | Records the output name when the reading job declares the matching direct dependency. Multiple interpolations and simple implicit `if` conditions are supported. |
| Wrapper output `${{ jobs.build.outputs.report-id }}` | Records direct forwarding of a reusable call's output in the wrapper's contract. |
| Bounded YAML anchors and aliases | Reads reused mappings and scalars within the configured limits. Source coordinates for aliases may point to the anchor definition. |

References follow the documented GitHub Actions forms. See [workflow syntax](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax), [reusable workflow configurations](https://docs.github.com/en/actions/reference/workflows-and-actions/reusing-workflow-configurations), and [expression contexts](https://docs.github.com/en/actions/reference/workflows-and-actions/contexts).

## Validation and uncertainty

`ParseDiagnostic` has a machine-readable code, severity (warning or error), safe message and optional source span. Spans use one-based line and column numbers with an exclusive end.

| Situation | Representation |
|---|---|
| Malformed/unsafe YAML, duplicate keys, exceeded resource limits | Error with no contract or calls from that source. |
| Invalid contract declaration, unsupported contract field, mismatched literal default type | Error and no published contract. Known call sites elsewhere in the same source can still be extracted. |
| Missing default | Empty `Optional<InputValue>`. The parser preserves the declared absence so later analysis can apply GitHub defaults. |
| Boolean `false` vs string `'false'`; number `21` vs string `'21'` | Distinct `ValueKind` values, with normalized scalar text. |
| Explicit null | `ValueKind.NULL`, with a warning. |
| Expression-dependent input/default | `ValueKind.EXPRESSION`, with a warning. Expression text is omitted from the normalized value. |
| Unsupported input value shape or nonfinite/unbounded numeric normalization | `ValueKind.UNKNOWN` and a diagnostic. Invalid non-scalar defaults invalidate the contract. |
| Unrecognized or dynamic workflow destination | `WorkflowRef.Kind.UNRESOLVED`, reason code and source coordinates. Unsupported destination text is omitted. |
| Non-mapping/dynamic call inputs or unknown supplied input names | `CallSite.uncertainInputNames` is true. Recognized names remain available. |
| Inherited or malformed secrets | `SecretUsage.Mode.INHERIT` or `UNKNOWN`; known names may remain. Secret values are discarded. |
| Complex output expressions, indexing, wildcard usage or missing dependency evidence | `CallSite.uncertainOutputReferences` is true for potentially affected calls. Only clearly recognized names enter `referencedOutputs`. |
| Explicit call condition or matrix strategy | `CONDITIONAL_EXECUTION` or `MATRIX_EXECUTION` call limitation with diagnostics. The dependency stays visible. |
| Unsupported call-job fields, malformed condition, matrix, strategy or needs | `INVALID_JOB_CONFIGURATION` limitation plus error diagnostics, with recognizable destinations retained. |

A valid contract with no caller error can be extracted independently of malformed calls. Downstream import and compatibility services must carry diagnostic coverage and respect unknown inputs, secrets, output references and call limitations when determining findings. Missing required inputs and mismatched supplied types can be evaluated once a target contract is resolved (Day 4).

## Safety and limits

SnakeYAML Engine 3.2 handles YAML 1.2 scalar resolution, including the textual `on` key. The platform adapter examines a bounded event stream before composing nodes, rejects duplicate keys and unsupported non-string keys, and performs another bounded traversal when normalizing aliases. Shell-style `${VAR}` placeholders remain literal text.

| Limit | Value |
|---|---:|
| UTF-8 source bytes | 1 MiB |
| YAML nesting depth | 40 |
| Aliases | 50 |
| Syntax events | 100,000 |
| Expanded nodes (including mapping keys) | 50,000 |
| Expanded scalar text | 4,194,304 UTF-16 code units |
| Numeric scalar normalization | 256 characters |

The supported YAML subset rejects explicit tags, merge keys, recursive aliases, multiple documents and non-string mapping keys. Plain shell content and GitHub expressions remain unevaluated data, with environment resolution left to the workflow runtime.

This is a contract and dependency parser. Complete GitHub workflow-schema linting, runtime execution, matrix expansion, permission checks, shell behavior, remote access and release exposure calculations are outside its current scope. Even a result with no diagnostics establishes only the supported parsing observations.

## Golden parser fixtures

The [YAML fixtures](../fixtures/parser/) are synthetic and use fake revision identifiers. [Golden parsed results](../fixtures/expected/parser/golden.json) are independently specified expectations, including locators, contracts, calls, source spans, limitations and diagnostics.

| Fixture | Demonstrates |
|---|---|
| `baseline.yml` | Optional Java version and legacy-mode inputs plus report output. |
| `candidate.yml` | Java version becomes required; legacy input and report output are removed. |
| `consumer.yml` | Remote and same-commit calls, typed inputs, named secret, direct output usage, and excluded step action. |
| `uncertain.yml` | Conditional matrix call, expression input, explicit null, inherited secrets and uncertain bracket-style output access. |
| `invalid-contract.yml` | Incompatible default type, unresolved expression destination and unknown input/secret mappings. |
| `duplicate-key.yml` | Duplicate job rejected before workflow extraction. |

Run the full verification suite from the repository root.

```bash
./mvnw -B clean verify
```

Maven copies fixtures into the platform test classpath. `WorkflowParserFixtureTest` compares complete parsed domain results to the golden JSON and verifies repeat parsing produces the same result. The remaining unit tests cover declarations, scalar types, invalid references, alias limits and diagnostics. No network or credentials are needed. Day 2 verification passed all 95 tests locally.

A manual parser demonstration using the three valid fixture files produced the following observations. These are extracted facts, before the Day 4 compatibility analysis.

| Parsed source | Observed result |
|---|---|
| Baseline | Java version optional, `report-id` declared |
| Candidate | Java version required, no declared outputs |
| Consumer build job | Calls `ripple-demo/platform/.github/workflows/build.yml@v1`; reads `report-id` |
| Consumer helper job | Calls `./.github/workflows/helper.yml` at the caller's commit |

The three sources produced zero parser diagnostics in the demonstration.

## Next milestone

Day 3 now loads a fixture repository organization, resolves references to exact commits, builds a version-qualified dependency graph and traverses reverse edges to find direct and transitive callers. Day 4 evaluates baseline and candidate contracts against those call sites. See the [dependency graph documentation](dependency-graph.md) and [impact analysis documentation](impact-analysis.md).

Return to the [living architecture page](architecture.html) for the current end-to-end system view.
