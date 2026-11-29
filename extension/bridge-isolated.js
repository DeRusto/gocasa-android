(() => {
  const origin = location.origin;
  const manifest = chrome.runtime.getManifest();
  const version = manifest.version_name?.replace(/^v/, "") || manifest.version;
  function shareVersion() {
    document.dispatchEvent(new CustomEvent("gocasa-display:version", { detail: version }));
  }
  document.addEventListener("gocasa-display:version-request", shareVersion, { once: true });
  shareVersion();

  window.addEventListener("message", (event) => {
    if (event.source !== window || event.origin !== origin ||
        event.data?.channel !== "gocasa-display:page") return;

    const { message } = event.data;
    if (message?.type === "state") {
      chrome.runtime.sendMessage(message).catch(() => {
        // The extension can be reloaded while this document is open.
      });
    }
  });

  let badge;
  function showUpdate(show) {
    if (!show) {
      badge?.remove();
      badge = undefined;
      return;
    }
    if (badge || !document.documentElement) return;
    badge = document.createElement("div");
    badge.style.cssText = "all:initial; position:fixed; right:16px; bottom:16px; z-index:2147483647";
    const shadow = badge.attachShadow({ mode: "open" });
    const button = document.createElement("button");
    button.textContent = "Display app update";
    button.style.cssText = "background:#225c48; color:white; border:1px solid white; border-radius:999px; padding:8px 12px; font:600 13px system-ui; cursor:pointer";
    button.addEventListener("click", (event) => {
      if (event.isTrusted) chrome.runtime.sendMessage({ type: "openUpdateSettings" }).catch(() => {});
    });
    shadow.append(button);
    document.documentElement.append(badge);
  }

  chrome.runtime.onMessage.addListener((message, sender) => {
    if (sender.id !== chrome.runtime.id) return;
    if (message?.type === "wallUpdate") showUpdate(message.show);
    if (message?.type === "wake") {
      window.postMessage({ channel: "gocasa-display:app", message }, origin);
    }
  });
})();
