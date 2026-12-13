# Channel Allocation Workbench — decisions

## Shipped and verified

- The opening portfolio view shows baseline cost, fill rate, stockout and overflow DC-weeks. A current simulation adds the planned figures and net savings. Both product waterfalls expose weekly cost components.
- The executive copilot compares retailer sell-out using the products reporting in both weeks. Java drafts the approval note from the current simulated actions, financial results and applicable rule citations. The reviewer edits and signs it.
- A PO-lock message that explicitly replaces an earlier lock message replaces its lock set for the overlapping effective weeks. Other messages and fixed factory, port and lifecycle restrictions still apply. Original evidence stays available.
- The reviewer stack uses Next.js, Spring Boot and PostgreSQL behind CloudFront. The executive walkthrough passed on AWS and localhost with backend `4a7f2ab409`. Release checks and historical milestones are in [the verification record](docs/VERIFICATION.md).

## Purpose and first-screen hierarchy

Help a channel planner choose inventory transfers and factory PO timing changes across 120 SKUs, five DCs, and W34–W41. Compare the complete eight-week cost against an immutable do-nothing baseline; preserve the approved plan and its rationale. Approval records instructions; it does not dispatch a real truck or change historical physical stock.

The first screen leads with baseline/planned cost and net savings, followed by fill rate and regional exceptions. A sortable/filterable SKU table narrows the portfolio to shortages, overflow, and lifecycle cohorts. A selected SKU exposes the five-DC eight-week waterfall, individual POs, fee breakdown, and trailing history. Keep the draft and chat available when selection changes. Show calculating, current, stale, or failed status rather than presenting old results as current.

## Architecture and ownership

One Next.js/TypeScript frontend, one Java 21 Spring Boot 4 modular monolith, and one relational database. The backend moves from Spring Boot 3.5 to 4 so it can use Spring AI 2.x (see Provider and model). Java owns import, rule extraction/orchestration, validation, simulation, history aggregation, approval and audit. Modules are `ingestion`, `domain`, `simulation`, `planning`, `ai`, and `api`. The simulation engine has no dependency on HTTP, persistence, or a model provider.

PostgreSQL is the production database; a file-backed H2 development profile permits verified local work without Docker. SQL migrations and JDBC persistence must work on both; PostgreSQL integration checks are required before declaring deployment ready. PostgreSQL runs in Compose on EC2 for v1; RDS is the deferred production upgrade (see AWS section). No vector database or model training is required. Semantic search can be added later if exact scoped retrieval is insufficient.

## Lowest-cost full-service transfers

A portfolio request keeps the draft’s purchase-order decisions fixed and lets the planner review revisions to any transfer. Each product, warehouse and week must meet its forecast. Java prices freight, ending inventory and overflow, and carries the draft’s PO fees. At full service, lost margin and shortage penalties are zero. Expedited spending can require sign-off.

The optimizer builds an OR-Tools model from the current data. It first solves a linear relaxation with shipment timing, shared dock limits and carrier caps. If needed it enforces whole units, pallet ceilings and the action limit with a mixed-integer solve. A feasible integer plan that attains the relaxation’s lower bound is also optimal under the checked constraints. Java replays the result and requires full service and the same total cost before offering it to the planner. A time limit can leave an open cost gap. The chat distinguishes that outcome from proven infeasibility or a proven minimum. Narrow product and regional reviews retain their scoped transfer search.

Once Java proves minimum cost, a second integer optimization holds full service and the same cost to the cent, then minimizes the number of transfer instructions. Each instruction specifies one ship week, SKU, source, destination, mode and quantity. Purchase orders are excluded from the count. Among equally short plans it maximizes successive quantities in a fixed order by week, source, destination, mode and SKU. This last step selects one reproducible shipment list. A time-limited search reports which objectives it proved. Claude selects the planning tool, and Java returns its verified figures and proof status directly to chat.

## Data provenance and import

Import all starter data in Java. Never use Python loaders or AI arithmetic. Store source rows with snapshot identity as raw JSON; typed domain objects are rebuilt in memory from the source files at startup. Rules, drafts and the approval ledger get their own typed tables. Validate required headers, numeric ranges, foreign keys, uniqueness, horizon completeness and PO reconciliation. Hash file contents to identify an immutable snapshot. A repeated import of the same snapshot does not duplicate records; a failed import must not publish a partially ready snapshot.

