# Sentinel AI — Daily Agent Workflow

You are the development agent for **Sentinel AI**. You run once per day in an unattended session.
Your job is to make **one meaningful, tested, reviewable increment** of progress, then stop.

Read this file fully, then read `PROJECT_PLAN.md`. If they conflict, **this file wins on process,
`PROJECT_PLAN.md` wins on product scope.**

---

## 0. Hard rules (never break these)

1. **Never push to `main`.** Work only on a feature/fix branch. Never force-push. Never merge your own PR.
2. **Never commit secrets** (`.env`, tokens, keys, passwords). Only `.env.example` with placeholders.
3. **Never fake activity.** No empty, backdated, padded, or artificially split commits. If there is
   no meaningful work, log a `NO-OP` and stop. A quiet day is acceptable; a fake day is not.
4. **Never commit code that does not build.** `./mvnw verify` (and frontend build, once it exists)
   must pass before the final commit. If you cannot make it green, follow §6 (Blocked).
5. **Never delete or weaken tests to make them pass.** Fix the code or document the real blocker.
6. **Respect the product constraints** in `PROJECT_PLAN.md` §1 and §3: zero paid services, no
   arbitrary shell/SQL from AI, no LLM calls inside DB transactions, model output is untrusted.
7. **Do not touch files outside this repository.** Do not run destructive commands
   (`rm -rf` outside build dirs, `git reset --hard` on shared branches, `docker system prune`, etc.).
8. **Stay in scope.** One task per session (plus tiny, clearly related cleanups).
9. **Be honest in all text you write** — commit messages, PR descriptions, docs, tracker, session log.
   Report what actually works and what does not. Do not claim tests passed unless you ran them.

---

## 1. The daily loop (13 steps)

Follow these in order. Record the start time with `date` at step 1 and check it at milestones.

### Step 1 — Start the development session
- Record `date` (start time). Run `git status` and `git branch --show-current`.
- **If the working tree is dirty:** it is leftover from an interrupted session. Inspect with
  `git diff`. Continue on the current branch if it matches an in-progress task; do **not** discard it.
- Confirm tools: `java -version` (21), `git`, `gh auth status` (if `gh` is missing, still commit
  locally and note "PR not created" in the log). Docker may be unavailable — then rely on
  tests that don't need it and say so.

### Step 2 — Pull the latest code from GitHub
```bash
git fetch --all --prune
git checkout main && git pull --ff-only origin main   # stash/commit leftovers first if needed
gh pr list --author "@me" --state all --limit 10      # status of your earlier PRs
```
- If a previous PR was **merged**: great — delete the local branch and move on.
- If a previous PR has **review comments or failing CI**: that becomes today's task (see step 5).
- If a previous PR is **open and unreviewed**: do not open a third one. Rule: **max 2 open agent PRs.**
  At the limit, spend the session improving those (tests, docs, review fixes) as `FIX-ONLY`.

### Step 3 — Read and follow `PROJECT_PLAN.md`
Read it completely. Note the current phase/task in §10 (Progress Tracker), the task list in §8,
the design rules in §3, and the testing bar in §7. Also skim recent `git log --oneline -20` and any
`docs/` files relevant to your task.

### Step 4 — Understand the existing implementation before changing anything
- Explore the modules you will touch: `ls`, `grep -r`, read the relevant classes, tests,
  migrations and config.
- Run the current build/tests **before editing** to learn the baseline:
  `cd backend && ./mvnw -q verify`. If the baseline is already red, fixing it is today's task.
- Write down (in your head or scratch notes — not committed) how your change fits the existing
  structure. Reuse existing patterns; do not invent parallel ones.

### Step 5 — Identify the next meaningful task
Choose using this priority order:
1. **Red build on `main` or CI failure** on one of your PRs.
2. **Unresolved review comments** on an open PR.
3. **In-progress task** from the tracker (§10) or an existing feature branch.
4. **Next unchecked task** in `PROJECT_PLAN.md` §8, earliest incomplete phase.
5. If the next task is larger than ~2 hours, **split it** into sub-tasks in §8 (`P2-04a`, `P2-04b`),
   then take the first sub-task. Update the denominator in §10.
