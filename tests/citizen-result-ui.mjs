import assert from "node:assert/strict";
import { chromium } from "playwright";

const origin = process.env.CITIZEN_WEB_URL || "http://127.0.0.1:3100";
const id = "11111111-1111-4111-8111-111111111111";
const documentId = "22222222-2222-4222-8222-222222222222";
const fileId = "33333333-3333-4333-8333-333333333333";
const resultId = "44444444-4444-4444-8444-444444444444";
const officerId = "55555555-5555-4555-8555-555555555555";
const browser = await chromium.launch({ channel: "chrome", headless: true });

async function open(status = "APPROVED", mode = "normal") {
  const page = await browser.newPage();
  page.setDefaultTimeout(12000);
  const state = { resultCalls: 0, downloadCalls: 0, mode };
  let release;
  const held = new Promise(resolve => { release = resolve; });
  const document = { id: documentId, label: "Giấy tờ thử nghiệm", mode: "REQUIRED",
    conditionJson: null, minFiles: 1, maxFiles: 2, maxFileSize: 5000000,
    allowedFormats: ["application/pdf"] };
  const file = { documentId, fileId, originalName: "da-nop.pdf", mediaType: "application/pdf",
    sizeBytes: 8, sha256: "test" };
  await page.route("**/api/v1/**", async route => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    const send = (code, body, headers = {}) => route.fulfill({ status: code, json: body, headers });
    if (path === "/api/v1/auth/login") return send(200, { accessToken: "test-token", expiresIn: 900 });
    if (path === "/api/v1/me") return send(200, { login: "test-citizen",
      fullName: "Người dân thử nghiệm", email: "test@example.local", roles: ["CITIZEN"] });
    assert.equal(request.headers().authorization, "Bearer test-token");
    if (path === "/api/v1/procedures" && request.method() === "GET")
      return send(200, { items: [{ code: "P01", name: "Thủ tục thử nghiệm" }] });
    if (path === "/api/v1/applications" && request.method() === "GET")
      return send(200, { items: [{ id, code: "HS-RESULT", procedureName: "Thủ tục thử nghiệm",
        enterpriseName: "Công ty thử nghiệm", status, updatedAt: "2026-12-25T09:00:00Z" }],
        nextCursor: null });
    if (path === `/api/v1/applications/${id}` && request.method() === "GET")
      return send(200, { id, code: "HS-RESULT", procedureCode: "P01",
        procedureName: "Thủ tục thử nghiệm", schemaId: id, revisionNo: 6,
        enterpriseName: "Công ty thử nghiệm", status, version: 5, latestRound: 1,
        allowedActions: [], updatedAt: "2026-12-25T09:00:00Z",
        schemaJson: { display: "form", components: [{ type: "textfield", key: "enterpriseName",
          label: "Tên doanh nghiệp", input: true, validate: { required: true } }] },
        data: { enterpriseName: "Công ty thử nghiệm" }, files: [file], documents: [document] },
      { ETag: '"5"' });
    if (path === `/api/v1/applications/${id}/result` && request.method() === "GET") {
      state.resultCalls++;
      if (state.mode === "slow") await held;
      const failure = { forbidden: [403, "FORBIDDEN"], missing: [404, "NOT_FOUND"],
        unauthorized: [401, "UNAUTHORIZED"] }[state.mode];
      if (state.mode === "network") return route.abort("failed");
      if (failure) return send(failure[0], { code: failure[1] });
      return send(200, { id: resultId, submissionId: id, decision: status,
        message: status === "APPROVED" ? "Hồ sơ đáp ứng yêu cầu." : "Thiếu giấy tờ hợp lệ.",
        decidedBy: officerId, decidedAt: "2026-12-25T10:00:00Z" });
    }
    if (path === `/api/v1/applications/${id}/files/${fileId}/content`) {
      state.downloadCalls++;
      return route.fulfill({ status: 200, body: "%PDF-1.4",
        headers: { "Content-Type": "application/pdf" } });
    }
    throw Error("Request ngoài fixture: " + path);
  });
  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("test-citizen");
  await page.locator("#password").fill("test-only");
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.locator('.dk-nav-main a[href="/applications"]').click();
  await page.locator(`a[href="/applications/${id}"]`).click();
  if (mode !== "unauthorized")
    await page.getByRole("heading", { name: "Giấy tờ đính kèm" }).waitFor();
  return { page, state, release };
}

