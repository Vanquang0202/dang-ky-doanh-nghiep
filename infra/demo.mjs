import { mkdirSync, existsSync, readFileSync, writeFileSync } from "node:fs";
import { randomBytes } from "node:crypto";
import { execFileSync } from "node:child_process";
import { parseEnv } from "node:util";
import bcrypt from "bcryptjs";

const path = ".env";
if (!existsSync(path)) throw Error("Copy .env.example to .env first");
let env = readFileSync(path, "utf8");
const sample = {
  POSTGRES_PASSWORD: "local-only-postgres-password",
  CITIZEN_PASSWORD: "local-only-citizen-password",
  OFFICER_PASSWORD: "local-only-officer-password",
  CITIZEN_JWT_SECRET: "A".repeat(64),
  OFFICER_JWT_SECRET: "B".repeat(64),
  S3_SECRET_KEY: "local-only-s3-secret",
};
const names = ["CITIZEN_JWT_SECRET", "OFFICER_JWT_SECRET", "POSTGRES_PASSWORD",
  "CITIZEN_PASSWORD", "OFFICER_PASSWORD", "S3_SECRET_KEY"];
for (const key of names) {
  const current = parseEnv(env)[key];
  if (!current || current === sample[key]) {
    const value = key.includes("JWT_SECRET") ? randomBytes(48).toString("base64") : randomBytes(32).toString("hex");
    const line = new RegExp("^" + key + "=.*$", "m");
    env = line.test(env) ? env.replace(line, key + "=" + value) : env.trimEnd() + "\n" + key + "=" + value + "\n";
  }
}
writeFileSync(path, env);
const projectName = process.argv[3] ?? process.env.COMPOSE_PROJECT_NAME ?? parseEnv(env).COMPOSE_PROJECT_NAME;
if (!projectName || !/^[a-zA-Z0-9][a-zA-Z0-9_-]{0,62}$/.test(projectName)) throw Error("Provide a valid Compose project name.");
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

execFileSync("docker", ["compose", "-p", projectName, "exec", "-T", "postgres",
  "psql", "-X", "-U", "dkdn", "-v", "ON_ERROR_STOP=1"], {
  input: "BEGIN;\n" + sql + "\nCOMMIT;", stdio: ["pipe", "inherit", "inherit"]
});