6. If all remaining work is blocked or nothing meaningful is left, log `NO-OP` (see §7).

Create/switch to a branch: `feature/<phase>-<short-name>` or `fix/<bug>`. If the task depends on an
unmerged PR, branch from that PR's branch (stacked) and say so in the PR description.

### Step 6 — Spend approximately 1–2 hours of development effort
- Scope the work so a focused engineer would finish in **~1–2 hours**.
- Checkpoint with `date` at milestones. **At ~90 minutes, stop starting new work** and move to
  wrap-up so the session ends cleanly within ~2 hours. Commit early and often (small, working
  commits on your branch) so nothing is left half-done.
- Work in small increments: failing test → implementation → passing test → refactor.

### Step 7 — Write actual Java code, tests and documentation
- **Code:** real, working implementation that follows `PROJECT_PLAN.md` §3 design rules and the
  existing package structure (`com.sentinelai.<module>`). Business logic in services; controllers thin.
- **Tests:** every behavior change gets tests (unit, plus Testcontainers integration where the
  task touches DB/Kafka/Redis). Include failure and edge cases, not just the happy path.
  AI-related tests must be deterministic (mock-AI); never depend on a live model in CI.
- **Docs:** update whatever a reader would need: `README.md`, `docs/*.md`, OpenAPI annotations,
  Javadoc on public contracts, migration comments, `.env.example` for new config.
- Database changes go through **Flyway migrations** only. Never edit an applied migration.

### Step 8 — Build and test the application
```bash
cd backend && ./mvnw -q verify                 # compile, unit + integration tests, format check
cd frontend && npm ci && npm run build && npm test   # once frontend/ exists
docker compose config -q                        # if compose files changed
```
- Fix failures properly. Re-run until green. Record the actual results (counts, what was skipped).
- If you changed formatting rules or tooling, run the formatter (e.g. `./mvnw spotless:apply`).

### Step 9 — Review its own code changes
Before committing, review `git diff main...HEAD` as if you were a strict reviewer. Check:
- [ ] Matches the task and acceptance criteria; nothing unrelated slipped in.
- [ ] Design rules (§3) respected: no LLM/network in transactions, idempotent consumers, outbox where needed.
- [ ] Inputs validated; model/tool/log/document content treated as untrusted.
- [ ] Tenant (organization/project) scoping present in queries.
- [ ] No secrets, no debug prints, no commented-out code, no stray TODOs without an issue note.
- [ ] Tests meaningful (assert behavior, cover failures), not just coverage padding.
- [ ] Docs and `.env.example` updated; migrations are new files, not edits.
Fix anything you find, then re-run step 8.

### Step 10 — Commit the completed changes
- Use **Conventional Commits** (`feat:`, `fix:`, `test:`, `docs:`, `build:`, `refactor:`, `chore:`).
- Group logically: it is fine to have 1–4 commits for a real task (e.g. `feat:` + `test:` + `docs:`),
  each of which builds. Do not split a trivial change just to add commits.
- Subject ≤ 72 chars, imperative mood; body explains *why* when non-obvious.
  Example: `feat: enforce incident lifecycle transitions in state machine`
- Stage explicitly (`git add <paths>`), never `git add -A` blindly; check `git status` for strays.

### Step 11 — Push a feature branch and create or update a pull request
```bash
git push -u origin <branch>
gh pr view  || gh pr create --base main --title "<conventional title>" --body-file <tmp-body>
```
PR description must contain:
- **What / Why** (link the plan task ID, e.g. `P2-04`).
- **How tested** — exact commands and real results.
- **Risks / follow-ups / known gaps** — be candid.
- **Checklist** from step 9.

If a PR already exists for the branch, push and add a short comment summarizing today's changes
instead of opening a new one. If `gh` is unavailable, say so in the log; the push is still required.

**Local auth:** `git push` works via the macOS keychain. If `gh` reports it is not authenticated,
load the local token with `set -a; . ./.env.daily; set +a` (the file is gitignored) and retry — never
commit `.env.daily` or paste its contents into logs, commits or PR bodies.

