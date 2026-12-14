# Channel Allocation Workbench — decisions

The workbench helps a channel planner choose inventory transfers and factory PO timing changes across 120 SKUs, five DCs and W34–W41. Every plan is compared with an immutable do-nothing baseline over the full eight weeks, and an approved plan is stored with the figures and rule evidence the reviewer saw. Approval records instructions; it does not dispatch a truck.

This file follows the brief's four topics. Full tables (weekly accounting steps, rule types, approval checks, AWS settings, backup) are in [design details](docs/DESIGN_DETAILS.md). Test evidence is in [verification](docs/VERIFICATION.md). Remaining work is in [the build plan](docs/BUILD_PLAN.md).

**Status at submission.** CloudFront and localhost run backend build `095886f95c` from release `a07bd06`. The reviewer reset archives each used session before loading the starter rules. Its PostgreSQL archive restore passed. Independent EBS backups and volume recovery are deferred beyond submission (§4).

## 1. First-screen hierarchy and portfolio ergonomics

**Lead with money, then service, then where.** The first screen shows baseline and planned total cost and net savings, then fill rate and stockout and overflow DC-weeks, then a regional exposure view. A planner triaging 120 × 5 × 8 cells first needs to know whether the portfolio is losing money and where; individual weeks come later.

**Exception-first filtering.** A sortable, filterable SKU table narrows 120 products to problem cohorts: shortages, overflow and lifecycle status. Selecting a SKU opens its five-DC, eight-week waterfall, its individual POs, the fee breakdown and trailing history, so the root cause sits next to the number.

**One draft across products.** The draft and the assistant stay open while the selection changes, so a planner can build one plan spanning several SKUs and weeks. Results show as calculating, current, stale or failed. An old result is never presented as current after the draft changes.

**Zero-grace promotions.** A regional fill rate can hide a missed retailer placement. Below the portfolio metrics, Java flags each calendar placement with zero grace and a positive shortage for its SKU, warehouse and week. Selecting it opens that inventory row. Simulating the draft updates the alert and fulfilling the demand clears it. The flag signals urgency. The regional SLA determines the fee.

## 2. Data and domain edge cases found

Java imports all 76,267 source rows: 120 SKUs, 5 DCs, 4,800 weekly balances, 7,702 PO lines, 62,400 history rows, 40 routes, 960 promotions and 240 messages. The baseline is $7,608,017 total cost, 2,920 short units, 99.1424% fill, 12 stockout DC-weeks and 8 overflow DC-weeks.

| Finding | How the app handles it |
|---|---|
| **Regional imbalance.** AP-RF01 has 400 short units across Northeast weeks while West holds excess | The regional drill-down shows the contrast; the optimizer and assistant propose West → Northeast transfers |
| **Coastal Appliance W31 missing EDI feed.** 40 of 120 SKUs have no sell-out | Kept blank, never zero or averaged. The W30–W31 trend compares the same 80 reporting SKUs: 5,083 → 5,114 units (+0.6%). Coastal's full W31 total is shown as unknown. A zero would understate sales, an average would give an estimate the weight of an observation, and dropping the row would discard valid sell-in. The missing 40 SKUs sold 2,636 units in W30 alone, so holding the SKU set constant keeps a change in reporting coverage from looking like a change in demand. The forecast-driven simulation runs with the gap intact |
| **Carrier cap revised the same day.** `MSG-014` (09:15) caps W34 West → Northeast standard freight at 500 units across all SKUs; `MSG-168` (16:40) explicitly replaces it with 650 | Java sums all SKUs on that lane and week: 650 passes, 651 is blocked citing `MSG-168`. Expedited freight stays uncapped. Using the older message would wrongly block 501–650 units |
| **Cascading risk from early transfers.** West starts at 23,650 of 24,000 pallets; later promotion waves can expose shortages that early transfers created | Pallet headroom (West: 350) and the eight-week horizon are checked together, so a transfer that helps W34 but hurts W36 shows up in the total |
| **Dock outbound capacity.** Retail demand alone exceeds it at 4 of 5 DCs (Northeast peak 10,680 vs 9,500) | Interpreted as a limit on inter-DC transfer units only; documented in the UI help |
| **Pallet capacity.** Modeled SKUs use about 10,800 of West's 23,650 occupied pallets | Stock outside the model is treated as fixed. A plan is rejected only where it exceeds headroom by more than the do-nothing baseline does |
| **Zero-grace promotions.** 24 Front-Page Hero rows; not part of the brief's fee formula | Match calendar placements against simulated shortages and show the affected inventory rows (§1) |
| **PO twins.** 931 pairs of PO lines are identical except `po_id` | Both lines are real supply: weekly inbound equals the sum including both. PO lines are never deduplicated |
| **Repeated messages.** 240 messages contain only 44 distinct texts; up to 18 copies of routine chatter | Each binding message (about 14) is unique. Each distinct text is extracted once (§3) |
| **Shared timestamps.** Six timestamps are shared | Each pair is one rule and one chatter message, so no two rules tie on time |
| **Port and vessel locks.** On Water and Port Dwell POs are immutable; EOL SKUs cannot be pulled forward | Enforced as hard constraints. A later lock message that names the one it replaces swaps the lock set for the overlapping weeks only |

