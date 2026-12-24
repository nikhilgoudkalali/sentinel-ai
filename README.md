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

**Requirements:** Java 21 and Docker with Compose v2 for the local database. The Maven Wrapper pins
Maven 3.9.10 and verifies its SHA-256 checksum on first download, so builds do not depend on a
moving version.

### Local infrastructure

The database (PostgreSQL + pgvector) runs in Docker. Copy the sample environment file and start it:

```bash
cp .env.example .env        # adjust credentials if you like; .env is gitignored
docker compose up -d postgres
docker compose ps           # wait until the service is healthy
```

`docker compose` reads `.env`. Spring Boot does **not** read `.env` files, so the backend uses
`DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` and `DB_PASSWORD` from the process environment and falls
back to defaults that match `.env.example`.

To load `.env` for the backend, use `scripts/run-backend-local.sh` (below). It parses the file as
data — it never executes shell syntax, so spaces and characters such as `&`, `;` or `$()` stay part of
the value. Unquoted and double-quoted values expand `$VAR`/`${VAR}` the same way Docker Compose does;
single quotes keep the value literal. Put values containing an inline ` #` in quotes so the `#` is not
treated as a comment. Variables already exported in your shell environment take precedence over the
file, exactly as they do for `docker compose`, so export the same override for both (`docker compose
up` and the helper) instead of editing `.env`. The full accepted syntax is documented at the top of
the script.

The first time a fresh `postgres-data` volume is initialised, PostgreSQL runs the bundled
`infra/docker/postgres/init/01-enable-pgvector.sql`, which enables the `vector` extension in the
application database. PostgreSQL only runs these init scripts on an empty data directory, so a
volume created before this script existed keeps its old state; enable the extension by hand
(`CREATE EXTENSION IF NOT EXISTS vector;`) or recreate the volume. With the default credentials,
confirm it is installed with `docker compose exec postgres psql -U sentinel -d sentinel -c '\dx'`.

### Backend

```bash
cd backend
./mvnw verify          # compile + tests (no database needed)
./mvnw spring-boot:run # start on http://localhost:8080 (uses the `local` profile)
```

If you kept the default credentials in `.env`, the command above works as-is. If you changed them,
start the backend through the helper script, which exports `.env` first so the app and Compose agree:

```bash
scripts/run-backend-local.sh          # from the repository root
```

The backend starts without the database because the pool connects lazily, but database-backed
features and `/actuator/health` need the `postgres` service above up and healthy. To use a different
profile, pass `-Dspring-boot.run.profiles=<profile>` (the helper script forwards extra Maven
arguments).

Once running:

- Health: <http://localhost:8080/actuator/health>
- Info: <http://localhost:8080/actuator/info>
- OpenAPI UI: <http://localhost:8080/swagger-ui.html>

The frontend arrives in a later phase:

```bash
cd frontend && npm ci && npm run build && npm test   # once frontend/ exists
docker compose config -q                             # validate the local stack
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
