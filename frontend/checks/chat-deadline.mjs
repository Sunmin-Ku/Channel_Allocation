// Exercise the real Next.js rewrite and browser UI with a silent, delayed upstream.
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import http from "node:http";
import { chromium, expect } from "@playwright/test";

const [portfolioFile, plannerUrl, upstreamPort] = process.argv.slice(2);
const portfolio = JSON.parse(await readFile(portfolioFile, "utf8"));
const action = {type:"TRANSFER", sku:"AP-RF01", fromDc:"West", toDc:"Northeast", mode:"Standard_LTL", week:34, units:20};
const delayed = "Review my draft before the deadline.";
const overdue = "Review my draft after the deadline.";
const attempts = new Map();
const requests = [];
const upstream = http.createServer(async (req, res) => {
  function reply(body) {
    res.writeHead(200, {"Content-Type":"application/json"});
    res.end(JSON.stringify(body));
  }
  if (req.url === "/api/portfolio") return reply(portfolio);
  if (req.url === "/api/approvals") return reply([]);
  if (req.url !== "/api/assistant") { res.writeHead(404); res.end(); return; }
  const chunks = [];
  for await (const chunk of req) chunks.push(chunk);
  const body = JSON.parse(Buffer.concat(chunks));
  requests.push(body);
  const n = (attempts.get(body.question) ?? 0) + 1;
  attempts.set(body.question, n);
  const delay = n > 1 ? 0 : body.question === overdue ? 75000 : 55000;
  const timer = setTimeout(() => reply({answer:"Draft reviewed.", scenario:null, canAdd:false}), delay);
  res.once("close", () => clearTimeout(timer));
});
await new Promise((resolve, reject) => upstream.once("error",reject).listen(Number(upstreamPort), "127.0.0.1", resolve));
let browser;
try {
  browser = await chromium.launch({executablePath:process.env.CHROME_PATH});
  async function exercise(question) {
    const page = await browser.newPage();
    await page.addInitScript(({snapshotId, action}) =>
      localStorage.setItem("allocation-draft-v1", JSON.stringify({snapshotId, actions:[action]})),
      {snapshotId:portfolio.snapshotId, action});
    await page.goto(plannerUrl);
    const input = page.getByLabel("Message AI assistant");
    await input.fill(question);
    const send = page.getByRole("button", {name:"Send", exact:true});
    const start = performance.now();
    const response = page.waitForResponse(r => r.url().endsWith("/api/assistant"), {timeout:85000});
    await send.click();
    const status = (await response).status();
    const elapsed = (performance.now()-start)/1000;
    if (question === delayed) {
      assert.equal(status, 200);
      assert.ok(elapsed >= 54 && elapsed < 65, `Unexpected 55-second response time: ${elapsed}s`);
      await expect(page.getByRole("log")).toContainText("Draft reviewed.");
    } else {
      assert.ok(status >= 500, `Expected a proxy timeout; got ${status} after ${elapsed}s`);
      assert.ok(elapsed >= 58 && elapsed < 73, `Unexpected proxy deadline: ${elapsed}s`);
      await expect(page.getByRole("log")).not.toContainText("Draft reviewed.");
      await expect(page.locator("#planner-assistant").getByRole("alert")).toContainText("Retry");
      await expect(input).toHaveValue(question);
      await send.click();
      await expect(page.getByRole("log")).toContainText("Draft reviewed.");
    }
    const turns = requests.filter(turn => turn.question === question);
    assert.equal(turns.length, question === delayed ? 1 : 2);
    for (const turn of turns) assert.deepEqual(turn.actions, [action]);
    console.log(`${question} HTTP ${status} in ${elapsed.toFixed(2)}s. Draft retained.`);
    await page.close();
  }
  await Promise.all([exercise(delayed), exercise(overdue)]);
} finally {
  await browser?.close();
  upstream.closeAllConnections();
  upstream.close();
}
