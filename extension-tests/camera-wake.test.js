import { test } from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import {
  CameraWakeDetector,
  DEFAULT_WAKE_SENSITIVITY,
  FRAME_HEIGHT,
  FRAME_WIDTH,
  frameScore,
} from "../extension/camera-wake.js";
import {
  buildCameraWakeVectors,
  vectorsPath,
} from "../test-vectors/generate-camera-wake.mjs";

const vectors = JSON.parse(await readFile(vectorsPath, "utf8"));
const frames = Object.fromEntries(
  Object.entries(vectors.frames).map(([name, base64]) => [
    name,
    new Uint8Array(Buffer.from(base64, "base64")),
  ]),
);

test("the shared vectors file matches its generator", () => {
  assert.deepEqual(vectors, buildCameraWakeVectors());
});

test("frame size and default Wake sensitivity match the shared vectors", () => {
  assert.equal(FRAME_WIDTH, vectors.width);
  assert.equal(FRAME_HEIGHT, vectors.height);
  assert.equal(DEFAULT_WAKE_SENSITIVITY, vectors.defaultWakeSensitivity);
});

for (const vectorCase of vectors.cases) {
  test(`shared vector: ${vectorCase.name}`, () => {
    const detector = new CameraWakeDetector({
      cameraStartedAt: 0,
      ...(vectorCase.wakeSensitivity === undefined
        ? {}
        : { wakeSensitivity: vectorCase.wakeSensitivity }),
    });
    for (const step of vectorCase.steps) {
      const result = detector.onFrame(frames[step.frame], step.t);
      const where = `frame "${step.frame}" at ${step.t} ms`;
      if (step.score === null) {
        assert.equal(result.score, null, `score of ${where}`);
      } else {
        assert.ok(
          Math.abs(result.score - step.score) < 1e-9,
          `score of ${where}: expected ${step.score}, got ${result.score}`,
        );
      }
      assert.equal(result.wake, step.wake, `wake on ${where}`);
    }
  });
}

test("Wake sensitivity can change while the camera runs", () => {
  const detector = new CameraWakeDetector({ cameraStartedAt: 0, wakeSensitivity: 30 });
  detector.onFrame(frames.gray100, 3000);
  assert.equal(detector.onFrame(frames.topHalf124, 3500).wake, false);
  detector.wakeSensitivity = 12;
  assert.equal(detector.onFrame(frames.gray100, 4000).wake, true);
});

test("a frame of the wrong size is refused", () => {
  assert.throws(() => frameScore(new Uint8Array(10), new Uint8Array(10)), RangeError);
  const detector = new CameraWakeDetector({ cameraStartedAt: 0 });
  assert.throws(() => detector.onFrame(new Uint8Array(FRAME_WIDTH * FRAME_HEIGHT + 1), 0), RangeError);
});
