# Sentinel AI — Project Plan

> **Audience:** the daily development agent and the human owner.
> **Read order for the agent:** `AGENT_DAILY_WORKFLOW.md` first, then this file.
> **Editing rules:** the agent may edit only the checkboxes in §8, the **Progress Tracker** (§10),
> the **Session Log** (§11) and the **Decisions Log** (§12). All other sections change only by an
> explicit human request or a documented decision in §12.

---

## 1. What we are building

**Sentinel AI** is an open-source, local-first incident management platform.

It receives alerts from a simulated payment service (and Prometheus Alertmanager), creates and
deduplicates incidents, collects logs/metrics, runs a controlled set of AI agents to investigate,
recommends allowlisted remediation, waits for human approval, executes the action against a
local demo environment, and verifies recovery.

**Core promise:** the system always separates
1. **Observed facts** (logs, metrics, alerts),
2. **AI hypotheses** (ranked, with evidence links), and
3. **Verified outcomes** (checked after remediation).

An unverified AI guess is never shown as a confirmed root cause.

### Non-negotiable constraints
- **Zero paid services.** No cloud accounts, paid LLM APIs, hosted vector DBs, or paid SaaS.
  Everything runs on a laptop with Docker Compose + Ollama.
- **Mock-AI mode** must always work (deterministic, clearly labelled as simulated) so CI and
  low-RAM machines never need a model.
- **Modular monolith + async workers.** Do not split into microservices.
- **Authentic history.** No fake, backdated, or trivially split commits.

### Example end-to-end scenario (the demo we are working toward)
Payment service exhausts its DB connection pool → alert → incident (no duplicates) → logs/metrics
collected → investigation → ranked hypotheses with evidence → proposed action (e.g. restart
simulated service) → human approves → action executes once → recovery verified → incident updated.

---

## 2. Tech stack (all open source)

| Area | Choice |
|---|---|
| Language / backend | Java 21, Spring Boot (latest stable compatible with Spring AI — record exact version in §12) |
| AI | Spring AI + Ollama (local), mock-AI implementation for tests |
| Database | PostgreSQL + pgvector, Flyway migrations |
| Messaging | Apache Kafka (local, Docker Compose) |
| Cache | Redis (only where justified) |
| Observability | Prometheus, Grafana, Loki + Promtail, OpenTelemetry |
| Frontend | Angular + TypeScript + Bootstrap |
| API docs | Springdoc OpenAPI |
| Tests | JUnit 5, Mockito, Testcontainers |
| Quality | Spotless (or Checkstyle), JaCoCo |
| CI | GitHub Actions |
| Build/run | Maven Wrapper, Docker Compose |

Pin exact versions in `pom.xml`, `package.json` and `docker-compose.yml`. Never use `latest`.

> **Implementation preferences:** where the plan leaves a choice, prefer the owner's proven stack
> and agentic patterns documented in `docs/portfolio-stack.md` (Spring Boot + Spring AI, JPA/Hibernate,
> Spring Security/JWT, Angular + Bootstrap; SwitchTo-style agent routing, RAG top-k pre-filtering,
> lifecycle/versioning state machines, episodic memory, dynamic variable injection, MCP/A2A,
> execution-trace observability, OPA-style authorization + human approval + kill switch). Product
> scope still comes from this file; record any trade-off in §12.

---

## 3. Architecture

```text
React UI -> REST/SSE -> Spring Boot (modular monolith)
   modules: identity, servicecatalog, alert, incident, eventing, investigation,
            agent, knowledge, integration, remediation, audit, notification, shared
Kafka backbone -> Alert consumer | Investigation worker | Notification worker
Investigation engine (explicit state machine) -> agents:
   Log | Metrics | Database | Runbook-RAG | Root-Cause | Remediation-Planner
-> Findings/Evidence -> Remediation proposal -> HUMAN APPROVAL GATE
-> Allowlisted executor -> Local demo services -> Verification worker
Data: PostgreSQL+pgvector | Redis | Ollama | Prometheus+Grafana+Loki
```

Java package root: `com.sentinelai.<module>`.

### Design rules (apply to every change)
1. Business logic lives in services, never in controllers.
2. **No LLM or network calls inside a DB transaction.**
3. Persist investigation state after every meaningful step so it can resume after restart.
4. Kafka for async work only — not for ordinary method calls.
5. Consumers are idempotent (stable event ID + `processed_events` table). Assume at-least-once delivery.
6. Use the **outbox pattern** wherever a DB write and an event publish must stay consistent.
7. Model output is **untrusted input**: parse into strict schemas, validate, reject malformed.
8. Every tool argument is validated server-side. No arbitrary shell, SQL, or infra commands — ever.
9. Sensitive actions require authorization **and** human approval, re-validated at execution time.
10. Correlation IDs flow through HTTP, Kafka, agent tasks and tool calls.
11. Timeouts, retry limits (bounded, with backoff) and concurrency limits on model calls and tools.
12. Secrets are never committed, logged, or exposed to agents.

---

## 4. Domain rules

