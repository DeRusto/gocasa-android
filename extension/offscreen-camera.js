import { CameraWakeDetector, DEFAULT_WAKE_SENSITIVITY, FRAME_HEIGHT, FRAME_WIDTH } from "./camera-wake.js";

const SAMPLE_MS = 500;
const NO_FRAMES_MS = 10_000;
const RETRY_MS = [30_000, 60_000, 300_000];

const video = document.createElement("video");
video.muted = true;
const canvas = new OffscreenCanvas(FRAME_WIDTH, FRAME_HEIGHT);
const pixels = canvas.getContext("2d", { willReadFrequently: true });
const brightness = new Uint8Array(FRAME_WIDTH * FRAME_HEIGHT);

let permission;
let cameraDocumentId;
let wakeSensitivity = DEFAULT_WAKE_SENSITIVITY;
let attempt;
let retryTimer;
let failures = 0;

function send(message) {
  chrome.runtime.sendMessage({ ...message, cameraDocumentId }).catch((error) => console.error("Camera wake:", error));
}

function setStatus(status) {
  send({ type: "cameraWakeStatus", status });
}

function release() {
  clearTimeout(retryTimer);
  retryTimer = undefined;
  if (!attempt) return;

  clearInterval(attempt.sampleTimer);
  clearTimeout(attempt.watchdog);
  video.srcObject?.getTracks().forEach((track) => track.stop());
  video.srcObject = null;
  attempt = undefined;
}

function retry(current) {
  if (attempt !== current) return;
  release();
  setStatus("no-frames");
  const wait = RETRY_MS[Math.min(failures, RETRY_MS.length - 1)];
  failures++;
  retryTimer = setTimeout(() => {
    retryTimer = undefined;
    startCamera();
  }, wait);
}

function sample(current) {
  const track = video.srcObject.getVideoTracks()[0];
  const frameCount = video.getVideoPlaybackQuality().totalVideoFrames;
  if (track.muted || track.readyState !== "live" || video.readyState < 2 || frameCount === current.frameCount) {
    return;
  }
  current.frameCount = frameCount;
  clearTimeout(current.watchdog);
  current.watchdog = setTimeout(() => retry(current), NO_FRAMES_MS);
  if (!current.detector) {
    failures = 0;
    current.detector = new CameraWakeDetector({ cameraStartedAt: performance.now() });
    setStatus("running");
  }

  pixels.drawImage(video, 0, 0, FRAME_WIDTH, FRAME_HEIGHT);
  const rgba = pixels.getImageData(0, 0, FRAME_WIDTH, FRAME_HEIGHT).data;
  for (let i = 0; i < brightness.length; i++) {
    const offset = i * 4;
    brightness[i] = Math.round(0.299 * rgba[offset] + 0.587 * rgba[offset + 1] + 0.114 * rgba[offset + 2]);
  }

  current.detector.wakeSensitivity = wakeSensitivity;
  const { score, wake } = current.detector.onFrame(brightness, performance.now());
  if (score !== null && scorePorts.size) {
    for (const port of scorePorts) port.postMessage(score);
  }
  if (wake) send({ type: "cameraWakeMotion" });
}

async function startCamera() {
  if (attempt || retryTimer !== undefined) return;
  if (permission.state !== "granted") {
    setStatus("permission-required");
    return;
  }

  const current = { frameCount: 0 };
  attempt = current;
  current.watchdog = setTimeout(() => retry(current), NO_FRAMES_MS);
  try {
    const stream = await navigator.mediaDevices.getUserMedia({
      audio: false,
      video: { facingMode: { ideal: "user" } },
    });
    if (attempt !== current) {
      stream.getTracks().forEach((track) => track.stop());
      return;
    }
    video.srcObject = stream;
    await video.play();
    if (attempt === current) current.sampleTimer = setInterval(() => sample(current), SAMPLE_MS);
  } catch (error) {
    if (attempt !== current) return;
    if (error.name === "NotAllowedError") {
      release();
      setStatus("permission-required");
      return;
    }
    retry(current);
  }
}

async function configure(message) {
  cameraDocumentId = message.cameraDocumentId;
  wakeSensitivity = Number.isFinite(message.wakeSensitivity) ? message.wakeSensitivity : DEFAULT_WAKE_SENSITIVITY;
  if (permission) return;

  permission = await navigator.permissions.query({ name: "camera" });
  permission.onchange = () => {
    release();
    failures = 0;
    startCamera();
  };
  startCamera();
}

chrome.runtime.onMessage.addListener((message, sender, reply) => {
  if (message?.type !== "configureCameraWake" || sender.tab ||
      sender.url !== chrome.runtime.getURL("service-worker.js")) return;
  configure(message).then(() => reply(true), () => reply(false));
  return true;
});

const scorePorts = new Set();
chrome.runtime.onConnect?.addListener((port) => {
  if (port.name !== "camera-score" ||
      port.sender.url?.split("#")[0] !== chrome.runtime.getURL("options.html")) return;
  scorePorts.add(port);
  port.onDisconnect.addListener(() => scorePorts.delete(port));
});
