# Delivery checkpoints — Saturday, December 12, 2026

Objective: build today; Sunday is for independent verification. Status reflects actual checks, not projected completion.

| Milestone | Acceptance | Status |
|---|---|---|
| 1. Foundation | Decisions, app structure, toolchains, build checks, initial Git commit | Complete; foundation, data and UI verified together for the initial milestone |
| 2. Data and baseline | Java imports all files; reconciliation and baseline tests pass | Complete for structured-file policies; ops adjustments pending |
| 3. Scenario engine | Transfers and PO changes cascade; invariant and financial tests pass | Core complete; carrier, finance and capacity rules pending |
| 4. Workbench and ledger | Portfolio, drill-down, history, draft/approve/reopen workflow | Local workbench complete; server drafts/approval ledger pending |
| 5. AI | Real extraction, revisions, cited tool calling and outage behavior | Pending provider setup and implementation |
| 6. AWS and submission | Public URLs, persistent records, clean setup, final checks | Deployment scaffolding only; AWS identity and EC2 read access verified in us-east-1; deployment pending |

## Verification

15 Java tests pass (pure engine, full data import, Spring/JDBC/API integration). Frontend production build and TypeScript checks pass. Both Playwright browser tests pass against the real API, including desktop/mobile layout and draft restoration; see `VERIFICATION.md` and `frontend/tests/workbench.spec.ts`.

## Next implementation order

1. Foundation/data/UI verification passed again on December 12: 15 Java tests, TypeScript, production build and both real-API browser tests. Preserve this as the initial milestone.
2. Verify one real provider call. AWS STS and EC2 read checks passed on December 12.
3. Extract all operational messages, validate scoped revisions, and implement the resulting hard caps/finance/billing constraints. Resolve capacity semantics using the full source record set.
4. Add database-backed drafts and transactional, idempotent, version-bound approvals; test duplicate and stale approvals.
5. Wire the persistent copilot to the same Java services, with deadlines, bounded retries, provider isolation and explicit degraded states.
6. Verify PostgreSQL, deploy both apps to AWS with protected reviewer access, test restart persistence and complete README URLs.

## External dependencies

GitHub remote is `https://github.com/Sunmin-Ku/Channel_Allocation.git`; repository-local author is `sunmin-ku <chrisksm4252@gmail.com>`. Initial remote inspection advertised no refs; local `main` had no commits. The ignored credential file is `.agents/skills/apikey.env` and defines `API_KEY`; this generic variable does not establish the provider. Provider compatibility and a live call remain unverified. No secret values belong in this file.

Commit after coherent verified changes; push at meaningful milestones and before work-session breaks. No required capability is silently dropped. The remaining items above are still required for submission.
