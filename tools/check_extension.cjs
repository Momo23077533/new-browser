// SPDX-License-Identifier: Apache-2.0
const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const dir = "app/src/main/assets/extensions/ribat_shield/";
const read = name => fs.readFileSync(dir + name, "utf8");
const manifest = JSON.parse(read("manifest.json"));
for (const path of fs.readdirSync(dir).filter(path => path.endsWith(".js"))) {
  new vm.Script(read(path), {filename: path});
}
for (const path of [...manifest.background.scripts, ...manifest.content_scripts[0].js,
                    ...manifest.web_accessible_resources]) assert.ok(read(path).length);

for (const length of [1, 2]) {
  let destination;
  const nodes = {why: {}, back: {}};
  vm.runInNewContext(read("blocked.js"), {
    document: {getElementById: name => nodes[name]},
    location: {hash: "#SHORTS", replace: target => { destination = target; }},
    history: {length, back: () => { destination = "back"; }},
  });
  assert.match(nodes.why.textContent, /Short videos/);
  nodes.back.onclick();
  assert.equal(destination, length === 1 ? "about:blank" : "back");
}

let Processor;
let result;
vm.runInNewContext(read("rms.js"), {
  registerProcessor: (name, cls) => { assert.equal(name, "ribat-rms"); Processor = cls; },
  AudioWorkletProcessor: class { port = {postMessage: value => { result = value; }}; },
  sampleRate: 48000,
});
const rms = new Processor();
for (const level of [0.25, 0, -0.5]) {
  const src = new Float32Array(128).fill(level);
  const dst = new Float32Array(128);
  for (let k = 0; k < 375; k++) rms.process([[src]], [[dst]]);
  assert.equal(result, Math.abs(level));
  assert.deepEqual(src, dst);
}
for (let k = 0; k < 375; k++) rms.process([[]], [[new Float32Array(128)]]);
assert.equal(result, null);
const policyLines = file => fs.readFileSync("app/src/main/assets/policy/" + file, "utf8").trim().split(/\r?\n/);
const base = policyLines("ribat_base_blocklist.txt");
const terms = policyLines("terms.txt");
const flags = mask => ({shorts: !!(mask & 1), reels: !!(mask & 2), tiktok: !!(mask & 4)});
assert.equal(new Set(base).size, 705);
for (const script of manifest.content_scripts) {
  assert.equal(script.run_at, "document_start");
  for (const file of script.css || []) if (file !== "vision.css") assert.ok(read(file).includes("display: none"));
}

let configure, disconnect, headers, requestHeaders, route, retry;
const requests = [], replies = [], messages = [];
const environment = {
  URL, URLSearchParams, TextDecoder,
  clearTimeout() {}, setTimeout(fn) { retry = fn; },
  browser: {
    runtime: {
      onConnect: {addListener() {}},
      getURL: path => "moz-extension://shield/" + path,
      connectNative: app => {
        assert.equal(app, "ribat_shield");
        return {
          postMessage: msg => replies.push(msg),
          onMessage: {addListener(fn) { configure = fn; }},
          onDisconnect: {addListener(fn) { disconnect = fn; }},
        };
      },
    },
    tabs: {sendMessage: async (id, msg) => { messages.push({id, ...msg}); }},
    contentScripts: {register: async () => ({unregister: async () => {}})},
    webNavigation: {
      onHistoryStateUpdated: {addListener(fn) { route = fn; }},
      onReferenceFragmentUpdated: {addListener(fn) { assert.equal(fn, route); }},
    },
    webRequest: {
      onBeforeRequest: {addListener(fn, filter, options) {
        assert.ok(options.includes("blocking"));
        requests.push({fn, filter, options});
      }},
      onBeforeSendHeaders: {addListener(fn) { requestHeaders = fn; }},
      onHeadersReceived: {addListener(fn) { headers = fn; }},
    },
  },
};
vm.createContext(environment);
for (const path of manifest.background.scripts) vm.runInContext(read(path), environment, {filename: path});
const [before, body] = requests.map(r => r.fn);
const state = {ruleRevision: 2, feeds: flags(7), base, terms, diagnostics: false, experiment: false};
const main = url => before({url, type: "main_frame"});
const normal = "https://m.youtube.com/results?search_query=safe+travel";
const held = main(normal);
const heldBlock = main("https://24porn.com/");
assert.equal(typeof held.then, "function");
assert.throws(() => configure({...state, base: []}));
assert.equal(replies.length, 0);
configure(state);
assert.equal(replies.at(-1).ruleRevision, 2);
assert.equal(replies.at(-1).type, "ack");
assert.equal(JSON.stringify(main(normal)), "{}");
assert.equal(main("https://24porn.com/").redirectUrl, "moz-extension://shield/blocked.html#SITE");
assert.equal(before({url: "https://24porn.com/a", type: "image"}).cancel, true);
assert.equal(main("https://google.com/search?q=a&safe=off").redirectUrl, "https://google.com/search?q=a&safe=active");
assert.equal(main("https://m.youtube.com/shorts/a").redirectUrl, "moz-extension://shield/blocked.html#SHORTS");
configure({...state, ruleRevision: 3, feeds: flags(6)});
configure(state);
assert.equal(JSON.stringify(main("https://m.youtube.com/shorts/a")), "{}");
disconnect();
const reconnected = main(normal);
assert.equal(typeof reconnected.then, "function");
retry();
configure({...state, ruleRevision: 4});

