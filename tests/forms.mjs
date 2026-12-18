import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";
import { execFileSync } from "node:child_process";

const env = parseEnv(readFileSync(".env", "utf8"));
const base = "http://127.0.0.1:" + env.OFFICER_API_PORT + "/api/v1";
const passwords = JSON.parse(readFileSync(".local/demo.json", "utf8"));
async function login(login) {
  const response = await fetch(base + "/auth/login", {
    method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ login, password: passwords[login] }),
  });
  assert.equal(response.status, 200);
  return (await response.json()).accessToken;
}

const manager = await login("canbo01");
const officer = await login("canbo02");
async function request(path, expected, method = "GET", body, match, token = manager) {
  const headers = { Authorization: "Bearer " + token, "Content-Type": "application/json" };
  if (match) headers["If-Match"] = match;
  const response = await fetch(base + path, { method, headers,
    body: typeof body === "string" ? body : JSON.stringify(body) });
  const result = await response.json();
  console.log(method, path, response.status, result.code || result.state || "");
  assert.equal(response.status, expected, result.message);
  if (result.state) assert.equal(response.headers.get("etag"), '"' + result.version + '"');
  return result;
}

console.log(new Date().toISOString());
const list = "/procedures/P02/schemas";
const procedures = await request("/procedures", 200);
assert.deepEqual(procedures.items.map(p => p.code), ["P01", "P02", "P03", "P04", "P05"]);
const types = (await request("/document-types", 200)).items;
const draft = await request(list, 201, "POST", {});
assert.equal(draft.state, "DRAFT");
const path = "/schemas/" + draft.id;
for (const url of ["/procedures", "/document-types", list, path])
  await request(url, 403, "GET", undefined, null, officer);
await request(list, 403, "POST", {}, null, officer);
await request(path, 403, "PUT", {}, '"0"', officer);
const field = { type: "textfield", key: "demoName", input: true, label: "Tên thử nghiệm", validate: { required: true } };
const doc = { typeId: types[0].id, label: "Giấy tờ giả", mode: "CONDITIONAL",
  conditionJson: { op: "AND", rules: [{ key: field.key, op: "EQ", value: "A" }] },
  minFiles: 1, maxFiles: 2, maxFileSize: 500000, allowedFormats: ["application/pdf"], sourceRef: "TEST" };
const body = { schemaJson: { display: "form", components: [field,
  { type: "datagrid", key: "rows", label: "Bảng mẫu", components: [
    { type: "number", key: "demoNumber", label: "Số", validate: { min: 0 } }] },
  { type: "select", key: "pick", label: "Chọn", dataSrc: "values",
    data: { values: [{ value: "a", label: "A" }] } }] }, documents: [doc], sourceRef: "TEST" };
await request(path, 428, "PUT", body);
await request(path, 400, "PUT", "{", '"0"');
const saved = await request(path, 200, "PUT", body, '"0"');
assert.equal(saved.version, 1);
await request(path, 412, "PUT", body, '"0"');
for (const components of [[field, field], [{...field, type: "button"}], [{...field, key: "constructor"}],
  [{...field, validate: { custom: "true" }}], [{...field, label: "<b>test</b>"}],
  [{...field, type: "select", dataSrc: "url"}], [{...field, validate: {minLength: 8, maxLength: 2}}]])
  await request(path, 422, "PUT", { ...body, schemaJson: { components } }, '"1"');
for (const documents of [[doc, doc], [{...doc, maxFiles: 0}], [{...doc, conditionJson: null}],
  [{...doc, allowedFormats: ["pdf"]}], [{...doc, conditionJson: { op: "EQ", key: "unknown", value: "A" }}]])
  await request(path, 422, "PUT", { ...body, documents }, '"1"');
assert.deepEqual(await request(path, 200), saved);
assert.deepEqual(saved.schemaJson, body.schemaJson);
assert.deepEqual(saved.documents, body.documents);
const clone = await request(list, 201, "POST", { cloneFromId: draft.id });
assert.deepEqual(clone.documents, saved.documents);
await request("/procedures/P03/schemas", 422, "POST", { cloneFromId: draft.id });
const versions = await request(list + "?limit=1", 200);
assert.equal(versions.items[0].id, clone.id);
assert.equal((await request(list + "?cursor=" + versions.nextCursor, 200)).items[0].id, draft.id);
const sql = `SELECT s.state, s.version, s.schema_json->'components'->0->>'key', count(distinct d.id)
  FROM form_schemas s JOIN procedure_documents d ON s.id=d.schema_id
  WHERE s.id IN ('${draft.id}','${clone.id}') GROUP BY s.id ORDER BY s.version`;
const rows = execFileSync("docker", ["compose","exec","-T","postgres","psql","-U","dkdn","-At","-c",sql],
  { encoding: "utf8" }).trim();
assert.match(rows, /DRAFT\|0\|demoName\|1\s+DRAFT\|1\|demoName\|1/);
console.log("PostgreSQL:", rows);

const clonePath = "/schemas/" + clone.id;
const edits = ["Thử nghiệm A", "Thử nghiệm B"].map(label => ({
  ...body, documents: [{ ...doc, label, mode: "OPTIONAL", minFiles: 0, conditionJson: null }],
}));
const writes = await Promise.all(edits.map(edit => fetch(base + clonePath, {
  method: "PUT", headers: { Authorization: "Bearer " + manager, "Content-Type": "application/json", "If-Match": '"0"' },
  body: JSON.stringify(edit),
})));
assert.deepEqual(writes.map(response => response.status).sort(), [200, 412]);
const current = await request(clonePath, 200);
assert.equal(current.version, 1);
assert.deepEqual(current.documents, edits[writes.findIndex(r => r.ok)].documents);
assert.deepEqual(await request(path, 200), saved);
console.log("Concurrent writes: 200 + 412, optional rule persisted, original unchanged");
