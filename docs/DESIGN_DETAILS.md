# Design details

The full rules behind [DECISIONS.md](../DECISIONS.md). That file explains why; this one lists exactly what Java does. Test evidence is in [VERIFICATION.md](VERIFICATION.md).

## Import

- Import all starter data in Java; never use Python loaders or AI arithmetic.
- Store source rows as raw JSON with snapshot identity. Typed domain objects are rebuilt in memory at startup. Rules, drafts and the ledger have their own typed tables.
- Hash file contents to identify an immutable snapshot. A failed import never publishes a partially ready snapshot.
- PO identity is `po_id` only. Never deduplicate PO lines (931 twin pairs are separate supply).
- History averages exclude `MISSING_FEED` weeks from sell-out denominators; valid zeros stay zeros. Show valid observation counts.
- Forecast demand is authoritative. Promotional lift is never applied a second time.

## Weekly accounting

1. Start with W34 supplied opening stock, then the previous week's ending stock.
2. Apply permitted PO receipt changes and receive prior-week standard transfers.
3. Reserve all outbound transfers against this pre-expedited pool. Same-week expedited receipts can meet retail demand but cannot fund another same-week transfer.
4. Remove reserved transfers, add same-week expedited receipts, then fulfill retail demand.
5. Record shortages as lost sales, calculate costs, and carry ending stock forward.

| Rule | Detail |
|---|---|
| Units | Nonnegative integers. Duplicate actions are aggregated before limit checks. Illegal actions are rejected, never clamped |
| Horizon | W41 standard transfers stay in transit: freight is charged in W41, no arrival is credited. Pull-forwards before W34 are rejected |
| PO changes | Reference line IDs; combined changes cannot exceed a line's units. On Water and Port Dwell lines are immutable; EOL SKUs get no new pulls. Deferral moves units past W41 without cancelling them |
| PO fees | $55 pull-forward billed in the earlier receipt week; $12 deferral billed in the original receipt week |
| SLA | Aggregate fulfilled ÷ demand per DC and week. Below threshold, every short unit is fined, × 1.5 in W35, W36, W39 and W40. Zero demand is service-complete |
| Money | BigDecimal, full precision internally, cents HALF_UP for display |
| WOS and overflow | Fixed SKU/DC average demand over the eight weeks. Overflow units = max(0, ending − 10 × average), at $6 per unit per week. Zero average demand with stock: all units overflow; shown without Infinity or NaN |
| Total | Lost margin + compliance fees + freight + PO fees + holding + overflow. Net savings = baseline − planned |

## Capacity

| Signal | Rule |
|---|---|
| Dock outbound capacity | Hard limit on inter-DC transfer units shipped per DC and week (retail demand alone exceeds it at 4 of 5 DCs) |
| Pallet capacity | Headroom = `max_pallet_capacity − current_utilized_pallets` (West: 350), units converted with `pallet_qty`. Warn above headroom; reject only where a plan exceeds headroom by more than the baseline does |
| Zero-grace promotions | 24 flagged placements in the starter calendar. Positive SKU/DC/week shortages link to their baseline or simulated inventory row |

## Rule types

| Rule type (code) | Key fields | Java effect |
|---|---|---|
| Transfer lane cap (`LANE_CAP`) | from DC, to DC, mode, weeks, max units | Hard limit on summed transfer units for that lane, mode and week |
| Expedited spend threshold (`EXPEDITE_THRESHOLD`) | weeks, USD per week | Plan stays valid; approval needs an executive sign-off note above it |
| Overflow rate change (`OVERFLOW_RATE`) | DC, rate, weeks | Changes the overflow charge for those weeks |
| PO / port lock (`PO_LOCK`) | PO, SKU, DC or port, weeks | Blocks pull-forward or deferral of matching lines |
| Advisory (`ADVISORY`) | free text, scope | Shown with citation; no calculation effect |
| Conflict (`CONFLICT`) | sources | Not applied; blocks approval until resolved |

**Precedence layers.**

| Layer | Source | Can it change? | Example |
|---|---|---|---|
| 1 · Fixed policy | The brief | Never | 1-week standard lag, $55/$12 PO fees, 1.5× promo penalty, 10-week overflow threshold |
| 2 · Snapshot facts | CSV files | Only with a new snapshot | Stock, POs, freight rates, demand |
| 3 · Message rules | Extracted messages | By later messages on the same scope | W34 West → Northeast standard cap |

A message that would contradict layer 1, or change a snapshot field outside its rule type, is stored as a conflict and not applied.

## Extraction

