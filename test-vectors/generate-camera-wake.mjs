// Writes camera-wake.json, the Camera wake test vectors both builds' test suites run.
//
// Run from the repo root: node test-vectors/generate-camera-wake.mjs
//
// Every expected score below is worked out by hand from how its frames are built, never by
// running a detector, so the vectors stay an independent check on both implementations.
import { writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";

const WIDTH = 64;
const HEIGHT = 48;

function fill(value) {
  return new Uint8Array(WIDTH * HEIGHT).fill(value);
}

// Rows 0-23 at `top`, rows 24-47 at `bottom`.
function halves(top, bottom) {
  const frame = fill(bottom);
  frame.fill(top, 0, (WIDTH * HEIGHT) / 2);
  return frame;
}

// Pixel i is (i * 37) % 256. 37 and 256 share no factor, so each run of 256 pixels holds every
// value v = 0-255 once, and 3072 pixels are 12 such runs. Against black the score is the mean
// of v, 127.5; against gray100 it is the mean of |v - 100|, (5050 + 12090) / 256 = 66.953125.
function ramp() {
  return Uint8Array.from({ length: WIDTH * HEIGHT }, (_, i) => (i * 37) % 256);
}

const frames = {
  black: fill(0),
  gray100: fill(100),
  gray112: fill(112),
  gray200: fill(200),
  white: fill(255),
  // Against gray100: half the pixels change by 24, so the score is exactly 12.
  topHalf124: halves(124, 100),
  // Against gray100: half the pixels change by 23, so the score is 11.5.
  topHalf123: halves(123, 100),
  ramp: ramp(),
};

// Each case starts a fresh detector with the camera started at t = 0 ms. A step is one frame
// arriving at `t` ms; `score` is null for the first frame, which has nothing to compare with.
const cases = [
  {
    name: "the first frame has no score and never wakes",
    steps: [{ t: 4000, frame: "white", score: null, wake: false }],
  },
  {
    name: "a still picture scores 0",
    steps: [
      { t: 3000, frame: "gray100", score: null, wake: false },
      { t: 3500, frame: "gray100", score: 0, wake: false },
      { t: 4000, frame: "gray100", score: 0, wake: false },
    ],
  },
  {
    name: "a uniform change scores its size",
    steps: [
      { t: 0, frame: "gray100", score: null, wake: false },
      { t: 500, frame: "gray112", score: 12, wake: false },
      { t: 1000, frame: "gray100", score: 12, wake: false },
    ],
  },
  {
    name: "brightness is 0-255, not a signed byte",
    steps: [
      { t: 0, frame: "black", score: null, wake: false },
      { t: 500, frame: "gray200", score: 200, wake: false },
      { t: 1000, frame: "white", score: 55, wake: false },
    ],
  },
  {
    name: "the score is the average change over every pixel",
    steps: [
      { t: 0, frame: "black", score: null, wake: false },
      { t: 500, frame: "ramp", score: 127.5, wake: false },
      { t: 1000, frame: "gray100", score: 66.953125, wake: false },
    ],
  },
  {
    name: "no wake in the first 3 s after the camera starts, then a wake at 3 s",
    steps: [
      { t: 0, frame: "black", score: null, wake: false },
      { t: 500, frame: "white", score: 255, wake: false },
      { t: 1000, frame: "black", score: 255, wake: false },
      { t: 1500, frame: "white", score: 255, wake: false },
      { t: 2000, frame: "black", score: 255, wake: false },
      { t: 2500, frame: "white", score: 255, wake: false },
      { t: 2999, frame: "black", score: 255, wake: false },
      { t: 3000, frame: "white", score: 255, wake: true },
    ],
  },
  {
    name: "a score equal to the Wake sensitivity wakes",
    steps: [
      { t: 3000, frame: "gray100", score: null, wake: false },
      { t: 3500, frame: "topHalf124", score: 12, wake: true },
    ],
  },
  {
    name: "a score just under the Wake sensitivity does not wake",
    steps: [
      { t: 3000, frame: "gray100", score: null, wake: false },
      { t: 3500, frame: "topHalf123", score: 11.5, wake: false },
      { t: 4000, frame: "gray100", score: 11.5, wake: false },
    ],
  },
  {
    name: "at most one wake every 5 s",
    steps: [
      { t: 3000, frame: "black", score: null, wake: false },
      { t: 3500, frame: "white", score: 255, wake: true },
      { t: 4000, frame: "black", score: 255, wake: false },
      { t: 5500, frame: "white", score: 255, wake: false },
      { t: 8000, frame: "black", score: 255, wake: false },
      { t: 8499, frame: "white", score: 255, wake: false },
      { t: 8500, frame: "black", score: 255, wake: true },
      { t: 9000, frame: "white", score: 255, wake: false },
    ],
  },
  {
    name: "a quiet frame between wakes does not restart the 5 s",
    steps: [
      { t: 3000, frame: "black", score: null, wake: false },
      { t: 3500, frame: "white", score: 255, wake: true },
      { t: 6000, frame: "white", score: 0, wake: false },
      { t: 8500, frame: "black", score: 255, wake: true },
    ],
  },
  {
    name: "a higher Wake sensitivity needs more change",
    wakeSensitivity: 30,
    steps: [
      { t: 3000, frame: "gray100", score: null, wake: false },
      { t: 3500, frame: "topHalf124", score: 12, wake: false },
      { t: 4000, frame: "black", score: 112, wake: true },
    ],
  },
  {
    name: "a lower Wake sensitivity wakes on less change",
    wakeSensitivity: 5,
    steps: [
      { t: 3000, frame: "gray100", score: null, wake: false },
      { t: 3500, frame: "topHalf123", score: 11.5, wake: true },
    ],
  },
];

export function buildCameraWakeVectors() {
  return {
    about:
      "Camera wake test vectors, shared by the APK build's and the Extension build's tests. " +
      "Generated by generate-camera-wake.mjs; edit that, not this file.",
    width: WIDTH,
    height: HEIGHT,
    defaultWakeSensitivity: 12,
    frameEncoding: "base64 of width*height brightness bytes (0-255), row by row",
    frames: Object.fromEntries(
      Object.entries(frames).map(([name, pixels]) => [name, Buffer.from(pixels).toString("base64")]),
    ),
    cases,
  };
}

export const vectorsPath = fileURLToPath(new URL("camera-wake.json", import.meta.url));

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  await writeFile(vectorsPath, JSON.stringify(buildCameraWakeVectors(), null, 2) + "\n");
}
