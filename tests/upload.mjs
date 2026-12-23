import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import { request as httpRequest } from "node:http";
import { mkdtempSync, openSync, closeSync, readFileSync, unlinkSync, rmdirSync, mkdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { deflateSync } from "node:zlib";
import { setTimeout as delay } from "node:timers/promises";
import bcrypt from "bcryptjs";

const secret = () => randomBytes(32).toString("hex");
const project = "dkdn-upload-" + secret().slice(0, 12);
const password = secret();
const env = {
  ...process.env, POSTGRES_PORT: "0", S3_PORT: "0", CITIZEN_API_PORT: "0", OFFICER_API_PORT: "0",
  POSTGRES_PASSWORD: secret(), CITIZEN_PASSWORD: secret(), OFFICER_PASSWORD: secret(),
  CITIZEN_JWT_SECRET: secret(), OFFICER_JWT_SECRET: secret(), S3_ACCESS_KEY: "upload-test", S3_SECRET_KEY: secret()
};

function compose(args) {
  const dir = mkdtempSync(join(tmpdir(), "dkdn-upload-test-"));
  const output = join(dir, "out"), errors = join(dir, "err");
  const out = openSync(output, "w"), err = openSync(errors, "w");
  let result;
  try { result = spawnSync("docker", ["compose", "-p", project, ...args], { env, stdio: ["ignore", out, err], timeout: 180000 }); }
  finally { closeSync(out); closeSync(err); }
  try {
    const stdout = readFileSync(output, "utf8").trim();
    const stderr = readFileSync(errors, "utf8").trim();
    if (result.error || result.status !== 0) throw Error(`compose ${args[0]} failed: ${result.error?.message || stderr}`);
    return stdout;
  } finally { unlinkSync(output); unlinkSync(errors); rmdirSync(dir); }
}
const sql = query => compose(["exec", "-T", "postgres", "psql", "-XAtq", "-U", "dkdn", "-v", "ON_ERROR_STOP=1", "-c", query]);
const hash = bytes => createHash("sha256").update(bytes).digest("hex");

function crc32(bytes) {
  let crc = -1;
  for (const byte of bytes) {
    crc ^= byte;
    for (let n = 0; n < 8; n++) crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1));
  }
  return (crc ^ -1) >>> 0;
}
function chunk(type, data) {
  const content = Buffer.concat([Buffer.from(type), data]);
  const size = Buffer.alloc(4), checksum = Buffer.alloc(4);
  size.writeUInt32BE(data.length); checksum.writeUInt32BE(crc32(content));
  return Buffer.concat([size, content, checksum]);
}
const header = Buffer.alloc(13);
header.writeUInt32BE(1, 0); header.writeUInt32BE(1, 4); header[8] = 8; header[9] = 6;
const png = Buffer.concat([Buffer.from("89504e470d0a1a0a", "hex"), chunk("IHDR", header),
chunk("IDAT", deflateSync(Buffer.from([0, 20, 40, 60, 255]))), chunk("IEND", Buffer.alloc(0))]);
const jpg = Buffer.from("/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAMCAgMCAgMDAwMEAwMEBQgFBQQEBQoHBwYIDAoMDAsKCwsNDhIQDQ4RDgsLEBYQERMUFRUVDA8XGBYUGBIUFRT/2wBDAQMEBAUEBQkFBQkUDQsNFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBT/wAARCAACAAIDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD7V+C37O3wp1v4OeBNR1H4ZeDr/ULzQbC4ubu60C0klnle3Rnd3aMlmYkkknJJJNFFFf0xln+40P8ABH8keXiP40/V/mf/2Q==", "base64");
function samplePdf() {
  const content = "0 0 m 72 72 l S\n";
  const objects = [
    "<< /Type /Catalog /Pages 2 0 R >>",
    "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 72 72] /Contents 4 0 R >>",
    `<< /Length ${Buffer.byteLength(content)} >>\nstream\n${content}endstream`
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
const pdf = samplePdf();

async function json(base, method, path, token, body, match) {
  const payload = body === undefined ? undefined : JSON.stringify(body);
  return new Promise((resolve, reject) => {
    const request = httpRequest(base + "/api/v1" + path, {
      method,
      agent: false,
      timeout: 60000,
      headers: {
        ...(token ? { Authorization: "Bearer " + token } : {}),
        ...(payload !== undefined ? { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(payload) } : {}),
        ...(match ? { "If-Match": match } : {})
      }
    }, response => {
      const chunks = [];
      response.on("data", chunk => chunks.push(chunk));
      response.on("error", error => reject(new Error(`${method} ${path}: response failed`, { cause: error })));
      response.on("aborted", () => reject(new Error(`${method} ${path}: response aborted`)));
      response.on("end", () => {
        let data = {};
        try { data = JSON.parse(Buffer.concat(chunks).toString("utf8")); } catch { /* Response không có JSON. */ }
        resolve({ status: response.statusCode, data });
      });
    });
    request.on("timeout", () => request.destroy(new Error(`${method} ${path}: HTTP timeout`)));
    request.on("error", error => reject(new Error(`${method} ${path}: connection failed`, { cause: error })));
    request.end(payload);
  });
}
async function upload(base, appId, docId, token, bytes = png, name = "proof.png", mediaType = "image/png") {
  const body = new FormData();
  body.set("documentId", docId);
  body.set("file", new Blob([bytes], { type: mediaType }), name);
  const response = await fetch(base + "/api/v1/applications/" + appId + "/files", {
    method: "POST",
    headers: token ? { Authorization: "Bearer " + token } : {}, body, signal: AbortSignal.timeout(80000)
  });
  return { status: response.status, data: await response.json().catch(() => ({})) };
}
async function ready(base) {
  console.log("Checking API:", base);

  for (let i = 0; i < 120; i++) {
    try {
      const response = await fetch(base + "/actuator/health", {
        signal: AbortSignal.timeout(5000)
      });

      if (response.ok) {
        console.log("API READY:", base);
        return;
      }

      console.log(base, response.status, await response.text());
    } catch (error) {
      console.log(base, error.message, error.cause?.message);
    }

    await delay(1000);
  }

  throw Error("API chưa sẵn sàng: " + base);
}
async function bucketReady() {
  for (let i = 0; i < 30; i++) {
    try { compose(["run", "--rm", "s3cli", "s3api", "head-bucket", "--bucket", "dkdn-local"]); return; }
    catch { await delay(1000); }
  }
  throw Error("S3 bucket chưa sẵn sàng.");
}

async function run() {
  const citizen = "http://" + compose(["port", "citizen-api", "8080"]);
  const officer = "http://" + compose(["port", "officer-api", "8080"]);
  await Promise.all([ready(citizen), ready(officer)]);
  for (let i = 0; i < 30; i++) {
    try { compose(["run", "--rm", "s3cli", "s3", "mb", "s3://dkdn-local"]); break; }
    catch (error) { if (i === 29) throw error; await delay(1000); }
  }
  await bucketReady();
  const encoded = bcrypt.hashSync(password, 12);
  sql(`INSERT INTO users(login,full_name,password_hash) SELECT login,login,'${encoded}'
       FROM unnest(ARRAY['upload_a','upload_b','upload_manager']) login;
       INSERT INTO user_roles(user_id,role_id) SELECT u.id,r.id FROM users u CROSS JOIN roles r
       WHERE (u.login IN ('upload_a','upload_b') AND r.code='CITIZEN')
          OR (u.login='upload_manager' AND r.code IN ('OFFICER','FORM_MANAGER'));`);
  async function login(base, name) {
    const result = await json(base, "POST", "/auth/login", null, { login: name, password });
    assert.equal(result.status, 200); return result.data.accessToken;
  }
  const a = await login(citizen, "upload_a"), b = await login(citizen, "upload_b");
  const manager = await login(officer, "upload_manager");
  const types = sql("SELECT id FROM document_types ORDER BY code LIMIT 1").split(/\s+/);
  const schema = await json(officer, "POST", "/procedures/P01/schemas", manager, {});
  assert.equal(schema.status, 201);
  const document = {
    typeId: types[0], label: "Giấy tờ test", mode: "OPTIONAL", conditionJson: null,
    minFiles: 0, maxFiles: 2, maxFileSize: 4096,
    allowedFormats: ["image/png", "image/jpeg", "application/pdf"], sourceRef: "TEST"
  };
  const saved = await json(officer, "PUT", "/schemas/" + schema.data.id, manager,
    {
      schemaJson: { display: "form", components: [{ type: "textfield", key: "enterpriseName", label: "Tên doanh nghiệp" }] },
      documents: [document], sourceRef: "TEST"
    }, '"0"');
  assert.equal(saved.status, 200, JSON.stringify(saved.data));
  const published = await json(officer, "POST", "/schemas/" + schema.data.id + "/publish", manager,
    { expectedPublishedId: null }, '"' + saved.data.version + '"');
  assert.equal(published.status, 200, JSON.stringify(published.data));
  const form = await json(citizen, "GET", "/procedures/P01", a);
  assert.equal(form.status, 200);
  const docId = form.data.documents[0].id;
  const app = await json(citizen, "POST", "/applications", a, { procedureCode: "P01", schemaId: schema.data.id });
  assert.equal(app.status, 201);
  const id = app.data.id;

  assert.equal((await upload(citizen, id, docId, null)).status, 401);
  assert.equal((await upload(citizen, id, docId, b)).status, 404);
  assert.equal((await upload(citizen, id, "00000000-0000-0000-0000-000000000001", a)).status, 422);
  assert.equal((await upload(citizen, id, docId, a, Buffer.alloc(0))).status, 400);
  assert.equal((await upload(citizen, id, docId, a, Buffer.from("not a PNG"))).status, 415);
  assert.equal((await upload(citizen, id, docId, a, Buffer.from("%PDF-1.4\n%%EOF"), "fake.pdf")).status, 415);
  assert.equal((await upload(citizen, id, docId, a, Buffer.alloc(4097))).status, 413);
  assert.equal((await upload(citizen, id, docId, a, png, "../proof.png")).status, 400);
  assert.equal(sql(`SELECT count(*) FROM stored_files WHERE app_id='${id}'`), "0");

  console.log("Đang kiểm thử upload: PNG");
  for (let n = 0; n < 2; n++) {
    const result = await upload(citizen, id, docId, a, png, `proof-${n}.png`);
    assert.equal(result.status, 201, JSON.stringify(result.data));
    assert.equal(result.data.state, "READY");
    assert.equal(result.data.sha256, hash(png));
    const key = sql(`SELECT object_key FROM stored_files WHERE id='${result.data.fileId}' AND app_id='${id}' AND state='READY'`);
    assert.ok(key.startsWith("applications/" + id + "/"));
    compose(["run", "--rm", "s3cli", "s3api", "head-object", "--bucket", "dkdn-local", "--key", key]);
    mkdirSync(".local", { recursive: true });
    const local = join(".local", `upload-test-${project}-${n}.png`);
    try {
      compose(["run", "--rm", "s3cli", "s3", "cp", `s3://dkdn-local/${key}`, "/work/" + `upload-test-${project}-${n}.png`]);
      assert.equal(hash(readFileSync(local)), hash(png));
    } finally { try { unlinkSync(local); } catch { /* download failed */ } }
  }
  assert.equal(sql(`SELECT count(*) FROM stored_files WHERE app_id='${id}' AND media_type='image/png' AND size_bytes=${png.length} AND sha256='${hash(png)}' AND state='READY'`), "2");
  console.log("PASS upload PNG: HTTP, READY, metadata và nội dung S3");
  for (const { name, bytes, mediaType } of [
    { name: "proof.pdf", bytes: pdf, mediaType: "application/pdf" },
    { name: "proof.jpg", bytes: jpg, mediaType: "image/jpeg" }
  ]) {
    console.log(`Đang kiểm thử upload: ${mediaType} (${name})`);
    const result = await upload(citizen, id, docId, a, bytes, name, mediaType);
    assert.equal(result.status, 201, JSON.stringify(result.data));
    assert.equal(result.data.state, "READY");
    assert.equal(result.data.originalName, name);
    assert.equal(result.data.mediaType, mediaType);
    assert.equal(result.data.sizeBytes, bytes.length);
    assert.equal(result.data.sha256, hash(bytes));
    assert.equal(sql(`SELECT count(*) FROM stored_files WHERE id='${result.data.fileId}' AND app_id='${id}'
      AND state='READY' AND original_name='${name}' AND media_type='${mediaType}'
      AND size_bytes=${bytes.length} AND sha256='${hash(bytes)}'`), "1");
    const key = sql(`SELECT object_key FROM stored_files WHERE id='${result.data.fileId}'`);
    compose(["run", "--rm", "s3cli", "s3api", "head-object", "--bucket", "dkdn-local", "--key", key]);
    const local = join(".local", `upload-test-${project}-${name}`);
    try {
      compose(["run", "--rm", "s3cli", "s3", "cp", `s3://dkdn-local/${key}`,
        "/work/" + `upload-test-${project}-${name}`]);
      assert.deepEqual(readFileSync(local), bytes);
    } finally { try { unlinkSync(local); } catch { /* download failed */ } }
    console.log(`PASS upload ${mediaType}: HTTP, READY, metadata và nội dung S3`);
  }
  assert.equal(sql(`SELECT count(*) FROM draft_attachments WHERE app_id='${id}'`), "0");
  assert.equal(sql(`SELECT version FROM applications WHERE id='${id}'`), "0");

  const clone = await json(officer, "POST", "/procedures/P01/schemas", manager, { cloneFromId: schema.data.id });
  assert.equal(clone.status, 201);
  const changed = await json(officer, "PUT", "/schemas/" + clone.data.id, manager,
    { schemaJson: saved.data.schemaJson, documents: [], sourceRef: "TEST" }, '"0"');
  assert.equal(changed.status, 200);
  const republished = await json(officer, "POST", "/schemas/" + clone.data.id + "/publish", manager,
    { expectedPublishedId: schema.data.id }, '"' + changed.data.version + '"');
  assert.equal(republished.status, 200);
  assert.equal((await upload(citizen, id, docId, a)).status, 201, "Hồ sơ cũ phải dùng giấy tờ của schema đã ghim");

  sql(`CREATE FUNCTION test_fail_ready() RETURNS trigger LANGUAGE plpgsql AS $$
       BEGIN IF NEW.state='READY' THEN RAISE EXCEPTION 'test ready failure'; END IF; RETURN NEW; END $$;
       CREATE TRIGGER test_fail_ready BEFORE UPDATE ON stored_files FOR EACH ROW EXECUTE FUNCTION test_fail_ready();`);
  const before = sql(`SELECT count(*) FROM stored_files WHERE app_id='${id}'`);
  assert.equal((await upload(citizen, id, docId, a)).status, 503);
  assert.equal(sql(`SELECT count(*) FROM stored_files WHERE app_id='${id}'`), String(Number(before) + 1));
  const failedKey = sql(`SELECT object_key FROM stored_files WHERE app_id='${id}' ORDER BY created_at DESC,id DESC LIMIT 1`);
  assert.equal(sql(`SELECT state FROM stored_files WHERE object_key='${failedKey}'`), "FAILED");
  assert.throws(() => compose(["run", "--rm", "s3cli", "s3api", "head-object", "--bucket", "dkdn-local", "--key", failedKey]));
  sql("DROP TRIGGER test_fail_ready ON stored_files; DROP FUNCTION test_fail_ready()");

  const objects = () => JSON.parse(compose(["run", "--rm", "s3cli", "s3api", "list-objects-v2",
    "--bucket", "dkdn-local", "--prefix", `applications/${id}/`, "--query", "Contents[].Key", "--output", "json"])) || [];
  const beforeInsertFailure = objects();
  const fileRows = sql(`SELECT count(*) FROM stored_files WHERE app_id='${id}'`);
  sql(`CREATE FUNCTION test_fail_file_insert() RETURNS trigger LANGUAGE plpgsql AS $$
       BEGIN RAISE EXCEPTION 'test insert failure'; END $$;
       CREATE TRIGGER test_fail_file_insert BEFORE INSERT ON stored_files
       FOR EACH ROW EXECUTE FUNCTION test_fail_file_insert();`);
  assert.equal((await upload(citizen, id, docId, a)).status, 503);
  assert.equal(sql(`SELECT count(*) FROM stored_files WHERE app_id='${id}'`), fileRows);
  assert.deepEqual(objects(), beforeInsertFailure, "DB insert lỗi không được PUT object lên S3");
  sql("DROP TRIGGER test_fail_file_insert ON stored_files; DROP FUNCTION test_fail_file_insert()");

  compose(["stop", "seaweed"]);
  const storageError = await upload(citizen, id, docId, a);
  assert.equal(storageError.status, 503);
  assert.equal(sql(`SELECT state FROM stored_files WHERE app_id='${id}' ORDER BY created_at DESC,id DESC LIMIT 1`), "PENDING");
  compose(["start", "seaweed"]); await bucketReady();

  sql(`UPDATE applications SET status='SUBMITTED',draft_data=NULL WHERE id='${id}'`);
  assert.equal((await upload(citizen, id, docId, a)).status, 409);
  console.log("PASS upload isolated integration: auth, ownership, pinned document, file checks, S3, DB, compensation");
}

const keepAlive = setInterval(() => { }, 1000);

console.log(new Date().toISOString(), project);
try {
  compose(["up", "-d", "citizen-api", "officer-api", "seaweed"]);
  await run();
} catch (error) {
  console.error(error.stack || error);
  if (error.cause) console.error("Nguyên nhân kết nối:", error.cause);
  try {
    console.log(compose([
      "logs", "--no-color", "citizen-api"
    ]));
  } catch (logError) {
    console.error(logError.message);
  }
  try {
    console.log("Officer API logs:\n" + compose(["logs", "--no-color", "--tail", "100", "officer-api"]));
  } catch (logError) {
    console.error("Không lấy được officer-api logs:", logError.message);
  }
  process.exitCode = 1;
} finally {
  try {
    compose(["down", "-v"]);
  } catch (error) {
    console.error("Cleanup failed:", error.message);
    process.exitCode = 1;
  } finally {
    clearInterval(keepAlive);
  }
}
