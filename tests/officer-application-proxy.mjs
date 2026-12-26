import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";

if (process.env.OFFICER_PROXY_TEST !== "1")
  throw Error("Chỉ chạy khi đã chuẩn bị môi trường test: OFFICER_PROXY_TEST=1.");

const env = parseEnv(readFileSync(".env", "utf8"));
const demo = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const origin = process.env.OFFICER_WEB_URL || "http://127.0.0.1:" + env.OFFICER_WEB_PORT;
const api = (path, options = {}) => fetch(origin + "/api/v1" + path, {
  ...options, signal: options.signal || AbortSignal.timeout(15000),
});
const login = await api("/auth/login", { method: "POST", headers: { "Content-Type": "application/json" },
  body: JSON.stringify({ login: "canbo01", password: demo.canbo01 }) });
assert.equal(login.status, 200);
const { accessToken } = await login.json();
const headers = { Authorization: "Bearer " + accessToken };

const unauthorized = await api("/applications?queue=waiting");
assert.equal(unauthorized.status, 401, "GET hợp lệ phải được forward tới Security của BE");
const list = await api("/applications?queue=waiting&limit=20", { headers });
assert.equal(list.status, 200);
const waiting = await list.json();
assert.ok(Array.isArray(waiting.items));
const mine = await api("/applications?queue=mine&limit=20", { headers });
assert.equal(mine.status, 200);
const assigned = await mine.json();
assert.ok(Array.isArray(assigned.items));
const id = (assigned.items[0] || waiting.items[0])?.id;
if (id) {
  const detail = await api("/applications/" + id, { headers });
  assert.equal(detail.status, 200);
  assert.match(detail.headers.get("etag") || "", /^"\d+"$/, "Proxy phải giữ ETag");
  const body = await detail.json();
  assert.equal(body.application.id, id);
  if (body.submission && body.files.length) {
    const file = body.files[0];
    const content = await api(`/applications/${id}/submissions/${body.submission.round}/files/${file.fileId}/content`,
      { headers, signal: AbortSignal.timeout(90000) });
    assert.equal(content.status, 200);
    assert.equal(content.headers.get("content-type"), file.mediaType);
    assert.ok(content.headers.get("content-disposition")?.includes("attachment"));
    assert.equal((await content.arrayBuffer()).byteLength, file.sizeBytes);
    console.log("Proxy download: normal, Authorization và header PASS");
  } else console.log("Proxy download: chưa chạy vì database test chưa có hồ sơ được giao kèm file.");
} else console.log("Proxy detail: chưa chạy vì database test chưa có hồ sơ đã nộp.");

const missing = await api("/applications/" + randomUUID(), { headers });
assert.equal(missing.status, 404);
assert.equal((await missing.json()).code, "NOT_FOUND", "UUID hợp lệ phải tới BE");
const uuid = randomUUID();
for (const action of ["receive", "review", "supplement", "approve", "reject"]) {
  const path = `/applications/${uuid}/${action}`;
  assert.equal((await api(path, { method: "POST" })).status, 401,
    `POST ${action} hợp lệ phải tới Security của BE`);
  const noMatch = await api(path, { method: "POST", headers });
  assert.equal(noMatch.status, 428);
  assert.equal((await noMatch.json()).code, "IF_MATCH_REQUIRED");
  const matched = await api(path, { method: "POST",
    headers: { ...headers, "If-Match": '"0"' } });
  assert.equal(matched.status, 404, "If-Match phải được chuyển tiếp tới BE");
  assert.equal((await matched.json()).code, "NOT_FOUND");
}
for (const [method, path] of [
  ["GET", "/applications/not-a-uuid"],
  ["GET", `/applications/${uuid}/submissions/0/files/${uuid}/content`],
  ["GET", `/applications/${uuid}/submissions/x/files/${uuid}/content`],
  ["GET", `/applications/${uuid}/submissions/1/files/not-a-uuid/content`],
  ["POST", "/applications"], ["POST", `/applications/${uuid}`],
  ["POST", "/applications/not-a-uuid/receive"],
  ["POST", "/applications/not-a-uuid/review"],
  ["POST", "/applications/not-a-uuid/supplement"],
  ["POST", "/applications/not-a-uuid/approve"], ["POST", "/applications/not-a-uuid/reject"],
  ["GET", `/applications/${uuid}/receive`], ["GET", `/applications/${uuid}/review`],
  ["GET", `/applications/${uuid}/supplement`], ["PUT", `/applications/${uuid}/supplement`],
  ["GET", `/applications/${uuid}/approve`], ["PUT", `/applications/${uuid}/approve`],
  ["GET", `/applications/${uuid}/reject`], ["PUT", `/applications/${uuid}/reject`],
  ["PUT", `/applications/${uuid}/receive`],
  ["PUT", `/applications/${uuid}`], ["GET", "/internal"],
]) {
  const blocked = await api(path, { method, headers });
  assert.equal(blocked.status, 404, `${method} ${path} phải bị whitelist chặn`);
  assert.equal(await blocked.text(), "", "Proxy chặn trước BE");
}
console.log("Proxy whitelist: normal/error PASS");
