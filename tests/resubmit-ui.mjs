import assert from "node:assert/strict";
import { chromium } from "playwright";

const origin = process.env.CITIZEN_WEB_URL || "http://127.0.0.1:3100";
const id = "11111111-1111-4111-8111-111111111111";
const docId = "22222222-2222-4222-8222-222222222222";
const oldFile = "33333333-3333-4333-8333-333333333333";
const newFile = "44444444-4444-4444-8444-444444444444";
const rule = { id: docId, label: "Giấy tờ thử nghiệm", mode: "OPTIONAL", conditionJson: null,
  minFiles: 0, maxFiles: 2, maxFileSize: 10000, allowedFormats: ["application/pdf"] };
const file = fileId => ({ documentId: docId, fileId, originalName: fileId === oldFile ? "old.pdf" : "new.pdf",
  mediaType: "application/pdf", sizeBytes: 100, sha256: "test" });
const browser = await chromium.launch({ channel: "chrome", headless: true });

async function open(mode = "normal") {
  const page = await browser.newPage();
  page.setDefaultTimeout(12000);
  const state = { status: "SUPPLEMENT_REQUIRED", version: 5, data: { enterpriseName: "Công ty cũ" },
    files: [file(oldFile)], postCount: 0, saves: [], uploads: 0, detailCount: 0 };
  let releasePost;
  const held = new Promise(resolve => { releasePost = resolve; });
  const detail = () => ({ id, code: "HS-RESUBMIT", procedureCode: "P01", procedureName: "Thủ tục thử nghiệm",
    schemaId: "55555555-5555-4555-8555-555555555555", revisionNo: 6, enterpriseName: state.data.enterpriseName,
    status: state.status, version: state.version, latestRound: state.status === "RESUBMITTED" ? 2 : 1,
    allowedActions: state.status === "SUPPLEMENT_REQUIRED" ? ["SAVE_DRAFT", "RESUBMIT"] : [],
    updatedAt: "2026-12-25T09:00:00Z",
    schemaJson: { display: "form", components: [{ type: "textfield", key: "enterpriseName",
      label: "Tên doanh nghiệp", input: true, validate: { required: true } }] },
    data: state.data, files: state.files, documents: [rule] });
  await page.route("**/api/v1/**", async route => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    const send = (status, body, headers = {}) => route.fulfill({ status, json: body, headers });
    if (path === "/api/v1/auth/login") return send(200, { accessToken: "test-token", expiresIn: 900 });
    if (path === "/api/v1/me") return send(200, { login: "test-citizen", fullName: "Người dân thử nghiệm",
      email: "test@example.local", roles: ["CITIZEN"] });
    assert.equal(request.headers().authorization, "Bearer test-token");
    if (path === "/api/v1/procedures" && request.method() === "GET")
      return send(200, { items: [{ code: "P01", name: "Thủ tục thử nghiệm" }] });
    if (path === "/api/v1/applications" && request.method() === "GET")
      return send(200, { items: [{ id, code: "HS-RESUBMIT", procedureName: "Thủ tục thử nghiệm",
        enterpriseName: state.data.enterpriseName, status: state.status, updatedAt: "2026-12-25T09:00:00Z" }],
        nextCursor: null });
    if (path === `/api/v1/applications/${id}` && request.method() === "GET") {
      state.detailCount++;
      return send(200, detail(), { ETag: `"${state.version}"` });
    }
    if (path === `/api/v1/applications/${id}/history`)
      return send(200, [{ submissionId: id, action: "SUPPLEMENT", fromStatus: "UNDER_REVIEW",
        toStatus: "SUPPLEMENT_REQUIRED", reason: "Cần bổ sung giấy tờ.", occurredAt: "2026-12-25T09:00:00Z",
        appVersion: 5 }]);
    if (path === `/api/v1/applications/${id}/files` && request.method() === "POST") {
      state.uploads++;
      return send(201, { ...file(newFile), state: "READY" });
    }
    if (path === `/api/v1/applications/${id}/draft` && request.method() === "PUT") {
      assert.equal(request.headers()["if-match"], `"${state.version}"`);
      const body = request.postDataJSON();
      state.saves.push(body);
      if (mode === "saveFailure") return send(503, { code: "API_UNAVAILABLE" });
      state.data = body.data;
      state.files = body.files.map(link => file(link.fileId));
      state.version++;
      return send(200, detail(), { ETag: `"${state.version}"` });
    }
    if (path === `/api/v1/applications/${id}/resubmit` && request.method() === "POST") {
      state.postCount++;
      assert.equal(request.headers()["if-match"], `"${state.version}"`);
      assert.equal(request.postData() || "", "", "Nộp lại dùng body rỗng");
      if (mode === "slow") await held;
      if (mode === "stale") return send(412, { code: "STALE_VERSION", message: "Version cũ." });
      if (mode === "invalid") return send(422, { code: "INVALID_DATA", message: "Thiếu dữ liệu." });
      if (mode === "conflict") return send(409, { code: "NOT_RESUBMITTABLE", message: "Sai trạng thái." });
      if (mode === "unauthorized") return send(401, { code: "UNAUTHORIZED" });
      if (mode === "lostResponse") {
        state.status = "RESUBMITTED"; state.version++;
        return route.abort("failed");
      }
      state.status = "RESUBMITTED"; state.version++;
      return send(200, { status: "RESUBMITTED", version: state.version, round: 2, submissionId: id },
        { ETag: `"${state.version}"` });
    }
    throw Error("Request ngoài fixture: " + path);
  });
  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("test-citizen");
  await page.locator("#password").fill("test-only");
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.locator('.dk-nav-main a[href="/applications"]').click();
  await page.locator(`a[href="/applications/${id}"]`).click();
  await page.getByRole("heading", { name: "Lý do yêu cầu bổ sung" }).waitFor();
  assert.equal(await page.getByText("Cần bổ sung giấy tờ.").count(), 1);
  assert.match(await page.locator(".draft-heading").innerText(), /phiên bản 6/);
  return { page, state, releasePost };
}

