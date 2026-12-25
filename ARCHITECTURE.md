# Ripple — architecture and product specification

**Status:** Proposed build specification (v0.1)  
**Product:** Ripple — impact analysis for shared CI/CD infrastructure  
**Author/owner:** Rohan Gottipati  
**Companion:** [IMPLEMENTATION.md](./IMPLEMENTATION.md)  
**Target:** A self-hosted open-source MVP with optional integrations after the core is reliable. Check the availability of the name before public release.

Current implementation progress is tracked in the [living architecture diagram](docs/architecture.html) and [workflow parser documentation](docs/workflow-parser.md).

## 1. Product thesis

Ripple helps platform teams understand whether an update to a reusable GitHub Actions workflow will break the repositories that consume it. Instead of discovering a compatibility issue after a central workflow is released, a maintainer can inspect the downstream dependency graph, compare old and proposed contracts, identify affected call sites, and validate changes before rollout.

**Elevator pitch:** "Know what will break before you update a shared CI/CD workflow."

Imagine a platform team maintains a build workflow used by 200 application repositories. An update adds a required input, changes a parameter type, or removes an output. Some consumers could remain compatible; some might break when they adopt the new release; others might be affected immediately if their reference follows a moving branch or tag. Ripple makes those distinctions explicit.

Ripple is a compatibility analysis layer on top of existing GitHub Actions pipelines.

### Why build it

- Learn Java, Spring Boot, object-oriented design, Maven, Spring Data MongoDB, REST and GraphQL through meaningful application functionality.
- Demonstrate dependency traversal, semantic contract comparison, event-driven ingestion, durable jobs, security and automated testing.
- Create a tool useful to maintainers of shared workflows, rather than a generic engineering metrics dashboard or AI wrapper.
- Provide a local, repeatable demo with no GitHub credentials, cloud account, paid AI service or public hosting requirement.

### Non-goals

- No complete GitHub Actions interpreter, replacement CI runner, automatic production deployment, code execution engine, or universal compatibility guarantee.
- Use synthetic fixtures and personal, explicitly authorized or public repositories.
- No running arbitrary YAML, executing shell content found in analyzed workflows, or exposing real secrets to tests.
- Do not infer runtime success from static analysis. Unknown or unsupported behaviour must be visible.
- No automatic changes to repositories, branch protection, merges or mutable tags in the MVP.
- No mandatory Kafka, RabbitMQ, Kubernetes, Redis, cloud deployment or LLM.
- No claim that Ripple is uniquely innovative or validated as a business. Comparable CI/CD platforms and workflow validation practices exist.

## 2. Users, releases and acceptance criteria

### Personas

- **Platform engineer:** maintains reusable CI workflows, wants to understand impact before shipping.
- **Application maintainer:** wants to identify which changes are required before upgrading a workflow.
- **Open-source maintainer:** wants to assess downstream callers in the repositories accessible to them.
- **Engineering lead:** wants an explainable report with coverage and limitations, not an unsupported risk score.

### Release scope

| ID | Priority | Capability | Acceptance criteria |
|---|---|---|---|
| F01 | P0 | Fixture mode + local setup | Docker Compose starts API, UI and MongoDB; sample data can be loaded with no account or keys. |
| F02 | P0 | Workflow parser | Parse reusable workflow declarations and job-level calls; record paths, refs, inputs, explicit secrets, output references and diagnostics. No execution. |
| F03 | P0 | Snapshot + dependency graph | Index immutable revisions; distinguish discovered, inaccessible, missing and unsupported nodes; resolve nested calls where possible; traverse reverse dependency edges with cycle and depth protection. |
| F04 | P0 | Contract diff | Compare baseline and candidate declarations; detect required/new inputs, removed inputs, changed types, required secrets and removed outputs; flag uncertain behavioural changes. |
| F05 | P0 | Consumer impact | Evaluate each directly affected call against baseline and candidate; propagate transitive exposure without inventing transitive contract failures. Explain findings with source evidence and paths. |
| F06 | P0 | GitHub discovery | A read-only GitHub App or explicitly scoped local integration can import selected repositories, baseline and candidate commits. Fixture mode remains functional without integration. |
| F07 | P0 | Reports | Persist analysis inputs, version IDs, coverage, reasons, and results; show impact summary, graph, call-site detail and baseline/candidate contract diff; export Markdown/JSON. |
| F08 | P0 | Quality and security | Unit tests, real MongoDB integration tests, parser limits, isolated fixtures, scoped storage, credentials excluded from repository/logs, deterministic reports. |
| F09 | P1 | Webhook-triggered analysis | Verify signature, deduplicate delivery, queue durable job, support retries; analyze PR updates using exact SHA pair. Manual sync remains available locally. |
| F10 | P1 | GitHub reporting | Opt-in check/report on authorized demo PRs, with minimal additional permissions; never write to unrelated repositories or merge. |
| F11 | P1 | Compatibility test matrix | Run an explicitly approved, controlled fixture matrix against baseline/candidate; report completed, failed, skipped and infrastructure-error results separately. |
| F12 | P1 | AI explanation | Optional model summarizes sanitized evidence and suggests a reviewed migration; no tool that can merge, execute or mutate code. |
| F13 | P2 | Assisted upgrade rollout | Preview changes, approval and opt-in draft upgrade PRs for selected pinned callers; never auto-merge. |
| F14 | P2 | Additional ecosystems | Extend typed adapters to composite actions, other CI systems, or broader contracts after validating core use case. |
| F15 | P2 | AWS experiment | Optional, temporary deployment or S3 artifact export in a personal development account; turn off resources afterwards. Not a shipping requirement. |

