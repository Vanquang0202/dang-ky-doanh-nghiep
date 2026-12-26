import assert from "node:assert/strict";
import { chromium } from "playwright";

const origin = process.env.OFFICER_WEB_URL || "http://127.0.0.1:3101";
const id = "11111111-1111-4111-8111-111111111111";
const browser = await chromium.launch({ channel: "chrome", headless: true });

async function open(mode = "normal") {
  const page = await browser.newPage();
  page.setDefaultTimeout(12000);
  const state = { status: "UNDER_REVIEW", version: 3, posts: [], details: 0 };
  let release;
  const held = new Promise(resolve => { release = resolve; });
  const summary = () => ({ id, code: "HS-DECISION", procedureCode: "P01", procedureName: "Thủ tục thử nghiệm",
    enterpriseName: "Công ty thử nghiệm", status: state.status, version: state.version,
    latestRound: 2, updatedAt: "2026-12-25T09:00:00Z" });
  await page.route("**/api/v1/**", async route => {
    const req = route.request();
    const path = new URL(req.url()).pathname;
    const send = (status, json, headers = {}) => route.fulfill({ status, json, headers });
    if (path === "/api/v1/auth/login") return send(200, { accessToken: "test-token", expiresIn: 900 });
    if (path === "/api/v1/me") return send(200, { login: "test-officer", fullName: "Cán bộ thử nghiệm",
      email: "test@example.local", roles: ["OFFICER"] });
    assert.equal(req.headers().authorization, "Bearer test-token");
    if (path === "/api/v1/applications" && req.method() === "GET")
      return send(200, { items: [summary()], nextCursor: null });
    if (path === `/api/v1/applications/${id}` && req.method() === "GET") {
      state.details++;
      return send(200, { application: summary(), schemaId: id, revisionNo: 6, sourceRef: null,
        schemaJson: { components: [{ type: "textfield", key: "demoName",
          label: "Tên thử nghiệm", input: true }] }, documents: [],
        submission: { id, round: 2, submittedBy: id, submittedAt: "2026-12-25T09:00:00Z",
          data: { demoName: "Dữ liệu đã nộp" } }, files: [] }, { etag: `"${state.version}"` });
    }
    if (path === `/api/v1/applications/${id}/approve` ||
        path === `/api/v1/applications/${id}/reject`) {
      const action = path.endsWith("/approve") ? "approve" : "reject";
      assert.equal(req.method(), "POST");
      assert.equal(req.headers()["if-match"], `"${state.version}"`);
      assert.equal(req.headers()["content-type"], "application/json");
      assert.deepEqual(JSON.parse(req.postData()), action === "approve" ?
        { message: "Kết quả mô phỏng" } : { reason: "Thiếu căn cứ" });
      state.posts.push(action);
      if (mode === "slow") await held;
      const failures = {
        validation: [400, "INVALID_DECISION", "Nội dung không hợp lệ."],
        forbidden: [403, "FORBIDDEN", "Không có quyền xử lý."],
        missing: [404, "NOT_FOUND", "Không tìm thấy hồ sơ."],
        invalid: [409, "INVALID_STATE", "Hồ sơ đã kết thúc."],
        stale: [412, "STALE_VERSION", "Version đã thay đổi."],
      };
      if (mode === "unauthorized") return send(401, { code: "UNAUTHORIZED", message: "Phiên đăng nhập hết hạn." });
      if (mode === "network") return route.abort("failed");
      if (failures[mode]) {
        const [status, code, message] = failures[mode];
        return send(status, { code, message });
      }
      state.status = action === "approve" ? "APPROVED" : "REJECTED";
      state.version++;
      return send(200, { status: state.status, version: state.version }, { etag: `"${state.version}"` });
    }
    throw Error("Request ngoài fixture: " + path);
  });
  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("test-officer");
  await page.locator("#password").fill("test-only");
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.locator('.dk-nav-main a[href="/applications"]').click();
  await page.getByRole("tab", { name: "Hồ sơ của tôi" }).click();
  await page.getByRole("link", { name: "Xem chi tiết" }).click();
  await page.locator(".oa-metadata b").filter({ hasText: "Đang xét duyệt" }).waitFor();
  assert.equal(await page.getByRole("button", { name: "Phê duyệt", exact: true }).count(), 1,
    "Hồ sơ UNDER_REVIEW đã tải nhưng thiếu nút Phê duyệt; kiểm tra officer-web có đang phục vụ source mới.");
  return { page, state, release };
}

