# Verification record

## Local environment

macOS ARM64; project-local Java 21.0.13.1, Maven 3.9.11, Node.js 22.24.0. Tool archives were downloaded from official sources and checksums verified. Spring Boot 3.5.16 / Spring AI 1.1.8, Next.js 16.5.1 / React 19.3.1. Exact frontend dependency versions are locked in package-lock.json.

## Verified on 2026-12-12

- Java pure-engine tests: hand-calculated eight-week scenarios, standard arrival lag, same-week circular transfer rejection, aggregate outbound validation, terminal in-transit stock, zero-demand WOS, promo penalties, PO volume accounting and port-lock precedence.
- Import test: 76,267 source records, complete 120 × 5 × 8 planning grid, all 7,702 PO lines reconciled, deterministic snapshot hash, row-by-row baseline inventory conservation.
- Application integration: manual planning starts without any provider key, JDBC import does not duplicate records, stale snapshots return 409, physically impossible transfers return 422, missing-feed denominators are correct.
- Frontend TypeScript and production build.
- Both Playwright browser tests pass against the real Java API, not mock data: valid simulation, stale-result invalidation, impossible-action rejection, local draft restoration, filters, history, AI-unavailable panel, and 390px phone-width overflow. Desktop and mobile screenshots were inspected. See `frontend/tests/workbench.spec.ts`.

The project-local default AWS profile successfully called STS GetCallerIdentity and EC2 DescribeAvailabilityZones in us-east-1 on December 12. These read checks establish identity and EC2 discovery access. Resource creation permissions remain unverified.

The full local verification was rerun before the initial milestone commit: all 15 Java tests, TypeScript, production build and both Playwright tests passed. Browser tests used port 3001 because an existing process occupied port 3000. Candidate tracked files were also checked for the local credential value without printing it; no matches were found.

## Measured preliminary baseline

Snapshot `f32fdace46c146f8759db7c7e12cdeb5f6936aabf4e28891e34e5dbf47d14689`, engine 1.0.0:

| Component | USD |
|---|---:|
| Lost gross margin | 896,500.00 |
| Compliance fees | 131,520.00 |
| Freight / PO adjustment fees | 0.00 |
| Base holding | 6,468,157.00 |
| Overflow | 111,840.00 |
| Total | 7,608,017.00 |

2,920 unfilled units; 99.1424% aggregate fill rate; 12 of 40 DC-weeks have a stockout; 8 of 40 have overflow. These are computed from the supplied structured files under the documented DC-level SLA assumption. They are not final policy-complete results: operational-message rules and billing revisions have not yet been applied.

## Not yet verified or implemented

- Live LLM extraction, supersession resolution, carrier/finance constraints, physical-capacity interpretation and cited chat tools.
- Server-side draft persistence, final approval/idempotency ledger, reviewer authorization.
- PostgreSQL container integration and AWS deployment, restart recovery on AWS, public URLs.
- GitHub-hosted CI: pending the first push. Remote and repository-local author are configured; the initial remote advertised no refs.
- Credential location checked locally: `.agents/skills/apikey.env`, variable `API_KEY`. `git check-ignore -v` confirms the `.agents/` rule excludes it; no credential value was printed. It is an Anthropic Claude API key; the app will read it as `ANTHROPIC_API_KEY` after build step 1.
- Spring Boot 4 / Spring AI 2.x upgrade and a live `claude-sonnet-5-5` call (build step 1).
- Typed rule enforcement, dock/pallet/zero-grace checks and the "Add ops message" flow (build step 2).
- CloudFront login and secret origin header, origin refusal of direct requests, streamed chat within timeouts, and one snapshot restore test (build step 5).

Dockerfiles and Compose are setup artifacts, not evidence of a successful cloud deployment.

## Boot 4 and first live message review

All 15 existing Java tests passed on Spring Boot 4.0.10 and Spring AI 2.0.3. A separate opt-in test retrieved a synthetic message from a test database, called Sonnet 5.5 at high effort, parsed schema-constrained output and verified its quotation against the source. Full-dataset extraction and enforcement remain pending.
Both Playwright browser scenarios passed locally against the upgraded API and production frontend build.