### Definition of done (P0)

1. From a fresh clone, run a documented local setup without a GitHub token or AWS account.
2. Load an illustrative organization with 8 repositories and a shared build workflow. Discover direct and indirect consumers and pin all fixture revisions.
3. Compare a baseline workflow declaring optional `java-version` and optional `legacy-mode` with a candidate requiring `java-version`, removing `legacy-mode` and removing an output.
4. Identify each actual affected call site: missing required input, supplied removed input, and reference to removed output. A caller supplying the correct input passes those supported checks.
5. Navigate at least one multi-hop exposure path. If the intermediate workflow's own contract is unchanged, do not label downstream repositories as definitively broken solely because of that path.
6. Distinguish moving references from immutable SHA references and planned updates; don't assert that a pinned caller breaks immediately.
7. Mark unresolved reference or expression-dependent evidence as indeterminate; report coverage and limitations.
8. Read from a small opt-in personal GitHub demo organization or repositories, or document the precise integration blocker if credentials are unavailable.
9. Repeat the identical analysis and verify the normalized report is stable. Persist and retrieve it in MongoDB.
10. Run tests, export a report, and record the 60–90 second demo. Publish honest setup instructions and limitations.

Target a working P0 within the initial ten-day implementation plan, with incremental P1 and P2 releases thereafter.

## 3. Product experience

### Main journey

1. Open Ripple locally, select **Demo workspace** or configure a personal GitHub installation.
2. Import the selected repository set. View an inventory showing workflow paths, references and snapshot age.
3. Select a reusable workflow, a baseline commit and proposed candidate commit (or load the seeded example).
4. Ripple builds a report containing changed contract fields, affected direct call sites, transitive dependents, unresolved references and a rollout-exposure category.
5. Select a finding to inspect the exact consumer file, job ID, expected/actual type or missing input, dependency path and suggested review.
6. Export a Markdown or JSON report. In P1, optionally publish a check on a demo PR or request a test for a controlled fixture.
7. In a future release, compare migration plans and generate reviewed upgrade PRs.

### Worked example

Baseline central workflow at commit A:

```yaml
name: Build
on:
  workflow_call:
    inputs:
      java-version:
        type: string
        required: false
        default: '17'
      legacy-mode:
        type: boolean
        required: false
        default: false
    outputs:
      report-id:
        value: ${{ jobs.build.outputs.report-id }}
jobs:
  build:
    runs-on: ubuntu-latest
    outputs:
      report-id: ${{ steps.report.outputs.id }}
    steps:
      - id: report
        run: echo "id=demo" >> "$GITHUB_OUTPUT"
```

Candidate at commit B:

```yaml
name: Build
on:
  workflow_call:
    inputs:
      java-version:
        type: string
        required: true
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - run: echo "demo only"
```

A caller with a job using `example-org/platform/.github/workflows/build.yml@v1` and no `with.java-version` would lack the newly required input when evaluated against B. A second caller already passes the input as a string but still passes `legacy-mode`: its extra input is no longer declared. A third caller supplies the correct supported input and uses no removed output, so supported static checks pass. A caller pinned to A is not affected until its reference is deliberately changed.

The report must differentiate these outcomes from runtime behaviour that static analysis cannot certify.

### Screens

- **Workspace:** fixture/import controls, repository coverage, sync history, last observed snapshot.
- **Dependency explorer:** selected call graph, reverse consumers, version/ref badges and unresolved edges; filters for direct/transitive and scope.
- **Analyze:** exact baseline/candidate selection, target ref rollout scenario, job status and expected coverage.
- **Impact report:** status counts, contract changes, per-call findings, direct/transitive paths, rollout exposure, excluded/unresolved nodes and report export.
- **Compatibility runs (P1):** paired run outcomes, links to test jobs and sanitized artifacts.
- **Settings:** GitHub installation status, permissions, fixture reset, local data removal; no display of any secrets.

