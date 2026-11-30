const settingsPage = chrome.runtime.getURL("options.html");
const updateAlarm = "check-for-update";
const releasesApi = "https://api.github.com/repos/DeRusto/gocasa-android/releases/latest";
const cameraPage = "offscreen-camera.html";
const bridgeIds = ["bridge-main", "bridge-isolated"];
const keepAwakeLevels = new Map([
  ["awake", "display"],
  ["screensaver", "display"],
  ["night-dim", "display"],
  ["night-black", "system"],
]);

// Serialize lifecycle work with state messages. The new page can report its
// state before chrome.windows.create has returned the Wall tab's ID.
let pending = Promise.resolve();
function enqueue(action) {
  const result = pending.then(action);
  pending = result.catch((error) => console.error("GoCasa Display:", error));
  return result;
}

async function openSettings(section) {
  const url = section ? `${settingsPage}#${section}` : settingsPage;
  const settings = (await chrome.runtime.getContexts({
    contextTypes: ["TAB"],
  })).find(({ documentUrl }) => documentUrl?.split("#")[0] === settingsPage);
  if (settings) {
    await chrome.tabs.update(settings.tabId, { url, active: true });
    await chrome.windows.update(settings.windowId, { focused: true });
  } else {
    await chrome.tabs.create({ url });
  }
}

function newerRelease(tag) {
  const latest = /^v(\d+)\.(\d+)\.(\d+)$/.exec(tag);
  if (!latest) return false;
  const manifest = chrome.runtime.getManifest();
  const installed = manifest.version.split(".").map(Number);
  for (const [index, part] of latest.slice(1).map(Number).entries()) {
    if (part !== installed[index]) return part > installed[index];
  }
  return /-rc\.\d+$/.test(manifest.version_name ?? "");
}

async function showWallUpdate() {
  const { wall, latestRelease } = await chrome.storage.local.get(["wall", "latestRelease"]);
  const { wallState } = await chrome.storage.session.get("wallState");
  if (!wallState || wallState.tabId !== wall?.tabId) return;
  const show = newerRelease(latestRelease) && !wallState.screen.startsWith("night-");
  await chrome.tabs.sendMessage(wall.tabId, { type: "wallUpdate", show }, {
    documentId: wallState.documentId,
  }).catch(() => {});
}

let updateCheck;
function checkForUpdate() {
  updateCheck ??= (async () => {
    try {
      const response = await fetch(releasesApi, { signal: AbortSignal.timeout(10_000) });
      let latestRelease = null;
      // GitHub returns 404 until the first stable release is published.
      if (response.status !== 404) {
        if (!response.ok) throw new Error(`GitHub returned ${response.status}`);
        const release = await response.json();
        if (release.draft || release.prerelease || !/^v\d+\.\d+\.\d+$/.test(release.tag_name)) {
          throw new Error("GitHub returned an invalid stable release");
        }
        if (newerRelease(release.tag_name)) latestRelease = release.tag_name;
      }
      await chrome.storage.local.set({ latestRelease });
      await enqueue(showWallUpdate);
      return { latestRelease };
    } catch {
      return { error: "Couldn't check for updates. Try again later." };
    }
  })().finally(() => { updateCheck = undefined; });
  return updateCheck;
}

async function launchUpdateChecks() {
  if (!await chrome.alarms.get(updateAlarm)) {
    await chrome.alarms.create(updateAlarm, { periodInMinutes: 24 * 60 });
  }
  await checkForUpdate();
}

chrome.alarms.onAlarm.addListener(({ name }) => {
  if (name === updateAlarm) void checkForUpdate();
});

async function savedServer() {
  const { serverUrl } = await chrome.storage.local.get("serverUrl");
  try {
    const url = new URL(serverUrl);
    if (url.protocol === "http:" || url.protocol === "https:") return url;
  } catch {
    // First-run setup has not saved a valid URL yet.
  }
  return null;
}

function hostPattern(url) {
  const port = url.port || (url.protocol === "https:" ? "443" : "80");
  return `${url.protocol}//${url.hostname}:${port}/*`;
}

