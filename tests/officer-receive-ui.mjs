import assert from "node:assert/strict";
import { chromium } from "playwright";

const origin = process.env.OFFICER_WEB_URL || "http://127.0.0.1:3101";
const id = "11111111-1111-4111-8111-111111111111";
const fileId = "22222222-2222-4222-8222-222222222222";
const now = "2026-12-24T09:00:00Z";
const schema = { components: [{ type: "textfield", key: "demoName", label: "Tên thử nghiệm", input: true }] };
const files = [{ documentId: fileId, documentLabel: "Giấy tờ đã nộp", fileId,
  originalName: "proof.pdf", mediaType: "application/pdf", sizeBytes: 9, sha256: "test" }];
const browser = await chromium.launch({ channel: "chrome", headless: true });

async function scenario(mode = "normal") {
  const page = await browser.newPage();
  page.setDefaultTimeout(12000);
  const state = { status: "SUBMITTED", version: 1, otherTaken: false, actions: [] };
  let releaseAction, actionSeen;
  const held = new Promise(resolve => { releaseAction = resolve; });
  const seen = new Promise(resolve => { actionSeen = resolve; });
  const summary = () => ({ id, code: "HS-TEST", procedureCode: "P01", procedureName: "Thành lập doanh nghiệp",
    enterpriseName: "Công ty thử nghiệm", status: state.status, version: state.version,
    latestRound: 1, updatedAt: now });
  const detail = () => ({ application: summary(), schemaId: fileId, revisionNo: 6, sourceRef: "TEST",
    schemaJson: state.status === "SUBMITTED" ? null : schema,
    documents: state.status === "SUBMITTED" ? null : [],
    submission: state.status === "SUBMITTED" ? null : { id: fileId, round: 1,
      submittedBy: fileId, submittedAt: now, data: { demoName: "Giá trị đã nộp" } },
    files: state.status === "SUBMITTED" ? [] : files });
  await page.route("**/api/v1/**", async route => {
    const req = route.request();
    const path = new URL(req.url()).pathname;
    const send = (status, json, headers) => route.fulfill({ status, json, headers });
    if (path === "/api/v1/auth/login") return send(200, { accessToken: "test-token", expiresIn: 900 });
    if (path === "/api/v1/me") return send(200, { login: "test-officer", fullName: "Cán bộ thử nghiệm",
      email: "test@example.local", roles: ["OFFICER"] });
    assert.equal(req.headers().authorization, "Bearer test-token");
    if (path === "/api/v1/applications") {
      const queue = new URL(req.url()).searchParams.get("queue");
      const visible = queue === "waiting" ? state.status === "SUBMITTED" : state.status !== "SUBMITTED";
      return send(200, { items: visible ? [summary()] : [], nextCursor: null });
    }
    if (path === `/api/v1/applications/${id}`) {
      if (state.otherTaken) return send(404, { code: "NOT_FOUND", message: "Hồ sơ đã được cán bộ khác tiếp nhận." });
      return send(200, detail(), { etag: `"${state.version}"` });
    }
    if (path.endsWith("/receive") || path.endsWith("/review")) {
      const action = path.endsWith("/receive") ? "receive" : "review";
      assert.equal(req.method(), "POST");
      assert.equal(req.headers()["if-match"], `"${state.version}"`);
      assert.equal(req.postData() || "", "", "POST action không có body");
      state.actions.push(action);
      actionSeen();
      if (mode === "normal" && action === "receive") await held;
      if (mode === "stale" || mode === "taken") {
        state.otherTaken = true;
        state.status = "RECEIVED"; state.version++;
        return send(mode === "stale" ? 412 : 404,
          { code: mode === "stale" ? "STALE_VERSION" : "NOT_FOUND",
            message: mode === "stale" ? "Version đã thay đổi." : "Hồ sơ đã được tiếp nhận." });
      }
      if (mode === "invalidState") return send(409, { code: "INVALID_STATE", message: "Trạng thái không hợp lệ." });
      if (mode === "forbidden") return send(403, { code: "FORBIDDEN", message: "Không có quyền tiếp nhận." });
      if (mode === "missing") return send(404, { code: "NOT_FOUND", message: "Không tìm thấy hồ sơ." });
      if (mode === "unauthorized") return send(401, { code: "UNAUTHORIZED", message: "Phiên đăng nhập hết hạn." });
      if (mode === "unavailable") return send(503, { code: "API_UNAVAILABLE", message: "API tạm thời không khả dụng." });
      if (mode === "uncertain") {
        state.status = "RECEIVED"; state.version++;
        return route.abort("failed");
      }
      state.status = action === "receive" ? "RECEIVED" : "UNDER_REVIEW";
      state.version++;
      return send(200, { status: state.status, version: state.version }, { etag: `"${state.version}"` });
    }
    throw Error("Request ngoài fixture: " + path);
  });

  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("test-officer");
  await page.locator("#password").fill("test-only");
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.locator('nav a[href="/applications"]').click();
  await page.getByRole("cell", { name: "HS-TEST" }).waitFor();
  await page.getByRole("link", { name: "Xem chi tiết" }).click();
  await page.getByRole("button", { name: "Tiếp nhận" }).waitFor();
  return { page, state, held, releaseAction, seen };
}

