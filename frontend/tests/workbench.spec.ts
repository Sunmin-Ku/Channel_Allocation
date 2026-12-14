import { test, expect } from "@playwright/test";

test("real data, valid simulation, stale draft, impossible action and restored local draft", async ({ page }) => {
  const errors: string[] = []; page.on("pageerror", e => errors.push(e.message));
  await page.goto("/");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await expect(page.getByText("120 of 120 products")).toBeVisible();
  const portfolio = await (await page.request.get("/api/portfolio")).json();
  expect(portfolio.backendVersion).toMatch(/^\d+\.\d+\.\d+.* · [a-f0-9]{10}$/);
  await page.getByText("Technical details & sources", { exact: true }).click();
  await expect(page.getByText(`Backend ${portfolio.backendVersion}`, { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "Simulate changes" })).toHaveCount(0);
  await page.getByRole("button", { name: "Add adjustment" }).click();
  await expect(page.getByRole("button", { name: /Approve plan/ })).toHaveCount(0);
  await expect(page.locator("#results")).toHaveCount(0);
  await page.getByRole("button", { name: "Simulate changes" }).click();
  await expect(page.getByText("Simulation current")).toBeVisible();
  await expect(page.getByRole("heading", { name: "4. Review results" })).toBeVisible();
  await expect(page.getByText("Without adjustments", { exact: true })).toBeVisible();
  await page.getByLabel("Quantity", { exact: true }).fill("999999");
  await page.getByRole("button", { name: "Add adjustment" }).click();
  await expect(page.getByText("Changes added. Simulate again to refresh results.")).toBeVisible();
  await expect(page.locator("#results")).toHaveCount(0);
  await page.getByRole("button", { name: "Simulate changes" }).click();
  await expect(page.locator(".error[role=alert]")).toContainText("available before same-week transfers");
  await page.reload();
  await expect(page.getByRole("button", { name: "Simulate changes", exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await page.getByRole("button", { name: "Add adjustment", exact: true }).click();
  await expect(page.getByRole("button", { name: "Remove action 2" })).toBeVisible();
  expect(errors).toEqual([]);
});

test("filters, history and mobile layout remain usable", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await expect(page.getByText("120 of 120 products")).toBeVisible();
  await page.getByLabel("Find a product").fill("AP-RF01");
  await expect(page.getByText("1 of 120 products")).toBeVisible();
  await page.getByText("104-week retailer history · Northeast", { exact: true }).click();
  await expect(page.getByRole("img", { name: /104-week sell-in/ })).toBeVisible();
  await page.getByRole("button", { name: "Review operations messages" }).click();
  await expect(page.getByRole("heading", { name: "Operations message review" })).toBeVisible();
  await page.getByRole("button", { name: "Close", exact: true }).click();
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: "test-results/mobile.png", fullPage: true });
  await page.setViewportSize({ width: 1440, height: 1050 });
  await page.screenshot({ path: "test-results/desktop.png", fullPage: true });
});

test("a saved server draft reopens in a fresh browser context", async ({ page, browser }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await page.getByRole("button", { name: "Add adjustment" }).click();
  await page.getByRole("button", { name: "Save plan" }).click();
  await expect(page).toHaveURL(/draft=[\w-]+/);
  const second = await browser.newContext();
  try {
    const reopened = await second.newPage();
    await reopened.goto(page.url());
    await reopened.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
    await expect(reopened.getByRole("button", { name: "Save plan", exact: true })).toHaveCount(0);
    await reopened.getByRole("button", { name: "Add adjustment", exact: true }).click();
    await expect(reopened.getByRole("button", { name: "Remove action 1" })).toBeVisible();
    await page.getByRole("button", { name: "Save plan" }).click();
    await expect(page.getByText(/Saved version 2/)).toBeVisible();
    await reopened.getByRole("button", { name: "Save plan" }).click();
    await expect(reopened.locator("#draft").getByRole("alert")).toContainText("A newer version is saved");
  } finally {
    await second.close();
  }
});

test("draft controls appear after adding and hide when emptied", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  const add = page.getByRole("button", { name: "Add adjustment", exact: true });
  const simulate = page.getByRole("button", { name: "Simulate changes" });
  const save = page.getByRole("button", { name: "Save plan", exact: true });
  await expect(add).toBeVisible();
  await add.hover();
  await expect(add).toHaveCSS("cursor", "pointer");
  await expect(simulate).toHaveCount(0);
  await expect(save).toHaveCount(0);
  await add.click();
  await expect(simulate).toBeVisible();
  await expect(save).toBeVisible();
  await page.getByRole("button", { name: "Remove action 1" }).click();
  await expect(simulate).toHaveCount(0);
  await add.click();
  await page.getByRole("button", { name: "Clear all changes", exact: true }).click();
  await expect(save).toHaveCount(0);
  await expect(add).toBeVisible();
});

