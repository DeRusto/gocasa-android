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

function serverAccess(url) {
  const port = url.port || (url.protocol === "https:" ? "443" : "80");
  return { origins: [`${url.protocol}//${url.hostname}:${port}/*`] };
}

async function showServerStatus() {
  const serverUrl = state.serverUrl;
  let status = "Not connected";
  if (serverUrl) {
    const url = new URL(serverUrl);
    const granted = await chrome.permissions.contains(serverAccess(url));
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

function parseServerAddress(value) {
  const address = value.trim();
  const hasProtocol = address.includes("://");
  const url = new URL(hasProtocol ? address : `http://${address}`);
  if (!["http:", "https:"].includes(url.protocol) || url.username || url.password) {
    throw new Error("Invalid server address");
  }
  // Let a complete URL use its scheme’s default port. A bare host uses GoCasa’s port.
  if (!hasProtocol && !/:(\d+)$/.test(address.split(/[/?#]/)[0])) url.port = "8080";
  return url;
}

$("server-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const input = $("server-address");
  const error = $("server-error");
  let url;
  try {
    url = parseServerAddress(input.value);
  } catch {
    error.textContent = "Enter a GoCasa host, host and port, or an HTTP or HTTPS address.";
    input.focus();
    return;
  }

  const button = $("connect");
  button.disabled = true;
  $("cancel-server").disabled = true;
  error.textContent = "Waiting for access…";
  const access = serverAccess(url);
  const alreadyGranted = chrome.permissions.contains(access).catch(() => true);
  let granted = false;
  let saved = false;
  try {
    // Chrome requires the request to start inside the Connect gesture.
    granted = await chrome.permissions.request(access);
    if (!granted) {
      error.textContent = "Allow access to this server to connect the Wall display.";
      return;
    }

    error.textContent = "Checking the GoCasa server…";
    try {
      const response = await fetch(new URL("/healthz", url), {
        cache: "no-store", redirect: "error", signal: AbortSignal.timeout(5000),
      });
      if (!response.ok || (await response.text()).trim() !== "ok") throw new Error();
    } catch {
      error.textContent = "Couldn't verify GoCasa at this address. Check the address and try again.";
      return;
    }

    if (!await chrome.runtime.sendMessage({ type: "saveServer", serverUrl: url.href })) {
      throw new Error("Couldn't save the server");
    }
    saved = true;
    const previous = state.serverUrl && new URL(state.serverUrl);
    if (previous && previous.origin !== url.origin) {
      await chrome.permissions.remove(serverAccess(previous)).catch(() => {});
    }
    state.serverUrl = url.href;
    if (state.setupStep === "server") state.setupStep = "camera";
    changingServer = false;
    error.textContent = "";
    renderPage();
    if (state.setupStep === "camera") $("camera-heading").focus();
    else $("change-server").focus();
  } catch {
    error.textContent = "Couldn't connect the Wall display. Try again.";
  } finally {
    if (granted && !saved && !await alreadyGranted) {
      await chrome.permissions.remove(access).catch(() => {});
    }
    button.disabled = false;
    $("cancel-server").disabled = false;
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