async function registerBridge(url) {
  const match = url && hostPattern(url);
  if (match && !await chrome.permissions.contains({ origins: [match] })) return false;

  const registered = await chrome.scripting.getRegisteredContentScripts({ ids: bridgeIds });
  if (!url) {
    if (registered.length) {
      await chrome.scripting.unregisterContentScripts({ ids: registered.map(({ id }) => id) });
    }
    return false;
  }

  const scripts = [
    { id: bridgeIds[0], matches: [match], js: ["bridge-main.js"], runAt: "document_start", world: "MAIN" },
    { id: bridgeIds[1], matches: [match], js: ["bridge-isolated.js"], runAt: "document_start", world: "ISOLATED" },
  ];
  const ids = new Set(registered.map(({ id }) => id));
  const existing = scripts.filter(({ id }) => ids.has(id));
  const missing = scripts.filter(({ id }) => !ids.has(id));
  if (existing.length) await chrome.scripting.updateContentScripts(existing);
  if (missing.length) await chrome.scripting.registerContentScripts(missing);
  return true;
}

async function cameraContext() {
  const [context] = await chrome.runtime.getContexts({
    contextTypes: ["OFFSCREEN_DOCUMENT"],
    documentUrls: [chrome.runtime.getURL(cameraPage)],
  });
  return context;
}

async function stopCameraWake() {
  await chrome.storage.session.remove("cameraWakeWall");
  if (await cameraContext()) await chrome.offscreen.closeDocument();
  const { cameraWakeStatus } = await chrome.storage.local.get("cameraWakeStatus");
  if (cameraWakeStatus !== "off") await chrome.storage.local.set({ cameraWakeStatus: "off" });
}

async function configureCameraWake(context) {
  const { wakeSensitivity } = await chrome.storage.local.get("wakeSensitivity");
  const configured = await chrome.runtime.sendMessage({
    type: "configureCameraWake", cameraDocumentId: context.documentId, wakeSensitivity,
  });
  if (!configured) throw new Error("Could not configure Camera wake");
}

async function startCameraWake(sender) {
  await chrome.storage.session.set({
    cameraWakeWall: { tabId: sender.tab.id, documentId: sender.documentId },
  });
  let context = await cameraContext();
  if (!context) {
    await chrome.storage.local.set({ cameraWakeStatus: "starting" });
    await chrome.offscreen.createDocument({
      url: cameraPage,
      reasons: ["USER_MEDIA"],
      justification: "Check camera frames on this device for Camera wake.",
    });
    context = await cameraContext();
  }
  await configureCameraWake(context);
}

async function handleCameraEvent(message) {
  const context = await cameraContext();
  if (!context || context.documentId !== message.cameraDocumentId) return;
  const { cameraWakeWall } = await chrome.storage.session.get("cameraWakeWall");
  if (!cameraWakeWall) return;

  if (message.type === "cameraWakeStatus") {
    const { cameraWakeStatus } = await chrome.storage.local.get("cameraWakeStatus");
    // Options reads this local key. Only status transitions are stored.
    await chrome.storage.local.set({ cameraWakeStatus: message.status });
    if (message.status === "permission-required" && cameraWakeStatus !== message.status) {
      await openSettings("camera");
    }
    return;
  }

  const { tabId, documentId } = cameraWakeWall;
  const tab = await chrome.tabs.get(tabId).catch(() => null);
  const url = await savedServer();
  if (!tab?.url || new URL(tab.url).origin !== url?.origin) return;

  await chrome.power.reportActivity();
  // The Wall may have navigated since this camera frame was sampled.
  await chrome.tabs.sendMessage(tabId, { type: "wake" }, { documentId }).catch(() => {});
}

async function replaceWall(url, settings = {}) {
  const { wall } = await chrome.storage.local.get("wall");
  const { id: windowId, tabs } = await chrome.windows.create({ url: url.href, type: "popup" });
  try {
    await chrome.windows.update(windowId, { state: "fullscreen" });
    await chrome.storage.local.set({ ...settings, wall: { windowId, tabId: tabs[0].id } });
  } catch (error) {
    await chrome.windows.remove(windowId).catch(() => {});
    throw error;
  }
  if (wall) {
    await stopCameraWake().catch((error) => console.error("Camera wake:", error));
    await chrome.windows.remove(wall.windowId).catch(() => {});
  }
  chrome.power.requestKeepAwake("display");
}

async function openWall() {
  const url = await savedServer();
  if (!await registerBridge(url)) return false;
  await replaceWall(url);
  return true;
}

async function saveServer(serverUrl) {
  const url = new URL(serverUrl);
  if (!["http:", "https:"].includes(url.protocol) || url.username || url.password) return false;

  const { setupStep } = await chrome.storage.local.get("setupStep");
  if (setupStep && setupStep !== "server") return false;
  const previous = await savedServer();
  if (!await registerBridge(url)) return false;

  try {
    if (setupStep === "server") {
      await chrome.storage.local.set({ serverUrl: url.href, setupStep: "camera" });
    } else {
      await replaceWall(url, { serverUrl: url.href });
    }
  } catch (error) {
    await registerBridge(previous);
    throw error;
  }
  return true;
}