async function choose(page, action) {
  const approve = action === "approve";
  await page.getByRole("button", { name: approve ? "Phê duyệt" : "Từ chối", exact: true }).click();
  const input = page.getByLabel(approve ? "Nội dung phê duyệt" : "Lý do từ chối");
  const submit = page.getByRole("button", { name: approve ? "Xác nhận phê duyệt" : "Xác nhận từ chối" });
  await submit.click();
  await page.locator("#decision-error[role=alert]").waitFor();
  await input.fill(approve ? "Kết quả mô phỏng" : "Thiếu căn cứ");
  return { input, submit };
}

try {
  for (const [action, status, message] of [
    ["approve", "APPROVED", "Đã phê duyệt hồ sơ."],
    ["reject", "REJECTED", "Đã từ chối hồ sơ."],
  ]) {
    const current = await open();
    const { submit } = await choose(current.page, action);
    const detailsBeforeDecision = current.state.details;
    assert.equal(current.state.posts.length, 0, "Nội dung trống không gọi API");
    current.page.once("dialog", dialog => dialog.dismiss());
    await submit.click();
    assert.equal(current.state.posts.length, 0, "Hủy xác nhận không gọi API");
    current.page.once("dialog", dialog => dialog.accept());
    await submit.click();
    await current.page.locator(".oa-success[role=status]").filter({ hasText: message }).waitFor();
    await current.page.locator(".oa-metadata b").filter({ hasText: status === "APPROVED" ? "Đã duyệt" : "Từ chối" }).waitFor();
    assert.deepEqual(current.state.posts, [action]);
    assert.equal(current.state.details, detailsBeforeDecision + 1, "Sau quyết định phải tải lại chi tiết");
    assert.equal(await current.page.getByRole("button", { name: "Phê duyệt", exact: true }).count(), 0);
    assert.equal(await current.page.getByRole("button", { name: "Từ chối", exact: true }).count(), 0);
    await current.page.close();
  }
  for (const [mode, message] of [
    ["validation", "Nội dung không hợp lệ."], ["forbidden", "Không có quyền xử lý."],
    ["missing", "Không tìm thấy hồ sơ."], ["invalid", "Hồ sơ đã kết thúc."],
    ["stale", "Version đã thay đổi."],
    ["network", "Chưa xác định được kết quả thao tác do mất kết nối."],
  ]) {
    const current = await open(mode);
    const { input, submit } = await choose(current.page, "approve");
    current.page.once("dialog", dialog => dialog.accept());
    await submit.click();
    await current.page.locator(".oa-error[role=alert]").filter({ hasText: message }).waitFor();
    assert.deepEqual(current.state.posts, ["approve"], `${mode}: không tự retry`);
    if (mode === "validation") {
      assert.equal(await input.inputValue(), "Kết quả mô phỏng");
      assert.equal(await submit.isEnabled(), true);
    } else {
      assert.equal(await submit.isDisabled(), true);
      await current.page.getByRole("button", { name: "Tải lại hồ sơ" }).click();
      assert.deepEqual(current.state.posts, ["approve"], `${mode}: reload chỉ GET`);
    }
    await current.page.close();
  }
  const expired = await open("unauthorized");
  const { submit: expiredSubmit } = await choose(expired.page, "reject");
  expired.page.once("dialog", dialog => dialog.accept());
  await expiredSubmit.click();
  await expired.page.waitForURL(origin + "/login");
  assert.deepEqual(expired.state.posts, ["reject"]);
  await expired.page.close();

  const slow = await open("slow");
  const { submit: slowSubmit } = await choose(slow.page, "approve");
  slow.page.once("dialog", dialog => dialog.accept());
  await slowSubmit.evaluate(button => { button.click(); button.click(); });
  await slow.page.getByRole("button", { name: "Đang xử lý…" }).waitFor();
  assert.equal(await slow.page.getByRole("button", { name: "Đang xử lý…" }).isDisabled(), true);
  assert.deepEqual(slow.state.posts, ["approve"], "Double click chỉ một POST");
  slow.release();
  await slow.page.locator(".oa-success[role=status]").filter({ hasText: "Đã phê duyệt hồ sơ." }).waitFor();
  await slow.page.close();
  console.log("Officer decision UI: approve/reject, validation, confirmation, auth, stale, network, double click");
} finally {
  await browser.close();
}
