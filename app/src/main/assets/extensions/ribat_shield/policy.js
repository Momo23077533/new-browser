// SPDX-License-Identifier: Apache-2.0
"use strict";

function ribatPolicy(lines, terms, feeds) {
  const exact = new Set(), suffix = new Set(), prefix = new Set(), paths = new Map();
  const schemes = new Set();
  const normalize = value => value.normalize("NFKC").toLowerCase()
    .replace(/[\p{Cf}\u034F\u0640\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED\uFE00-\uFE0F]+/gu, "")
    .replace(/[أإآٱ]/gu, "ا").replace(/[^\p{L}\p{M}\p{N}]+/gu, " ").trim();
  const words = new Set(terms.map(normalize));
  const phrases = Array.from(words).filter(t => t.includes(" "));
  const searchKeys = new Set(["q","query","search_query","p","wd","text","search","keyword",
    "keywords","term","s","oq","words"]);
  const domain = name => new URL("https://" + name).hostname.replace(/\.$/, "");
  for (const value of lines) {
    const item = value.trim().toLowerCase();
    if (item.includes("://")) schemes.add(item);
    else if (item.startsWith("*.")) suffix.add(domain(item.slice(2)));
    else if (item.endsWith(".*")) prefix.add(domain(item.slice(0, -2)));
    else if (item.includes("/")) {
      const cut = item.indexOf("/");
      const host = domain(item.slice(0, cut));
      const [path, token] = item.slice(cut).split("?");
      if (!paths.has(host)) paths.set(host, []);
      paths.get(host).push([path, token && normalize(token)]);
    } else exact.add(domain(item));
  }

  function listed(name, path, query) {
    const bare = name.replace(/^www\./, "");
    if (exact.has(name) || exact.has(bare)) return true;
    for (let i = name.indexOf("."); i > 0; i = name.indexOf(".", i + 1)) {
      if (suffix.has(name.slice(i + 1))) return true;
    }
    for (let i = bare.indexOf("."); i > 0; i = bare.indexOf(".", i + 1)) {
      if (prefix.has(bare.slice(0, i))) return true;
    }
    const bucket = paths.get(bare);
    if (!bucket) return false;
    const normalized = normalize(query);
    return bucket.some(([start, token]) => path.startsWith(start) && (!token || normalized.includes(token)));
  }

  function explicit(text) {
    const value = normalize(text);
    return value.split(" ").some(t => words.has(t)) ||
      phrases.some(t => (" " + value + " ").includes(" " + t + " "));
  }

  function decide(input) {
    if (schemes.has(input.toLowerCase())) return {reason: "SITE"};
    if (!/^https?:/i.test(input)) return {reason: "SCHEME"};
    if (input.includes("\\") || input.length > 16384 || !/^https?:\/\/[^/]/i.test(input)) {
      return {reason: "INVALID"};
    }
    try {
      const url = new URL(input);
      if (url.username || url.password || url.port === "0") return {reason: "INVALID"};
      const host = url.hostname.replace(/\.$/, "");
      const within = name => host === name || host.endsWith("." + name);
      const segments = [];
      const decoded = decodeURIComponent(url.pathname);
      if (/[\x00-\x1f\x7f\\\uFFFD]/u.test(decoded)) return {reason: "INVALID"};
      for (const part of decoded.split("/")) {
        if (part === "..") segments.pop();
        else if (part && part !== ".") segments.push(part);
      }
      const path = ("/" + segments.join("/") + (decoded.endsWith("/") ? "/" : "")).toLowerCase();
      const query = decodeURIComponent(url.search.slice(1).replace(/\+/g, " "));
      if (listed(host, path, query)) return {reason: "SITE"};
      if (feeds.tiktok && within("tiktok.com")) return {reason: "TIKTOK"};
      if (feeds.shorts && within("youtube.com") && path.startsWith("/shorts")) return {reason: "SHORTS"};
      if (feeds.reels && within("instagram.com") && /^\/reel(?:s|\/|$)/.test(path)) return {reason: "REELS"};
      if (explicit(host) || explicit(path) || explicit(decodeURIComponent(url.hash))) return {reason: "TERMS"};
      for (const [key, value] of url.searchParams) {
        if (searchKeys.has(key.toLowerCase()) && explicit(value)) return {reason: "TERMS"};
      }
      const route = path.replace(/\/+$/, "");
      const duck = /^(?:(?:www|html|lite|safe)\.)?duckduckgo\.com$/.test(host);
      if (duck && query.toLowerCase().includes("!safeoff")) return {reason: "UNSAFE"};
      let key, value;
      if (/^(?:www\.|images\.|video\.|m\.)?google\.(?:com|[a-z]{2,3}|(?:com|co)\.[a-z]{2})$/.test(host) &&
          ["", "/search", "/images", "/videos", "/webhp", "/imghp", "/custom", "/m/search"].includes(route)) {
        key = "safe"; value = "active";
      } else if (/^(?:www\.|m\.)?bing\.com$/.test(host) &&
          (!route || route === "/search" || /^\/(?:images|videos)(?:\/|$)/.test(route))) {
        key = "adlt"; value = "strict";
      } else if (duck && ["","/html","/lite","/search","/i.js","/v.js"].includes(route)) {
        key = "kp"; value = "1";
      } else if (/^(?:[a-z]{2}\.)?(?:images\.|video\.)?search\.yahoo\.(?:com|co\.jp)$/.test(host) &&
          route.startsWith("/search")) {
        key = "vm"; value = "r";
      } else if (host === "search.brave.com" && ["/search","/images","/videos"].includes(route)) {
        key = "safesearch"; value = "strict";
      } else if (/^(?:www\.|m\.)?yandex\.(?:ru|com|com\.tr|by|kz|uz|az|eu)$/.test(host) &&
          /^\/(?:search|images|video)/.test(route)) {
        key = "family"; value = "yes";
      } else return {};
      const fields = url.search.slice(1).split("&").filter(part =>
        part && decodeURIComponent(part.split("=")[0]).toLowerCase() !== key);
      fields.push(key + "=" + value);
      const target = "https://" + (duck ? "safe.duckduckgo.com" : url.host) +
        url.pathname + "?" + fields.join("&") + url.hash;
      return target === input ? {} : {target};
    } catch {
      return {reason: "INVALID"};
    }
  }

  function blockedBody(body) {
    if (!body) return false;
    function containsTerm(fields) {
      return Object.entries(fields || {}).some(([key, values]) =>
        searchKeys.has(key.toLowerCase()) &&
          [values].flat().some(value => typeof value === "string" && explicit(value)));
    }
    if (body.formData) return containsTerm(body.formData);
    if (!body.raw || body.raw.some(part => !part.bytes)) return false;
    if (body.raw.reduce((n, part) => n + part.bytes.byteLength, 0) > 262144) return false;
    try {
      const decoder = new TextDecoder();
      const text = body.raw.map(part => decoder.decode(part.bytes, {stream: true})).join("") + decoder.decode();
      if (text.trimStart().startsWith("{")) return containsTerm(JSON.parse(text));
      return Array.from(new URLSearchParams(text)).some(([key, value]) => containsTerm({[key]: value}));
    } catch {
      // Binary player requests and unrecognized bodies must retain their original bytes.
      return false;
    }
  }
  return Object.freeze({decide, blockedBody});
}
