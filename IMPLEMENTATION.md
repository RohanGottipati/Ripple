# Ripple — step-by-step implementation guide

**Companion:** [ARCHITECTURE.md](./ARCHITECTURE.md) (source of truth for feature scope, semantics and security boundaries)  
**Goal:** Build a credible local MVP of shared CI/CD workflow compatibility analysis, with substantive Java/Spring Boot code.  
**Timeline:** 10 focused development days for P0, followed by optional phases. Treat dates as timeboxes and test gates as requirements.

**Owner:** Rohan Gottipati

> Ripple is an independent developer tool. Develop against synthetic fixtures and personally authorized repositories. The core MVP runs locally with fixture data and read-only integration.

## 0. Working rules and milestone plan

1. Copy these two documents to the repo root (canonical names ARCHITECTURE.md and IMPLEMENTATION.md; adjust companion links).
2. Commit the specification before beginning. Track significant decisions with short ADRs.
3. Build the smallest complete vertical slice first, then expand the supported syntax and integrations. Each milestone must have tests and a manual demonstration.
4. Keep the fixture mode runnable from a fresh clone. Document every unsupported construct.
5. Use each implementation step to understand the technology and architecture. Review the core Java parser adapter, graph traversal, compatibility evaluator, Mongo job claim and Spring endpoints with implementation explanations, source walkthroughs and automated tests.
6. Preserve a runnable P0 release/tag and a 60–90 second demo. Optional phases must not break local reproduction.
7. Update the same [living architecture page](docs/architecture.html) at each milestone. Reflect the modules and data flow that actually work, verification results, remaining capabilities and the next development step. Keep the README status and implementation documentation in agreement.

| Timebox | Milestone | Required working output |
|---|---|---|
| Day 1 | Bootstrap Java and CI | Maven build, UI skeleton, domain test, health endpoint |
| Day 2 | Typed YAML parser | Validated workflow contracts, calls, diagnostics |
| Day 3 | Graph + fixtures | Version-qualified dependency graph and repeatable sample org |
| Day 4 | Contract diff and impact engine | Baseline/candidate findings with correct distinct exposure states |
| Day 5 | MongoDB and durable jobs | Persist immutable snapshots/reports, idempotent commands |
| Day 6 | REST + GraphQL | Scoped imports, analyses, graph/report queries and exports |
| Day 7 | GitHub read-only adapter | Import opted-in demo repositories and exact commits |
| Day 8 | React UI and graph | Full demo UX using real backend, no fake results |
| Day 9 | End-to-end and failure tests | Golden report, local Compose, measured benchmark |
| Day 10 | Package and release | README, video, screenshots, reproducible release |
| After P0 | Signed webhooks + PR checks | Opt-in automated analyses and report status |
| After P0 | Controlled compatibility matrix | Paired baseline/candidate tests in demo repos |
| Stretch | AI explanations, temporary AWS, rollout assistance | Only if the core is strong and preparation time permits |

Prioritize the working analysis engine, reproducible local setup and a clear demonstration. Review the technology and architecture as each milestone is completed.

## 1. Day 1 — Java, Maven, Spring, repository setup

### Prerequisites

- Java 21 LTS (or another supported compatible LTS), Git, Docker/Compose, Node supported LTS, Java IDE.
- Maven Wrapper generated in project; use it for all Java commands.
- No AWS account, GitHub App credentials or model API key needed.
- Check supported Spring Boot, Java, MongoDB, parser, Node and image versions against maintained official documentation. Pin tested versions, image tags/digests, Maven plugin versions, wrapper and package lockfile. Do not use floating latest images.

```bash
java -version
git --version
docker version
docker compose version
node --version
npm --version
mkdir ripple && cd ripple
git init
mkdir -p backend/domain backend/platform web fixtures/repositories fixtures/expected infra docs/adr docs/demo .github/workflows
```

### Project layout and Maven

Use Spring Initializr to create the platform module under `backend/platform` with Maven and Java. Root POM is a parent/aggregator, domain module is a library, platform depends on domain. Use package names such as:

```text
dev.ripple.domain.contract
dev.ripple.domain.workflow
dev.ripple.domain.graph
dev.ripple.domain.analysis
dev.ripple.platform.config
dev.ripple.platform.workspace
dev.ripple.platform.source
dev.ripple.platform.snapshot
dev.ripple.platform.job
dev.ripple.platform.report
dev.ripple.platform.api
dev.ripple.platform.graphql
dev.ripple.platform.webhook
dev.ripple.platform.testing
```

Domain has no dependency on Spring, MongoDB or GitHub clients. Add JUnit 5 and safe YAML parser. Platform starts with Spring Web/MVC, Validation, Actuator and test starter. Stage Spring Data MongoDB, Spring Security, Spring GraphQL and Testcontainers dependencies when needed, using Spring dependency management and verified versions. Frontend uses React + TypeScript + Vite.