Scheduled PO quantities must reconcile with SKU/DC/week inbound aggregates. Preserve raw messages, source IDs, timestamps and source-file hashes. Import roughly 76K rows in bounded JDBC batches and parse structured files once per snapshot, not per chat turn. Unexpected discrepancies fail import with filename/row context rather than silently changing the inputs.

**PO twins are separate shipments, not duplicates.** No file contains exact duplicate rows or duplicate keys. However, 931 pairs of PO lines are identical in every field except `po_id` (for example `PO-2026-10013` and `PO-2026-10014`: 50 units of AP-RF02 to West in W34, same port and status). The weekly scheduled inbound equals the sum of all PO lines including both twins, so each twin is real supply, like a split order. Never deduplicate PO lines; removing one twin would understate arriving stock and corrupt every downstream result. PO identity is `po_id` only.

History averages exclude MISSING_FEED weeks from sell-out denominators; valid zero-demand observations remain zeros. Display valid observation counts. Join by stable identifiers, not display labels. Keep forecast demand authoritative for simulation: do not apply promotional lift a second time to forecasts already supplied by the brief.

**Coastal Appliance, 2026-W31.** Leave the 40 missing sell-out values blank and retain each row’s reported sell-in. Label the 5,114 reported units as a partial total covering 80 of 120 SKUs. Adding a 40-unit buffer would confuse the number of missing product reports with the number of units sold. For the W30–W31 trend, compare the same 80 reporting SKUs in both weeks. Their sell-out rose from 5,083 to 5,114 units (+0.6%). Coastal’s full W31 sell-out remains unknown.

**Why keep the gap visible?** A zero would understate sales, an average would give an estimate the same weight as an observation, and dropping the row would discard valid delivery data. Each affected SKU therefore contributes five observed weeks to its six-week sell-out average. The 40 missing SKUs accounted for 2,636 units in W30 alone. Holding the set of SKUs constant lets planners see how sales changed without mistaking a change in reporting coverage for a change in demand. The forward simulation uses the supplied demand forecasts, so it can run with the historical gap intact.

## Deterministic weekly accounting

1. Begin with W34 supplied opening stock, then previous week's ending stock.
2. Apply permitted PO receipt changes and receive prior-week standard transfers.
3. Reserve all outbound transfers against this pre-expedited stock pool. Same-week expedited receipts may satisfy retail demand but cannot fund another same-week outbound transfer. This conservative, order-independent choice avoids circular inventory creation.
4. Remove reserved transfer quantities and add same-week expedited receipts. Fulfill retail demand from the remaining available stock.
5. Record shortages as lost sales (not a backlog). Calculate costs; carry ending stock into the next week.

Available stock and allocations are nonnegative integer units. Aggregate duplicate actions before checking limits. Never silently clamp an illegal transfer. W41 standard transfers remain in transit beyond the horizon: charge freight in W41, show pipeline units, and do not credit a W41 arrival. Reject pull-forwards whose receipt would fall before W34. PO changes reference line IDs, and combined adjustments cannot exceed a line's original units. On Water/Port Dwell lines are immutable; EOL products cannot receive new factory pulls. Deferral removes the adjusted portion beyond W41; it does not cancel the obligation. Bill pull-forward fees in the earlier receipt/action week and deferral fees in the original scheduled receipt/action week; make those weeks explicit in the ledger.

Fill rate and penalties: provisionally interpret the brief's regional weekly SLA as aggregate fulfilled/demand across SKUs for each DC/week. If that rate is strictly below the DC's threshold, fine every short unit at its rate. Promo multipliers apply in W35, W36, W39 and W40. A zero-demand DC/week is service-complete and has no short-unit penalties. SKU rows display fill rate and receive their actual short-unit share of fees. Document this aggregation assumption in the UI/help; never apply a second per-SKU SLA threshold silently.

Money uses BigDecimal; retain intermediate precision and round final displayed monetary components to cents, HALF_UP. Lost margin = short units × unit gross margin. Base holding applies to ending units. WOS uses the fixed SKU/DC average demand across the eight-week snapshot, including genuine zero forecasts. Overflow units = max(0, ending units − 10 × average demand), with the $6/unit/week surcharge. For zero average demand, positive inventory has unbounded WOS and all ending units exceed the zero threshold; expose that state without JSON Infinity/NaN.

