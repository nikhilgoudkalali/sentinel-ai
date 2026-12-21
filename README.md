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

**Phase 1 — Foundation (P1-01–P1-02).** The Spring Boot backend skeleton exists; the Docker Compose
stack, simulator and frontend do not exist yet. This repository is being built incrementally by a daily
autonomous agent following [`AGENT_DAILY_WORKFLOW.md`](./AGENT_DAILY_WORKFLOW.md) and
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

**Requirements:** Java 21. The Maven Wrapper pins Maven 3.9.10 and verifies its
SHA-256 checksum on first download, so builds do not depend on a moving version.

### Backend

```bash
cd backend
./mvnw verify          # compile + tests
./mvnw spring-boot:run # start on http://localhost:8080
```

Once running:

- Health: <http://localhost:8080/actuator/health>
- Info: <http://localhost:8080/actuator/info>
- OpenAPI UI: <http://localhost:8080/swagger-ui.html>

The frontend and Docker Compose stack arrive in later phases:

```bash
cd frontend && npm ci && npm run build && npm test   # once frontend/ exists
docker compose config -q                             # once compose files exist
```

## Continuous integration

[`.github/workflows/ci.yml`](./.github/workflows/ci.yml) runs on every pull request and on pushes to
`main`. On a pinned `ubuntu-24.04` runner it checks out the branch with Temurin Java 21 and runs
`./mvnw -B verify` from `backend/`; when the branch declares a `docker-compose.yml`, it also runs
`docker compose config -q`. The build needs no Docker daemon and no model server. Reproduce the same
checks locally with:

```bash
cd backend && ./mvnw -q verify
docker compose config -q                             # where docker-compose.yml exists
```

## Documentation

- [`PROJECT_PLAN.md`](./PROJECT_PLAN.md) — product scope, architecture, task backlog, progress tracker.
- [`AGENT_DAILY_WORKFLOW.md`](./AGENT_DAILY_WORKFLOW.md) — how the daily agent works.
- [`docs/portfolio-stack.md`](./docs/portfolio-stack.md) — stack and pattern preferences.

## Contributing

See [`CONTRIBUTING.md`](./CONTRIBUTING.md).

## License

Apache-2.0 — see [`LICENSE`](./LICENSE).
