import http from "node:http";
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { setTimeout as delay } from "node:timers/promises";
import bcrypt from "bcryptjs";

const secret = () => randomBytes(32).toString("hex");
const project = "dkdn-publish-" + secret().slice(0, 12);
const env = { ...process.env, POSTGRES_PORT: "0", OFFICER_API_PORT: "0",
  POSTGRES_PASSWORD: secret(), OFFICER_PASSWORD: secret(), CITIZEN_PASSWORD: secret(),
  OFFICER_JWT_SECRET: secret() };
function compose(args, input) {
  return execFileSync("docker", ["compose", "-p", project, ...args], {
    env, input, encoding: "utf8", stdio: "pipe", timeout: 120000,
  }).trim();
}
const sql = input => compose(["exec", "-T", "postgres", "psql", "-XAtq", "-U", "dkdn", "-v", "ON_ERROR_STOP=1"], input);

function request(url, options = {}) {
  return new Promise((resolve, reject) => {
    const req = http.request(url, {...options, agent:false}, res => {
      let body = "";
      res.setEncoding("utf8");
      res.on("data", chunk => {body += chunk;});
      res.on("error", reject);
      res.on("end", () => resolve({ok:res.statusCode === 200,status:res.statusCode,
        headers:{get:name=>res.headers[name]},json:()=>JSON.parse(body)}));
    });
    req.setTimeout(15000,()=>req.destroy(new Error("Request timed out")));
    req.on("error",reject);
    req.end(options.body);
  });
}

