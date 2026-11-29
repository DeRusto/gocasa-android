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

async function serve(t) {
  const server = createServer((request, response) => {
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

  async function loadUnpacked() {
    const devtools = await context.browser().newBrowserCDPSession();
    assert.equal((await devtools.send("Extensions.loadUnpacked", { path: unpacked })).id, id);
    await devtools.detach();
  }
  return {
    async launch({ camera = false } = {}) {
      context = await chromium.launchPersistentContext(profile, {
        channel: "chromium",
        ignoreDefaultArgs: ["--disable-extensions"],
        args: [
          "--enable-unsafe-extension-debugging",
          ...(camera ? ["--use-fake-device-for-media-stream", "--use-fake-ui-for-media-stream"] : []),
        ],
      });
      await loadUnpacked();
      const worker = context.serviceWorkers()[0] ?? await context.waitForEvent("serviceworker", { timeout: 5000 });
      assert.equal(new URL(worker.url()).hostname, id);
      return { context, worker };
    },
    async update(version) {
      manifest.version = version;
      await writeFile(manifestPath, JSON.stringify(manifest));
      await loadUnpacked();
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

test("An unpacked extension update refreshes the Bridge on the open Wall", async (t) => {
  const origin = await serve(t);
  const fixture = await extensionFixture(t, origin);
  const { context } = await fixture.launch();
  const setup = await context.newPage();
  await setup.goto(`chrome-extension://${id}/test-setup.html`);
  await setup.evaluate((serverUrl) => chrome.storage.local.set({ serverUrl }), `${origin}/today`);
  const opened = context.waitForEvent("page");
  assert.equal(await setup.evaluate(() => chrome.runtime.sendMessage({ type: "openWall" })), true);
  const wall = await opened;
  await wall.waitForLoadState();
  assert.deepEqual(await wall.evaluate(() => window.bridgeAtLoad), {
    build: "extension",
    version: "0.0.0",
  });

  await fixture.update("0.1.0");
  await wall.waitForFunction(() => window.bridgeAtLoad?.version === "0.1.0", null, { timeout: 5000 });
  assert.equal(await wall.evaluate(() => window.bridgeAtLoad.build), "extension");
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
  await wall.waitForFunction(() => window.wallMessage?.type === "wake", null, { timeout: 10000 });
  assert.deepEqual(await worker.evaluate(() => wakeCalls), ["activity reported", "wake sent"]);

  await sendState(false);
  await expect(async () => {
    assert.equal((await cameraDocuments()).length, 0);
    assert.deepEqual(await status(), { cameraWakeStatus: "off" });
  });
});
