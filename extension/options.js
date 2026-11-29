import { DEFAULT_WAKE_SENSITIVITY } from "./camera-wake.js";

const $ = (id) => document.getElementById(id);
const state = await chrome.storage.local.get([
  "setupStep", "serverUrl", "rebootNoteSeen", "setupComplete",
  "wakeSensitivity", "cameraWakeStatus", "latestRelease",
]);
const manifest = chrome.runtime.getManifest();
$("version").textContent = manifest.version_name?.replace(/^v/, "") || manifest.version;
const cameraPermission = await navigator.permissions.query({ name: "camera" });
let changingServer = false;
let scorePort;

function showCameraStatus() {
  const granted = cameraPermission.state === "granted";
  $("camera-status").textContent = granted ? "Allowed" : "Access needed";
  $("camera-permission").textContent = granted ? "Camera access is allowed." :
    cameraPermission.state === "denied" ? "Camera access is blocked. Allow it in Chrome’s site settings, then try again." :
      "Allow access to use Camera wake, or skip this step.";
  $("allow-camera").hidden = granted;
  $("continue-camera").textContent = granted ? "Continue" : "Skip for now";
}

async function showServerStatus() {
  const serverUrl = state.serverUrl;
  let status = "Not connected";
  if (serverUrl) {
    const url = new URL(serverUrl);
    const granted = await chrome.permissions.contains({ origins: [`${url.origin}/*`] });
    status = granted ? url.host : "Access needed";
  }
  $("server-status").textContent = status;
}

function renderPage() {
  const step = state.setupStep;
  $("page-title").textContent = step ? "First-run setup" : "Display settings";
  $("setup").hidden = !step;
  $("settings").hidden = Boolean(step) || changingServer;
  $("welcome-step").hidden = step !== "welcome";
  $("server").hidden = step !== "server" && !changingServer;
  $("cancel-server").hidden = !changingServer;
  $("reboot-step").hidden = step !== "reboot";
  $("done-step").hidden = step !== "done";
  $("camera").hidden = Boolean(step && step !== "camera") || changingServer;
  $("continue-camera").hidden = step !== "camera";
  if (step) $("setup").append($("server"), $("camera"));
  else {
    $("camera-slot").append($("camera"));
    $("settings").after($("server"));
  }
  $("welcome-status").textContent = state.setupComplete ? "Complete" : "Pending";
  $("reboot-status").textContent = state.rebootNoteSeen ? "Read" : "Pending";
  $("done-status").textContent = state.setupComplete ? "Complete" : "Pending";
  showCameraStatus();
  void showServerStatus();
}

async function advance(setupStep, values = {}) {
  const next = { ...values, setupStep };
  await chrome.storage.local.set(next);
  Object.assign(state, next);
  renderPage();
  $("setup").querySelector("section:not([hidden]) h2")?.focus();
}

function jumpToSection() {
  if (state.setupStep || changingServer) return;
  const section = location.hash.slice(1);
  if (section === "camera" || section === "updates") {
    $(`${section}-heading`).focus();
    $(section).scrollIntoView({ block: "start" });
  }
}

function showUpdate(latestRelease) {
  $("update-steps").hidden = !latestRelease;
  if (latestRelease) {
    $("release-link").href = `https://github.com/DeRusto/gocasa-android/releases/tag/${latestRelease}`;
    $("update-status").textContent = `Version ${latestRelease.slice(1)} is available.`;
  } else {
    $("update-status").textContent = "";
  }
}

function connectScore() {
  const running = state.cameraWakeStatus === "running";
  $("camera-health").textContent = state.cameraWakeStatus === "no-frames" ? "Camera isn't sending frames" : "";
  if (!running) {
    scorePort?.disconnect();
    scorePort = undefined;
    $("score").value = 0;
    $("score-value").textContent = "Waiting for Camera wake";
    return;
  }
  if (scorePort) return;
  const port = chrome.runtime.connect({ name: "camera-score" });
  scorePort = port;
  port.onMessage.addListener((score) => {
    $("score").value = score;
    $("score-value").textContent = score.toFixed(1);
  });
  port.onDisconnect.addListener(() => {
    if (scorePort === port) scorePort = undefined;
  });
}

$("begin").addEventListener("click", () => advance("server"));
$("continue-camera").addEventListener("click", () => advance("reboot"));
$("acknowledge").addEventListener("click", () => advance("done", { rebootNoteSeen: true }));
$("finish").addEventListener("click", async () => {
  $("finish").disabled = true;
  try {
    if (!await chrome.runtime.sendMessage({ type: "openWall" })) throw new Error();
    await chrome.storage.local.set({ setupComplete: true, setupStep: null });
    Object.assign(state, { setupComplete: true, setupStep: null });
    history.replaceState(null, "", location.pathname);
    renderPage();
  } catch {
    $("finish-error").textContent = "Couldn't open the Wall display. Check the server address and access.";
  } finally {
    $("finish").disabled = false;
  }
});

$("allow-camera").addEventListener("click", async () => {
  const button = $("allow-camera");
  button.disabled = true;
  try {
    const stream = await navigator.mediaDevices.getUserMedia({
      audio: false, video: { facingMode: { ideal: "user" } },
    });
    stream.getTracks().forEach((track) => track.stop());
    if (state.setupStep === "camera") await advance("reboot");
    else showCameraStatus();
  } catch {
    showCameraStatus();
    $("camera-permission").append(" Camera access couldn't be opened.");
  } finally {
    button.disabled = false;
  }
});

$("change-server").addEventListener("click", () => {
  changingServer = true;
  $("server-address").value = state.serverUrl ?? "";
  $("server-error").textContent = "";
  renderPage();
  $("server-address").focus();
});
$("cancel-server").addEventListener("click", () => {
  changingServer = false;
  renderPage();
  $("change-server").focus();
});

const sensitivity = $("sensitivity");
sensitivity.value = state.wakeSensitivity ?? DEFAULT_WAKE_SENSITIVITY;
$("sensitivity-value").value = sensitivity.value;
sensitivity.addEventListener("input", () => { $("sensitivity-value").value = sensitivity.value; });
sensitivity.addEventListener("change", () => chrome.storage.local.set({ wakeSensitivity: sensitivity.valueAsNumber }));

$("check").addEventListener("click", async () => {
  $("check").disabled = true;
  $("update-status").textContent = "Checking for updates…";
  try {
    const result = await chrome.runtime.sendMessage({ type: "checkForUpdate" });
    if (result.error) $("update-status").textContent = result.error;
    else if (result.latestRelease) showUpdate(result.latestRelease);
    else {
      showUpdate(null);
      $("update-status").textContent = "You're up to date.";
    }
  } catch {
    $("update-status").textContent = "Couldn't check for updates. Try again later.";
  } finally {
    $("check").disabled = false;
  }
});
$("reload").addEventListener("click", () => chrome.runtime.reload());

chrome.storage.onChanged.addListener((changes, area) => {
  if (area !== "local") return;
  if (changes.latestRelease) showUpdate(changes.latestRelease.newValue);
  if (changes.cameraWakeStatus) {
    state.cameraWakeStatus = changes.cameraWakeStatus.newValue;
    connectScore();
  }
});
chrome.permissions.onAdded.addListener(showServerStatus);
chrome.permissions.onRemoved.addListener(showServerStatus);
cameraPermission.addEventListener("change", showCameraStatus);
window.addEventListener("hashchange", jumpToSection);
window.addEventListener("focus", connectScore);
renderPage();
showUpdate(state.latestRelease);
connectScore();
jumpToSection();