Use an original, accessible frontend. Results show evidence and severity. Empty states explain missing permissions, unavailable refs and unsupported syntax. Label fixtures as synthetic.

## 4. System architecture and stack

Start with **one modular Spring Boot application**, an embedded bounded job worker in the same app, MongoDB, and a React UI. Separate domain logic from external adapters so tests can run without Spring or GitHub. No unnecessary networked microservices.

```mermaid
flowchart TD
  UI[React + TypeScript] -->|REST commands / GraphQL queries| API[Spring Boot platform]
  API --> DB[(MongoDB)]
  API --> JOB[Durable bounded jobs]
  JOB --> SRC[Repository source adapter]
  SRC --> FIX[Local fixtures]
  SRC --> GH[GitHub API: read-only]
  JOB --> CORE[Pure Java parser + graph + analyzer]
  CORE --> JOB
  JOB --> DB
  GH -. optional P1 signed webhooks .-> API
  JOB -. P1 controlled test adapter .-> CI[GitHub Actions demo harness]
  JOB -. P2 optional artifact export .-> S3[AWS S3]
```

| Layer | Choice | Rationale |
|---|---|---|
| Language | Java LTS, initially Java 21; pin compatible maintained versions | Primary learning goal; records, enums, collections, generics and concurrency. |
| Framework | Spring Boot, MVC, Validation, Security, Actuator | Controllers, DI, configuration, input validation, health. |
| Build | Maven Wrapper | Repeatable Java dependency and build lifecycle. |
| Domain | Pure Java + safe YAML parser (e.g. SnakeYAML Engine configured for constrained YAML) | Unit-testable typed workflows, graph and compatibility rules. |
| Database | MongoDB + Spring Data MongoDB | Document-shaped contracts, immutable graph snapshots, embedded evidence and report metadata; no relational schema needed initially. |
| API | REST for commands, imports and export; Spring for GraphQL for read-only exploration | Clear state changes; graph/tree queries exercise schema/resolver design. |
| GitHub | REST API + GitHub App; local fixture adapter | Installation-scoped discovery, content, refs and PR data. |
| UI | React, TypeScript, Vite, minimal graph library | Original inspector and accessible frontend; prioritize clarity. |
| Testing | JUnit 5, Mockito, Testcontainers MongoDB, MockMvc, GraphQL tests, Playwright | Real storage, endpoint contracts, deterministic graph/diff and integration failure paths. |
| Runtime | Docker Compose | API, MongoDB, web; localhost only, persistent local volume. |
| CI | GitHub Actions | Reproducible build and tests; optional controlled compatibility harness in demo repo. |
| AWS (optional) | S3 artifact export or temporary ECS/Fargate + ECR + CloudWatch with a supported MongoDB deployment | Optional hands-on learning, not public hosting or required infrastructure. |
| AI (optional) | Local mock first; later a provider adapter with structured results | Explain existing evidence; no dependency for correctness. |

Pin exact dependency, plugin and image versions after checking compatibility and supported releases at bootstrap. Keep the project modular and introduce a broker when measured job volume warrants it.

### Technical capabilities

- Java + Spring Boot: typed contracts, constructor injection, validation, services, repositories, exception mapping.
- GitHub: installation auth, selected repository scope, exact commit resolution, pagination, rate and retry handling, CI.
- GraphQL: scoped graph queries, pagination, explicit schema and efficient batch resolution.
- MongoDB: document modeling and query indexes, compare-and-set jobs; durable immutable results.
- REST services: command endpoints, asynchronous processing, error semantics and export.
- AWS: optional real S3 or temporary deployment experiment with a teardown checklist.
- CI/CD: pipeline contracts and compatibility validation.

## 5. Domain model and graph semantics

### Identities and immutable inputs

- `WorkspaceId`: UUID; demo or installation workspace.
- `RepoIdentity`: provider + stable repository ID; canonical owner/name for display. Only import selected repositories.
- `WorkflowLocator`: repository ID, normalized path under `.github/workflows/`, exact commit SHA.
- `WorkflowDefinition`: immutable normalized declaration, source hash, parser version, diagnostics.
- `WorkflowRef`: declared literal `uses` string, ref kind (SAME_COMMIT, SHA, REF_LITERAL, UNRESOLVED), resolved locator or unresolved reason. A symbolic ref's resolution is a point-in-time observation, not a guarantee.
- `CallSite`: caller locator + job ID, destination reference, supplied input/secret names and typed values, source location; preserve raw source spans but never secret values.
- `CallEdge`: caller -> callee, one per call site; multiple edges may point to same workflow.
- `GraphSnapshot`: immutable observed workflow definitions and edges, selected repo scope, resolver timestamp/version, coverage diagnostics.
- `AnalysisRequest`: snapshot ID, selected workflow baseline/candidate exact locators, scenario (EXPOSURE_ONLY or PROPOSED_UPGRADE), selected moving refs for exposure-only analysis or an explicit list of eligible call IDs for proposed upgrades, analyzer version.
- `Finding`: deterministic category, severity, baseline/candidate evidence, call-site identifier, source location, message, supported status, migration hint.
- `ImpactReport`: immutable analysis key, coverage counters, contract deltas, call outcomes, transitive paths, exposure classification, diagnostic/limitations and timestamps.
- `Job`: bounded import/analyze/export/optional test operations, immutable request identity, state, attempts, lease expiration and error category.

