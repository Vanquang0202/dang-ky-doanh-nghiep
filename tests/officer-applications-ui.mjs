import assert from "node:assert/strict";
import { chromium } from "playwright";

const origin = process.env.OFFICER_WEB_URL || "http://127.0.0.1:3101";
const appId = "11111111-1111-4111-8111-111111111111";
const waitingId = "22222222-2222-4222-8222-222222222222";
const fileId = "33333333-3333-4333-8333-333333333333";
const now = "2026-12-24T09:00:00Z";
const assigned = { id: appId, code: "HS-MINE", procedureCode: "P01", procedureName: "Thành lập doanh nghiệp",
  enterpriseName: "Công ty đã giao", status: "RECEIVED", version: 3, latestRound: 1, updatedAt: now };
const waiting = { ...assigned, id: waitingId, code: "HS-WAIT", enterpriseName: "Công ty chờ",
  status: "SUBMITTED", version: 1 };
const file = { documentId: fileId, documentLabel: "Giấy tờ thử nghiệm", fileId,
  originalName: "test.pdf", mediaType: "application/pdf", sizeBytes: 9, sha256: "test" };
const schemaJson = { components: [{ type: "textfield", key: "demoName", label: "Tên thử nghiệm", input: true }] };
const assignedDetail = { application: assigned, schemaId: fileId, revisionNo: 6, sourceRef: "TEST",
  schemaJson, documents: [], submission: { id: fileId, round: 1, submittedBy: fileId,
    submittedAt: now, data: { demoName: "Giá trị đã nộp" } }, files: [file] };
const waitingDetail = { ...assignedDetail, application: waiting, schemaJson: null, documents: null,
  submission: null, files: [] };

const browser = await chromium.launch({ channel: "chrome", headless: true });
const page = await browser.newPage({ acceptDownloads: true });
page.setDefaultTimeout(12000);
let listStatus = 200, detailStatus = 200, contentStatus = 200, delayCode = "";
let releaseSlow, finishSlow, slowGate, slowFinished;
const queries = [];
await page.route("**/api/v1/**", async route => {
  const request = route.request();
  const url = new URL(request.url());
  const path = url.pathname;
  const send = (status, json) => route.fulfill({ status, json });
  if (path === "/api/v1/auth/login") return send(200, { accessToken: "browser-test-token", expiresIn: 900 });
  if (path === "/api/v1/me") return send(200, { login: "test-officer", fullName: "Cán bộ thử nghiệm",
    email: "test@example.local", roles: ["OFFICER"] });
  assert.equal(request.headers().authorization, "Bearer browser-test-token");
  if (path === "/api/v1/applications") {
    queries.push(Object.fromEntries(url.searchParams));
    const slow = delayCode && url.searchParams.get("code") === delayCode;
    if (slow) await slowGate;
    if (listStatus !== 200) return send(listStatus, { message: listStatus === 403
      ? "Bạn không có quyền xem danh sách." : "Dịch vụ hồ sơ tạm thời không khả dụng." });
    const queue = url.searchParams.get("queue");
    let items = queue === "mine" ? [assigned] : [waiting, { ...waiting, id: fileId, code: "HS-NEXT" }];
    for (const key of ["code", "enterpriseName", "procedureCode", "status"])
      if (url.searchParams.has(key)) items = items.filter(item => String(item[key]).startsWith(url.searchParams.get(key)));
    if (url.searchParams.get("cursor")) items = items.slice(1);
    const result = { items: items.slice(0, 1), nextCursor: items.length > 1 ? "next-page" : null };
    if (slow) {
      try { await send(200, result); } catch { /* Request cũ đã bị abort. */ }
      finally { finishSlow(); }
      return;
    }
    return send(200, result);
  }
  if (path.endsWith("/content")) {
    if (contentStatus !== 200) return send(contentStatus, { message: "Không tải được file thử nghiệm" });
    assert.equal(path, `/api/v1/applications/${appId}/submissions/1/files/${fileId}/content`);
    return route.fulfill({ status: 200, body: Buffer.from("%PDF-test"), headers: {
      "content-type": "application/pdf", "content-disposition": 'attachment; filename="test.pdf"' } });
  }
  if (detailStatus !== 200) return send(detailStatus, { message: detailStatus === 404
    ? "Không tìm thấy hồ sơ thử nghiệm." : detailStatus === 503
      ? "Dịch vụ chi tiết tạm thời không khả dụng." : "Phiên đăng nhập hết hạn." });
  return send(200, path.endsWith(waitingId) ? waitingDetail : assignedDetail);
});

