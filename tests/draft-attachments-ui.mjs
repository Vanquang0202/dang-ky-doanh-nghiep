import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";
import { chromium } from "playwright";

if (process.env.ATTACHMENT_UI_TEST !== "1") throw Error("Đặt ATTACHMENT_UI_TEST=1 để chạy UI test với API mock.");
const env = parseEnv(readFileSync(".env", "utf8"));
const demo = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const origin = "http://127.0.0.1:" + env.CITIZEN_WEB_PORT;
const appId = "11111111-1111-4111-8111-111111111111";
const requiredId = "22222222-2222-4222-8222-222222222222";
const optionalId = "33333333-3333-4333-8333-333333333333";
const documents = [
  { id: requiredId, label: "Giấy tờ bắt buộc", mode: "REQUIRED", conditionJson: null,
    minFiles: 1, maxFiles: 2, maxFileSize: 10000, allowedFormats: ["image/png", "application/pdf"] },
  { id: optionalId, label: "Giấy tờ không bắt buộc", mode: "OPTIONAL", conditionJson: null,
    minFiles: 0, maxFiles: 1, maxFileSize: 10000, allowedFormats: ["image/jpeg"] },
];
let version = 0;
let storedData = {};
let storedFiles = [];
const uploadedFiles = new Map();
let state = "DRAFT";
let uploadCount = 0;
let failUpload = false;
let forceConflict = false;
const browser = await chromium.launch({ channel: "chrome", headless: false });
const page = await browser.newPage({ acceptDownloads: true });
const path = `/api/v1/applications/${appId}`;
const response = () => ({ id: appId, code: "HS-UI-TEST", procedureCode: "P04",
  procedureName: "Thay đổi tên doanh nghiệp", schemaId: "44444444-4444-4444-8444-444444444444",
  revisionNo: 1, enterpriseName: null, status: state, version, updatedAt: new Date().toISOString(),
  schemaJson: { display: "form", components: [{ type: "textfield", key: "demoName", label: "Tên doanh nghiệp" }] },
  data: storedData, files: storedFiles, documents });
const fixture = (name, size = 100) => ({ name, mimeType: name.endsWith(".jpg") ? "image/jpeg" : "image/png",
  buffer: Buffer.alloc(size, 1) });

