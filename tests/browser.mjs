import { chromium } from "playwright";
import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";
import assert from "node:assert/strict";

const env = parseEnv(readFileSync(".env", "utf8"));
const localBuild = process.argv.includes("--local-build");
if (localBuild) {
  env.CITIZEN_WEB_PORT = "23100";
  env.OFFICER_WEB_PORT = "23101";
}
const credentials = JSON.parse(readFileSync(".local/demo.json", "utf8"));
const browser = await chromium.launch({ channel: "msedge", headless: true });
const evidence = process.env.UI_EVIDENCE || "docs/evidence/2026-12-17";
console.log(new Date().toISOString(), browser.version());
try {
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
    if (login !== "canbo02") await page.screenshot({ path: evidence + "/login-" + login + ".png" });
    await page.getByLabel("Tên đăng nhập").fill(login);
    await page.getByLabel("Mật khẩu").fill(credentials[login]);
    await page.getByRole("button", { name: "Đăng nhập" }).click();
    await page.waitForURL(origin + "/");
    await page.getByText(login, { exact: true }).waitFor();
    const visible = await page.getByText("Quản lý biểu mẫu", { exact: true }).isVisible();
    assert.equal(visible, login === "canbo01");
    assert.deepEqual(await page.evaluate(() => [localStorage.length, sessionStorage.length, document.cookie]), [0, 0, ""]);
    console.log(login, "authenticated, manager menu:", visible, "no browser storage");
    await page.screenshot({ path: evidence + "/profile-" + login + ".png" });
    if (login === "dan01") {
      await page.setViewportSize({width:390,height:844});
      await page.screenshot({path:evidence+"/citizen-mobile.png",fullPage:true});
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth <= innerWidth));
      await page.getByLabel("Tìm theo tên hoặc mã thủ tục").fill("co phan");
      assert.equal(await page.locator(".catalog li").count(), 1);
      assert.match(await page.locator(".catalog li").innerText(), /P03/);
      await page.getByRole("link", {name:"Hồ sơ của tôi"}).click();
      await page.getByText("Chức năng nộp và theo dõi hồ sơ đang được phát triển.").waitFor();
    }
    await page.getByRole("button", { name: "Đăng xuất" }).click();
    await page.waitForURL(origin + "/login");
    await page.getByLabel("Mật khẩu").waitFor();
    assert.equal(await page.getByLabel("Mật khẩu").inputValue(), "");
    console.log(login, "logout OK");
    if (login === "dan01") {
      await page.getByLabel("Tên đăng nhập").fill(login);
      await page.getByLabel("Mật khẩu").fill(credentials[login]);
      await page.getByRole("button", { name: "Đăng nhập" }).click();
      await page.waitForURL(origin + "/");
      await page.getByText(login, { exact: true }).waitFor();
      await page.clock.fastForward(901000);
      await page.waitForURL(origin + "/login");
      console.log(login, "redirect after advancing browser clock 901s");
    }
    await page.close();
  }
} finally {
  await browser.close();
}
