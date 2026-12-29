import assert from "node:assert/strict";
import { chromium } from "playwright";

const origin = process.env.CITIZEN_WEB_URL || "http://127.0.0.1:3100";
const appId = "11111111-1111-4111-8111-111111111111";
const schemaId = "22222222-2222-4222-8222-222222222222";
const schemaJson = { display: "form", components: [{ type: "textfield", key: "enterpriseName",
  label: "Tên doanh nghiệp", input: true, validate: { required: true } }] };
const procedure = { code: "P01", name: "Thủ tục thử nghiệm Form.io" };
const script = {
  missing: "/* Script đã tải nhưng không tạo window.Formio. */",
  unavailable: "window.Formio = {};",
  synchronous: "window.Formio = { createForm() { throw new Error('runtime error'); } };",
  rejected: "window.Formio = { createForm() { return Promise.reject(new Error('render error')); } };",
  submissionSync: `window.__formioDestroyCount = 0;
    window.Formio = { createForm() { return Promise.resolve({
      setSubmission() { throw new Error('submission error'); },
      destroy() { window.__formioDestroyCount++; }
    }); } };`,
  submissionRejected: `window.__formioDestroyCount = 0;
    window.Formio = { createForm() { return Promise.resolve({
      setSubmission() { return Promise.reject(new Error('submission error')); },
      destroy() { window.__formioDestroyCount++; }
    }); } };`,
  submissionPending: `window.__formioDestroyCount = 0;
    window.Formio = { createForm() { return Promise.resolve({
      setSubmission() {
        window.__formioSubmissionStarted = true;
        return new Promise((resolve, reject) => {
          window.__settleSubmission = fail => fail ? reject(new Error('submission error')) : resolve();
        }).finally(() => { window.__formioSubmissionSettled = true; });
      },
      destroy() { window.__formioDestroyCount++; }
    }); } };`,
};

async function mockApi(page) {
  await page.route("**/api/v1/**", route => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    const send = (body, headers = {}) => route.fulfill({ status: 200, json: body, headers });
    if (path === "/api/v1/auth/login" && request.method() === "POST")
      return send({ accessToken: "runtime-test-token", expiresIn: 900 });
    if (path === "/api/v1/me" && request.method() === "GET")
      return send({ login: "runtime-test", fullName: "Người dân thử nghiệm", email: "test@example.local",
        roles: ["CITIZEN"] });
    assert.equal(request.headers().authorization, "Bearer runtime-test-token");
    if (path === "/api/v1/procedures" && request.method() === "GET")
      return send({ items: [procedure] });
    if (path === "/api/v1/procedures/P01" && request.method() === "GET")
      return send({ procedure, schemaId, revisionNo: 1, schemaJson, documents: [] });
    if (path === "/api/v1/applications" && request.method() === "GET")
      return send({ items: [{ id: appId, code: "HS-RUNTIME", procedureName: procedure.name,
        enterpriseName: "Công ty thử nghiệm", status: "DRAFT", updatedAt: "2026-12-29T00:00:00Z" }],
        nextCursor: null });
    if (path === `/api/v1/applications/${appId}` && request.method() === "GET")
      return send({ id: appId, code: "HS-RUNTIME", procedureCode: "P01", procedureName: procedure.name,
        schemaId, revisionNo: 1, enterpriseName: "Công ty thử nghiệm", status: "DRAFT", version: 0,
        latestRound: null, allowedActions: ["SAVE_DRAFT", "SUBMIT"], updatedAt: "2026-12-29T00:00:00Z",
        schemaJson, data: { enterpriseName: "Công ty thử nghiệm" }, documents: [], files: [] },
        { ETag: '"0"' });
    throw Error(`Request ngoài fixture: ${request.method()} ${path}`);
  });
}

async function login(page) {
  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("runtime-test");
  await page.locator("#password").fill("test-only");
  await page.getByRole("button", { name: "Đăng nhập" }).click();
}

async function openApplication(page) {
  await page.locator('.dk-nav-main a[href="/applications"]').click();
  await page.locator(`a[href="/applications/${appId}"]`).click();
}

