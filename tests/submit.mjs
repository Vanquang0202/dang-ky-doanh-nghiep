import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { createHash, createHmac, randomBytes, randomUUID } from "node:crypto";
import { request as httpRequest } from "node:http";
import { closeSync, mkdtempSync, openSync, readFileSync, rmdirSync, unlinkSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import bcrypt from "bcryptjs";

const secret = () => randomBytes(32).toString("hex");
const project = "dkdn-submit-" + secret().slice(0, 12);
const password = secret();
const env = { ...process.env, POSTGRES_PORT: "0", S3_PORT: "0", CITIZEN_API_PORT: "0", OFFICER_API_PORT: "0",
  POSTGRES_PASSWORD: secret(), CITIZEN_PASSWORD: secret(), OFFICER_PASSWORD: secret(),
  CITIZEN_JWT_SECRET: secret(), OFFICER_JWT_SECRET: secret(), S3_ACCESS_KEY: "test", S3_SECRET_KEY: secret() };

function compose(args) {
  const dir = mkdtempSync(join(tmpdir(), "dkdn-submit-test-"));
  const output = join(dir, "out"), errors = join(dir, "err");
  const out = openSync(output, "w"), err = openSync(errors, "w");
  let result;
  try {
    result = spawnSync("docker", ["compose", "-p", project, ...args],
      { env, stdio: ["ignore", out, err], timeout: 180000 });
  } finally { closeSync(out); closeSync(err); }
  try {
    const stdout = readFileSync(output, "utf8").trim();
    const stderr = readFileSync(errors, "utf8").trim();
    if (result.error || result.status !== 0)
      throw Error(`docker compose ${args[0]} failed: ${result.error?.message || stderr}`);
    return stdout;
  } finally { unlinkSync(output); unlinkSync(errors); rmdirSync(dir); }
}

const sql = query => compose(["exec", "-T", "postgres", "psql", "-XAtq", "-U", "dkdn",
  "-v", "ON_ERROR_STOP=1", "-c", query]);
const sha = bytes => createHash("sha256").update(bytes).digest("hex");

function pdfFixture() {
  const content = "0 0 m 72 72 l S\n";
  const objects = ["<< /Type /Catalog /Pages 2 0 R >>",
    "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 72 72] /Contents 4 0 R >>",
    `<< /Length ${Buffer.byteLength(content)} >>\nstream\n${content}endstream`];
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

function send(url, method, headers = {}, payload, timeout = 20000) {
  return new Promise((resolve, reject) => {
    const call = httpRequest(url, { method, agent: false, timeout, headers }, response => {
      const chunks = [];
      response.on("data", chunk => chunks.push(chunk));
      response.on("error", error => reject(new Error(`${method} ${url}: response failed`, { cause: error })));
      response.on("aborted", () => reject(new Error(`${method} ${url}: response aborted`)));
      response.on("end", () => resolve({ status: response.statusCode,
        headers: response.headers, bytes: Buffer.concat(chunks) }));
    });
    call.on("timeout", () => call.destroy(new Error(`${method} ${url}: HTTP timeout`)));
    call.on("error", error => reject(new Error(`${method} ${url}: connection failed`, { cause: error })));
    call.end(payload);
  });
}

async function request(base, method, path, token, body, match) {
  const payload = body === undefined ? undefined : JSON.stringify(body);
  const result = await send(base + "/api/v1" + path, method, {
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
    ...(payload !== undefined ? { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(payload) } : {}),
    ...(match !== undefined ? { "If-Match": match } : {})
  }, payload);
  let data = {};
  try { data = JSON.parse(result.bytes.toString("utf8")); }
  catch { if (result.bytes.length) throw Error(`${method} ${path}: response không phải JSON (HTTP ${result.status})`); }
  return { status: result.status, data, etag: result.headers.etag };
}

async function ready(base) {
  console.log("Chờ API ready:", base);
  for (let i = 0; i < 90; i++) {
    try {
      const response = await send(base + "/actuator/health", "GET", {}, undefined, 5000);
      if (response.status === 200) { console.log("API ready:", base); return; }
      if (i === 0 || i % 10 === 9) console.log("API chưa ready:", base, "HTTP", response.status);
    } catch (error) {
      if (i === 0 || i % 10 === 9) console.log("API chưa ready:", base, error.cause?.message || error.message);
    }
    await delay(1000);
  }
  throw Error("API không sẵn sàng: " + base);
}

async function run() {
  const citizen = "http://" + compose(["port", "citizen-api", "8080"]);
  const officer = "http://" + compose(["port", "officer-api", "8080"]);
  await Promise.all([ready(citizen), ready(officer)]);
  const hash = bcrypt.hashSync(password, 12);
  sql(`INSERT INTO users(login,full_name,password_hash)
       SELECT login,login,'${hash}' FROM unnest(ARRAY['submit_a','submit_b','submit_manager','submit_officer2']) login;
       INSERT INTO user_roles(user_id,role_id)
       SELECT u.id,r.id FROM users u CROSS JOIN roles r
       WHERE (u.login IN ('submit_a','submit_b') AND r.code='CITIZEN')
          OR (u.login='submit_manager' AND r.code IN ('OFFICER','FORM_MANAGER'))
          OR (u.login='submit_officer2' AND r.code='OFFICER');`);
  const login = async (base, name) => {
    const result = await request(base, "POST", "/auth/login", null, { login: name, password });
    assert.equal(result.status, 200); return result.data.accessToken;
  };
  const owner = await login(citizen, "submit_a"), other = await login(citizen, "submit_b");
  const manager = await login(officer, "submit_manager");
  const officer2 = await login(officer, "submit_officer2");
  const citizenId = sql("SELECT id FROM users WHERE login='submit_a'");
  const jwtPart = value => Buffer.from(JSON.stringify(value)).toString("base64url");
  const jwtHeader = jwtPart({ alg: "HS256", typ: "JWT" });
  const now = Math.floor(Date.now() / 1000);
  const jwtPayload = jwtPart({ sub: citizenId, iss: "urn:dkdn:officer-api",
    aud: ["officer-api"], iat: now, exp: now + 900 });
  const citizenWithOfficerIssuer = `${jwtHeader}.${jwtPayload}.` + createHmac("sha256",
    Buffer.from(env.OFFICER_JWT_SECRET, "base64")).update(`${jwtHeader}.${jwtPayload}`).digest("base64url");
  const call = async (base, method, path, token, body, match, expected) => {
    const result = await request(base, method, path, token, body, match);
    assert.equal(result.status, expected, JSON.stringify(result.data)); return result;
  };
  const c = (method, path, token, body, match, status) =>
    call(citizen, method, path, token, body, match, status);
  const o = (method, path, body, match, status) =>
    call(officer, method, path, manager, body, match, status);
  const typeIds = sql("SELECT id FROM document_types ORDER BY code").split(/\s+/);
  assert.ok(typeIds.length >= 2, "Database test cần hai loại giấy tờ.");
  const schema = (await o("POST", "/procedures/P01/schemas", {}, undefined, 201)).data;
  const configured = (await o("PUT", "/schemas/" + schema.id, {
    schemaJson: { display: "form", components: [{ type: "textfield", key: "enterpriseName",
      label: "Tên doanh nghiệp", validate: { required: true } }] },
    documents: [
      { typeId: typeIds[0], label: "Giấy tờ nộp thử", mode: "REQUIRED", conditionJson: null,
        minFiles: 1, maxFiles: 2, maxFileSize: 4096,
        allowedFormats: ["application/pdf"], sourceRef: "TEST" },
      { typeId: typeIds[1], label: "Giấy tờ theo điều kiện", mode: "CONDITIONAL",
        conditionJson: { op: "AND", rules: [
          { op: "OR", rules: [
            { op: "EQ", key: "enterpriseName", value: "Công ty điều kiện" },
            { op: "EQ", key: "enterpriseName", value: "Công ty điều kiện 2" }
          ] },
          { op: "NE", key: "enterpriseName", value: "Không áp dụng" }
        ] }, minFiles: 1, maxFiles: 2, maxFileSize: 4096,
        allowedFormats: ["application/pdf"], sourceRef: "TEST" }
    ], sourceRef: "TEST"
  }, '"0"', 200)).data;
  await o("POST", "/schemas/" + schema.id + "/publish",
    { expectedPublishedId: null }, `"${configured.version}"`, 200);
  const form = (await c("GET", "/procedures/P01", owner, undefined, undefined, 200)).data;
  const documentId = form.documents.find(item => item.mode === "REQUIRED").id;
  const conditionalId = form.documents.find(item => item.mode === "CONDITIONAL").id;
  const pdf = pdfFixture();

  async function uploadDocument(path, selectedDocumentId) {
    const multipart = new FormData();
    multipart.set("documentId", selectedDocumentId);
    multipart.set("file", new Blob([pdf], { type: "application/pdf" }), "submit-test.pdf");
    const prepared = new Request(citizen + "/api/v1" + path + "/files",
      { method: "POST", body: multipart, signal: AbortSignal.timeout(10000) });
    const payload = Buffer.from(await prepared.arrayBuffer());
    const upload = await send(prepared.url, "POST", {
      Authorization: `Bearer ${owner}`, "Content-Type": prepared.headers.get("content-type"),
      "Content-Length": payload.length
    }, payload, 90000);
    let file;
    try { file = JSON.parse(upload.bytes.toString("utf8")); }
    catch { throw Error(`POST ${path}/files: response không phải JSON (HTTP ${upload.status})`); }
    assert.equal(upload.status, 201, JSON.stringify(file));
    assert.equal(file.state, "READY"); assert.equal(file.sha256, sha(pdf));
    return file.fileId;
  }

  async function prepare(name) {
    const created = await c("POST", "/applications", owner,
      { procedureCode: "P01", schemaId: schema.id }, undefined, 201);
    const id = created.data.id, path = "/applications/" + id;
    const saved = await c("PUT", path + "/draft", owner,
      { data: { enterpriseName: name }, files: [] }, created.etag, 200);
    const fileId = await uploadDocument(path, documentId);
    const linked = await c("PUT", path + "/draft", owner,
      { data: { enterpriseName: name }, files: [{ documentId, fileId }] }, saved.etag, 200);
    return { id, path, fileId, etag: linked.etag };
  }

  console.log("Giai đoạn: validation");
  const empty = await c("POST", "/applications", owner,
    { procedureCode: "P01", schemaId: schema.id }, undefined, 201);
  await c("POST", "/applications/" + empty.data.id + "/submit", owner, undefined, empty.etag, 422);
  const missingFile = await c("PUT", "/applications/" + empty.data.id + "/draft", owner,
    { data: { enterpriseName: "Thiếu giấy tờ" }, files: [] }, empty.etag, 200);
  const missing = await c("POST", "/applications/" + empty.data.id + "/submit", owner,
    undefined, missingFile.etag, 422);
  assert.equal(missing.data.code, "MISSING_DOCUMENT");
  assert.equal(sql(`SELECT count(*) FROM application_submissions WHERE app_id='${empty.data.id}'`), "0");
  await call(officer, "GET", "/applications?queue=waiting", manager, undefined, undefined, 200)
    .then(result => assert.equal(result.data.items.length, 0, "Không hiển thị DRAFT chưa nộp."));
  await call(officer, "GET", "/applications/" + empty.data.id, manager, undefined, undefined, 404);
  await call(officer, "GET", "/applications?queue=waiting", null, undefined, undefined, 401);
  await call(officer, "GET", "/applications?queue=waiting", owner, undefined, undefined, 401);
  await call(officer, "GET", "/applications?queue=waiting", citizenWithOfficerIssuer,
    undefined, undefined, 403);
  console.log("Validation: trường và giấy tờ bắt buộc được kiểm tra");

  const first = await prepare("Công ty nộp thử");
  console.log("Giai đoạn: authorization");
  await c("POST", first.path + "/submit", null, undefined, first.etag, 401);
  await c("POST", first.path + "/submit", manager, undefined, first.etag, 401);
  await c("POST", first.path + "/submit", other, undefined, first.etag, 404);
  await c("POST", first.path + "/submit", owner, undefined, undefined, 428);
  await c("POST", first.path + "/submit", owner, {}, first.etag, 400);
  await c("POST", first.path + "/submit", owner, undefined, '"0"', 412);
  console.log("Authorization và If-Match: đã kiểm tra các response lỗi");
  console.log("Giai đoạn: submit");
  const submitted = await c("POST", first.path + "/submit", owner, undefined, first.etag, 200);
  assert.equal(submitted.data.status, "SUBMITTED");
  assert.equal(submitted.data.round, 1);
  assert.equal(submitted.data.version, Number(first.etag.slice(1, -1)) + 1);
  assert.equal(submitted.etag, `"${submitted.data.version}"`);
  const waitingDetail = await call(officer, "GET", first.path, manager, undefined, undefined, 200);
  assert.equal(waitingDetail.etag, submitted.etag);
  assert.equal(waitingDetail.data.application.status, "SUBMITTED");
  assert.equal(waitingDetail.data.schemaId, schema.id);
  assert.equal(waitingDetail.data.submission, null, "Hàng chờ chỉ được xem metadata.");
  assert.equal(waitingDetail.data.schemaJson, null);
  assert.deepEqual(waitingDetail.data.files, []);
  await call(officer, "GET", first.path + "/submissions/1/files/" + first.fileId + "/content",
    manager, undefined, undefined, 404);
  console.log("Submit: trạng thái, version và ETag khớp");
  console.log("Giai đoạn: snapshot");
  assert.equal(sql(`SELECT data->>'enterpriseName' FROM application_submissions
    WHERE id='${submitted.data.submissionId}'`), "Công ty nộp thử");
  assert.equal(sql(`SELECT file_id FROM attachments WHERE submission_id='${submitted.data.submissionId}'`), first.fileId);
  assert.equal(sql(`SELECT count(*) FROM draft_attachments WHERE app_id='${first.id}'`), "0");
  assert.equal(sql(`SELECT status::text || ':' || version || ':' || (draft_data IS NULL)
    FROM applications WHERE id='${first.id}'`), `SUBMITTED:${submitted.data.version}:true`);
  assert.equal(sql(`SELECT action || ':' || from_status || ':' || to_status || ':' || app_version
    FROM application_status_history WHERE submission_id='${submitted.data.submissionId}'`),
    `SUBMIT:DRAFT:SUBMITTED:${submitted.data.version}`);
  const submittedDetail = await c("GET", first.path, owner, undefined, undefined, 200);
  assert.equal(submittedDetail.etag, submitted.etag);
  assert.equal(submittedDetail.data.status, "SUBMITTED");
  assert.equal(submittedDetail.data.version, submitted.data.version);
  assert.equal(submittedDetail.data.latestRound, 1);
  assert.deepEqual(submittedDetail.data.data, { enterpriseName: "Công ty nộp thử" });
  assert.deepEqual(submittedDetail.data.allowedActions, []);
  assert.equal(submittedDetail.data.files.length, 1);
  assert.equal(submittedDetail.data.files[0].fileId, first.fileId);
  assert.equal(submittedDetail.data.files[0].documentId, documentId);
  const downloaded = await send(citizen + "/api/v1" + first.path + "/files/" + first.fileId + "/content",
    "GET", { Authorization: `Bearer ${owner}` }, undefined, 90000);
  assert.equal(downloaded.status, 200);
  const downloadedBytes = downloaded.bytes;
  assert.equal(downloadedBytes.length, pdf.length);
  assert.equal(sha(downloadedBytes), sha(pdf));
  await c("PUT", first.path + "/draft", owner,
    { data: { enterpriseName: "Không được ghi" }, files: [] }, submitted.etag, 409);
  await c("POST", first.path + "/submit", owner, undefined, first.etag, 412);
  await c("POST", first.path + "/submit", owner, undefined, submitted.etag, 409);
  assert.equal(sql(`SELECT count(*) FROM application_submissions WHERE app_id='${first.id}'`), "1");
  console.log("Snapshot: data, file, download và history khớp");

  const conditional = await prepare("Công ty điều kiện");
  const missingConditional = await c("POST", conditional.path + "/submit", owner,
    undefined, conditional.etag, 422);
  assert.equal(missingConditional.data.code, "MISSING_DOCUMENT");
  assert.ok(missingConditional.data.message.includes(conditionalId),
    "Phải thiếu giấy tờ có điều kiện, không phải giấy tờ bắt buộc đã gắn.");
  assert.equal(sql(`SELECT count(*) FROM application_submissions WHERE app_id='${conditional.id}'`), "0");
  const conditionalFileId = await uploadDocument(conditional.path, conditionalId);
  const conditionalSaved = await c("PUT", conditional.path + "/draft", owner,
    { data: { enterpriseName: "Công ty điều kiện" }, files: [
      { documentId, fileId: conditional.fileId }, { documentId: conditionalId, fileId: conditionalFileId }
    ] }, conditional.etag, 200);
  const conditionalSubmitted = await c("POST", conditional.path + "/submit", owner,
    undefined, conditionalSaved.etag, 200);
  assert.equal(sql(`SELECT count(*) FROM attachments WHERE submission_id='${conditionalSubmitted.data.submissionId}'`), "2");

  const optionalSchema = (await o("POST", "/procedures/P02/schemas", {}, undefined, 201)).data;
  const optionalSaved = (await o("PUT", "/schemas/" + optionalSchema.id, {
    schemaJson: { display: "form", components: [{ type: "textfield", key: "enterpriseName",
      label: "Tên doanh nghiệp", validate: { required: true } }] },
    documents: [{ typeId: typeIds[0], label: "Giấy tờ không bắt buộc", mode: "OPTIONAL",
      conditionJson: null, minFiles: 0, maxFiles: 1, maxFileSize: 4096,
      allowedFormats: ["application/pdf"], sourceRef: "TEST" }], sourceRef: "TEST"
  }, '"0"', 200)).data;
  await o("POST", "/schemas/" + optionalSchema.id + "/publish",
    { expectedPublishedId: null }, `"${optionalSaved.version}"`, 200);
  const optionalForm = (await c("GET", "/procedures/P02", owner, undefined, undefined, 200)).data;
  const optionalDocumentId = optionalForm.documents[0].id;
  assert.equal(optionalForm.documents[0].minFiles, 0);
  for (const attach of [false, true]) {
    const created = await c("POST", "/applications", owner,
      { procedureCode: "P02", schemaId: optionalSchema.id }, undefined, 201);
    const path = "/applications/" + created.data.id;
    const fileId = attach ? await uploadDocument(path, optionalDocumentId) : null;
    const saved = await c("PUT", path + "/draft", owner,
      { data: { enterpriseName: "Công ty optional" },
        files: attach ? [{ documentId: optionalDocumentId, fileId }] : [] }, created.etag, 200);
    const result = await c("POST", path + "/submit", owner, undefined, saved.etag, 200);
    assert.equal(sql(`SELECT count(*) FROM attachments WHERE submission_id='${result.data.submissionId}'`),
      attach ? "1" : "0");
  }
  console.log("Validation: giấy tờ theo điều kiện và optional khớp cấu hình");

  console.log("Giai đoạn: officer application read API");
  const waitingPath = "/applications?queue=waiting&status=SUBMITTED&procedureCode=P01&enterpriseName=Công%20ty&limit=1";
  const waitingPage1 = await call(officer, "GET", waitingPath, manager, undefined, undefined, 200);
  assert.equal(waitingPage1.data.items.length, 1);
  assert.ok(waitingPage1.data.nextCursor);
  const waitingPage2 = await call(officer, "GET", waitingPath + "&cursor=" + waitingPage1.data.nextCursor,
    manager, undefined, undefined, 200);
  assert.equal(waitingPage2.data.items.length, 1);
  assert.notEqual(waitingPage1.data.items[0].id, waitingPage2.data.items[0].id);
  const byCode = await call(officer, "GET", "/applications?queue=waiting&code=" + submittedDetail.data.code,
    manager, undefined, undefined, 200);
  assert.deepEqual(byCode.data.items.map(item => item.id), [first.id]);
  assert.deepEqual((await call(officer, "GET", "/applications?queue=mine", manager,
    undefined, undefined, 200)).data.items, []);
  await call(officer, "GET", "/applications?queue=waiting&status=DRAFT", manager,
    undefined, undefined, 400);
  await call(officer, "GET", "/applications?queue=waiting&cursor=bad", manager,
    undefined, undefined, 400);
  const badLimit = await call(officer, "GET", "/applications?queue=waiting&limit=bad", manager,
    undefined, undefined, 400);
  assert.equal(badLimit.data.code, "INVALID_PAGE");
  const badId = await call(officer, "GET", "/applications/not-a-uuid", manager,
    undefined, undefined, 400);
  assert.equal(badId.data.code, "INVALID_ID");
  await call(officer, "GET", "/applications/" + randomUUID(), manager,
    undefined, undefined, 404);
  await call(officer, "POST", first.path + "/receive", null, undefined, submitted.etag, 401);
  await call(officer, "POST", first.path + "/receive", owner, undefined, submitted.etag, 401);
  await call(officer, "POST", first.path + "/receive", citizenWithOfficerIssuer,
    undefined, submitted.etag, 403);
  assert.equal((await o("POST", first.path + "/receive", undefined, undefined, 428)).data.code,
    "IF_MATCH_REQUIRED");
  assert.equal((await o("POST", first.path + "/receive", undefined, "wrong", 400)).data.code,
    "INVALID_ETAG");
  assert.equal((await o("POST", first.path + "/receive", {}, submitted.etag, 400)).data.code,
    "INVALID_BODY");
  assert.equal((await o("POST", first.path + "/receive", undefined, '"0"', 412)).data.code,
    "STALE_VERSION");
  await o("POST", "/applications/not-a-uuid/receive", undefined, submitted.etag, 400);
  await o("POST", "/applications/" + randomUUID() + "/receive", undefined, submitted.etag, 404);
  await o("POST", "/applications/" + empty.data.id + "/receive", undefined, '"0"', 404);
  const managerId = sql("SELECT id FROM users WHERE login='submit_manager'");
  const received = await o("POST", first.path + "/receive", undefined, submitted.etag, 200);
  assert.deepEqual(received.data, { status: "RECEIVED", version: submitted.data.version + 1 });
  assert.equal(received.etag, `"${received.data.version}"`);
  assert.equal(sql(`SELECT officer_id FROM applications WHERE id='${first.id}'`), managerId);
  assert.equal(sql(`SELECT count(*) FROM application_status_history WHERE app_id='${first.id}'
    AND action='RECEIVE' AND submission_id='${submitted.data.submissionId}'`), "1");
  assert.equal((await o("POST", first.path + "/receive", undefined, submitted.etag, 412)).data.code,
    "STALE_VERSION");
  assert.equal((await o("POST", first.path + "/receive", undefined, received.etag, 409)).data.code,
    "INVALID_STATE");
  await call(officer, "POST", first.path + "/receive", officer2, undefined, received.etag, 404);
  const assigned = await call(officer, "GET", first.path, manager, undefined, undefined, 200);
  assert.equal(assigned.data.application.status, "RECEIVED");
  assert.equal(assigned.data.application.latestRound, 1);
  assert.equal(assigned.etag, received.etag);
  assert.equal(assigned.data.submission.id, submitted.data.submissionId);
  assert.equal(assigned.data.submission.round, 1);
  assert.deepEqual(assigned.data.submission.data, { enterpriseName: "Công ty nộp thử" });
  assert.deepEqual(assigned.data.schemaJson, configured.schemaJson);
  assert.equal(assigned.data.documents.length, 2);
  assert.equal(assigned.data.files[0].fileId, first.fileId);
  assert.equal(sql(`SELECT draft_data IS NULL FROM applications WHERE id='${first.id}'`), "t");
  assert.deepEqual((await call(officer, "GET", "/applications?queue=mine", manager,
    undefined, undefined, 200)).data.items.map(item => item.id), [first.id]);
  assert.equal((await call(officer, "GET", waitingPath, manager,
    undefined, undefined, 200)).data.items.some(item => item.id === first.id), false);
  await call(officer, "GET", first.path, officer2, undefined, undefined, 404);
  const officerFile = first.path + "/submissions/1/files/" + first.fileId + "/content";
  const downloadedByOfficer = await send(officer + "/api/v1" + officerFile, "GET",
    { Authorization: `Bearer ${manager}` }, undefined, 90000);
  assert.equal(downloadedByOfficer.status, 200);
  assert.equal(sha(downloadedByOfficer.bytes), sha(pdf));
  assert.equal((await send(officer + "/api/v1" + officerFile, "GET",
    { Authorization: `Bearer ${officer2}` })).status, 404);
  assert.equal((await send(officer + "/api/v1" + officerFile, "GET")).status, 401);
  await call(officer, "GET", first.path + "/submissions/2/files/" + first.fileId + "/content",
    manager, undefined, undefined, 404);
  const badRound = await call(officer, "GET", first.path + "/submissions/bad/files/" + first.fileId + "/content",
    manager, undefined, undefined, 400);
  assert.equal(badRound.data.code, "INVALID_ROUND");
  await call(officer, "GET", first.path + "/submissions/1/files/" + randomUUID() + "/content",
    manager, undefined, undefined, 404);
  await call(officer, "POST", first.path + "/review", null, undefined, received.etag, 401);
  await call(officer, "POST", first.path + "/review", citizenWithOfficerIssuer,
    undefined, received.etag, 403);
  await call(officer, "POST", first.path + "/review", officer2, undefined, received.etag, 404);
  assert.equal((await o("POST", first.path + "/review", undefined, undefined, 428)).data.code,
    "IF_MATCH_REQUIRED");
  assert.equal((await o("POST", first.path + "/review", undefined, "bad", 400)).data.code,
    "INVALID_ETAG");
  assert.equal((await o("POST", first.path + "/review", undefined, submitted.etag, 412)).data.code,
    "STALE_VERSION");
  const reviewed = await o("POST", first.path + "/review", undefined, received.etag, 200);
  assert.deepEqual(reviewed.data, { status: "UNDER_REVIEW", version: received.data.version + 1 });
  assert.equal(reviewed.etag, `"${reviewed.data.version}"`);
  assert.equal(sql(`SELECT count(*) FROM application_status_history WHERE app_id='${first.id}'
    AND action='REVIEW' AND submission_id='${submitted.data.submissionId}'`), "1");
  assert.equal((await o("POST", first.path + "/review", undefined, reviewed.etag, 409)).data.code,
    "INVALID_STATE");
  assert.equal(sql(`SELECT count(*) FROM application_submissions WHERE app_id='${first.id}'`), "1");
  assert.equal(sql(`SELECT file_id FROM attachments WHERE submission_id='${submitted.data.submissionId}'`), first.fileId);
  console.log("Officer receive/review: queue, ETag, snapshot, phân quyền và download");

  console.log("Giai đoạn: hai cán bộ tiếp nhận đồng thời");
  const raceId = [waitingPage1.data.items[0].id, waitingPage2.data.items[0].id]
    .find(id => id !== first.id);
  assert.ok(raceId, "Cần một hồ sơ SUBMITTED khác để thử hai cán bộ tiếp nhận.");
  const raceDetail = await o("GET", "/applications/" + raceId, undefined, undefined, 200);
  const receives = await Promise.all([manager, officer2].map(token =>
    request(officer, "POST", "/applications/" + raceId + "/receive", token, undefined, raceDetail.etag)));
  assert.deepEqual(receives.map(result => result.status).sort(), [200, 404]);
  const winner = receives[0].status === 200 ? managerId : sql("SELECT id FROM users WHERE login='submit_officer2'");
  assert.equal(sql(`SELECT officer_id FROM applications WHERE id='${raceId}'`), winner);
  const expectedVersion = Number(raceDetail.etag.slice(1, -1)) + 1;
  assert.equal(sql(`SELECT version FROM applications WHERE id='${raceId}'`), String(expectedVersion));
  assert.equal(receives.find(result => result.status === 200).etag, `"${expectedVersion}"`);
  assert.equal(sql(`SELECT count(*) FROM application_status_history WHERE app_id='${raceId}' AND action='RECEIVE'`), "1");
  console.log("Hai cán bộ tiếp nhận: một thành công, một bị từ chối, không ghi đè người xử lý");

  console.log("Giai đoạn: rollback khi ghi lịch sử tiếp nhận lỗi");
  const receiveRollback = await prepare("Công ty thử rollback tiếp nhận");
  const rollbackSubmit = await c("POST", receiveRollback.path + "/submit", owner,
    undefined, receiveRollback.etag, 200);
  const historyBefore = sql(`SELECT count(*) FROM application_status_history WHERE app_id='${receiveRollback.id}'`);
  sql(`CREATE FUNCTION fail_receive_history() RETURNS trigger LANGUAGE plpgsql AS $$
       BEGIN IF NEW.app_id='${receiveRollback.id}' AND NEW.action='RECEIVE'
         THEN RAISE EXCEPTION 'forced receive history failure'; END IF;
       RETURN NEW; END $$;
       CREATE TRIGGER fail_receive_history BEFORE INSERT ON application_status_history
       FOR EACH ROW EXECUTE FUNCTION fail_receive_history();`);
  try {
    await o("POST", receiveRollback.path + "/receive", undefined, rollbackSubmit.etag, 500);
    assert.equal(sql(`SELECT status::text || ':' || version || ':' || (officer_id IS NULL)
      FROM applications WHERE id='${receiveRollback.id}'`), `SUBMITTED:${rollbackSubmit.data.version}:true`);
    assert.equal(sql(`SELECT count(*) FROM application_status_history WHERE app_id='${receiveRollback.id}'`),
      historyBefore);
    assert.equal(sql(`SELECT count(*) FROM application_submissions WHERE app_id='${receiveRollback.id}'`), "1");
    assert.equal(sql(`SELECT file_id FROM attachments WHERE app_id='${receiveRollback.id}'`), receiveRollback.fileId);
  } finally {
    sql("DROP TRIGGER fail_receive_history ON application_status_history; DROP FUNCTION fail_receive_history()");
  }
  await o("POST", receiveRollback.path + "/receive", undefined, rollbackSubmit.etag, 200);
  console.log("Rollback tiếp nhận: applications, submission, attachments và history giữ nguyên");

  console.log("Giai đoạn: concurrency");
  const concurrent = await prepare("Công ty cạnh tranh");
  const race = await Promise.all([1, 2].map(() => request(citizen, "POST", concurrent.path + "/submit",
    owner, undefined, concurrent.etag)));
  assert.deepEqual(race.map(item => item.status).sort(), [200, 412]);
  assert.equal(sql(`SELECT count(*) FROM application_submissions WHERE app_id='${concurrent.id}'`), "1");
  assert.equal(sql(`SELECT count(*) FROM application_status_history
    WHERE app_id='${concurrent.id}' AND action='SUBMIT'`), "1");
  console.log("Concurrency: một request thành công, một request bị từ chối");

  console.log("Giai đoạn: rollback");
  const rollback = await prepare("Công ty rollback");
  const rollbackBefore = {
    version: sql(`SELECT version FROM applications WHERE id='${rollback.id}'`),
    data: JSON.parse(sql(`SELECT draft_data::text FROM applications WHERE id='${rollback.id}'`)),
    files: sql(`SELECT file_id FROM draft_attachments WHERE app_id='${rollback.id}'`),
    history: sql(`SELECT count(*) FROM application_status_history WHERE app_id='${rollback.id}'`),
  };
  sql(`CREATE FUNCTION fail_submit_history() RETURNS trigger LANGUAGE plpgsql AS $$
       BEGIN IF NEW.app_id='${rollback.id}' AND NEW.action='SUBMIT'
         THEN RAISE EXCEPTION 'forced submit history failure'; END IF;
       RETURN NEW; END $$;
       CREATE TRIGGER fail_submit_history BEFORE INSERT ON application_status_history
       FOR EACH ROW EXECUTE FUNCTION fail_submit_history();`);
  try {
    await c("POST", rollback.path + "/submit", owner, undefined, rollback.etag, 500);
    assert.equal(sql(`SELECT status::text FROM applications WHERE id='${rollback.id}'`), "DRAFT");
    assert.equal(sql(`SELECT version FROM applications WHERE id='${rollback.id}'`), rollbackBefore.version);
    assert.deepEqual(JSON.parse(sql(`SELECT draft_data::text FROM applications WHERE id='${rollback.id}'`)),
      rollbackBefore.data);
    assert.equal(sql(`SELECT count(*) FROM application_submissions WHERE app_id='${rollback.id}'`), "0");
    assert.equal(sql(`SELECT count(*) FROM attachments WHERE app_id='${rollback.id}'`), "0");
    assert.equal(sql(`SELECT file_id FROM draft_attachments WHERE app_id='${rollback.id}'`), rollbackBefore.files);
    assert.equal(sql(`SELECT count(*) FROM application_status_history WHERE app_id='${rollback.id}'`),
      rollbackBefore.history);
  } finally {
    sql("DROP TRIGGER fail_submit_history ON application_status_history; DROP FUNCTION fail_submit_history()");
  }
  await c("POST", rollback.path + "/submit", owner, undefined, rollback.etag, 200);
  assert.equal(sql(`SELECT data->>'enterpriseName' FROM application_submissions
    WHERE id='${submitted.data.submissionId}'`), "Công ty nộp thử");
  assert.equal(sql(`SELECT file_id FROM attachments WHERE submission_id='${submitted.data.submissionId}'`), first.fileId);
  console.log("Rollback: dữ liệu nháp giữ nguyên và retry thành công");
  console.log("PASS submit isolated: validation, authorization, snapshot, concurrency, retry và rollback");
}

const keepAlive = setInterval(() => {}, 1000);
console.log("Khởi động Compose test:", project);
try {
  compose(["up", "-d", "citizen-api", "officer-api", "seaweed"]);
  await run();
} catch (error) {
  console.error("Submit integration thất bại:", error.stack || error);
  if (error.cause) console.error("Nguyên nhân HTTP:", error.cause);
  process.exitCode = 1;
} finally {
  console.log("Cleanup Compose test:", project);
  try {
    compose(["down", "-v"]);
    console.log("Cleanup hoàn tất:", project);
  } catch (error) {
    console.error("Cleanup thất bại:", error.stack || error);
    process.exitCode = 1;
  } finally { clearInterval(keepAlive); }
}