Use Maven Surefire for unit tests and Failsafe for integration tests (name integration classes `*IT` if configured that way). Only platform is a bootable application. Configure compiler release and dependency locking as appropriate. Start CI from day one: JDK setup, Maven wrapper verify, frontend install via npm ci and build/test once initialized. Keep permissions minimal.

```bash
./mvnw -B clean verify
./mvnw -pl backend/platform -am install
./mvnw -pl backend/platform spring-boot:run -Dspring-boot.run.profiles=local
curl -fsS http://localhost:8080/actuator/health
```

Add `.gitignore` for Java target, npm artifacts, .env, .pem, key files, database dumps and IDE config. Supply `.env.example` with dummy local values. No public server. Document installation.

**Learn:** records, enums, interfaces, constructor injection, Maven lifecycle, JUnit and Controller→Service→Repository responsibilities.  
**Gate:** Java build + test pass and local health endpoint returns healthy; push initial CI on your own GitHub repo.  
**Commit:** `chore: bootstrap Ripple Java workspace`

## 2. Day 2 — Parse GitHub Actions workflow contracts

Read architecture §§5–6 and GitHub official syntax. Start with synthetic fixtures, not a live API.

### Domain types

Implement immutable types for `RepositoryId`, `CommitSha`, `WorkflowPath`, `WorkflowLocator`, `InputSpec`, `SecretSpec`, `OutputSpec` or output names, `WorkflowContract`, `WorkflowRef`, `CallSite`, `ParseDiagnostic`, `SourceSpan` and `ParsedWorkflow`. Preserve raw literal ref and span plus normalized values. No secrets values in DTOs or diagnostics.

Implement interface:

```java
interface WorkflowParser {
    ParsedWorkflow parse(WorkflowLocator locator, String source);
}
```

Use a maintained safe parser; select a schema that handles GitHub's specifically important `on` key. Configure duplicate-key rejection, bounded aliases/nesting/document/input size and safe construction (no user types). Parse to typed intermediate records; validate required fields. Mark unsupported shapes, never execute expressions or shell.

Tasks:
- Normalize `on.workflow_call` (map including inputs, explicit secrets and outputs; handle valid declaration forms conservatively).
- Parse each input's declared type, required state and default presence/value; validate known scalar categories.
- Extract only **job-level** `uses` reusable workflow calls.
- Read call-site input keys and literal kinds including missing vs null, explicitly named secrets or `inherit`.
- Extract clear `needs.<job>.outputs.<name>` evidence where implemented; unsupported expression cases remain unknown.
- Distinguish literal/expressions; enumerate unsupported/invalid shapes with diagnostics, don't silently coerce.
- Capture source file, job ID and line/span where parser supports it. Never include arbitrary raw secret expressions or values in reports.

### Tests

- Baseline/candidate from architecture; optional/new required input.
- YAML key `on` remains a string. Nested arrays/maps and quotes.
- Boolean `false` vs string `'false'`, number vs quoted number, absent vs explicit null.
- Two reusable workflow calls, step-level actions excluded.
- Same-repo vs remote `uses`, symbolic ref with slash, exact SHA format; reject invalid or dynamic forms rather than guess.
- Inherited secrets, dynamic input and unsupported contexts.
- Missing job ID/call target, duplicate keys, malformed document, malicious tags and alias/depth limit.

**Gate:** Golden parsed workflow fixture and unit suite match expected contracts, calls and diagnostics. No runtime code execution.  
**Commit:** `feat: typed workflow contract and safe parser`

**Day 2 complete.** Six synthetic parser fixtures and their expected parsed results are in `fixtures/parser` and `fixtures/expected/parser/golden.json`. See [workflow parser documentation](docs/workflow-parser.md) for coverage, limits and verification.

## 3. Day 3 — Fixture organization and dependency graph

Read architecture §5. Start with an in-memory adapter.

### Seed data

Create a manifest with stable fake repo IDs, repo names and fake 40-character commit IDs generated consistently for fixture simulation. A fixture repo maps each commit to workflow file content and branch/tag mappings. Use an original demo namespace and synthetic data.

| Repo | Scenario |
|---|---|
| platform | Central shared build A and candidate B, symbolic v1 points to A |
| catalog-api | Direct call omitting new required java-version |
| payments-service | Direct call supplies correct string version |
| reporting-service | Direct call passes removed legacy-mode |
| customer-api | Direct call reads removed report-id output |
| directory-service | Direct SHA pin to A; supplies missing or incompatible parameter for B |
| integration-wrapper | Intermediate reusable workflow calls central build; direct compatibility check against B |
| notifications-service | Calls integration-wrapper; transitive exposure, no assumed direct central contract failure |