| Concern | Current behavior |
|---|---|
| Unit of work | One distinct normalized text, keyed by text hash, model and prompt version. Results attach to every `msg_id` and timestamp sharing the text |
| Starter feed | Results ship in `backend/src/main/resources/rules/operations.json`, keyed by the message file's hash, model and prompt version. Startup never calls the provider |
| Changed starter file | A changed import starts at revision 0. The background worker validates matching SQL or bundled extractions and extracts unseen texts. It checkpoints completed bodies, retries after five minutes and activates the complete set of current message IDs and timestamps in a single transaction |
| Reviewer message | Extracted on submission through the same schema (two concurrent calls at most), then published as a new rule version |
| Versioning | Every simulation and approval records the rule version |
| Reviewer message extraction failure | The server returns HTTP 503. The previous rules stay active for simulations and approvals. The form keeps the message text so the reviewer can manually retry by selecting **Extract and publish** again. |

## AI runtime

- Model `claude-sonnet-5-5`, effort high, adaptive thinking, JSON Schema output for extraction. No `temperature`, `top_p` or `top_k`; no forced `tool_choice`. Explicit handling of the `refusal` stop reason is not yet implemented.
- `ANTHROPIC_API_KEY` comes from SSM Parameter Store on AWS and the process environment locally. Never committed.
- Each provider call has a fixed timeout and the SDK does not retry (`maxRetries(0)`), so retries never multiply across layers. Provider errors and credentials never reach the client.
- If only the narrative fails, the Java result is still shown.
- Chat and message requests have size limits, and provider calls have their own concurrency limits, to cap abuse and cost. A circuit breaker was planned and is not implemented.
- An incomplete starter import or a conflict in the active rules blocks new approvals. A failed reviewer submission creates no pending rule, so an otherwise valid plan can still be approved under the active rules.
- Logs record request IDs, failure categories, elapsed time and snapshot and plan versions, never secrets or whole conversations. No permissive production CORS.

## Approval

| Check | Why |
|---|---|
| Drafts are saved on the server by version; out-of-order simulation responses are discarded | Work survives interruptions; every alternative is compared with the same snapshot |
| Approval locks the draft and rule version and re-simulates in one transaction; empty, stale, unverified or violating plans are blocked | A carrier revision between preview and approval must be seen before acceptance |
| Reviewer name required; sign-off note required above the expedited threshold | Preserves the business reason for extra spend; the name is self-reported under a shared login |
| One ledger entry per draft version; a retried request ID returns the original receipt; a changed retry conflicts | A double click never counts savings twice |
| The entry stores lines, routes, weeks, fees, baseline and planned costs, savings, reviewer, rule evidence, and snapshot, draft, rule and engine versions | A later rate change cannot alter what was approved |

## AWS settings

| Setting | Value |
|---|---|
| Template | `infra/runtime.yml` (VPC, EC2, IAM, CloudFront), `infra/registry.yml` (ECR, GitHub OIDC role) |
| Instance | t3.medium; root and data volumes gp3, encrypted; data volume `DeleteOnTermination: false` |
| Login | CloudFront Function checks shared reviewer credentials, shared privately |
| Origin | Port 80 open only to the CloudFront origin-facing prefix list; `X-Workbench-Origin` secret header checked by `OriginAccessFilter` |
| Compose | Frontend on `FRONTEND_BIND`/`FRONTEND_PORT` (`127.0.0.1:3000` locally, `0.0.0.0:80` on EC2); backend and database internal |
| Deploy | `infra/deploy-release.py <instance> <commit>` installs a tested release through SSM |
| Frontend build | `BACKEND_URL=http://backend:8080` fixed at image build time |

## Backup and restore

| Step | Status |
|---|---|
| Host failure | EC2 automatic recovery keeps the same volumes |
| Lost instance | The data volume survives; attach it to a replacement |
| Daily snapshots (Data Lifecycle Manager, 7-day retention) | Deferred beyond submission |
| Restore script through SSM (stop Compose, swap in a volume from the chosen snapshot, start, check health) | Deferred beyond submission |
| EBS volume restore rehearsal | Deferred beyond submission |
| Reviewer session reset | Operator command through SSM archives PostgreSQL, clears reviewer state, and reloads starter rules. CI restores the archive into a separate database and checks the original approval. The archive shares the EBS volume. |
| Optional nightly `pg_dump` to S3 | Deferred |

## Delivery practice

- Focused commits with relevant tests, pushed at milestones and before breaks. `main` stays buildable; shared history is never rewritten.
- The README lists the public URLs (`/` and `/api/portfolio` on the CloudFront domain) and how reviewers receive the login.
- Data reset and setup are documented so reviewers can inspect imported data without a live model.
