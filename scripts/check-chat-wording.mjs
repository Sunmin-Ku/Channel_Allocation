// Read-only acceptance checks on a running planner with the unmodified starter rules and live chat.
import assert from "node:assert/strict";

const base = process.env.PLANNER_URL || "http://127.0.0.1:3000";
const headers = {"Content-Type":"application/json"};
if (process.env.PLANNER_AUTHORIZATION) headers.Authorization = process.env.PLANNER_AUTHORIZATION;
const portfolioResponse = await fetch(new URL("/api/portfolio", base), {headers});
assert.equal(portfolioResponse.status, 200);
const {snapshotId, baseline, products, backendVersion} = await portfolioResponse.json();
assert.equal(baseline.totalCost, 7608017);
assert.equal(products.reduce((sum, item) => sum + Math.round(item.totalCost * 100), 0), 760801700);
assert.equal(baseline.stockoutDcWeeks, 12);
assert.equal(baseline.overflowDcWeeks, 8);
assert.equal(baseline.promotionRisks.length, 24);
const simulationResponse = await fetch(new URL("/api/simulations", base), {method:"POST", headers,
  body:JSON.stringify({snapshotId, draftVersion:1, actions:[{type:"TRANSFER", sku:"AP-RF01", fromDc:"West",
    toDc:"Northeast", week:34, mode:"Expedited_Team", units:450}]})});
assert.equal(simulationResponse.status, 200);
const simulation = await simulationResponse.json();
assert.equal(simulation.planned.totalCost, 7352957);
assert.equal(simulation.netSavings, 255060);
assert.deepEqual(simulation.financeChecks, [{week:34, spend:36900, threshold:18000, source:"MSG-182"}]);
console.log("Testing", backendVersion);

const coastal = ["Coastal Appliance","same 80 products","5,083","5,114","40 products","unknown"];
const latest = ["Coastal Appliance","same 120 products","7,783","7,781","2026-W32","2026-W33","-2 units"];
const plan = ["38 transfers","$6,457,117.00","$1,150,900.00","100.00%"];
const week = ["W35 · AP-RF01 · Northeast · 260 forecast demand, 180 units short", "400 units short"];
const threshold = ["$18,000.00","MSG-182","650 combined units (MSG-168)","350 combined units (MSG-042)"];
const cases = [
  ["Did Coastal sell less in W31?", coastal],
  ["What were Coastal Appliance's sell-out numbers in week 31 compared to week 30?", coastal],
  ["coastal w31 sales drop?", coastal],
  ["What was Coastal Appliance's total sell-out in W31?", coastal],
  ["How did sell-out at the Southeast retailer change between 2026-W30 and 2026-W31?", coastal],
  ["Is Coastal's consumer demand slowing? Compare the last two weeks of POS data.", latest],
  ["How can we reach 100% fulfillment?", plan],
  ["What's the cheapest way to eliminate all shortages?", plan],
  ["give me a plan with zero stockouts", plan],
  ["how do we get to 100 percent fulfilment across the network", plan],
  ["Can we fill every unit of W34-W41 demand? What would it cost?", plan],
  ["How short is AP-RF01 in the Northeast in W35?", week],
  ["rf01 NE w35 short units?", week],
  ["Will Apex run out of AP-RF01 during the Labor Day circular?", [...week, "W36 · AP-RF01 · Northeast"]],
  ["French-Door Fridge Pre-01 shortfall at Newark week 35", week],
  ["What's the expedited freight approval threshold?", threshold],
  ["When do I need executive sign-off for expedited shipping?", threshold],
  ["Is there a weekly spend limit on Expedited_Team freight?", threshold],
  ["Compare Coastal's W33 sales with W32", latest],
  ["Compare Metro Home's W31 sales", ["Metro Home","8,115","7,909"]],
  ["100% fulfillment in the Northeast", ["Northeast","18 transfers","$6,815,807.00"]],
];
let failures = 0;
for (const [question, expected] of cases) {
  const response = await fetch(new URL("/api/assistant", base), {method:"POST", headers,
    body:JSON.stringify({snapshotId, question, actions:[], history:[]})});
  const answer = response.ok ? (await response.json()).answer : `HTTP ${response.status}`;
  const passed = expected.every(fragment => answer.includes(fragment))
    && (!expected.includes(week[0]) || answer.startsWith(week[0]));
  console.log(passed ? "PASS" : "FAIL", question);
  if (!passed) { failures++; console.error(answer.slice(0,420)); }
}
assert.equal(failures, 0);