Add separate fixture cases for unknown expression, an inherited secret, out-of-scope ref, cycles and missing target. Define an expected report after calculating actual call-site counts. Include snapshots for fixed commits and document the intended fixture relationships.

Folder example:

```text
fixtures/
  org-manifest.json
  repositories/platform/<fixture-sha>/.github/workflows/build.yml
  repositories/catalog-api/<fixture-sha>/.github/workflows/ci.yml
  ...
  expected/p0-impact.json
```

### Graph implementation

Define provider interface from architecture §8. Local provider loads only within fixture root; normalize and check paths, no traversal outside root. Source adapter returns canonical IDs, commit resolution and explicit missing/inaccessible statuses. Repository scope is passed to every method.

Implement:
- Source loader enumerates selected repos, workflow paths, commit IDs and parsable documents.
- Resolve remote calls by repo + path + ref to exact commit; same repository local call uses caller commit. Record symbolic ref observations.
- Store directed edges from caller to callee and reverse adjacency index. Include unresolved edge evidence.
- Traverse BFS from target baseline in reverse with visited IDs, direct/transitive labels, shortest evidence path, bounded traversal and cycle detection; don't enumerate an exponential number of paths.
- Cache source resolution and each document fetch per import. Enforce configured limits (e.g. 200 selected repos, 1,000 nodes, 5,000 edges and configurable recursion depth/time/size). Bound values initially; tune from measurements.
- Snapshot identifies parser/resolver version and scope. Re-import after source changes rather than mutating prior nodes.

### Tests

Two callers same shared version, same repo two version-qualified nodes, intermediate wrapper, cycle, diamond graph, missing repo, symbolic ref moves, pinned ref unchanged, duplicate edge and bounded traversal. Assert nodes/edges sorted deterministically and exact shortest path. A direct graph failure must not produce a fake transitive missing-input finding.

**Learn:** graphs, BFS/DFS, maps/sets, asymptotic complexity, dependency indexing and immutable records.  
**Gate:** A CLI/unit test prints the expected direct and transitive callers of central workflow A and surfaces unresolved references.  
**Commit:** `feat: version-aware dependency graph and fixture organization`

**Day 3 complete.** The fixture source, scoped graph importer, immutable revision-qualified nodes and call edges, reverse traversal, cycle evidence and import limits are implemented. The eight-repository demo contains nine nodes, six direct calls to the baseline and one transitive call. The isolated graph cases exercise missing and inaccessible resources, rate limiting, cyclic dependencies, diamond paths, ref movement and parser uncertainty. See [graph documentation](docs/dependency-graph.md) and [golden graph results](fixtures/expected/day3-graph.json).

## 4. Day 4 — Compatibility analyzer (the main differentiator)

Read architecture §6. Make the domain a library that can be tested without Mongo or a network.

### 4.1 Contract comparison

Implement `ContractDiffer` producing stable `ContractChange` reason codes, old/new values and evidence. Build rule strategies only for supported semantics:
- Added input, removed input, required flag change, type change.
- Added/removed named secret and required flag change, with inherit marked unknown.
- Removed output and simple evidence of a consumer reading it.
- Default value or behavioural change requiring review. Do not pretend to simulate CI runtime.
- Unsupported syntax, invalid parsed contracts, unresolved refs -> explicit diagnostics.

Use the GitHub documentation as reference. Test each rule before adding another.

### 4.2 Direct consumer evaluation

Implement `CompatibilityAnalyzer`, separate diff from evaluating individual call sites. Compare a call against A and B, collect findings for each, distinguish already broken calls from new failures. Preserve exact field/job/path/evidence.

| Fixture call | Baseline | Candidate | Expected |
|---|---|---|---|
| No java-version supplied | Valid for supported rules | Missing newly required input | REGRESSION |
| Correct string version, no legacy input | Valid | Valid for supported rules | STATIC_PASS |
| Supplies removed legacy-mode | Valid | Undeclared input | REGRESSION |
| Clearly uses removed report-id output | Present output | Missing expected output | REGRESSION (contract usage) |
| java-version numeric despite old string spec | Invalid | Invalid | PREEXISTING_FAILURE |
| java-version dynamic expression | Cannot evaluate statically in relevant rule | Uncertain | NEEDS_REVIEW |
| Pinned to A and user plans no upgrade | Current A unchanged | Not applied to current | Exposure unchanged; candidate findings are hypothetical or not applicable |

Secrets inherited from unknown context: NEEDS_REVIEW, not automatic failure. Unknown baseline with known candidate violation: show supported violation, no unsupported assertion that baseline was valid. Direct failures propagate a separate exposed path for transitive dependents, not invented contract violations at their own call sites.

### 4.3 Report builder