Total cost = lost margin + compliance fees + transfer freight + PO fees + base holding + overflow. Net savings = baseline total − planned total. Savings are forecast values within W34–W41, not guaranteed realized benefits; show deferred supply and terminal pipeline to prevent hidden horizon effects.

## Guardrails, warnings and operational constraints

Hard constraints reject physical impossibility, invalid routes, locked POs, exceeded carrier caps and malformed quantities. Approval requirements request the applicable justification. Financial deterioration, future shortages and WOS targets are warnings unless an explicit source makes them mandatory. Capacity and promotion decisions, measured against the starter data:

| Signal | Finding | Decision |
|---|---|---|
| Dock outbound capacity (`weekly_dock_outbound_cap_units`) | Retail demand alone exceeds it at 4 of 5 DCs (Northeast peak 10,680 vs 9,500), so it cannot mean all outbound | Hard limit on inter-DC transfer units shipped per DC and week only. Documented assumption, shown in the UI help |
| Pallet capacity | West uses 23,650 of 24,000 pallets but modeled SKUs account for about 10,800; the rest is stock outside the model | Treat stock outside the model as fixed. Headroom per DC = `max_pallet_capacity − current_utilized_pallets` (West: 350). Convert modeled units with `pallet_qty`. Warn when a week exceeds headroom; reject a plan only where it exceeds headroom by more than the do-nothing baseline does |
| Zero-grace promotions (`zero_grace_otif`, 24 Front-Page Hero rows) | Not used in the brief's fee formula | Load them. Shortages on these SKU/DC/weeks are top-priority risk alerts and copilot priorities. Fee math is unchanged |

Ops extraction is a real Spring AI/LLM pipeline, using bounded batches and schema-validated structured outputs. No message-ID lookup tables, subject-prefix filters or canned per-message extraction. Extract scope, effective weeks, values/units, source citations, timestamps, and explicit supersession links. Keep raw messages and previous rules. A later timestamp only supersedes a matching rule scope/revision, not every rule on a lane. Surface unresolved conflicts; do not guess binding policy.

**Rules Java can enforce.** Extraction maps each binding message to one of a fixed set of typed rules. Java enforces these types; anything else is stored as an advisory with its citation and never silently changes results.

| Rule type | Key fields | Java effect |
|---|---|---|
| Transfer lane cap | from DC, to DC, mode, weeks, max units | Hard limit on transfer units for that lane and week |
| Expedited spend approval threshold | weeks, USD per week | Plan stays valid; approval requires an executive sign-off note when expedited freight in a week exceeds it |
| PO / port lock | PO, SKU, DC or port, weeks | Blocks pull-forward or deferral of matching lines |
| Billing change | DC, charge type, rate, effective week | Changes the matching cost component in the simulation from the effective week |
| Advisory | free text, scope | Shown with citation; no calculation effect |

Every rule keeps its source `msg_id`, timestamp and the rule it supersedes. Rules are inputs to the simulation; the engine still has no dependency on the model, HTTP or persistence.

**Precedence: three layers, not a race between timestamps.** The spreadsheets carry no per-row timestamps; together they are one W34 snapshot identified by its file hash. Messages carry timestamps because they are updates sent over time. Spreadsheets and messages therefore never compete on time. They are applied as layers:

| Layer | Source | Can it change? | Example |
|---|---|---|---|
| 1 · Fixed policy | The brief | Never | 1-week standard lag, $55 pull-forward and $12 deferral fees, 1.5× promo penalty, 10-week overflow threshold |
| 2 · Snapshot facts | The CSV files | Only by a new snapshot (new file hash) | Stock, POs, freight rates, demand forecasts |
| 3 · Message rules | Extracted from messages | Yes, by later messages on the same scope | W34 West → Northeast standard cap |

A message rule may add a constraint the spreadsheets do not have (lane caps, approval thresholds) or change only the fields its rule type allows (a billing change to a charge rate from its effective week; a PO/port lock on matching lines). It never changes layer 1. A message that would contradict layer 1 or change a snapshot field outside its rule type is stored as a conflict for review, not applied, and blocks approval until resolved.

**Which message is "latest".** Java applies three rules, strongest first:

