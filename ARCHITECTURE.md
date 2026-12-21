# Relay — architecture and product specification

**Status:** Proposed build specification (v0.1)  
**Product name:** Relay (chosen project name; check name availability before publishing)  
**Author/owner:** Rohan Gottipati  
**Companion:** [IMPLEMENTATION.md](./IMPLEMENTATION.md)  
**Target:** A working, independent developer portfolio project over winter break, then an extensible open-source product.

## 1. Product thesis

Relay is a programmable personal-finance automation sandbox. Users describe a workflow in natural language or construct it visually, preview how it behaves against simulated account activity, and activate it in a synthetic banking environment. An event (such as a paycheque) triggers a deterministic rule engine that checks constraints and records allowed simulated actions. The user can inspect every decision, pause an automation, and replay alternative scenarios.

**Elevator pitch:** "Build and test conditional money workflows before activating them."

The inspiration is event-driven financial automation, not an unofficial clone of Wealthsimple. Wealthsimple already offers pay automation and recurring transfers, and announced Penny, an AI financial assistant designed around client approval. This project explores the related, narrower technical problem of programmable rules, backtesting and explainable execution. Do not claim that Wealthsimple lacks this capability, uses this specific architecture or sponsors the project. The UI should be original and independently branded.

### Goals
- Create a product that has understandable user value beyond a resume.
- Learn Java, Spring Boot, Spring MVC, Maven, security, transaction management, dependency injection, validation, OOP, design patterns, Kafka, cloud infrastructure and automated testing through real implementation.
- Demonstrate safe, event-driven systems relevant to Intact SWE, Wealthsimple engineering and agentic AI roles.
- Provide a compelling 60–90 second demo, reproducible locally without paid services.

### Non-goals / hard boundaries
- No real bank connections, real transfers, stock orders, crypto trading, payment integrations, or actual financial advice.
- No access to Wealthsimple, Intact, proprietary customer data, bank credentials or other confidential systems; no scraping authenticated sites.
- No tax calculations, investment recommendations, actuarial pricing, predictive advice or fully regulated accounting claims.
- No production-grade banking, compliance, security or uptime assertions.
- No LLM arithmetic, external tool execution or direct write access to the ledger.
- No obligation to use every technology in the first release. Prioritize correctness over infrastructure complexity.

## 2. Users, scope and acceptance criteria

### Personas
- Primary: a prospective user who wants to coordinate recurring deposits, spending commitments and savings transfers using explicit rules.
- Secondary: a developer evaluating the engine, code and API for event processing, transaction correctness and testability.

### Release scope

| ID | Priority | Capability | Acceptance criteria |
|---|---|---|---|
| F01 | P0 | Synthetic sandbox | Demo account plus chequing/savings ledger; reset and seed locally; no real financial data. |
| F02 | P0 | Scheduled obligations | Create, update and cancel a bill; represent currency, amount, due date and status. |
| F03 | P0 | Workflow builder | Select source, target, trigger, protected balance, bill horizon, amount strategy and optional maximum. Reject invalid rules. |
| F04 | P0 | Simulator | Run a version of a rule against chronological synthetic deposit and bill events in an isolated in-memory ledger; display before/after balances and decision reasons; write no live ledger entries. |
| F05 | P0 | Activation and controls | Draft, preview, publish immutable rule version, activate or pause; exactly one active workflow per source account initially. |
| F06 | P0 | Event-driven execution | A posted simulated payroll event triggers rule evaluation through Kafka; at-least-once delivery cannot create duplicate transfers. |
| F07 | P0 | Audit and history | Show trigger, workflow version, decision inputs, reason code, action, timestamps and linked ledger transaction. |
| F08 | P0 | Safety | Cross-tenant access rejected, permitted account selection only, no overdraft on customer accounts, integer cents, explicit approval before activation. |
| F09 | P1 | Agentic workflow drafting | Natural language → schema-validated draft; agent can request a read-only simulation; user reviews and explicitly saves/activates. |
| F10 | P1 | Async simulations and explanations | RabbitMQ-dispatched jobs; retained status, retry, deduplication, failure queue, inspectable results. |
| F11 | P1 | Deployment and reproducibility | Docker Compose, CI, documented AWS deployment, logs/metrics and a seeded demonstration. |
| F12 | P1 | Compare scenarios | Run two workflow versions on one identical event batch and compare outcomes. |
| F13 | P2 | CSV imports | Explicit opt-in; parse synthetic or user-provided transaction exports into *simulation only*; never interpret imported history as a new live event. |
| F14 | P2 | Broader triggers and actions | Additional bill events, notifications, scheduled actions; loop safeguards and conflict handling before enabling multiple active workflows. |
| F15 | P2 | Kubernetes and scale | Local kind deployment, workers scale independently; EKS only if time and budget allow. |

P0 is the first usable vertical slice. P1 is the intended portfolio release. P2 is stretch. The core remains valuable if AI/cloud extras take longer.

### Definition of done for P0
1. Fresh local setup and demo seed documented; UI/API reachable.
2. Create an automation; preview it; activate it deliberately.
3. Deposit 200,000 CAD cents into a zero-balance chequing account with 80,000 cents of upcoming obligations and a 50,000-cent floor.
4. Engine transfers 70,000 cents to savings; chequing retains 130,000 cents (including the projected bill reserve).
5. Duplicate delivery of that same event produces no second transfer.
6. A deposit that cannot cover protected funds produces a zero transfer and an auditable skip.
7. Unit, persistence, integration and end-to-end tests pass.
8. No real tokens, customer data or money integrations in code or demo.

## 3. Functional semantics and UX

### Example rule

> When a payroll deposit posts to my simulated chequing account, preserve enough for unpaid bills due in the next 30 calendar days and a CAD 500 cash floor. Move the remaining eligible amount to my savings account, unless the amount is zero.

These amounts are example user settings, not financial recommendations.

