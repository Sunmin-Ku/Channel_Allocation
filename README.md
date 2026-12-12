# Channel Allocation Workbench

An internal planning workbench for a US appliance manufacturer: inspect regional shortages and excess stock, simulate transfers and factory-order changes across W34–W41, compare eight-week cost against doing nothing, and retain approved plans with their rationale.

**Current status:** runnable local preview with real starter data, deterministic Java simulations, and an exception-first workbench. AI extraction, final operational guardrails, the approval ledger, reviewer authorization, and AWS deployment remain in progress. Approval is deliberately disabled. See the [build direction](docs/BUILD_PLAN.md) (the single plan for remaining work), [design decisions](DECISIONS.md), and [verification evidence](docs/VERIFICATION.md).

## What works

- Java ingestion of all 76,267 CSV/JSONL records into an immutable, checksummed relational snapshot; PO reconciliation and repeat-import protection.
- Eight-week baseline and draft simulation: transfer lag, physical stock conservation, PO mutability/fees, EOL checks, lost margin, regional SLA fees, holding, and overflow.
- Portfolio cost bridge, service metrics, filters, SKU/DC waterfalls, PO lines, and 104-week sell-in/sell-out history with missing-feed handling.
- Local-browser drafts, export, stale-result prevention and explicit validation errors. These are not server-side approved plans.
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

`dev.sh` uses the existing backend JAR if present: after Java changes, rebuild with `./scripts/verify.sh` and restart. Stop a running local instance before starting another on the same ports.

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

Compose publishes only the frontend, on localhost by default (`FRONTEND_BIND`/`FRONTEND_PORT`), and keeps PostgreSQL/API internal. On AWS the frontend is published on port 80 for CloudFront, and the security group admits only CloudFront; see the AWS section of [DECISIONS.md](DECISIONS.md) and the [architecture diagram](docs/aws-architecture.svg). PostgreSQL uses a named persistent volume. **The Docker/PostgreSQL path has not yet been executed in this environment**, which lacks Docker. Do not treat these files as a completed public deployment.

## Configuration

| Variable | Purpose | Default |
|---|---|---|
| `STARTER_DATA_DIR` | Source directory, read by Java | `../data/starter` from backend working directory |
| `DATABASE_URL` | JDBC connection URL | File-backed local H2 |
| `DATABASE_USER` / `DATABASE_PASSWORD` | Backend database credentials | Local H2 defaults; required for PostgreSQL |
| `PORT` / `SERVER_ADDRESS` | Java listener | `8080` / `127.0.0.1` |
| `BACKEND_URL` | Next.js server-side API proxy destination | `http://127.0.0.1:8080` |
| `FRONTEND_BIND` / `FRONTEND_PORT` | Host address and port Compose publishes the frontend on | `127.0.0.1` / `3000` locally; `0.0.0.0` / `80` on EC2 behind CloudFront |
| `AI_CHAT_MODEL` | Spring AI chat provider activation | `none` while orchestration is pending |
| `OPENAI_API_KEY` / `OPENAI_MODEL` | Current placeholder provider settings in code | No key |

**Planned in build step 1** ([build direction](docs/BUILD_PLAN.md)): the backend moves to Spring Boot 4 and Spring AI 2.x with the Anthropic provider. `OPENAI_*` is replaced by `ANTHROPIC_API_KEY` (from SSM Parameter Store on AWS); the model is `claude-sonnet-5-5` at effort `high`, with no temperature setting. See the AI section of [DECISIONS.md](DECISIONS.md).

`.env` is read by Docker Compose, not automatically sourced by the shell scripts. For non-Docker execution, set variables in the process environment through your preferred secure mechanism. Never commit credentials or put provider keys in browser-visible variables. The AI module is not operational merely because a key is set.

## Architecture

```text
Browser / Next.js workbench
          │ same-origin API requests
Java Spring Boot
  ├── ingestion: parse, validate, reconcile, persist a snapshot
  ├── simulation: pure deterministic eight-week engine
  ├── planning: baseline cache, scenario comparisons, history queries
  ├── api: validated requests and structured errors
  └── ai: planned — Claude Sonnet 5.5 via Spring AI 2.x for rule extraction and the copilot
          │
Relational database (H2 local / PostgreSQL deployment)
```

On AWS (planned, not deployed): CloudFront with a reviewer login in front of one EC2 instance running Docker Compose (Next.js, Spring Boot, PostgreSQL on an encrypted EBS volume). See [the architecture diagram](docs/aws-architecture.svg) and the AWS section of [DECISIONS.md](DECISIONS.md).

Java owns all inventory and financial results. AI will propose actions and explain Java tool results. A chat outage must not disable manual simulation; incomplete operational-rule extraction blocks final approval.

## Review and limitations

[DECISIONS.md](DECISIONS.md) documents event ordering, financial accounting, missing-feed handling, immutable snapshots, AI boundaries, approval integrity and deployment trade-offs. [BUILD_PLAN.md](docs/BUILD_PLAN.md) distinguishes completed checkpoints from outstanding work.

The baseline currently reflects structured-file policies only. It is not approval-ready until the message-derived constraints and billing revisions are integrated. There is no final ledger or authentication yet; keep this preview local. There is no carrier integration: even the eventual approval action saves instructions rather than dispatching shipments.

Live AWS frontend: **not deployed**. Live AWS backend: **not deployed**.
