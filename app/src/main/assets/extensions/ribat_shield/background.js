// SPDX-License-Identifier: Apache-2.0
"use strict";

let enabled = false;
let experiment = false;
let masks;
let pending = Promise.resolve();
const report = ribatBridge(state => {
  enabled = state.diagnostics;
  experiment = enabled && state.experiment;
  pending = pending.then(async () => {
    if (enabled && !masks) {
      masks = await browser.contentScripts.register({
        matches: ["http://*/*", "https://*/*"],
        css: [{file: "initial.css"}],
        runAt: "document_start"
      });
      report("Early mask registered");
    } else if (!enabled && masks) {
      await masks.unregister();
      masks = null;
    }
  }).catch(() => report("Early mask unavailable"));
});

browser.webNavigation.onHistoryStateUpdated.addListener(({ tabId, frameId }) => {
  if (enabled && frameId === 0) {
    browser.tabs.sendMessage(tabId, {ribathistory: true}).catch(() => {});
  }
});

// Both ends must be the local, operator-controlled test fixture.
const origin = "http://127.0.0.1:8787";
const media = "http://127.0.0.1:8788/tone.wav";
function controlledHeaders(details) {
  if (!experiment || details.url !== media || details.method !== "GET" ||
      ![200, 206].includes(details.statusCode) || details.frameId !== 0 ||
      details.documentUrl !== origin + "/fixture.html") return {};
  const responseHeaders = details.responseHeaders.filter(
    h => h.name.toLowerCase() !== "access-control-allow-origin"
  );
  responseHeaders.push({name: "Access-Control-Allow-Origin", value: origin});
  report("Loopback header applied · " + details.statusCode);
  return {responseHeaders};
}
browser.webRequest.onHeadersReceived.addListener(
  controlledHeaders,
  {urls: ["http://127.0.0.1/tone.wav"]},
  ["blocking", "responseHeaders"]
);
