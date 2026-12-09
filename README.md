# Sentinel AI

An open-source, **local-first incident management platform** with controlled AI investigation.

Sentinel AI receives alerts from a simulated payment service (and Prometheus Alertmanager), creates and
deduplicates incidents, collects logs/metrics, runs a constrained set of AI agents to investigate, proposes
allowlisted remediation, waits for **human approval**, executes the action against a local demo environment,
and verifies recovery.

Its core promise is the strict separation of:

1. **Observed facts** — logs, metrics, alerts.
2. **AI hypotheses** — ranked, each linked to evidence.
3. **Verified outcomes** — checked after remediation.

> An unverified AI guess is never shown as a confirmed root cause.

## Status

**Phase 1 — Foundation (P1-01–P1-03).** The Spring Boot backend skeleton and the local
PostgreSQL+pgvector service (Docker Compose) exist. The simulator, frontend and the rest of the
stack do not exist yet; this repository is being built incrementally by a daily autonomous agent
following [`AGENT_DAILY_WORKFLOW.md`](./AGENT_DAILY_WORKFLOW.md) and
[`PROJECT_PLAN.md`](./PROJECT_PLAN.md).

## Tech stack

| Area | Choice |
|---|---|
| Backend | Java 21, Spring Boot, Spring MVC, Spring Data JPA/Hibernate |
| AI | Spring AI + Ollama (local); deterministic mock-AI for tests/CI |
| Security | Spring Security + JWT validation |
| Data | PostgreSQL + pgvector, Flyway migrations |
| Messaging | Apache Kafka |
| Cache | Redis (only where justified) |
| Observability | Prometheus, Grafana, Loki + Promtail, OpenTelemetry |
| Frontend | Angular + TypeScript + Bootstrap |
| Build/run | Maven Wrapper, Docker Compose |
| CI | GitHub Actions |

Implementation patterns (agent routing, RAG pre-filtering, lifecycle state machines, episodic memory,
MCP/A2A, execution tracing, OPA-style authorization) follow the owner's proven stack — see
[`docs/portfolio-stack.md`](./docs/portfolio-stack.md).

## Non-negotiable constraints

- **Zero paid services.** Everything runs locally with Docker Compose + Ollama.
- **Mock-AI mode** always works (deterministic, clearly labelled `SIMULATED`) so CI never needs a model.
- **Modular monolith + async workers** — not microservices.
- **Authentic history** — no fake or backdated commits.

## Getting started

**Requirements:** Java 21 (the Maven Wrapper pins Maven 3.9.10) and Docker with Compose v2 for the
local database.

### Local infrastructure

The database (PostgreSQL + pgvector) runs in Docker. Copy the sample environment file and start it:

```bash
cp .env.example .env        # adjust credentials if you like; .env is gitignored
docker compose up -d postgres
docker compose ps           # wait until the service is healthy
```

The backend's `local` profile (the default) reads `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` and
`DB_PASSWORD` from the environment, so the values in `.env` line up with both Compose and the app.

### Backend

```bash
cd backend
./mvnw verify          # compile + tests (no database needed)
./mvnw spring-boot:run # start on http://localhost:8080 (uses the `local` profile)
```

Running `./mvnw spring-boot:run` requires the `postgres` service above to be up. To use a different
profile, pass `-Dspring-boot.run.profiles=<profile>`.

Once running:

- Health: <http://localhost:8080/actuator/health>
- Info: <http://localhost:8080/actuator/info>
- OpenAPI UI: <http://localhost:8080/swagger-ui.html>

The frontend arrives in a later phase:

```bash
cd frontend && npm ci && npm run build && npm test   # once frontend/ exists
docker compose config -q                             # validate the local stack
```

## Documentation

- [`PROJECT_PLAN.md`](./PROJECT_PLAN.md) — product scope, architecture, task backlog, progress tracker.
- [`AGENT_DAILY_WORKFLOW.md`](./AGENT_DAILY_WORKFLOW.md) — how the daily agent works.
- [`docs/portfolio-stack.md`](./docs/portfolio-stack.md) — stack and pattern preferences.

## Contributing

See [`CONTRIBUTING.md`](./CONTRIBUTING.md).

## License

Apache-2.0 — see [`LICENSE`](./LICENSE).