### User journey
1. Sign in to the synthetic sandbox; open an account dashboard.
2. Populate a fake bill schedule and review account balances.
3. Open Workflows → New. Use a form or ask an agent to draft parameters.
4. Review the rule: event, account, obligations horizon, floor, destination, amount mode, cap.
5. Preview with a synthetic dataset and opening balances. Inspect the timeline and projected decision inputs.
6. Save a draft and publish a version. Review preview; explicitly activate that version.
7. Use the simulation controls to inject a **new synthetic deposit** into the sandbox.
8. Observe execution status; inspect the audit panel and ledger entries.
9. Inject the same source event twice to show idempotency.
10. Pause the rule; demonstrate that subsequent events do not execute transfers.

### Original dashboard screens
- **Overview:** balances, next obligations, active workflow, recent synthetic events.
- **Workflows:** editable forms, draft versions, validation errors, active/paused state, rule description.
- **Simulation:** event timeline, starting state, before/after balances, alternatives and reasons.
- **Activity:** filter by event type, decision outcome, date, version; detailed ledger and trace.
- **Settings:** reset demo (development/demo only), privacy/data deletion, disclosure.

Use a persistent banner: "Simulation only — no real financial transactions." Design chart data as hypothetical. Indicate pending jobs correctly. Clear empty/error/loading states. Never label a rule "safe" or "guaranteed"; show what checks actually passed.

## 4. Architecture strategy

Start as a **modular Spring Boot application**, not six independent services. Separate modules by business responsibility with tested boundaries. Use a worker process from the same Maven project for event consumers/jobs. This avoids unnecessary cross-service network failures and allows the two processes to scale independently later. Introduce a Python AI worker only after the Java workflow engine is correct.

```mermaid
flowchart TB
    U[React / TypeScript UI] -->|HTTPS same-origin REST| API[Spring Boot API]
    API --> PG[(PostgreSQL authoritative store)]
    API -->|persist job and outbox| PG
    PG --> O[Outbox relay]
    O -->|domain events| K[Kafka]
    K --> E[Spring Boot execution worker]
    E -->|transaction + lock| PG
    O -->|simulation and AI commands| R[RabbitMQ]
    R --> S[Java simulation worker]
    S --> PG
    S --> M[(MongoDB non-authoritative artifacts)]
    E --> C[(Redis optional cache)]
    S --> C
    R --> A[Python agent worker]
    A -->|read-only tools| API
    A --> B[AWS Bedrock]
    A -->|validated draft job result| API
    S -. optional exports .-> S3[(S3 private bucket)]
    API --> U
```

- The API never publishes an event before the database transaction that created it commits.
- PostgreSQL owns financial state, workflow definitions, job state, execution outcomes and the transactional outbox. MongoDB and Redis are not sources of truth.
- Kafka = ordered domain event stream; RabbitMQ = distributed work queue for targeted, potentially long-running simulation/agent requests. They serve different purposes. It is defensible to ship P0 without RabbitMQ, MongoDB or Redis, then add them for P1.
- Deploy Java API and worker using different profiles/configurations. A modular worker may host both Kafka and RabbitMQ listeners initially. Python gets one restricted command queue and internal API access only.
- Single local development instance of each broker is acceptable. This is not configured for high availability or production banking.

### Stack and decisions

| Layer | Choice | Why / alternative |
|---|---|---|
| Java | Java 21 LTS, Spring Boot 3.5.x compatible maintained patch selected at bootstrap | Strong match to Intact; pin tested versions. |
| Build | Maven Wrapper multi-module project | Repeatable dependency and build lifecycle; Spring dependency management. |
| Web/API | Spring MVC, Jackson, Jakarta Validation, Spring Security | REST controllers, explicit DTOs, input and ownership validation. |
| Persistence | PostgreSQL 17 or another supported pinned major, Flyway, Spring Data JPA + explicit SQL for locks | ACID transactions/referential constraints; avoid implicit schema updates. |
| Event stream | Apache Kafka (local single-node KRaft), Spring Kafka | Consume and replay domain events, partition by sandbox. |
| Jobs | RabbitMQ, Spring AMQP | Explicit command processing, ack/retry/DLQ; Python client for AI queue. |
| Artifacts | MongoDB, Spring Data MongoDB | Flexible timeline and report documents; non-authoritative, reconstructible artifacts. |
| Cache | Redis, Spring Data Redis | Read-only run summaries/progress, optional dedup optimization; no balance or authorization authority. |
| AI | Python 3.12 or supported pinned release, boto3 Bedrock Runtime Converse, Pydantic | Model proposes typed rules, tools retrieve state and request simulations. |
| UI | React + TypeScript + Vite; native form controls; accessible charts | Original responsive UI; form-based builder rather than complex drag/drop first. |
| Infrastructure | Docker/Compose, AWS EC2 + ECR + IAM + S3 + CloudWatch; Kubernetes locally | Low-complexity real deployment, optionally EKS later. |
| Testing | JUnit 5, Mockito, Testcontainers, MockMvc, Playwright, pytest | Unit + integration + broker failure + e2e. |
| CI | GitHub Actions | Build/test, scanner, image publish for manually approved deploy. |

Do not assume all tools are current at a particular patch version. On day one check Java/Spring compatibility, image tags, security advisories and licensing; pin exact dependency versions, image tags/digests, Maven wrapper and lockfiles. No floating production `latest` tags. Use Spring BOM to align supported Java libraries; deliberately choose a stable set rather than upgrading midway.

