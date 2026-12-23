# Ripple

Know what will break before you update a shared CI/CD workflow.

Ripple is being built to analyze the downstream impact of changing a reusable GitHub Actions workflow. The planned engine compares workflow contracts, maps dependencies and reports affected consumers using static analysis.

**Status — Day 3 complete.** The backend parses reusable-workflow contracts and imports a synthetic eight-repository organization into an immutable, version-aware dependency graph. Reverse traversal finds direct and transitive consumers. The next milestone is the contract compatibility and impact engine.

Open the [living architecture diagram](docs/architecture.html) in a browser for a visual overview of the current implementation. See the [graph documentation](docs/dependency-graph.md) for the demo, source adapter, graph semantics and verification, the [parser documentation](docs/workflow-parser.md) for supported syntax and limits, [ARCHITECTURE.md](./ARCHITECTURE.md) for product scope and [IMPLEMENTATION.md](./IMPLEMENTATION.md) for the build plan.

## Prerequisites

- JDK 21 (the Maven enforcer fails the build on other versions)
- Git; Docker and Node are needed from later milestones

## Build and run

```bash
./mvnw -B clean verify
./mvnw -pl backend/platform -am install -DskipTests
./mvnw -pl backend/platform spring-boot:run -Dspring-boot.run.profiles=local
curl -fsS http://localhost:8080/actuator/health
```

## Dependency graph demo

From the repository root, run the focused fixture test to print direct and transitive consumers, plus unresolved-reference examples.

```bash
./mvnw -B -pl backend/platform -am -Dtest=GraphImporterTest -Dsurefire.failIfNoSpecifiedTests=false test
```

The demo imports eight repositories, nine workflow revisions and seven calls. Six calls target the shared baseline, and one more workflow reaches it through an intermediate reusable workflow.

## Layout

| Path | Purpose |
|---|---|
| `backend/domain` | Pure Java: contracts, parser port, graph, analyzer (`dev.ripple.domain.*`) |
| `backend/platform` | Spring Boot app, adapters, MongoDB, jobs, APIs (`dev.ripple.platform.*`) |
| `web` | React + TypeScript UI (Day 8) |
| `fixtures` | Synthetic parser YAML, eight-repository demo, graph edge cases and golden results |
| `docs` | Living architecture diagram, parser documentation, decision records and demo assets |
| `infra` | Compose/infra assets (Day 9) |

Fixtures use synthetic data and demo repositories.