Produce normalized results sorted by IDs/reason code. Separate:
- direct evaluated calls and primary classifications (counts sum to evaluated calls),
- distinct affected repositories,
- transitive exposures,
- exposed moving references vs pinned/explicit upgrade scenarios,
- unsupported/unresolved coverage,
- contract deltas and individual findings,
- status with reason/evidence.

Stable `analysisKey` hashes immutable snapshot ID, comparison SHAs, scenario, eligible call IDs and analyzer version. A normalized result hash excludes wall-clock data, job IDs and processing order. Write golden JSON fixture containing actual expected counts and findings. Repeat same analysis and verify hash.

**Learn:** enums, pattern matching, Strategy vs simple conditions, test-first implementation, deterministic hash and complexity.  
**Gate:** Assert the complete golden report in pure Java and a second independent fixture with unknown/preexisting cases. Demonstrate the impact report from CLI before building UI.  
**Commit:** `feat: deterministic workflow contract impact analyzer`

**Day 4 complete.** The pure Java engine compares contracts and evaluates calls against both revisions. The report records each caller's rollout exposure, known failures, uncertainty, repository counts, and shortest paths from transitive consumers to exposed regressions. The packaged CLI demonstrates the [golden eight-repository report](fixtures/expected/analysis/day4-impact.json). A separate [compatibility fixture](fixtures/analysis-cases/org-manifest.json) covers a static pass, preexisting failure, expressions, inherited secrets and unresolved coverage. See [impact analysis documentation](docs/impact-analysis.md) for the CLI, rule scope and verification.

## 5. Day 5 — MongoDB persistence and durable jobs

Read architecture §7. MongoDB is the primary database, not an extra system added for a logo.

### 5.1 Configure local Mongo

Add to Compose a pinned compatible MongoDB image, named database volume, private network, local dummy credentials where configured and a health check. Keep database port unpublished unless required for dev; if published, bind only to localhost. URI read from env, not hardcoded with real credentials. Start unit/integration testing via Testcontainers using a real Mongo server.

Persist:
- workspaces, authorized repository set, discovery state;
- workflow definitions indexed by workspace/repo/path/SHA/parser version;
- graph snapshots + edge docs with explicit snapshot state and indexes;
- report header, findings and evidence docs keyed by analysis key;
- durable jobs.

Implement Spring Data Mongo repositories or MongoTemplate where custom atomic updates/indexes are needed. Configure explicit indexes. Use separate edge/finding collections to avoid unbounded BSON documents; cap records and request size. No auth keys or secret values in Mongo reports.

### 5.2 Staging and publish

Use single-document CAS updates and unique IDs: BUILDING → READY/PARTIAL, or FAILED. Idempotently write definitions/edges during staging, retain coverage diagnostics, publish the snapshot header only when complete. Similarly create a report in BUILDING state, write deterministic finding IDs, then mark complete; readers only return completed reports. Avoid untested multi-document transactions with standalone Mongo.

Define a unique workspace + analysisKey index for reports and workspace + requestKey for jobs. Repeated commands return prior result/job identity. Add pagination indexes for graph and report queries.

### 5.3 Bounded worker

- Commands validate and persist job with stable request identity; return 202.
- Atomic `findAndModify` claim of eligible queued/retry job or expired lease; set new lease token and deadline, increment attempt.
- Verify lease token on renew, completion and requeue. Write deterministic result records with insert-if-absent semantics and compare hashes on collision; never overwrite completed results. Only expose a result linked by the current lease holder's successful job-state CAS. Do not assume read-then-write across collections is atomic.
- Bound concurrency and job duration; use idempotent persistence so crashes/retries don't duplicate edges/findings.
- Classify network/rate-limit errors as retry with capped exponential backoff and jitter, invalid inputs/permission failure as visible review/terminal outcome. Track safe error codes, never raw tokens.
- Test worker states, partial snapshot and report visibility, duplicate command, simultaneous claim, stale lease, restart and stable analysis result.

**Learn:** Spring Data MongoDB, document shape tradeoffs, indexing, async jobs, CAS, retries/idempotency.  
**Gate:** `./mvnw -B verify` passes integration tests; seed/import/analyze survives restart and duplicate request produces one published result.  
**Commit:** `feat: durable MongoDB snapshots reports and jobs`

## 6. Day 6 — Spring Boot REST and GraphQL

Read architecture §§8–9. Expose domain services with clear contracts.

### REST commands and reports

Controller endpoints:
- List/create local demo workspace; sync selected repositories.
- Create comparison from snapshot/baseline/candidate IDs, scenario and eligible call IDs.
- Get scoped job status with safe progress/errors.
- Retrieve completed report, export Markdown/JSON with sanitized evidence.
- Health check with no secrets.

