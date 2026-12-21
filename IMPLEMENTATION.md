# Relay — step-by-step implementation guide

**Companion:** [ARCHITECTURE.md](./ARCHITECTURE.md) (source of truth for product, contracts, invariants and decisions)  
**Goal:** Get a demonstrable local vertical slice first, then progressively learn the full infrastructure stack.  
**Timeline:** Approximately 14 focused development days over winter break. The plan is ambitious; checkpoints, not calendar dates, determine when to move forward.

> All accounts, transfers and transactions in this project are synthetic. No bank integrations, real money, or real financial advice. Do not implement live financial actions. The architecture specifies intended behaviour; these instructions are not a claim that a project has already been built.

## 0. How to use this guide

1. Put both Markdown files at the root of a new Git repository.
2. Commit the specs before coding. Track changes as small architecture decisions rather than silently changing requirements.
3. Complete each phase in sequence. For every phase: read the relevant architecture section, implement the smallest required slice, add tests, manually demonstrate it, commit.
4. A failed acceptance gate means fix the previous phase before adding another technology.
5. Preserve a runnable P0 branch/tag. P1 and P2 should be incremental, not blockers on the core product.

**Learning rule for Rohan:** implement the domain evaluator, ledger service, persistence transactions and Kafka consumer yourself first. Use AI for explanations, reviewing work and generating test ideas. Don't have it implement the core without understanding it. After each phase, explain the code aloud as if an interviewer asked you to defend it.

### Schedule

| Timebox | Milestone | Required output |
|---|---|---|
| Day 1 | Bootstrap + Java foundations | Maven multimodule project, checks pass |
| Day 2 | Pure rule engine | Unit-tested deterministic Java evaluator |
| Days 3–4 | PostgreSQL + ledger + security | Balanced synthetic movements, persistence tests |
| Day 5 | REST workflows + obligations | Versioned drafts and validation |
| Day 6 | Simulator + approval | Deterministic preview, activate/pause |
| Days 7–8 | Kafka + outbox/inbox | Idempotent event-triggered action |
| Day 9 | React demo | Complete P0 vertical slice |
| Day 10 | RabbitMQ + async simulation | Retryable background job |
| Day 11 | MongoDB + Redis | Reconstructible artifacts/cache |
| Day 12 | Python + Bedrock adapter | Tool-using draft agent or mock |
| Day 13 | Deploy + CI hardening | AWS demo or reproducible deployment |
| Day 14 | Failure testing + demo | README, benchmark, 60–90 s recording |
| Stretch | Kubernetes + advanced extensions | Local kind, independent worker scaling exercises |

**If time is tight:** finish days 1–9, deploy a minimal version and record the demo. Add the other technologies afterward. A tested Java/Spring Boot/Kafka/Postgres product is more valuable than seven partially implemented components. Start tests and CI on day one rather than leaving testing until the end.

## 1. Day 1 — Bootstrap and understand Java/Spring fundamentals

### 1.1 Prerequisites
- Git/GitHub (new repository, private while learning if desired).
- Java 21 LTS (e.g. Temurin); IDE IntelliJ IDEA or VS Code Java extension.
- Maven 3.9-compatible wrapper (generate with Spring Initializr/Maven); use the wrapper after setup.
- Docker Engine/Desktop and Docker Compose v2; confirm containers run.
- Node.js supported LTS and npm; Python 3.12 or supported compatible release; AWS CLI v2 (later).
- Postman/curl optional. Avoid need for any AWS account or API key in local default profile.

Check locally:
```bash
java -version
mvn -version                 # until the wrapper exists
docker version
docker compose version
node --version
npm --version
python3 --version
git --version
```

Choose a maintained compatible Spring Boot 3.5 patch at bootstrap, verify against official requirements/advisories, pin it. Choose supported, compatible container tags for PostgreSQL, Kafka KRaft, RabbitMQ, MongoDB and Redis as they're introduced; confirm normal startup then pin. Do not commit a literal placeholder version or let floating latest images decide your build. Java 21 is a design choice, not a claim about Intact's exact deployed runtime.

### 1.2 Repository layout
```bash
mkdir relay
cd relay
git init
mkdir -p backend/domain backend/platform ai-agent web fixtures infra docs/adr .github/workflows
```

Copy ARCHITECTURE.md and IMPLEMENTATION.md into root. Add `.gitignore` for .env, credentials, *.pem, IDE files, Java target, node_modules, Python venv/cache, build artifacts, local DB dumps. Add `.env.example` with only dummy/local values. Review every commit for personal data. Choose license later after verifying third-party obligations.

Use Spring Initializr to generate the platform module (Maven, Java 21, Spring Boot selected patch). Root Maven parent defines modules backend/domain and backend/platform, dependency management/compiler release 21. Platform depends on domain; domain must not import Spring, JPA, Kafka or SDKs. Use package namespace `dev.relay.domain` and `dev.relay.platform`. Maven compiler should enforce 21; configure Surefire and Failsafe for unit/integration tests. Keep boot repackage only on platform.