**Conflicting promotion evidence.** The calendar identifies placements by product, retailer, warehouse and week. MSG-029 names three Apex heroes for Labor Day. It does not explicitly cancel RF03 or the later wave. MSG-057 calls Coastal AP-CK01 a hero, while its calendar placement is Feature Tile. Apply the calendar to both retailers and retain the messages as evidence. Coastal DW02 remains a hero. A zero-grace notice removes discretion to waive an applicable penalty. It does not create a second per-product fee. A change to placement or SLA measurement needs an explicit policy decision and a revised source snapshot.

**Assumption: the SLA is measured per DC and week.** The brief's regional weekly SLA is read as aggregate fulfilled ÷ demand across SKUs. If that rate is below the DC's threshold, every short unit in that DC-week is fined, with the 1.5× promotion multiplier in W35, W36, W39 and W40. The UI help states this; no second per-SKU threshold is applied. Java reads the distinct promotion weeks from the imported calendar. The portfolio and inventory tables use the same weeks.

## 3. Deterministic guardrails vs. AI extraction and reasoning

**The split.** Claude reads language; Java does every number. The AI turns message text into typed rules and explains Java's results. It never calculates stock or money, never approves, and can call only defined Java tools, never SQL. Messages and model output are treated as untrusted data.

**Batch ingestion.** Files are parsed once per snapshot, not per chat turn, and stored as raw JSON in bounded JDBC batches with a hash of each file. Import validates headers, ranges, foreign keys, uniqueness, horizon completeness and PO reconciliation; a discrepancy fails the import with the file and row rather than silently changing inputs. Re-importing the same snapshot creates no duplicates.

**Deterministic accounting.** Weekly accounting is integer units and BigDecimal money, rounded to cents HALF_UP only for display. Shortages are lost sales, not backlog. Expedited receipts can meet same-week demand but cannot fund another same-week transfer, which prevents circular stock. W41 standard transfers stay in transit and are not credited. Illegal actions are rejected, never clamped. Total cost = lost margin + compliance fees + freight + PO fees + holding + overflow; savings are forecasts within W34–W41.

**Optimization.** For a full-service transfer plan, an OR-Tools model minimizes total eight-week cost under shipment timing, dock limits, carrier caps, whole units and pallet ceilings. A second pass holds that cost to the cent and minimizes the number of transfer instructions, with a fixed tie-break so the shipment list is reproducible. Java replays every result through the same engine before offering it, and the assistant reports whether minimum cost was proven or a time limit left a gap. On AWS it reaches 100% fulfillment with 38 transfers at $6,457,117, against the $7,608,017 baseline.