### Parse scope

Use GitHub's documented reusable workflow contract as the reference:

- Workflow declaration: top-level `on.workflow_call`, input definitions, secret declarations, output definitions.
- Job-level workflow calls: `jobs.<job_id>.uses`, `with`, named `secrets` or `inherit`. Do not mistake step-level action calls for reusable workflows.
- Same-repo `./.github/workflows/file.yml` or `$/.github/workflows/file.yml` resolves from the caller's commit. Remote `owner/repo/.github/workflows/file.yml@ref` resolves via the source adapter to an exact SHA with documented ref precedence. The `$/` form is supported by GitHub.com.
- Normalize YAML using appropriate schema so GitHub's `on` key is not coerced into a boolean; do not silently enable arbitrary object constructors. Reject duplicate keys, malformed documents and oversized files; limit YAML depth/aliases/tokens.
- Only supported literal shapes are evaluated statically. Context expressions (e.g. `${{ matrix.java }}`), inherited secrets, conditional execution and complex output references can be unknown. Never evaluate expressions, shell commands or arbitrary YAML tags.
- Recognize simple string references to `needs.<job>.outputs.<output>` when they clearly point to the identified call; expression parsing has declared limits. For complex references mark evidence indeterminate.
- Track absent vs explicitly supplied values (including null); retain scalar kind rather than auto-coercing. Unknown or invalid combinations receive a diagnostic.

See the [implemented parser scope](docs/workflow-parser.md) for the precise supported forms, safety bounds and uncertainty representation.

### Graph construction and traversal

1. Enumerate selected repos and pin the scanned ref to an immutable commit.
2. List supported workflow files at that commit, retrieve exact contents within budget, parse using safe adapter.
3. Add a node per immutable workflow version and an edge for each reusable-workflow call.
4. Resolve reachable remote references only within explicitly allowed scope; an inaccessible or out-of-scope target stays an unresolved placeholder, never disappears. Cache resolutions per import, with resolved SHA and observation time.
5. Track visited IDs (repo/path/SHA) while expanding graph. Enforce max depth, max nodes, edge count and overall scan time. Retain cycles as diagnostics; avoid infinite traversal.
6. Traverse reverse edges from the baseline workflow to discover direct callers and transitive dependents. Deduplicate workflow paths and aggregate per repository; preserve shortest evidence path and counts, not exponentially many paths.
7. Only add callers to the known graph based on discovered evidence. Inaccessible repositories and references are counted separately. No organization-wide completeness claims unless the import demonstrably covers that declared scope.

The Day 3 implementation is available through `GraphImporter` and the fixture source. The importer preserves source hashes, ref observations and coverage diagnostics, and the pure Java `DependencyGraph` indexes resolved calls in both directions. See [dependency graph documentation](docs/dependency-graph.md) for the implemented source contract, bounds and the verified demo organization.

Graph semantics: a nested caller with its own unchanged interface can be **transitively exposed**, not necessarily statically incompatible. If the intermediate consumer is proven incompatible, reference that upstream finding and mark the downstream as exposed to that failure; don't infer a missing input at the downstream call.

### Ref exposure scenarios

| Reference | Interpretation |
|---|---|
| SHA pinned to A | Remains on A; candidate B can break a proposed upgrade, not the current pinned invocation. |
| Same-commit local reference | Analyze candidate revision within the same repository when that caller is included in the corresponding snapshot; do not substitute unrelated commits. |
| Tag or branch resolving to A | If the selected rollout moves that ref to B, it may be exposed. Tags remain mutable unless enforced otherwise; current snapshot still resolves to A. |
| Tag/branch resolving elsewhere | Not evaluated as an A→B consumer; optionally evaluate that version separately. |
| Unknown/inaccessible | UNKNOWN coverage; do not label compatible or affected by assumption. |

Report static candidate compatibility independently of release exposure. A candidate can be incompatible with a pinned consumer without an immediate production break.

## 6. Contract diff and consumer analyzer

### Normalized contracts

