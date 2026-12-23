# Ripple

Know what will break before you update a shared CI/CD workflow.

Ripple analyzes the downstream impact of changing a reusable GitHub Actions workflow: it builds a version-aware dependency graph, diffs the baseline and candidate contracts, and reports which call sites are affected, exposed or indeterminate. Static analysis only; nothing is executed.

> Status: Day 1 bootstrap. See [ARCHITECTURE.md](./ARCHITECTURE.md) for scope and [IMPLEMENTATION.md](./IMPLEMENTATION.md) for the build plan.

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
| `fixtures` | Synthetic org: `repositories/`, `expected/` golden reports |
| `docs/adr`, `docs/demo` | Decision records, demo assets |
| `infra` | Compose/infra assets (Day 9) |

Fixtures are synthetic. No employer code, data or credentials are used.