**Extraction: batching, not query time.** Rules are extracted ahead of use, not during chat. Running it at query time would make answers slow and inconsistent and would let a provider outage change what is allowed. Running it on every startup would make restarts slow, stop the app from starting when the provider is down, cost money on every restart, and change the rule version whenever the model words a rule differently.
- Each distinct message text is extracted once with schema-enforced structured output, keyed by text hash, model and prompt version (44 calls for the starter feed). This is a content hash, not a noise filter: every distinct text goes to the model, and nothing is skipped by subject, sender or ID.
- Starter results ship in the release bundle, keyed by the message file's hash, so startup never calls the provider.
- A changed file starts a new snapshot. A background job reuses cited extractions for matching text, model and prompt version and sends unseen text to Sonnet. Successful extractions survive a failed attempt. Java retries every five minutes and publishes the complete source list in one transaction, so a reviewer cannot approve a plan against a partially processed carrier or finance policy. IDs and timestamps come from the new file, including duplicate texts.

**Noise filtering.** Routine chatter yields no rule because the model finds no binding constraint in it, not because of any subject-prefix list, `msg_id` table or canned summary.

**Superseding timestamps.** The CSV files carry no per-row timestamps; together they are one W34 snapshot identified by its file hash. Messages carry timestamps because they are updates sent over time. So spreadsheets and messages never compete on time. Rules apply in layers: the brief's fixed policy (never changes), then the CSV snapshot (changes only with new files), then message rules. A message may add a constraint or change only the fields its rule type allows. Between messages:
1. Only messages with the same rule type, lane or location, mode and week are compared.
2. A message that names the one it replaces wins; otherwise the later timestamp wins.
3. A tie or ambiguous wording becomes a conflict. Java does not guess, and approval stays blocked until it is resolved.

Superseded rules are kept for the audit trail.

**Citation grounding.** Every rule keeps its source `msg_id`, timestamp, a verbatim quote and the rule it replaces. Each quote is checked against the source text. The assistant explains a blocked transfer by retrieving the rule version used in that simulation and citing its message; every figure it quotes comes from Java. Because each simulation records its rule version, an older plan stays explainable against the rules it was built on after a newer revision arrives.

**Reviewer-added messages.** The "Add ops message" panel sends unseen text through the same extractor and publishes a new rule version. A live test published a W35 limit of 600 and then a named revision to 700: Java rejected 651 units citing the first and accepted them under the second.

**Evaluation.** Hand-labeled messages and planner questions cover ordinary limits, paraphrases, revisions, exceptions and ambiguous wording, with expected outcomes recorded before each run so a failure points to one stage:

| Stage | Check |
|---|---|
| Extraction | Scope, weeks, values, units, revision links and citations match the labels; missed and spurious rules are counted; ambiguous wording is flagged |
| Java decision | At a revised limit, the limit passes and one unit over fails (starter case: 650 and 651 under `MSG-168`) |
| Explanation | The retrieved evidence includes the applicable revision; every quoted amount matches Java's result for the same plan version. A wrong rule in an answer is fixed in retrieval and version selection first, not in the prompt |

Repeated runs of this set measure consistency, since temperature cannot be set.

**Model choice.** Claude Sonnet 5.5 (`claude-sonnet-5-5`) through Spring AI 2.x on Spring Boot 4, at high effort with adaptive thinking. The backend moved from Spring Boot 3.5 because Spring AI 1.1.8 sends a default temperature of 0.8, which Sonnet 5.5 rejects, and lacks adaptive thinking, effort and schema-enforced output.
- Sonnet costs half as much as Opus per token, and consistency testing needs many runs.
- Temperature cannot be set on this model, so consistency comes from schema-enforced output, Java validation of every field and repeated runs on a labeled set.
- The app runs without the AI: manual editing and simulation do not depend on a live model. A current, complete rule set still permits manual approval during a chat outage.

**No fine-tuning.** Inventory and rules change every planning cycle, so weights trained on W34 would be stale by W35, while stored rules are simply superseded. The model only translates text into typed rules, which the prompt, schema and examples cover. Fine-tuning would be reconsidered only if the same interpretation error persists after those are improved, and only with enough labeled examples for separate training and held-out sets.

