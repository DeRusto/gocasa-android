import assert from "node:assert/strict";
import { test } from "node:test";

test("Camera wake releases a stalled stream and retries after 30 s, 1 min, then every 5 min", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout", "setInterval"] });

  let onMessage;
  const tracks = [];
  const statuses = [];
  const video = { readyState: 2, play: async () => {}, getVideoPlaybackQuality: () => ({ totalVideoFrames: 0 }) };
  const workerUrl = "chrome-extension://test/service-worker.js";
  const platform = {
    document: { createElement: () => video },
    OffscreenCanvas: class { getContext() { return {}; } },
    navigator: {
      permissions: { query: async () => ({ state: "granted" }) },
      mediaDevices: {
        async getUserMedia() {
          const track = {
            readyState: "live",
            stop() { this.readyState = "ended"; },
          };
          tracks.push(track);
          return { getTracks: () => [track], getVideoTracks: () => [track] };
        },
      },
    },
    chrome: {
      runtime: {
        getURL: () => workerUrl,
        onMessage: { addListener(listener) { onMessage = listener; } },
        async sendMessage({ status }) { statuses.push(status); },
      },
    },
  };

  for (const [key, value] of Object.entries(platform)) {
    const original = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { configurable: true, value });
    t.after(() => {
      if (original) Object.defineProperty(globalThis, key, original);
      else delete globalThis[key];
    });
  }
  await import("../extension/offscreen-camera.js");
  await new Promise((reply) => onMessage(
    { type: "configureCameraWake", cameraDocumentId: "camera" }, { url: workerUrl }, reply,
  ));

  for (const [index, wait] of [30_000, 60_000, 300_000, 300_000].entries()) {
    await Promise.resolve();
    const track = tracks[index];
    t.mock.timers.tick(9_999);
    assert.equal(track.readyState, "live");
    t.mock.timers.tick(1);
    assert.equal(track.readyState, "ended");
    assert.equal(video.srcObject, null);
    assert.equal(statuses[index], "no-frames");

    t.mock.timers.tick(wait - 1);
    assert.equal(tracks.length, index + 1);
    t.mock.timers.tick(1);
    assert.equal(tracks.length, index + 2);
  }
});
