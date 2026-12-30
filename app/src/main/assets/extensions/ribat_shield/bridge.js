// SPDX-License-Identifier: Apache-2.0
"use strict";

function ribatBridge(configure, disconnected = () => {}, result = () => {}) {
  let port;
  let revision = 0;
  let retry;
  let delay = 250;
  function send(type, value) {
    if (!port || !revision) return;
    try {
      port.postMessage({ type, value, ruleRevision: revision });
    } catch {
      reconnect();
    }
  }
  function reconnect() {
    port = null;
    disconnected();
    clearTimeout(retry);
    retry = setTimeout(connect, delay);
    delay = Math.min(delay * 2, 8000);
  }
  function connect() {
    try {
      const link = browser.runtime.connectNative("ribat_shield");
      port = link;
      link.onDisconnect.addListener(() => { if (port === link) reconnect(); });
      link.onMessage.addListener(state => {
        if (port !== link || !Number.isSafeInteger(state.ruleRevision) ||
            state.ruleRevision < revision || state.ruleRevision < 1) return;
        if (Number.isSafeInteger(state.scan)) {
          if (revision === state.ruleRevision) result(state);
          return;
        }
        revision = state.ruleRevision;
        delay = 250;
        configure(state);
        send("ack");
      });
    } catch {
      reconnect();
    }
  }
  connect();
  return (value, type = "metric") => send(type, value);
}