```java
enum ValueKind { STRING, NUMBER, BOOLEAN, EXPRESSION, UNKNOWN }
record InputSpec(String name, ValueKind type, boolean required,
                 Optional<String> normalizedDefault) {}
record SecretSpec(String name, boolean required) {}
record WorkflowContract(Map<String, InputSpec> inputs,
                        Map<String, SecretSpec> secrets,
                        Set<String> outputs) {}
interface ContractDiffer {
    List<ContractChange> diff(WorkflowContract baseline, WorkflowContract candidate);
}
interface CompatibilityAnalyzer {
    CallAnalysis compare(CallSite call, WorkflowContract baseline, WorkflowContract candidate);
}
```

Types above are illustrative. Preserve the difference between absent and present defaults and do not serialize secret values.

### Supported rule matrix

| Change | Direct consumer evaluation | Outcome |
|---|---|---|
| Add optional input | No required call-site change | Compatible for this rule; record change. |
| Add required input | Missing supplied key | Candidate invalid if baseline valid. |
| Optional becomes required | Missing supplied key | Candidate invalid if baseline valid; do not assume a default makes omission valid. |
| Remove input | Caller supplies removed key | Candidate invalid for supported explicit usage. |
| Change input type | Compare supplied literal kind to candidate spec | Incompatible if mismatch; expression/unknown -> indeterminate. |
| Remove output | Clear evidence downstream within caller references output | Candidate missing expected output; mark breaking contract usage, not an asserted runner result. Unknown reference -> review. |
| Add required explicit secret | Name absent in explicit named mapping | Candidate invalid if baseline allowed; inherit/dynamic/unknown -> review. |
| Remove declared secret | Caller explicitly passes name no longer declared | Candidate invalid under supported named mapping. |
| Default value, permissions, runner, steps or artifact behaviour changes | Detect relevant changed content when supported | Behavioural change/review, never guarantee runtime compatibility. |

The analyzer uses supported semantics from the [GitHub Actions syntax reference](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax). Unknown values, unsupported syntax and missing data produce review findings or coverage diagnostics.

### Comparison algorithm

Evaluate the **same observed call site** against both baseline and candidate. Baseline violations remain visible but are not new regressions. Outcomes:

- `REGRESSION`: baseline supported checks pass and at least one candidate supported check fails; attach evidence.
- `PREEXISTING_FAILURE`: baseline has a supported failure; show candidate findings independently, including any newly introduced rule failures.
- `STATIC_PASS`: all supported checks pass with no material unknown for the assessed checks; not proof of runtime success.
- `NEEDS_REVIEW`: relevant unsupported expressions, inherited secrets, behavioural changes, incomplete evidence or inconclusive comparison.
- `NOT_APPLICABLE`: caller not in selected version/scenario; not included in counts of evaluated calls.

If an observed candidate violation coexists with substantial baseline uncertainty, keep the supported violation and label baseline comparison uncertain; don't assert a regression. Use explicit findings plus a primary status so counts never hide secondary issues. Report counts at call-site granularity, and separate repository rollups using worst *supported* evidence plus coverage. Transitive exposure counts are separate.

For exposure-only analysis, each resolved symbolic call targeting the baseline is checked against the candidate, and only selected ref moves count toward rollout exposure. SHA pins remain hypothetical. Proposed upgrades evaluate explicitly selected call IDs. A same-commit call needs a matching observed caller job at the candidate commit. Transitive paths trace exposed regressions to the failing upstream job.

### Determinism and identity

Sort outputs by canonical IDs and reason codes. Hash canonical normalized analysis inputs: workspace/snapshot ID, exact comparison SHA pair, scenario, eligible edges, analyzer version. Store an immutable report for that key. Exclude run timestamps and transient job IDs from normalized result hash. Repeating identical inputs must not create different findings due solely to execution order. A refreshed graph or rule change creates a new key.

Day 4 implements the pure Java comparison and the platform report envelope with canonical SHA-256 hashes. The packaged CLI prints the verified fixture report. MongoDB storage and job lifecycle are scheduled for Day 5. See [impact analysis documentation](docs/impact-analysis.md).

## 7. MongoDB persistence and job correctness

Use one MongoDB database with explicit indexes and workspace scoping. Local standalone MongoDB is enough: design single-document atomic state updates, immutable records and idempotent operations; do not rely on multi-document transactions unless a replica set is configured and tested.

