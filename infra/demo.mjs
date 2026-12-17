import { mkdirSync, appendFileSync, existsSync, readFileSync, writeFileSync } from "node:fs";
import { randomBytes } from "node:crypto";
import { execFileSync } from "node:child_process";
import bcrypt from "bcryptjs";

const path = ".env";
if (!existsSync(path)) throw Error("Copy .env.example to .env first");
const env = readFileSync(path, "utf8");
const names = ["CITIZEN_JWT_SECRET", "OFFICER_JWT_SECRET", "POSTGRES_PASSWORD",
  "CITIZEN_PASSWORD", "OFFICER_PASSWORD", "S3_SECRET_KEY"];
for (const key of names) {
  if (!new RegExp("^" + key + "=", "m").test(env)) {
    appendFileSync(path, "\n" + key + "=" + randomBytes(32).toString("hex") + "\n");
  }
}
if (process.argv[2] === "init") process.exit(0);
if (process.argv[2] !== "seed") throw Error("Expected init or seed");

mkdirSync(".local", { recursive: true });
const file = ".local/demo.json";
const users = [
  ["dan01", "Nguyễn Minh An", ["CITIZEN"]],
  ["dan02", "Trần Thu Hà", ["CITIZEN"]],
  ["canbo01", "Lê Hải Nam", ["OFFICER", "FORM_MANAGER"]],
  ["canbo02", "Phạm Ngọc Lan", ["OFFICER"]],
];
const credentials = existsSync(file) ? JSON.parse(readFileSync(file, "utf8")) : {};
for (const [login] of users) credentials[login] ??= randomBytes(15).toString("base64url");
writeFileSync(file, JSON.stringify(credentials, null, 2), { mode: 0o600 });

const sql = users.map(([login, name, roles]) => {
  const hash = bcrypt.hashSync(credentials[login], 12);
  return `
    INSERT INTO users(login,full_name,password_hash,email)
    VALUES ('${login}','${name}','${hash}','${login}@example.invalid')
    ON CONFLICT DO NOTHING;
    INSERT INTO user_roles(user_id,role_id)
    SELECT u.id,r.id FROM users u CROSS JOIN roles r
    WHERE u.login='${login}' AND u.email='${login}@example.invalid'
      AND r.code IN (${roles.map(role => "'" + role + "'").join(",")})
    ON CONFLICT DO NOTHING;`;
}).join("\n");

execFileSync("docker", ["compose", "-p", "dkdn-local", "exec", "-T", "postgres",
  "psql", "-X", "-U", "dkdn", "-v", "ON_ERROR_STOP=1"], {
  input: "BEGIN;\n" + sql + "\nCOMMIT;", stdio: ["pipe", "inherit", "inherit"]
});