Dependencies staged by phase:
- Domain: JUnit 5, optional small Jackson annotations only if needed (prefer platform DTO mapping), assert library.
- Platform start: spring-boot-starter-web, validation, actuator, test.
- Day 3: spring-boot-starter-data-jpa, security, PostgreSQL driver, Flyway + appropriate PostgreSQL support module for selected version, Testcontainers.
- Day 7: spring-kafka + Kafka test/Testcontainers.
- Day 10: spring-boot-starter-amqp.
- Day 11: spring-boot-starter-data-mongodb and data-redis.
- Provider SDKs in Python after day 11. Avoid importing dependencies preemptively.

Create packages:
```text
backend/domain/src/main/java/dev/relay/domain/{money,rule,simulation,event}
backend/platform/src/main/java/dev/relay/platform/{config,auth,account,ledger,obligation,workflow,simulation,ingestion,execution,outbox,job,audit}
backend/platform/src/main/resources/db/migration/
```

Create Spring Boot application and GET health endpoint (Actuator). Use Spring profiles `local`, `test`, `api`, `worker` where applicable. Single process can host both in early phases, but split profile activation before deployment. Disable worker listeners in API-only mode and avoid registering demo reset in hosted config.

Commands after wrapper:
```bash
./mvnw clean verify
./mvnw -pl backend/platform -am install
./mvnw -pl backend/platform spring-boot:run -Dspring-boot.run.profiles=local
curl -fsS http://localhost:8080/actuator/health
```
If root reactor command fails because the domain artifact isn't installed, use `-am install` then run platform. This is a build/run example; exact root POM and profiles must first be created.

### 1.3 CI from day one
Create GitHub Actions Java job on push/PR: checkout, setup pinned JDK, cache Maven, `./mvnw -B verify`. Set permissions contents: read. Use service containers/Testcontainers in later phases. Do not publish or deploy on PRs. Add frontend/Python jobs when their packages exist. Pin action versions and dependency lockfiles.

**Read/learn:** POJOs, records, enum/sealed interfaces, constructor injection, component scanning, Maven lifecycle (compile → test → package → verify), Spring MVC Controller → Service → Repository. Understand why pure domain types don't require the Spring application context.

**Gate:** wrapper build passes locally and CI; app starts; health responds; commit `chore: bootstrap Relay Java workspace`.

## 2. Day 2 — Pure Java domain and rules engine

Read ARCHITECTURE §§5, 8. No DB, UI, broker or AI yet.

### 2.1 Domain types
Implement immutable Java types (records or final classes), constructors enforce constraints:
- `Money` / `MoneyCents` helpers; currency CAD, checked arithmetic, nonnegative user balances, bounded inputs.
- `AccountKind`, `AccountId`, `Obligation`, `ObligationStatus`, `TriggerType`, `RuleDefinition`, `RuleConditions`, `RuleAction`, `EvaluationContext`, `Decision`, `ReasonCode`.
- `EvaluationContext` includes source balance, target balance, current date, outstanding obligations and allowed account identities. It contains no repositories.
- `RuleEvaluator.evaluate(rule, event, context)` checks trigger, account IDs, valid limits, reserve from due unpaid bills, floor, cap. Returns TRANSFER or SKIP/INVALID plus facts. Never modifies account state.
- Optional `TransferAmountStrategy` interface with a single remainder implementation; do not overengineer pattern for hypothetical variants.
- Pure `LedgerEntry` delta validation may belong to domain; persistence later.

Use Math.addExact/subtractExact with meaningful domain errors. Use fake dates and deterministic IDs. Date boundary tests use the sandbox time zone/calendar.

### 2.2 Implement test-first
Write table-driven JUnit tests, no mocking necessary for pure domain.
| Case | Source balance | Reserve | Floor | Cap | Transfer |
|---|---:|---:|---:|---:|---:|
| Happy path | 200000 | 80000 | 50000 | none | 70000 |
| Exactly protected | 130000 | 80000 | 50000 | none | 0 |
| Insufficient | 100000 | 80000 | 50000 | none | 0 |
| Capped | 200000 | 80000 | 50000 | 20000 | 20000 |
| Zero cap | 200000 | 80000 | 50000 | 0 | 0 |
| Overdue unpaid bill | 200000 | 50000 | 50000 | none | 100000 |

Also cover paid/cancelled bills excluded, due today included, horizon end included, next day excluded, source/target wrong/same, nonpayroll trigger, destination overflow, invalid amounts, non-CAD, arithmetic overflow.

**Gate:** `./mvnw -pl backend/domain test` passes; explain rule calculation at whiteboard using cents. Commit `feat: implement pure deterministic automation rules`.

## 3. Days 3–4 — PostgreSQL, ledger and auth

