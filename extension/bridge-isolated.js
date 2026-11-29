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

  chrome.runtime.onMessage.addListener((message, sender) => {
    if (sender.id === chrome.runtime.id && message?.type === "wake") {
      window.postMessage({ channel: "gocasa-display:app", message }, origin);
    }
  });
})();