| Collection | Main fields | Indexes/constraints |
|---|---|---|
| workspaces | id, mode, installationId (optional), selectedRepoIDs, owner/config metadata | unique id; installation mapping where applicable |
| repositories | workspaceId, repoId, displayName, defaultBranch, lastObservedSha, status | unique workspaceId + repoId |
| workflow_definitions | workspaceId, locator, rawHash, normalized contract/calls, parserVersion, diagnostics | unique workspaceId + repoId + path + sha + parserVersion |
| graph_snapshots | workspaceId, id, state, selected scope, refs/edges metadata, limits, timestamps | unique workspaceId + id; optional chunk collections with bounded size |
| graph_edges | workspaceId, snapshotId, callerId, jobId, calleeId or unresolved info | unique workspaceId + snapshotId + callerId + jobId; indexes on caller and callee |
| reports | workspaceId, analysisKey, inputs, summary, normalizedHash, creation time | unique workspaceId + analysisKey |
| report_findings | workspaceId, analysisKey, callId, stable findingId, status/evidence | unique workspaceId + analysisKey + findingId; paging index |
| jobs | workspaceId, jobId, requestKey, type, payload, state, attempts, leaseToken, leaseUntil, resultId | unique workspaceId + requestKey; state + nextAttempt + leaseUntil |
| webhook_deliveries (P1) | installationId, deliveryId, event type, processing state, normalized job ref | unique installationId + deliveryId; bounded retention |

Avoid unbounded embedded documents; use paged edge/finding collections for scale and validate per-report caps. Never store OAuth tokens, app private keys, webhook secrets, repository secret values or full unfiltered job logs in these records. Keep fixture reset local only.

### Import and publish lifecycle

A snapshot starts BUILDING; idempotently upsert definitions and edges by unique keys, then publish READY or PARTIAL only after scan completes with diagnostics. Readers never see incomplete BUILDING data as an authoritative snapshot. If a crash leaves staged data, retry or mark FAILED and clean staged objects, never mix distinct source snapshots. Reports reference immutable published snapshots.

### Durable jobs

Commands resolve a stable key, insert/upsert one QUEUED job and return 202. A bounded executor atomically claims eligible work using a lease token, renews long-running leases, and performs idempotent persistence. Every job state update verifies the current lease token so a stale worker cannot finish or requeue another attempt. Write result records deterministically with insert-if-absent semantics; compare hashes on collisions, never overwrite completed results. Expose results only after the current lease holder links the immutable completed result through a successful job-state CAS. This avoids treating a read-then-write check across collections as an atomic transaction. Use unique key/upsert to prevent duplicate reports if a process crashes after saving but before job acknowledgement.

States: QUEUED → RUNNING → SUCCEEDED / PARTIAL / FAILED; transient source failures return to QUEUED with capped exponential delay and jitter. Network failures/rate limits are retryable; permission/invalid input errors require review. Support retry caps, deadlines, clear diagnostic reason and a visible manual rescan. Do not require a separate queue service for P0.

## 8. GitHub integration, API, and test orchestration

### Source adapter

```java
interface RepositorySource {
    SourceResult<RepositoryRef> repository(Set<RepositoryId> scope, RepositoryId id);
    SourceResult<RepositoryRef> repository(Set<RepositoryId> scope, String name);
    SourceResult<CommitSha> resolve(Set<RepositoryId> scope, RepositoryId id, String ref);
    SourceResult<List<WorkflowPath>> listWorkflows(Set<RepositoryId> scope, RepositoryId id, CommitSha commit);
    SourceResult<String> readWorkflow(Set<RepositoryId> scope, WorkflowLocator locator);
}
```

- `FixtureRepositorySource` (implemented Day 3): local manifest and files, deterministic fake commits, explicit inaccessible, missing and rate-limited results. Import enumerates an explicitly selected map of repository IDs and refs. Live GitHub repository discovery and pagination are scheduled for Day 7.
- `GitHubRepositorySource`: server-side client using configured personal GitHub App installation, the minimum permissions for relevant endpoints, metadata/contents read and PR read only if needed. Select owned/demo repos explicitly. Use installation-scoped tokens with expiry; keep app private key outside repo, never return token to client.
- Resolve refs and retrieve contents at exact SHAs (never silently fall back to current branch). Follow GitHub pagination, honor API limits/reset and Retry-After where provided, cap concurrency and durations. Treat not found/permission errors honestly; private or inaccessible resources are not automatically compatible.
- Start with manual sync locally; an inbound public webhook URL is not needed for P0. P1 webhook receiver validates signature on raw body before parse, records unique delivery ID, verifies selected installation and eligible event, queues analysis by exact SHA pair and handles duplicate events safely.
- Optional PR check requires explicit Checks write permission in the demo installation (and any other endpoint-specific required permission); it is a separate opt-in capability, not a baseline integration permission.

### REST command API (proposed)

All workspace-bearing endpoints verify workspace access server-side. Local-only mode is single-user and loopback-bound by default; local auth/CSRF controls protect mutations. Pagination and validation are mandatory; use stable Problem Details responses.