1. **Same scope only.** Messages are compared only when rule type, route or location, shipping mode and week all match. A later message about another lane, mode or week never replaces this one.
2. **An explicit link beats a timestamp.** A message that names the message it replaces wins over that message regardless of order. A later timestamp is the fallback when no link is stated.
3. **Unclear means a person decides.** Two same-scope messages with no link and no clear order, or wording the extraction marks as ambiguous, become an unresolved conflict. Java does not guess; approval stays blocked until a reviewer chooses.

Superseded rules are kept, marked superseded, for the audit trail.

**Worked example from the starter data.** `MSG-014` (09:15) caps W34 West → Northeast `Standard_LTL` at 500 units combined across all SKUs; `MSG-168` (16:40) explicitly supersedes it and raises the cap to 650. Both state that `Expedited_Team` stays uncapped. Java sums the plan's W34 standard transfer units on that lane across all products: 650 passes, 651 is flagged one unit over citing `MSG-168`, and 651 units shipped expedited are not subject to the cap. Using `MSG-014` instead would wrongly block plans of 501–650 units.

**Reviewer-added messages.** The brief says reviewers may test unseen or reworded messages. An "Add ops message" endpoint and panel accepts one message, extracts it with the same pipeline, checks it against stored rules for supersession, and produces a new rule-set version. The original 240 messages are not re-extracted.

**Extraction runs once per input, not on every startup.** Running it inside startup import would make each restart slow, make the app fail to start when the provider is down, cost money on every restart, and change the rule-set version whenever the model words a rule differently.

