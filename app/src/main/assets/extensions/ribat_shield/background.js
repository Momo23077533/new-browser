// SPDX-License-Identifier: Apache-2.0
"use strict";

let enabled = false, voiceOnly = false;
let experiment = false;
let masks;
let pending = Promise.resolve();
const report = ribatBridge(state => {
  suspendPolicy();
  if (state.base.length !== 705 || !state.terms.length ||
      !["shorts", "reels", "tiktok"].every(key => typeof state.feeds[key] === "boolean")) {
    throw new Error("Invalid Shield revision");
  }
  activate(ribatPolicy(state.base, state.terms, state.feeds, state.focus));
  visionHost.sync(state, report);
  voiceOnly = !!state.voice?.enabled;
  ribatHost.sync(state.voice || {enabled:false, stereo:false}, report);
  enabled = state.diagnostics && !state.voice?.enabled;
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
}, () => {
  visionHost.sync(null);
  ribatHost.sync(null);
  enabled = experiment = false;
  suspendPolicy();
}, visionHost.receive);

function route({tabId, frameId, url}) {
  if (frameId !== 0 || !current || !/^https?:/i.test(url)) return;
  const {reason, target} = current.decide(url);
  if (reason || target || enabled || voiceOnly || visionHost.enabled()) {
    browser.tabs.sendMessage(tabId, {
      ribathistory: true, source: url, destination: reason ? blocked(reason) : target
    }).catch(() => {});
  }
}
browser.webNavigation.onHistoryStateUpdated.addListener(route);
browser.webNavigation.onReferenceFragmentUpdated.addListener(route);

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
