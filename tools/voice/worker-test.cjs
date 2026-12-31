// SPDX-License-Identifier: Apache-2.0
// Exercise the exact shipped worker and assets, with an extension URL adapter in a Node worker.
const {Worker, isMainThread, parentPort} = require("node:worker_threads");
const {once} = require("node:events");
const {readFileSync} = require("node:fs");
const vm = require("node:vm");
const assert = require("node:assert/strict");

if (!isMainThread) {
  const path = "extensions/ribat_shield/";
  const script = name => readFileSync("app/src/main/assets/" + path + name,"utf8");
  const env = vm.createContext({
    location:{href:"moz-extension://ribat/voice-worker.js"},
    crypto:globalThis.crypto, URL, Uint8Array, Float32Array, SharedArrayBuffer:undefined,
    async fetch(url) {
      const file = "app/build/generated/voice/assets/" + path + url.pathname.slice(1);
      const data = Uint8Array.from(readFileSync(file));
      return {ok:true, arrayBuffer:async()=>data.buffer};
    },
    importScripts(name) { vm.runInContext(script(name), env); },
    postMessage(data,transfer) { parentPort.postMessage(data,transfer); },
    close() { parentPort.close(); }
  });
  env.self = env;
  vm.runInContext(script("voice-worker.js"),env);
  parentPort.on("message", data => env.onmessage({data}));
} else {
  async function roundtrip(corrupt) {
    const worker = new Worker(__filename);
    const send = async data => {
      const reply = once(worker, "message", {signal:AbortSignal.timeout(60000)});
      worker.postMessage(data);
      return (await reply)[0];
    };
    try {
      const model = readFileSync(process.argv[2]+"/model");
      if (corrupt) model[0] ^= 1;
      if (corrupt) {
        assert.deepEqual(await send({model}),{fault:true});
        return;
      }
      assert.deepEqual(await send({model}),{loaded:true});
      const speech = new Float32Array(readFileSync(process.argv[2]+"/speech").buffer);
      assert.deepEqual(await send({reset:true,epoch:3,channels:1}),{ready:true,epoch:3});
      assert.deepEqual(await send({reset:true,epoch:4,channels:1}),{ready:true,epoch:4});
      let energy = 0;
      for(let n=0;n<180;n++){
        const {pcm,epoch} = await send({pcm:speech.slice(n*480,(n+1)*480), epoch:4});
        assert.equal(epoch,4);
        for(const v of pcm) energy += v*v;
        if(n<6) assert.equal(energy,0);
      }
      assert.ok(energy > 1);
      assert.deepEqual(await send({reset:true,epoch:41,loopEpoch:4,channels:1}),{ready:true,epoch:41});
      for(let n=0;n<25;n++){
        const reply = await send({pcm:new Float32Array(480),epoch:41,restart:n===12});
        assert.equal(reply.epoch,41);
        assert.ok(reply.pcm.every(v=>v===0), "previous loop leaked through the new gate");
      }
      for(const channels of [1,2]) {
        const epoch = 4+channels;
        assert.deepEqual(await send({reset:true,epoch,channels}),{ready:true,epoch});
        worker.postMessage({pcm:speech.slice(0,480),epoch:4});
        for(let n=0;n<15;n++){
          const reply = await send({pcm:new Float32Array(480*channels),epoch});
          assert.equal(reply.epoch,epoch);
          assert.ok(reply.pcm.every(v=>v===0));
        }
      }
      assert.deepEqual(await send({pcm:new Float32Array(960).fill(NaN),epoch:6}),{fault:true});
    } finally { await worker.terminate(); }
  }
  roundtrip(true).then(()=>roundtrip(false)).then(()=>console.log("Worker: tamper rejection, real inference, loop and gap re-prime, mono/stereo reset, stale epoch rejection and invalid data shutdown passed."))
    .catch(e=>{ console.error(e); process.exitCode=1; });
}