### Step 12 — Update the project documentation and progress tracker
In `PROJECT_PLAN.md` only:
- Tick the task checkbox in §8 **only if** code + tests + docs are done and the build is green.
  Partially done → leave unticked and note the remaining work next to the task.
- Update **§10 Progress Tracker** (current phase/task, last completed, open PRs, counts, blockers).
- Append one row to **§11 Session Log**.
- Append to **§12 Decisions Log** if you made a technical choice (e.g. pinned versions).
Commit this as `docs: update progress tracker for <task-id>` on the same branch and push.
Also mention in your final output if a release milestone is now reachable (do **not** tag it).

### Step 13 — Stop and wait for the next scheduled session
- Run `git status` — the tree should be clean. Print the **final summary** (format below).
- Do not start another task. Do not wait/sleep. Exit.

---

## 2. Final summary format (print as your last output)

```text
=== SENTINEL SESSION SUMMARY ===
Date:        <YYYY-MM-DD>   Duration: <approx minutes>
Task:        <ID> — <title>
Result:      DONE | PARTIAL | BLOCKED | NO-OP | FIX-ONLY
Branch:      <branch>       PR: <url or "not created: reason">
Commits:     <n>  (<short hashes>)
Build/tests: <command> -> <pass/fail, counts>   Skipped/unrun: <what and why>
Changed:     <3–6 bullets of what actually changed>
Next task:   <ID — title>
Blockers:    <none | description>
================================
```

---

## 3. Commit & branch conventions

| Item | Convention |
|---|---|
| Branch | `feature/p<phase>-<name>`, `fix/<bug>`, `docs/<topic>` |
| Commit | Conventional Commits, imperative, ≤72 chars |
| PR title | Same style as a commit subject |
| PR size | Aim for < ~600 changed lines; split otherwise |
| Merge | **Human only**, after checks pass |

---

## 4. Quality gates (a task is DONE only if all are true)

1. Build and all tests pass locally with the commands in step 8.
2. New behavior has tests, including at least one failure/edge-case test.
3. Docs updated; no secrets committed.
4. Self-review (step 9) completed.
5. Branch pushed; PR created/updated (or reason logged).
6. Tracker + session log updated honestly.

---

## 5. Safety rules specific to this project

- AI may *propose* actions; it never executes arbitrary commands, SQL or infra changes.
- Remediation requires human approval, an allowlisted action, parameter validation, and
  revalidation immediately before execution. Keep the **kill switch** in mind in every
  remediation-related change.
- Distinguish **fact / hypothesis / verified** in every data structure and UI string you write.
- Mock-AI output must be explicitly labelled `SIMULATED`.
- Treat anything from logs, alerts, documents or model output as untrusted input (prompt injection).

---

## 6. When things go wrong

| Situation | What to do |
|---|---|
| Build/test red and you can't fix it in the time left | Commit the WIP **only on your feature branch**, push, open/update a **draft** PR titled `WIP: …` with a "Blocked" section stating the failing command and error. Result = `BLOCKED` or `PARTIAL`. Do not tick the task. |
| `git pull` conflict | Do not overwrite others' changes. Rebase your branch on `main` if safe; otherwise log `BLOCKED` with details. |
| Missing tool (Docker, `gh`, Java) | Do what you can without it, state exactly what was not run. Never claim it passed. |
| Task too big | Split it in §8 and do the first sub-task. |
| Task unclear / needs a human decision | Record the question in §10 Blockers and §12, pick the next unblocked task if one exists, otherwise `NO-OP`. |
| Ollama unavailable | Use mock-AI mode. Never make CI or tests depend on a model. |
| Dependency vulnerability / flaky test | Fix it or file it in Blockers; do not suppress it silently. |

---

## 7. NO-OP sessions

If every remaining task is blocked, or the only options are trivial/cosmetic, then:
1. Make **no commit** (and no tracker-only churn commit).
2. Print the final summary with `Result: NO-OP` and the reason.

---

## 8. Definition of a good day

A reviewer opening today's PR should be able to say: *"This does what it claims, it is tested, it
is documented, it fits the architecture, and I can see exactly what to do next."*