### Intact/Wealthsimple learning mapping
- Java, Spring Boot/MVC, Maven, REST: core domain, controllers, service layer, SDK clients, tests.
- AWS: IAM least privilege, network boundaries, ECR, deploy, S3 exports, logs and Bedrock.
- Kafka and RabbitMQ: different delivery semantics and recovery patterns, verify idempotent handling.
- MongoDB/Redis: flexible result documents/caches, not duplicate transactional databases.
- Kubernetes: local deployment, readiness, workers, resource requests and secrets (stretch).
- Spring Cloud: optional gateway/config extension if independently deployed services justify it (P2); not mandatory for the one-API architecture.
- Kotlin and Oracle are not required to learn in the same project: Java and PostgreSQL/MongoDB cover core practical skills. Guidewire-specific experience is outside scope.
- React, Python, Docker, GitHub Actions, microservices concepts leverage existing experience while preserving time for Java depth.

## 5. Domain model, rule DSL and invariants

### Entity relationships and money
A user owns zero or more isolated sandboxes; each sandbox has accounts, obligations, synthetic events, workflows and simulation jobs. All IDs are UUIDs. All rows are scoped to sandbox, with an owner check before access. Use explicit application checks plus composite foreign keys where practical to prevent cross-sandbox references.

- Currency: CAD only in v1.
- Monetary values: signed 64-bit integer cents where storage or arithmetic needs signed values, with explicit checked addition/subtraction; APIs accept integer cents only, bounded to 1 trillion cents per user account and per input. Validate bill totals and arithmetic overflow. No double/float. Display formatted CAD in frontend. For percentage support later use BigDecimal with documented rounding.
- User accounts: CHEQUING and SAVINGS; user-facing balance cannot be negative. Internal CLEARING account may be negative solely for balancing synthetic external movements; never selectable as a rule source or destination.
- Balance representation: signed movement entries whose sum per posted transaction is zero, a simplified movement ledger, not a complete GAAP chart of accounts. Account balance is the sum of entries, materialized transactionally for reads and validated by reconciliation tests.
- Transfer writes two entries of equal absolute value and opposing signs. Deposit gives user account +amount and internal clearing -amount; bill payment reverses this. Never edit posted ledger entries; compensating entries only (P2 reversal flow).
- All writes to a sandbox lock its sandbox row in PostgreSQL before reading/modifying financial state. This coarse per-sandbox serialization is deliberate for correctness at low scale. Optimized ordered account-level locks are future work.
- A sandbox-local clock for demos is created at seed. All writes use effective time from that controlled clock. Advance time explicitly and monotonically. Store UTC Instants and an IANA zone (America/Toronto default), with LocalDate for bill due dates. Operational timestamps come from a real UTC Clock. Inject Clock/TimeProvider for tests. Simulator advances its own virtual clock.
- Reserve is not a separate balance or real protected funds: it is the sum of pending unpaid bills due from today through today + horizon days inclusive, in the sandbox zone. If a bill is overdue, include it until paid or cancelled. A skipped simulated payment remains unpaid.
- All amounts, account states, rule versions and dates used for a decision go into its audit record.
- A workflow acts on source account's entire current eligible balance (not just the deposit) per the rule's explicit remainder mode. UI must say this. Source and target may belong to the same sandbox only and cannot be identical.

### Rule definition (canonical JSON, schema v1)
```json
{
  "schemaVersion": 1,
  "name": "Payday sweep",
  "trigger": {"type": "PAYROLL_DEPOSIT_POSTED"},
  "conditions": {
    "sourceAccountId": "00000000-0000-4000-8000-000000000001",
    "billHorizonDays": 30,
    "minimumBalanceCents": 50000
  },
  "action": {
    "type": "TRANSFER_REMAINDER",
    "targetAccountId": "00000000-0000-4000-8000-000000000002",
    "maximumTransferCents": null
  }
}
```

Validation: name length 1–80; exactly schemaVersion 1 and allowlisted fields/types; trigger payroll only; horizon 0–90; floor and cap integer 0..1e12; cap null means no separate cap; target/source validated against sandbox accounts every publish and execute. Source CHEQUING, destination SAVINGS in v1. Unknown/null required values, extra fields, unsupported actions or unsafe expressions cause rejection. No executable evaluation, scripts, arbitrary URLs, code generation or model-defined arithmetic.

### Lifecycle
- DRAFT → PUBLISHED immutable version → ACTIVE (after appropriate preview) → PAUSED.
- Workflow header stores active version/ref and state; versions stored immutable. A saved edit is a new draft, never mutates active version. A new version is separately simulated, published and activated. Pause removes active eligibility; explicit resume follows version validation and preview policy.
- One active workflow per source sandbox/account is enforced in database by a partial unique index. Other rules competing for funds are extension work.
- Activation requires successful simulation of exact immutable draft/version hash and explicit user action. Changing the draft or rule parameters invalidates the required preview. Activation stores approval timestamp and effective sandbox event sequence. No retroactive execution of prior events.
- User may choose pause before a pending event is processed; worker checks active state under lock. If the transfer already committed, pausing does not undo it.
- If an event was recorded before specific version activation, or a later event supersedes it, refresh state instead of executing a stale effect: see event sequence handling in §7.

### Deterministic engine formula
```text
B = current source balance in cents after deposit is posted
R = sum of due unpaid bill amounts for the source (including overdue)
F = configured minimum source balance
C = optional per-trigger transfer cap

eligible = max(0, B - R - F)
transfer = min(eligible, C) if C is set else eligible

if wrong trigger, wrong account, inactive/superseded version: SKIP with reason
if transfer == 0: SKIP with reason
otherwise: TRANSFER(transfer), source subtract, target add
```
Re-evaluate under lock immediately before posting. Validate destination bound. If constraints or arithmetic fail, no transfer, auditable failure. This guarantees the floor/reserve on **this automation's own movement**, not against unrelated later user actions. It cannot guarantee obligations get paid.

