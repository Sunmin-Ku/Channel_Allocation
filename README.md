# Channel Allocation Workbench

An internal planning workbench for a US appliance manufacturer: inspect regional shortages and excess stock, simulate transfers and factory-order changes across W34–W41, compare eight-week cost against doing nothing, and retain approved plans with their rationale.

**Reviewer demo** — [Open the planner](https://d2hw8ks5ny3das.cloudfront.net/) or [inspect the portfolio API](https://d2hw8ks5ny3das.cloudfront.net/api/portfolio). Use the reviewer login supplied separately. The same login protects the page and API.

**Find the lowest-cost full-service transfer plan.** Choose **How can we reach 100% fulfillment?**, or **Compare fulfillment plans** with a draft open. For a portfolio-wide question, Java uses the forecast, adjusted receipts, freight rates and current operational rules to optimize transfer quantities, lanes, modes and weeks across all warehouses. Purchase-order edits stay fixed. At the minimum eight-week cost the assistant prefers the fewest transfer lines. A fixed ordering of shipment quantities resolves remaining ties. The answer says when the minimum W34–W41 cost is proven, when full service is infeasible, or when the bounded search is inconclusive. Review the cost breakdown, listed removals, proposed shipments and any finance sign-off before applying the preview. Named product or warehouse questions give a narrower shortage review.

**Explore a regional issue.** Select **Explore end-of-life stock** to see how many distinct discontinued products each warehouse holds. The assistant uses the baseline to explain shortages, storage costs and stock remaining at W41. You can ask about an individual region before trying any changes.

**Try one plan in the current build.** In the planning assistant, select **Try the W34 fridge transfer**, then **What if I wait until W35?**. Ask how much the proposal saves. Java checks the full draft and compares its eight-week cost with doing nothing. Select **Add to draft and review results** to inspect the projected balances, then **Save plan** to keep an editable server copy. Enter your name in **Record approval** and select **Approve plan**. Open **Allocation ledger** to inspect the saved instructions, action-week fees and forecast net savings.

## Reviewer walkthrough

**Try a zero-grace promotion.** In the portfolio overview, expand the affected promotions and select **AP-RF01 · Northeast · W35**. The inventory row shows 180 units short. With an empty draft, simulate 150 units from West to Northeast by standard freight in W34. The W35 alert falls to 30. Add another 30 units on that shipment and simulate again to clear the W35 alert.

**Executive walkthrough.** Open the planner and read the baseline financial overview. Choose **Compare Coastal’s W31 sales**. Java compares the same 80 reporting products across both weeks and explains the missing coverage. Then choose AP-RF01, add 450 units from West to Northeast via expedited freight in W34, and simulate. Compare the planned and baseline figures and expand **Planned weekly costs** for the selected warehouse. Choose **Draft approval note** in chat to see simulated lost margin, OTIF penalties, freight, savings and the applicable carrier and finance citations. The planner can copy and edit the note in **Record approval** after saving the reviewed draft.

**Try everyday planning questions.** Ask “Compare the last two weeks of Coastal POS data,” “French-Door Fridge Pre-01 shortfall at Newark week 35,” or “When do I need executive sign-off for expedited shipping?” The answers use imported weeks, product and warehouse names, and effective rules with source IDs. To repeat the wording checks against a running local planner with live chat and starter rules, run `node scripts/check-chat-wording.mjs`.

**Test an unseen message.** Start with an empty draft. The review environment shares one rule set. Use a local instance for experiments you want to keep private.

1. Click **Choose** on the AP-RF01 row in the product table. Under **Add adjustments**, select **Move stock between warehouses**, **West** to **Northeast**, ship week **W35**, **Standard**, and quantity **651**. Click **Add adjustment**, then **Simulate changes**. With the starter rules, the plan reaches **Review results**. Keep this single adjustment in the draft for steps 2–4.
2. Open **Review operations messages** at the foot of the page. Under **Add ops message**, enter a new notice in your own words, for example “For W35 only, West can send at most 600 units in total to Northeast by standard LTL.” Select **Extract and publish**. Copy the displayed source ID and rule version.
3. Close the panel and select **Simulate changes** again. Java flags 651 against the new 600-unit limit and cites the new source. W34 still uses MSG-168.
4. Publish a second message naming the first source ID, for example “Replacing [source ID], West to Northeast standard LTL has no unit cap in W35. Other weeks stay as scheduled.” Simulate the W35 plan again. The extracted revision restores uncapped service. Open `/api/ops-messages/rules` on the same site to inspect the current rule version, source IDs and quoted evidence.
5. To exercise finance sign-off separately, start a fresh draft for 450 units of AP-RF01, West to Northeast, expedited in W34. Simulate and select **Save reviewed version**. The $36,900 weekly freight exceeds MSG-182’s $18,000 threshold. Enter the reviewer name and executive justification, then **Approve plan**. Refresh and expand the entry in **Allocation ledger**. Drafts and approvals are separate records.

**Changed starter messages.** For a local import, point `STARTER_DATA_DIR` at a copy of the full starter directory and restart the backend after editing `ops_comms_240.jsonl`. A changed file gets its own snapshot. Configure the Anthropic provider to extract unseen text. Known text reuses cited results. While the file is pending, previews are provisional and approval is blocked. The backend retries every five minutes. Refresh the planner or inspect `GET /api/ops-messages/rules` for the active revision and sources.

**Rule inputs and costs.** The release contains schema-validated Sonnet output for the 44 distinct starter bodies. Java links these back to all 240 timestamps and message IDs in SQL. Reviewer updates use the same extractor. Simulations retrieve the current version, apply lane and PO restrictions, price overflow by region and effective week, and calculate weekly expedited spend. The starter West bulletin confirms the existing $6 overflow rate, so the initial baseline stays at $7,608,017. A changed billing rate reprices both the baseline and the draft. Each approval preserves the comparison that the reviewer signed.

## What works

- Java ingestion of all 76,267 CSV/JSONL records into an immutable, checksummed relational snapshot; PO reconciliation and repeat-import protection.
- Eight-week baseline and draft simulation: transfer lag, physical stock conservation, PO mutability/fees, EOL checks, lost margin, regional SLA fees, holding, and overflow.
- Portfolio cost bridge, service metrics, filters, SKU/DC waterfalls, PO lines, and 104-week sell-in/sell-out history with missing-feed handling.
- Device drafts, versioned server saves, shareable draft URLs and stale-write protection. Saving a draft keeps it available for further editing.
- Manual planning starts without an AI key. No canned recommendation is presented as an AI response.

## Run locally

Required: Java 21, Maven 3.9+, Node.js 22 and npm. Docker is optional. If project-local tools were provisioned in `.tools/`, the helper scripts find them automatically; otherwise they use your installed tools.

From the repository root:

```bash
# Build backend, run its tests, install frontend dependencies, check types and build.
./scripts/verify.sh

# Start Java on 127.0.0.1:8080 and Next.js on 127.0.0.1:3000.
./scripts/dev.sh
```

Open [the local workbench](http://127.0.0.1:3000). Backend health: [health endpoint](http://127.0.0.1:8080/actuator/health). The starter snapshot imports at startup. Local H2 files live under `backend/.local/`, ignored by Git. The app currently requires the supplied data directory at startup even if the snapshot was previously persisted.

`dev.sh` builds Java from the current checkout on each launch. Next.js serves live frontend edits on port 3000 and proxies `/api` requests to Java. Restart the stack after Java changes. If a required port is occupied, the launcher reports it and exits.

To run each service separately:

```bash
source scripts/tool-env.sh
# Terminal 1, from the repository root
cd backend
java -jar target/workbench-0.1.0-SNAPSHOT.jar

# Terminal 2, from the repository root (source scripts/tool-env.sh here too)
cd frontend
npm run dev
```

### Browser checks

With both services running:

```bash
source scripts/tool-env.sh
cd frontend
npx playwright install chromium
npm run test:e2e
```

Alternatively, set `CHROME_PATH` to an installed Chrome executable. Browser tests cover the actual browser-to-Java path, invalid actions, stale draft results, refresh restoration, filtering, history, and phone-width overflow.

## Optional PostgreSQL / Docker setup

```bash
cp .env.example .env
# Set DATABASE_PASSWORD in .env before continuing.
docker compose up --build
```

Compose publishes only the frontend, on localhost by default (`FRONTEND_BIND`/`FRONTEND_PORT`), and keeps PostgreSQL/API internal. On AWS the frontend is published on port 80 for CloudFront, and the security group admits only CloudFront; see the AWS section of [DECISIONS.md](DECISIONS.md) and the [architecture diagram](docs/aws-architecture.svg). Local Compose uses a named PostgreSQL volume. The hosted release mounts a separate encrypted EBS disk.

## Configuration

| Variable | Purpose | Default |
|---|---|---|
| `STARTER_DATA_DIR` | Source directory, read by Java | `../data/starter` from backend working directory |
| `DATABASE_URL` | JDBC connection URL | File-backed local H2 |
| `DATABASE_USER` / `DATABASE_PASSWORD` | Backend database credentials | Local H2 defaults; required for PostgreSQL |
| `PORT` / `SERVER_ADDRESS` | Java listener | `8080` / `127.0.0.1` |
| `BACKEND_URL` | Next.js server-side API proxy destination | `http://127.0.0.1:8080` |
| `FRONTEND_BIND` / `FRONTEND_PORT` | Host address and port Compose publishes the frontend on | `127.0.0.1` / `3000` locally; `0.0.0.0` / `80` on EC2 behind CloudFront |
| `AI_CHAT_MODEL` | Spring AI chat provider activation | `none` locally, `anthropic` for chat and live reviews |
| `ANTHROPIC_API_KEY` | Server-side credential for chat and message review | No key |

The backend uses Spring Boot 4 and Spring AI 2.x. Open **Review operations messages** and select an imported message row to request a cited summary from `claude-sonnet-5-5` at high effort. The backend checks the quoted text against the source. Use **Add ops message** in that panel to publish a versioned operational update.

`.env` is read by Docker Compose, not automatically sourced by the shell scripts. For non-Docker execution, set variables in the process environment through your preferred secure mechanism. Never commit credentials or put provider keys in browser-visible variables. Set both `AI_CHAT_MODEL=anthropic` and `ANTHROPIC_API_KEY` for live extraction and chat.

## Architecture

```text
Browser / Next.js workbench
          │ same-origin API requests
Java Spring Boot
  ├── ingestion: parse, validate, reconcile, persist a snapshot
  ├── simulation: pure deterministic eight-week engine
  ├── planning: baseline cache, scenario comparisons, history queries
  ├── api: validated requests and structured errors
  └── ai: Sonnet 5.5 transfer-preview tool, carrier rule extraction, cited message review
          │
Relational database (H2 local / PostgreSQL deployment)
```

On AWS: CloudFront with a reviewer login in front of one EC2 instance running Docker Compose (Next.js, Spring Boot, PostgreSQL on an encrypted EBS volume). See [the architecture diagram](docs/aws-architecture.svg) and the AWS section of [DECISIONS.md](DECISIONS.md).

Java owns all inventory and financial results. The assistant proposes transfers and explains Java tool results. A chat outage must not disable manual simulation; incomplete operational-rule extraction blocks final approval.

## Review and limitations

[DECISIONS.md](DECISIONS.md) covers the brief's four topics: first-screen hierarchy, data edge cases, deterministic guardrails versus AI extraction, and trade-offs with the AWS architecture. [DESIGN_DETAILS.md](docs/DESIGN_DETAILS.md) lists the exact accounting, rule, approval and AWS settings. [BUILD_PLAN.md](docs/BUILD_PLAN.md) distinguishes completed checkpoints from outstanding work.

CloudFront authenticates reviewers. Recording approval rechecks the saved draft and active rule version in a database transaction. The ledger records internal planning instructions. Warehouse dispatch and supplier execution are outside the workbench.

The backend image includes the starter directory at `/app/data` and verifies the healthcheck’s `curl` executable during build. Compose caps the backend at 2 GiB, PostgreSQL at 1 GiB and the frontend at 512 MiB. The JVM caps its heap at 70% of container memory. The EC2 release script enables the Anthropic provider and reads its key from SSM Parameter Store.

### Start a fresh reviewer session

Between scheduled reviews, close the previous session. On the reviewer EC2 instance, use AWS Systems Manager Run Command with the `AWS-RunShellScript` document and run:

```bash
bash /opt/channel-allocation/reset-reviewer.sh --apply channel-allocation /srv/workbench/review-backups
```

The command checks the packaged snapshot and all 240 original messages. A clean database with the current starter extraction version returns immediately. For a used session it stops the backend, archives PostgreSQL on the encrypted data volume, clears reviewer drafts, approvals and message revisions in one transaction, and restarts the same backend to reload the packaged starter rules. Check the SSM exit status and the printed archive path. Open the base reviewer URL in a fresh private window to avoid restoring browser-local actions or an old draft URL.

Each dirty reset retains a pre-session archive accessible to the operator. To inspect one, restore it into a separate empty PostgreSQL database using `pg_restore --exit-on-error`. These archives share the reviewer's data volume. Independent EBS snapshots and volume recovery are deferred beyond this submission. Loss of the data volume would also lose the on-volume archives.


### Repeat the operations-message evaluation

With a server-side Anthropic key in the environment, run `LIVE_MESSAGE_EVAL=true mvn -f backend/pom.xml -Dtest=LiveMessageEvaluationTest test`. The five cases run against an isolated in-memory database. They check classification, the $55 per-unit pull fee and the W34 carrier cap. A Spanish bulletin also checks that an explicit, week-specific revision can take effect. Ordinary CI runs without a provider key.

CI exercises the real Next.js proxy with a test upstream that delays the assistant response. It checks a successful 55-second reply, a timeout past the 60-second limit, and a successful retry carrying the same draft.