async function test() {
  const base = "http://" + compose(["port", "officer-api", "8080"]);
  for (let i = 0; i < 90; i++) {
    if (await request(base + "/actuator/health", {signal:AbortSignal.timeout(3000)}).then(r => r.ok).catch(() => false)) break;
    await delay(1000);
  }
  const password = secret();
  sql(`INSERT INTO users(login,password_hash,full_name)
       SELECT n,'${bcrypt.hashSync(password, 12)}',n FROM unnest(ARRAY['manager1','manager2','officer1']) n;
       INSERT INTO user_roles SELECT u.id,r.id FROM users u CROSS JOIN roles r
       WHERE r.code='OFFICER' OR (r.code='FORM_MANAGER' AND u.login LIKE 'manager%');`);
  async function login(login) {
    const r = await request(base + "/api/v1/auth/login", { method: "POST",
      headers: {"Content-Type":"application/json"}, body:JSON.stringify({login,password}) });
    assert.equal(r.status, 200);
    return (await r.json()).accessToken;
  }
  const first = await login("manager1"), second = await login("manager2"), officer = await login("officer1");
  async function api(path, expected, method = "GET", body, tag, token = first) {
    const headers = {Authorization:"Bearer " + token, "Content-Type":"application/json"};
    if (tag !== undefined) headers["If-Match"] = '"' + tag + '"';
    const r = await request(base + "/api/v1" + path, { method, headers, body:JSON.stringify(body) });
    const data = await r.json();
    console.log(method, path, r.status, data.code || data.state || "");
    assert.ok([expected].flat().includes(r.status), data.message);
    if (data.state) assert.equal(r.headers.get("etag"), '"' + data.version + '"');
    return data;
  }
  const list = "/procedures/P03/schemas";
  const path = d => "/schemas/" + d.id;
  const create = cloneFromId => api(list, 201, "POST", {cloneFromId});
  const publish = (d, expectedPublishedId, status, actor) =>
    api(path(d) + "/publish", status, "POST", {expectedPublishedId}, d.version, actor);
  const snapshot = d => sql(`SELECT jsonb_build_array(schema_json,source_ref,
    (SELECT jsonb_agg(to_jsonb(doc) ORDER BY type_id) FROM procedure_documents doc WHERE schema_id=s.id))
    FROM form_schemas s WHERE id='${d.id}'`);
  assert.equal((await api(list, 200)).published, null);
  const empty = await create();
  await publish(empty, null, 403, officer);
  await publish(empty, undefined, 400);
  await api(path(empty)+"/publish", 428, "POST", {expectedPublishedId:null});
  await publish(empty, null, 422);
  const body = { sourceRef:"TEST", schemaJson:{display:"form", components:[
    {type:"textfield",key:"demoName",label:"Tên thử nghiệm"}]}, documents:[
    {typeId:(await api("/document-types",200)).items[0].id, label:"Giấy tờ giả", mode:"REQUIRED",
      minFiles:1,maxFiles:2,maxFileSize:500000,allowedFormats:["application/pdf"],sourceRef:"TEST"}]};
  const a = await api(path(empty), 200, "PUT", body, empty.version);
  await publish(empty, null, 412);
  const invalid = await create(a.id);
  sql(`UPDATE procedure_documents SET allowed_formats=ARRAY['invalid'] WHERE schema_id='${invalid.id}'`);
  await publish(invalid, null, 422);
  sql(`UPDATE procedure_documents SET allowed_formats=ARRAY['application/pdf'] WHERE schema_id='${invalid.id}';
       UPDATE form_schemas SET schema_json='{"components":[{"type":"button"}]}' WHERE id='${invalid.id}'`);
  await publish(invalid, null, 422);
  const original = snapshot(a);
  const current = await publish(a, null, 200);
  assert.equal(current.state, "PUBLISHED");
  async function immutable(d) {
    await api(path(d), 409, "PUT", body, d.version);
    for (const statement of [
      "UPDATE form_schemas SET source_ref='changed' WHERE id",
      "DELETE FROM form_schemas WHERE id",
      "UPDATE procedure_documents SET label='changed' WHERE schema_id",
      "DELETE FROM procedure_documents WHERE schema_id"
    ]) assert.throws(() => sql(statement + "='" + d.id + "'"), /ERROR/);
    assert.equal(snapshot(d), original);
    console.log(d.state, "immutable schema and documents OK");
  }
  await immutable(current);
  const clone = await create(a.id);
  assert.deepEqual(clone.documents, current.documents);
  assert.deepEqual(clone.schemaJson, current.schemaJson);
  body.documents[0].label = "Bản sao";
  body.schemaJson.components[0].label = "Đã sửa";
  const b = await api(path(clone), 200, "PUT", body, clone.version);
  await publish(b, null, 409);

  // Sequence vẫn ghi nhận nhánh lỗi sau khi Transaction rollback.
  sql(`CREATE SEQUENCE fault;
    CREATE FUNCTION fail_publish() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER AS $$
    BEGIN
      IF NEW.state='PUBLISHED' AND EXISTS(SELECT FROM form_schemas WHERE id='${a.id}' AND state='RETIRED') THEN
        PERFORM nextval('fault');
        RETURN NULL;
      END IF;
      RETURN NEW;
    END $$;
    CREATE TRIGGER fail_publish BEFORE UPDATE ON form_schemas FOR EACH ROW EXECUTE FUNCTION fail_publish();`);
  await publish(b, a.id, 412);
  assert.equal(sql("SELECT is_called FROM fault"), "t");
  assert.deepEqual(await api(path(current), 200), current);
  assert.deepEqual(await api(path(b), 200), b);
  sql("DROP TRIGGER fail_publish ON form_schemas");
  console.log("Failure after retirement, both rows rolled back OK");
  assert.equal((await publish(b, a.id, 200)).state, "PUBLISHED");
  const retired = await api(path(a), 200);
  assert.equal(retired.state, "RETIRED");
  await immutable(retired);
  const c = await create(b.id), d = await create(b.id);
  await publish(c, a.id, 409);
  const results = await Promise.all([publish(c,b.id,[200,409],first),publish(d,b.id,[200,409],second)]);
  assert.equal(results.filter(r => r.code === "PUBLISHED_CHANGED").length, 1);
  const winner = results.find(r => r.state === "PUBLISHED");
  const page = await api(list,200);
  assert.equal(page.items.filter(r => r.state === "PUBLISHED").length, 1);
  assert.equal((await api(list+"?limit=1",200)).published.id, winner.id);
  assert.equal(page.items.find(r => r.id === b.id).state, "RETIRED");
  assert.equal(page.items.find(r => r.id === (winner.id === c.id ? d.id : c.id)).state, "DRAFT");
  console.log("Two managers, one winner, one unchanged draft OK");
}

console.log(new Date().toISOString(), project);
try {
  compose(["up","-d","officer-api"]);
  await test();
} finally {
  compose(["down","-v"]);
}