### Code interfaces (illustrative)
```java
public interface RuleEvaluator {
    Decision evaluate(RuleDefinition rule, TriggerEvent event, EvaluationContext context);
}
public interface SimulationEngine {
    SimulationResult simulate(SimulationInput input);
}
public interface LedgerService {
    PostedTransaction postDeposit(DepositCommand command);
    PostedTransaction postTransfer(TransferCommand command);
}
public interface EventPublisher {
    void stage(DomainEvent event);
}
```
Prefer Java records for immutable DTOs/value objects; enums or sealed types for trigger/action/result, encapsulated domain logic. Pure evaluator returns typed decision, not persistence or broker effects. Strategy for amount calculation; factory/registry for allowed action types; repository for storage; outbox adapter; use constructor injection. Avoid pattern inflation. Date/Clock and IDs injected where deterministic tests require them.

## 6. Persistence schema (logical; implement via Flyway)

All tables include appropriate created/updated timestamps, UUID PKs unless composite noted, and tenant/sandbox indexes. Never use ORM auto-DDL in deployment. Use CHECK constraints and unique keys. Migration scripts define exact SQL; below is the contract.

| Table | Core columns / constraints |
|---|---|
| app_user | id, email unique, password_hash (local demo login only), role; hash using supported adaptive Spring encoder. |
| sandbox | id, owner_id FK, name, timezone, effective_now, last_event_seq bigint default 0, pending_payroll_event_id nullable, demo_flag; index owner_id. |
| account | id, sandbox_id, kind, label, currency=CAD, balance_cents bigint; unique(sandbox_id,id); nonnegative customer balance + bounded magnitude; one clearing account per sandbox. |
| ledger_tx | id, sandbox_id, kind, external_event_id nullable, execution_id nullable, posted_at, effective_at, idempotency_key unique scoped; metadata JSONB (non-sensitive). |
| ledger_entry | id, sandbox_id, ledger_tx_id FK, account_id FK, delta_cents bigint != 0; index(sandbox_id,account_id,effective_at); exactly two balanced entries enforced by service posting in one DB transaction + tested reconciliation (optionally deferred constraint trigger later). |
| obligation | id, sandbox_id, source_account_id, label, amount_cents>0, due_date, state PENDING/PAID/CANCELLED, payment_tx_id nullable; indexes source/state/due_date. |
| workflow | id, sandbox_id, source_account_id, state DRAFT/ACTIVE/PAUSED, active_version_id nullable, active_from_seq nullable; partial unique(sandbox_id,source_account_id) where ACTIVE. |
| workflow_version | id, sandbox_id, workflow_id, version_no, status DRAFT/PUBLISHED, rule_json JSONB, rule_hash, approved_preview_job_id nullable, created_at, published_at; unique(workflow_id,version_no); immutable after PUBLISHED. |
| synthetic_event | id, sandbox_id, source_event_id, seq, type, payload JSONB, payload_hash, selected_workflow_version_id nullable, processing_state PENDING/COMPLETE/FAILED, recorded_at, effective_at; unique(sandbox_id,source_event_id), unique(sandbox_id,seq); validate exact canonical payload hash upon duplicate. |
| event_inbox | consumer_name, event_id, processed_at, status; PK(consumer_name,event_id). |
| workflow_execution | id, sandbox_id, workflow_version_id, trigger_event_id, status, reason_code, decision_json, ledger_tx_id nullable, evaluated_at; unique(sandbox_id,workflow_version_id,trigger_event_id). |
| outbox | id, sandbox_id, destination enum KAFKA/RABBIT, route, event_key, payload JSONB, created_at, attempts, next_attempt_at, published_at, lease_until; index pending. |
| async_job | id, sandbox_id, kind SIMULATE/AGENT_DRAFT, request_hash, immutable_input JSONB, status QUEUED/RUNNING/SUCCEEDED/FAILED, attempt, lease_until, error_code, result_json (bounded summary), artifact_id nullable, created_at/finished_at; unique scoped idempotency key or request ID. |
| idempotency_record | sandbox_id, scope, key, request_hash, result_ref, created_at; unique(sandbox_id,scope,key). |

Ledger balance recomputation: `SUM(ledger_entry.delta_cents)` per account equals account.balance_cents. Every transaction sum is zero. Provide an admin-local reconciliation command/read-only test; never auto-correct discrepancy without a separate controlled operation.

### MongoDB (P1)
- Collection `simulation_artifacts`: _id=job ID, sandboxId, ruleHash, fixtureHash, engineVersion, entries (bounded per run), summary, createdAt, expiresAt.
- Index sandboxId + createdAt; TTL on expiresAt if enabled. Artifact status in PG updated only after successful upsert. Retry upserts by fixed job ID. Artifact absence must not invalidate ledger or delete authoritative job summary. For required activation check rely on compact PG result and hashes, not Mongo.
- Optional `agent_artifacts` for redacted tool-call history; no sensitive prompts by default.

### Redis (P1)
- `job-progress:{sandboxId}:{jobId}` TTL 10 min; `artifact-summary:{sandboxId}:{jobId}` TTL 1 min. Authenticate/authorize in API before using cache key. Redis outage falls back to PG / Mongo; no effect on transaction correctness. Do not rely on Redis locks for ledger correctness.

### S3 (P1/P2)
Object key `sandbox/{sandboxId}/exports/{jobId}.json`. Private bucket, encrypted, blocked public access, lifecycle expiration (e.g. 7 days for demo exports), download only through authenticated API or short-lived presigned URL. No customer PII or credentials.

## 7. Event processing, jobs and correctness

### Canonical envelope
```json
{
  "eventId": "00000000-0000-4000-8000-000000000011",
  "schemaVersion": 1,
  "type": "PAYROLL_DEPOSIT_POSTED",
  "sandboxId": "00000000-0000-4000-8000-000000000010",
  "sequence": 1,
  "occurredAt": "2026-12-22T15:00:00Z",
  "correlationId": "00000000-0000-4000-8000-000000000011",
  "causationId": null,
  "payload": {
    "sourceEventId": "demo-pay-001",
    "accountId": "00000000-0000-4000-8000-000000000001",
    "amountCents": 200000,
    "currency": "CAD",
    "ledgerTransactionId": "00000000-0000-4000-8000-000000000012"
  }
}
```