Use typed DTOs and Jakarta Validation, service layer ownership/workspace checking, stable error codes and Spring Problem Details. Validate page sizes, IDs, exact versions and eligible scope. Return 202 for durable commands; reject mismatched workspace/IDs. Use explicit CORS for development and same-origin UI in Compose; protect local mutation endpoints with appropriate session/token/CSRF handling. Bind default runtime to localhost (container internal listeners may bind to container interfaces, host publishing still loopback-only). If you later deploy publicly, add full authenticated multi-user authorization before enabling repository access.

### GraphQL reads

Use Spring for GraphQL. Example schema shape; adapt IDs/page types to actual DTOs:

```graphql
type Query {
  workspace(id: ID!): Workspace
}
type Workspace {
  id: ID!
  snapshot(id: ID!): Snapshot
  report(id: ID!): ImpactReport
}
type Snapshot {
  id: ID!
  workflow(id: ID!): Workflow
  consumers(workflowId: ID!, directOnly: Boolean, first: Int!, after: String): ConsumerPage!
}
type ConsumerPage {
  nodes: [Consumer!]!
  hasNextPage: Boolean!
  endCursor: String
}
type Consumer {
  callerId: ID!
  repository: String!
  exposure: String!
}
type ImpactReport {
  id: ID!
  summary: String!
}
type Workflow {
  id: ID!
  path: String!
  sha: String!
}
```

Add report findings connection, filter enums and typed summary fields as UI needs them. The sample is illustrative, not final schema. Enforce paging, depth/complexity, resolver-level scope check and batch loads if nested graph queries cause N+1. No public unauthenticated GraphQL exposing repo data.

Tests: MockMvc auth/scope and invalid DTOs, async 202 + job retrieval, report not visible before complete, GraphQL workspace isolation and bounded queries, deterministic report export. OpenAPI or documented examples for REST; check schema and example queries.

**Learn:** Spring MVC controller/services, dependency injection, validation, exception handling, GraphQL schemas/resolvers, API-vs-database boundary.  
**Gate:** Use curl or local HTTP client to load the demo, sync, compare and fetch report and consumer graph. Endpoints function without GitHub.  
**Commit:** `feat: REST commands and GraphQL graph/report API`

## 7. Day 7 — Read-only GitHub discovery

Read architecture §8 and official GitHub App docs. Fixture mode remains default/reference behaviour.

### 7.1 Personal demo repository setup

Create a small set of **your own** repositories or permitted test organization. Use generated example Java/Node projects and shared workflow fixtures, not work content. Register a development GitHub App with minimum read permissions for needed metadata/contents and optional pull-request metadata. Install on specifically selected demo repos. Do not grant broad organization access or write permissions for core discovery. Keep private key and local config out of Git, in restricted files or environment; redact credentials.

Implement adapter using Spring REST client (or chosen maintained GitHub SDK) with a fixed API host. Authenticate installation token using app credentials, cache only until expiry with safe refresh. Only access allowed installation/repo IDs. Verify required permissions for each endpoint against current docs. Never put credential in URL, frontend, logs or fixture output.

### 7.2 Read source exactly

- Enumerate installation-scoped repositories (paginate); filter to user-selected scope.
- Resolve default branch/candidate refs to exact commit SHA and record original ref + observation; respect documented tag/branch precedence.
- List workflow directory at specific SHA; fetch supported YAML paths at same exact SHA; cap bytes/files/concurrency. Do not silently fetch main instead.
- Resolve nested references through same adapter under allowlisted scope. Record missing/inaccessible as unknown; rate-limit errors retry with capped backoff and documented response headers.
- Support manual rescan and candidate commit selection. If target and candidate ref selection require extra fetched workflow definitions, include them as immutable comparison inputs and record their coverage, not fake a graph edge to candidate.
- Do not run any workflows or clone arbitrary URLs. Parse retrieved workflow text only.

Mock HTTP test server for paginated repos, 401 refresh, 403 rate/permission, 404 inaccessible, symbolic ref observation and exact commit reads. Test malicious or out-of-scope identifiers. Integration against actual personal demo only when credentials are explicitly configured; optional credential-free fixture test is always available.

**Learn:** REST clients, GitHub App authentication, ref pinning, pagination, backoff, credential boundaries.  
**Gate:** Import personally authorized sample repos and compare two actual commits, or document integration blocker and demonstrate mocked provider. Do not claim a live import if not run.  
**Commit:** `feat: scoped read-only GitHub repository source`

## 8. Day 8 — React dashboard

Build a clean original dashboard; prioritize real API integration, not marketing page or fake numbers.

### Views

