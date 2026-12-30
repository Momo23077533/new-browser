// SPDX-License-Identifier: Apache-2.0
"use strict";

let current = null;
let release;
let policyReady;
function suspendPolicy() {
  if (!current && policyReady) return;
  current = null;
  policyReady = new Promise(resolve => { release = resolve; });
}
suspendPolicy();
function activate(policy) {
  current = policy;
  release();
}
async function afterSync(check, details) {
  while (!current) await policyReady;
  return check(details);
}
function blocked(reason) {
  return browser.runtime.getURL("blocked.html") + "#" + reason;
}

// Register synchronously, including during native reconnects. Redirects re-enter this listener.
function beforeRequest(details) {
  if (!current) return afterSync(beforeRequest, details);
  const {reason, target} = current.decide(details.url, ["main_frame", "sub_frame"].includes(details.type));
  if (reason) return details.type === "main_frame" ? {redirectUrl: blocked(reason)} : {cancel: true};
  return target ? {redirectUrl: target} : {};
}
browser.webRequest.onBeforeRequest.addListener(beforeRequest,
  {urls: ["http://*/*", "https://*/*"]}, ["blocking"]);

function searchBody(details) {
  if (!current) return afterSync(searchBody, details);
  const duck = /(^|\.)duckduckgo\.com$|(^|\.)(duck\.com|ddg\.gg)$/.test(new URL(details.url).hostname);
  if (details.method !== "POST" || !current.blockedBody(details.requestBody, duck)) return {};
  if (details.type === "main_frame") return {redirectUrl: blocked("TERMS")};
  if (details.type === "xmlhttprequest" && details.tabId >= 0 && details.frameId === 0 && details.documentUrl) {
    browser.tabs.sendMessage(details.tabId, {
      ribathistory: true, source: details.documentUrl, destination: blocked("TERMS")
    }).catch(() => {});
  }
  return {cancel: true};
}
// Keep unrelated uploads, media segments and player API bodies out of the parser.
browser.webRequest.onBeforeRequest.addListener(searchBody, {urls: [
  "*://*.youtube.com/youtubei/v1/search*", "*://youtubei.googleapis.com/youtubei/v1/search*",
  "*://*.youtube.com/results*", "*://*.bing.com/search*", "*://*.google.com/search*",
  "*://*.duckduckgo.com/*", "*://*.duck.com/*", "*://*.ddg.gg/*"
]}, ["blocking", "requestBody"]);

function restricted(details) {
  const host = new URL(details.url).hostname.replace(/\.$/, "");
  if (!/(^|\.)(youtube\.com|youtube-nocookie\.com|youtubei\.googleapis\.com|youtube\.googleapis\.com)$/.test(host)) return {};
  // Do not add a non-simple header to cross-origin fetches or their preflights.
  if (details.method === "OPTIONS") return {};
  if (details.type === "xmlhttprequest" || details.type === "fetch" || host.endsWith(".googleapis.com")) {
    const origins = [details.originUrl, details.documentUrl,
      details.requestHeaders.find(h => h.name.toLowerCase() === "origin")?.value].filter(Boolean);
    try {
      const destination = new URL(details.url).origin;
      if (details.type !== "main_frame" && (!origins.length ||
          origins.some(value => new URL(value).origin !== destination))) return {};
    } catch { return {}; }
  }
  const requestHeaders = details.requestHeaders.filter(h => h.name.toLowerCase() !== "youtube-restrict");
  requestHeaders.push({name: "YouTube-Restrict", value: "Strict"});
  return {requestHeaders};
}
browser.webRequest.onBeforeSendHeaders.addListener(restricted,
  {urls: ["http://*/*", "https://*/*"]}, ["blocking", "requestHeaders"]);
