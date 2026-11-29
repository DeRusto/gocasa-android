import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";
import { runInNewContext } from "node:vm";

test("The startup listener requests a full-screen Wall at the saved URL", { timeout: 1000 }, async () => {
  const worker = await readFile(new URL("../extension/service-worker.js", import.meta.url), "utf8");
  const serverUrl = "http://192.168.1.20:8080/today";
  let onStartup;
  let opened;
  const wallReady = new Promise((resolve) => {
    const event = { addListener() {} };
    runInNewContext(worker, {
      URL,
      console,
      chrome: {
        alarms: {
          onAlarm: event,
          async get() { return {}; },
        },
        runtime: {
          getURL(path) { return `chrome-extension://test/${path}`; },
          async getContexts() { return []; },
          onStartup: { addListener(listener) { onStartup = listener; } },
          onInstalled: event,
          onMessage: event,
        },
        storage: {
          local: {
            async get() { return { serverUrl }; },
            async remove() {},
            async set(values) { if (values.wall) resolve(opened); },
          },
          session: { async remove() {} },
          onChanged: event,
        },
        scripting: {
          async getRegisteredContentScripts() { return []; },
          async registerContentScripts() {},
        },
        permissions: { async contains() { return true; } },
        tabs: { onRemoved: event, onUpdated: event },
        windows: {
          async create({ url, type }) {
            opened = { url, type };
            return { id: 1, tabs: [{ id: 2 }] };
          },
          async update(id, { state }) {
            opened = { ...opened, id, state };
          },
        },
        power: { requestKeepAwake() {} },
      },
    });
  });

  onStartup();
  assert.deepEqual(await wallReady, { url: serverUrl, type: "popup", id: 1, state: "fullscreen" });
});