### Incident lifecycle (enforced in code, not by the UI)
```text
OPEN -> ACKNOWLEDGED -> INVESTIGATING -> MITIGATING -> RESOLVED -> CLOSED
Any active state may go to ESCALATED where allowed.
```
Allowed transitions live in one pure, unit-tested class. Illegal transitions throw a domain error.

### Severity
`SEV1` (critical) … `SEV4` (low). Classification rules are deterministic and unit-tested
(inputs: service criticality, alert severity, error rate). Document them in `docs/domain.md`.

### Roles
`ADMIN` (org/user admin) · `OPERATOR` (investigate, approve/reject actions) · `VIEWER` (read-only).

### Core entities
Organization, User, OrganizationMember, Project, Service, ServiceDependency, Alert, Incident,
IncidentEvent, Investigation, AgentExecution, AgentFinding, Evidence, KnowledgeDocument,
KnowledgeChunk, RemediationProposal, Approval, RemediationExecution, AuditEvent.

### Database rules
- UUIDs for externally visible IDs; `created_at`/`updated_at` on mutable rows.
- Organization/project ownership on tenant-scoped rows; enforce it in **every** query.
- Indexes on incident status, severity, service, created time.
- Unique constraints for deduplication keys.
- JSONB only for genuinely variable payloads (e.g. raw alert body).
- Large log bodies stored outside hot incident rows.

### Kafka topics
`alerts.received` · `incidents.created` · `investigations.requested` · `investigations.progressed` ·
`remediations.proposed` · `remediations.approved` · `remediations.completed` · `incidents.resolved`
(+ a `.DLT` dead-letter topic per consumer group).

---

## 5. Agents

| Agent | Job | Evidence it must cite |
|---|---|---|
| Orchestrator | Plans and tracks the workflow (explicit state machine, **not** free-form recursion) | Task plan, state |
| Log Analysis | Error patterns | Log excerpts + timestamps |
| Metrics Analysis | Latency, error rate, resources | Metric observations |
| Database Analysis | Pool usage, connection/query metrics | Pool/query metrics |
| Root Cause | Correlate findings, rank hypotheses | Links to evidence IDs |
| Remediation Planner | Propose one safe allowlisted action | Risk level + evidence |

Each agent has: input contract, output JSON schema, tool permissions, timeout. Agents may not spawn
agents or call tools outside their permission list.

**Allowlisted remediation actions (v1):** restart simulated service · change demo traffic mode ·
clear demo cache · scale simulated workers within a fixed range.
A global **kill switch** disables all remediation execution.

---

## 6. Repository layout

```text
sentinel-ai/
├── backend/            # Spring Boot app
├── frontend/           # Angular + TS
├── simulator/          # demo payment service + failure injector
├── infra/{docker,prometheus,grafana,loki,kafka}/
├── docs/               # architecture, domain, decisions, local-models
├── docker-compose.yml
├── .env.example        # never commit a real .env
├── PROJECT_PLAN.md
├── AGENT_DAILY_WORKFLOW.md
├── README.md  CONTRIBUTING.md  LICENSE
```

---

## 7. Testing & quality bar

Every task ships with tests. A task is **not done** until the build and tests are green.

- **Unit:** lifecycle transitions, severity rules, dedup, authorization, remediation validation,
  approval expiry, retry/state-machine logic.
- **Integration (Testcontainers):** Postgres repos, Flyway migrations, Kafka producer/consumer,
  Redis, REST API.
- **AI tests (deterministic only in CI):** structured-output parsing, malformed model output,
  missing evidence, tool-argument validation, **prompt-injection strings inside logs/documents**,
  agent timeout/failure, RAG relevance on a small fixed dataset.
  Real-model evaluation lives in a separate, optional suite.
- **End-to-end (automate all 10):**
  1. healthy service → no incident · 2. failure → incident · 3. duplicate alerts → one incident ·
  4. investigation gathers logs+metrics · 5. report cites evidence · 6. unauthorized user cannot
  approve · 7. rejected action never runs · 8. approved allowlisted action runs exactly once ·
  9. failed action recorded and handled safely · 10. recovery verification updates incident.

Commands (keep these working; update here if they change):
```bash
cd backend && ./mvnw -q verify          # compile + unit + integration tests + format check
cd frontend && npm ci && npm run build && npm test
docker compose config -q                # validate compose file
```

---

## 8. Task backlog

**Task rules**
- Each task is sized for roughly **1–2 hours** of focused work. If it is bigger, split it into
  sub-tasks (`P2-04a`, `P2-04b`) in this file **before** starting.
- Work strictly in order within a phase unless a dependency says otherwise.
- Tick `[x]` only when merged-quality: code + tests + docs done, build green, PR opened.
- Branch name: `feature/<phase>-<short-name>` (e.g. `feature/p2-incident-lifecycle`), or `fix/<bug>`.