async function login() {
  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("test-officer");
  await page.locator("#password").fill("test-only");
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.locator(".dk-user-link").waitFor();
}
const row = code => page.locator(".oa-table-wrap tbody tr").filter({
  has: page.getByRole("cell", { name: code, exact: true }),
});
async function filterNext() {
  await page.getByLabel("Mã hồ sơ").fill("HS-NEXT");
  await page.getByRole("button", { name: "Tìm kiếm" }).click();
  await row("HS-NEXT").waitFor();
}

try {
  await login();
  await page.locator('nav a[href="/applications"]').click();
  await row("HS-WAIT").waitFor();
  assert.equal(queries.at(-1).queue, "waiting");
  await page.getByRole("button", { name: "Trang sau" }).click();
  await row("HS-NEXT").waitFor();
  assert.equal(queries.at(-1).cursor, "next-page");
  await page.getByRole("button", { name: "Trang trước" }).click();
  await row("HS-WAIT").waitFor();
  await page.getByRole("tab", { name: "Hồ sơ của tôi" }).click();
  await row("HS-MINE").waitFor();
  assert.equal(queries.at(-1).queue, "mine");
  assert.equal(queries.at(-1).cursor, undefined);
  await page.getByRole("tab", { name: "Hàng chờ" }).click();
  await page.getByLabel("Mã hồ sơ").fill("HS-WAIT");
  await page.getByLabel("Tên doanh nghiệp").fill("Công ty chờ");
  await page.getByLabel("Mã thủ tục").fill("P01");
  await page.getByLabel("Trạng thái").selectOption("SUBMITTED");
  await page.getByRole("button", { name: "Tìm kiếm" }).click();
  await row("HS-WAIT").waitFor();
  assert.equal(queries.at(-1).enterpriseName, "Công ty chờ");
  assert.equal(queries.at(-1).cursor, undefined);
  await page.getByRole("button", { name: "Xóa lọc" }).click();
  await row("HS-WAIT").waitFor();
  assert.equal(queries.at(-1).code, undefined);
  console.log("UI normal: tab, filter và cursor");

  await row("HS-WAIT").getByRole("link", { name: "Xem chi tiết" }).click();
  await page.getByRole("heading", { name: "Hồ sơ HS-WAIT" }).waitFor();
  assert.equal(await page.getByRole("heading", { name: "Thông tin đã nộp" }).count(), 0);
  assert.equal(await page.locator(".oa-renderer").count(), 0);
  await page.getByRole("link", { name: /Danh sách hồ sơ/ }).click();
  await page.getByRole("tab", { name: "Hồ sơ của tôi" }).click();
  await row("HS-MINE").waitFor();
  await row("HS-MINE").getByRole("link", { name: "Xem chi tiết" }).click();
  const input = page.locator('.oa-renderer input[name="data[demoName]"]');
  await input.waitFor();
  await page.waitForFunction(() => document.querySelector('.oa-renderer input[name="data[demoName]"]')?.value === "Giá trị đã nộp");
  assert.equal(await input.inputValue(), "Giá trị đã nộp");
  assert.equal(await input.isDisabled(), true);
  const download = page.waitForEvent("download");
  await page.getByRole("button", { name: "Tải xuống" }).click();
  assert.equal((await download).suggestedFilename(), "test.pdf");
  contentStatus = 503;
  await page.getByRole("button", { name: "Tải xuống" }).click();
  await page.getByRole("alert").filter({ hasText: "Không tải được file thử nghiệm" }).waitFor();
  console.log("UI normal/error: metadata, snapshot read-only và download");

  await page.getByRole("link", { name: /Danh sách hồ sơ/ }).click();
  await page.getByRole("tab", { name: "Hàng chờ" }).click();
  await row("HS-WAIT").waitFor();
  releaseSlow = null;
  slowGate = new Promise(resolve => { releaseSlow = resolve; });
  slowFinished = new Promise(resolve => { finishSlow = resolve; });
  delayCode = "HS-WAIT";
  await page.getByLabel("Mã hồ sơ").fill("HS-WAIT");
  const slowSent = page.waitForRequest(request => request.url().includes("/api/v1/applications?")
    && new URL(request.url()).searchParams.get("code") === "HS-WAIT");
  await page.getByRole("button", { name: "Tìm kiếm" }).click();
  await slowSent;
  await page.getByLabel("Mã hồ sơ").fill("HS-NEXT");
  await page.getByRole("button", { name: "Tìm kiếm" }).click();
  await row("HS-NEXT").waitFor();
  releaseSlow();
  await slowFinished;
  delayCode = "";
  assert.equal(await row("HS-WAIT").count(), 0, "Request cũ không được ghi đè kết quả mới");
  listStatus = 403;
  const forbiddenList = page.waitForResponse(response => new URL(response.url()).pathname === "/api/v1/applications"
    && response.status() === 403);
  await page.getByRole("button", { name: "Tìm kiếm" }).click();
  await forbiddenList;
  await page.getByRole("alert").filter({ hasText: "Bạn không có quyền xem danh sách." }).waitFor();
  assert.equal(await row("HS-NEXT").count(), 0);
  listStatus = 503;
  const unavailableList = page.waitForResponse(response => new URL(response.url()).pathname === "/api/v1/applications"
    && response.status() === 503);
  await page.getByRole("button", { name: "Thử lại" }).click();
  await unavailableList;
  await page.getByRole("alert").filter({ hasText: "Dịch vụ hồ sơ tạm thời không khả dụng." }).waitFor();
  listStatus = 200;
  await page.getByRole("button", { name: "Thử lại" }).click();
  await row("HS-NEXT").waitFor();
  detailStatus = 404;
  const missingDetail = page.waitForResponse(response => new URL(response.url()).pathname.endsWith(fileId)
    && response.status() === 404);
  await row("HS-NEXT").getByRole("link", { name: "Xem chi tiết" }).click();
  await missingDetail;
  await page.getByRole("alert").filter({ hasText: "Không tìm thấy hồ sơ thử nghiệm." }).waitFor();
  await page.getByRole("link", { name: /Danh sách hồ sơ/ }).click();
  await row("HS-WAIT").waitFor();
  await filterNext();
  detailStatus = 503;
  const unavailableDetail = page.waitForResponse(response => new URL(response.url()).pathname.endsWith(fileId)
    && response.status() === 503);
  await row("HS-NEXT").getByRole("link", { name: "Xem chi tiết" }).click();
  await unavailableDetail;
  await page.getByRole("alert").filter({ hasText: "Dịch vụ chi tiết tạm thời không khả dụng." }).waitFor();
  await page.getByRole("link", { name: /Danh sách hồ sơ/ }).click();
  await row("HS-WAIT").waitFor();
  await filterNext();
  detailStatus = 401;
  await row("HS-NEXT").getByRole("link", { name: "Xem chi tiết" }).click();
  await page.waitForURL(origin + "/login");
  console.log("UI error: 401, 403, 404, API unavailable và request sai thứ tự");
} finally {
  await browser.close();
}