test("regional issues filter products and carry region into inventory and transfers", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  const data = await (await page.request.get("/api/portfolio")).json();
  for (const [region, kind] of [["Northeast", "shortage"], ["West", "overflow"]]) {
    await page.getByRole("button", { name: new RegExp(`^${region} ${kind === "shortage" ? "demand shortfall" : "extra storage cost"}:`) }).click();
    const affected = data.products.filter((p: { regions: { dc: string; shortUnits: number; overflowCost: number }[] }) => p.regions.some(r => r.dc === region && (kind === "shortage" ? r.shortUnits > 0 : r.overflowCost > 0)));
    await expect(page.locator(".product-link")).toHaveCount(affected.length);
    const product = page.locator(".product-link").first();
    const sku = (await product.getAttribute("data-sku"))!;
    await product.click();
    await expect(page.locator(".dc-tabs button[aria-pressed=true]")).toHaveText(region);
    await expect(page.locator("#draft")).toContainText(sku);
    await expect(page.getByLabel(kind === "shortage" ? "To" : "From", { exact: true })).toHaveValue(region);
    await expect(page.getByLabel("From", { exact: true })).not.toHaveValue(await page.getByLabel("To", { exact: true }).inputValue());
    await expect(page.locator("#results")).toHaveCount(0);
  }
  await page.getByRole("button", { name: "Show all products" }).click();
  await expect(page.getByText("120 of 120 products")).toBeVisible();
});

