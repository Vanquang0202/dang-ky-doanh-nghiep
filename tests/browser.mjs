import { chromium } from "playwright";
import { mkdirSync, readFileSync } from "node:fs";
import { parseEnv } from "node:util";
import assert from "node:assert/strict";

const env = parseEnv(readFileSync(".env", "utf8"));
const localBuild = process.argv.includes("--local-build");
if (localBuild) {
  env.CITIZEN_WEB_PORT = "23100";
  env.OFFICER_WEB_PORT = "23101";
}
const credentials = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const browser = await chromium.launch({ channel: "chrome", headless: true });
const evidence = ".local/evidence/pr17";
mkdirSync(evidence, { recursive: true });
const save = (page, name) => page.screenshot({ path: evidence + "/" + name + ".png" });
console.log(new Date().toISOString(), browser.version());
try {
  const citizenOrigin = "http://127.0.0.1:" + env.CITIZEN_WEB_PORT;
  const anonymous = await browser.newPage({ viewport: { width: 1100, height: 720 } });
  await anonymous.goto(citizenOrigin);
  await anonymous.waitForURL(citizenOrigin + "/login");
  await anonymous.getByLabel("Tên đăng nhập").waitFor();
  await save(anonymous, "08-anonymous-access");
  console.log("Anonymous citizen route redirected to login PASS");
  await anonymous.close();

  async function rejectedLogin(origin, user, password, screenshot, name) {
    const page = await browser.newPage({ viewport: { width: 1100, height: 720 } });
    await page.goto(origin + "/login");
    await page.getByLabel("Tên đăng nhập").fill(user);
    await page.getByLabel("Mật khẩu").fill(password);
    await page.getByRole("button", { name: "Đăng nhập" }).click();
    const error = page.locator("form p[role=alert]");
    await error.waitFor();
    assert.match(await error.innerText(), /Tài khoản hoặc mật khẩu không đúng/);
    await page.locator("#login").fill("");
    await page.locator("#password").fill("");
    await save(page, screenshot);
    console.log(name, "rejected with generic error PASS");
    await page.close();
  }

  await rejectedLogin(citizenOrigin, "dan01", "wrong-password", "05-wrong-password", "Wrong password");
  await rejectedLogin(citizenOrigin, "account-does-not-exist", "invalid-demo-value", "06-unknown-account", "Unknown account");
  const officerOrigin = "http://127.0.0.1:" + env.OFFICER_WEB_PORT;
  await rejectedLogin(officerOrigin, "dan01", credentials.dan01, "07-wrong-portal", "Wrong portal");

  for (const [port, login] of [[env.CITIZEN_WEB_PORT, "dan01"], [env.OFFICER_WEB_PORT, "canbo01"],
    [env.OFFICER_WEB_PORT, "canbo02"]]) {
    const origin = "http://127.0.0.1:" + port;
    const page = await browser.newPage({ viewport: { width: 1100, height: 720 } });
    await page.clock.install();
    page.setDefaultTimeout(15000);
    await page.goto(origin);
    await page.waitForURL(origin + "/login");
    await page.getByLabel("Tên đăng nhập").waitFor();
    console.log(origin, login, "anonymous redirected");
    await page.getByLabel("Tên đăng nhập").fill(login);
    await page.getByLabel("Mật khẩu").fill(credentials[login]);
    await page.getByRole("button", { name: "Đăng nhập" }).click();
    await page.waitForURL(origin + "/");
    await page.getByText(login, { exact: true }).waitFor();
    const visible = await page.getByText("Quản lý biểu mẫu", { exact: true }).isVisible();
    assert.equal(visible, login === "canbo01");
    assert.deepEqual(await page.evaluate(() => [localStorage.length, sessionStorage.length, document.cookie]), [0, 0, ""]);
    console.log(login, "authenticated, manager menu:", visible, "no browser storage");
    if (login === "dan01") await save(page, "01-citizen-login-success");
    if (login === "canbo01") {
      await save(page, "02-officer-login-success");
      await page.getByText("Quản lý biểu mẫu", { exact: true }).click();
      await save(page, "03-form-manager-permission");
    }
    if (login === "canbo02") await save(page, "04-officer-without-form-manager");
    await page.getByRole("button", { name: "Đăng xuất" }).click();
    await page.waitForURL(origin + "/login");
    await page.getByLabel("Mật khẩu").waitFor();
    assert.equal(await page.getByLabel("Mật khẩu").inputValue(), "");
    await save(page, "09-logout");
    console.log(login, "logout OK");
    if (login === "dan01") {
      await page.getByLabel("Tên đăng nhập").fill(login);
      await page.getByLabel("Mật khẩu").fill(credentials[login]);
      await page.getByRole("button", { name: "Đăng nhập" }).click();
      await page.waitForURL(origin + "/");
      await page.getByText(login, { exact: true }).waitFor();
      await page.clock.fastForward(901000);
      await page.waitForURL(origin + "/login");
      await save(page, "10-session-expired");
      console.log(login, "redirect after advancing browser clock 901s");
    }
    await page.close();
  }
} finally {
  await browser.close();
}
