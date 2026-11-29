(() => {
  const origin = location.origin;
  const bridge = {
    build: "extension",
    version: undefined,
    onmessage: null,
    send(message) {
      window.postMessage({ channel: "gocasa-display:page", message }, origin);
    },
  };

  // Both scripts run at document_start. Synchronous DOM events transfer the
  // manifest version in either injection order, before GoCasa reads it.
  function setVersion(event) {
    bridge.version = event.detail;
    document.removeEventListener("gocasa-display:version", setVersion);
  }
  document.addEventListener("gocasa-display:version", setVersion);
  document.dispatchEvent(new Event("gocasa-display:version-request"));
  window.gocasaDisplay = bridge;

  window.addEventListener("message", (event) => {
    if (event.source === window && event.origin === origin &&
        event.data?.channel === "gocasa-display:app" &&
        event.data.message?.type === "wake") {
      bridge.onmessage?.(event.data.message);
    }
  });
})();