test("connected steps advance, navigate back, and invalidate results after edits", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  const progress = page.getByRole("navigation", { name: "Planning progress" });
  await expect(progress.getByRole("button", { name: "4. Results" })).toBeDisabled();
  await page.getByRole("button", { name: /^Northeast demand shortfall:/ }).click();
  await expect(progress.getByRole("button", { name: "2. Choose product" })).toHaveAttribute("aria-current", "step");
  await expect(page.locator("#portfolio")).toBeFocused();
  await page.locator(".product-link").first().click();
  await expect(page.locator("#draft")).toBeFocused();
  await expect(progress.getByRole("button", { name: "3. Adjustments" })).toHaveAttribute("aria-current", "step");
  await page.getByRole("button", { name: "Add adjustment", exact: true }).click();
  await page.getByRole("button", { name: "Simulate changes", exact: true }).click();
  await expect(progress.getByRole("button", { name: "4. Results" })).toHaveAttribute("aria-current", "step");
  await expect(page.locator("#results")).toBeFocused();
  await progress.getByRole("button", { name: "3. Adjustments, completed" }).click();
  await expect(page.locator("#draft")).toBeFocused();
  await page.getByRole("button", { name: "Add adjustment", exact: true }).click();
  await expect(progress.getByRole("button", { name: "4. Results" })).toBeDisabled();
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test("regional drill-down requires a choice and restored changes stay hidden until add", async ({ page }) => {
  await page.goto("/");
  await expect(page.locator("#draft")).toHaveCount(0);
  await page.getByRole("button", { name: /^Northeast demand shortfall:/ }).click();
  await expect(page.locator(".product-link[aria-pressed=true]")).toHaveCount(0);
  await expect(page.locator("#item")).toHaveCount(0);
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await expect(page.getByRole("button", { name: "Add adjustment", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "Simulate changes", exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Add adjustment", exact: true }).click();
  await expect(page.getByRole("button", { name: "Simulate changes", exact: true })).toBeVisible();
  await page.reload();
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await expect(page.getByRole("button", { name: "Simulate changes", exact: true })).toHaveCount(0);
  await expect(page.getByRole("heading", { name: "Proposed changes", exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Clear selection", exact: true }).click();
  await expect(page.locator("#draft")).toHaveCount(0);
});

test("end-of-life issue presets editable region and issue filters without choosing a product", async ({ page }) => {
  await page.goto("/");
  const data = await (await page.request.get("/api/portfolio")).json();
  const region = data.baseline.regions.find((r: { eolProducts: number }) => r.eolProducts > 0);
  expect(region).toBeTruthy();
  await page.getByRole("button", { name: `${region.dc} end-of-life products: ${region.eolProducts}`, exact: true }).click();
  await expect(page.getByLabel("Region", { exact: true })).toHaveValue(region.dc);
  await expect(page.getByLabel("Issue", { exact: true })).toHaveValue("eol");
  await expect(page.locator(".choose-product")).toHaveCount(region.eolProducts);
  await expect(page.locator("#draft")).toHaveCount(0);
  await page.getByLabel("Region", { exact: true }).selectOption("Northeast");
  await page.getByLabel("Issue", { exact: true }).selectOption("shortage");
  const affected = data.products.filter((p: { regions: { dc: string; shortUnits: number }[] }) => p.regions.some(r => r.dc === "Northeast" && r.shortUnits > 0));
  await expect(page.locator(".choose-product")).toHaveCount(affected.length);
  await page.getByLabel("Region", { exact: true }).selectOption("all");
  await page.getByLabel("Issue", { exact: true }).selectOption("all");
  await expect(page.locator(".choose-product")).toHaveCount(120);
});

test("product and select headers stay above frozen columns while scrolling", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByText("120 of 120 products")).toBeVisible();
  const table = page.locator(".product-table");
  for (const width of [1440, 768]) {
    await page.setViewportSize({ width, height: 900 });
    await table.scrollIntoViewIfNeeded();
    await table.evaluate(el => { el.scrollTop = 800; el.scrollLeft = 240; });
    for (const name of ["Product", "Select"]) {
      const header = table.getByRole("columnheader", { name, exact: true });
      await expect(header).toBeVisible();
      expect(await header.evaluate(el => {
        const rect = el.getBoundingClientRect();
        const scroller = el.closest(".product-table")!.getBoundingClientRect();
        const hit = document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2);
        return Math.abs(rect.top - scroller.top) <= 2 && (hit === el || el.contains(hit));
      })).toBe(true);
    }
  }
});

test("mobile products are readable cards and existing plans remain reviewable", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await page.getByRole("button", { name: "Add adjustment", exact: true }).click();
  await page.getByRole("button", { name: "Simulate changes", exact: true }).click();
  await expect(page.locator(".outcome-summary")).toContainText("estimated savings");
  await page.getByRole("button", { name: "Choose AP-LA01", exact: true }).click();
  await expect(page.locator("#results")).toBeVisible();
  await expect(page.getByRole("button", { name: "Save plan", exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Review existing changes (1)", exact: true }).click();
  await expect(page.getByRole("button", { name: "Save plan", exact: true })).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  const table = page.locator(".product-table");
  expect(await table.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
  await expect(table.locator("tbody tr").first().locator('[data-label="Demand shortfall (units)"]')).toBeVisible();
});

test("purchase orders require explicit choice and explain the chosen action", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button", { name: /^Northeast demand shortfall:/ }).click();
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await page.getByLabel("Action", { exact: true }).selectOption("DEFER");
  const po = page.getByLabel("Purchase order", { exact: true });
  await expect(po).toHaveValue("");
  await expect(po.locator("optgroup").first()).toHaveAttribute("label", "Northeast · selected region");
  await expect(page.locator(".action-help")).toContainText("does not cancel the order");
  await page.getByRole("button", { name: "Add adjustment", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Proposed changes", exact: true })).toHaveCount(0);
  await page.getByLabel("Action", { exact: true }).selectOption("PULL_FORWARD");
  await expect(po).toHaveValue("");
  await expect(page.locator(".action-help")).toContainText("one week earlier");
});

test("transfer chat remembers the blocked move and only adds the reviewed alternative once", async ({ page }) => {
  await page.goto("/");
  const scenario = { type: "TRANSFER", sku: "AP-RF01", fromDc: "West", toDc: "Northeast", mode: "Standard_LTL", units: 651, week: 35 };
  let calls = 0;
  await page.route("**/api/assistant", async route => {
    const body = route.request().postDataJSON();
    expect(body.actions).toEqual([]);
    if (calls++ === 0) {
      await route.fulfill({ json: { answer: "Blocked by MSG-168", scenario: { ...scenario, week: 34 }, canAdd: false } });
    } else {
      expect(body.history.at(-1).scenario).toEqual({ ...scenario, week: 34 });
      expect(body.history.at(-1)).not.toHaveProperty("answer");
      await route.fulfill({ json: { answer: "Carrier check passed (MSG-231). Arrival is W36.", scenario, canAdd: true } });
    }
  });
  await page.getByRole("button", { name: "Try the W34 fridge transfer" }).click();
  await expect(page.getByRole("log")).toContainText("MSG-168");
  const apply = page.getByRole("button", { name: "Add to draft and review results" });
  await expect(apply).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Open AI assistant", exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Hide AI assistant" }).click();
  await expect(page.locator("#planner-assistant")).toBeHidden();
  await page.getByRole("button", { name: "Open AI assistant", exact: true }).click();
  await expect(page.getByLabel("Message AI assistant")).toBeFocused();
  await page.getByRole("button", { name: "What if I wait until W35?" }).click();
  await expect(page.getByRole("log")).toContainText("MSG-231");
  await apply.click();
  await expect(page.getByRole("heading", { name: "4. Review results" })).toBeVisible();
  await expect(page.locator(".actions li")).toHaveCount(1);
  await expect(page.locator(".actions")).toContainText("West → Northeast · W35");
  await expect(apply).toHaveCount(0);
});

test("assistant outage preserves the question and manual planning", async ({ page }) => {
  await page.route("**/api/assistant", route => route.fulfill({ status: 503 }));
  await page.goto("/");
  await page.getByRole("button", { name: "Try the W34 fridge transfer" }).click();
  await expect(page.locator("#planner-assistant").getByRole("alert")).toContainText("Retry");
  await expect(page.getByLabel("Message AI assistant")).toHaveValue(/651/);
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await page.getByRole("button", { name: "Add adjustment", exact: true }).click();
  await page.getByRole("button", { name: "Simulate changes", exact: true }).click();
  await expect(page.getByRole("heading", { name: "4. Review results" })).toBeVisible();
});

test("a signed approval survives a new browser session with its fees and savings", async ({ page, browser }) => {
  await page.goto("/");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await page.getByLabel("Quantity", { exact: true }).fill("450");
  await page.getByRole("button", { name: "Add adjustment", exact: true }).click();
  await page.getByRole("button", { name: "Simulate changes", exact: true }).click();
  await expect(page.getByText(/Executive sign-off is required above/)).toContainText("MSG-182");
  await page.getByRole("button", { name: "Save reviewed version" }).click();
  const name = "Ledger test " + Date.now();
  await page.getByLabel("Reviewer name").fill(name);
  await expect(page.getByRole("button", { name: "Approve plan" })).toBeDisabled();
  await page.getByLabel("Executive sign-off note").fill("Demo sign-off for same-week arrival. Reviewed OTIF penalties, margin and standard transit limits.");
  await page.getByRole("button", { name: "Approve plan" }).click();
  await expect(page.getByText("Approved and recorded in the allocation ledger.")).toBeVisible();
  const fresh = await browser.newContext();
  try {
    const reopened = await fresh.newPage();
    await reopened.goto(page.url());
    await reopened.locator(".approval-panel summary").filter({hasText:name}).click();
    await expect(reopened.getByText(/TRANSFER · 450 × AP-RF01/).last()).toContainText("$36,900.00");
  } finally { await fresh.close(); }
});

test("a product open in the workbench does not scope a portfolio question", async ({ page }) => {
  await page.route("**/api/assistant", async route => {
    const body = route.request().postDataJSON();
    expect(body).not.toHaveProperty("selectedSku");
    expect(body.question).toContain("100% forecast fulfillment");
    await route.fulfill({ json: { answer: "All products · all warehouses", scenario: null, canAdd: false } });
  });
  await page.goto("/");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await page.getByRole("button", { name: "How can we reach 100% fulfillment?" }).click();
  await expect(page.getByRole("log")).toContainText("All products · all warehouses");
  for (const name of ["Compare Coastal’s W31 sales", "How can we reach 100% fulfillment?", "Explore end-of-life stock"])
    await expect(page.getByRole("button", { name, exact: true })).toBeVisible();
});

test("financial overview precedes product selection and weekly charges follow the simulation", async ({ page }) => {
  await page.goto("/");
  const overview = page.getByRole("region", { name: "Portfolio financial overview" });
  await expect(overview).toContainText("$7,608,017");
  await expect(overview.getByRole("row", { name: /Stockout DC-weeks/ })).toContainText("12");
  await page.getByRole("button", { name: "Choose AP-RF01", exact: true }).click();
  await page.getByText("Baseline weekly costs", { exact: true }).click();
  await expect(page.getByRole("table", { name: "Baseline weekly costs" }).getByRole("row")).toHaveCount(9);
  await page.getByRole("button", { name: "Add adjustment", exact: true }).click();
  await page.getByRole("button", { name: "Simulate changes", exact: true }).click();
  for (const label of ["Stockout DC-weeks", "Overflow DC-weeks"]) {
    await expect(overview.getByText(label, {exact:true})).toBeVisible();
    await expect(page.locator("#results").getByText(label, {exact:true})).toBeVisible();
  }
  await page.getByText("Planned weekly costs", { exact: true }).click();
  await expect(page.getByRole("table", { name: "Planned weekly costs" }).getByRole("row")).toHaveCount(9);
  await expect(overview.getByRole("row", { name: /Net allocation savings/ })).not.toHaveText(/—\s*—/);
});

test("fulfillment transfer list applies together after planner confirmation", async ({ page }) => {
  const action = { type: "TRANSFER", sku: "AP-RF01", fromDc: "West", toDc: "Northeast", mode: "Standard_LTL", week: 35, units: 10 };
  const steps = [action, { ...action, week: 36 }].map(a => ({ action: a, arrivalWeek: a.week + 1, freight: 380 }));
  await page.route("**/api/assistant", route => route.fulfill({ json: { answer: "Transfer plan", canAdd: true, steps } }));
  await page.goto("/");
  await page.getByRole("button", {name:"How can we reach 100% fulfillment?"}).click();
  await page.getByText("View all 2 recommended transfers").click();
  await expect(page.getByRole("table", {name:"Recommended transfers"}).getByRole("row")).toHaveCount(3);
  await expect(page.locator("#results")).toHaveCount(0);
  await page.getByRole("button", {name:"Add 2 transfers to draft"}).click();
  await expect(page.locator("#results")).toBeVisible();
  await expect(page.locator(".actions li")).toHaveCount(2);
  await expect(page.getByRole("button", {name:"Add 2 transfers to draft"})).toHaveCount(0);
});

test("plan comparison lists removals and replaces only confirmed transfers", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("button",{name:"Choose AP-RF01",exact:true}).click();
  await page.getByRole("button",{name:"Add adjustment",exact:true}).click();
  const replacement = {type:"TRANSFER",sku:"AP-RF01",fromDc:"West",toDc:"Northeast",mode:"Standard_LTL",week:35,units:15};
  await page.route("**/api/assistant", route => route.fulfill({json:{
    answer:"Compare complete eight-week costs", canAdd:true, removeIndices:[0],
    steps:[{action:replacement,arrivalWeek:36,freight:570}]
  }}));
  await page.getByRole("button",{name:"Compare fulfillment plans"}).click();
  await page.getByText("Review 1 transfers to remove").click();
  await expect(page.locator(".actions li")).toHaveCount(1);
  await page.getByRole("button",{name:"Remove 1 and add 1 transfers to draft"}).click();
  await expect(page.locator("#results")).toBeVisible();
  await expect(page.locator(".actions li")).toHaveCount(1);
  await expect(page.locator(".actions li")).toContainText("15 units");
});

test("zero-grace alert follows simulated shortage and opens the relevant week", async ({ page }) => {
  await page.goto("/");
  const risks = page.getByRole("region", { name: "Zero-grace promotion shortages" });
  const hero = (units: number) => risks.getByRole("button", {
    name: `AP-RF01 · Northeast · W35 · ${units} units short · Front-Page Hero`, exact: true
  });
  async function openRisk(units: number) {
    const button = hero(units);
    if (!(await button.isVisible())) await risks.locator("summary").click();
    await button.click();
  }
  await expect(risks).toBeVisible();
  await openRisk(180);
  await expect(page.locator("#baseline-week-35")).toBeFocused();
  await expect(page.getByRole("button", { name: "Northeast", exact: true })).toHaveAttribute("aria-pressed", "true");
  await page.getByLabel("From", { exact: true }).selectOption("West");
  await page.getByLabel("To", { exact: true }).selectOption("Northeast");
  await page.getByLabel("Mode", { exact: true }).selectOption("Standard_LTL");
  await page.getByLabel("Ship week").selectOption("34");
  const quantity = page.getByLabel("Quantity", { exact: true });
  await quantity.fill("150");
  await page.getByRole("button", { name: "Add adjustment" }).click();
  await page.getByRole("button", { name: "Simulate changes" }).click();
  await expect(risks).toContainText("Simulated plan");
  await openRisk(30);
  await expect(page.locator("#planned-week-35")).toBeFocused();
  await quantity.fill("30");
  await page.getByRole("button", { name: "Add adjustment" }).click();
  await page.getByRole("button", { name: "Simulate changes" }).click();
  await expect(page.getByText("Simulation current", {exact: true})).toBeVisible();
  await expect(risks.getByRole("button", { name: /AP-RF01 · Northeast · W35/, includeHidden: true })).toHaveCount(0);
});
