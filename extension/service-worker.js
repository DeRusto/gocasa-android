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

async function openWall() {
  const url = await savedServer();
  if (!await registerBridge(url)) return false;

  const { wall } = await chrome.storage.local.get("wall");
  const { id: windowId, tabs } = await chrome.windows.create({ url: url.href, type: "popup" });
  await chrome.windows.update(windowId, { state: "fullscreen" });
  await chrome.storage.local.set({ wall: { windowId, tabId: tabs[0].id } });
  if (wall) await chrome.windows.remove(wall.windowId).catch(() => {});
  chrome.power.requestKeepAwake("display");
  return true;
}

chrome.runtime.onStartup.addListener(() => {
  enqueue(async () => {
    // Chromium tab and window IDs are only valid within one browser session.
    await chrome.storage.local.remove("wall");
    await openWall();
  });
});

chrome.runtime.onInstalled.addListener(() => {
  enqueue(async () => {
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
  if (area === "local" && changes.serverUrl) {
    enqueue(async () => registerBridge(await savedServer()));
  }
});

chrome.tabs.onRemoved.addListener((tabId) => {
  enqueue(async () => {
    const { wall } = await chrome.storage.local.get("wall");
    if (tabId === wall?.tabId) {
      await chrome.storage.local.remove("wall");
      chrome.power.releaseKeepAwake();
    }
  });
});

chrome.runtime.onMessage.addListener((message, sender, reply) => {
  // First-run setup can launch the Wall after saving serverUrl and granting access.
  if (message?.type === "openWall" && sender.url?.startsWith(chrome.runtime.getURL("/"))) {
    enqueue(openWall).then(reply, () => reply(false));
    return true;
  }

  const level = message?.type === "state" && keepAwakeLevels.get(message.screen);
  if (!level || sender.frameId !== 0 || !sender.tab || !sender.origin) return;

  enqueue(async () => {
    const url = await savedServer();
    const { wall } = await chrome.storage.local.get("wall");
    if (sender.origin === url?.origin && sender.tab.id === wall?.tabId) {
      chrome.power.requestKeepAwake(level);
    }
  });
});
