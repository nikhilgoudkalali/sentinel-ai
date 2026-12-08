# Portfolio Stack & Implementation Preferences

> **Audience:** the daily development agent.
> **Purpose:** Sentinel AI should be built with the same stack and patterns Nikhil Goud Kalali
> already ships in production (see <https://nikhilgoudkalali.github.io/portfolio/>), so every
> design decision is something he can explain line-by-line in an interview.
> **Rule:** product scope comes from `PROJECT_PLAN.md`; *how* we implement it should prefer the
> choices and patterns below. If a plan detail conflicts with this file, record the trade-off in
> `PROJECT_PLAN.md` §12 Decisions Log and prefer this file unless it breaks a non-negotiable
> constraint (zero paid services, mock-AI, no arbitrary shell/SQL, untrusted model output).

---

## 1. Languages & backend

| Area | Use | Notes |
|---|---|---|
| Language | **Java 21** | Matches the plan and his day job. |
| Framework | **Spring Boot** (Spring MVC, not WebFlux) | He ships Spring MVC. |
| AI | **Spring AI** + Ollama behind a profile | Mock-AI implementation stays the default for CI. |
| Persistence | **Spring Data JPA / Hibernate** | Repository + service layering. Use **DTO projections** for list/read endpoints so the API never serialises relations the UI does not render (a refactor he actually led). |
| SQL | JPA for writes; **explicit SQL/`@Query`** where it reads better | PostgreSQL primary (familiar); write standard SQL, avoid MySQL-only syntax so knowledge transfers. |
| Security | **Spring Security + JWT validation** | Validate tokens + authorise on claims. Do not build token issuance/refresh (out of scope, like his job). |
| API | REST + **Springdoc OpenAPI** annotations on every controller | |
| Build | **Maven Wrapper** (`./mvnw`) | He uses Maven/Gradle; Maven is the plan default. |
| Tests | **JUnit 5 + Mockito + Testcontainers** | Plus Postman collections for manual API checks. |

## 2. Frontend — Angular, not React

> Non-negotiable preference: **Angular + TypeScript + Bootstrap**.

- Scaffold with the Angular CLI (`frontend/`), standalone components, typed services for the REST client.
- Use **Bootstrap** for layout/styling (he ships Bootstrap, not a heavy component library).
- Do **not** introduce React/Vite. If the plan says "React + TypeScript (Vite)", Angular wins here and
  the deviation is recorded in §12.

## 3. Agentic-AI patterns to reuse (the interview highlights)

Build Sentinel's investigation/remediation engine using the same patterns he built at work:

1. **Explicit state machine orchestration, never free-form recursion.**
   - Orchestrator advances through named states; each step is persisted so it can resume after restart.
   - Agent-to-agent hand-off uses a **`SwitchTo<agent>` style routing tool**: one dedicated tool per
     sub-agent, generated at runtime, that returns control to the caller — not a shared mega-tool and
     not keyword matching. Routing is model judgement over a narrow tool description.

2. **RAG pre-filtering with top-k + bypass.**
   - When a step can choose among many tools/sources, embed the request, similarity-search a local
     vector store (pgvector), and pass only the **top-k (default 5, configurable)** candidates to the model.
   - Provide an **"exclude from RAG" / always-visible** flag for critical sources that must always be included.

3. **Lifecycle & versioning state machines.**
   - Reuse the `DRAFT → WAITING_FOR_APPROVAL → APPROVED / REJECTED → ACTIVE → RETIRED` shape for the
     **remediation proposal/approval** flow. Immutable "active" version; changes create a new draft; the
     approver's remark is stored; validity windows (start/end) are enforced in code, not the UI.
   - The **incident** lifecycle (`OPEN → ACKNOWLEDGED → INVESTIGATING → MITIGATING → RESOLVED → CLOSED`,
     plus `ESCALATED`) stays a single pure, exhaustively unit-tested class.

4. **Episodic memory over past incidents.**
   - Summarise the **last 5** related past incidents / conversations and append the summary to the
     investigation prompt for continuity. Summary, not full transcript; bounded prompt growth; graceful
     fallback when fewer than 5 exist.

5. **Dynamic variable injection.**
   - Prompt/tool templates support `{variableName}` placeholders (e.g. `{serviceId}`, `{incidentId}`,
     `{timeWindow}`) filled at invocation time. One template, many contexts — no forked copies.

6. **MCP + A2A integration points.**
   - Expose read-only evidence tools via an **MCP** server/adapter (STDIO + SSE), validated and rate-limited.
   - Model peer-agent delegation on **A2A v0.3** concepts (agent cards, state-transition history) where the
     plan calls for multi-agent coordination; keep it simple and local.

7. **Execution-trace observability.**
   - For every `AgentExecution`, record **per-step timing, token/cost estimate, and provenance**
     (which source/tool produced which finding). Surface it in a trace view.

## 4. Safety patterns (mirror his platform governance)

- **OPA-style policy authorization** for sensitive actions (approve/reject remediation) in addition to Spring Security roles.
- **Human confirmation / approval gate** before any remediation executes; re-validate parameters and approval freshness immediately before execution.
- **Immutable audit log** for every state change and action.
- **Credential-isolated adapters** for any integration (no secrets shared with agents or logs).
- **Global kill switch** disables all remediation execution.

## 5. Data & infrastructure

- **PostgreSQL + pgvector** (Docker Compose) for core data and local vector search — zero paid services, and he is familiar with Postgres. The pgvector piece is the local, free stand-in for the vector stores he uses at work.
- **Redis** only where justified (rate limiting / ephemeral state).
- **Kafka** for async work; **outbox pattern** for DB-write + event consistency; **idempotent consumers**.

## 6. Tooling he uses

Docker, Maven, GitHub Actions, JUnit/Mockito, Postman, Claude AI / agentic CLIs. Prefer these in docs
and CI examples.

---

## Quick mapping: Sentinel phase → his pattern

| Sentinel phase | Reuse from portfolio |
|---|---|
| P2 Incident lifecycle | State machine + audit log + RBAC (JWT claims) |
| P2 REST list endpoints | DTO projections |
| P3 Alerting / Kafka | Idempotent consumers, outbox, retries/DLT |
| P4 Investigation engine | SwitchTo-style orchestration, execution-trace observability, episodic memory |
| P4/P5 RAG | Embeddings + top-k pre-filter + "exclude from RAG" bypass |
| P5 MCP | Read-only MCP tools, validated + rate-limited |
| P6 Remediation | Lifecycle/versioning + approval gate + OPA-style auth + kill switch |
| P7 Frontend | Angular + TypeScript + Bootstrap |
