# Verification record

## Reviewer wording and freight comparisons · December 13

Release `92669dc` passed the [Java, frontend, PostgreSQL browser and image publishing checks](https://github.com/Sunmin-Ku/Channel_Allocation/actions/runs/49192270979). All 21 live questions passed on both localhost and authenticated CloudFront with backend build `361eb268ed`. A Chrome session on CloudFront also confirmed the stockout label, Coastal’s W31 answer and the persistent fulfillment suggestion.

Run `node scripts/check-chat-wording.mjs` against a running planner with starter rules and live chat. The script uses an empty draft and exercises 21 questions through the frontend API. It also reconciles the product totals with the portfolio, checks the 24 promotion alerts and simulates the 450-unit expedited transfer.

| Reviewer question or check | Verified result |
|---|---|
| “Last two weeks” after a discussion of Coastal W31 | W32 → W33, 7,783 → 7,781 units across the same 120 products. Asking specifically about W31 still compares the 80 products that reported in both weeks. |
| “French-Door Fridge Pre-01 shortfall at Newark week 35” | The first line reports Northeast AP-RF01, 260 forecast units and 180 short. In a separate draft with 150 units arriving, the same question reports 30 short. |
| “Southeast retailer” and “Apex … during the Labor Day circular” | The first resolves to Coastal Appliance. The second resolves to Northeast and reports both W35 and W36 for AP-RF01. |
| Expedited freight sign-off | The answer identifies the $18,000 weekly network threshold (MSG-182) and gives the sources for the two W34 standard lane caps. The 450-unit simulation still triggers sign-off on $36,900 freight and saves $255,060. |
| Full-service alternatives | Java independently simulates the 71- and 26-transfer alternatives. Each incurs $52,440 freight and $6,522,107 total cost. Freight is charged per unit on each lane and mode. The optimizer's 38 transfers cost $6,457,117 and fulfill the same demand. |
| Browser controls | The overview and simulation results use “Stockout DC-weeks” and “Overflow DC-weeks.” General suggested questions remain available after the first answer. |

## Reviewer reset, message evaluation and chat deadline · December 13

Release `a07bd06` passed [the CI release checks](https://github.com/Sunmin-Ku/Channel_Allocation/actions/runs/49184481365), including the disposable database reset and restore, 19 browser scenarios and the delayed upstream test. After deployment, SSM archived the live database on the encrypted data volume and reported a healthy backend with 240 starter messages, zero drafts and zero approvals. CloudFront and localhost reported build `095886f95c`. CloudFront returned starter revision 1, VERIFIED status and the $7,608,017 baseline. The post-reset fulfillment question reached 100% with 38 transfers in 9.68 seconds.

| Check | Observed outcome |
|---|---|
| Separate PostgreSQL 16 database | Saved a draft, approved it and published a message at revision 2. The SSM reset script archived the database, restored starter revision 1 with 240 source messages, cleared drafts and approvals, and returned the $7,608,017 baseline. A second run exited cleanly. Restoring the archive into another empty database recovered the revision, draft and signed approval. |
| Five synthetic operations messages, live Sonnet 5.5 | The first run discarded a tentative capacity warning. With extraction prompt v2, two consecutive runs passed all five cases. The model returned an advisory for vague capacity, a conflict for the attempted fee change, and only nonbinding results for the model-directed instruction and garbled text. The Spanish W35 cap was enforced at 600. In every case Java still enforced MSG-168 in W34 and charged $110 for a two-unit PO pull. |
| Starter bundle | Re-extracted all 44 distinct texts. All binding fields across the eleven carrier, PO, spend and overflow directives matched the previous bundle. |
| Production frontend, controlled upstream | A 55-second response reached the browser in 55.12 seconds. A response held for 75 seconds produced HTTP 500 at 60.11 seconds via the Next.js proxy. The browser retained the question and the original transfer, and retry succeeded with the same draft. |
| Reviewer CloudFront endpoint, ordinary traffic before release | Three complete fulfillment turns took 9.26, 4.62 and 4.56 seconds. Each returned 38 transfers and 100% fulfillment. The controlled delay was exercised separately from the shared reviewer site. |

## Changed starter messages and zero-grace promotion alerts · December 13

Release [`ee448ee`](https://github.com/Sunmin-Ku/Channel_Allocation/commit/ee448eef68eb27f64a09b8a30b4aec2b767dd5d8) passed the Java, frontend, PostgreSQL browser and ECR jobs in [GitHub Actions](https://github.com/Sunmin-Ku/Channel_Allocation/actions/runs/49181466007). SSM reported a successful rollout. Localhost and authenticated CloudFront both returned backend `fc22c1a0ac`, 24 baseline promotion shortfalls and a baseline cost of $7,608,017. The 180 → 30 → cleared browser walkthrough also passed through CloudFront using an unsaved draft.

- An isolated copy of the starter file changed only the body of MSG-168. With Sonnet 5.5 at high effort and an empty test database, the running backend advanced from `PENDING_EXTRACTION` to `VERIFIED`. A simulated 621-unit W34 standard shipment was rejected with the new 620-unit cap and MSG-168 citation.
- The regression test interrupts the provider, checks that zero source rows become active and then retries. Previously completed text is reused, two identical new notices share one extraction, and all 240 source IDs are linked at revision 1.
- The browser test opens AP-RF01 in Northeast W35 from the alert, simulates 150 standard units arriving in W35 and follows the revised alert to the planned row. A further 30 units clears the alert. No approval is involved.

## Executive walkthrough release · December 13

Release `1069b7b` passed the Java, production frontend, PostgreSQL browser and ECR publish jobs in [GitHub Actions](https://github.com/Sunmin-Ku/Channel_Allocation/actions/runs/49158340471). SSM reported a successful rollout on the reviewer EC2 instance. The local and authenticated CloudFront portfolio endpoints both reported backend `0.1.0-SNAPSHOT · 4a7f2ab409`.

| Browser check on localhost and CloudFront | Result |
|---|---|
| Open the planner in a fresh session | The opening portfolio summary displayed $7,608,017 before choosing a product. |
| Ask “Did Coastal sell less in W31?” | The live assistant returned the Java matched-cohort comparison. Sales rose from 5,083 to 5,114 across 80 products. Forty W31 reports were missing and the full retailer total was unknown. |
| Simulate 450 AP-RF01 units from West to Northeast, expedited in W34 | The product’s planned cost table showed eight weekly rows. The draft projected $255,060 in eight-week net savings. |
| Ask “Draft the approval note for this plan.” | The note gave lost margin of $896,500 → $708,500, penalties of $131,520 → $62,400, and freight of $0 → $36,900. It cited the 650-unit standard cap (MSG-168) and the $18,000 expedited sign-off threshold (MSG-182). Verification ended at the note preview. |

The Java regression for PO revisions exercised an eligible released PO, the PO still frozen by the replacement, a week outside the replacement interval, and fixed port and EOL locks. The PostgreSQL browser suite also checked the summary before product selection and both weekly cost tables.

## Four pre-submission checks repeated on December 13

| Check | Observed result |
|---|---|
| Reviewer message and simulation | The opt-in Spring MVC test posted two synthetic notices through `POST /api/ops-messages` with the real Anthropic provider and an isolated database. A W35 allowance of 600 blocked 651 units. A revision naming the first notice raised the allowance to 700 and the same transfer passed with the new citation. |
| Approval audit | A saved two-line PO plan was approved and read back from ledger history. Bringing two units forward from W37 to W36 recorded $110 in W36. Deferring three W38 units past W41 recorded $36 in W38. The recorded net savings matched the simulated comparison. The transfer approval test also covered required sign-off, retry handling and preservation of the signed costs after an overflow-rate change. |
| Provider request | A live synthetic message review returned a verified source quote. A separate loopback capture of the SDK request showed `claude-sonnet-5-5`, adaptive thinking, high effort and JSON Schema output. The serialized request omitted `temperature`, `top_p` and `top_k`. |
| Hosted reviewer environment | The authenticated CloudFront portfolio, rule evidence and ledger GET endpoints returned 200. The live browser displayed the ledger and the message publishing form. SSM confirmed that the running Java container selected Anthropic, had a key present, could read the starter feed, and passed its curl healthcheck. The running backend, database and frontend had limits of 2 GiB, 1 GiB and 512 MiB respectively. Synthetic rule publications and approvals used isolated test databases. |

To repeat the live revision test with a server-side `ANTHROPIC_API_KEY` configured, run the following from the repository root:

```bash
LIVE_OPS_UPDATE=true mvn -f backend/pom.xml -Dtest=LiveOperationalUpdateTest test
```

## Submission checks on December 13

| Check | Evidence |
|---|---|
| Live structured extraction | Spring Boot 4, Spring AI 2.x and Sonnet 5.5 at high effort returned schema-valid results with adaptive thinking. Both extractors omit temperature, top-p and top-k. The synthetic quote test verified the live response against the input. A separate loopback capture of the serialized SDK request confirmed model, adaptive thinking, high effort and JSON Schema, with all three sampling fields absent. |
| Starter coverage | 240 source messages, 44 distinct normalized bodies and 44 live extractions. The release bundle is keyed by the message file hash, model and prompt version. Every extracted quote was checked against its source body. |
| Unseen revision | An isolated live test published a W35 limit of 600 followed by a named revision to 700. Java rejected 651 with the first citation and accepted it with the second. |
| Financial integrity | A West overflow revision increased baseline and draft costs. The earlier approval retained its original amounts. Stale submissions and conflicting request-ID reuse were rejected. The entire signed ledger entry matched after restarting the file-backed Java service. |
| Reviewer workflow | All 14 Playwright tests passed locally. The ledger test required sign-off for $36,900 expedited freight, approved one saved version, and reopened its record and fee in a fresh session. |
| EC2 configuration | SSM reported the running backend provider as `anthropic`, key present, `curl` present and starter data present. No credential values were collected. |

To export a new packaged bundle optionally, configure the server-side Anthropic key, set `OPS_EXPORT_DIR` to a new absolute output directory and run `mvn -f backend/pom.xml -Dtest=ExportOperationalRulesTest test`. The exporter reuses completed body files if interrupted. Review the resulting `operations.json` before packaging it in `backend/src/main/resources/rules/`.

## Transfer conversation on localhost

The local walkthrough starts with an empty draft. The planner asks about 651 units of AP-RF01 from West to Northeast by standard freight, changes the ship week, then asks about savings.

| Planner action | Expected result |
|---|---|
| Ask about W34 | Java blocks the transfer at the 650-unit limit and cites MSG-168. |
| Ask “What if I wait until W35?” | The conversation retains the product, route, mode and quantity. Java applies MSG-231. The transfer arrives in W36 and Northeast still has a 180-unit shortage in W35. |
| Ask about savings | Java compares the full draft with doing nothing. For this single transfer the projected cost falls from $7,608,017 to $7,465,667 across W34–W41. |
| Add to draft and review results | The shared editor contains one W35 adjustment. The portfolio shows $142,350 in estimated savings. |

The live provider test in `LiveMessageReviewTest` exercises the three questions with Sonnet 5.5 at high effort. Browser regression tests exercise confirmation and an unavailable provider using controlled chat replies and the real Java planning API.

## Local environment

macOS ARM64; project-local Java 21.0.13.1, Maven 3.9.11, Node.js 22.24.0. Tool archives were downloaded from official sources and checksums verified. Spring Boot 4.0.10 / Spring AI 2.0.3 / OR-Tools 9.14, Next.js 16.5.1 / React 19.3.1. Exact frontend dependency versions are locked in package-lock.json.

## Verified on 2026-12-12 (history)

First runnable workbench, before the Spring Boot 4 upgrade, the rules, the ledger and the assistant. The current checks are in the December 13 sections above.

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

## Boot 4 and first live message review

All 15 existing Java tests passed on Spring Boot 4.0.10 and Spring AI 2.0.3. A separate opt-in test retrieved a synthetic message from a test database, called Sonnet 5.5 at high effort, parsed schema-constrained output and verified its quotation against the source. Full-dataset extraction and enforcement remain pending.
Both Playwright browser scenarios passed locally against the upgraded API and production frontend build.

## First AWS reviewer release

Deployed source `b43afa2` through a passing [GitHub Actions run](https://github.com/Sunmin-Ku/Channel_Allocation/actions/runs/49031685197). EC2 pulled immutable ECR tags. Java, PostgreSQL and Next.js run on one t3.medium in us-east-1. The separate 12 GiB data volume is encrypted and retained on termination.

| Check | Observed result |
|---|---|
| Reviewer entry | CloudFront returned 401 on both the anonymous page and anonymous portfolio request. The authenticated page returned 200 and the API listed 120 products. |
| Origin access | A direct connection from outside AWS to EC2 port 80 timed out. On the host, Next.js and the Java API each returned 403 without the origin secret. |
| Planner path | A live browser added and simulated a 20-unit AP-RF01 expedited transfer from West to Northeast in W34. The API reported $10,000 projected W34–W41 savings under the current structured-file rules. |
| Persistence | A browser saved and reopened a draft. A separate saved 20-unit draft reopened with the original actions after the database, API and frontend containers restarted. CI also verified that a stale second browser cannot overwrite a newer version. |
| AI | A real browser requested a review of MSG-168 through CloudFront and displayed the source citation returned by Sonnet 5.5 at high effort. The API validates the quoted excerpt against the stored message. |
| Startup | During the first launch the page served before Java had finished importing data. Compose now gates frontend startup on Java’s health endpoint. |

### Outstanding at the first release

Full operational extraction and supersession, binding rules in the simulation, physical-capacity and promotion guardrails, sign-off and idempotent approval, tool-grounded streaming copilot, snapshot restore and independent reviewer walkthrough remain open. The deployed path verifies message review and draft persistence. Projected savings can change when message-derived rules are applied.

## Carrier checks by shipment week

Sonnet 5.5 at high effort processed the 240 starter messages in six batches for carrier capacity. The release includes the extracted rules, exact source quotations, prompt version and input file hash. Java loads the matching bundle without contacting the provider during simulation. An updated message file needs a fresh carrier extraction. To regenerate in a configured environment, set `ANTHROPIC_API_KEY` and set `CARRIER_EXPORT_PATH` to an absolute output path, then run `mvn -f backend/pom.xml -Dtest=ExportCarrierRulesTest test`. Review the generated bundle before packaging it.

The simulation API integration test uses two products with sufficient West inventory. In W34, 400 + 250 standard units to Northeast pass. Adding one more unit returns HTTP 422 and cites MSG-168. Moving the 651 standard units in W35 returns HTTP 200 and cites MSG-231. Using expedited shipping in W34 also passes the carrier check. These carrier checks also run during ledger approval in the December 13 build.