1. **Workspace/repositories:** load fixture, import selected personal repos, view last sync and permission/coverage warnings. Repo list has loading/error/empty states.
2. **Dependency explorer:** central workflow selection, direct/transitive reverse graph, reference badge and unsupported node details. Use manageable graph size, filters and an accessible list fallback. Back end supplies real nodes/edges and provenance.
3. **Compare revisions:** choose exact baseline/candidate and scenario: hypothetical upgrade vs exposure of moving references. Display selected SHA and target coverage; submit request, poll job with bounded interval and cancellation when unmounted.
4. **Impact report:** contract diff, separate direct results/transitive exposure/unknown coverage, filter by category or repo. Finding panel shows expected/actual evidence, call site and source graph path. Primary classification label is **Static checks passed**, not "safe to deploy".
5. **Export:** download stable Markdown/JSON via REST. "Run compatibility tests" not shown as available unless P1 executed.
6. **Settings:** fixture mode, optional GitHub connection state, local reset/delete and documented limitations.

Use React state/query hooks, typed API responses, accessible semantic components, separate GraphQL query and REST command adapters. Display explicit fixture banner. Avoid rendering untrusted HTML from source; display escaped code. UI never receives credentials. Build tests for loading, error, empty, missing permissions and unknown result views.

Compose integration: frontend built into static image with reverse proxy (same-origin API/GraphQL, only local host port). Configure API path/proxy consistently. Use development proxy rather than broadly enabling CORS. Confirm production build loads from fresh clone.

**Gate:** Complete manual demo using real P0 backend, from fixture import through impact report and export. Playwright tests one happy path and one partial/unknown path.  
**Commit:** `feat: Ripple impact explorer and report dashboard`

## 9. Day 9 — Reliability, benchmark and packaging

### 9.1 Compose