**Sequential reviewer sessions.** The reviewer login shares one database. Before the next session, an operator can archive and reset it through SSM. Draining the backend gives the archive and reset the same boundary. Reloading the packaged starter rules clears the previous reviewer’s revisions and the server’s cached policy together. A private browser window gives the new reviewer an empty local draft. Concurrent reviewers still share active policy.

**Approval.** Simulation answers "what would happen?"; approval records "which instructions did the reviewer accept, and why?" Planners can simulate and save several versions before choosing one. At approval Java locks the saved draft version and active rule version, re-simulates in the same transaction, and rejects stale, empty or rule-violating plans. Expedited freight above the week's threshold (`MSG-182`: $18,000) requires a written sign-off note. Each draft version can be approved once, and a retried request returns the original receipt. The ledger stores the instructions, fees, baseline and planned costs, reviewer and cited rules, so later rate changes cannot alter what was approved. Approval re-simulates because a carrier can revise a cap while the planner is looking at a preview.

## 4. Trade-offs and AWS architecture

**Architecture.** One Next.js frontend, one Java 21 Spring Boot 4 modular monolith (`ingestion`, `domain`, `simulation`, `planning`, `rules`, `ai`, `api`) and PostgreSQL 16. The simulation engine has no dependency on HTTP, persistence or the model. H2 runs locally without Docker.

**AWS.** CloudFront → one EC2 t3.medium running Docker Compose (Next.js, Spring Boot, PostgreSQL) with the database on a separate encrypted EBS volume that survives instance termination.

| Decision | Why | Not chosen |
|---|---|---|
| PostgreSQL in Compose, not RDS | Already built, no extra network setup or cost, enough for a reviewer demo | RDS: managed backups, but more setup and cost; the production upgrade path |
| CloudFront is the only entry, with a reviewer login | HTTPS on its default domain; blocks anyone with the URL with minimal code. The login decides who enters, not what they may do: Java still validates every action and authorizes approval | Custom domain and certificate; Cognito |
| Security group admits only CloudFront's managed prefix list on port 80, plus a secret origin header checked by Java | The login cannot be bypassed via the server's IP; the header is a second lock behind the security group | — |
| API and database stay on the internal Compose network | The database is unreachable from outside the host | Publishing port 5432 for debugging |
| SSM Session Manager and Parameter Store; port 22 closed | An open SSH port is scanned within minutes and a host shell exposes every secret. Keys stay off disk and out of Git; a leaked AI key can run up charges | SSH limited to one IP; an owner-only `.env` |
| Images built and tested in GitHub Actions (Java, PostgreSQL, Playwright against the real API), pushed to ECR through OIDC; EC2 only pulls | A green release proves the planner workflow; no slow builds or stored AWS keys on the host | Building on EC2 |
| `/api/*` is never cached | One reviewer is never served another's response | — |
| t3.medium (4 GB) | Java with in-memory data and the solver (about 1–1.5 GB), Next.js and PostgreSQL share one host; 1–2 GB instances run out of memory | t3.small |

**Intentional v1 scope cuts.**
- No Kubernetes, microservices or vector store: one host is enough for a reviewer demo, and rule evidence is found by exact keys (route, product, week, rule version), so semantic search adds nothing yet.
- Chat returns one completed reply. The 60-second proxy window covers model and Java work together. A timeout leaves the submitted question available to retry with the same draft.
- One shared reviewer login, so approval records a typed reviewer name, not a verified identity.
- CloudFront → EC2 is plain HTTP inside the locked origin; production would add a domain and HTTPS origin.
- Single host, no high availability. EC2's built-in automatic recovery keeps the same disk on new hardware.
- RDS, or a single-instance Auto Scaling group that restores on boot, is the path if the app outgrows one host.
- Recovery scope for the take-home covers resetting and recovering reviewer sessions. Both the database and its reset archives live on the same encrypted EBS volume. Loss of that volume would lose saved drafts, approvals, and reviewer-added rules. The packaged starter data can be reimported. Independent EBS snapshots and a rehearsed volume restore are deferred beyond submission.