### Phase 1 — Foundation  *(target `v0.1.0` after Phase 2)*
- [x] **P1-01** Repo scaffold: `README.md`, `.gitignore` (incl. `logs/`, `.env`), `LICENSE` (Apache-2.0), `CONTRIBUTING.md`, `docs/` skeleton.
- [x] **P1-02** Spring Boot backend skeleton: Java 21, Maven Wrapper, actuator, Springdoc, one passing context-load test.
- [x] **P1-03** `docker-compose.yml` with PostgreSQL+pgvector; `.env.example`; backend connects via profile config.
- [ ] **P1-04** Flyway baseline migration + Testcontainers migration test.
- [ ] **P1-05** Spotless/Checkstyle + JaCoCo wired into `./mvnw verify`.
- [ ] **P1-06** GitHub Actions CI: compile, test, format check on PRs. *(Partial: compile/test/Compose-config checks seeded on PR #1/#2 2026-12-14; format check still needs P1-05.)*
- [ ] **P1-07** `docs/architecture.md` (diagram), `docs/domain.md` (lifecycle, severity rules, ER draft), `docs/local-models.md` (hardware notes, model choice).
- [ ] **P1-08** Shared infra: RFC 7807 `ProblemDetail` error handling + correlation-ID filter, with tests.

### Phase 2 — Incident management
- [ ] **P2-01** Service catalog: entity, migration, CRUD API, validation, tests.
- [ ] **P2-02** Service dependencies (entity, API, cycle check) + tests.
- [ ] **P2-03** Incident entity, migration, indexes, repository + tests.
- [ ] **P2-04** Incident lifecycle state machine (pure class) + exhaustive transition tests.
- [ ] **P2-05** Incident REST API: create/get/list (filter by status/severity/service, pagination), transitions endpoint.
- [ ] **P2-06** Incident timeline (`IncidentEvent`) written on every change + tests.
- [ ] **P2-07** Severity classification rules + unit tests.
- [ ] **P2-08** Audit events (basic `AuditEvent` writer, secret redaction util) + tests.
- [ ] **P2-09** Spring Security: local auth, roles `ADMIN/OPERATOR/VIEWER`, method-level checks + tests.
- [ ] **P2-10** Tag-ready check: README/API docs updated, `v0.1.0` release notes drafted (human tags).

### Phase 3 — Event-driven monitoring  *(`v0.2.0`, `v0.3.0`)*
- [ ] **P3-01** `simulator/` payment service (Spring Boot) with health + controllable latency/error/pool-exhaustion modes.
- [ ] **P3-02** Prometheus + Grafana in Compose, scraping the simulator; one dashboard JSON.
- [ ] **P3-03** Alert ingestion endpoint: Alertmanager + simulator payloads, validation, normalization, raw payload kept.
- [ ] **P3-04** Deduplication key + unique constraint + concurrency test.
- [ ] **P3-05** Kafka in Compose; topic config; producer using **outbox** pattern + tests.
- [ ] **P3-06** Alert consumer with idempotency (`processed_events`) + Testcontainers test.
- [ ] **P3-07** Bounded retries with backoff + dead-letter topic + failure-path tests.
- [ ] **P3-08** Loki + Promtail in Compose; simulator logs searchable.
- [ ] **P3-09** Auto-create/update incident from alert; E2E scenarios 1–3.

### Phase 4 — Agentic investigation  *(`v0.4.0`)*
- [ ] **P4-01** `Investigation` + `AgentExecution` entities; investigation state machine; persistence after each step.
- [ ] **P4-02** `AgentClient` abstraction + deterministic `MockAgentClient` (output labelled `SIMULATED`).
- [ ] **P4-03** Structured schemas for `Finding` / `Evidence` (fact vs hypothesis vs verified) + parser tests incl. malformed output.
- [ ] **P4-04** Spring AI + Ollama integration behind a profile; timeouts; model metadata recorded.
- [ ] **P4-05** Read-only evidence tools: Loki log search, Prometheus query, DB pool metrics — strict arg validation + tests.
- [ ] **P4-06** Log, Metrics and Database agents using the tools.
- [ ] **P4-07** Root-Cause agent: ranked hypotheses linked to evidence IDs; never marks unverified as confirmed.
- [ ] **P4-08** Resume-after-restart, per-agent timeout, retry limits + tests.
- [ ] **P4-09** Prompt-injection and missing-evidence tests.
- [ ] **P4-10** E2E scenarios 4–5; `investigations.*` events.

### Phase 5 — Knowledge (RAG) and MCP  *(`v0.5.0`)*
- [ ] **P5-01** Seed runbooks + historical incident summaries under `docs/knowledge/`.
- [ ] **P5-02** pgvector schema + `KnowledgeDocument` / `KnowledgeChunk` migrations.
- [ ] **P5-03** Ingestion pipeline: validate → extract → chunk → local embed → store.
- [ ] **P5-04** Similarity retrieval with source citations; fixed-dataset relevance test.
- [ ] **P5-05** Runbook agent consuming retrieved context (treated as untrusted).
- [ ] **P5-06** Read-only MCP server/adapter: log search, metric query, service health, service metadata.
- [ ] **P5-07** Server-side auth, validation, rate limit and audit on every MCP tool + tests.

### Phase 6 — Controlled remediation  *(`v0.6.0`)*
- [ ] **P6-01** `RemediationProposal` + Remediation Planner agent (one allowlisted action, risk level, evidence).
- [ ] **P6-02** `Approval` entity, approve/reject API, RBAC (only authorized roles) + tests.
- [ ] **P6-03** Allowlist registry + parameter validation (no arbitrary commands).
- [ ] **P6-04** Execution worker: idempotent, runs once, records result.
- [ ] **P6-05** Pre-execution revalidation: reject expired approvals and changed parameters.
- [ ] **P6-06** Global kill switch + tests.
- [ ] **P6-07** Verification worker: confirm recovery, update incident.
- [ ] **P6-08** Failure paths: timeout, duplicate request, rejection, failed action.
- [ ] **P6-09** E2E scenarios 6–10.

### Phase 7 — Product experience  *(`v0.8.0`)*
- [ ] **P7-01** `frontend/` Vite + React + TS scaffold, API client, auth, CI build.
- [ ] **P7-02** Overview dashboard.
- [ ] **P7-03** Incident list (filter + pagination).
- [ ] **P7-04** Incident detail (timeline, evidence, hypotheses, proposal).
- [ ] **P7-05** Investigation detail (agent tasks, tool calls, retries, model metadata).
- [ ] **P7-06** Approval center.
- [ ] **P7-07** Service catalog screen.
- [ ] **P7-08** Grafana/Loki/trace deep links; SSE live updates.

### Phase 8 — Hardening & release  *(`v1.0.0`)*
- [ ] **P8-01** Clean-checkout setup test; fix README gaps.
- [ ] **P8-02** Full E2E suite green in CI (mock-AI).
- [ ] **P8-03** Security review checklist (§9) walked through and recorded.
- [ ] **P8-04** Measured benchmarks (alert throughput, API latency, coverage) with documented setup.
- [ ] **P8-05** Screenshots, demo script, limitations doc.
- [ ] **P8-06** Release notes for `v1.0.0` (human tags and publishes).

---

## 9. Definition of done for v1.0

- [ ] New developer can run the stack from the README.
- [ ] Demo service generates controlled failures.
- [ ] Alerts are ingested and deduplicated.
- [ ] Incidents have a valid lifecycle and timeline.
- [ ] Kafka processing survives retries and failures.
- [ ] Investigations persist and recover after restart.
- [ ] Findings separate facts from hypotheses and cite evidence.
- [ ] RAG retrieves relevant runbook content with citations.
- [ ] MCP tools are narrow, validated, permission-controlled.
- [ ] Remediation requires authorized human approval; only allowlisted actions run.
- [ ] Execution and verification are audited.
- [ ] Unit, integration and E2E tests pass.
- [ ] No secrets committed.
- [ ] README, architecture, API docs and demo exist.
- [ ] Mock-AI mode works without a local model.

---

## 10. Progress Tracker  *(agent updates every session)*

| Field | Value |
|---|---|
| Current phase | Phase 1 — Foundation |
| Current task | P1-04 (blocked by the 2-open-PR limit; sessions stay FIX-ONLY until #1/#2 merge) |
| Last completed task | P1-03 (code+tests+docs on PR #2); live-validated compose stack + actuator on 2026-12-20; pgvector bootstrap on fresh volumes added and live-validated on 2026-12-22; `.env` loader hardened to parse data without shell evaluation on 2026-12-23; process-environment precedence + BOM handling for the `.env` helper on 2026-12-24 (FIX-ONLY, not a new task) |
| Open agent PRs | #1 (P1-02, open/unreviewed, CI green on `a4f2f57`, run 50826646666), #2 (P1-03, stacked on #1, open/unreviewed, CI green on `7a190a1`, run 51528253206); verified 2026-12-24 |
| Last session date | 2026-12-24 |
| Overall | 3 / 67 tasks complete *(counted by PR-ready work; PRs not merged; P1-06 partial not counted)* |
| Blockers | 2 open agent PRs (limit) so sessions stay FIX-ONLY until #1/#2 merge. Docker daemon was unavailable on 2026-12-24, so no live Postgres/Testcontainers run; P1-04 (Flyway + Testcontainers migration test) remains blocked by the PR limit (and needs a Docker daemon). |

**Release milestones:** `v0.1.0` after P2-10 · `v0.2.0` after P3-07 (alerts + Kafka) · `v0.3.0` after P3-09 (monitoring + simulation) ·
`v0.4.0` after P4-10 · `v0.5.0` after P5-07 · `v0.6.0` after P6-09 · `v0.8.0` after P7-08 · `v1.0.0` after P8-06.
*The agent never tags releases; it notes "release-ready" here and the human decides.*

---

## 11. Session Log  *(append one row per session, newest at the bottom)*

| Date | Task | Branch | PR | Result | Notes |
|---|---|---|---|---|---|
| 2026-12-09 | P1-01 | main | n/a | DONE | Initial repo scaffold (bootstrap commit, not a daily session). |
| 2026-12-09 | P1-02 | feature/p1-backend-skeleton | #1 | DONE | Spring Boot 3.5.16 + Java 21 skeleton, Maven Wrapper (3.9.10), actuator, Springdoc 2.8.17, context-load test. `./mvnw verify` green (1 test, 0 failures). |
| 2026-12-10 | P1-03 | feature/p1-postgres-compose | #2 | DONE | `docker-compose.yml` with pinned `pgvector/pgvector:0.8.0-pg16`, `.env.example`, backend `local` profile (default) builds Postgres DataSource from `DB_*` env vars. `./mvnw verify` green (2 tests, 0 failures); `docker compose config -q` OK. Stacked on the unmerged P1-02 branch. |
| 2026-12-10 | P1-02/P1-03 (PR maintenance) | feature/p1-backend-skeleton / feature/p1-postgres-compose | #1, #2 | FIX-ONLY | Max 2 open agent PRs already open/unreviewed (no CI configured). Did PR-maintenance: fixed `SentinelAiApplicationTests` to exclude JDBC auto-config so the context-load test stays DB-free with the local datasource profile; aligned app/compose DB password default with `.env.example`; tightened `DataSourceProfileConfigTest` to assert pool settings; merged P1-02 fix into P1-03 stack. `cd backend && ./mvnw -q test` PASS (2 tests, 0 failures) on both branches; `docker compose config -q` PASS. Docker daemon unavailable so no live Postgres start. |
| 2026-12-11 | P1-02/P1-03 (PR maintenance) | feature/p1-postgres-compose | #1, #2 | FIX-ONLY | Both agent PRs still open/unreviewed, no CI → no third PR. Fixed a real local-run footgun: Spring Boot does not read `.env`, so a customised `.env` desynced from Compose. Added `scripts/run-backend-local.sh` (exports `.env`, forwards Maven args) and corrected README/`.env.example` precedence; added a Hikari `connectionTimeout` assertion. `cd backend && ./mvnw -q verify` PASS (2 tests, 0 failures, exit 0); `docker compose config -q` PASS; script `bash -n` + throwaway-repo dry run PASS (env export, arg forwarding, no-.env fallback). Docker daemon came up then died mid image-pull, so no live Postgres connection was attempted. |
| 2026-12-12 | P1-02/P1-03 (PR maintenance) | feature/p1-postgres-compose | #1, #2 | FIX-ONLY | Still 2 open/unreviewed PRs (limit), Docker daemon down → no third PR, no Testcontainers. Added `LocalInfraConfigContractTest` (3 tests) that fails if the `DB_*` defaults drift between `docker-compose.yml`, `.env.example` and the `local` profile in `application.yml` — the desync fixed by hand twice before now has a regression guard. Proved it catches drift (temporarily changed `DB_PORT` → 2 failures, then restored; `git diff` clean). `cd backend && ./mvnw -q verify` PASS (5 tests, 0 failures, exit 0); `docker compose config -q` PASS. `gh` unauthenticated so PR state assumed from tracker. |
| 2026-12-13 | P1-02/P1-03 (PR maintenance) | feature/p1-postgres-compose | #1, #2 | FIX-ONLY | Still 2 open/unreviewed PRs (limit) and Docker daemon down → no third PR, no Testcontainers (P1-04 stays blocked). Fixed a real test-fidelity bug in the P1-03 stack: `SentinelAiApplicationTests` excluded `DataSourceAutoConfiguration`, so once P1-03 added a datasource it booted a configuration that does not exist in production and passed even with a broken datasource. It now loads the real default context (lazy Hikari, no connection, still Docker-free) and asserts the default Postgres URL + driver. Proved the gain: with the datasource `url` removed the new test fails ("Failed to determine suitable jdbc url") while the old test still passed. The exclusion is still correct on P1-02 (#1) because that branch has no datasource yet, so the fix applies to the P1-03 branch only. `cd backend && ./mvnw -q verify` PASS (5 tests, 0 failures, exit 0); `docker compose config -q` PASS. `gh` unauthenticated → branch pushed only, PR state assumed from tracker. |
| 2026-12-14 | P1-02/P1-03 (PR maintenance) | feature/p1-backend-skeleton → feature/p1-postgres-compose | #1, #2 | FIX-ONLY | Still 2 open/unreviewed PRs (limit), no owner review comments and no CI failures before today, Docker daemon down → no third PR and P1-04 stays blocked. Seeded CI on the open PR stack: `.github/workflows/ci.yml` (PRs + main pushes; Temurin Java 21, `./mvnw -B verify`, Compose check guarded by `hashFiles`), plus `CiWorkflowContractTest` (3 tests; drift proven by temporarily setting Java 17 → 1 failure, then restored). Corrected the stale README status on #1 and merged the stack into #2. The first live run warned that checkout@v4/setup-java@v4 target deprecated Node 20; upgraded both to v5 and asserted the versions in the test. Verified live: PR #1 CI PASS (run 49339196233, Compose step skipped by design — no compose file on #1); PR #2 CI PASS (run 49339278082, all steps including Compose). Local: `cd backend && ./mvnw -q clean verify` PASS (4 tests on #1, 8 on #2, 0 failures); `docker compose config -q` PASS. PR comments posted on #1 and #2. No live Postgres/Testcontainers run. |
| 2026-12-17 | P1-02/P1-03 (PR maintenance) | feature/p1-backend-skeleton → feature/p1-postgres-compose | #1, #2 | FIX-ONLY | Both PRs still open/unreviewed with green CI and no review comments; Docker daemon down → no third PR, P1-04 stays blocked. Hardened the pinned Maven Wrapper: added `distributionSha256Sum=b917e5…cdac40` for Maven 3.9.10 (SHA-512 of the cached zip matched Maven Central's published `.sha512` first), added `MavenWrapperContractTest` (2 tests) pinning wrapper version/URL/checksum, and documented it in the README. Drift proof: zeroing the checksum failed the new test (1 failure, exit 1); with a fresh `MAVEN_USER_HOME`, `./mvnw -v` passed with the real checksum and exited 1 with a SHA-256 validation error with a zeroed one. `cd backend && ./mvnw -q clean verify` PASS (6 tests on #1, 10 on #2, 0 failures); `docker compose config -q` PASS. PR comment posted on #1; stack merged into #2. No live Postgres/Testcontainers run. |
| 2026-12-20 | P1-02/P1-03 (PR maintenance) | feature/p1-backend-skeleton → feature/p1-postgres-compose | #1, #2 | FIX-ONLY | Docker daemon now starts; GitHub was unreachable all session (`git fetch`, `gh` API calls timed out), so no new PR and P1-04 was not started (2-PR limit; PR state taken from tracker). Live-validated the Compose stack for the first time: `docker compose up -d postgres` pulled pinned `pgvector/pgvector:0.8.0-pg16`, healthcheck reached healthy, `CREATE EXTENSION vector` gave pgvector 0.8.0, backend `spring-boot:run` connected through `sentinel-pool`, `/actuator/health` returned 200 UP, 503 DOWN while Postgres was stopped, then UP again; `/swagger-ui.html` returned 302. Found the README-documented `/actuator/info` returning `{}` because Spring Boot only contributes `info.*` when `management.info.env.enabled=true`: enabled it and added `ActuatorInfoEndpointTest`; drift proof (removing the flag) failed with `No value at JSON path "$.app.name"`, restored test passed. Applied the fix on #1 and merged the stack into #2. Local: `cd backend && ./mvnw -q clean verify` PASS (7 tests on #1, 11 on #2, 0 failures); `docker compose config -q` PASS. Push failed (GitHub timeout) → commits local only (98e717d, 6454918, 113be53); no PR comments posted. |
| 2026-12-21 | P1-02/P1-03 (PR maintenance) | feature/p1-backend-skeleton → feature/p1-postgres-compose | #1, #2 | FIX-ONLY | GitHub reachable again (token loaded from the gitignored local `.env.daily`): pushed the 4 unpushed commits from 2026-12-20 on both branches. Both PRs still open/unreviewed with green CI (limit) → FIX-ONLY, no third PR. Closed documented-surface coverage gaps in the open PRs: added `OpenApiEndpointTest` (3 tests: `/v3/api-docs` serves an OpenAPI 3 document, `/swagger-ui.html` redirects to `/swagger-ui/index.html`, Swagger UI HTML served; drift proof `-Dspringdoc.api-docs.enabled=false` → 3 failures); pinned the CI runner to `ubuntu-24.04` and added a `CiWorkflowContractTest` case rejecting `ubuntu-latest` (drift back to `-latest` proven to fail 1 test); extended `LocalInfraConfigContractTest` to 5 tests to lock the pinned `pgvector/pgvector:0.8.0-pg16` image (drift to `:latest` proven to fail) and the `pg_isready` healthcheck with `start_period`; corrected the README claim that backend startup requires Postgres (Hikari connects lazily; only DB-backed features and `/actuator/health` need it). Local: `cd backend && ./mvnw -q clean verify` PASS (11 tests on #1, 17 on #2, 0 failures); `docker compose config -q` PASS. Live CI after push: PR #1 run 50826646666 PASS, PR #2 run 50828889083 PASS. Docker daemon unreachable all session → no live Postgres/Testcontainers run; P1-04 remains blocked. PR comments posted on #1 and #2. |
| 2026-12-22 | P1-02/P1-03 (PR maintenance) | feature/p1-postgres-compose | #2 | FIX-ONLY | Both PRs still open/unreviewed with green CI and no review comments (limit) → FIX-ONLY, no third PR; #1 untouched. Docker daemon was back, and a live probe showed a fresh `postgres-data` volume ends up with only `plpgsql`: the pgvector image ships the extension files but does not install them, so a fresh checkout did not actually deliver PostgreSQL+pgvector (the existing 2026-12-20 volume only had `vector` from a manual `CREATE EXTENSION`). Added `infra/docker/postgres/init/01-enable-pgvector.sql` (`CREATE EXTENSION IF NOT EXISTS vector;`) mounted read-only into `/docker-entrypoint-initdb.d` in `docker-compose.yml`, documented first-init behaviour and the pre-existing-volume caveat in README, and extended `LocalInfraConfigContractTest` (now 7 tests) to assert the read-only mount, the `.sql` script, and the idempotent extension statement (comments stripped before matching). Drift proofs: removing the compose mount failed `composeProvisionsPgvectorOnFirstDatabaseInit` (1 failure); dropping `IF NOT EXISTS` failed `pgvectorInitScriptEnablesVectorExtensionIdempotently` (1 failure); both restored. Live: `docker compose -p sentinel-ai-verify up -d --wait postgres` (fresh volume) reached healthy, `sentinel` DB had `vector 0.8.0`, and the backend connected (`/actuator/health` 200 UP, `/actuator/info` 200, 4 pooled sessions in `pg_stat_activity`); existing volume also started healthy, logged `Skipping initialization`, and still had `vector 0.8.0`. Temporary verify project and containers removed, existing volume kept, no containers left running. Local: `cd backend && ./mvnw -q clean verify` PASS (19 tests, 0 failures, exit 0); `docker compose config -q` PASS. Live CI on `e5c1a45`: run 51113647286 PASS. PR comment posted on #2. |
| 2026-12-23 | P1-02/P1-03 (PR maintenance) | feature/p1-postgres-compose | #2 | FIX-ONLY | Both PRs still open/unreviewed with green CI and no review comments (limit) → FIX-ONLY, no third PR; #1 untouched. Docker daemon unavailable → no live Postgres/Testcontainers run; P1-04 stays blocked. Fixed a real footgun in the P1-03 helper `scripts/run-backend-local.sh`: sourcing `.env` as shell code broke on unquoted spaces/`&`/`;` (exit 127) and executed `$(...)`/backticks (a probe with `DB_PASSWORD=$(touch marker)` created the marker and set an empty password). Replaced it with a data-only Compose-style dotenv parser: `KEY=VALUE`, optional `export`, comments, single quotes literal, double-quote escapes (`\n \r \t \" \\ \$`), `$VAR`/`${VAR}`/`${VAR:-x}`/`${VAR-x}`/`${VAR:?msg}`/`${VAR?msg}`/`${VAR:+x}`/`${VAR+x}`/`$$`, CRLF and no-final-newline input, clear `file:line` errors on malformed entries; it never evaluates shell syntax. Added `LocalRunScriptContractTest` (7 tests) that copies the shipped script into a temp repo with a stub `mvnw`: verifies `.env.example` loading and Maven argument forwarding, literal metacharacters and non-execution of command substitution, quotes/escapes/interpolation/comments/`export`, defaults against parent env and previously defined vars, CRLF/no-final-newline, no-`.env` default profile, and 8 malformed-input errors. Drift proof against the old sourcing script: 5 of 7 tests failed (including the substitution-marker case); restored script → all 7 pass. README now documents the `.env` parsing rules. Local: `cd backend && ./mvnw -q clean verify` PASS (26 tests, 0 failures, exit 0); `docker compose config -q` PASS. Live CI on `e500a36`: run 51385111203 PASS. |
| 2026-12-24 | P1-02/P1-03 (PR maintenance) | feature/p1-postgres-compose | #2 | FIX-ONLY | Both PRs still open/unreviewed with green CI and no review comments (limit) → FIX-ONLY, no third PR; #1 untouched. Docker daemon unavailable → no live Postgres/Testcontainers run; P1-04 stays blocked. Fixed a credential-desync bug in `scripts/run-backend-local.sh`: `docker compose` gives exported shell variables precedence over `.env` (verified with `docker compose config` probes on Compose v2.34.0), but the helper overwrote them, so `DB_PASSWORD=... docker compose up` plus `DB_PASSWORD=... scripts/run-backend-local.sh` with a different `.env` password left the app and DB disagreeing. The helper now snapshots the original process environment before parsing and never exports keys that were already present (even when set to an empty value); `.env` entries are still parsed/validated, `$VAR`/`${VAR...}` references inside `.env` resolve to the environment value (Compose behaviour), duplicate `.env` keys keep last-wins, and a leading UTF-8 BOM is stripped. README and `.env.example` document environment precedence. Added 5 tests to `LocalRunScriptContractTest` (now 12): env-over-.env precedence incl. interpolation and empty values, last-duplicate-wins with and without env override, validation of overridden entries, BOM+CRLF. Drift proof: 4 of the 5 new tests fail against the previous script (BOM case errors `invalid variable name` for the BOM-prefixed key); restored script → all 12 pass. Local: `cd backend && ./mvnw -q clean verify` PASS (31 tests, 0 failures, exit 0); `bash -n scripts/run-backend-local.sh` OK; `docker compose config -q` PASS. Live CI on `7a190a1`: run 51528253206 PASS. |

`Result` is one of: `DONE` · `PARTIAL` · `BLOCKED` · `NO-OP` · `FIX-ONLY`.

---

## 12. Decisions Log  *(append-only)*

| Date | Decision | Reason |
|---|---|---|
| 2026-12-09 | Frontend is **Angular + TypeScript + Bootstrap** (plan originally said React + Vite). | Owner ships Angular in production; keeps the build explainable in interviews. |
| 2026-12-09 | Adopt the stack/patterns in `docs/portfolio-stack.md` wherever the plan leaves a choice. | Reuse patterns the owner has already built and can defend line-by-line (SwitchTo routing, RAG pre-filtering, lifecycle state machines, episodic memory, MCP/A2A, execution tracing, OPA-style auth, DTO projections). |
| 2026-12-09 | Pin **Spring Boot 3.5.16**, **springdoc-openapi 2.8.17**, **Java 21**, Maven Wrapper **3.9.10** (P1-02). | Latest stable 3.5.x line, compatible with Spring AI 1.1.x; reproducible via the wrapper. |
| 2026-12-09 | Plan to use **Spring AI 1.1.8** (introduced in P4-04) and Ollama locally; model choice recorded in P1-07/P4-04. | Spring AI 1.1.x targets the Spring Boot 3.5 line; keeps mock-AI mode model-independent. |
| 2026-12-10 | Local DB image is **`pgvector/pgvector:0.8.0-pg16`**; backend `local` profile is the default and reads `DB_HOST/DB_PORT/DB_NAME/DB_USER/DB_PASSWORD` (defaults match Compose). | Pinned tag for reproducibility; env-var config keeps the same values for Compose and the app without committing a real `.env`. |
| 2026-12-11 | Export `.env` explicitly for shell-run backends via `scripts/run-backend-local.sh`; do not rely on Spring Boot reading `.env`. | Spring Boot has no native `.env` support; sourcing the file avoids credential drift with Compose without a fragile `spring.config.import` path hack or committing secrets. |
| 2026-12-13 | Keep the context-load test's `DataSourceAutoConfiguration` exclusion only while a profile has no datasource (P1-02). On P1-03+ (datasource added) the test loads the real default context and asserts the Postgres datasource wiring, still without connecting. | A disabled datasource made the P1-02-era test vacuous once P1-03 added one; the lazy Hikari pool keeps the test Docker-free while making it verify real configuration. |
| 2026-12-14 | CI uses `actions/checkout@v5` + `actions/setup-java@v5` (Node 24), Temurin Java 21, `./mvnw -B verify`, and a Compose check guarded by `hashFiles('docker-compose.yml') != ''`. | The first live run warned that v4 actions target deprecated Node 20; v5 is the runner-recommended replacement. The guard lets one workflow serve stacked PR #1 (no compose file) and PR #2 (has one). Major action tags are pinned instead of `latest`; the contract test rejects both `@latest` and `@v4`. |
| 2026-12-17 | Maven Wrapper 3.9.10 downloads are verified with `distributionSha256Sum=b917e5e8c9f86a063e621241392f43619f414e68de93c1a6753cd56594cdac40`. | The pinned URL alone does not protect against a compromised download; the checksum was cross-checked against Maven Central's published SHA-512 for the same archive. |
| 2026-12-21 | CI runs on the pinned `ubuntu-24.04` runner image (not `ubuntu-latest`); `CiWorkflowContractTest` rejects `-latest`. | Keep CI reproducible like the pinned Java/Maven/action versions; `ubuntu-latest` is a moving label whose image can change without a PR. |
| 2026-12-22 | Provision pgvector in the local stack through `infra/docker/postgres/init/01-enable-pgvector.sql` mounted read-only into `/docker-entrypoint-initdb.d`, using `CREATE EXTENSION IF NOT EXISTS vector;`. | The `pgvector/pgvector` image only makes the extension available; a fresh Compose volume started with just `plpgsql`. The init script runs once on an empty data directory and is idempotent, so a future Flyway migration (P1-04+) can still run `CREATE EXTENSION IF NOT EXISTS vector` safely. |
| 2026-12-23 | `scripts/run-backend-local.sh` parses `.env` as data (no shell evaluation), supporting Compose-style quoting/escapes, comments, optional `export`, and `$VAR`/`${VAR...}`/`$$` interpolation; malformed input fails with `file:line`. | Sourcing `.env` broke on unquoted spaces/metacharacters and executed `$(...)`/backticks; a controlled parser keeps backend credentials aligned with Compose without running the file as code. |
| 2026-12-24 | In `scripts/run-backend-local.sh`, variables already exported in the process environment (even empty) are never overwritten from `.env`; `.env` references to them resolve to the environment value and a leading UTF-8 BOM is stripped. | `docker compose` resolves service interpolation with shell environment > `.env`; overwriting exported values in the helper desynced the app from the database. Verified against `docker compose config` (v2.34.0) probes for precedence, empty values, duplicates, interpolation and BOM. |
| — | Pin exact Spring Boot / Spring AI / model versions here when chosen in P1-02 and P1-07. | Reproducibility |
