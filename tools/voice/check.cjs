// SPDX-License-Identifier: Apache-2.0
const fs = require("node:fs");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const dir = "app/src/main/assets/extensions/ribat_shield/";
const read = path => fs.readFileSync(dir + path, "utf8");
const manifest = JSON.parse(read("manifest.json"));
assert.ok(manifest.content_scripts.some(s => s.js?.includes("voice.js") && s.all_frames && s.run_at === "document_start"));
assert.ok(manifest.web_accessible_resources.includes("voice-worklet.js"));
assert.ok(manifest.background.scripts.includes("voice-host.js"));
for (const path of ["isolation.js","voice.js","voice-host.js","voice-worker.js","voice-worklet.js"]) {
  assert.doesNotMatch(read(path), /SharedArrayBuffer|Atomics\.|crossOriginIsolated/);
}
let Processor;
vm.runInNewContext(read("voice-worklet.js"), {
  sampleRate:48000, SharedArrayBuffer:undefined,
  AudioWorkletProcessor:class {
    port = {sent:[],postMessage(value) { this.sent.push(structuredClone(value)); }};
  },
  registerProcessor(name, cls) { assert.equal(name,"ribat-voice"); Processor = cls; }
});
const create = (channels=1) => new Processor({processorOptions:{epoch:2,channels}});
function step(work, len=128, left=.75, right=.25) {
  const fill = n=>new Float32Array(len).fill(n);
  const output = [fill(1),fill(1)];
  work.process([[fill(left),fill(right)]],[output]);
  return output;
}
const quiet = blocks => blocks.every(b=>b.every(n=>n===0));
const mono = create();
for (let i=0; i<4; i++) assert.ok(quiet(step(mono)));
assert.equal(mono.port.sent.length,1);
assert.ok(mono.port.sent[0].pcm.every(n=>n===.5));
const stereo = create(2);
assert.ok(quiet(step(stereo,480)));
const packet = stereo.port.sent[0];
assert.equal(packet.pcm.length,960);
assert.ok(packet.pcm.slice(0,480).every(n=>n===.75));
assert.ok(packet.pcm.slice(480).every(n=>n===.25));
for (let i=0;i<5;i++) {
  if (i) assert.ok(quiet(step(stereo,480)));
  stereo.port.onmessage({data:{epoch:1,pcm:packet.pcm}});
  assert.equal(stereo.pending,1);
  const pcm = new Float32Array(960).fill(.125);
  stereo.port.onmessage({data:{epoch:2,pcm}});
}
assert.ok(step(stereo).every(b=>b.every(n=>n===.125)));
for (let i=0;i<30;i++) step(stereo);
assert.ok(!stereo.active && quiet(step(stereo)));
const stalled = create();
for (let i=0;i<60;i++) assert.ok(quiet(step(stalled)));
assert.equal(stalled.active,false);
assert.equal(stalled.port.sent.filter(x=>x.pcm).length,12);
const tainted = create();
for (let i=0;i<105;i++) {
  assert.ok(quiet(step(tainted,480,0,0)));
  tainted.port.onmessage({data:{epoch:2,pcm:new Float32Array(480)}});
}
assert.ok(tainted.port.sent.some(x=>x.silent));

async function lifecycle() {
  const handlers = {}, messages = [], statuses = [], nodes = [];
  let receive, dropped, mutations, spa, failAttach=false;
  class Media {
    muted=false; paused=false; seeking=false; isConnected=true;
  }
  let player = new Media();
  const document = {
    addEventListener(name,fn) { handlers[name]=fn; },
    querySelectorAll() { return [player]; }
  };
  const link = {onDisconnect:{addListener(fn){ dropped=fn; }},onMessage:{addListener(fn){receive=fn;}},
    postMessage(data){messages.push(data);}};
  const browser = {runtime:{getURL:x=>x,connect:()=>link,onMessage:{addListener(fn){spa=fn;}}}};
  class Context {
    sampleRate=48000;
    destination = {};
    audioWorklet = {addModule:async()=>{}};
    async resume() {}
    createMediaElementSource(el) {
      if (failAttach) throw Error("CORS");
      el.input={connect(to){this.target=to;},disconnect(){this.target=null;}};
      return el.input;
    }
  }
  class Node {
    constructor(){ nodes.push(this); }
    port = {postMessage(){}, close(){this.closed=true;}};
    connect(to){this.target=to;}
    disconnect(){this.target=null;}
  }
  const env = vm.createContext({document,browser,HTMLMediaElement:Media,Element:Media,
    MutationObserver:class {constructor(fn){mutations=fn;} observe(){}},
    window:{addEventListener(){}},AudioContext:Context,AudioWorkletNode:Node,
    SharedArrayBuffer:undefined,setTimeout:()=>1,clearTimeout(){},statuses});
  vm.runInContext(read("voice.js")+'\nribatVoice.reporter(s=>statuses.push(s));',env);
  const event = name => handlers[name]({target:player});
  const config = (enabled,pack) => receive({config:{enabled,stereo:false},pack});
  let epoch=0;
  async function ready() {
    assert.equal(player.muted,true);
    const token=messages.filter(m=>m.start).at(-1).token;
    receive({ready:true,epoch:++epoch,token});
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(player.muted,false);
    assert.equal(player.input.target,nodes.at(-1));
  }
  assert.equal(player.muted,true);
  config(true,"missing");
  event("playing");
  assert.equal(statuses.at(-1),"missing");
  assert.equal(player.muted,true);
  config(true,"ready");
  await ready();
  for (const name of ["seeking","ratechange","resize","emptied","spa"]) {
    const previous=nodes.at(-1);
    if (name==="spa") spa({ribathistory:true});
    else {
      event(name);
      if(name==="seeking") event("seeked");
      if(name==="emptied") event("playing");
    }
    assert.equal(previous.target,null);
    assert.ok(previous.port.closed);
    await ready();
  }
  const old=player;
  old.isConnected=false;
  player=new Media();
  mutations([{addedNodes:[player]}]);
  assert.equal(old.input.target,null);
  await ready();
  receive({fault:true});
  assert.equal(player.muted,true);
  assert.equal(player.input.target,null);
  event("playing");
  await ready();
  nodes.at(-1).onprocessorerror();
  assert.equal(player.input.target,null);
  assert.equal(statuses.at(-1),"failed");
  player.mediaKeys={};
  event("encrypted");
  assert.equal(player.muted,true);
  assert.equal(statuses.at(-1),"protected");
  player=new Media();
  failAttach=true;
  event("play");
  assert.equal(player.muted,true);
  assert.equal(statuses.at(-1),"failed");
  config(false,"ready");
  assert.equal(player.muted,false);
  dropped();
  assert.equal(player.muted,true);
}
lifecycle().then(()=>console.log("Voice worklet and media lifecycle passed: frame zero, mono/stereo, delayed and stale epochs, stall, zero input, missing pack, seek, rate, quality, emptied, SPA, player swap, worker and processor failure, DRM, attach failure, disconnect."))
  .catch(error=>{console.error(error);process.exitCode=1;});
