import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";

const projectName = process.argv[2];
assert.match(projectName ?? "", /^[a-zA-Z0-9][a-zA-Z0-9_-]{0,62}$/, "Pass the intended Compose project name as the first argument.");
const env = parseEnv(readFileSync(".env", "utf8"));
const demo = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const citizen = "http://127.0.0.1:" + env.CITIZEN_API_PORT + "/api/v1";
const officer = "http://127.0.0.1:" + env.OFFICER_API_PORT + "/api/v1";

async function check(name, url, status, options = {}) {
  const response = await fetch(url, { ...options, signal: AbortSignal.timeout(15000) });
  assert.equal(response.status, status, name + " HTTP " + response.status);
  const data = status === 204 ? null : await response.json();
  if (status === 401) assert.deepEqual(data, { code: "UNAUTHORIZED" });
  if (status === 403) assert.deepEqual(data, { code: "FORBIDDEN" });
  console.log(name, response.status);
  return data;
}

function login(base, user, status = 200, password = demo[user]) {
  return check("Login " + user, base + "/auth/login", status, {
    method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ login: user, password }),
  });
}

function bearer(token) {
  return { headers: { Authorization: "Bearer " + token } };
}

function sql(query) {
  return execFileSync("docker", ["compose", "-p", projectName, "exec", "-T", "postgres",
    "psql", "-X", "-U", "dkdn", "-At", "-v", "ON_ERROR_STOP=1", "-c", query],
  { encoding: "utf8" }).trim();
}

console.log(new Date().toISOString());
for (const [base, user] of [[citizen, "dan01"], [officer, "canbo02"]]) {
  await check("Anonymous " + base, base + "/me", 401);
  await check("Default protection", base + "/applications", 401);
  await login(base, "account-does-not-exist", 401, randomUUID());
  await login(base, user, 401, randomUUID());
  const { accessToken, expiresIn } = await login(base, user);
  assert.equal(expiresIn, 900);
  const profile = await check("Own profile", base + "/me", 200, bearer(accessToken));
  assert.equal(profile.login, user);
  assert.deepEqual(profile.roles, [base === citizen ? "CITIZEN" : "OFFICER"]);
  assert(!/password|hash|token/i.test(JSON.stringify(profile)));
  const other = base === citizen ? officer : citizen;
  await check("Cross-portal token", other + "/me", 401, bearer(accessToken));
  await login(other, user, 401);
  const parts = accessToken.split(".");
  parts[2] = (parts[2][0] === "A" ? "B" : "A") + parts[2].slice(1);
  await check("Invalid signature", base + "/me", 401, bearer(parts.join(".")));
}

const permission = officer + "/me/permissions/form-manager";
const manager = bearer((await login(officer, "canbo01")).accessToken);
await check("Manager permission", permission, 204, manager);
await check("Officer without FORM_MANAGER", permission, 403, bearer((await login(officer, "canbo02")).accessToken));

const second = bearer((await login(citizen, "dan02")).accessToken);
const who = "login='dan02' AND email='dan02@example.invalid'";
assert.equal(sql("SELECT active FROM users WHERE " + who), "t");
try {
  sql("UPDATE users SET active=false WHERE " + who);
  await login(citizen, "dan02", 401);
  await check("Account locked after issuing token", citizen + "/me", 401, second);
} finally {
  sql("UPDATE users SET active=true WHERE " + who);
}
await check("Restored demo account", citizen + "/me", 200, second);