try {
  for (const status of ["APPROVED", "REJECTED"]) {
    const { page, state } = await open(status);
    const section = page.getByRole("region", { name: "Kết quả xử lý" });
    await section.getByText(status === "APPROVED" ? "Hồ sơ đáp ứng yêu cầu." : "Thiếu giấy tờ hợp lệ.").waitFor();
    assert.match(await page.locator(".draft-heading").innerText(),
      status === "APPROVED" ? /Đã phê duyệt/ : /Đã từ chối/);
    await section.getByText(status === "APPROVED" ? "Nội dung phê duyệt" : "Lý do từ chối").waitFor();
    await section.getByText(resultId).waitFor();
    await section.getByText(officerId).waitFor();
    await section.getByText(id).waitFor();
    await section.getByText(/25\/12\/2026/).waitFor();
    assert.equal(await page.getByLabel("Tên doanh nghiệp").isEditable(), false);
    assert.equal(await page.getByRole("button", { name: "Lưu bản nháp" }).count(), 0);
    assert.equal(await page.getByRole("button", { name: "Nộp lại hồ sơ" }).count(), 0);
    assert.equal(await page.getByLabel("Thêm file Giấy tờ thử nghiệm").count(), 0);
    await page.getByText("8 B · Sẵn sàng").waitFor();
    assert.equal(await page.getByText("File tải lên chỉ được gắn vào hồ sơ khi bạn nhấn Lưu bản nháp.").count(), 0);
    assert.equal(await page.getByText("Có thể lưu nháp khi chưa đủ giấy tờ; hệ thống sẽ kiểm tra khi nộp hồ sơ.").count(), 0);
    const resultCallsBeforeDownload = state.resultCalls;
    assert.ok(resultCallsBeforeDownload >= 1, "Trang đã tải kết quả từ API");
    const download = page.waitForEvent("download");
    await page.getByRole("button", { name: "Tải xuống" }).click();
    await download;
    assert.equal(state.downloadCalls, 1);
    assert.equal(state.resultCalls, resultCallsBeforeDownload, "Download không gọi lại API kết quả");
    await page.close();
  }
  const slow = await open("APPROVED", "slow");
  await slow.page.locator('.draft-result [role="status"]').filter({ hasText: "Đang tải kết quả xử lý" }).waitFor();
  slow.release();
  await slow.page.getByRole("region", { name: "Kết quả xử lý" }).getByText("Hồ sơ đáp ứng yêu cầu.").waitFor();
  await slow.page.close();

  for (const [mode, message] of [["forbidden", "không có quyền"], ["missing", "Không tìm thấy"],
    ["network", "Không tải được"]]) {
    const { page, state } = await open("APPROVED", mode);
    const section = page.getByRole("region", { name: "Kết quả xử lý" });
    await section.getByRole("alert").filter({ hasText: message }).waitFor();
    const resultCallsBeforeRetry = state.resultCalls;
    assert.ok(resultCallsBeforeRetry >= 1, `${mode}: đã gọi API kết quả`);
    state.mode = "normal";
    await section.getByRole("button", { name: "Thử lại" }).click();
    await section.getByText("Hồ sơ đáp ứng yêu cầu.").waitFor();
    assert.equal(state.resultCalls, resultCallsBeforeRetry + 1, `${mode}: Thử lại gọi thêm một GET`);
    await page.close();
  }
  const expired = await open("APPROVED", "unauthorized");
  await expired.page.waitForURL(origin + "/login");
  assert.ok(expired.state.resultCalls >= 1, "401 xảy ra khi lấy kết quả");
  await expired.page.close();

  const pending = await open("SUBMITTED");
  assert.equal(await pending.page.getByRole("region", { name: "Kết quả xử lý" }).count(), 0);
  assert.equal(pending.state.resultCalls, 0, "Hồ sơ chưa kết thúc không gọi API kết quả");
  await pending.page.close();
  for (const status of ["RECEIVED", "UNDER_REVIEW"]) {
    const readonly = await open(status);
    await readonly.page.getByText("Giấy tờ của lần nộp hiện tại. Bạn có thể tải file về để xem.").waitFor();
    assert.equal(await readonly.page.getByText("Có thể lưu nháp khi chưa đủ giấy tờ; hệ thống sẽ kiểm tra khi nộp hồ sơ.").count(), 0);
    await readonly.page.getByText("8 B · Sẵn sàng").waitFor();
    await readonly.page.close();
  }
  console.log("Citizen result UI: approved/rejected, read-only, loading, 401/403/404/network, retry PASS");
} finally {
  await browser.close();
}
