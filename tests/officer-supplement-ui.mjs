import assert from "node:assert/strict";
import { chromium } from "playwright";

const origin = process.env.OFFICER_WEB_URL || "http://127.0.0.1:3101";
const id = "11111111-1111-4111-8111-111111111111";
const schema = { components: [{ type: "textfield", key: "demoName", label: "Tên thử nghiệm", input: true }] };
const browser = await chromium.launch({ channel: "chrome", headless: true });

async function open(mode = "normal", initial = "UNDER_REVIEW") {
  const page = await browser.newPage();
  page.setDefaultTimeout(12000);
  const state = { status: initial, version: 3, posts: [], details: 0 };
  let release;
  const held = new Promise(resolve => { release = resolve; });
  const summary = () => ({ id, code: "HS-SUPPLEMENT", procedureCode: "P01",
    procedureName: "Thành lập doanh nghiệp", enterpriseName: "Công ty thử nghiệm",
    status: state.status, version: state.version, latestRound: 2,
    updatedAt: "2026-12-24T09:00:00Z" });
  await page.route("**/api/v1/**", async route => {
    const req = route.request();
    const path = new URL(req.url()).pathname;
    const send = (status, json, headers = {}) => route.fulfill({ status, json, headers });
    if (path === "/api/v1/auth/login") return send(200, { accessToken: "test-token", expiresIn: 900 });
    if (path === "/api/v1/me") return send(200, { login: "test-officer", fullName: "Cán bộ thử nghiệm",
      email: "test@example.local", roles: ["OFFICER"] });
    assert.equal(req.headers().authorization, "Bearer test-token");
    if (path === "/api/v1/applications") {
      return send(200, { items: [summary()], nextCursor: null });
    }
    if (path === `/api/v1/applications/${id}` && req.method() === "GET") {
      state.details++;
      return send(200, { application: summary(), schemaId: id, revisionNo: 6, sourceRef: null,
        schemaJson: schema, documents: [], submission: { id, round: 2, submittedBy: id,
          submittedAt: "2026-12-24T09:00:00Z", data: { demoName: "Đã nộp" } }, files: [] },
      { etag: `"${state.version}"` });
    }
    if (path === `/api/v1/applications/${id}/supplement` ||
        path === `/api/v1/applications/${id}/review`) {
      assert.equal(req.method(), "POST");
      assert.equal(req.headers()["if-match"], `"${state.version}"`);
      const action = path.endsWith("/supplement") ? "supplement" : "review";
      if (action === "supplement") {
        assert.equal(req.headers()["content-type"], "application/json");
        assert.deepEqual(JSON.parse(req.postData()), { reason: "Cần bổ sung giấy tờ." });
      } else assert.equal(req.postData() || "", "");
      state.posts.push(action);
      if (mode === "slow") await held;
      const failures = {
        bad: [400, "INVALID_REASON", "Lý do không hợp lệ."],
        forbidden: [403, "FORBIDDEN", "Không có quyền xử lý."],
        missing: [404, "NOT_FOUND", "Không tìm thấy hồ sơ."],
        invalid: [409, "INVALID_STATE", "Trạng thái không hợp lệ."],
        stale: [412, "STALE_VERSION", "Hồ sơ đã được cập nhật."],
      };
      if (mode === "unauthorized") return send(401, { code: "UNAUTHORIZED", message: "Phiên đăng nhập hết hạn." });
      if (mode === "network") return route.abort("failed");
      if (failures[mode]) {
        const [status, code, message] = failures[mode];
        return send(status, { code, message });
      }
      state.status = action === "supplement" ? "SUPPLEMENT_REQUIRED" : "UNDER_REVIEW";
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
  await page.getByRole("tab", { name: "Hồ sơ của tôi" }).click();
  await page.getByRole("link", { name: "Xem chi tiết" }).click();
  await page.getByText("HS-SUPPLEMENT").waitFor();
  return { page, state, release };
}

try {
  const normal = await open();
  const button = normal.page.getByRole("button", { name: "Yêu cầu bổ sung" });
  assert.equal(await normal.page.getByLabel("Lý do yêu cầu bổ sung").getAttribute("maxlength"), "2000");
  await button.click();
  await normal.page.getByRole("alert").filter({ hasText: "Lý do bổ sung phải từ 1 đến 2000 ký tự." }).waitFor();
  assert.equal(normal.state.posts.length, 0, "Lý do trống không gửi POST");
  await normal.page.getByLabel("Lý do yêu cầu bổ sung").fill("Cần bổ sung giấy tờ.");
  normal.page.once("dialog", dialog => dialog.dismiss());
  await button.click();
  assert.equal(normal.state.posts.length, 0, "Hủy xác nhận không gửi POST");
  normal.page.once("dialog", dialog => dialog.accept());
  await button.click();
  await normal.page.getByRole("status").filter({ hasText: "Đã yêu cầu bổ sung hồ sơ." }).waitFor();
  await normal.page.getByText("Yêu cầu bổ sung", { exact: true }).waitFor();
  assert.equal(normal.state.posts.length, 1);
  assert.equal(normal.state.details, 2, "Sau POST thành công phải tải lại chi tiết");
  await normal.page.close();

  const slow = await open("slow");
  await slow.page.getByLabel("Lý do yêu cầu bổ sung").fill("Cần bổ sung giấy tờ.");
  slow.page.once("dialog", dialog => dialog.accept());
  await slow.page.getByRole("button", { name: "Yêu cầu bổ sung" }).click();
  await slow.page.getByRole("button", { name: "Đang xử lý…" }).waitFor();
  assert.equal(await slow.page.getByRole("button", { name: "Đang xử lý…" }).isDisabled(), true);
  assert.deepEqual(slow.state.posts, ["supplement"], "Double click không tạo request thứ hai");
  slow.release();
  await slow.page.getByText("Yêu cầu bổ sung", { exact: true }).waitFor();
  await slow.page.close();

  const again = await open("normal", "RESUBMITTED");
  assert.equal(await again.page.getByRole("button", { name: "Yêu cầu bổ sung" }).count(), 0);
  again.page.once("dialog", dialog => dialog.accept());
  await again.page.getByRole("button", { name: "Xét duyệt lại" }).click();
  await again.page.getByText("Đang xét duyệt", { exact: true }).waitFor();
  assert.deepEqual(again.state.posts, ["review"]);
  assert.equal(again.state.details, 2);
  await again.page.close();

  for (const [mode, message] of [
    ["bad", "Lý do không hợp lệ."], ["forbidden", "Không có quyền xử lý."],
    ["missing", "Không tìm thấy hồ sơ."], ["invalid", "Trạng thái không hợp lệ."],
    ["stale", "Hồ sơ đã được cập nhật."],
    ["network", "Chưa xác định được kết quả thao tác do mất kết nối."],
  ]) {
    const current = await open(mode);
    await current.page.getByLabel("Lý do yêu cầu bổ sung").fill("Cần bổ sung giấy tờ.");
    current.page.once("dialog", dialog => dialog.accept());
    await current.page.getByRole("button", { name: "Yêu cầu bổ sung" }).click();
    await current.page.getByRole("alert").filter({ hasText: message }).waitFor();
    assert.deepEqual(current.state.posts, ["supplement"], `${mode}: không tự retry POST`);
    if (mode === "bad") {
      assert.equal(await current.page.getByLabel("Lý do yêu cầu bổ sung").isEnabled(), true);
      assert.equal(await current.page.getByLabel("Lý do yêu cầu bổ sung").inputValue(), "Cần bổ sung giấy tờ.");
    } else {
      assert.equal(await current.page.getByRole("button", { name: "Yêu cầu bổ sung" }).isDisabled(), true);
      await current.page.getByRole("button", { name: "Tải lại hồ sơ" }).click();
      assert.deepEqual(current.state.posts, ["supplement"], `${mode}: tải lại chỉ dùng GET`);
    }
    await current.page.close();
  }
  const expired = await open("unauthorized");
  await expired.page.getByLabel("Lý do yêu cầu bổ sung").fill("Cần bổ sung giấy tờ.");
  expired.page.once("dialog", dialog => dialog.accept());
  await expired.page.getByRole("button", { name: "Yêu cầu bổ sung" }).click();
  await expired.page.waitForURL(origin + "/login");
  assert.deepEqual(expired.state.posts, ["supplement"]);
  await expired.page.close();
  console.log("Officer supplement UI: normal, validation, review lại, double click và lỗi API");
} finally {
  await browser.close();
}