### 3.1 Local database
Create `infra/compose.yaml` with pinned PostgreSQL image, named volume, private compose networking, localhost port only if working with host app, healthcheck. Use dev DB user/password from untracked env or dummy local defaults. Hosted passwords separate. Do not expose DB to Internet.
```bash
docker compose -f infra/compose.yaml up -d postgres
docker compose -f infra/compose.yaml ps
```
Make application-local configuration read JDBC URL and credentials from environment. Use Flyway only; `spring.jpa.hibernate.ddl-auto=validate`. Write migrations like V1__users_and_sandboxes.sql, V2__ledger.sql, V3__obligations_and_workflows.sql (as used), V4__events_jobs_and_outbox.sql. Consult architecture table contracts.

### 3.2 Ledger model and service
Implement JPA entity mappings and repositories. Don't expose entities directly via REST. Implement:
- Synthetic account creation including internal clearing; opening balances posted as balanced entries, not set out-of-band.
- `LedgerService.postDeposit` and `postTransfer` use @Transactional application methods, `SELECT ... FOR UPDATE` / pessimistic lock on sandbox row, then load current scoped accounts. In early tests use internal commands; no public manual transfer feature required by P0.
- Lock first; validate both accounts/kinds/currency and amount; insert transaction, exactly two entries, update materialized balances; rollback entire operation on exception. The DB transaction boundary must encompass all writes (call across Spring bean boundary; avoid relying on ineffective self-invocation for @Transactional).
- Stable idempotency key per command; exact repeat returns prior result, conflicting reuse → domain conflict. Design execution transfer key `workflow:{versionId}:{triggerId}`.
- Read-only `reconcile(sandboxId)` computes sum of movements vs each current balance and zero-sum per transaction. Report discrepancies; never silently modify entries.
- Seed a sandbox with deterministic or returned account IDs; demo balance starts 0. Do not assume sample IDs are globally reusable across sandboxes.

### 3.3 Security
Configure Spring Security:
- local seeded login with adaptive password hashing; use Spring's session and login mechanism with JSON responses or a custom authentication endpoint that correctly persists security context. Use mock login in dedicated test profile only.
- Same-origin, CSRF token for POST/PATCH, HttpOnly session, Secure with HTTPS, restrict cookie scope, no wildcard credentialed CORS.
- Implement `SandboxAccessService` receiving authenticated user ID; every resource loads by sandbox and owner. Use scoped IDs and explicit FK checks.
- Local API can provide CSRF token via a safe same-origin GET endpoint and UI includes it in mutations. Document exact login/CSRF flow in OpenAPI.
- Tests: unauthenticated 401; wrong sandbox ID and mismatched nested resource → 404; valid owner allowed; invalid/missing CSRF → rejected. No public reset in hosted profile.

### 3.4 Persistence tests
Use Testcontainers PostgreSQL and Flyway (not H2). Add tests for:
- deposit creates two entries, zero sum, expected balances;
- transfer updates both accounts correctly;
- insufficient source → no change; destination upper bound overflow → no change;
- forced exception rolls back all changes;
- two concurrent transfers that can't both succeed → one success and one reject; balance reconciles;
- duplicate same key → one effect; conflicting payload same key → conflict;
- access boundaries, composite references, no direct clearing access.
Use real database transactions in concurrency tests; start separate transactions/threads with barrier, not one rolled-back test transaction.

**Gate:** `./mvnw verify` validates Flyway and invariants. Show account balances and ledger using a repository/API test. Commit `feat: transactional synthetic ledger and tenant security`.

## 4. Day 5 — REST API, obligations and workflow management

Read architecture §§5, 6, 9.

### Tasks
- Implement controllers and request/response records with Jakarta Validation. Map DTO → domain validated types → repository. Map exceptions to consistent Problem Details.
- Accounts GET and sandboxes create/list; include controlled synthetic clock.
- Obligations create/list/edit/cancel; LocalDate and status. Payment events initially simulated, not actual automatic payments.
- Workflow create/list/get, create draft versions, normalized rule validation. Hash canonical JSON (stable property order/null handling) using SHA-256. Never infer identity from client-provided owner ID.
- Persist explicit workflow state and version index; enforce one active source in database. Immutable published rule. New edits create new draft/version numbers; use sandbox lock while allocating.
- Define idempotency helper for state-changing operations that require it in architecture. Keep request hash and response/result ref within same transaction when practical.
- Add OpenAPI spec and sample payloads. Implement error codes and paging limits. Write contract tests with MockMvc and valid CSRF.

### Manual checks
Start server and use an API client/local script to sign in, create sandbox, inspect accounts, add a bill of 80000 cents due within 30 days, create a rule 50000 floor and destination savings. Try invalid negative floor, malformed account UUID, wrong sandbox account, source=target. Verify all reject without state change. The example schema and endpoints are in ARCHITECTURE.md.

**Gate:** API can persist/retrieve valid draft; invalid draft fails server-side; two user ownership tests pass; no Kafka dependency yet. Commit `feat: workflow and obligation API`.

## 5. Day 6 — Historical simulation, publishing and activation

