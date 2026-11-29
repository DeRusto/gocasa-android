import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright";

const extensionDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../extension");

// Loads the extension folder the way Load unpacked does and checks Chromium starts its
// service worker.
test("extension folder loads unpacked and starts its service worker", async () => {
  const profileDir = await mkdtemp(path.join(tmpdir(), "gocasa-display-"));
  const context = await chromium.launchPersistentContext(profileDir, {
    channel: "chromium",
    args: [
      `--disable-extensions-except=${extensionDir}`,
      `--load-extension=${extensionDir}`,
    ],
  });
  try {
    const worker =
      context.serviceWorkers()[0] ?? (await context.waitForEvent("serviceworker"));
    const url = new URL(worker.url());
    assert.equal(url.protocol, "chrome-extension:");
    assert.equal(url.pathname, "/service-worker.js");

    const manifest = await worker.evaluate(() => chrome.runtime.getManifest());
    assert.equal(manifest.name, "GoCasa Display");
    assert.equal(manifest.version, "0.0.0");
  } finally {
    await context.close();
    await rm(profileDir, { recursive: true, force: true });
  }
});