const browser = await chromium.launch({ channel: "chrome", headless: true });
try {
  for (const mode of ["normal", "missing", "unavailable", "synchronous", "rejected"]) {
    const page = await browser.newPage();
    page.setDefaultTimeout(12000);
    const pageErrors = [];
    page.on("pageerror", error => pageErrors.push(error.message));
    await page.route("**/formio.js", route => mode === "normal" ? route.continue() :
      route.fulfill({ status: 200, contentType: "application/javascript", body: script[mode] }));
    await mockApi(page);

    try {
      await login(page);
      await page.locator(".dk-procedure-card").filter({ hasText: "P01" })
        .getByRole("link", { name: "Mở biểu mẫu" }).click();
      if (mode === "normal") {
        await page.locator('.renderer input[name="data[enterpriseName]"]').waitFor();
        assert.equal(await page.getByRole("button", { name: "Kiểm tra thông tin" }).isEnabled(), true);
      } else {
        const expected = mode === "rejected" ? "Không thể hiển thị biểu mẫu" : "Không thể khởi tạo Form.io";
        await page.getByRole("alert").filter({ hasText: expected }).waitFor();
        await page.getByRole("alert").filter({ hasText: "Vui lòng tải lại trang" }).waitFor();
        assert.equal(await page.getByRole("button", { name: "Kiểm tra thông tin" }).isDisabled(), true);
        assert.equal(await page.getByRole("button", { name: "Tạo hồ sơ nháp" }).isDisabled(), true);
      }

      await openApplication(page);
      if (mode === "normal") {
        await page.locator('.draft-renderer input[name="data[enterpriseName]"]').waitFor();
        assert.equal(await page.getByRole("button", { name: "Lưu bản nháp" }).isEnabled(), true);
      } else {
        const expected = mode === "rejected" ? "Không thể hiển thị biểu mẫu của hồ sơ" :
          "Không thể khởi tạo Form.io";
        await page.getByRole("alert").filter({ hasText: expected }).waitFor();
        await page.getByRole("alert").filter({ hasText: "Vui lòng tải lại trang" }).waitFor();
        assert.equal(await page.getByRole("button", { name: "Lưu bản nháp" }).isDisabled(), true);
        assert.equal(await page.getByRole("button", { name: "Nộp hồ sơ" }).isDisabled(), true);
      }
      assert.deepEqual(pageErrors, [], `${mode}: không được để lỗi runtime thoát ra trang`);
      console.log(`Citizen Form.io runtime ${mode}: procedure và application`);
    } finally { await page.close(); }
  }

  for (const mode of ["submissionSync", "submissionRejected", "pendingResolve", "pendingReject"]) {
    const page = await browser.newPage();
    page.setDefaultTimeout(12000);
    const pageErrors = [];
    page.on("pageerror", error => pageErrors.push(error.message));
    const runtime = mode.startsWith("pending") ? script.submissionPending : script[mode];
    await page.route("**/formio.js", route => route.fulfill({
      status: 200, contentType: "application/javascript", body: runtime,
    }));
    await mockApi(page);
    try {
      await login(page);
      await openApplication(page);
      if (mode.startsWith("pending")) {
        await page.waitForFunction(() => window.__formioSubmissionStarted === true);
        assert.equal(await page.getByRole("button", { name: "Lưu bản nháp" }).isDisabled(), true,
          "Renderer chưa nạp xong dữ liệu thì chưa được lưu.");
        await page.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
        await page.waitForURL(origin + "/applications");
        await page.waitForFunction(() => window.__formioDestroyCount === 1);
        await page.evaluate(fail => window.__settleSubmission(fail), mode === "pendingReject");
        await page.waitForFunction(() => window.__formioSubmissionSettled === true);
        await page.evaluate(() => new Promise(resolve => requestAnimationFrame(resolve)));
      } else {
        await page.getByRole("alert").filter({ hasText: "Không thể hiển thị biểu mẫu của hồ sơ" }).waitFor();
        await page.waitForFunction(() => window.__formioDestroyCount === 1);
        assert.equal(await page.getByRole("button", { name: "Lưu bản nháp" }).isDisabled(), true);
        assert.equal(await page.getByRole("button", { name: "Nộp hồ sơ" }).isDisabled(), true);
        await page.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
        await page.waitForURL(origin + "/applications");
      }
      assert.equal(await page.evaluate(() => window.__formioDestroyCount), 1,
        `${mode}: instance phải được destroy đúng một lần`);
      assert.deepEqual(pageErrors, [], `${mode}: không được có lỗi chưa xử lý trên trang`);
      console.log(`Citizen Form.io ${mode}: setSubmission và cleanup`);
    } finally { await page.close(); }
  }
} finally { await browser.close(); }