| Method | Path | Result |
|---|---|---|
| GET | /api/health | Readiness status without secrets |
| GET | /api/workspaces | Listed authorized workspaces |
| POST | /api/workspaces/demo | Create seeded demo workspace; local profile |
| POST | /api/workspaces/{id}/sync | Scoped import; 202 job reference |
| GET | /api/workspaces/{id}/jobs/{jobId} | Job state and progress |
| POST | /api/workspaces/{id}/analyses | Validate and queue comparison; 202 job |
| GET | /api/workspaces/{id}/reports/{idOrKey} | Completed summary and coverage |
| GET | /api/workspaces/{id}/reports/{idOrKey}/export?format=md | Download deterministic report; json also supported |
| POST | /api/webhooks/github | P1 only; signature validation and dedup |
| POST | /api/workspaces/{id}/reports/{reportId}/test-runs | P1 only; approve bounded trusted fixture run |

Example analysis request (IDs are illustrative; real values returned by discovery):

```json
{
  "snapshotId": "snap-example",
  "baselineWorkflowId": "workflow-a",
  "candidateWorkflowId": "workflow-b",
  "scenario": "PROPOSED_UPGRADE",
  "eligibleCallIds": ["call-1", "call-2"]
}
```

GraphQL at `/graphql` for read-only exploration: `workspace(id)`, `snapshot(id)`, `workflow(id)`, `consumers(workflowId, directOnly, first, after)`, `report(id)`, paginated `findings(filter, first, after)`. Nest selectors under workspace; use access checks on every resolver, query depth/complexity limits and batch fetching to avoid N+1. No write mutations until justified.

### P1 controlled compatibility testing

The real differentiator over a YAML linter is testing a candidate against representative consumers. Implement an opt-in test adapter only after static analysis works.

1. Choose a small **allowlisted demo repository** with a pre-reviewed harness workflow on a trusted branch. Only synthetic controlled source and workflow revisions are eligible.
2. Verify candidate and baseline full SHAs and input fixture IDs against store/allowlist; require explicit approval, no user-supplied commands or arbitrary URLs.
3. Run the pre-reviewed, fixed harness for baseline and candidate with equivalent source fixtures and environment. Where reusable workflow ref must be literal, use separate trusted wrapper fixtures or reviewed pinned test PRs for each revision rather than trying to interpolate a dynamic workflow reference.
4. Use GitHub-hosted runner or another reviewed ephemeral isolation boundary, read-only default job token, no secret-bearing environment, no deployments, no self-hosted runner shared with valuable systems.
5. Poll/ingest trusted run outcomes using exact run IDs. Separate compile/test/scan/artifact checks, infrastructure errors, cancellations and skipped tests.
6. Persist paired evidence and link run IDs; compare pass/fail and elapsed time only where equivalent conditions are known. No production claims. Do not dispatch live untrusted fork code with privileged credentials or use `pull_request_target` to execute fork code.
7. If no credentialed runner is available for demo, use recorded/synthetic results clearly marked **simulated**, not claimed as real test evidence.

No production CI changes. Upgrade PR generation in P2 requires a reviewed patch preview, separate scope, target repository allowlist and human approval.

## 9. Security and AI

- Default Docker bind to localhost; MongoDB private Compose network, authentication where configured, no public DB port. Do not deploy unauthenticated demo mode to the Internet.
- Use minimal repository permissions. Protect secrets with local environment or mounted file; redact logs; never commit `.env`, PEM keys, tokens, database dumps or secret values. Validate outbound GitHub API host and path; prevent arbitrary user-provided URLs.
- Treat workflow source, PR text, logs and response payloads as untrusted. Use safe YAML parsing, source limits, timeout and SSRF defenses. Render escaped text; sanitize exported Markdown and no raw HTML. Never execute source during static analysis.
- If a GitHub App is used, installation access does not itself authorize every web user. Local use is owner-scoped; any hosted multi-user variant requires a real identity/installation authorization model, tenant isolation and explicit review before public exposure.
- Avoid exposing workflow content beyond authorized scope; permit local workspace deletion. Store only needed metadata and small excerpts. Revoke tokens/uninstall app after demonstrations.
- Webhooks: HMAC SHA-256 raw-body signature, constant-time compare, reject before handling, bound size; validate installation and repo selection. No duplicate processing on same delivery.
- AI optional: deterministic engine owns classifications. Agent receives sanitized issue evidence with source bounds and returns a structured explanation/migration proposal. Reject unverifiable claims and don't give model tokens, arbitrary shell/network, merge tools or secret-bearing logs. Treat prompt injection from source content as data. Store provider/model metadata only if used.

## 10. Testing, evidence, benchmarks