Kafka topic `relay.domain.v1`, key sandboxId. Types: PAYROLL_DEPOSIT_POSTED, SIMULATED_TRANSFER_POSTED, BILL_PAYMENT_POSTED (if implemented), WORKFLOW_EXECUTION_COMPLETED. Only PAYROLL_DEPOSIT_POSTED triggers v1 rules; generated transfers cannot recursively trigger workflows. Other types auditable. Version unknown → quarantine, not silently accept. Event IDs stable. Local profile one partition to begin; future partitions sandbox-keyed. Offsets commit only after successful database processing. Kafka ordering exists within a partition; it does not imply business correctness across service calls or retry topics.

### Deposit and execution sequence

```mermaid
sequenceDiagram
    participant UI as Demo UI
    participant API as Spring API
    participant DB as PostgreSQL
    participant Relay as Outbox relay
    participant K as Kafka
    participant W as Execution worker
    UI->>API: POST synthetic payroll event + Idempotency-Key
    API->>DB: Lock sandbox; validate/dedup; post balanced deposit; insert source event and outbox
    DB-->>API: Commit
    API-->>UI: Accepted event ID
    Relay->>DB: Claim next pending outbox row
    Relay->>K: Publish using sandbox key
    K-->>Relay: Broker acknowledgement
    Relay->>DB: Mark published
    K->>W: Deliver event (may repeat)
    W->>DB: Lock sandbox; inbox check; active version check; evaluate
    W->>DB: Atomically post transfer/skip, execution audit, inbox, result outbox
    DB-->>W: Commit
    W-->>K: Commit offset
    UI->>API: Poll event/execution
    API-->>UI: Outcome + audit trail
```