const compiled = environment.ribatPolicy(base, terms, flags(7));
for (const rule of base) {
  let url = rule.includes("://") ? rule : "https://" + rule.replace("*.", "probe.").replace(".*", ".example");
  if (rule.includes("?*")) url = url.split("?")[0] + "?q=" + encodeURIComponent(rule.split("?*")[1].slice(0,-1));
  assert.equal(compiled.decide(url).reason, "SITE", rule);
}
const fixtures = fs.readFileSync("core/src/test/resources/parity.tsv", "utf8").trim().split(/\r?\n/);
const indexes = new Map();
for (const line of fixtures) {
  const [mask, expected, url] = line.split("\t");
  if (!indexes.has(mask)) indexes.set(mask, environment.ribatPolicy(mask === "-" ? [] : base,
    terms, flags(mask === "-" ? 7 : Number(mask))));
  const check = indexes.get(mask).decide;
  const action = check(url);
  assert.equal(action.target || action.reason || "ALLOW", expected, line);
  if (action.target) assert.equal(JSON.stringify(check(action.target)), "{}", line);
}

assert.ok(requests[1].options.includes("requestBody"));
for (const domain of ["www.youtube.com", "m.youtube.com", "youtubei.googleapis.com"]) {
  const url = "https://" + domain + "/youtubei/v1/search?prettyPrint=false";
  assert.ok(requests[1].filter.urls.some(pattern => pattern.includes("/youtubei/v1/search*") &&
    domain.endsWith(pattern.split("/")[2].replace("*.", ""))));
  assert.equal(JSON.stringify(before({url, type: "xmlhttprequest"})), "{}");
  const raw = query => ({raw: [{bytes: new TextEncoder().encode(JSON.stringify({query, context:{}})).buffer}]});
  for (const requestBody of [raw("workout"), raw("تعليم اللغة"), {formData: {search_query: ["safe"]}}, undefined]) {
    assert.equal(JSON.stringify(body({url, method: "POST", requestBody})), "{}");
  }
  for (const requestBody of [raw("porn"), raw("سَـكس"), {formData: {search_query: ["NSFW"]}}]) {
    assert.equal(body({url, method: "POST", requestBody}).cancel, true);
  }
  const signed = {name: "Authorization", value: "test"};
  const input = [signed, {name: "yOuTuBe-RESTRICT", value: "Off"}];
  const sameOrigin = {url, type: "xmlhttprequest", method: "POST", documentUrl: "https://" + domain + "/", requestHeaders: input};
  assert.equal(requestHeaders({...sameOrigin, method: "OPTIONS"}).requestHeaders, undefined);
  assert.equal(requestHeaders({...sameOrigin, documentUrl: "https://unrelated.example/"}).requestHeaders, undefined);
  assert.equal(requestHeaders({...sameOrigin, requestHeaders: [
    {name: "Origin", value: "https://unrelated.example"}
  ]}).requestHeaders, undefined);
  if (domain === "youtubei.googleapis.com") {
    assert.equal(requestHeaders({...sameOrigin, documentUrl: normal}).requestHeaders, undefined);
    assert.equal(requestHeaders({...sameOrigin, documentUrl: undefined}).requestHeaders, undefined);
  }
  const output = requestHeaders(sameOrigin).requestHeaders;
  assert.equal(output[0], signed);
  assert.equal(output.length, 2);
  assert.equal(output[1].name, "YouTube-Restrict");
  assert.equal(output[1].value, "Strict");
  assert.equal(input[1].value, "Off");
}
for (const url of ["https://rr1.googlevideo.com/videoplayback?sig=x%2Fy&range=0-123",
                   "https://youtube.com.example.org/a", "https://notyoutube.com/"]) {
  assert.equal(JSON.stringify(before({url, type: "media"})), "{}");
  assert.equal(requestHeaders({url, requestHeaders: []}).requestHeaders, undefined);
}
route({tabId: 5, frameId: 0, url: normal});
assert.equal(messages.length, 0);
assert.equal(body({
  url: normal, method: "POST", type: "xmlhttprequest", tabId: 5, frameId: 0, documentUrl: normal,
  requestBody: {formData: {query: ["nsfw"]}}
}).cancel, true);
assert.equal(messages.at(-1).destination, "moz-extension://shield/blocked.html#TERMS");
assert.equal(messages.at(-1).source, normal);
route({tabId: 5, frameId: 0, url: "https://www.youtube.com/shorts/abc"});
assert.equal(messages.at(-1).destination, "moz-extension://shield/blocked.html#SHORTS");
route({tabId: 7, frameId: 0, url: "https://www.google.com/search?q=cats&tbm=vid"});
assert.equal(messages.at(-1).destination, "https://www.google.com/search?q=cats&tbm=vid&safe=active");