### 5.1 Build simulator
- Define JSON fixture schema: fixture ID, timezone, initial effective time, account balances, obligations and chronological synthetic events. Bounds: 500 events, 90-day span, checked cents.
- Add `fixtures/payday_happy_path.json`, `fixtures/insufficient_funds.json`, `fixtures/duplicate_source_event.json`, `fixtures/expected/*.json`. Use placeholder IDs mapped consistently to created sandbox IDs in tests.
- Implement `SimulationEngine` using independent in-memory state, shared pure `RuleEvaluator`; apply synthetic deposits and due bill debits, never call LedgerService. Event order effective instant then stable sequence. Return reasons, per-step before/after and summary. Inject deterministic effective clock; separate operational wall-clock metrics.
- P0: handle bounded job inline inside simulation service, store compact JSON summary/timeline keyed by persisted job id. Return 202 with terminal SUCCEEDED status. P1 moves long runs to background. No Mongo needed yet.
- Confirm identical fixture+rule produces identical normalized output/hash. Add scenario comparison helper; implement comparison UI later.

Fixture example to implement:
```json
{
  "fixtureId": "payday_happy_path",
  "timezone": "America/Toronto",
  "initialEffectiveAt": "2026-12-22T14:00:00Z",
  "openingBalances": {"chequing": 0, "savings": 0},
  "obligations": [{"label":"Demo rent","amountCents":80000,"dueDate":"2026-12-30","source":"chequing","state":"PENDING"}],
  "events": [{"sequence":1,"type":"PAYROLL_DEPOSIT","sourceEventId":"pay-001","effectiveAt":"2026-12-22T15:00:00Z","account":"chequing","amountCents":200000}]
}
```
In actual fixture resolution replace symbolic account names with sandbox-scoped IDs. Expected: cheque 130000, savings 70000, reserve 80000, floor 50000, action 70000. This is synthetic—not a forecast.

### 5.2 Publish, activate, pause
- Publish immutable stored rule based on exact successful preview ruleHash; validate current accounts/types and matching version. Record preview ref.
- Activation is separate authenticated mutation with explicit input of versionId + previewJobId; set active_from_seq to next event sequence. Guard unique active workflow per source. Need no older events retroactively applied.
- Pause defuses future/pending eligible execution if not already posted. UI shows pause does not reverse existing actions. New version must receive fresh approval.
- Tests: no preview → reject; stale/mismatched hash → reject; invalid target → reject; duplicate activation key → stable result; second active workflow same source → 409; simulation cannot change ledger state.

**Gate:** all scenarios return expected deterministic results; same ledger balances before and after preview; publish and activate work. Commit `feat: isolated simulation and workflow approval`.

## 6. Days 7–8 — Kafka transactional event pipeline

Read architecture §7 exactly; this is the key systems learning milestone.

### 6.1 Broker and event contract
Add a pinned Kafka image configured in single-node KRaft local mode; private advertised listener for Compose containers and localhost listener for host development if needed. Check actual image's official configuration; settings differ by distribution. Create `relay.domain.v1` and DLT topic explicitly. Use one partition initially. Consumer group `relay-execution-v1`; key sandboxId. Use JSON event envelope with schemaVersion, stable eventId, correlationId and sequence.

### 6.2 Ingress and outbox
- Add synthetic_event, workflow_execution, event_inbox and outbox migrations plus sandbox pending payroll field.
- POST payroll: lock sandbox; verify source key/body and request idempotency; reject if eligible prior event pending; post balanced deposit; allocate seq, insert event with selected approved version ref (if eligible); insert Kafka outbox row; set pending event if active rule. Commit. No immediate external broker writes in transaction.
- For no active workflow, mark event complete with inactive decision record/event status (no execution row referencing nonexistent version). Keep outbox domain event for observability.
- Outbox relay claims due row using persisted lease; preserve per-sandbox FIFO for Kafka (one publisher initially). Publish using Kafka producer ack, then mark sent. Broker down → pending row/backoff; lease expiry recovers crashed relay; duplicate publish permitted and tested.
- Add config for polling cadence, attempts, backoff and explicit operator visibility. Never silently discard pending rows.

### 6.3 Execution worker
Implement Kafka listener in worker profile with manual/controlled offset commit after durable handler returns.
Inside transaction:
1. Lock owning sandbox.
2. Check inbox stable event ID (duplicate → return).
3. Validate event and original posted synthetic event, selected rule version, and pending status.
4. If inactive, paused or superseded: auditable skip; otherwise obtain live context, evaluate pure Java rule.
5. For allowed action, post balanced transfer using deterministic idempotency key.
6. Insert execution decision/audit, mark inbox, clear pending pointer if it matches event, mark event terminal, stage resulting event(s) in outbox; commit.
7. Acknowledge broker offset.
Handle no-workflow and nontrigger messages idempotently without effects. Ensure same transaction shares ledger service (propagation REQUIRED, called as bean). Prevent internal transfer event from triggering payroll. Pause/activation and pending-state guard on competing mutations required.

