import { test, expect } from "@playwright/test";

test("real data, valid simulation, stale draft, impossible action and restored local draft", async ({ page }) => {
  const errors: string[] = []; page.on("pageerror", e => errors.push(e.message));
  await page.goto("/");
  await expect(page.getByText("120 of 120 products")).toBeVisible();
  const portfolio = await (await page.request.get("/api/portfolio")).json();
  expect(portfolio.backendVersion).toMatch(/^\d+\.\d+\.\d+.* · [a-f0-9]{10}$/);
  await expect(page.getByText(`Backend ${portfolio.backendVersion}`, { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "Simulate eight-week impact" })).toHaveCount(0);
  await page.getByRole("button", { name: "Add to draft" }).click();
  await expect(page.getByRole("button", { name: "Approve plan · unavailable" })).toBeDisabled();
  await page.getByRole("button", { name: "Simulate eight-week impact" }).click();
  await expect(page.getByText("Simulation current · operational validation pending")).toBeVisible();
  await expect(page.getByText("Proposed balances")).toBeVisible();
  await page.getByLabel("Quantity", { exact: true }).fill("999999");
  await page.getByRole("button", { name: "Add to draft" }).click();
  await expect(page.getByText("Draft changed. Recalculate before reviewing costs.")).toBeVisible();
  await page.getByRole("button", { name: "Simulate eight-week impact" }).click();
  await expect(page.locator(".error[role=alert]")).toContainText("available before same-week transfers");
  await page.reload();
  await expect(page.getByText("Draft restored from this device. Simulate to refresh its results.")).toBeVisible();
  await expect(page.getByRole("button", { name: "Remove action 2" })).toBeVisible();
  expect(errors).toEqual([]);
});

test("filters, history and mobile layout remain usable", async ({ page }) => {
  await page.goto("/");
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
  await page.getByRole("button", { name: "Add to draft" }).click();
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page).toHaveURL(/draft=[\w-]+/);
  const second = await browser.newContext();
  try {
    const reopened = await second.newPage();
    await reopened.goto(page.url());
    await expect(reopened.getByText("Opened server draft · version 1.")).toBeVisible();
    await expect(reopened.getByRole("button", { name: "Remove action 1" })).toBeVisible();
    await page.getByRole("button", { name: "Save draft" }).click();
    await expect(page.getByText(/Saved version 2/)).toBeVisible();
    await reopened.getByRole("button", { name: "Save draft" }).click();
    await expect(reopened.locator("#draft").getByRole("alert")).toContainText("A newer version is saved");
  } finally {
    await second.close();
  }
});

test("draft controls appear after adding and hide when emptied", async ({ page }) => {
  await page.goto("/");
  const add = page.getByRole("button", { name: "Add to draft", exact: true });
  const simulate = page.getByRole("button", { name: "Simulate eight-week impact" });
  const save = page.getByRole("button", { name: "Save draft", exact: true });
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
  await page.getByRole("button", { name: "Clear draft", exact: true }).click();
  await expect(save).toHaveCount(0);
  await expect(add).toBeVisible();
});
