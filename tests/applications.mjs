import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { closeSync, mkdtempSync, openSync, readFileSync, rmdirSync, unlinkSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import bcrypt from "bcryptjs";

const secret = () => randomBytes(32).toString("hex");
const project = "dkdn-draft-" + secret().slice(0, 12);
const password = secret();
const env = {
  ...process.env, POSTGRES_PORT: "0", CITIZEN_API_PORT: "0", OFFICER_API_PORT: "0",
  POSTGRES_PASSWORD: secret(), CITIZEN_PASSWORD: secret(), OFFICER_PASSWORD: secret(),
  CITIZEN_JWT_SECRET: secret(), OFFICER_JWT_SECRET: secret(), S3_ACCESS_KEY: "test",
  S3_SECRET_KEY: secret(),
};

function compose(args) {
  const dir = mkdtempSync(join(tmpdir(), "dkdn-draft-test-"));
  const output = join(dir, "out"), errors = join(dir, "err");
  const out = openSync(output, "w"), err = openSync(errors, "w");
  let result;
  try {
    result = spawnSync("docker", ["compose", "-p", project, ...args], {
      env, stdio: ["ignore", out, err], timeout: 180000,
    });
  } finally {
    closeSync(out); closeSync(err);
  }
  try {
    const stdout = readFileSync(output, "utf8").trim();
    const stderr = readFileSync(errors, "utf8").trim();
    if (result.error || result.status !== 0)
      throw Error(`docker compose ${args[0]} failed: ${result.error?.message || stderr}`);
    return stdout;
  } finally {
    unlinkSync(output); unlinkSync(errors); rmdirSync(dir);
  }
}
const sql = text => compose(["exec", "-T", "postgres", "psql", "-XAtq", "-U", "dkdn",
  "-v", "ON_ERROR_STOP=1", "-c", text]);

async function request(base, method, path, token, body, match) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 15000);

  try {
    const response = await fetch(base + path, {
      method,
      headers: {
        ...(token ? { Authorization: "Bearer " + token } : {}),
        ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
        ...(match !== undefined ? { "If-Match": match } : {}),
      },
      ...(body !== undefined
        ? { body: typeof body === "string" ? body : JSON.stringify(body) }
        : {}),
      signal: controller.signal,
    });

    const text = await response.text();
    let data;
    try {
      data = text ? JSON.parse(text) : null;
    } catch {
      data = null;
    }

    return {
      status: response.status,
      data,
      etag: response.headers.get("etag"),
      location: response.headers.get("location"),
    };
  } finally {
    clearTimeout(timer);
  }
}

async function ready(base) {
  for (let i = 0; i < 90; i++) {
    try { if ((await request(base, "GET", "/actuator/health")).status === 200) return; }
    catch { /* service still starting */ }
    await delay(1000);
  }
  throw Error("API did not become ready");
}