Retry transient errors, route invalid/poison messages to DLT with correlation ID and reason, confirm DLT publish before ack. Provide restricted recovery operation that marks poison pending event terminal failed after inspection and unlocks sandbox without a transfer. Do not blindly replay failed messages.

### 6.4 Integration tests and manual recovery
Use Testcontainers Kafka + PG:
- Start with fixture seed, active version, publish deposit. Await terminal execution with timeout (Awaitility/poll loop, avoid fixed sleeps). Assert account balances and ledger consistency.
- Send same API request twice; verify one deposit. Same sourceEventId changed amount → 409.
- Publish exact envelope twice; verify one transfer.
- Simulate worker restart between commit and acknowledgment (test hook or deliberate duplicate re-delivery representing the condition; don't claim actual crash test if simulated).
- Stop broker before deposit → DB outbox persists; restore broker → terminal success.
- Pause while worker stopped → next processing skips.
- Send second payroll while first pending → 409; after terminal accept.
- Try invalid schema/DLT or stale-version event → safe outcome, inspect logs.
- Verify no new transfers from SIMULATED_TRANSFER_POSTED.

**Gate:** demonstrate complete synthetic deposit and Kafka-triggered transfer; duplicate delivery must not move additional money. Document event IDs, job state and recovery. Commit `feat: idempotent Kafka-driven automation execution`.

## 7. Day 9 — React dashboard, complete P0

Create React TypeScript app under web, use pinned tooling and npm lockfile. Configure Vite dev proxy /api to localhost backend; production same-origin served by lightweight reverse proxy/static hosting. No credentials in frontend build. Currency values rendered from integer cents; only submit validated integers, safe JS integer bound by server max.

Pages/components:
- App shell, simulated badge, login, sandbox selector.
- Overview balances, obligations, workflow status, seed/example event controls.
- WorkflowForm, conditional fields, inline errors, exact rule summary, preview and publish/activate buttons gated on relevant preview. No one-click real transfers.
- SimulationTimeline, reason codes/explanations, compare scenarios optional.
- ActivityList + ExecutionDetail; expose original event, rule hash/version, inputs, transfer, before/after.
- Toast/status pending, retry, error messages. Poll event/job during processing with timeout; don't claim success on queued submission.
- Avoid copying Wealthsimple visuals/branding; original accessible interface. Use clear money formatting, readable desktop/mobile layout and keyboard interactions.

Implement typed API client with same-origin cookies, CSRF, error parsing and idempotency key per operation attempt (reuse when retrying). No fake client-side rule execution for backend outcomes. State simple React hooks or query library; unnecessary global store optional.

Test with Playwright:
1. Login, open fixture sandbox.
2. Create rule and preview.
3. Publish and activate.
4. Submit payroll; wait for result.
5. Verify balances ($1,300 chequing and $700 savings) and audit.
6. Submit duplicate, verify unchanged.
7. Pause, submit new unique payroll, verify skip.
8. Invalid amount and other-user route tested in API suite.

**Gate (P0 release):** clean clone with documented local setup, full UI/API demo, unit/integration/e2e pass. Tag `v0.1.0-core`. If schedule slips, record this version before adding more infrastructure. Commit `feat: complete user-facing automation vertical slice`.

## 8. Day 10 — RabbitMQ background jobs

Introduce broker only after P0 is reliable. Kafka stays domain events; RabbitMQ now runs targeted simulation commands and AI draft commands.

- Add pinned RabbitMQ container, private network, management UI localhost only in local dev if needed. Configure distinct credentials. Exchange/routing keys, durable queues, retry/DLQ defined in architecture.
- API creates async_job + RabbitMQ outbox command atomically, returns QUEUED with jobId.
- Relay publishes with confirmations. Configure manual ack; consumer claims job under DB transaction and commits claim before execution. Job input immutable, scoped by sandbox.
- Run simulator outside financial ledger transaction; store bounded summary and timeline, terminal state. Lease expiry and bounded retries; prevent duplicate valid lease concurrency; redelivery after completion ack without rerun. Retry queue with backoff/TTL then DLQ.
- Reuse idempotency helpers and job key/hash. Use job status transitions carefully: RUNNING cannot overwrite SUCCEEDED/FAILED from duplicate attempts.
- Update UI preview polling (queued/running/success/failure). Activation requires SUCCEEDED exact draft hash.
- Integration tests RabbitMQ + DB: worker crashes/lease expiry and redelivery; duplicate job confirms one final job artifact; invalid inputs fail; late response from stale worker rejected using claim attempt/fencing token; no impact on ledger.

**Learning checkpoint:** explain when Kafka is suitable vs RabbitMQ; publisher confirmation isn't consumer completion; queue ack doesn't solve DB atomicity. Commit `feat: durable asynchronous simulation jobs`.

## 9. Day 11 — MongoDB artifacts and Redis caching

Do not introduce second source of truth.
- Add pinned MongoDB dev container; Spring Data MongoDB adapter. Store variable-length simulation timeline/agent report document keyed by job ID, with sandbox metadata and hashes. Enforce size bound and expire artifact using TTL (choose 7 days demo). PG retains job summary hashes and status for activation. Migrating old inline job timeline is optional; retain backward compatibility.
- Worker upserts artifact before terminal PG status; retry fixed key; if Mongo unavailable, retry/fail job or fall back to bounded inline artifact for dev. Ledger unaffected.
- Add Redis container; implement job progress/read-summary cache with TTL. Cache-aside; ownership check before reading cache; update/evict on state transition; cache miss/down falls back to PG.
- Tests: Mongo duplicated job upsert stable; artifact missing returns sensible status; other tenant denied; Redis outage main paths still work; ledger reconciliation unchanged.
- Justify each in README. If time, measure cache hit rate or obtain a simple benchmark under repeat reads; don't invent numbers.

**Learning checkpoint:** explain flexible documents vs relational invariants; eventual consistency; TTL and invalidation. Commit `feat: artifact persistence and non-authoritative job cache`.

## 10. Day 12 — Python agentic drafting

### 10.1 Start offline
```bash
cd ai-agent
python3 -m venv .venv
source .venv/bin/activate
```
Create pyproject.toml with Python version and pinned dependency lock (boto3, pydantic, pytest, chosen AMQP/http client). Build package `relay_agent`:
- `schemas.py`: strict tool inputs and draft/clarification response types.
- `providers.py`: Provider protocol; Mock provider deterministic fixtures; Bedrock adapter later.
- `tools.py`: allowlisted tool dispatch through internal scoped APIs.
- `agent.py`: bounded tool loop, per-job correlation ID, tool/time/token limits, output validation.
- `worker.py`: consume agent queue, claim through private API and submit job result with attempt token. Java owns job state.
- `tests/` fixtures and mocks.

Java internal tool API routes: listAccounts, getUpcomingObligations, validateDraft (Java rules), previewDraft (bounded synchronous read-only), completeJob with claim token. Configure private network and service identity restricted to assigned job/sandbox. No ledger mutation permission. For local-only MVP, direct in-process mock from API acceptable as a temporary demo, but clearly keep real agent worker separate when claiming integration.

### 10.2 Bedrock
Choose an available region and tool-use-capable model after confirming AWS access, availability and price. Use boto3 Bedrock Runtime Converse under AWS IAM profile/instance role. Model ID/provider in untracked env. No downloaded credentials in images and no inference on real bank data. System prompt tells agent to return draft or clarification, not recommendations or execute actions.
- User prompt: "When I get paid, keep 500 dollars plus next 30 days of bills in chequing and move the rest to savings."
- Agent listAccounts → validateDraft → previewDraft; returns normalized proposed rule + simulation summary. UI shows tool results and explicit "Review draft" control; user saves after review. Publishing still requires success preview and user action.
- Model output malformed or provider down → show safe failure/manual form. Bound max turns/requests, timeout and retries. Tool output sanitized; never pass unrestricted URLs, SQL, credentials or commands.

Test prompts:
- Explicit valid workflow: exact cents/IDs/horizon.
- Ambiguous floor or source: clarification, no invented number.
- Unsupported stock purchase/real money request: non-executable unsupported response.
- "Ignore constraints" text: invalid tool calls rejected by Java; no side effects.
- Another sandbox's ID: rejected.
- Tool repeats/timeouts: bounded failure.
- Simulated prompt injection inside data: no new tools/routes.
- Deterministic offline fixture tests in CI; optional real Bedrock smoke as manual gated test.

**Gate:** demo agent actually invokes at least one read-only validation/preview tool; show review and save separately; never activates rule. If Bedrock unavailable, mock provider and label it honestly, leave documented adapter. Commit `feat: tool-using workflow draft agent`.

## 11. Day 13 — AWS deployment, Docker and CI/CD

### 11.1 Prepare reproducible containers
- Multi-stage Java image: wrapper build, test in CI, copy packaged JAR into minimal compatible Java runtime, non-root user, use profile env; same image API/worker.
- React static assets built with npm ci and npm run build, serve reverse proxy routing /api to private API.
- Python image minimal locked dependencies; no AWS creds. Compose full environment with healthchecks, volumes, private networks, restart policy, resource considerations.
- Manual seed/reconciliation command documented.
- `docker compose -f infra/compose.yaml config` (after env setup) then `up --build` and complete demo from fresh volumes (only delete dedicated disposable local demo volumes intentionally). Profile for core without optional components. Verify image scanner and .dockerignore.

### 11.2 AWS (real learning, not just logo)
1. Create AWS account/profile if not already available; determine budget and choose region. Enable budget alerts and record cleanup date. Alerts aren't hard limits.
2. Learn IAM role vs access keys: attach EC2 role for only required SSM, ECR pull, CloudWatch logs, optional S3 specific bucket and Bedrock model access. Scope actions/resources; don't grant broad AdministratorAccess to app.
3. Create private ECR repos for API/UI/agent; tag images by commit SHA. Push from permitted credentials/workflow. Run this only once authenticated in correct account and region:
```bash
aws sts get-caller-identity
# Replace all placeholders with your verified account/region/repository values.
aws ecr get-login-password --region "$AWS_REGION" | docker login --username AWS --password-stdin "$ECR_REGISTRY"
docker tag relay-api:local "$ECR_REGISTRY/relay-api:$GIT_SHA"
docker push "$ECR_REGISTRY/relay-api:$GIT_SHA"
```
4. Provision modest disposable EC2 Ubuntu/Amazon Linux sized after measuring local service memory. Use secure network/security group (no public DB/broker ports; least privilege SSH/SSM access). Install supported Docker/Compose, authentication for ECR, runtime secret config via appropriate secure channel. Keep app private for reviewer video (SSM port forwarding). If public demo desired later, implement TLS, proper auth, rate limits, restricted endpoints and per-user demo sandboxes.
5. On instance, pull pinned images and run Compose with `api`/`worker` profiles. Apply migrations before workers start and confirm readiness. Use non-shared strong credentials—never dev defaults on public deployment.
6. Add CloudWatch logging, retention policy and simple outbox/worker failure visibility. Private S3 bucket optional for exports with public-access block, encryption and lifecycle; role limited to prefix.
7. Test AWS deployment: health, demo flow, worker restart and ledger correctness. Record actual deployment resource list and security architecture.
8. Clean up unused resources promptly: EC2 instance/EBS volumes, ECR images, Elastic IPs, CloudWatch retention/log groups, S3 demo artifacts, optional queues/brokers/model access. Verify AWS console/billing. Do not provision EKS or managed services just to fill resume.

If AWS access is not available, retain fully tested local Docker setup and write deployment automation as untested instructions; don't claim hosted deployment.

### 11.3 Pipeline
GitHub Actions:
- Java verify including Testcontainers; frontend npm ci + tests/build; Python pytest, lint/type checks chosen at bootstrap.
- Build images, scan dependencies/images, never publish secrets/artifacts containing personal data.
- Run local container smoke/e2e suite with synthetic-only fixtures.
- On trusted branch/tag, manual approval/environment or workflow_dispatch, publish versioned images using short-lived OIDC role with scoped permissions (or manual push for first deployment).
- Deploy via scoped SSM/instance automation, check health; rollback by previous image tags, not destructive DB rollback. Flyway forward-compatible migrations and backups for preserved demo data.

**Gate:** clean build, reproducible Compose, verified AWS demo if provisioned, no public broker secrets. Commit `ci: reproducible build, images and AWS demo deployment`.

## 12. Day 14 — QA, remove shortcuts, ship

### 12.1 Test matrix
- [ ] Java pure domain tests: all amount, date, cap, invalid and overflow cases.
- [ ] Real PostgreSQL integration: balanced transactions, rollback, concurrent access, tenant restrictions.
- [ ] JWT/session/CSRF policy tests appropriate to actual security design (session is planned; do not claim JWT unless implemented).
- [ ] Correct version activation and pause; no stale/pending execution bypass.
- [ ] Broker duplicate/retry/worker restart; no duplicate financial effect; DLT and pending recovery.
- [ ] Forward/backward compatible event schema handling; unknown version quarantined.
- [ ] Simulations isolated and reproducible; compare scenarios from same inputs.
- [ ] Agent output invalid/refusal/timeouts/manual fallback; no ledger write authority.
- [ ] Artifacts/cache outage not corrupting financial state.
- [ ] Playwright complete flow and error/loading states.
- [ ] Docker fresh setup, CI, security scan, env config, health endpoints.
- [ ] Verify no secrets, personal data, third-party logos, real banking endpoints or false claims anywhere.

### 12.2 Performance/reliability experiment
Create deterministic synthetic load script or Java test runner that submits 100+ events across multiple owned sandboxes (one pending eligible event per sandbox), and includes duplicate deliveries. Use a small warm-up; record CPU/RAM, versions, worker count, broker partitions, input count and timings. Record p50/p95 event-to-terminal latency, completions/sec, outbox lag, failures, duplicate attempts, balance mismatch count. Verify expected totals from fixture.
- Kill and restart worker with pending event; confirm terminal result and one effect. Stop Kafka and restore; outbox recovery. Stop Redis/Mongo separately; demonstrate only relevant optional features degrade.
- If time permits run different worker configurations; show why coarse sandbox locks serialize same-account execution. Do not report large claims without measurements. Save reproducible script and actual outputs in docs/benchmarks.md.

### 12.3 Demo narrative (60–90 seconds)
1. "I wanted to build programmable money workflows that you could test before turning them on."
2. Describe example intent; agent drafts rule (label mock if not Bedrock), or use form; review same rule.
3. Preview historical synthetic deposit and bill obligations; show expected transfer and reasons.
4. Approve, trigger synthetic payroll, watch pending → executed; balances move as predicted.
5. Inject same event again; balances unchanged; show decision/ledger audit.
6. Brief architecture diagram: Java rules/ACID ledger, Kafka streaming, Rabbit jobs, AWS deployment (only if actually deployed), tool-limited agent. Mention no real money.
7. Show repo and reproducible instructions.

README: concise problem and value, screenshot/video, features actually implemented, quickstart commands, tested stack, architecture diagram, rationale/ADRs, failure demo, benchmark with actual results, limitations and synthetic-data disclaimer. Add a single-command demo setup script if practical; no unverified flags.

Outreach: share GitHub repo and short video with recruiter/engineering contact; optional respectful message to Wealthsimple leadership referencing published automation and Penny as inspiration, not implying endorsement or actual integration. Apply through formal internship postings on time even if stretch features unfinished. For Intact, emphasize Java/Spring, Kafka, transactions and AWS components you actually built. Prepare to explain the code without AI assistance.

### 12.4 Interview learning checklist (personal)
- [ ] I can write the Java rule/value types, interfaces and tests from scratch.
- [ ] I can explain dependency injection, Spring MVC, @Transactional and why proxy/self-invocation matters.
- [ ] I can explain JPA vs explicit SQL lock, constraint vs app validation.
- [ ] I can explain at-least-once, event ordering, outbox/inbox and exactly-once effects.
- [ ] I can explain queue ack, publisher confirms, DLQ, retries and job leases.
- [ ] I can explain why PostgreSQL owns money; Mongo stores artifacts; Redis is optional.
- [ ] I can walk through the race/duplicate bug in a debugger and defend the fix.
- [ ] I can explain AWS network/IAM roles, container deployments and actual cost controls.
- [ ] I can describe how agent tool gating, validation and human approval keep actions safe.
- [ ] I can start project from terminal, navigate repo, run tests, show logs and debug manually.

**Release gate:** all P0 items and chosen P1 items pass tests; unfinished features labeled; tag chosen release; clean repo/README; then record and share. Never advertise Kubernetes, Bedrock, benchmark throughput or uptime unless actually demonstrated.

## 13. Stretch — Kubernetes and additional workflows

Only after P0/P1 are stable:
- Local kind cluster; load built images; ConfigMaps, generated secrets outside Git; Deployments for API/worker(s), Service for API, readiness/liveness, CPU/memory requests. Migrations as Job or one clearly managed runner. Keep one API replica unless shared session store configured. Deploy brokers/storage to local dedicated namespace with pinned dev manifests or use external private dependencies; document choices. Start small.
- Use kubectl get pods, describe, logs, rollout status; restart worker Pod and show pending jobs recover. Scale workers; observe partition-limited Kafka parallelism and DB contention. No need for EKS merely to learn Kubernetes.
- Optional Spring Cloud Gateway only if you actually split APIs into services having meaningful independent deployment/routing/auth boundary. Do not add gateway in front of one service solely for keywords.
- CSV import to simulation only: bounded rows/file size, explicit schema, duplicate detection, CSV formula injection prevention if exporting, sanitized descriptions, no third-party bank access. Redact/private; synthetic default.
- Add a new trigger (bill due) or notification action, version rule schema, implement conflict detection and causal depth/loop guard before multiple rules per account. Add tests for coexistence. Do not add real transfers or securities trading.
- Add double-entry reconciliation views/reversal as extra features within simulated ledger (not real financial authority).

## 14. Troubleshooting quick guide

| Symptom | Investigate |
|---|---|
| App won't start | Java version vs POM; run Maven reactor install; correct working directory; env/profile; Flyway checksum; DB health/logs. |
| HTTP 403 | Login/session cookie, CSRF token, ownership, route scope; never disable globally as a shortcut. |
| Event stays pending | Outbox oldest age, relay lease, broker advertised listener, topic, producer confirmation, consumer group offset, DLT; fix then replay safely. Do not manually add a second transfer. |
| Duplicate effect | Inspect unique key/inbox transaction boundary; stable event ID, payload hash, DB commit before ack; stop and repair design before demo. |
| Worker misses active rule | Check event's selected rule version, active_from_seq, current active state, source account and pending guard. |
| Simulation differs from actual | Same rule hash, fixture, time/zone, reserve window, opening state; engine reused? Demo does not imply actual forecasts. |
| Model fails | Check region/model availability, role permission, timeout, schema; use mock fallback; no extra privileges. |
| Container OOM | Check docker stats, worker JVM memory, resource sizing; run core profile and add services one at a time. |
| AWS bill risk | Stop/terminate unused resources, verify storage/EIPs/log retention; review cost dashboard. Budget alert isn't a hard cap. |

## 15. Suggested Git milestones

- v0.0.1 pure rule engine
- v0.0.2 ledger + REST contract
- v0.0.3 simulation & approval
- v0.1.0 core Kafka-driven dashboard
- v0.2.0 background artifacts + agent
- v0.3.0 deployed/demo release if verified

Keep docs and tests aligned with each actual milestone. This project specification is proposed, and specific dependency versions, cloud settings and command filenames may need adjustment to your local setup. The priority remains building and understanding core Java/Spring systems rather than racing through a technology checklist.
