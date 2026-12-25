import assert from "node:assert/strict";
import { createHash, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";

if (process.env.CITIZEN_FILE_PROXY_TEST !== "1" || process.env.TEST_DATABASE !== "1")
  throw Error("Chỉ chạy trên database test: đặt CITIZEN_FILE_PROXY_TEST=1 và TEST_DATABASE=1.");

const env = parseEnv(readFileSync(".env", "utf8"));
const demo = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const origin = "http://127.0.0.1:" + env.CITIZEN_WEB_PORT;
const hash = bytes => createHash("sha256").update(bytes).digest("hex");

function samplePdf() {
  const content = "0 0 m 72 72 l S\n";
  const objects = [
    "<< /Type /Catalog /Pages 2 0 R >>",
    "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 72 72] /Contents 4 0 R >>",
    `<< /Length ${Buffer.byteLength(content)} >>\nstream\n${content}endstream`,
  ];
  let pdf = "%PDF-1.4\n";
  const offsets = [];
  for (const [index, object] of objects.entries()) {
    offsets.push(Buffer.byteLength(pdf));
    pdf += `${index + 1} 0 obj\n${object}\nendobj\n`;
  }
  const xref = Buffer.byteLength(pdf);
  pdf += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  for (const offset of offsets) pdf += `${String(offset).padStart(10, "0")} 00000 n \n`;
  pdf += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return Buffer.from(pdf, "ascii");
}

async function json(path, token, method = "GET", body) {
  const response = await fetch(origin + path, {
    method,
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body ? { "Content-Type": "application/json" } : {}) },
    ...(body ? { body: JSON.stringify(body) } : {}),
    signal: AbortSignal.timeout(15000),
  });
  return { status: response.status, body: await response.json().catch(() => ({})) };
}

const login = await json("/api/v1/auth/login", null, "POST", { login: "dan01", password: demo.dan01 });
assert.equal(login.status, 200);
const token = login.body.accessToken;
const catalog = await json("/api/v1/procedures", token);
assert.equal(catalog.status, 200);
let selected;
for (const procedure of catalog.body.items) {
  const detail = await json(`/api/v1/procedures/${encodeURIComponent(procedure.code)}`, token);
  if (detail.status === 200 && detail.body.schemaId) {
    const document = detail.body.documents.find(item => item.allowedFormats.includes("application/pdf"));
    if (document) { selected = { code: procedure.code, schemaId: detail.body.schemaId, document }; break; }
  }
}
assert.ok(selected, "Database test cần một thủ tục đã phát hành có giấy tờ PDF.");

const created = await json("/api/v1/applications", token, "POST",
  { procedureCode: selected.code, schemaId: selected.schemaId });
assert.equal(created.status, 201, JSON.stringify(created.body));
const appPath = `/api/v1/applications/${created.body.id}`;
assert.equal((await json(appPath, token)).status, 200, "GET chi tiết với UUID hợp lệ phải được forward.");
assert.equal((await json(appPath + "/draft", token, "PUT", { data: {}, files: [] })).status, 428,
  "PUT draft với UUID hợp lệ phải đến BE và yêu cầu If-Match.");
assert.equal((await json(appPath + "/submit", token, "POST")).status, 428,
  "POST submit với UUID hợp lệ phải đến BE và yêu cầu If-Match.");
assert.equal((await json(appPath + "/history", token, "GET")).status, 200,
  "GET history với UUID hợp lệ phải đến BE.");
assert.equal((await json(appPath + "/resubmit", token, "POST")).status, 428,
  "POST resubmit với UUID hợp lệ phải đến BE và yêu cầu If-Match.");
for (const [method, path] of [
  ["GET", "/api/v1/applications/not-a-uuid"],
  ["PUT", "/api/v1/applications/not-a-uuid/draft"],
  ["POST", "/api/v1/applications/not-a-uuid/files"],
  ["POST", "/api/v1/applications/not-a-uuid/submit"],
  ["GET", "/api/v1/applications/not-a-uuid/history"],
  ["POST", "/api/v1/applications/not-a-uuid/resubmit"],
  ["GET", appPath + "/files/not-a-uuid/content"],
  ["GET", appPath + "/submit"],
  ["POST", appPath + "/history"],
  ["GET", appPath + "/resubmit"],
  ["POST", appPath],
  ["PUT", appPath + "/files"],
  ["GET", "/api/v1/internal"],
]) {
  const response = await fetch(origin + path, {
    method, headers: { Authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(15000),
  });
  assert.equal(response.status, 404, `${method} ${path} phải bị proxy chặn.`);
}
const filesPath = `/api/v1/applications/${created.body.id}/files`;
const pdf = samplePdf();
const body = new FormData();
body.set("documentId", selected.document.id);
body.set("file", new Blob([pdf], { type: "application/pdf" }), `proxy-${randomUUID()}.pdf`);

const anonymous = await fetch(origin + filesPath, { method: "POST", body, signal: AbortSignal.timeout(15000) });
assert.equal(anonymous.status, 401, "Proxy phải chuyển request upload không có Authorization tới security BE.");
const uploadedResponse = await fetch(origin + filesPath, {
  method: "POST", headers: { Authorization: `Bearer ${token}` }, body,
  signal: AbortSignal.timeout(90000),
});
const uploaded = await uploadedResponse.json().catch(() => ({}));
assert.equal(uploadedResponse.status, 201, JSON.stringify(uploaded));
assert.equal(uploaded.state, "READY");
assert.equal(uploaded.mediaType, "application/pdf");
assert.equal(uploaded.sizeBytes, pdf.length);
assert.equal(uploaded.sha256, hash(pdf));

const contentPath = `${filesPath}/${uploaded.fileId}/content`;
const anonymousDownload = await fetch(origin + contentPath);
assert.equal(anonymousDownload.status, 401);
const downloaded = await fetch(origin + contentPath, {
  headers: { Authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(90000),
});
assert.equal(downloaded.status, 200);
assert.equal(downloaded.headers.get("content-type"), "application/pdf");
const contentLength = downloaded.headers.get("content-length");
if (contentLength !== null) assert.equal(Number(contentLength), pdf.length);
assert.match(downloaded.headers.get("content-disposition") ?? "", /attachment/i);
const downloadedBytes = Buffer.from(await downloaded.arrayBuffer());
assert.equal(downloadedBytes.length, pdf.length);
assert.equal(hash(downloadedBytes), hash(pdf));
assert.equal((await fetch(origin + filesPath, { headers: { Authorization: `Bearer ${token}` } })).status,
  404, "GET /files vẫn phải nằm ngoài whitelist FE.");
console.log("PASS citizen-web proxy: multipart PDF, Authorization, binary download, headers và whitelist");
