import assert from "node:assert/strict";
import { mkdirSync, readFileSync } from "node:fs";
import { parseEnv } from "node:util";
import { chromium } from "playwright";

const env = parseEnv(readFileSync(".env", "utf8"));
const demo = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const origin = "http://127.0.0.1:" + env.CITIZEN_WEB_PORT;
const evidence = process.env.UI_EVIDENCE || ".local/evidence/pr18";
mkdirSync(evidence, { recursive: true });
const browser = await chromium.launch({ channel: "chrome", headless: true });
const page = await browser.newPage({ viewport: { width: 1360, height: 900 } });
page.setDefaultTimeout(15000);
const shot = name => page.screenshot({ path: evidence + "/" + name + ".png", fullPage: true });
const openProcedure = async code => {
  if (page.url().includes("/procedures/")) {
    await page.getByRole("link", { name: /Danh sách thủ tục/ }).click();
  }
  const card = page.locator(".dk-procedure-card").filter({ hasText: code });
  await card.getByRole("link", { name: "Mở biểu mẫu" }).click();
  await page.waitForURL(origin + "/procedures/" + code);
};

try {
  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("dan01");
  await page.locator("#password").fill(demo.dan01);
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.waitForURL(origin + "/");
  await page.locator(".dk-procedure-card").first().waitFor();
  assert.equal(await page.locator(".dk-procedure-card").count(), 5);
  await openProcedure("P04");
  await page.getByText("Phiên bản 2").waitFor();
  await page.locator('.renderer input[name="data[demoName]"]').waitFor();
  await page.getByText("Tài liệu minh họa").waitFor();
  await shot("citizen-form-rendered");

  const invalid = page.waitForResponse(r => r.url().endsWith("/procedures/P04/validate") && r.request().method() === "POST");
  await page.getByRole("button", { name: "Kiểm tra thông tin" }).click();
  assert.equal((await invalid).status(), 422);
  await page.getByText(/demoName|Vui lòng kiểm tra các trường/).first().waitFor();
  await shot("citizen-form-required-error");

  await page.locator('.renderer input[name="data[demoName]"]').fill("Doanh nghiệp thử nghiệm");
  const valid = page.waitForResponse(r => r.url().endsWith("/procedures/P04/validate") && r.request().method() === "POST");
  await page.getByRole("button", { name: "Kiểm tra thông tin" }).click();
  assert.equal((await valid).status(), 200);
  await page.getByText("Thông tin hợp lệ.").waitFor();
  await shot("citizen-form-valid");

  await openProcedure("P02");
  await page.getByText("Thủ tục chưa có biểu mẫu đang áp dụng.").waitFor();
  assert.equal(await page.getByRole("button", { name: "Kiểm tra thông tin" }).count(), 0);
  await shot("citizen-form-unpublished");
  console.log("PASS Citizen Renderer: catalog, published P04, required 422, valid 200, unpublished P02");
} finally {
  await browser.close();
}
