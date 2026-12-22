import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";
import { chromium } from "playwright";

if (process.env.DRAFT_UI_TEST_DB !== "1") throw Error("Chỉ chạy trên database test: đặt DRAFT_UI_TEST_DB=1.");
const env = parseEnv(readFileSync(".env", "utf8"));
const demo = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const origin = "http://127.0.0.1:" + env.CITIZEN_WEB_PORT;
const browser = await chromium.launch({ channel: "chrome", headless: false });

async function login(page) {
  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("dan01");
  await page.locator("#password").fill(demo.dan01);
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.waitForURL(origin + "/");
}

try {
  const first = await browser.newPage();
  await login(first);
  const fixtureResponse = first.waitForResponse(r => r.url().endsWith("/procedures/P04") && r.request().method() === "GET");
  await first.locator(".dk-procedure-card").filter({ hasText: "P04" }).getByRole("link", { name: "Mở biểu mẫu" }).click();
  const fixture = await (await fixtureResponse).json();
  assert.ok(fixture.schemaId, "Database test cần P04 đã publish");
  assert.ok(fixture.schemaJson?.components?.some(field => field.key === "demoName" && field.type === "textfield"), "Fixture P04 cần textfield demoName");
  const procedureInput = first.locator('.renderer input[name="data[demoName]"]');
  await procedureInput.fill("Nhập trước khi tạo nháp");
  let postCount = 0;
  let firstPutMatch;
  first.on("request", r => { if (r.url().endsWith("/api/v1/applications") && r.method() === "POST") postCount++; });
  let failFirstPut = true;
  await first.route("**/api/v1/applications/*/draft", route => {
    if (failFirstPut) {
      failFirstPut = false;
      firstPutMatch = route.request().headers()["if-match"];
      return route.fulfill({ status: 503, contentType: "application/json", body: JSON.stringify({ code: "API_UNAVAILABLE" }) });
    }
    return route.continue();
  });
  const createdResponse = first.waitForResponse(r => r.url().endsWith("/api/v1/applications") && r.request().method() === "POST");
  await first.getByRole("button", { name: "Tạo hồ sơ nháp" }).click();
  const createResult = await createdResponse;
  const created = await createResult.json();
  assert.ok(created.id);
  await first.getByRole("button", { name: "Lưu vào hồ sơ" }).waitFor();
  await first.getByText(/Hồ sơ đã tạo nhưng dữ liệu đang nhập chưa được lưu/).waitFor();
  assert.equal(firstPutMatch, createResult.headers().etag, "PUT phải dùng ETag của POST");
  assert.equal(await procedureInput.inputValue(), "Nhập trước khi tạo nháp", "PUT lỗi phải giữ dữ liệu đang nhập");
  assert.equal(first.url(), origin + "/procedures/P04", "PUT lỗi không được chuyển trang");
  await first.getByRole("button", { name: "Lưu vào hồ sơ" }).click();
  await first.waitForURL(/\/applications\/[\w-]+$/);
  const url = first.url();
  assert.equal(new URL(url).pathname, "/applications/" + created.id);
  assert.equal(postCount, 1, "Retry PUT không được tạo thêm hồ sơ");
  const input = first.locator('.draft-renderer input[name="data[demoName]"]');
  await input.waitFor();
  assert.equal(await input.inputValue(), "Nhập trước khi tạo nháp");

  await input.fill("");
  const emptySave = first.waitForResponse(r => r.url().endsWith("/draft") && r.request().method() === "PUT");
  await first.getByRole("button", { name: "Lưu bản nháp" }).click();
  assert.equal((await emptySave).status(), 200, "Nháp thiếu trường bắt buộc vẫn lưu được");
  await input.fill("Doanh nghiệp kiểm thử nháp");
  const saved = first.waitForResponse(r => r.url().endsWith("/draft") && r.request().method() === "PUT");
  await first.getByRole("button", { name: "Lưu bản nháp" }).click();
  const savedResponse = await saved;
  assert.equal(savedResponse.status(), 200);
  assert.ok(savedResponse.headers().etag, "Lưu phải trả ETag mới");
  await first.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
  await first.waitForURL(origin + "/applications");
  await first.route(url => url.pathname === "/api/v1/applications" && url.searchParams.get("status") === "DRAFT", route =>
    route.fulfill({ status: 503, contentType: "application/json", body: JSON.stringify({ code: "API_UNAVAILABLE" }) }));
  await first.getByLabel("Trạng thái").selectOption("DRAFT");
  await first.locator('p[role="alert"]').waitFor();
  assert.equal(await first.locator(".draft-list tbody tr").count(), 0, "Lỗi lọc không được hiện danh sách cũ");
  await first.getByLabel("Trạng thái").selectOption("");
  await first.locator(`a[href="${new URL(url).pathname}"]`).click();
  await input.waitFor();
  assert.equal(await input.inputValue(), "Doanh nghiệp kiểm thử nháp");

  const second = await browser.newPage();
  await login(second);
  await second.getByRole("link", { name: "Hồ sơ của tôi" }).first().click();
  await second.locator(`a[href="${new URL(url).pathname}"]`).click();
  const secondInput = second.locator('.draft-renderer input[name="data[demoName]"]');
  await secondInput.fill("Cập nhật từ tab khác");
  const newerSave = second.waitForResponse(r => r.url().endsWith("/draft") && r.request().method() === "PUT");
  await second.getByRole("button", { name: "Lưu bản nháp" }).click();
  assert.equal((await newerSave).status(), 200);
  await input.fill("Dữ liệu cũ không được ghi đè");
  const conflict = first.waitForResponse(r => r.url().endsWith("/draft") && r.request().method() === "PUT");
  await first.getByRole("button", { name: "Lưu bản nháp" }).click();
  assert.equal((await conflict).status(), 412);
  await first.getByRole("button", { name: "Tải lại hồ sơ" }).waitFor();

  const reloadDialog = first.waitForEvent("dialog", { timeout: 5000 });
  const reloadClick = first.getByRole("button", { name: "Tải lại hồ sơ" }).click();
  await (await reloadDialog).dismiss();
  await reloadClick;

  assert.equal(await input.inputValue(), "Dữ liệu cũ không được ghi đè");

  const confirmReload = first.waitForEvent("dialog", { timeout: 5000 });
  const confirmClick = first.getByRole("button", { name: "Tải lại hồ sơ" }).click();
  await (await confirmReload).accept();
  await confirmClick;
  await first.waitForFunction(() => {
    const field = document.querySelector('.draft-renderer input[name="data[demoName]"]');
    const save = [...document.querySelectorAll("button")].find(button => button.textContent?.trim() === "Lưu bản nháp");
    return field?.value === "Cập nhật từ tab khác" && save && !save.disabled;
  });
  assert.equal(await input.inputValue(), "Cập nhật từ tab khác");
  await input.fill("Thay đổi chưa lưu");
  await first.getByText("Có thay đổi chưa lưu", { exact: true }).waitFor();

  const logoutDialog = first.waitForEvent("dialog", { timeout: 5000 });
  const logoutClick = first.getByRole("button", { name: "Đăng xuất" }).click();
  const dialog = await logoutDialog;
  await dialog.dismiss();
  await logoutClick;
  assert.equal(first.url(), url, "Hủy đăng xuất phải ở lại hồ sơ");
  assert.equal(await input.inputValue(), "Thay đổi chưa lưu");
  const backDialog = first.waitForEvent("dialog", { timeout: 5000 });
  await first.evaluate(() => window.history.back());
  const backConfirmation = await backDialog;
  await backConfirmation.dismiss();
  await first.waitForURL(url, { timeout: 5000 });
  assert.equal(first.url(), url, "Hủy Back phải ở lại hồ sơ");
  assert.equal(await input.inputValue(), "Thay đổi chưa lưu");
  first.once("dialog", dialog => dialog.dismiss());
  await first.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
  assert.equal(first.url(), url, "Hủy rời trang phải giữ nguyên URL");
  assert.equal(await input.inputValue(), "Thay đổi chưa lưu");
  first.once("dialog", dialog => dialog.accept());
  await first.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
  await first.waitForURL(origin + "/applications");
  console.log("PASS draft UI: create, incomplete save, reopen, ETag, stale 412, unsaved navigation");
} finally {
  await browser.close();
}
