// SPDX-License-Identifier: Apache-2.0
"use strict";

let current = null;
function blocked(reason) {
  return browser.runtime.getURL("blocked.html") + "#" + reason;
}

// Register synchronously, including during native reconnects. Redirects re-enter this listener.
function beforeRequest(details) {
  if (!current) return {cancel: true};
  const {reason, target} = current.decide(details.url);
  if (reason) return details.type === "main_frame" ? {redirectUrl: blocked(reason)} : {cancel: true};
  return target ? {redirectUrl: target} : {};
}
browser.webRequest.onBeforeRequest.addListener(beforeRequest,
  {urls: ["http://*/*", "https://*/*"]}, ["blocking"]);

function searchBody(details) {
  if (!current || details.method !== "POST" || !current.blockedBody(details.requestBody)) return {};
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
  "*://*.duckduckgo.com/html/*"
]}, ["blocking", "requestBody"]);

function restricted(details) {
  const host = new URL(details.url).hostname.replace(/\.$/, "");
  if (!/(^|\.)(youtube\.com|youtube-nocookie\.com|youtubei\.googleapis\.com|youtube\.googleapis\.com)$/.test(host)) return {};
  const requestHeaders = details.requestHeaders.filter(h => h.name.toLowerCase() !== "youtube-restrict");
  requestHeaders.push({name: "YouTube-Restrict", value: "Strict"});
  return {requestHeaders};
}
browser.webRequest.onBeforeSendHeaders.addListener(restricted,
  {urls: ["http://*/*", "https://*/*"]}, ["blocking", "requestHeaders"]);
