# Contributing to Sentinel AI

Thanks for your interest. This project is built incrementally by a daily autonomous agent under human
review, so the conventions below keep history honest and reviews tractable.

## Ground rules

- **Never push to `main`.** Work on a feature/fix branch and open a pull request; a human merges.
- **Never commit secrets.** Use `.env.example` with placeholders only. Real `.env` files stay untracked.
- **Don't commit a red build.** `./mvnw verify` (and the frontend build, once it exists) must pass before the final commit.
- **Don't weaken tests** to make them pass — fix the code or document the real blocker.
- **Authentic history.** No empty, backdated, or artificially split commits.

## Branch naming

`feature/p<phase>-<short-name>` (e.g. `feature/p2-incident-lifecycle`), `fix/<bug>`, or `docs/<topic>`.

## Commit messages

[Conventional Commits](https://www.conventionalcommits.org/), imperative mood, subject ≤ 72 chars:

```
feat: enforce incident lifecycle transitions in state machine
test: cover illegal transition cases
docs: update progress tracker for P2-04
```

Group logic: it is fine to have 1–4 commits for a real task (e.g. `feat:` + `test:` + `docs:`), each of
which builds.

## Before opening a PR

```bash
cd backend && ./mvnw -q verify
cd frontend && npm ci && npm run build && npm test   # once frontend/ exists
docker compose config -q                        # if compose files changed
```

Then self-review `git diff main...HEAD` for scope, design rules, no secrets/debug prints, meaningful tests,
and updated docs. See `AGENT_DAILY_WORKFLOW.md` §9 for the full checklist.

## Design rules

See `PROJECT_PLAN.md` §3 and the stack/pattern preferences in `docs/portfolio-stack.md`. In short: business
logic in services, no LLM/network calls inside DB transactions, idempotent consumers, outbox for consistency,
untrusted model output, server-side tool-argument validation, human approval before sensitive actions,
correlation IDs end-to-end.

## Reporting issues

Open a GitHub issue with steps to reproduce, expected vs. actual, and relevant logs (redact secrets).