| Layer | Required examples |
|---|---|
| Parser | YAML 'on' key, duplicate keys, unsafe tags, malformed docs, ambiguous scalar, input types, local/remote call, absent vs null, nested calls. |
| Ref resolver | exact SHA, branch/tag observation, local same commit, missing ref, inaccessible repo, unauthorized scope, retries and bounds. |
| Graph | direct edges, multi-hop path, shared callee, cycle, repeated paths, max-depth cutoff, unresolved edge, same repo different revisions. |
| Contract diff | each supported rule, baseline failures, type mismatch, expression unknown, named secret changes, removed output usage, default/runner change. |
| Mongo + jobs | Testcontainers real MongoDB, unique indexes, immutable snapshot, duplicate request, expired lease retry, stale lease rejection, partial report not visible. |
| REST/GraphQL | input validation, access scope, pagination, bounded depth, status/export, no secrets leaked, stable response errors. |
| UI | import -> select baseline/candidate -> result -> finding -> export; loading, partial and unknown cases. |
| Integration (P1) | signature valid/invalid, same delivery twice, exact commit event, PR reporting permission denied, controlled paired tests. |

Use golden fixture reports; compare stable normalized hashes and expected findings. Seed a deliberately incompatible example with known correct counts plus a case with ambiguous expressions and missing repos. Add graph load fixtures such as 100 repositories/1,000 supported nodes and measure elapsed time, peak heap and API calls on named local hardware. Report measured median/range for repeated runs, not invented speedups. Compare an indexed reverse traversal with a naive repeated scan if useful. Bound the test job budget.

## 11. Local operations and optional AWS

- One documented `docker compose up --build` from repo root; fixture mode default. API/UI served on localhost; DB internal network.
- Frontend build can be served through a small same-origin proxy, API commands/GraphQL proxied to Spring; restrict dev CORS. Keep config in sample environment file using dummy values.
- CI uses Maven verify, npm tests/build, real MongoDB integration tests and dependency review. Pin action versions and runner environment; protect secrets in CI.
- Observe import/analysis duration, queue length, failures by reason, coverage count and rate-limit errors via Spring Actuator and safe structured logs. Use local log output; no external telemetry required.
- Optional AWS learning path: export sanitized report artifact to private S3 bucket or temporary test deployment of Docker image via ECR and ECS/Fargate with CloudWatch; choose viable MongoDB networking/storage before any deployment. No public production service required. Use least-privilege role, encryption/private access, budget alert and a teardown checklist (tasks/services, load balancer/NAT if used, ECR, logs, bucket/object retention). Keep local reproduction as source of truth; document actual commands and costs if experiment completed. No recurring cloud service by default.

## 12. Repository structure and deliverables

```text
ripple/
  ARCHITECTURE.md                 # canonical repository filename
  IMPLEMENTATION.md
  README.md
  pom.xml
  mvnw
  backend/
    domain/                       # pure parser, contracts, graph, rules
    platform/                     # Spring, adapters, Mongo, jobs, APIs
  web/                            # React + TypeScript
  fixtures/
    org-manifest.json
    repositories/
    expected/
  docs/
    adr/
    demo/
  infra/
  compose.yaml
  .github/workflows/
```

Planning documents live at the repo root under their canonical names; companion links already point to them.

### Release checklist

- Runnable source repository, clearly scoped README and setup/cleanup instructions.
- Original screenshots or a 60–90 second demo embedded or linked from README.
- Architecture and implementation guides; ADRs on version pinning, Mongo persistence, unsupported syntax and runner trust boundaries.
- Real tests and reproducible fixture data; optional screenshot of a personal authorized GitHub import.
- Concise results with honest measured benchmark and known limitations.
- Verify that fixture data is synthetic, credentials are excluded, and the name and license are available.

## 13. References and open decisions

Public technical references (verify versions and configuration while implementing):

- GitHub reusable workflows: https://docs.github.com/en/actions/how-tos/reuse-automations/reuse-workflows
- Workflow syntax: https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax
- GitHub App permissions: https://docs.github.com/en/apps/creating-github-apps/registering-a-github-app/choosing-permissions-for-a-github-app
- GitHub installation authentication: https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/authenticating-as-a-github-app-installation
- Webhook validation: https://docs.github.com/en/webhooks/using-webhooks/validating-webhook-deliveries
- GitHub Actions trusted workflow boundaries: https://docs.github.com/en/actions/reference/security/securely-using-pull_request_target

Open decisions: final Java/Spring/dependency versions, license and product name availability; which personal repositories to install the app on; exact static output-expression support; practical test-harness restrictions; whether AWS/AI are worth investing further time. Validate the market and adoption independently before describing Ripple as a startup. No actual application implementation or deployment is claimed by this specification.