async function run() {
  const citizen = "http://" + compose(["port", "citizen-api", "8080"]);
  const officer = "http://" + compose(["port", "officer-api", "8080"]);
  await Promise.all([ready(citizen), ready(officer)]);

  const hash = bcrypt.hashSync(password, 12);
  sql(`INSERT INTO users(login,full_name,password_hash)
       SELECT login,login,'${hash}' FROM unnest(ARRAY['draft_a','draft_b','draft_manager']) login;
       INSERT INTO user_roles(user_id,role_id)
       SELECT u.id,r.id FROM users u CROSS JOIN roles r
       WHERE (u.login IN ('draft_a','draft_b') AND r.code='CITIZEN')
          OR (u.login='draft_manager' AND r.code IN ('OFFICER','FORM_MANAGER'));`);
  async function login(base, name) {
    const response = await request(base, "POST", "/api/v1/auth/login", null, { login: name, password });
    assert.equal(response.status, 200, "login " + name);
    return response.data.accessToken;
  }
  const a = await login(citizen, "draft_a"), b = await login(citizen, "draft_b");
  const manager = await login(officer, "draft_manager");
  async function call(base, method, path, token, body, match, expected) {
    const result = await request(base, method, "/api/v1" + path, token, body, match);
    console.log(method, path, result.status, result.data?.code || result.data?.status || result.data?.state || "");
    assert.equal(result.status, expected, JSON.stringify(result.data));
    return result;
  }
  const c = (method, path, token, body, match, expected) =>
    call(citizen, method, path, token, body, match, expected);
  const o = (method, path, body, match, expected) =>
    call(officer, method, path, manager, body, match, expected);

  const components = [
    {
      type: "textfield", key: "enterpriseName", label: "Tên doanh nghiệp",
      validate: { required: true, minLength: 3, maxLength: 100 }
    },
    { type: "number", key: "capital", label: "Vốn", validate: { min: 0 } },
    {
      type: "datagrid", key: "members", label: "Thành viên",
      validate: { minLength: 1, maxLength: 2 }, components: [
        { type: "textfield", key: "memberName", label: "Tên thành viên", validate: { required: true } },
      ]
    },
  ];
  const schemaJson = { display: "form", components };
  const typeId = sql("SELECT id FROM document_types ORDER BY code LIMIT 1");
  const documentV1 = {
    typeId, label: "Giấy tờ phiên bản 1", mode: "REQUIRED", conditionJson: null,
    minFiles: 1, maxFiles: 2, maxFileSize: 4096,
    allowedFormats: ["application/pdf"], sourceRef: "TEST"
  };
  const draft = (await o("POST", "/procedures/P01/schemas", {}, undefined, 201)).data;
  const savedSchema = (await o("PUT", "/schemas/" + draft.id,
    { schemaJson, documents: [documentV1], sourceRef: "TEST" }, '"0"', 200)).data;
  const v1 = (await o("POST", "/schemas/" + draft.id + "/publish",
    { expectedPublishedId: null }, '"' + savedSchema.version + '"', 200)).data;
  assert.equal(v1.revisionNo, 1);

  await c("POST", "/applications", null, { procedureCode: "P01", schemaId: v1.id }, undefined, 401);
  await c("POST", "/applications", a, { procedureCode: "UNKNOWN", schemaId: v1.id }, undefined, 404);
  await c("POST", "/applications", a, { procedureCode: "P02", schemaId: v1.id }, undefined, 409);
  await c("POST", "/applications", a, { procedureCode: "P01", schemaId: "invalid" }, undefined, 400);
  await c("POST", "/applications", a,
    { procedureCode: "P01", schemaId: "00000000-0000-0000-0000-000000000001" }, undefined, 409);
  const created = await c("POST", "/applications", a,
    { procedureCode: "P01", schemaId: v1.id }, undefined, 201);
  const id = created.data.id, path = "/applications/" + id;
  assert.equal(created.etag, '"0"');
  assert.equal(created.location, "/api/v1/applications/" + id);
  assert.equal(created.data.revisionNo, 1);
  assert.deepEqual(created.data.data, {});
  assert.equal(created.data.documents.length, 1);
  assert.equal(created.data.documents[0].label, documentV1.label);
  const pinnedDocumentId = created.data.documents[0].id;
  assert.equal(sql(`SELECT count(*) FROM application_status_history WHERE app_id='${id}' AND action='CREATE'`), "1");
  assert.equal(sql("SELECT count(*) FROM application_submissions"), "0");

  const empty = await c("PUT", path + "/draft", a, { data: {}, files: [] }, '"0"', 200);
  assert.equal(empty.data.version, 1);
  assert.equal(empty.data.enterpriseName, null);
  for (const data of [{ capital: "10" }, { unknown: true }, { members: [{}, {}, {}] },
  { members: [{ memberName: 3 }] }])
    await c("PUT", path + "/draft", a, { data, files: [] }, '"1"', 422);
  await c("PUT", path + "/draft", a,
    { data: {}, files: [{ documentId: v1.id, fileId: v1.id }] }, '"1"', 422);
  await c("PUT", path + "/draft", a, { data: {}, files: [] }, undefined, 428);
  await c("PUT", path + "/draft", a, { data: {}, files: [] }, '"x"', 400);
  await c("PUT", path + "/draft", a, "{", '"1"', 400);
  await c("PUT", path + "/draft", a, { data: {}, files: [] }, '"0"', 412);
  const data = { enterpriseName: "  Công ty thử nghiệm  ", capital: 10 };
  const updated = await c("PUT", path + "/draft", a, { data, files: [] }, '"1"', 200);
  assert.equal(updated.data.version, 2);
  assert.equal(updated.data.enterpriseName, "Công ty thử nghiệm");
  assert.deepEqual((await c("GET", path, a, undefined, undefined, 200)).data.data, data);

  assert.deepEqual((await c("GET", "/applications", b, undefined, undefined, 200)).data.items, []);
  await c("GET", path, b, undefined, undefined, 404);
  await c("PUT", path + "/draft", b, { data: {}, files: [] }, '"2"', 404);
  await c("PUT", path + "/draft", b, { data: {}, files: [null] }, '"2"', 404);
  const second = (await c("POST", "/applications", a,
    { procedureCode: "P01", schemaId: v1.id }, undefined, 201)).data;
  const page = (await c("GET", "/applications?status=DRAFT&limit=1", a, undefined, undefined, 200)).data;
  assert.equal(page.items.length, 1);
  assert.ok(page.nextCursor);
  const next = (await c("GET", "/applications?status=DRAFT&limit=1&cursor=" + page.nextCursor,
    a, undefined, undefined, 200)).data;
  assert.equal(next.items.length, 1);
  assert.notEqual(page.items[0].id, next.items[0].id);
  await c("GET", "/applications?status=INVALID", a, undefined, undefined, 400);
  await c("GET", "/applications?cursor=INVALID", a, undefined, undefined, 400);
  const invalidTimeCursor = Buffer.from(
    "invalid-time|" + id
  ).toString("base64url");

  const invalidCursor = await c(
    "GET", "/applications?cursor=" + invalidTimeCursor,
    a, undefined, undefined, 400
  );

  assert.equal(invalidCursor.data.code, "INVALID_CURSOR");
  console.log("Invalid cursor timestamp rejected");

  const competing = await Promise.all(["Bản A", "Bản B"].map(enterpriseName =>
    request(citizen, "PUT", "/api/v1" + path + "/draft", a,
      { data: { enterpriseName }, files: [] }, '"2"')));
  assert.deepEqual(competing.map(r => r.status).sort(), [200, 412]);
  const winner = competing.find(r => r.status === 200).data;
  const afterRace = (await c("GET", path, a, undefined, undefined, 200)).data;
  assert.equal(afterRace.version, 3);
  assert.deepEqual(afterRace.data, winner.data);
  console.log("Concurrent saves: one 200, one 412; persisted winner only");

  const before = sql("SELECT count(*) FROM applications");
  const historyBefore = sql("SELECT count(*) FROM application_status_history");
  sql(`CREATE FUNCTION fail_create_history() RETURNS trigger LANGUAGE plpgsql AS $$
       BEGIN IF NEW.action='CREATE' THEN RAISE EXCEPTION 'forced history failure'; END IF;
       RETURN NEW; END $$;
       CREATE TRIGGER fail_create_history BEFORE INSERT ON application_status_history
       FOR EACH ROW EXECUTE FUNCTION fail_create_history();`);
  try {
    await c("POST", "/applications", a, { procedureCode: "P01", schemaId: v1.id }, undefined, 500);
    assert.equal(sql("SELECT count(*) FROM applications"), before);
    assert.equal(sql("SELECT count(*) FROM application_status_history"), historyBefore);
  } finally {
    sql("DROP TRIGGER fail_create_history ON application_status_history; DROP FUNCTION fail_create_history();");
  }
  console.log("CREATE history failure rolled back application insert");

  const clone = (await o("POST", "/procedures/P01/schemas", { cloneFromId: v1.id }, undefined, 201)).data;
  const legacySchema = {
    ...schemaJson,
    components: components.map(field =>
      field.key === "enterpriseName"
        ? { ...field, key: "tenDoanhNghiep" }
        : field
    )
  };

  const savedClone = (await o(
    "PUT", "/schemas/" + clone.id,
    {
      schemaJson: legacySchema,
      documents: [{ ...documentV1, label: "Giấy tờ phiên bản 2", maxFiles: 3 }],
      sourceRef: "TEST"
    },
    '"' + clone.version + '"', 200
  )).data;
  const race = await Promise.all([
    request(citizen, "POST", "/api/v1/applications", a,
      { procedureCode: "P01", schemaId: v1.id }),
    request(officer, "POST", "/api/v1/schemas/" + clone.id + "/publish", manager,
      { expectedPublishedId: v1.id }, '"' + savedClone.version + '"'),
  ]);
  assert.equal(race[1].status, 200, JSON.stringify(race[1].data));
  assert.ok([201, 409].includes(race[0].status));
  if (race[0].status === 201) assert.equal(race[0].data.schemaId, v1.id);
  const pinnedDetail = (await c("GET", path, a, undefined, undefined, 200)).data;
  assert.equal(pinnedDetail.schemaId, v1.id);
  assert.equal(pinnedDetail.documents.length, 1);
  assert.equal(pinnedDetail.documents[0].id, pinnedDocumentId);
  assert.equal(pinnedDetail.documents[0].label, documentV1.label);
  assert.equal(pinnedDetail.documents[0].maxFiles, documentV1.maxFiles);
  assert.deepEqual(pinnedDetail.documents[0].allowedFormats, documentV1.allowedFormats);
  await c("POST", "/applications", a, { procedureCode: "P01", schemaId: v1.id }, undefined, 409);
  const newest = (await c("POST", "/applications", a,
    { procedureCode: "P01", schemaId: clone.id }, undefined, 201)).data;
  assert.equal(newest.revisionNo, 2);
  assert.equal(newest.documents[0].label, "Giấy tờ phiên bản 2");
  assert.equal(newest.documents[0].maxFiles, 3);
  assert.notEqual(newest.documents[0].id, pinnedDocumentId);
  const legacyPath = "/applications/" + newest.id;

  const legacySaved = await c(
    "PUT", legacyPath + "/draft", a,
    {
      data: { tenDoanhNghiep: "  Công ty ABC  " },
      files: []
    },
    '"0"', 200
  );

  assert.equal(legacySaved.data.enterpriseName, "Công ty ABC");

  assert.equal(
    sql(`SELECT enterprise_name FROM applications WHERE id='${newest.id}'`),
    "Công ty ABC"
  );

  console.log("PASS tenDoanhNghiep mapped to enterprise_name");

  const cleared = await c(
    "PUT", legacyPath + "/draft", a,
    { data: {}, files: [] },
    '"1"', 200
  );

  assert.equal(cleared.data.enterpriseName, null);

  assert.equal(
    sql(`SELECT enterprise_name IS NULL FROM applications WHERE id='${newest.id}'`),
    "t"
  );

  console.log("PASS enterprise_name cleared to NULL");
  const pinned = await c("PUT", "/applications/" + second.id + "/draft", a,
    { data: { enterpriseName: "Tên của bản cũ" }, files: [] }, '"0"', 200);
  assert.equal(pinned.data.schemaId, v1.id);
  assert.equal(pinned.data.revisionNo, 1);
  console.log("Create/publish race preserved pinned schema; new drafts use revision 2");

  sql(`UPDATE applications SET status='SUBMITTED',draft_data=NULL WHERE id='${id}'`);
  await c("PUT", path + "/draft", a, { data: {}, files: [] }, '"3"', 409);
  assert.equal(sql("SELECT count(*) FROM application_submissions"), "0");
  assert.equal(sql(`SELECT count(*) FROM application_status_history WHERE app_id='${id}'`), "1");
  console.log("No submission created by create/save; no history row added by save");
}

console.log(new Date().toISOString(), project);
try {
  console.log("Starting isolated Compose services");
  compose(["up", "-d", "citizen-api", "officer-api"]);
  console.log("Compose services started");
  await run();
  console.log("PASS Task 5.1 isolated integration");
} catch (error) {
  console.error(error.stack || error);
  process.exitCode = 1;
} finally {
  try { compose(["down", "-v"]); }
  catch (error) { console.error("Could not clean isolated project:", error.message); process.exitCode = 1; }
}
