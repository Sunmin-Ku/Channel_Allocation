# Channel Allocation · build direction

This is the single plan for the remaining work; the open items are in the table below. **Why** each choice was made lives in [DECISIONS.md](../DECISIONS.md); **what has been proven** lives in [VERIFICATION.md](VERIFICATION.md). When the three disagree, update the other two to match this file and DECISIONS.md.

**Current state (December 13).** The live reviewer site runs backend build `aa54599db9`, which includes the OR-Tools cost optimizer: on AWS the assistant returned 38 transfers, 100% fulfillment and $6,457,117. The earlier walkthrough release `1069b7b` is recorded in [the release record](VERIFICATION.md#executive-walkthrough-release--december-13). The Git commit behind `aa54599db9` still needs to be recorded (item D).

| Done and verified | Open before submission |
|---|---|
| Portfolio, eight-week simulation, capacity checks | **A.** Re-extract a changed starter message file: background extraction of only new or changed texts, so rules activate without repackaging; test with one reworded message |
| Typed rules with citations, supersession and conflicts | **B.** Zero-grace promotion alerts on the first screen (SKU, DC, week, shortage, link to waterfall), and promotion weeks read from the promo calendar instead of fixed in code |
| Reviewer "Add ops message" panel with live extraction | **C.** Daily EBS snapshot policy, restore script through SSM, one tested restore |
| Versioned server drafts, approval ledger, expedited sign-off | **D.** Redeploy after A and B; tag the release and record its commit and backend build here and in VERIFICATION.md |
| Assistant on Sonnet 5.5 calling Java tools | |
| CI (Java, PostgreSQL, Playwright, ECR via OIDC), EC2, CloudFront login, origin lock | |

Order: A first (reviewers may test reworded messages), then B, then D. C can run in parallel. The steps, discrepancy register and diagrams below are the original build direction from December 12, kept as history.

## Original build order (history)

```mermaid
flowchart LR
    S0["0 · Push + CI"] --> S1["1 · Boot 4 + Claude"]
    S1 --> S2["2 · Rules"]
    S2 --> S3["3 · Drafts + ledger"]
    S2 --> S4["4 · Copilot"]
    S3 --> S4
    S0 --> S5["5 · AWS"]
    S3 --> S6["6 · Docs + walkthrough"]
    S4 --> S6
    S5 --> S6
```

First connect one browser action to Java, a stored message and a live model. Deploy that path early, then deepen rules, drafts and approvals. Steps 2 and 3 are the critical path. Step 5 is the only large piece that can run on its own once step 0 is done.

## Steps

| Step | Work | Done when | Fixes |
|---|---|---|---|
| 0 | Commit and push `main`; confirm GitHub Actions passes | Commit visible on GitHub, CI green, reviewer access confirmed | D7 |
| 1 | **Spring Boot 4 + Claude foundation.** Upgrade Spring Boot 3.5 → 4 and Spring AI 1.1.8 → 2.x; all 15 Java and 2 browser tests pass again. Replace the OpenAI starter with the Anthropic starter. Model `claude-sonnet-5-5`, effort `high`, no temperature/top-p/top-k, adaptive thinking left on. Read `ANTHROPIC_API_KEY`; pass it and `AI_CHAT_MODEL` through Compose instead of hardcoding `none`. Create the `ai` package | Tests green on Boot 4; one live Claude call returns a schema-valid structured result in an integration test that is skipped when no key is set | D1, D2, D14, D17, D19 |
| 2 | **Rules Java can enforce.** Typed rule types (transfer lane cap, expedited spend approval threshold, PO/port lock, billing change, advisory). Extraction runs saved per message-set hash + prompt version + model, run in the background, never at startup. Supersession by matching scope with the precedence layers and the three "latest" rules in DECISIONS.md. "Add ops message" endpoint and panel. Java enforces rules plus the dock, pallet and zero-grace decisions. Hand-labeled evaluation set run repeatedly for consistency | All 240 messages extracted with `msg_id` citations; a reworded message, a superseding revision, a lane cap and an approval threshold each tested; `MSG-014`/`MSG-168` case: 650 standard passes, 651 standard flagged citing `MSG-168`, 651 expedited not capped; a same-scope pair with no link and no clear order is flagged as a conflict; a message contradicting fixed policy is stored as a conflict, not applied; extraction calls equal distinct texts (44 for the starter feed) and every copy of a repeated chatter text yields no rule; an import test confirms PO twins both count toward inbound; baseline recomputed with rules applied; repeated evaluation runs agree | D3, D4, D8, D9, D10, D15 |
| 3 | **Server drafts and approval ledger.** Drafts stored on the server by version (server is the source of truth). Update the Playwright "restored local draft" test to check server restore after reload, and add an approve → reload → reopen browser test. Approval revalidates the exact draft and rule-set version in one transaction, uses an idempotency key, asks for an executive sign-off note when a threshold is crossed, records reviewer name, actions, ship/arrival weeks, fees, savings and citations | Approve → restart → reopen shows the same record; stale version rejected; duplicate approval returns the first result | D5, D6 |
| 4 | **Copilot.** Chat in every view, calling the same Java services as the editor: simulate, history lookup, rule lookup with citations, apply to draft, draft a leadership note. Replies stream | A recommendation is simulated, applied to the draft and explained with citations; a leadership note is drafted; manual planning works with the AI key removed | D18 |
| 5 | **AWS** (parallel after step 0). CI runs a **browser-test job** that is a required gate: build the backend JAR, start it and the Next.js production server, install Chromium (`npx playwright install --with-deps chromium`), run `npm run test:e2e` against `http://127.0.0.1:3000`, and upload the Playwright trace on failure. `playwright.config.ts` has no `webServer`, so the job must start both servers and wait for `/actuator/health` and the page to respond. Images are built only after Java, PostgreSQL and browser tests pass. CI builds images and pushes to ECR through a GitHub OIDC role; frontend image built with `BACKEND_URL=http://backend:8080`; backend tests run against a PostgreSQL service in CI. EC2 t3.medium; encrypted data volume kept on termination; daily snapshots; SSM Parameter Store and Session Manager; no port 22. CloudFront with basic-auth function, `/api/*` not cached, secret origin header, raised timeouts for chat; security group admits only CloudFront | CI shows the browser-test job passing and image builds depending on it; live URL works through the login; the server's IP is refused; requests without the origin header are rejected; restart keeps data; one snapshot restore test passes | D6, D11, D12, D13, D18 |
| 6 | **Docs and walkthrough.** README public URLs (`/` and `/api/portfolio`), login delivery, config table; VERIFICATION evidence; reviewer flow shortage → simulation → sign-off → reopen | A reviewer can follow the README from a clean checkout and the live URL | D16 |

## If the deadline is at risk

Keep the live reviewer path, eight-week accounting and approval evidence first. Use these fallbacks in order, and record each one used in VERIFICATION.md.

1. Use an owner-only server environment file if Parameter Store provisioning stalls.
2. Build on EC2 if CI image publishing stalls and the host has enough memory.
3. Take and restore one manual encrypted snapshot before automating daily snapshots.
4. Preserve reviewer authentication and origin isolation. If the secret header is unavailable, keep the demo private until origin access is verified.
5. Prioritize a verified binding rule with citations. Mark remaining rules as advisory and keep approval blocked wherever a binding rule is unresolved.

## Discrepancy register

Found in the review on Dec 12 between the code, the docs and the brief. Each row is closed by the step shown.

| # | Discrepancy | Resolution | Step |
|---|---|---|---|
| D1 | `compose.yml` hardcodes `AI_CHAT_MODEL: none` and passes no key | Pass `AI_CHAT_MODEL` and `ANTHROPIC_API_KEY` through | 1 |
| D2 | Key stored as `API_KEY`; app read `OPENAI_API_KEY` | Claude Sonnet 5.5; read `ANTHROPIC_API_KEY` | 1 |
| D3 | Extracted rules had no way to change the simulation | Typed rule types enforced by Java | 2 |
| D4 | No way for reviewers to submit new messages | "Add ops message" endpoint and panel | 2 |
| D5 | Drafts only in browser storage | Server-side versioned drafts | 3 |
| D6 | "Java authorizes approval" had no mechanism | CloudFront secret origin header + reviewer name on approval | 3, 5 |
| D7 | Nothing pushed to GitHub | Push first | 0 |
| D8 | Dock capacity loaded but unused | Hard limit on transfer units only | 2 |
| D9 | Pallet capacity loaded but unused | Headroom check against non-modeled stock | 2 |
| D10 | Zero-grace promotions ignored | Top-priority risk alerts, no fee change | 2 |
| D11 | CI does not build images, run PostgreSQL or browser tests | Required Playwright job against the real Java API; PostgreSQL service; image build + ECR push via OIDC only after all tests pass | 5 |
| D12 | Next.js fixes `BACKEND_URL` at build time | Build arg in CI image build | 5 |
| D13 | Brief asks for public frontend and backend URLs | README lists `/` and `/api/portfolio` | 6 |
| D14 | Docs list an `ai` module that does not exist | Create it | 1 |
| D15 | "Typed domain projections" stored in DB was inaccurate | Reworded; typed tables for rules, drafts, ledger | 2 |
| D16 | BUILD_PLAN, VERIFICATION, README out of step | This file is the single direction | 6 |
| D17 | Default model `gpt-4o-mini` | `claude-sonnet-5-5`, effort `high` | 1 |
| D18 | Copilot turns can exceed CloudFront/Next.js 30-second timeouts | Streamed replies, raised timeouts | 4, 5 |
| D19 | Spring AI 1.1.8 sends temperature 0.8, which Sonnet 5.5 rejects | Spring Boot 4 + Spring AI 2.x | 1 |

## Code → release

```mermaid
flowchart LR
    L["✓ Local tests + commit"] --> P["Push"]
    P --> J["Java · Maven verify + PostgreSQL"]
    P --> N["Next.js · typecheck + build"]
    J --> B["Browser tests · Playwright vs real Java API"]
    N --> B
    B --> I["Build images"]
    I --> E["Push to ECR (OIDC)"]
    E --> A["EC2 pulls + Compose up"]
    A --> S["Check live app via CloudFront + restart + restore"]
    S --> U["Record URLs in README"]
```

<details>
<summary>Evidence and milestone history</summary>

| Date | Evidence | Outcome |
|---|---|---|
| Dec 12 | Local commit `2412ad9` and [verification record](VERIFICATION.md) | First runnable workbench. Java tests, TypeScript, production build and browser checks passed. |
| Dec 12 | AWS STS and EC2 discovery checks | Project credentials authenticated and EC2 region discovery succeeded. Deployment remains open. |
| Dec 12 | [Data decision](../DECISIONS.md) | Coastal W31 retains 40 missing sell-out values. The like-for-like comparison uses 80 reporting SKUs. |
| Dec 12 | Architecture and consistency review | AWS design settled (PostgreSQL in Compose, CloudFront login, SSM, snapshots); 19 discrepancies recorded above; AI set to Claude Sonnet 5.5 at effort `high` on Spring AI 2.x. |

Repository: [Sunmin-Ku/Channel_Allocation](https://github.com/Sunmin-Ku/Channel_Allocation).

</details>

**Update at each checkpoint:** move the step on the board, close its discrepancy rows, and record a commit, test result or live URL in the history.
