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
let configure, headers;
const environment = {
  ribatBridge: callback => { configure = callback; return () => {}; },
  browser: {
    contentScripts: {register: async () => ({unregister: async () => {}})},
    webNavigation: {onHistoryStateUpdated: {addListener() {}}},
    webRequest: {onHeadersReceived: {addListener(fn) { headers = fn; }}},
  },
};
vm.runInNewContext(read("background.js"), environment);
const details = {
  method: "GET", statusCode: 206, frameId: 0, url: "http://127.0.0.1:8788/tone.wav",
  documentUrl: "http://127.0.0.1:8787/fixture.html",
  responseHeaders: [{name: "Content-Range", value: "bytes 0-8/9"}],
};
assert.equal(headers(details).responseHeaders, undefined);
configure({diagnostics: true, experiment: true});
assert.equal(headers(details).responseHeaders[1].value, "http://127.0.0.1:8787");
for (const override of [{method: "POST"}, {statusCode: 302}, {frameId: 1},
                         {documentUrl: "https://example.org"}, {url: "https://example.org/tone.wav"}]) {
  assert.equal(headers({...details, ...override}).responseHeaders, undefined);
}
configure({diagnostics: false, experiment: true});
assert.equal(headers(details).responseHeaders, undefined);
console.log("Extension syntax, fixture-only header guard, audio routing and RMS verified.");