try {
  await page.goto(origin + "/login");
  await page.getByLabel("Tên đăng nhập").fill("dan01");
  await page.locator("#password").fill(demo.dan01);
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.waitForURL(origin + "/");
  await page.route(url => url.pathname === "/api/v1/applications", route =>
    route.fulfill({ status: 200, contentType: "application/json",
      body: JSON.stringify({ items: [{ id: appId, code: "HS-UI-TEST", procedureName: "Thay đổi tên doanh nghiệp",
        enterpriseName: null, status: state, updatedAt: new Date().toISOString() }], nextCursor: null }) }));
  await page.route("**" + path + "**", async route => {
    const url = new URL(route.request().url());
    const method = route.request().method();
    if (url.pathname === path && method === "GET")
      return route.fulfill({ status: 200, contentType: "application/json",
        headers: { ETag: `"${version}"` }, body: JSON.stringify(response()) });
    if (url.pathname === path + "/draft" && method === "PUT") {
      if (forceConflict || route.request().headers()["if-match"] !== `"${version}"`)
        return route.fulfill({ status: 412, contentType: "application/json", body: JSON.stringify({ code: "STALE_VERSION" }) });
      const body = route.request().postDataJSON();
      storedData = body.data; storedFiles = body.files.map(file => ({ ...file, ...uploadedFiles.get(file.fileId) }));
      version++;
      return route.fulfill({ status: 200, contentType: "application/json",
        headers: { ETag: `"${version}"` }, body: JSON.stringify(response()) });
    }
    if (url.pathname === path + "/files" && method === "POST") {
      uploadCount++;
      if (failUpload) return route.fulfill({ status: 503, contentType: "application/json",
        body: JSON.stringify({ code: "STORAGE_UNAVAILABLE", message: "Không tải được file lên storage." }) });
      const name = /filename="([^"]+)"/.exec(route.request().postData() || "")?.[1] || "test.png";
      const fileId = randomUUID();
      const metadata = { originalName: name, mediaType: name.endsWith(".jpg") ? "image/jpeg" : "image/png",
        sizeBytes: 100, sha256: "test" };
      uploadedFiles.set(fileId, metadata);
      return route.fulfill({ status: 201, contentType: "application/json",
        body: JSON.stringify({ fileId, state: "READY", ...metadata }) });
    }
    if (url.pathname.endsWith("/content") && method === "GET")
      return route.fulfill({ status: 200, contentType: "image/png", body: "test file" });
    return route.continue();
  });
  await page.getByRole("link", { name: "Hồ sơ của tôi" }).first().click();
  await page.locator(`a[href="/applications/${appId}"]`).click();
  await page.getByRole("heading", { name: "Giấy tờ đính kèm" }).waitFor();
  await page.getByText("Giấy tờ bắt buộc", { exact: true }).waitFor();
  const save = page.getByRole("button", { name: "Lưu bản nháp" });
  await save.click();
  await page.getByText("Đã lưu bản nháp.").waitFor();
  assert.deepEqual(storedFiles, [], "Lưu nháp thiếu giấy tờ bắt buộc vẫn được phép");
  await page.getByText("Giấy tờ không bắt buộc", { exact: true }).waitFor();
  await page.getByLabel("Thêm file Giấy tờ không bắt buộc").setInputFiles(fixture("optional.jpg"));
  await page.getByText("optional.jpg").waitFor();
  await page.getByRole("button", { name: "Bỏ liên kết" }).click();
  assert.equal(await page.getByText("optional.jpg").count(), 0);

  const addRequired = page.getByLabel("Thêm file Giấy tờ bắt buộc");
  const uploadsBeforeInvalidFiles = uploadCount;
  await addRequired.setInputFiles(fixture("wrong.exe"));
  await page.getByText("Định dạng file không được phép.").waitFor();
  assert.equal(uploadCount, uploadsBeforeInvalidFiles);
  await addRequired.setInputFiles(fixture("large.png", 10001));
  await page.getByText("File vượt dung lượng cho phép.").waitFor();
  assert.equal(uploadCount, uploadsBeforeInvalidFiles);
  await addRequired.setInputFiles(fixture("first.png"));
  await page.getByText("first.png").waitFor();
  let unsavedDialogMessage = "";
  page.once("dialog", async dialog => {
    unsavedDialogMessage = dialog.message();
    await dialog.dismiss();
  });
  await page.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
  assert.match(unsavedDialogMessage, /Bạn có thay đổi chưa lưu/);
  assert.equal(new URL(page.url()).pathname, "/applications/" + appId);
  assert.equal(await page.getByText("first.png").count(), 1, "Hủy rời trang giữ file chưa lưu");
  await addRequired.setInputFiles(fixture("second.png"));
  await page.getByText("second.png").waitFor();
  assert.equal(await addRequired.isDisabled(), true, "Không được vượt maxFiles");
  failUpload = true;
  await page.getByLabel("Thay thế first.png").setInputFiles(fixture("failed.png"));
  await page.getByText("Không tải được file lên storage.").waitFor();
  assert.equal(await page.getByText("first.png").count(), 1, "Upload lỗi không làm mất file đã chọn");
  failUpload = false;
  await page.getByLabel("Thay thế first.png").setInputFiles(fixture("replacement.png"));
  await page.getByText("replacement.png").waitFor();
  assert.equal(await page.getByText("first.png").count(), 0);
  let downloadDialogs = 0;
  const onDownloadDialog = dialog => { downloadDialogs++; void dialog.dismiss(); };
  page.on("dialog", onDownloadDialog);
  const download = page.waitForEvent("download");
  await page.getByRole("button", { name: "Tải xuống" }).first().click();
  assert.equal((await download).suggestedFilename(), "replacement.png");
  page.off("dialog", onDownloadDialog);
  assert.equal(downloadDialogs, 0, "Tải file khi hồ sơ chưa lưu không hiện cảnh báo rời trang");
  await page.getByRole("button", { name: "Bỏ liên kết" }).first().click();
  await page.getByText("Có thay đổi chưa lưu").waitFor();
  await save.click();
  await page.getByText("Đã lưu bản nháp.").waitFor();
  assert.equal(storedFiles.length, 1);
  await page.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
  await page.locator(`a[href="/applications/${appId}"]`).click();
  await page.getByText("second.png").waitFor();

  forceConflict = true;
  await page.getByLabel("Thêm file Giấy tờ bắt buộc").setInputFiles(fixture("unsaved.png"));
  await page.getByText("unsaved.png").waitFor();
  await save.click();
  await page.getByRole("button", { name: "Tải lại hồ sơ" }).waitFor();
  assert.equal(await page.getByText("unsaved.png").count(), 1, "412 không được bỏ dữ liệu đang chọn");
  let conflictDialogMessage = "";
  page.once("dialog", async dialog => {
    conflictDialogMessage = dialog.message();
    await dialog.dismiss();
  });
  await page.getByRole("link", { name: /Hồ sơ của tôi/ }).first().click();
  assert.match(conflictDialogMessage, /Bạn có thay đổi chưa lưu/);
  assert.equal(new URL(page.url()).pathname, "/applications/" + appId);
  assert.equal(await page.getByText("unsaved.png").count(), 1);
  console.log("PASS draft attachments UI: upload, save, reopen, replace, unlink, download, limits, 412 and dirty guard");
} finally {
  await browser.close();
}
