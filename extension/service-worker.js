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
  const registered = await chrome.scripting.getRegisteredContentScripts({ ids: bridgeIds });
  if (registered.length) {
    await chrome.scripting.unregisterContentScripts({ ids: registered.map(({ id }) => id) });
  }
  if (!url) return false;

  const match = hostPattern(url);
  if (!await chrome.permissions.contains({ origins: [match] })) return false;

  await chrome.scripting.registerContentScripts([
    { id: bridgeIds[0], matches: [match], js: ["bridge-main.js"], runAt: "document_start", world: "MAIN" },
    { id: bridgeIds[1], matches: [match], js: ["bridge-isolated.js"], runAt: "document_start", world: "ISOLATED" },
  ]);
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
    // Options reads this local key. Only status transitions are stored.
    await chrome.storage.local.set({ cameraWakeStatus: message.status });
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

async function openWall() {
  const url = await savedServer();
  if (!await registerBridge(url)) return false;

  const { wall } = await chrome.storage.local.get("wall");
  const { id: windowId, tabs } = await chrome.windows.create({ url: url.href, type: "popup" });
  await chrome.windows.update(windowId, { state: "fullscreen" });
  await chrome.storage.local.set({ wall: { windowId, tabId: tabs[0].id } });
  if (wall) {
    await stopCameraWake();
    await chrome.windows.remove(wall.windowId).catch(() => {});
  }
  chrome.power.requestKeepAwake("display");
  return true;
}

chrome.runtime.onStartup.addListener(() => {
  enqueue(async () => {
    // Chromium tab and window IDs are only valid within one browser session.
    await stopCameraWake();
    await chrome.storage.local.remove("wall");
    await openWall();
  });
});

chrome.runtime.onInstalled.addListener(() => {
  enqueue(async () => {
    await stopCameraWake();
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
  if (changes.serverUrl) {
    enqueue(async () => {
      await stopCameraWake();
      await registerBridge(await savedServer());
    });
  }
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
  // First-run setup can launch the Wall after saving serverUrl and granting access.
  if (message?.type === "openWall" && sender.url?.startsWith(chrome.runtime.getURL("/"))) {
    enqueue(openWall).then(reply, () => reply(false));
    return true;
  }

  if ((message?.type === "cameraWakeStatus" || message?.type === "cameraWakeMotion") &&
      !sender.tab && sender.url === chrome.runtime.getURL(cameraPage)) {
    enqueue(() => handleCameraEvent(message));
    return;
  }

  const level = message?.type === "state" && keepAwakeLevels.get(message.screen);
  if (!level || sender.frameId !== 0 || !sender.tab || !sender.origin) return;

  enqueue(async () => {
    const url = await savedServer();
    const { wall } = await chrome.storage.local.get("wall");
    if (sender.origin === url?.origin && sender.tab.id === wall?.tabId) {
      chrome.power.requestKeepAwake(level);
      if (message.cameraWake === true) await startCameraWake(sender);
      if (message.cameraWake === false) await stopCameraWake();
    }
  });
});
