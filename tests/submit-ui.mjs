import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";
import { chromium } from "playwright";

if (process.env.SUBMIT_UI_TEST !== "1") throw Error("Đặt SUBMIT_UI_TEST=1 để chạy UI test với API mock.");
const env = parseEnv(readFileSync(".env", "utf8"));
const demo = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const origin = "http://127.0.0.1:" + env.CITIZEN_WEB_PORT;
const documentId = "22222222-2222-4222-8222-222222222222";
const fileId = "33333333-3333-4333-8333-333333333333";
const documentRule = {
  id: documentId, label: "Giấy tờ thử nghiệm", mode: "REQUIRED", conditionJson: null,
  minFiles: 1, maxFiles: 2, maxFileSize: 10000, allowedFormats: ["application/pdf"]
};
const optionalRule = { ...documentRule, mode: "OPTIONAL", minFiles: 0 };
const conditionalRule = {
  ...documentRule, mode: "CONDITIONAL", conditionJson: {
    op: "AND", rules: [{ op: "EQ", key: "enterpriseName", value: "Công ty thử nghiệm" },
    { op: "OR", rules: [{ op: "NE", key: "enterpriseName", value: "Tên khác" }] }]
  }
};
const attached = {
  documentId, fileId, originalName: "proof.pdf", mediaType: "application/pdf",
  sizeBytes: 100, sha256: "test"
};
const cases = new Map();
function makeCase(number, { data = { enterpriseName: "Công ty thử nghiệm" }, files = [attached],
  mode = "success", actions = ["SAVE_DRAFT", "SUBMIT"], documents = [documentRule] } = {}) {
  const id = `11111111-1111-4111-8111-${String(number).padStart(12, "0")}`;
  cases.set(id, {
    id, data, files, mode, actions, documents, status: "DRAFT", version: 2,
    latestRound: null, submitCalls: 0, saveCalls: 0, requests: []
  });
  return cases.get(id);
}
const success = makeCase(1);
const missingInfo = makeCase(2, { data: {} });
const missingDocument = makeCase(3, { files: [] });
const stale = makeCase(4, { mode: "stale" });
const doubleClick = makeCase(5);
const saveFailure = makeCase(6, { mode: "saveFailure" });
const connectionFailure = makeCase(7, { mode: "connectionFailure" });
const conflict = makeCase(8, { mode: "conflict" });
const sessionExpired = makeCase(9, { mode: "sessionExpired" });
const serverValidation = makeCase(10, { mode: "serverValidation" });
const noAction = makeCase(11, { actions: ["SAVE_DRAFT"] });
const lostResponse = makeCase(12, { mode: "lostResponseAfterSubmit" });
const optionalAttached = makeCase(13, { documents: [optionalRule] });
const optionalEmpty = makeCase(14, { documents: [optionalRule], files: [] });
const conditionalMissing = makeCase(15, { documents: [conditionalRule], files: [] });
const detail = item => ({
  id: item.id, code: `HS-UI-${item.id.slice(-2)}`, procedureCode: "P01",
  procedureName: "Đăng ký doanh nghiệp thử nghiệm", schemaId: "44444444-4444-4444-8444-444444444444",
  revisionNo: 1, enterpriseName: item.data.enterpriseName || null, status: item.status,
  version: item.version, latestRound: item.latestRound,
  allowedActions: item.status === "DRAFT" ? item.actions : [],
  updatedAt: new Date().toISOString(),
  schemaJson: {
    display: "form", components: [{
      type: "textfield", key: "enterpriseName",
      label: "Tên doanh nghiệp", validate: { required: true }
    }]
  },
  data: item.data, files: item.files, documents: item.documents
});

const browser = await chromium.launch({ channel: "chrome", headless: false });
const page = await browser.newPage({ acceptDownloads: true });
const appPath = "/api/v1/applications";

async function open(item) {
  await page.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
  await page.locator(`a[href="/applications/${item.id}"]`).click();
  await page.getByRole("heading", { name: "Giấy tờ đính kèm" }).waitFor();
}
async function confirmAndClick(button) {
  let message = "";
  page.once("dialog", async dialog => { message = dialog.message(); await dialog.accept(); });
  await button.click();
  assert.match(message, /xác nhận nộp hồ sơ/i);
}
async function assertFormReadOnly() {
  await page.locator(".draft-renderer input.form-control:disabled, .draft-renderer input.form-control[readonly]").waitFor();
  assert.equal(await page.getByLabel("Tên doanh nghiệp").isEditable(), false);
}