try {
  const normal = await open();
  await normal.page.getByLabel("Tên doanh nghiệp").fill("Công ty mới");
  await normal.page.getByRole("button", { name: "Bỏ liên kết" }).click();
  assert.equal(normal.state.files.length, 1, "Bỏ liên kết trên UI chưa xóa file đã nộp");
  const picker = normal.page.getByLabel("Thêm file Giấy tờ thử nghiệm");
  await picker.setInputFiles({ name: "new.pdf", mimeType: "application/pdf",
    buffer: Buffer.from("%PDF-1.4\n1 0 obj<</Type/Catalog>>endobj\n%%EOF") });
  await normal.page.getByText("new.pdf").waitFor();
  normal.page.once("dialog", dialog => dialog.accept());
  await normal.page.getByRole("button", { name: "Nộp lại hồ sơ" }).click();
  await normal.page.locator('.draft-message[role="status"]').filter({ hasText: "Đã nộp lại hồ sơ" }).waitFor();
  assert.equal(normal.state.postCount, 1);
  assert.equal(normal.state.saves.length, 1);
  assert.deepEqual(normal.state.saves[0].files, [{ documentId: docId, fileId: newFile }]);
  assert.equal(normal.state.version, 7, "PUT và POST đều tăng version");
  assert.ok(normal.state.detailCount >= 2, "Sau nộp lại tải chi tiết mới");
  assert.equal(await normal.page.getByLabel("Tên doanh nghiệp").isEditable(), false);
  assert.equal(await normal.page.getByRole("button", { name: "Nộp lại hồ sơ" }).count(), 0);
  await normal.page.close();

  for (const mode of ["saveFailure", "stale", "invalid", "conflict", "lostResponse", "unauthorized"]) {
    const current = await open(mode);
    if (mode === "saveFailure") await current.page.getByLabel("Tên doanh nghiệp").fill("Chưa lưu");
    current.page.once("dialog", dialog => dialog.accept());
    await current.page.getByRole("button", { name: "Nộp lại hồ sơ" }).click();
    if (mode === "unauthorized") await current.page.waitForURL(origin + "/login");
    else await current.page.locator('.draft-message[role="alert"]').waitFor();
    assert.equal(current.state.postCount, mode === "saveFailure" ? 0 : 1, `${mode}: không tự retry POST`);
    if (mode === "stale" || mode === "conflict" || mode === "lostResponse")
      await current.page.getByRole("button", { name: "Tải lại hồ sơ" }).waitFor();
    if (mode === "lostResponse") {
      await current.page.getByRole("button", { name: "Tải lại hồ sơ" }).click();
      await current.page.locator('.draft-submitted[role="status"]').filter({ hasText: "Đã nộp lại hồ sơ" }).waitFor();
      assert.equal(await current.page.getByLabel("Tên doanh nghiệp").isEditable(), false);
      assert.equal(current.state.postCount, 1);
    }
    await current.page.close();
  }
  const slow = await open("slow");
  slow.page.once("dialog", dialog => dialog.accept());
  await slow.page.getByRole("button", { name: "Nộp lại hồ sơ" }).click();
  await slow.page.getByRole("button", { name: "Đang nộp…" }).waitFor();
  assert.equal(await slow.page.getByRole("button", { name: "Đang nộp…" }).isDisabled(), true);
  assert.equal(slow.state.postCount, 1);
  slow.releasePost();
  await slow.page.locator('.draft-message[role="status"]').filter({ hasText: "Đã nộp lại hồ sơ" }).waitFor();
  await slow.page.close();
  console.log("Resubmit UI: normal, upload, unlink, snapshot, conflict, validation, session và double click");
} finally {
  await browser.close();
}
