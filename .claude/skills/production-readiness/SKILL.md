---
name: production-readiness
description: Keep PRODUCTION_READINESS.md (the FinLog backend's pre-production checklist) up to date. Use when an issue, bug, risk or gap is found (logs, test failures, Schemathesis, code review, deploy problems), when something on the checklist gets fixed, or when asked about launch readiness or "what is left before production".
---

# Production readiness tracker

`PRODUCTION_READINESS.md` at the repo root is the single list of what must be true before FinLog goes to
production. It is the source of truth: do not keep a second list in chat, docs or memory.

## When to use it

- **You find a problem** (an exception in logs, a failing or newly-needed test, a Schemathesis or review finding, a
  deploy surprise, a security or cost risk): add a row before or while you fix it.
- **You fix or verify something on the list**: change its status and put the evidence on the row.
- **The user asks** what's left, whether it's ready, or what to do next: read the file and answer from it.

## How to update it

1. Read `PRODUCTION_READINESS.md` first. Check whether the issue is already a row; update that row instead of adding a duplicate.
2. Tags: `DONE` (fixed *and verified*, with evidence), `PARTIAL` (say what is done and what is open), `TODO`,
   `BLOCKED` (name what it waits on), `WONTFIX` (say why and who decided).
3. Put new items in the right table: **Fix before launch** (launch would break or be unsafe), **Strongly recommended**,
   or **Operations**. Number new rows by continuing the sequence; never renumber existing rows, because people refer to them.
4. Issues found and fixed within one working session go in **Found during review, fixed** with where they were found and the fix.
   Noise that is not a bug (scanner logs, tool limitations) goes in **Known, not a bug**, with the reason.
5. Every row has one line of evidence: a test name, a command, a log line or a file. No evidence means it is not `DONE`.
6. Update the "Last reviewed" line (date, passing test count) and add a line to **Log of changes**.

## Rules

- Never mark an item `DONE` from reasoning alone. Run the test or the check, then record it. If it could not be run
  (no Docker, no key, no staging), say so and keep it `PARTIAL` or `TODO`.
- Do not delete rows when they are done; they are the history. Only `WONTFIX` rows need a reason.
- Do not put secrets, real keys, customer data or personal details in the file. Refer to them ("the Resend key in `.env.example`").
- Keep rows short. Detail belongs in `docs/IMPLEMENTATION.md`; the tracker only says what, status and evidence.
- Tests are `./mvnw -B test` (needs Docker for the Testcontainers integration tests). Count results from
  `target/surefire-reports/*.txt`; the Maven console output is colour-coded and hard to grep.
- Contract check: Schemathesis against `openapi.yml` with a throwaway Postgres. Exclude `DELETE /account`,
  `POST /auth/password` and `POST /auth/google`, and use a copy of the spec with `"on"` quoted until `openapi.yml` is fixed (item 14).
