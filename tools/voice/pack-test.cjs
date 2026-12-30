// SPDX-License-Identifier: Apache-2.0
// Verify the extension's own cache path and consent boundary using in-memory transactions.
const fs = require("node:fs"), vm = require("node:vm"), assert = require("node:assert/strict");
const script = fs.readFileSync("app/src/main/assets/extensions/ribat_shield/voice-host.js", "utf8");
const bytes = new Uint8Array(fs.readFileSync(process.argv[2]+"/model"));
let stored, requests=0, damaged=false;
const indexedDB = {
  open() {
    const req = {result:{
      transaction() {
        const tx = {
          objectStore(){
            return {
              get(){return {result:stored?.slice()};},
              put(v){stored=v.slice();return {result:true};}
            };
          }
        };
        setImmediate(()=>tx.oncomplete());
        return tx;
      },
      close(){}
    }};
    setImmediate(()=>req.onsuccess());
    return req;
  }
};
const env = {
  browser:{runtime:{onConnect:{addListener(){}}}},
  indexedDB, Uint8Array, clearTimeout, setTimeout, AbortController, crypto:globalThis.crypto,
  async fetch(url, options){
    assert.match(url,/^https:\/\/raw\.githubusercontent\.com\/Rikorose\/DeepFilterNet\/[0-9a-f]{40}\/models\/DeepFilterNet3_onnx\.tar\.gz$/);
    assert.equal(options.credentials,"omit");
    assert.equal(options.redirect,"error");
    requests++;
    const payload=bytes.slice();
    if(damaged) payload[100]^=1;
    return new Response(payload);
  }
};
function launch() {
  const host = vm.runInNewContext(script+"\nribatHost", {...env});
  return download => new Promise((resolve,reject)=>{
    const timer = setTimeout(()=>reject(Error("host timeout")),5000);
    host.sync({enabled:true,stereo:false,download}, (value,type)=>{
      assert.equal(type,"pack");
      if (!["downloading","checking"].includes(value)) {clearTimeout(timer); resolve(value);}
    });
  });
}
(async()=>{
  const sync=launch();
  assert.equal(await sync(false),"missing");
  assert.equal(requests,0);
  damaged=true;
  assert.equal(await sync(true),"invalid");
  assert.equal(stored,undefined);
  damaged=false;
  assert.equal(await sync(true),"ready");
  assert.equal(await launch()(false),"ready");
  stored[2]^=1;
  assert.equal(await launch()(false),"invalid");
  assert.equal(requests,2);
  console.log("Pack: explicit consent, corrupt download rejection, verified offline reload and corrupt cache rejection passed.");
})().catch(err=>{console.error(err);process.exitCode=1;});
