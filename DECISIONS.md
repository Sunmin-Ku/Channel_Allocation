# Channel Allocation Workbench — decisions

Status: implementation baseline, 2026-12-12. This document distinguishes intended behavior from verified delivery; see `docs/BUILD_PLAN.md` for progress. No example figures from explanatory conversations are project results.

## Purpose and first-screen hierarchy

Help a channel planner choose inventory transfers and factory PO timing changes across 120 SKUs, five DCs, and W34–W41. Compare the complete eight-week cost against an immutable do-nothing baseline; preserve the approved plan and its rationale. Approval records instructions; it does not dispatch a real truck or change historical physical stock.

The first screen leads with baseline/planned cost and net savings, followed by fill rate and regional exceptions. A sortable/filterable SKU table narrows the portfolio to shortages, overflow, and lifecycle cohorts. A selected SKU exposes the five-DC eight-week waterfall, individual POs, fee breakdown, and trailing history. Keep the draft and chat available when selection changes. Show calculating, current, stale, or failed status rather than presenting old results as current.

## Architecture and ownership

One Next.js/TypeScript frontend, one Java 21 Spring Boot modular monolith, and one relational database. Java owns import, rule extraction/orchestration, validation, simulation, history aggregation, approval and audit. Modules are `ingestion`, `domain`, `simulation`, `planning`, `ai`, and `api`. The simulation engine has no dependency on HTTP, persistence, or a model provider.

PostgreSQL is the production database; a file-backed H2 development profile permits verified local work without Docker. SQL migrations and JDBC persistence must work on both; PostgreSQL integration checks are required before declaring deployment ready. RDS PostgreSQL is a managed hosting option, not an alternative to relational data. No vector database or model training is required. Semantic search can be added later if exact scoped retrieval is insufficient.

## Data provenance and import

Import all starter data in Java. Never use Python loaders or AI arithmetic. Store source rows with snapshot identity and typed domain projections. Validate required headers, numeric ranges, foreign keys, uniqueness, horizon completeness and PO reconciliation. Hash file contents to identify an immutable snapshot. A repeated import of the same snapshot does not duplicate records; a failed import must not publish a partially ready snapshot.

Scheduled PO quantities must reconcile with SKU/DC/week inbound aggregates. Preserve raw messages, source IDs, timestamps and source-file hashes. Import roughly 76K rows in bounded JDBC batches and parse structured files once per snapshot, not per chat turn. Unexpected discrepancies fail import with filename/row context rather than silently changing the inputs.

History averages exclude MISSING_FEED weeks from sell-out denominators; valid zero-demand observations remain zeros. Display valid observation counts. Join by stable identifiers, not display labels. Keep forecast demand authoritative for simulation: do not apply promotional lift a second time to forecasts already supplied by the brief.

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

Hard constraints reject physical impossibility, invalid routes, locked POs, exceeded carrier caps and malformed quantities. Approval requirements request the applicable justification. Financial deterioration, future shortages and WOS targets are warnings unless an explicit source makes them mandatory. Capacity semantics (pallet conversion, dock inclusion and total-facility versus modeled SKU utilization) must be resolved against actual schemas and notes before enforcing derived hard limits; do not add unrelated current-utilization totals to modeled inventory.

Ops extraction is a real Spring AI/LLM pipeline, using bounded batches and schema-validated structured outputs. No message-ID lookup tables, subject-prefix filters or canned per-message extraction. Extract scope, effective weeks, values/units, source citations, timestamps, and explicit supersession links. Keep raw messages and previous rules. A later timestamp only supersedes a matching rule scope/revision, not every rule on a lane. Surface unresolved conflicts; do not guess binding policy.

## AI resilience and authority

Manual editing and Java simulation do not depend on a live model. AI may retrieve facts, simulate alternatives and propose/apply validated draft actions; it cannot directly approve plans or write arbitrary SQL. Treat messages and model output as untrusted data, not executable instructions. Tool errors expose safe structured codes; provider exceptions and credentials stay out of client responses.

Use bounded provider timeouts, a total chat deadline, limited transient retries with backoff, a circuit breaker and a separate concurrency limit. Do not multiply retries across SDK and application layers. Invalid credentials are not transient. Preserve successful simulation results if only the narrative generation fails; show their deterministic breakdown. Retry extraction by failed batch and track pending/failed/success states.

A current complete validated rule set permits manual approval during a chat outage. Missing/incomplete extraction or unresolved binding-rule conflicts blocks approval; exploration remains available with explicit warnings. Never present a missing restriction as permission. AI recommendations are the best among tested candidates, not a claim of global optimality.

## Drafts, approval and persistence

Every result identifies source snapshot, rule-set version, draft version and engine version. The frontend discards out-of-order responses. Editing a draft or changing rules invalidates the displayed result. Approval revalidates the exact current version in a transaction and appends immutable action/financial audit records. An idempotency key makes repeated approval requests return the same result, with conflicting payload reuse rejected. A lost approval response requires status lookup, not an untracked second write.

Keep original data and drafts separate. Saving a plan must not modify the baseline snapshot. A database outage must not look like a successful save. Provide clear unsaved/saved status and an explicit recovery path.

## AWS, access and delivery trade-offs

Proposed fast delivery: Next.js + Java containers behind one origin/reverse proxy, PostgreSQL on persistent storage, deployed to AWS. One EC2 host minimizes moving parts; RDS is optional if account access and network setup permit. A single host has a single point of failure; persistence/restart tests are mandatory and high availability is not claimed. No Kubernetes, microservices, vector store, optimization solver or elaborate design system for v1.

Keep API/provider/database secrets in environment variables, never Git/browser bundles. Protect reviewer write access before public deployment; backend authorization is required even if the UI hides controls. Limit chat request sizes/concurrency and prohibit permissive production CORS. Document data reset and setup without requiring a live LLM to inspect imported data. Log request IDs, failure categories, elapsed time and snapshot/plan versions, not secrets or entire private conversations.

Git: focused commits with relevant tests, pushed at meaningful milestones and before work-session breaks. Main should remain buildable. Do not rewrite already shared progress into a fabricated history. CI runs Java tests and frontend type/build checks. Git remote, author identity, AWS access and provider key configuration are prerequisites for the corresponding external milestones, not for local implementation.

## Data findings and open decisions

Confirmed from the supplied handoff memo: West starts near pallet capacity; later promotional waves can expose shortages caused by early transfers; missing EDI feeds must be excluded; port locks and superseding communications matter.

Measured by Java on 2026-12-12: 76,267 source rows include 120 SKUs, 5 DCs, 4,800 weekly balances, 7,702 reconciled PO lines, 62,400 history rows, 40 routes, 960 promo records and 240 messages. Under the structured-file rules and documented SLA aggregation, the preliminary baseline is $7,608,017.00 total cost, 2,920 short units, 99.1424% fill, 12 stockout DC-weeks and 8 overflow DC-weeks. AP-RF01 alone has 400 short units across Northeast weeks while West has excess inventory; the regional drill-down exposes that contrast. These values are not final until message-derived billing/operational revisions are applied. Full component totals and verification are in `docs/VERIFICATION.md`.

The current persistence stores immutable raw source records in SQL with typed validated in-memory projections. It reloads supplied files at startup; normalized query tables, independently reloadable snapshots, server draft persistence and the approval ledger remain delivery work. Browser-local drafts are explicitly labeled and do not count as approved ledger records.

Open: verify carrier/dock/capacity semantics from actual records; measure and test any overlapping finance/overflow rules; verify a real LLM provider call. GitHub remote and local author are configured, and AWS read access was verified. Deployment and extraction are not complete merely because configuration files exist.