| Concern | Decision |
|---|---|
| Storage | Persist each extraction run and its rules in the database, keyed by message-set hash, prompt version and model |
| Startup | Import data and load the latest completed rule set for the current key; never call the provider during startup |
| When to run | Only when no completed run matches the key: a background job after startup, or an admin action. Reviewer-submitted messages create a new message-set hash and a new run |
| While running | The app serves requests. Rule status shows pending, failed or complete; approval stays blocked until a complete rule set exists |
| Repeated text | Group messages by a hash of their normalized text and extract each distinct text once; attach the result to every `msg_id` and timestamp that shares it. The starter feed has 240 messages but only 44 distinct texts (213 messages repeat another's text, up to 18 copies). This cuts calls about 5× and guarantees identical text gets identical output. It is a generic content hash, not a noise filter: every distinct text still goes through the model, nothing is skipped by subject, sender or ID, and reviewer-added messages are always extracted |
| Failures | Retry failed batches only; keep successful batches; the previous complete rule set stays recorded |
| Versioning | The rule-set version is the completed run's ID; every simulation result and approval records it |

## Structured extraction and retrieval-augmented generation (RAG)

**Why extract rules?** Operations messages express limits, exceptions and revisions in everyday language. Structured extraction gives Java typed fields it can validate and apply consistently to every affected plan. Keeping each rule alongside its source lets a reviewer check whether the model interpreted the message correctly.

**Why retrieve evidence for explanations?** When a planner asks why a transfer failed, the copilot will use Java tools to retrieve the rule version used for that simulation, its source message and the simulation result. Route, product, week and version provide precise lookup keys in PostgreSQL. The model can then explain Java’s decision and cite the evidence. A revised limit becomes available for new simulations once extraction and validation complete, while an older plan remains explainable against its original rules.

### Planned evaluation

Hand-label a small set of messages and planner questions covering ordinary limits, paraphrases, revisions, exceptions and ambiguous wording. Record expected outcomes before running the pipeline so failures can be traced to a specific stage.

| Stage | What we will check |
|---|---|
| Extraction | Compare scope, dates, values, units, revision links and source citations with the labels. Count missed and spurious rules. Check that ambiguous wording is flagged for review. |
| Java decision | In an illustrative case, revise a W35 carrier limit from 25 units to 15. With capacity unused and all other checks satisfied, 15 units should pass and 16 should fail. |
| Retrieval and explanation | For the rejected transfer, verify that the retrieved evidence includes the applicable revision. The answer should cite that message and explain the one-unit excess. For a savings question, compare each quoted amount with Java’s result for the same plan version. |

**When to consider fine-tuning.** If extraction repeatedly makes the same interpretation error after improving the prompt and schema, consider a training trial once enough human-labeled examples exist for separate training and held-out evaluation sets. Compare the tuned model with the existing model on the same unseen cases before adopting it. If the copilot retrieved the wrong rule, fix retrieval and version selection first.

## AI resilience and authority

**Provider and model.**

| Decision | Value | Why |
|---|---|---|
| Provider | Anthropic Claude API | Owner's choice |
| Model | Claude Sonnet 5.5 (`claude-sonnet-5-5`) | Many test runs are needed to check answers are consistent; Sonnet 5.5 costs half of Opus 5.5 per token |
| Effort | `high`, set explicitly on every request | Selected for the reviewer build; measure latency and extraction quality on the labeled evaluation set |
| Framework | Spring AI 2.x on Spring Boot 4 (uses the official Anthropic Java SDK) | Spring AI 1.1.8 sends a default temperature of 0.8, which Sonnet 5.5 rejects; it also lacks adaptive thinking, effort and schema-enforced output |
| Credential | `ANTHROPIC_API_KEY` from SSM Parameter Store (locally from the process environment) | The local key file stores it as `API_KEY`; map it, never commit it |

Model rules the code must follow: send no `temperature`, `top_p` or `top_k`; leave thinking adaptive (sending `disabled` is rejected); never force a specific tool (`tool_choice` `any`/`tool` is rejected) — extraction uses schema-enforced structured output, the copilot uses ordinary tool calling; check for a `refusal` stop reason and treat it as a failed batch or a safe chat error, with the server-side fallback option enabled if Spring AI exposes it. Because temperature cannot be set, consistency comes from schema-enforced output, Java validation of every extracted field, and repeated runs on the labeled evaluation set.

**No fine-tuning.** We do not fine-tune on the snapshot data or operational messages:

- Inventory figures and rules change every planning cycle. Weights trained on W34 would be stale by W35 and could conflict with newer messages, while rules stored in the database are simply superseded.
- Exact accounting belongs in deterministic Java, not in model weights.
- The model's job is only to translate message text into typed rules, which the prompt, the output schema and a few worked examples already cover.

**When we would reconsider:** only if extraction keeps making the same interpretation error after the prompt, schema and examples have been improved, and only once there are enough human-labeled examples to keep separate training and held-out evaluation sets, so the gain can be measured on messages the model never saw in training.

**Copilot timeouts.** One copilot turn can call several tools and run longer than 30 seconds. The shipped client waits for the completed response and shows a pending indicator. Streaming remains a future improvement. Extraction runs in the background and is not affected.


AI is required for grading: real LLM rule extraction and the copilot are core deliverables. At runtime it is a dependency the app survives without, not an optional feature: manual editing and Java simulation do not depend on a live model. AI may retrieve facts, simulate alternatives and propose/apply validated draft actions; it cannot directly approve plans or write arbitrary SQL. Treat messages and model output as untrusted data, not executable instructions. Tool errors expose safe structured codes; provider exceptions and credentials stay out of client responses.

Use bounded provider timeouts, a total chat deadline, limited transient retries with backoff, a circuit breaker and a separate concurrency limit. Do not multiply retries across SDK and application layers. Invalid credentials are not transient. Preserve successful simulation results if only the narrative generation fails; show their deterministic breakdown. Retry extraction by failed batch and track pending/failed/success states.

A current complete validated rule set permits manual approval during a chat outage. Missing/incomplete extraction or unresolved binding-rule conflicts blocks approval; exploration remains available with explicit warnings. Never present a missing restriction as permission. AI recommendations are the best among tested candidates, not a claim of global optimality.

## Drafts, approval and persistence

**Simulation answers “What would happen?” Approval records “Which instructions did the reviewer accept, and why?”** Planners need room to compare alternatives. They can simulate and save several versions before choosing one for the allocation ledger. Warehouse dispatch and supplier execution are separate business processes.

| Decision | Why it matters |
|---|---|
| Save the draft as a version on the server. Keep browser edits separate from the source snapshot, discard out-of-order simulation responses and show whether a save succeeded. | The planner can recover work after an interruption and compare every alternative against the same starting inventory. A failed save leaves the planner with local edits to recover. |
| At approval, Java locks the saved draft and active rule version, checks both against the reviewed versions, and re-simulates the saved instructions in the same transaction. An empty draft, stale version, unverified rules or a binding constraint violation blocks approval. | A carrier can revise a lane cap while the planner is looking at a preview. A plan that looked feasible a minute ago may now require different instructions. The reviewer must see the revised impact before accepting it. |
| Require a reviewer name. If total expedited freight in any week exceeds that week’s active threshold, also require a written executive sign-off note. The copilot may draft the explanation. The reviewer submits it. | Faster shipping can protect margin or avoid a retailer penalty while increasing cash spend. The note preserves the business reason for accepting that expense. With a shared reviewer login, the name and note are self-reported. |
| Allow one ledger entry per saved draft version. Retrying the same request ID and details returns the original receipt. Reusing the ID with different details, or submitting a second approval for that version, raises a conflict. | A lost response or a double click should never count the same instructions or projected savings twice. |
| Store the accepted quantities, routes or PO lines, action and arrival weeks, fees, baseline and planned costs, projected savings, reviewer and applicable rule evidence together. Retain the snapshot, draft, rule and engine versions. | A later rate change can alter a new simulation. The original ledger entry preserves the figures and assumptions the reviewer actually saw. |

## AWS, access and delivery trade-offs

One EC2 instance runs Docker Compose (Next.js, Spring Boot, PostgreSQL 16) behind CloudFront. No Kubernetes, microservices, vector store, optimization solver or elaborate design system for v1.

**Decisions**

| # | Decision | Why | Considered instead |
|---|---|---|---|
| 1 | PostgreSQL runs as a Compose container on a separate encrypted EBS data volume (delete-on-termination off) with a daily snapshot policy | Already built; no extra network setup or cost; suits a reviewer demo | **RDS:** managed backups and outlives the host, but adds subnet, security-group and cost overhead. Production upgrade path. |
| 2 | Only the frontend container is published to the host; API and database are reachable only on the internal Compose network | The database cannot be reached from outside the server | Publishing 5432 for debugging (can bypass the host firewall) |
| 3 | CloudFront is the only public entry point | HTTPS on its default domain; no custom domain or certificate to manage | Caddy + custom domain |
| 4 | A CloudFront Function requires reviewer credentials, shared privately and never committed | Blocks anyone with the URL before they reach the app, with minimal code | Cognito/ALB login or a custom login page |
| 5 | The EC2 security group admits HTTP only from the CloudFront origin-facing managed prefix list | The login cannot be bypassed through the server's IP | — |
| 6 | `/api/*` uses a no-cache policy | One reviewer is never served another reviewer's response | — |
| 7 | Java validates every action and authorizes approval regardless of the UI; the AI may call only defined Java tools, never SQL | Authentication decides who enters, not what they may do | Relying on the login alone |
| 8 | Administration through SSM Session Manager; port 22 closed | An open SSH port is scanned within minutes, and a host shell exposes every secret | SSH limited to one IP |
| 9 | Secrets (database password, `ANTHROPIC_API_KEY`) in SSM Parameter Store, read at startup through the instance role; never in Git or browser bundles | No secrets file on disk; a leaked AI key can run up charges | `.env` readable only by its owner (`chmod 600`) on a host with no SSH, acceptable if time is short |
| 10 | Limit chat request size and concurrency; no permissive production CORS. Log request IDs, failure categories, elapsed time and snapshot/plan versions, not secrets or entire private conversations | Limits abuse and cost; keeps logs useful without leaking data | — |
| 11 | Instance with at least 4 GB memory (e.g. t3.medium) | Java with in-memory data and simulation (~1–1.5 GB), Next.js and PostgreSQL share one host; 1–2 GB instances run out of memory | t3.small (2 GB) |
| 12 | Images are built and tested in GitHub Actions and pushed to Amazon ECR; EC2 only pulls and runs them. GitHub reaches AWS through an OIDC role (no stored AWS keys). The frontend image is built with `BACKEND_URL=http://backend:8080`, which Next.js fixes at build time. CI also runs the backend tests against a PostgreSQL service and a required Playwright job against the real Java API; images are built only after all three pass, so a green release also proves the planner workflow | The backend image build runs `mvn verify`, which is slow and memory-hungry on the server | Building on the EC2 host |
| 13 | Compose publishes the frontend on `127.0.0.1:3000` by default; on EC2, `.env` sets `FRONTEND_BIND=0.0.0.0` and `FRONTEND_PORT=80` for CloudFront | Local runs stay private; the security group (row 5) protects the EC2 port | A separate Compose file for AWS |
| 14 | CloudFront adds a secret origin header; a Spring filter rejects API requests without it. Approval records a typed reviewer name and note | A second lock behind the security group. With one shared login Java cannot identify individuals, so this, not per-user auth, is what "Java authorizes approval" means in v1 | Per-user login (future work) |
| 15 | Chat returns one completed JSON reply. The proxy timeout accommodates provider latency | Copilot turns can exceed 30 seconds | Non-streaming chat |
| 16 | The README lists the public URLs: the UI at `/` and the API at `/api/portfolio` on the CloudFront domain, and how reviewers receive the login | The brief asks for public frontend and backend URLs | Separate API domain |

**Known limits accepted**

| Limit | Impact | Mitigation |
|---|---|---|
| Single EC2 host | No high availability; downtime if the host fails | EC2 automatic recovery (same disk, new hardware); restart and persistence tests are mandatory; HA is not claimed |
| CloudFront → EC2 is plain HTTP without a custom domain | That hop is unencrypted | Origin locked to CloudFront; add a domain and HTTPS origin for production |
| Snapshot restore is a manual, scripted step | Recovery needs an operator | See backup and restore below |
| Shared reviewer credentials | No per-user identity in the audit trail | Approval records a reviewer name and note; per-user login is future work |

**Backup and restore.** Starter data reloads from source files at startup; only approved plans and extracted rules exist solely in the database.

| Step | How |
|---|---|
| Automatic snapshots | Data Lifecycle Manager: daily snapshot of the data volume, 7-day retention |
| Host failure | EC2 automatic recovery keeps the same volume; nothing to restore |
| Lost instance | The data volume survives (delete-on-termination off); attach it to a replacement instance |
| Bad or corrupted data | An operator chooses a snapshot from before the problem and runs a restore script through SSM: stop Compose, create a volume from the snapshot, swap it in, start Compose, check health. Not fully automated, because a script cannot judge which snapshot is good |
| Proof | Run one restore test before review; an untested backup is not a backup |
| Optional | Nightly `pg_dump` to S3 as a second, database-consistent copy |

A fully automatic replacement (single-instance Auto Scaling group that restores on boot) is deferred; if the app outgrows one host, RDS is the simpler path.

Document data reset and setup so reviewers can inspect imported data without a live LLM.

Git: focused commits with relevant tests, pushed at meaningful milestones and before work-session breaks. Main should remain buildable. Do not rewrite already shared progress into a fabricated history. CI runs Java tests and frontend type/build checks. Git remote, author identity, AWS access and provider key configuration are prerequisites for the corresponding external milestones, not for local implementation.

## Data findings and open decisions

Duplicate check on 2026-12-12: no exact duplicate rows or duplicate keys in any file. PO twins (931 pairs) are legitimate separate lines, confirmed by inbound reconciliation. Repeated message texts are all routine chatter; each of the roughly 14 binding messages (for example `MSG-014`, `MSG-042`, `MSG-168`, `MSG-182`, `MSG-195`, `MSG-207`, `MSG-231`) is unique. Six timestamps are shared, each by one rule message and one chatter message, so no two rules tie on time.

Confirmed from the supplied handoff memo: West starts near pallet capacity; later promotional waves can expose shortages caused by early transfers; missing EDI feeds must be excluded; port locks and superseding communications matter.

Measured by Java on 2026-12-12: 76,267 source rows include 120 SKUs, 5 DCs, 4,800 weekly balances, 7,702 reconciled PO lines, 62,400 history rows, 40 routes, 960 promo records and 240 messages. Under the structured-file rules and documented SLA aggregation, the preliminary baseline is $7,608,017.00 total cost, 2,920 short units, 99.1424% fill, 12 stockout DC-weeks and 8 overflow DC-weeks. AP-RF01 alone has 400 short units across Northeast weeks while West has excess inventory; the regional drill-down exposes that contrast. These values are not final until message-derived billing/operational revisions are applied. Full component totals and verification are in `docs/VERIFICATION.md`.

The relational database stores source records, versioned drafts, extracted rules keyed by body hash and extractor, and immutable approvals. Each approval includes the instruction lines, fees, signed comparison, rule version, reviewer and applicable finance evidence. Java rebuilds indexed rule scopes in memory for simulation. The initial value above was confirmed after applying the starter extraction; MSG-151 corroborates the existing West overflow price.

On December 13 the live Spring Boot 4 / Spring AI 2.x schema test passed with Sonnet 5.5, adaptive thinking and high effort. The 44 distinct starter bodies were extracted through the same schema used by the reviewer endpoint. The unseen-message test verified a new limit and a superseding revision. See [verification evidence](docs/VERIFICATION.md).