chrome.runtime.onStartup.addListener(() => {
  void launchUpdateChecks();
  enqueue(async () => {
    // Chromium tab and window IDs are only valid within one browser session.
    await stopCameraWake();
    await chrome.storage.local.remove("wall");
    const { setupStep } = await chrome.storage.local.get("setupStep");
    if (setupStep) await openSettings("setup");
    else await openWall();
  });
});

chrome.runtime.onInstalled.addListener(({ reason }) => {
  void launchUpdateChecks();
  enqueue(async () => {
    await stopCameraWake();
    const { latestRelease } = await chrome.storage.local.get("latestRelease");
    if (latestRelease && !newerRelease(latestRelease)) {
      await chrome.storage.local.remove("latestRelease");
    }
    if (reason === "install" && !await savedServer()) {
      await chrome.storage.local.set({ setupStep: "welcome" });
      await openSettings("setup");
      return;
    }
    const url = await savedServer();
    if (!await registerBridge(url)) return;

    // An in-place extension update invalidates the old content scripts. Reload
    // the existing Wall so the new Bridge can report its state again.
    const { wall } = await chrome.storage.local.get("wall");
    if (!wall) return;
    const tab = await chrome.tabs.get(wall.tabId).catch(() => null);
    if (tab?.windowId === wall.windowId && tab.url && new URL(tab.url).origin === url.origin) {
      chrome.power.requestKeepAwake("display");
      await chrome.tabs.reload(tab.id);
    }
  });
});

chrome.storage.onChanged.addListener((changes, area) => {
  if (area !== "local") return;
  if (changes.wakeSensitivity) {
    enqueue(async () => {
      const context = await cameraContext();
      if (context) await configureCameraWake(context);
    });
  }
});

chrome.tabs.onRemoved.addListener((tabId) => {
  enqueue(async () => {
    const { wall } = await chrome.storage.local.get("wall");
    if (tabId === wall?.tabId) {
      await stopCameraWake();
      await chrome.storage.local.remove("wall");
      chrome.power.releaseKeepAwake();
    }
  });
});

chrome.tabs.onUpdated.addListener((tabId, changes) => {
  if (!changes.url) return;
  enqueue(async () => {
    const { wall } = await chrome.storage.local.get("wall");
    if (wall?.tabId !== tabId) return;
    const url = await savedServer();
    if (new URL(changes.url).origin !== url?.origin) await stopCameraWake();
  });
});

chrome.runtime.onMessage.addListener((message, sender, reply) => {
  if (sender.url?.startsWith(chrome.runtime.getURL("/"))) {
    if (message?.type === "openWall") {
      enqueue(openWall).then(reply, () => reply(false));
      return true;
    }
    if (sender.url.split("#")[0] === settingsPage) {
      if (message?.type === "checkForUpdate") {
        checkForUpdate().then(reply);
        return true;
      }
      if (message?.type === "saveServer") {
        enqueue(() => saveServer(message.serverUrl)).then(reply, () => reply(false));
        return true;
      }
    }
  }

  if ((message?.type === "cameraWakeStatus" || message?.type === "cameraWakeMotion") &&
      !sender.tab && sender.url === chrome.runtime.getURL(cameraPage)) {
    enqueue(() => handleCameraEvent(message));
    return;
  }

  const level = message?.type === "state" && keepAwakeLevels.get(message.screen);
  if ((!level && message?.type !== "openUpdateSettings") || sender.frameId !== 0 || !sender.tab || !sender.origin) return;

  enqueue(async () => {
    const url = await savedServer();
    const { wall } = await chrome.storage.local.get("wall");
    if (sender.origin === url?.origin && sender.tab.id === wall?.tabId) {
      if (message.type === "openUpdateSettings") {
        const { wallState } = await chrome.storage.session.get("wallState");
        if (wallState?.documentId === sender.documentId && !wallState.screen.startsWith("night-")) {
          await openSettings("updates");
        }
        return;
      }
      await chrome.storage.session.set({
        wallState: { tabId: sender.tab.id, documentId: sender.documentId, screen: message.screen },
      });
      await showWallUpdate();
      chrome.power.requestKeepAwake(level);
      if (message.cameraWake === true) await startCameraWake(sender);
      if (message.cameraWake === false) await stopCameraWake();
    }
  });
});