try {
  const { page, state, releaseAction, seen } = await scenario();
  page.once("dialog", dialog => dialog.dismiss());
  await page.getByRole("button", { name: "Tiếp nhận" }).click();
  assert.equal(state.actions.length, 0, "Hủy xác nhận không gọi POST");
  page.once("dialog", dialog => dialog.accept());
  await page.evaluate(() => {
    const button = [...document.querySelectorAll("button")].find(item => item.textContent?.trim() === "Tiếp nhận");
    button.click(); button.click();
  });
  await seen;
  assert.deepEqual(state.actions, ["receive"], "Double click chỉ gửi một request");
  await page.getByRole("button", { name: "Đang xử lý…" }).waitFor();
  assert.equal(await page.getByRole("button", { name: "Đang xử lý…" }).isDisabled(), true);
  releaseAction();
  await page.getByRole("status").filter({ hasText: "Đã tiếp nhận hồ sơ." }).waitFor();
  await page.getByText("Đã tiếp nhận", { exact: true }).waitFor();
  const input = page.locator('.oa-renderer input[name="data[demoName]"]');
  await input.waitFor();
  await page.waitForFunction(() => document.querySelector('.oa-renderer input[name="data[demoName]"]')?.value === "Giá trị đã nộp");
  assert.equal(await input.isDisabled(), true);
  await page.getByText("proof.pdf").waitFor();
  await page.getByRole("link", { name: /Danh sách hồ sơ/ }).click();
  await page.getByText("Không có hồ sơ phù hợp.").waitFor();
  await page.getByRole("tab", { name: "Hồ sơ của tôi" }).click();
  await page.getByRole("cell", { name: "HS-TEST" }).waitFor();
  await page.getByRole("link", { name: "Xem chi tiết" }).click();
  page.once("dialog", dialog => dialog.accept());
  await page.getByRole("button", { name: "Bắt đầu xét duyệt" }).click();
  await page.getByText("Đang xét duyệt", { exact: true }).waitFor();
  assert.deepEqual(state.actions, ["receive", "review"]);
  assert.equal(state.version, 3);
  assert.equal(await page.getByRole("button", { name: "Bắt đầu xét duyệt" }).count(), 0);
  assert.equal(await input.isDisabled(), true);
  await page.close();
  console.log("UI normal: xác nhận, double click, ETag, reload, waiting/mine, snapshot và review");

  for (const [mode, message] of [
    ["stale", "Version đã thay đổi."], ["taken", "Hồ sơ đã được tiếp nhận."],
    ["invalidState", "Trạng thái không hợp lệ."],
    ["forbidden", "Không có quyền tiếp nhận."], ["missing", "Không tìm thấy hồ sơ."],
    ["unavailable", "API tạm thời không khả dụng."],
    ["uncertain", "Chưa xác định được kết quả thao tác do mất kết nối."],
  ]) {
    const current = await scenario(mode);
    current.page.once("dialog", dialog => dialog.accept());
    await current.page.getByRole("button", { name: "Tiếp nhận" }).click();
    await current.page.getByRole("alert").filter({ hasText: message }).waitFor();
    assert.equal(current.state.actions.length, 1, `${mode}: không tự retry POST`);
    assert.equal(await current.page.getByRole("button", { name: "Tiếp nhận" }).isDisabled(), true);
    await current.page.getByRole("button", { name: "Tải lại hồ sơ" }).click();
    if (current.state.otherTaken) {
      await current.page.getByRole("alert").filter({ hasText: "Hồ sơ đã được cán bộ khác tiếp nhận." }).waitFor();
    } else if (mode === "uncertain") {
      await current.page.getByText("Đã tiếp nhận", { exact: true }).waitFor();
      assert.equal(await current.page.getByRole("button", { name: "Tiếp nhận" }).count(), 0);
    } else {
      await current.page.getByRole("button", { name: "Tiếp nhận" }).waitFor();
      assert.equal(await current.page.getByRole("button", { name: "Tiếp nhận" }).isEnabled(), true);
    }
    assert.equal(current.state.actions.length, 1, `${mode}: reload chỉ gọi GET`);
    await current.page.close();
  }
  const unauthorized = await scenario("unauthorized");
  unauthorized.page.once("dialog", dialog => dialog.accept());
  await unauthorized.page.getByRole("button", { name: "Tiếp nhận" }).click();
  await unauthorized.page.waitForURL(origin + "/login");
  assert.equal(unauthorized.state.actions.length, 1);
  await unauthorized.page.close();
  console.log("UI error: 401, 403, 404, 409, 412, 503 và mất response sau commit");
} finally {
  await browser.close();
}
