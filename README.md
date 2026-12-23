# Ripple

Know what will break before you update a shared CI/CD workflow.

Ripple is being built to analyze the downstream impact of changing a reusable GitHub Actions workflow. The planned engine compares workflow contracts, maps dependencies and reports affected consumers using static analysis.

**Status — Day 2 complete.** The backend can parse reusable-workflow contracts, call sites and diagnostics from YAML. The next milestone is the version-aware dependency graph.

Open the [living architecture diagram](docs/architecture.html) in a browser for a visual overview of the current implementation. See the [parser documentation](docs/workflow-parser.md) for supported syntax, limitations and verified fixtures, [ARCHITECTURE.md](./ARCHITECTURE.md) for product scope and [IMPLEMENTATION.md](./IMPLEMENTATION.md) for the build plan.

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

## Layout

| Path | Purpose |
|---|---|
| `backend/domain` | Pure Java: contracts, parser port, graph, analyzer (`dev.ripple.domain.*`) |
| `backend/platform` | Spring Boot app, adapters, MongoDB, jobs, APIs (`dev.ripple.platform.*`) |
| `web` | React + TypeScript UI (Day 8) |
| `fixtures` | Synthetic parser YAML and golden results; repository organization planned for Day 3 |
| `docs` | Living architecture diagram, parser documentation, decision records and demo assets |
| `infra` | Compose/infra assets (Day 9) |

Fixtures use synthetic data and demo repositories.