try {
  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("dan01");
  await page.locator("#password").fill(demo.dan01);
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.waitForURL(origin + "/");
  await page.route(url => url.pathname === appPath && url.searchParams.has("limit"), route =>
    route.fulfill({
      status: 200, contentType: "application/json",
      body: JSON.stringify({
        items: [...cases.values()].map(item => ({
          id: item.id,
          code: `HS-UI-${item.id.slice(-2)}`, procedureName: "Đăng ký doanh nghiệp thử nghiệm",
          enterpriseName: item.data.enterpriseName || null, status: item.status,
          updatedAt: new Date().toISOString()
        })), nextCursor: null
      })
    }));
  await page.route("**/api/v1/applications/**", async route => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    const item = cases.get(path.split("/")[4]);
    if (!item) return route.continue();
    if (path === `${appPath}/${item.id}` && request.method() === "GET")
      return route.fulfill({
        status: 200, contentType: "application/json",
        headers: { ETag: `"${item.version}"` }, body: JSON.stringify(detail(item))
      });
    if (path === `${appPath}/${item.id}/draft` && request.method() === "PUT") {
      item.saveCalls++;
      item.requests.push({ method: "PUT", match: request.headers()["if-match"] });
      if (item.mode === "saveFailure") return route.fulfill({
        status: 503, contentType: "application/json",
        body: JSON.stringify({ code: "API_UNAVAILABLE" })
      });
      assert.equal(request.headers()["if-match"], `"${item.version}"`);
      const body = request.postDataJSON();
      item.data = body.data; item.files = body.files.map(file => ({ ...attached, ...file }));
      item.version++;
      return route.fulfill({
        status: 200, contentType: "application/json",
        headers: { ETag: `"${item.version}"` }, body: JSON.stringify(detail(item))
      });
    }
    if (path === `${appPath}/${item.id}/submit` && request.method() === "POST") {
      item.submitCalls++;
      item.requests.push({ method: "POST", match: request.headers()["if-match"] });
      assert.ok(!request.postData(), "POST submit phải có body rỗng");
      if (item.mode === "connectionFailure") return route.abort("failed");
      if (item.mode === "serverValidation") return route.fulfill({
        status: 422, contentType: "application/json",
        body: JSON.stringify({
          code: "VALIDATION_FAILED", errors: [
            { path: "enterpriseName", message: "Tên doanh nghiệp chưa hợp lệ." }]
        })
      });
      if (item.mode === "stale" || item.mode === "conflict" || item.mode === "sessionExpired") {
        const status = item.mode === "stale" ? 412 : item.mode === "conflict" ? 409 : 401;
        return route.fulfill({
          status, contentType: "application/json",
          body: JSON.stringify({ code: status === 412 ? "STALE_VERSION" : "NOT_SUBMITTABLE" })
        });
      }
      assert.equal(request.headers()["if-match"], `"${item.version}"`);
      item.version++; item.status = "SUBMITTED"; item.latestRound = 1;
      if (item.mode === "lostResponseAfterSubmit") return route.abort("failed");
      return route.fulfill({
        status: 200, contentType: "application/json",
        headers: { ETag: `"${item.version}"` },
        body: JSON.stringify({
          status: item.status, version: item.version, round: 1,
          submissionId: "55555555-5555-4555-8555-555555555555"
        })
      });
    }
    if (path.endsWith("/content") && request.method() === "GET")
      return route.fulfill({ status: 200, contentType: "application/pdf", body: "%PDF-1.4" });
    return route.continue();
  });

  await open(success);
  await page.getByLabel("Tên doanh nghiệp").fill("Công ty đã sửa");
  await page.getByText("Có thay đổi chưa lưu").waitFor();
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.getByText("Đã nộp hồ sơ · Lần nộp 1").waitFor();
  await assertFormReadOnly();
  assert.deepEqual(success.requests, [{ method: "PUT", match: '"2"' }, { method: "POST", match: '"3"' }]);
  assert.equal(success.submitCalls, 1);
  assert.equal(await page.getByRole("button", { name: "Nộp hồ sơ" }).count(), 0);
  assert.equal(await page.getByLabel("Thêm file Giấy tờ thử nghiệm").count(), 0);
  const download = page.waitForEvent("download");
  await page.getByRole("button", { name: "Tải xuống" }).click();
  assert.equal((await download).suggestedFilename(), "proof.pdf");
  await page.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
  await page.getByRole("row").filter({ has: page.locator(`a[href="/applications/${success.id}"]`) })
    .getByText("Đã nộp").waitFor();
  await page.locator(`a[href="/applications/${success.id}"]`).click();
  await page.getByText("Đã nộp hồ sơ · Lần nộp 1").waitFor();
  assert.equal(await page.getByRole("button", { name: "Lưu bản nháp" }).count(), 0);
  await assertFormReadOnly();

  await open(missingInfo);
  await page.getByRole("button", { name: "Nộp hồ sơ" }).click();
  await page.getByRole("alert")
    .filter({ hasText: "Vui lòng kiểm tra các trường được đánh dấu" }).waitFor();
  assert.equal(missingInfo.submitCalls, 0);
  await open(missingDocument);
  await page.getByRole("button", { name: "Nộp hồ sơ" }).click();
  await page.getByRole("alert")
    .filter({ hasText: "Cần ít nhất 1 file" }).waitFor();
  assert.equal(missingDocument.submitCalls, 0);

  await open(conditionalMissing);
  await page.getByRole("button", { name: "Nộp hồ sơ" }).click();
  await page.getByRole("alert")
    .filter({ hasText: "Cần ít nhất 1 file" }).waitFor();
  assert.equal(conditionalMissing.submitCalls, 0);
  await open(optionalAttached);
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.getByText("Đã nộp hồ sơ · Lần nộp 1").waitFor();
  assert.equal(optionalAttached.submitCalls, 1);
  await open(optionalEmpty);
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.getByText("Đã nộp hồ sơ · Lần nộp 1").waitFor();
  assert.equal(optionalEmpty.submitCalls, 1);

  await open(noAction);
  assert.equal(await page.getByRole("button", { name: "Nộp hồ sơ" }).count(), 0);

  await open(serverValidation);
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.getByRole("alert")
    .filter({ hasText: "enterpriseName: Tên doanh nghiệp chưa hợp lệ." }).waitFor();
  assert.equal(serverValidation.submitCalls, 1);

  await open(stale);
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.getByRole("button", { name: "Tải lại hồ sơ" }).waitFor();
  assert.equal(stale.submitCalls, 1);
  await open(doubleClick);
  page.once("dialog", dialog => void dialog.accept());
  await page.getByRole("button", { name: "Nộp hồ sơ" }).evaluate(button => { button.click(); button.click(); });
  await page.getByText("Đã nộp hồ sơ · Lần nộp 1").waitFor();
  assert.equal(doubleClick.submitCalls, 1);

  await open(saveFailure);
  await page.getByLabel("Tên doanh nghiệp").fill("Chưa lưu được");
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.getByRole("alert")
    .filter({ hasText: "Không kết nối được dịch vụ" }).waitFor();
  assert.equal(saveFailure.saveCalls, 1);
  assert.equal(saveFailure.submitCalls, 0);
  assert.equal(await page.getByLabel("Tên doanh nghiệp").inputValue(), "Chưa lưu được");
  page.once("dialog", dialog => void dialog.accept());
  await page.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();

  await open(connectionFailure);
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.getByRole("alert")
    .filter({ hasText: "Chưa xác nhận được kết quả nộp" }).waitFor();
  assert.equal(connectionFailure.submitCalls, 1);
  assert.equal(await page.getByRole("button", { name: "Nộp hồ sơ" }).isDisabled(), true);
  await open(lostResponse);
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.getByRole("alert")
    .filter({ hasText: "Chưa xác nhận được kết quả nộp" }).waitFor();
  assert.equal(lostResponse.status, "SUBMITTED");
  assert.equal(lostResponse.submitCalls, 1);
  assert.equal(await page.getByRole("button", { name: "Nộp hồ sơ" }).isDisabled(), true);
  await page.getByRole("button", { name: "Tải lại hồ sơ" }).click();
  await page.getByText("Đã nộp hồ sơ · Lần nộp 1").waitFor();
  await assertFormReadOnly();
  assert.equal(await page.getByRole("button", { name: "Nộp hồ sơ" }).count(), 0);
  assert.equal(lostResponse.submitCalls, 1);
  await open(conflict);
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.getByRole("button", { name: "Tải lại hồ sơ" }).waitFor();
  assert.equal(conflict.submitCalls, 1);
  await open(sessionExpired);
  await confirmAndClick(page.getByRole("button", { name: "Nộp hồ sơ" }));
  await page.waitForURL(origin + "/login");
  assert.equal(sessionExpired.submitCalls, 1);
  console.log("PASS submit UI: save before submit, readonly snapshot, list status, validation, 412, 409, 401, double click and failures");
} finally {
  await browser.close();
}
