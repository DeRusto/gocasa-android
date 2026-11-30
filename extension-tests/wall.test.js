import assert from "node:assert/strict";
import { once } from "node:events";
import { cp, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { createServer } from "node:http";
import { networkInterfaces, tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import { setTimeout as delay } from "node:timers/promises";
import { chromium } from "playwright";

const id = "lbplhkdmddnocngkojhlonpegcadgocp";
const extensionDir = fileURLToPath(new URL("../extension", import.meta.url));
const host = Object.values(networkInterfaces()).flat()
  .find((address) => address.family === "IPv4" && !address.internal)?.address ?? "127.0.0.1";

async function expect(assertion) {
  const deadline = Date.now() + 5000;
  for (;;) {
    try {
      await assertion();
      return;
    } catch (error) {
      if (!(error instanceof assert.AssertionError) || Date.now() >= deadline) throw error;
      await delay(50);
    }
  }
}

async function serve(t, health = () => 200) {
  const server = createServer((request, response) => {
    if (request.url === "/healthz") {
      const status = health();
      response.writeHead(status, { "Content-Type": "text/plain" });
      response.end(status === 200 ? "ok\n" : "db unavailable\n");
      return;
    }
    response.writeHead(200, { "Content-Type": "text/html" });
    response.end(`<!doctype html><title>GoCasa Wall test page</title>
      <script>
        // Like GoCasa, read the Bridge and version in the first page script.
        window.bridgeAtLoad = window.gocasaDisplay &&
          { build: gocasaDisplay.build, version: gocasaDisplay.version };
        if (window.gocasaDisplay) {
          gocasaDisplay.onmessage = (message) => window.wallMessage = message;
          gocasaDisplay.send({type: "state", screen: "night-black", cameraWake: false});
        }
      </script><h1>GoCasa Wall test page</h1>`);
  }).listen(0, host);
  await once(server, "listening");
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  return `http://${host}:${server.address().port}`;
}

async function extensionFixture(t, origin) {
  const directory = await mkdtemp(path.join(tmpdir(), "gocasa-wall-"));
  let context;
  t.after(async () => {
    try {
      await context?.close();
    } finally {
      await rm(directory, { recursive: true, force: true });
    }
  });
  const unpacked = path.join(directory, "extension");
  const profile = path.join(directory, "profile");
  await cp(extensionDir, unpacked, { recursive: true });
  const manifestPath = path.join(unpacked, "manifest.json");
  const manifest = JSON.parse(await readFile(manifestPath, "utf8"));
  assert.deepEqual(manifest.optional_host_permissions, ["http://*/*", "https://*/*"]);
  assert.equal(manifest.host_permissions, undefined);
  // Give the test build the grant that First-run setup will request. Grant the
  // whole host so the second-port check exercises registration, not permissions.
  manifest.host_permissions = [`http://${new URL(origin).hostname}/*`];
  await writeFile(manifestPath, JSON.stringify(manifest));
  await writeFile(path.join(unpacked, "test-setup.html"), "<title>Test setup</title>");

  return {
    async launch({ camera = false, autoGrant = camera } = {}) {
      context = await chromium.launchPersistentContext(profile, {
        channel: "chromium",
        ignoreDefaultArgs: ["--disable-extensions"],
        args: [
          `--disable-extensions-except=${unpacked}`,
          `--load-extension=${unpacked}`,
          ...(camera ? ["--use-fake-device-for-media-stream"] : []),
          ...(autoGrant ? ["--use-fake-ui-for-media-stream"] : []),
        ],
      });
      const worker = context.serviceWorkers()[0] ?? await context.waitForEvent("serviceworker", { timeout: 5000 });
      assert.equal(new URL(worker.url()).hostname, id);
      const setupUrl = `chrome-extension://${id}/options.html#setup`;
      let setup;
      await expect(() => {
        setup = context.pages().find((page) => page.url() === setupUrl);
        assert.ok(setup);
      });
      await setup.getByRole("heading", { name: "Welcome" }).waitFor({ timeout: 5000 });
      return { context, worker, setup };
    },
    async replaceManifest(version) {
      manifest.version = version;
      await writeFile(manifestPath, JSON.stringify(manifest));
    },
  };
}

test("Wall requests full screen and relays state only from its designated HTTP tab", async (t) => {
  const origin = await serve(t);
  const otherOrigin = await serve(t);
  const fixture = await extensionFixture(t, origin);
  const { context, worker } = await fixture.launch();
  await worker.evaluate(() => {
    // Record calls Chromium exposes through a write-only API and let them run.
    globalThis.powerCalls = [];
    globalThis.windowUpdates = [];
    const updateWindow = chrome.windows.update;
    chrome.windows.update = (id, options) => {
      windowUpdates.push({ id, ...options });
      return updateWindow(id, options);
    };
    const requestKeepAwake = chrome.power.requestKeepAwake;
    chrome.power.requestKeepAwake = (level) => {
      powerCalls.push(level);
      requestKeepAwake(level);
    };
  });

  const setup = await context.newPage();
  await setup.goto(`chrome-extension://${id}/test-setup.html`);
  await setup.evaluate((serverUrl) => chrome.storage.local.set({ serverUrl }), `${origin}/today`);
  const opened = context.waitForEvent("page");
  assert.equal(await setup.evaluate(() => chrome.runtime.sendMessage({ type: "openWall" })), true);
  const wall = await opened;
  await wall.waitForLoadState();
  assert.equal(wall.url(), `${origin}/today`);
  assert.deepEqual(await wall.evaluate(() => window.bridgeAtLoad), {
    build: "extension",
    version: "0.0.0",
  });

  const windows = await worker.evaluate(() => chrome.windows.getAll({ populate: true }));
  const wallWindow = windows.find(({ tabs }) => tabs.some(({ url }) => url === `${origin}/today`));
  assert.equal(wallWindow?.type, "popup");
  assert.deepEqual(await worker.evaluate(() => globalThis.windowUpdates), [
    { id: wallWindow.id, state: "fullscreen" },
  ]);
  const other = await context.newPage();
  await other.goto(otherOrigin);
  assert.equal(await other.evaluate(() => typeof window.gocasaDisplay), "undefined");
  const regularTab = await context.newPage();
  await regularTab.goto(origin);

  const powerCalls = () => worker.evaluate(() => globalThis.powerCalls);
  await expect(async () => assert.deepEqual(await powerCalls(), ["display", "system"]));
  for (const screen of ["night-dim", "awake", "screensaver"]) {
    await wall.evaluate((screen) => gocasaDisplay.send({ type: "state", screen, cameraWake: false }), screen);
  }
  await wall.evaluate(() => {
    gocasaDisplay.send({ type: "unknown", screen: "night-black" });
    gocasaDisplay.send({ type: "state", screen: "unknown" });
    gocasaDisplay.send({ type: "state", screen: "night-dim" });
  });
  await expect(async () => assert.deepEqual(
    await powerCalls(), ["display", "system", "display", "display", "display", "display"],
  ));

  await worker.evaluate((tabId) => chrome.tabs.sendMessage(tabId, { type: "wake" }), wallWindow.tabs[0].id);
  await expect(async () => assert.deepEqual(await wall.evaluate(() => window.wallMessage), { type: "wake" }));
});

test("Reload now refreshes the Bridge on the open Wall and keeps stored settings", async (t) => {
  const origin = await serve(t);
  const fixture = await extensionFixture(t, origin);
  const { context, worker, setup: settings } = await fixture.launch();
  await worker.evaluate(() => checkForUpdate());
  await settings.evaluate(async (serverUrl) => {
    await chrome.storage.local.set({ serverUrl, setupStep: null, wakeSensitivity: 24, latestRelease: "v0.1.0" });
  }, `${origin}/today`);
  await settings.reload();
  const opened = context.waitForEvent("page");
  assert.equal(await settings.evaluate(() => chrome.runtime.sendMessage({ type: "openWall" })), true);
  const wall = await opened;
  await wall.waitForLoadState();
  assert.deepEqual(await wall.evaluate(() => window.bridgeAtLoad), {
    build: "extension",
    version: "0.0.0",
  });

  const extensionsPage = await context.newPage();
  await extensionsPage.goto("chrome://extensions/");
  await extensionsPage.getByRole("switch", { name: "Developer mode" }).click();
  await extensionsPage.close();
  await fixture.replaceManifest("0.1.0");
  await settings.getByRole("button", { name: "Reload now" }).click({ timeout: 5000 });
  await wall.waitForFunction(() => window.bridgeAtLoad?.version === "0.1.0", null, { timeout: 5000 });
  assert.equal(await wall.evaluate(() => window.bridgeAtLoad.build), "extension");

  const reloaded = await context.newPage();
  await reloaded.goto(`chrome-extension://${id}/options.html`);
  await reloaded.getByText("0.1.0", { exact: true }).waitFor({ timeout: 5000 });
  assert.equal(await reloaded.getByRole("slider").inputValue(), "24");
  assert.equal(await reloaded.locator("#server-status").textContent(), new URL(origin).host);
});

test("Camera wake captures offscreen, reports activity before waking the Wall, and releases on disable", async (t) => {
  const origin = await serve(t);
  const fixture = await extensionFixture(t, origin);
  const { context, worker } = await fixture.launch({ camera: true });
  await worker.evaluate(() => {
    globalThis.wakeCalls = [];
    // The ChromeOS power method is absent in desktop Chromium.
    chrome.power.reportActivity = async () => {
      await new Promise((resolve) => setTimeout(resolve, 50));
      wakeCalls.push("activity reported");
    };
    const sendMessage = chrome.tabs.sendMessage;
    chrome.tabs.sendMessage = (...args) => {
      if (args[1]?.type === "wake") wakeCalls.push("wake sent");
      return sendMessage(...args);
    };
  });

  const setup = await context.newPage();
  await setup.goto(`chrome-extension://${id}/test-setup.html`);
  await setup.evaluate(async (serverUrl) => {
    const stream = await navigator.mediaDevices.getUserMedia({ video: true });
    stream.getTracks().forEach((track) => track.stop());
    await chrome.storage.local.set({ serverUrl, wakeSensitivity: 0 });
  }, origin);
  const opened = context.waitForEvent("page");
  assert.equal(await setup.evaluate(() => chrome.runtime.sendMessage({ type: "openWall" })), true);
  const wall = await opened;
  await setup.close();

  const cameraDocuments = () => worker.evaluate(() => chrome.runtime.getContexts({
    contextTypes: ["OFFSCREEN_DOCUMENT"],
  }));
  const sendState = (cameraWake) => wall.evaluate((cameraWake) => {
    gocasaDisplay.send({ type: "state", screen: "night-black", cameraWake });
  }, cameraWake);
  await sendState(true);
  await expect(async () => assert.equal((await cameraDocuments()).length, 1));
  const status = () => worker.evaluate(() => chrome.storage.local.get("cameraWakeStatus"));
  await expect(async () => assert.deepEqual(await status(), { cameraWakeStatus: "running" }));
  const settings = await context.newPage();
  await settings.goto(`chrome-extension://${id}/options.html`);
  await settings.evaluate(() => chrome.storage.local.set({ setupStep: null }));
  await settings.reload();
  await settings.waitForFunction(() => /^\d+\.\d$/.test(document.getElementById("score-value").textContent),
    null, { timeout: 10_000 });
  await wall.waitForFunction(() => window.wallMessage?.type === "wake", null, { timeout: 10000 });
  assert.deepEqual(await worker.evaluate(() => wakeCalls), ["activity reported", "wake sent"]);

  await sendState(false);
  await settings.getByText("Waiting for Camera wake").waitFor({ timeout: 5000 });
  await expect(async () => {
    assert.equal((await cameraDocuments()).length, 0);
    assert.deepEqual(await status(), { cameraWakeStatus: "off" });
  });
});

test("A newer stable release opens Display settings from the Wall outside Night mode", async (t) => {
  const origin = await serve(t);
  const fixture = await extensionFixture(t, origin);
  const { context, worker, setup: settings } = await fixture.launch();
  await settings.evaluate(async (serverUrl) => {
    await chrome.storage.local.set({ serverUrl, setupStep: null });
  }, origin);
  await settings.reload();
  const opened = context.waitForEvent("page");
  assert.equal(await settings.evaluate(() => chrome.runtime.sendMessage({ type: "openWall" })), true);
  const wall = await opened;

  await worker.evaluate(() => checkForUpdate());
  await worker.evaluate(() => {
    const actualFetch = fetch;
    globalThis.fetch = (url, options) => url ===
      "https://api.github.com/repos/DeRusto/gocasa-android/releases/latest"
      ? Promise.resolve(Response.json({ tag_name: "v1.10.0", draft: false, prerelease: false }))
      : actualFetch(url, options);
  });
  await settings.getByRole("button", { name: "Check now" }).click({ timeout: 5000 });
  await settings.getByText("Version 1.10.0 is available.").waitFor({ timeout: 5000 });
  await settings.getByRole("button", { name: "Reload now" }).waitFor({ timeout: 5000 });
  assert.equal(await worker.evaluate(async () => (await chrome.alarms.get("check-for-update")).periodInMinutes), 1440);

  const badge = wall.getByRole("button", { name: "Display app update" });
  const sendScreen = (screen) => wall.evaluate((screen) => {
    gocasaDisplay.send({ type: "state", screen, cameraWake: false });
  }, screen);
  assert.equal(await badge.count(), 0);
  await sendScreen("awake");
  await badge.waitFor({ timeout: 5000 });
  await sendScreen("night-dim");
  await badge.waitFor({ state: "hidden", timeout: 5000 });
  await sendScreen("screensaver");
  await badge.click({ timeout: 5000 });
  await settings.waitForURL("**/options.html#updates", { timeout: 5000 });

  // Trigger the browser alarm without waiting a day.
  await worker.evaluate(async () => {
    globalThis.fetch = () => Promise.resolve(Response.json({ tag_name: "v1.11.0" }));
    await chrome.alarms.create("check-for-update", { when: Date.now() + 20 });
  });
  await settings.getByText("Version 1.11.0 is available.").waitFor({ timeout: 5000 });
});

test("A Wall request without a camera grant opens Display settings at Camera", async (t) => {
  const origin = await serve(t);
  const fixture = await extensionFixture(t, origin);
  const { context, setup: settings } = await fixture.launch({ camera: true, autoGrant: false });
  const settingsUrl = `chrome-extension://${id}/options.html`;
  await settings.evaluate(async (serverUrl) => {
    await chrome.storage.local.set({ serverUrl, setupStep: null });
  }, origin);
  await settings.reload();
  assert.equal(await settings.evaluate(() => chrome.runtime.sendMessage({ type: "openWall" })), true);
  let wall;
  await expect(() => {
    wall = context.pages().find((page) => page.url() === origin + "/");
    assert.ok(wall);
  });
  await wall.waitForFunction(() => window.gocasaDisplay, null, { timeout: 5000 });
  await wall.evaluate(() => gocasaDisplay.send({ type: "state", screen: "awake", cameraWake: true }));

  await expect(() => assert.ok(context.pages().some((page) => page.url() === settingsUrl + "#camera")));
  const cameraSettings = context.pages().find((page) => page.url() === settingsUrl + "#camera");
  await cameraSettings.getByRole("button", { name: "Allow camera" }).waitFor({ timeout: 5000 });
  assert.equal(await cameraSettings.evaluate(() => document.activeElement?.id), "camera-heading");
  await cameraSettings.getByRole("slider").fill("32");
  await expect(async () => assert.equal(await cameraSettings.evaluate(async () =>
    (await chrome.storage.local.get("wakeSensitivity")).wakeSensitivity), 32));
});

test("First-run setup checks the server, opens the Wall, and changing server moves the Bridge", async (t) => {
  let healthStatus = 503;
  const origin = await serve(t, () => healthStatus);
  const secondOrigin = await serve(t);
  const fixture = await extensionFixture(t, origin);
  const { context, setup } = await fixture.launch();
  const address = setup.getByRole("textbox", { name: "GoCasa server address" });
  const connect = setup.getByRole("button", { name: "Connect" });

  await setup.getByRole("button", { name: "Get started" }).click();
  await address.fill("ftp://invalid");
  await connect.click();
  await setup.getByText("Enter a GoCasa host", { exact: false }).waitFor({ timeout: 5000 });
  await address.fill(new URL(origin).host);
  await connect.click();
  await setup.getByText("Couldn't verify GoCasa at this address.", { exact: false }).waitFor({ timeout: 8000 });
  assert.equal(await setup.evaluate(async () => (await chrome.storage.local.get("serverUrl")).serverUrl), undefined);
  healthStatus = 200;
  await connect.click();

  await setup.getByRole("button", { name: "Skip for now" }).click({ timeout: 5000 });
  await setup.getByText("After a restart or power cut", { exact: false }).waitFor({ timeout: 5000 });
  await setup.getByRole("button", { name: "Continue" }).click();
  const opened = context.waitForEvent("page", { timeout: 5000 });
  await setup.getByRole("button", { name: "Open Wall display" }).click();
  const wall = await opened;
  await wall.waitForURL(origin + "/", { timeout: 5000 });
  await wall.waitForFunction(() => window.bridgeAtLoad?.build === "extension", null, { timeout: 5000 });

  await setup.getByRole("heading", { name: "Display settings", exact: true }).waitFor({ timeout: 5000 });
  assert.equal(await setup.locator("#camera-status").textContent(), "Access needed");
  await setup.getByRole("button", { name: "Change server" }).click();
  await address.fill(secondOrigin);
  const switched = context.waitForEvent("page", { timeout: 5000 });
  await connect.click();
  const newWall = await switched;
  await newWall.waitForURL(secondOrigin + "/", { timeout: 5000 });
  await newWall.waitForFunction(() => window.bridgeAtLoad?.build === "extension", null, { timeout: 5000 });
  await expect(() => assert.ok(wall.isClosed()));

  const previousServer = await context.newPage();
  await previousServer.goto(origin);
  assert.equal(await previousServer.evaluate(() => typeof window.gocasaDisplay), "undefined");
});