Ship a root `compose.yaml` with backend, frontend and Mongo. Named local volume, private DB network, pinned bases/images, health/readiness, local-only published web endpoint. Keep default mode fixture-only, credentials not needed. Document exact web URL (example http://localhost:3000) and service ports based on actual Compose configuration.

```bash
cp .env.example .env              # only if required by actual config
docker compose up --build -d
docker compose ps
docker compose logs --tail=100 api # actual service name in compose
docker compose down
# Optional explicit reset: docker compose down -v (deletes demo data)
```

Confirm frontend → backend → Mongo communication and seeding from clean volume. Don't require a manual token or cloud account. CI starts containers or integration tests via Testcontainers.

### 9.2 Verification matrix

| Scenario | Test |
|---|---|
| Stable static findings | Golden reports repeated in shuffled traversal order |
| YAML valid/invalid | Unsafe tags and duplicate keys fail safely, on and type handling correct |
| Ref integrity | Observed ref SHA, pinned unchanged, missing remote visible |
| Direct vs transitive | Wrapper's failure visible, downstream exposed without false direct finding |
| Unknowns | Dynamic values/inherit/unsupported are not reported as PASS |
| Job concurrency | One effective claim/result per request; lease/restart/retry works |
| Storage | Real Mongo, scoped indexes, immutable and partial publication |
| API | Scope, validation, paging, export, rate/errors |
| Security | Secret redaction, untrusted source escaped, no unwanted network/run |
| UI | Complete workflow and inconclusive/error states |
| Fresh install | Clean clone/volume, no GitHub or AWS account required |

### 9.3 Honest benchmark

Generate a deterministic graph fixture (small demo, then e.g. 100 repos/1,000 nodes with direct/multi-hop calls and injected violations). Compare expected known counts before measuring. Measure local parse/import/analyze time, approximate heap and API calls where relevant; repeat at least 5 times, include machine/JVM and fixture size. If comparing simple repeated scan vs reverse adjacency, ensure same inputs/results. Report observed results and limitations, not projected production numbers or invented metrics.

Document one architectural decision each for: pure domain separation, Mongo vs relational storage, pinning refs, unsupported syntax and safe testing. Scan for secrets before pushing. Validate README examples.

**Gate:** Clean setup and repeatable tests pass; normalized report hashes match; benchmark records actual observations.  
**Commit:** `test: harden fixtures integration and reproducibility`

## 10. Day 10 — Documented MVP release

### README

- One-line explanation: understand the downstream compatibility of shared CI/CD workflow updates.
- Concrete example of A→B and breaking consumer calls.
- Original screenshots and demo recording.
- Architecture diagram and technical stack with explanation of each choice.
- Local startup commands, fixture demo and optional read-only personal GitHub integration.
- Supported contract rules, unknown conditions, coverage and limitations.
- How to run unit/integration/e2e tests; actual benchmark results and methodology if measured.
- License choice only after checking third-party compatibility; confirm name availability before publishing.
- Document the actual measured results and verification methodology.

### 60–90 second demo script

1. 0–12s: explain shared workflow used by multiple app repositories (show demo graph).
2. 12–28s: compare exact A and candidate B; illustrate newly required input and removed field/output.
3. 28–48s: open initial report; show a definite direct regression, passing supported checks, and pinned caller's hypothetical upgrade.
4. 48–63s: open transitive wrapper path and one ambiguous/unresolved case to demonstrate honesty of analysis.
5. 63–78s: export report; show real GitHub import if implemented and tested; otherwise demo fixtures openly.
6. 78–90s: explain Java/Spring Boot core, Mongo durability, GitHub integration and local Compose startup. Optional mention of next steps, not unimplemented features presented as done.

### Release readiness

Before sharing the repository, verify the README, demo accessibility, test results, readable code, setup instructions and exclusion of credentials.

**Gate:** tag a working P0 release after tests and actual recorded demo; include limitations and future phases.  
**Commit:** `docs: ship Ripple demo and documented release`

## 11. P1 — Webhooks, durable event-driven analysis and PR reports

Do not let this block P0. Manual sync already works locally; real inbound webhooks require an explicitly configured HTTPS-reachable endpoint, so no mandate to expose it.

- Configure webhook event subscription for demo app. Signature verification on raw payload: HMAC SHA-256 and constant-time comparison against `X-Hub-Signature-256`. Test published test vector; don't log key or raw unfiltered payload. Validate event type and selected installation/repo after signature.
- Persist unique installation + delivery ID, minimal event metadata and stable job key; deduplicate same delivery. Reconcile a crash between delivery receipt and job enqueue by using single durable record/periodic reconciliation; do not acknowledge a delivery as handled without durable recovery path.
- For relevant PR events fetch exact base/head commits, verify target and scope, queue a fresh analysis. Treat unsupported fork/head visibility as unknown; no execution.
- Handle out-of-order PR updates: key reports by immutable pair, don't overwrite newer results with stale job; choose latest PR state only when matching observed head SHA.
- Optional check result/comment: add documented minimum permission only to the demo installation; publish once per analysis key and relevant commit, no modifications to repo source. Clearly label static findings and partial coverage; avoid declaring runtime success.
- Tests: valid/invalid signature, oversize payload, duplicate delivery, processing crash/reconciliation, updated PR while older job runs, permission denied, stale result.

For local demos, use signed captured synthetic payload fixtures and show durable event behaviour without public hosting.

**Gate:** delivery twice results in one analysis, updated head cannot receive stale check; no report publication without opt-in.  
**Commit:** `feat: signed idempotent GitHub event pipeline`

## 12. P1 — Controlled paired compatibility runs

Public CI/CD infrastructure is powerful but dangerous if a compatibility tool blindly executes untrusted workflow code. Implement only on an explicit personal allowlist.

### Build smallest safe test harness

1. Create a controlled demo consumer repo with a synthetic sample project and fixed reviewed test-harness workflow. Use known commit SHAs and an isolated, credential-free test environment.
2. Create two reviewed fixture wrappers with literal pinned reusable workflow references (A and B); reusable workflow uses refs cannot simply be parameterized dynamically. Alternatively prepare reviewed test PRs and run normal unprivileged test workflows on selected trusted demo code. Do not alter other repos automatically.
3. Define `TestPlan` with baseline/candidate revision IDs, consumer fixture SHA, trusted harness ID, bounded matrix and explicit approval record. Verify the entire plan against server-side allowlists. Never run arbitrary repository commands submitted via the UI.
4. Implement `CompatibilityTestAdapter` with a fixture/mock first, then GitHub Actions REST adapter for supported workflow dispatch/status access (validate permissions and dispatch semantics in official docs). Select fixed reviewed harness; send only validated fixture inputs. Track exact run identity through known correlation IDs and verify run belongs to test plan; if ambiguous, mark NEEDS_REVIEW.
5. Use a separate least-privilege enabled test installation, read-only job token by default, ephemeral runner, no secrets and no production targets. Never use privileged `pull_request_target` to run untrusted fork code. Set explicit cost/time/concurrency limits.
6. Compare paired results against same fixture/environment. Persist state per run: queued, running, success, failure, cancelled, skipped, infra error. Show evidence link and whether results are real or simulated; do not treat infra errors as contract regressions.
7. Capture controlled sanitized logs/artifacts only when needed; limit size and retention. Show tests that caught runtime issues not inferred from static checks.

Example useful controlled test: both versions build a toy Java project; candidate requires a newer runtime or produces a different artifact name and breaks its controlled consumer. Record actual result, not fabricated benchmark. It's OK to retain mock results if explained and full real test dispatch is not ready.

Do not attempt full arbitrary GitHub Actions emulation or execute YAML from arbitrary repositories. No production CI or automated merges.

**Gate:** one explicitly authorized paired run with documented exact revisions and trusted fixture, or a clearly marked simulated pairing; show static findings and measured/observed test results separately.  
**Commit:** `feat: opt-in compatibility test matrix`

## 13. Stretch — optional AI, AWS and rollout assistance

### AI explanations (not a core dependency)

Use a mock provider first. Interface takes bounded sanitized deterministic findings and returns schema-validated explanatory summary and proposed migration steps referencing real finding IDs. Model does not classify compatibility, receive secrets, execute shell commands, choose repos or write/merge code. Treat source text as untrusted. Add fixture tests for prompt injection, unsupported claims and unavailable model; deterministic report remains available.

### AWS learning experiment (optional, not hosting requirement)

Default project remains locally self-hosted; no required recurring cost. If you want practical cloud experience, choose one of these after P0:
- **Smallest meaningful exercise:** store a sanitized generated report in a private S3 bucket using a scoped development IAM role. Implement artifact exporter interface with local filesystem default and optional S3 adapter. Confirm encryption, access restrictions, no public ACL, scoped prefix and cleanup. Record actual operation, not just SDK dependency.
- **Temporary deployment exercise:** push a tested Docker image to ECR, run API as ECS task/Fargate in a reviewed private/controlled network, send logs to CloudWatch, connect to an appropriately secured supported MongoDB environment. Do not host unauthenticated demo/organization mode publicly. Validate availability, firewall rules, credentials, HTTPS if required, resource limits and cost assumptions prior to provisioning. Use a budget alert and explicit teardown.

Delete optional resources after demo/learning: ECS services/tasks, any load balancer/NAT used, logs according to retention, ECR images/repository if unused, optional S3 objects/bucket, Mongo service if provisioned. Verify no unnecessary running resources. Document real commands and outcome only if performed. No AWS account needed to install Ripple.

### Upgrade assistance

Preview proposed changed pinned refs or explicit literal inputs for a demo repo, human approval, generate draft PR with separate write permission on opted-in repo only. No auto-merge, production deploy or branch protection changes. Explain unsupported changes and require review. Add rollback/retry semantics if extending writes.

### Infrastructure expansion

Consider external queues and infrastructure when job throughput reveals a clear workload or scaling problem. Consider composite actions, other CI providers or organization-wide strategy after validating feature demand.

## 14. Troubleshooting

| Problem | First diagnostic |
|---|---|
| Parser treats on as boolean | Check YAML schema/version and tests; don't patch by unsafe regex. |
| Unknown refs | Confirm selected repo scope, correct repo/path/ref and exact resolution; show unknown instead of defaulting branch. |
| Graph misses consumers | Check scanned scope, pagination, unresolved edges and reverse adjacency. Do not assume org completeness. |
| Pinned caller labeled broken immediately | Separate candidate incompatibility from rollout reference exposure. |
| Too many duplicate findings | Verify call/stable finding IDs, dedup and deterministic sorting. |
| Incomplete report after restart | Check job lease, staged state and idempotent publish; never expose partial staging as complete. |
| Mongo integration fails | Check container health, URI and index creation, standalone vs transaction assumptions. |
| GitHub 403/404 | Inspect rate limit vs permission vs missing file with safe diagnostics. No broad permission escalation. |
| Webhook fails locally | Verify raw-body signature with fixture; actual incoming network not required. |
| GraphQL slow | Page results, batch resolvers, inspect query count and depth. |
| Tests unavailable | Show static result + test not run; never fabricate successful dynamic tests. |
| AWS work blocking MVP | Switch to local artifact storage and local Compose. Resume optional experiment later. |

## 15. Technical walkthrough

You should be able to explain:

- Why Java and Spring Boot, how constructor injection and controllers/services fit, when to use interfaces and records.
- How YAML parsing is constrained; why the `on` key and input types matter.
- BFS reverse dependency traversal, visited sets, complexity and version-qualified identities.
- What a static regression is versus runtime failure, baseline failures, uncertainty, pinned vs moving refs and transitive exposure.
- Mongo document/index tradeoffs, atomic job leases, idempotency, retry and crash handling.
- REST vs GraphQL roles; scoped repository access and pagination, no N+1.
- How your local GitHub App uses least privilege; why tests cannot execute arbitrary workflow source.
- Why you didn't need a cloud-hosted app or a broker, and what AWS task you actually completed if any.
- One difficult bug, one rejected architectural alternative, one measured result and one important limitation.

Keep technical claims accurate and tied to code you can walk through.

## 16. Final release checklist

- [ ] P0 tests pass in fresh local environment; reproducible fixtures and golden results included.
- [ ] Local Compose starts and stops cleanly; no ongoing cloud charges required.
- [ ] Both docs, README and actual implementation agree about feature scope.
- [ ] README demo video/screenshots and limitations present.
- [ ] GitHub read-only integration verified or accurately identified as incomplete.
- [ ] All names, links, ports and commands reflect actual repo setup.
- [ ] Synthetic fixtures, sanitized logs, excluded credentials and verified product claims.
- [ ] Check name availability and license before public release.
- [ ] Publicly share only when repository is ready.

**Implementation status.** Use the living architecture page and validated test results to track which milestones have been implemented and verified.