**Important design subtleties**
1. Ingress endpoint uses stable sourceEventId and request idempotency key. Exact repeated payload → prior result; same identifier with different payload → 409 conflict.
2. All domain event rows for a sandbox are allocated monotonic sequence IDs under sandbox lock. Outbox relay uses one publisher in MVP and selects unsent Kafka rows in sequence order per sandbox; no later Kafka row may bypass an earlier pending row for that sandbox. Rabbit jobs can publish independently. Repeat after lease timeout; only mark successful after broker acknowledgement. Keep long broker waits outside database transactions.
3. There may be later deposits/other effects before a worker handles the first event. To make preview and sandbox behaviour deterministic, enforce **one unprocessed eligible payroll event per sandbox** at ingress (409 with retry hint if an active workflow's prior payroll decision is pending). Block new simulated clock advances and ledger-affecting writes while an eligible payroll is pending; permit explicit pause. Under sandbox lock record trigger's selected version ref at ingress. Worker rechecks current active version matches it. Newer activation never applies to older events. Non-eligible payroll events are settled immediately and audited as no active rule.
4. Worker handles exact event IDs once using unique inbox and execution keys. Event-inbox mark, ledger changes, execution result, pending state clear and follow-up outbox commit together. Skip/failure after validation is an auditable terminal state; infrastructure errors roll back and retry. Poison events become visible in DLQ/quarantine and mark the trigger as failed via a controlled recovery endpoint/job; never leave sandbox silently pending forever.
5. No exactly-once guarantee across brokers. Effectively-once **financial effect** for a unique eligible trigger comes from database constraints and transactions, not Kafka/Rabbit guarantees. Do not set external side effects independent of commits.
6. Activation, pause, ledger posts, bill edits, synthetic clock advances and event execution contend on the same sandbox lock in v1. That intentionally limits throughput per sandbox and simplifies correctness. Scale across sandboxes/partitions later.
7. Polling UI: initially every 1–2 s while event pending, stop on terminal or after 30 s and offer refresh. SSE optional, unnecessary for MVP.

### Kafka failure handling
- Retry transient DB/broker connectivity failures with bounded backoff; do not commit offset for an unprocessed event.
- After bounded retries or invalid schema, route to a dedicated `relay.domain.dlt.v1` with safe headers and error code; retain original event ID. Acknowledge source offset only after DLT publication confirmed. Admin recovery can inspect and terminally fail a poisoned pending event without posting money. Never replay DLT blindly.
- On reprocessing after database commit and before offset ack, inbox finds processed event and exits without side effects.
- If consumer is offline, show pending; relay backlog visible and alertable.

### RabbitMQ asynchronous jobs
Exchange `relay.jobs` (direct); routing keys `simulation.run.v1`, `agent.draft.v1`; queues `simulation.run.v1`, `agent.draft.v1`; separate retry/DLQ names. Durable queue/exchange, persistent message, publisher confirmations, manual acknowledgement. Job message includes only jobId, sandboxId, requestHash, correlationId. Inputs already stored immutably in DB at enqueue.
- Worker atomically claims job if QUEUED or expired lease; if already SUCCEEDED acknowledge duplicate. For RUNNING with valid lease retry later (don't concurrently execute). If crash before ack, lease/recovery requeues or allows claim after expiry.
- Transient retry via bounded delayed retry queue/backoff; terminal invalid input marks FAILED. Acknowledge only after durable completion or confirmed terminal recording. Work may repeat after crash, but output upserts are idempotent. Agent provider cost can duplicate under crash, so cap attempts and disclose that limitation.
- Simulation result and agent draft summary are stored in PG; larger artifact written with stable key before summary completion. On retry, overwrite the same idempotent artifact. No simulation/AI write path into ledger.
- Monitor queue age, failed jobs, outbox delay, retries and stale leases.

## 8. Simulation and agent design

### Deterministic simulator
Input: rule definition/hash, synthetic opening balances, bill schedule snapshot, time zone and chronological event list with timestamps and stable tie-break sequence. Limit e.g. 500 events, 90 simulated days per run for MVP. Sort by effective timestamp then input seq; reject duplicates conflicting in payload. Use the same pure RuleEvaluator as execution, with a separate in-memory state adapter. Do not call production/Sandbox ledger service or emit live domain events from simulation.
- Virtual events: PAYROLL_DEPOSIT (post simulated balance change then evaluate), BILL_DUE (attempt synthetic debit if sufficient; else mark not paid), ADVANCE_DATE. No actual spending/recommendations.
- Output item per event: prior state, event, post-event pre-rule state, result/reason, simulated transfer, resulting balances, reserve/floor calculations, warnings.
- Summary: total synthetic transferred, minimum chequing balance, skipped actions by reason, unpaid bills count. Compare two versions on same fixtureHash and engineVersion.
- Store exact normalized fixture, ruleHash and engineVersion in job input/summary; deterministic content hash excludes runtime-generated run IDs and wall-clock timestamps. Run twice → identical normalized results. Clearly identify modeled assumptions, not forecasts.

### AI: natural-language drafting + read-only tool use (P1)
Python worker owns a limited orchestration loop, calls AWS Bedrock Converse with a model that supports tool use in the selected region, and validates tool requests/results against Pydantic types. Select model ID via environment config; check availability and pricing at deployment. A mock provider makes offline local demo and tests free/reproducible.
- Agent instructions: translate user's requested workflow only into supported schema; ask clarifying questions for missing parameters; no invented advice, real actions, financial promises, arbitrary URLs or code.
- Tools (server enforces sandbox scope and schema):
  - `list_accounts()` → demo account IDs/labels/kinds, synthetic balances.
  - `get_upcoming_obligations(horizonDays)` → bounded aggregate and sanitized labels.
  - `validate_draft(draft)` → Java validation and machine-readable errors.
  - `preview_draft(draft, fixtureId)` → read-only deterministic preview, synchronous bounded tool preview (avoids worker deadlock), summary only.
  - `explain_decision(executionId)` → read-only stored audit facts (optional).
- Agent max 6 model turns and 8 tool invocations, 45–60 s deadline, bounded tokens, no external browsing, no secrets or unrestricted HTTP. If missing data, return NEEDS_CLARIFICATION with questions. If invalid/model refuses/fails, return VALIDATION_ERROR or PROVIDER_UNAVAILABLE; manual form still works.
- Treat model outputs and user-imported text as untrusted. Unknown fields/action types, mismatched account IDs, excessive amounts, attempt to instruct system to ignore constraints → reject. Model suggestions are drafts only. Java validation runs before storing and again on publish/execute.
- Use deterministic simulation facts for generated explanation; display assumptions and reason codes; do not let model fabricate balance or claim checks happened.
- Internal routes accessible only on private network with scoped service token/identity; job-specific access scoped to assigned sandbox. The agent can submit a draft result to a specific job but cannot activate rules or post transfers. No shared broad admin credential.
- Evaluation: run fixture prompts with expected valid rule and expected clarifications; invalid unsupported requests must not generate executable actions, tenant escape or malformed payload. Mock tests in CI, optional manual Bedrock integration test with budget.

## 9. REST API contract

Prefix `/api/v1`; same-origin public UI behind HTTPS proxy. UUIDs in paths, UTC ISO 8601 times, LocalDate for due dates, integer cents. For state-changing synthetic events, publish/activate, and simulations use Idempotency-Key header; on same key and different body return 409. Pagination default 25, max 100, stable cursor or page with explicit ordering; all routes tenant-filtered. Errors use application/problem+json with type, title, status, code, correlationId and optional field errors. Do not leak stack traces.

| Method/path (relative to /api/v1) | Request / response semantics |
|---|---|
| POST /auth/login | Demo/local credentials; creates secure HttpOnly session cookie. 200 user or generic 401. |
| POST /auth/logout | Invalidates session; 204. CSRF enforced. |
| GET /auth/me | Current user and sandbox list. |
| GET /sandboxes | Owned sandboxes. |
| POST /sandboxes | Create synthetic sandbox; 201 id, time/zone. |
| GET /sandboxes/{s}/accounts | Owned user accounts, balances, currency; exclude clearing from UI. |
| GET/POST /sandboxes/{s}/obligations | List/create bill; 201 for creation. |
| PATCH /sandboxes/{s}/obligations/{b} | Edit/cancel pending obligation; 409 if eligible event pending or state immutable. |
| GET/POST /sandboxes/{s}/workflows | List/create workflow with initial draft; 201 IDs. |
| GET /sandboxes/{s}/workflows/{w} | Header and versions. |
| POST /sandboxes/{s}/workflows/{w}/versions | Create new draft; 201 version+hash. No mutation of prior version. |
| POST /sandboxes/{s}/workflows/{w}/versions/{v}/validate | Validation errors or normalized draft/hash. |
| POST /sandboxes/{s}/simulations | versionId + fixtureId or bounded synthetic fixture; 202 jobId (P0 may complete inline and return SUCCEEDED). |
| GET /sandboxes/{s}/jobs/{j} | Status, timestamps, safe error, summary; authorized artifact link when available. |
| GET /sandboxes/{s}/jobs/{j}/timeline | Paginated simulated event outcomes. |
| POST /sandboxes/{s}/workflows/{w}/versions/{v}/publish | Validate immutable definition, record preview job ID; 200 published version or 422 mismatch. |
| POST /sandboxes/{s}/workflows/{w}/activate | versionId, successful previewJobId; explicit approval; 200 active state. |
| POST /sandboxes/{s}/workflows/{w}/pause | 200 paused state. |
| POST /sandboxes/{s}/events/payroll | sourceEventId, accountId, amountCents; 202 eventId, state; identical repeat prior response. |
| POST /sandboxes/{s}/clock/advance | New synthetic effective time; monotonic, bounded; blocks while payroll pending. |
| GET /sandboxes/{s}/events/{e} | Synthetic event and execution status. |
| GET /sandboxes/{s}/executions | Filter outcomes by version/date/reason; paginated. |
| GET /sandboxes/{s}/executions/{id} | Decision facts, ledger transaction metadata, correlation ID. |
| GET /sandboxes/{s}/ledger | Synthetic ledger history; include balanced entries and filters. |
| POST /sandboxes/{s}/agent/drafts | Natural-language intent + optional fixture; 202 jobId. |
| POST /sandboxes/{s}/demo/reset | Development-only or per-owner demo sandbox reset; no shared/global state reset. New sandbox/fixture recommended instead of deleting live state. |

Internal private endpoints (P1) for agent tools/result use job-specific authorized context; not mounted on the public proxy. Use OpenAPI/Swagger spec generated from annotated controllers or maintained in docs/openapi.yaml and validated by contract tests.

Example API transaction submission:
```json
{"sourceEventId":"demo-pay-001","accountId":"00000000-0000-4000-8000-000000000001","amountCents":200000}
```
Example completion response:
```json
{
  "status": "SUCCEEDED",
  "reasonCode": "TRANSFER_ELIGIBLE_REMAINDER",
  "decision": {
    "balanceBeforeCents": 200000,
    "billReserveCents": 80000,
    "minimumBalanceCents": 50000,
    "transferCents": 70000,
    "sourceBalanceAfterCents": 130000
  }
}
```

Use 400 for malformed input, 401 unauthenticated, 403 unauthorized internal operation, 404 inaccessible/missing scoped resource, 409 conflicting state/idempotency and 422 semantic validation failure. Use reason codes INACTIVE_WORKFLOW, WRONG_ACCOUNT, SUPERSEDED_VERSION, NO_ELIGIBLE_REMAINDER, CAP_ZERO, TRANSFER_ELIGIBLE_REMAINDER, INVALID_CONFIGURATION, BALANCE_LIMIT, PROCESSING_FAILED. Avoid free-form explanations as logic.

## 10. Security, privacy and operations

### Threat model (sandbox prototype)
| Threat | Mitigation |
|---|---|
| CSRF, stolen session | Spring Security session, HttpOnly/SameSite cookie, Secure in TLS, CSRF token for writes, session expiration, same-origin UI. |
| Tenant data leaks / IDOR | Owner check on every sandbox/resource, sandbox-scoped queries and composite FK; return 404 for other owner's IDs; negative tests. |
| Duplicate/lost monetary effect | Stable keys, outbox/inbox, ledger invariants and DB locks, retries and reconciliation. |
| Prompt injection | Treat tool inputs and user text as data, allowlist tools and arguments, agent incapable of ledger writes, explicit approval and engine validation. |
| Real credentials accidentally used | No banking SDKs; synthetic-only fixtures; secret scan; never paste statements/tokens into public demo. |
| Abuse/resource exhaustion | Bound job concurrency, event payload size/number, draft size, LLM tokens/time, request rate; per-sandbox quotas, private demo by default. |
| Leaked database or artifacts | Private services, no public ports, encryption where deployed, bounded retention, least-privilege identities, no secrets in logs. |
| Dependency/supply chain | Pinned versions, lockfiles, automated vulnerability scanning, review base images and updates. |

Authentication v1: local seeded test user only in dev/demo profile; password hash in DB, password provided via env/setup, never committed. Hosted version requires real authentication/access restriction (e.g. private SSM tunnel or invitation-specific strong passwords + TLS); no publicly open write endpoint. Spring Session JDBC/shared store required before scaling API replicas beyond one. Use least privilege for worker/agent. Admin actions off in prod config. Avoid displaying or sending personal financial data to AI; anonymized synthetic context only.

### Observability
- Structured JSON logs: correlationId, traceId, sandboxId (synthetic), eventId, jobId, stage, reason code; no sensitive body/token logging.
- Spring Boot Actuator readiness/liveness; expose only required non-sensitive health externally. Micrometer metrics: ingest rate, eval latency, successful/skipped/failed actions, duplicate count, outbox pending/oldest age, queue depth/job lag, DB lock waits, agent latency/token budget.
- Optional OpenTelemetry spans propagate correlation metadata across Kafka/RabbitMQ and HTTP; dashboard can start with logs + metrics before external APM.
- On worker/broker outage show queued/pending. Recover leases, no blind manual replays. Demo operator runbook in IMPLEMENTATION.md.

### Infrastructure and deployment
1. Local Compose: API, worker, PostgreSQL, Kafka, RabbitMQ, MongoDB, Redis, UI reverse proxy, optional AI worker (services added by phases/profiles). Bind UI/API needed ports to localhost; expose databases only to private Compose network. Named volumes. Healthchecks and retry startup. Seed command explicit, idempotent.
2. AWS portfolio environment: one disposable Linux EC2 instance (select region and resources after local measurement; enough RAM for multiple brokers), ECR images, instance IAM role, S3 artifact export, CloudWatch logs and Bedrock model permissions only if enabled. Same Compose topology; private network/security group; prefer AWS Systems Manager port-forwarding for private reviewer demo. If exposing web publicly, HTTPS/reverse proxy, auth/rate limit; never expose broker, database or actuator internals. Don't call this a production deployment.
3. Local Kubernetes P2: kind, API + workers Deployments, Services, ConfigMaps and secrets outside Git, readiness/liveness, resource requests/limits, one API replica without shared sessions, private services, Jobs for migrations. Keep dependencies in dedicated dev namespaces/StatefulSets or external Compose endpoints for a focused experiment. Document which cluster resources are actually tested.
4. EKS P2 only with a clear infrastructure learning objective and budget; not required to claim Kubernetes exposure. Managed brokers/RDS/production-grade HA are out of scope.

Budget: AWS expenditure varies. Establish cost alert thresholds and short-lived demo lifetime before provisioning; budget alerts are not a guaranteed hard cap. Destroy unused EC2/volumes, ECR images, S3 artifacts and any paid managed resources after recording the demo. Keep mock provider/local demo as default. Review model availability and per-request pricing. Never embed credentials; use instance role, local AWS profile, narrowly scoped CI identity and no secret in repo.

## 11. Testing strategy, quality gates and benchmarks

| Layer | Examples and success criteria |
|---|---|
| Pure unit | Rule evaluator exact cents; cap/floor/date boundaries; wrong trigger; invalid IDs; overflow; duplicate event logic; simulator reproducibility. |
| Database integration | Testcontainers real PostgreSQL; Flyway, lock behaviour, constraints, append-only service, transfer rollback, balance reconciliation, cross-tenant restrictions. |
| Broker integration | Kafka + RabbitMQ containers, outbox retry, consumer re-delivery after committed effect, duplicate messages, job leases, poison routing. |
| API | MockMvc contract tests including CSRF, auth, ownership, 400/409/422, idempotency conflicts, bounded inputs. |
| AI | Mock provider fixtures and malformed/unsupported tool requests; wrong tenant denied; manual form independent of AI. |
| UI e2e | Playwright run: login, create rule, preview, publish/activate, send deposit, inspect audit, repeat delivery, pause; show failure and pending states. |
| Performance | Synthetic events across independent sandboxes. Record machine, configuration, sample count, warm-up, p50/p95 latency and throughput, error/duplicate counts; never present invented scale claims. |
| Recovery | Kill worker, resend same event, restart; verify one transfer and pending recovery. Stop Mongo/Redis; ledger behaviour unaffected. |

Key invariants: debit + credit = 0; ledger sum matches materialized balances; no negative user account; no duplicate effect per trigger; no simulation-to-live writes; model never posts money; only active, approved version is evaluated; constraints enforced under lock.

Targets are proposed not measured: local single-sandbox happy-path execution after worker running within a few seconds; initial 100-event cross-sandbox smoke load has zero duplicate effects and ledger reconciliation mismatch. Measure before making README claims. Unit test core domain heavily; do not optimize for vanity coverage numbers. CI must reject failed tests.

## 12. Repository layout and deliverables

```text
relay/
  README.md
  ARCHITECTURE.md
  IMPLEMENTATION.md
  pom.xml
  mvnw, mvnw.cmd, .mvn/
  backend/
    domain/                 # pure Java types/evaluator/simulator
    platform/               # Spring Boot API/use cases/adapters; API and worker profiles
  ai-agent/                 # Python provider, tool loop, validation, tests
  web/                      # React/TypeScript
  fixtures/                 # synthetic fixture JSON; expected outputs
  infra/
    compose.yaml
    compose.demo.yaml
    k8s/                    # P2
    aws/                    # reproducible scripts or IaC  (P1)
  docs/
    openapi.yaml
    adr/
    runbook.md
    demo-script.md
  .github/workflows/
  .env.example
  .gitignore
  LICENSE
```

Keep repo private during development if preferred and publish only after security review. Pick an open-source license (e.g., MIT for owned code) after checking third-party compatibility; don't distribute third-party data/code without permission. Synthetic fixtures can be created entirely by us.

### Proposed ADRs
1. Modular monolith + separate worker over premature microservices.
2. PostgreSQL authority, Mongo/Redis only projections/artifacts.
3. Kafka domain events vs RabbitMQ commands; transactional outbox + inbox.
4. Concurrency via per-sandbox locks and single pending eligible event.
5. Pure deterministic rule evaluator shared by execution and simulation; AI untrusted.
6. Demo EC2/Compose vs EKS cost; local kind for Kubernetes.
7. Synthetic data only, strict safety boundaries.

### Technical references and product context
These are starting references, not evidence that our code or configuration has been implemented or verified.
- Intact Winter 2027 Toronto developer posting: https://intactfc.wd3.myworkdayjobs.com/en-US/intactfc/job/Toronto-Ontario-CAN/Software-Developer-I---4-Month-Co-op-Internship--Winter-2027-_R155112
- Wealthsimple Winter 2027 internships: https://jobs.ashbyhq.com/wealthsimple/de09418a-8a12-46aa-a371-34bafaf5be26/
- Wealthsimple Book of Record: https://engineering.wealthsimple.com/inside-the-book-of-record
- Wealthsimple pay automation: https://help.wealthsimple.com/hc/en-ca/articles/11824632282523-Set-up-automate-your-pay
- Wealthsimple Penny announcement: https://newsroom.wealthsimple.com/wealthsimple-announces-ai-assistant-penny-and-11-more-releases-at-wealthsimple-presents-something-good-is-going-to-happen
- Spring Boot 3.5 requirements: https://docs.spring.io/spring-boot/3.5/system-requirements.html
- PostgreSQL explicit locking (use docs for actual deployed major): https://www.postgresql.org/docs/current/explicit-locking.html
- Kafka protocol/partition semantics: https://kafka.apache.org/protocol/
- RabbitMQ publisher and consumer acknowledgements: https://www.rabbitmq.com/docs/confirms
- AWS Bedrock Converse API: https://docs.aws.amazon.com/bedrock/latest/userguide/conversation-inference.html

## 13. Open decisions and known limitations

- Product name: Relay. Trademark, domain and repository name availability have not been checked. No endorsement or product affiliation.
- Exact dependency patches, cloud region/model/machine sizing and cost depend on setup. No live services or datasets are needed for the initial version.
- We have deliberately chosen a single CAD currency, integer-cent ledger, one trigger/action type, coarse per-sandbox locking, one pending eligible payroll at a time and approved version gating. These are real trade-offs, not technical failures.
- Ledger is synthetic and simplified. No claim of financial compliance, guaranteed funds protection, authoritative real-world recommendations or actual integration with a financial institution.
- Two-week timeline is ambitious for a solo learner; P0 is the release floor. RabbitMQ/Mongo/Redis/AI/AWS and Kubernetes should be introduced incrementally, not allowed to compromise the core.
- Neither the implementation nor cloud deployment has been performed yet. All example outcomes and performance targets are design expectations to verify during development.