const details = {
  method: "GET", statusCode: 206, frameId: 0, url: "http://127.0.0.1:8788/tone.wav",
  documentUrl: "http://127.0.0.1:8787/fixture.html",
  responseHeaders: [{name: "Content-Range", value: "bytes 0-8/9"}],
};
assert.equal(headers(details).responseHeaders, undefined);
configure({...state, ruleRevision: 5, diagnostics: true, experiment: true});
assert.equal(headers(details).responseHeaders[1].value, "http://127.0.0.1:8787");
for (const override of [{method: "POST"}, {statusCode: 302}, {frameId: 1},
                         {documentUrl: "https://example.org"}, {url: "https://example.org/tone.wav"}]) {
  assert.equal(headers({...details, ...override}).responseHeaders, undefined);
}
configure({...state, ruleRevision: 6, experiment: true});
assert.equal(headers(details).responseHeaders, undefined);
const blank = environment.ribatPolicy(["www.example.com/bad"], ["", "  ", "إباحية", "هدى"], flags(7));
assert.equal(blank.decide("https://example.com/bad").reason, "SITE");
assert.equal(blank.decide("https://example.com/#100%").reason, undefined);
assert.equal(blank.decide("https://example.com/?q=ابـاحيه").reason, "TERMS");
assert.equal(blank.decide("https://example.com/?q=هدي").reason, "TERMS");
for (const key of ["s", "p", "text", "term", "words"]) {
  const url = "https://api.example.com/files/record?" + key + "=porn";
  assert.equal(before({url, type: "image"}).cancel, undefined);
  assert.equal(before({url, type: "xmlhttprequest"}).cancel, undefined);
  assert.equal(main(url).redirectUrl, "moz-extension://shield/blocked.html#TERMS");
  assert.equal(before({url: url.replace("files", "search"), type: "xmlhttprequest"}).cancel, true);
}
for (const requestBody of [
  {formData: {q: ["dogs !safeoff"]}},
  {raw: [{bytes: new TextEncoder().encode("q=birds+%21safeoff").buffer}]}
]) {
  assert.equal(body({url: "https://safe.duckduckgo.com/html/", method: "POST", requestBody}).cancel, true);
}
configure({...state, ruleRevision: 7, focus: [{hosts: ["site.test"], path: "/videos", reason: "QUOTA"}]});
assert.equal(main("https://m.site.test/videos/123").redirectUrl, "moz-extension://shield/blocked.html#QUOTA");
assert.equal(before({url: "https://site.test/videos/123", type: "media"}).cancel, true);
assert.equal(main("https://site.test/videosomething").redirectUrl, undefined);
Promise.all([held, heldBlock, reconnected]).then(([safe, denied, resumed]) => {
  assert.equal(JSON.stringify(safe), "{}");
  assert.equal(denied.redirectUrl, "moz-extension://shield/blocked.html#SITE");
  assert.equal(JSON.stringify(resumed), "{}");
  console.log(base.length + " rules, " + fixtures.length + " parity cases, blocked-page Back, revision gating, SPA, search POSTs, strict headers, playback URLs, loopback guard, CORS scope, Focus and RMS verified.");
  process.exitCode = 0;
});
// A promise left unresolved must fail the check even when the event loop drains.
process.exitCode = 1;
