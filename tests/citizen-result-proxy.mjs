import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";

const origin = process.env.CITIZEN_WEB_URL ||
  "http://127.0.0.1:" + parseEnv(readFileSync(".env", "utf8")).CITIZEN_WEB_PORT;
const demo = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const call = (path, options = {}) => fetch(origin + "/api/v1" + path,
  { ...options, signal: AbortSignal.timeout(15000) });

const login = await call("/auth/login", { method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify({ login: "dan01", password: demo.dan01 }) });
assert.equal(login.status, 200);
const token = (await login.json()).accessToken;
const path = `/applications/${randomUUID()}/result`;
const anonymous = await call(path);
assert.equal(anonymous.status, 401, "GET result hợp lệ phải đến Security của BE");
const missing = await call(path, { headers: { Authorization: `Bearer ${token}` } });
assert.equal(missing.status, 404, "GET result UUID hợp lệ phải đến BE");
assert.equal((await missing.json()).code, "NOT_FOUND");
for (const [method, invalid] of [
  ["GET", "/applications/not-a-uuid/result"],
  ["POST", path], ["PUT", path], ["GET", path + "/extra"],
]) {
  const response = await call(invalid, { method, headers: { Authorization: `Bearer ${token}` } });
  assert.equal(response.status, 404, `${method} ${invalid} phải bị proxy chặn`);
}
console.log("Citizen result proxy: GET UUID hợp lệ, Authorization, method/path whitelist PASS");
