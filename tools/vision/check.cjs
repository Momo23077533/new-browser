// SPDX-License-Identifier: Apache-2.0
const assert = require("node:assert/strict");
const fs = require("node:fs"), vm = require("node:vm");
const read = name => fs.readFileSync("app/src/main/assets/extensions/ribat_shield/"+name,"utf8");
const manifest = JSON.parse(read("manifest.json"));
const script = manifest.content_scripts.find(s=>s.js?.includes("vision.js"));
assert.ok(script.all_frames && script.match_about_blank && script.match_origin_as_fallback);
assert.equal(script.run_at,"document_start");
assert.ok(script.css.includes("vision.css"));
assert.match(read("vision.css"), /opacity:\s*0\s*!important/);
assert.match(read("vision.css"), /background-size:\s*0 0\s*!important/);
let completed, connect, options;
const scans=[], fetches=[];
const context={
  URL, AbortController, setTimeout, clearTimeout, Date, current:{decide:()=>({})},
  browser:{runtime:{id:"ribat",onConnect:{addListener(f){connect=f;}}},
    webRequest:{onCompleted:{addListener(f){completed=f;}}}},
  fetch:async(url,opts)=>{ fetches.push(url); options=opts; return {headers:{get:()=>"text/html"},ok:true}; }
};
vm.runInNewContext(read("vision-host.js")+";this.host=visionHost;",context);
const host=context.host;
function config(mode,pack="ready",ruleRevision=4) {
  host.sync({vision:{mode,pack,locked:true},ruleRevision},(req,kind)=>{
    assert.equal(kind,"scan");
    assert.deepEqual(Object.keys(req).sort(),["id","jpeg"]);
    scans.push(req);
  });
}
function frame(tabId,frameId=0) {
  const data=[];
  const port={name:"ribat.visual",sender:{id:"ribat",tab:{id:tabId},frameId},
    postMessage(msg){data.push(msg);},
    onDisconnect:{addListener(fn){port.close=fn;}},
    onMessage:{addListener(fn){port.send=fn;}},
    data,last:()=>data.at(-1)};
  connect(port);
  return port;
}
(async()=>{
  const tab=frame(10), other=frame(11), child=frame(10,1);
  const job={job:1,jpeg:"1234"};
  for (const pack of ["missing","invalid","downloading"]) {
    config(3,pack);
    await tab.send(job);
    assert.equal(tab.last().safe,false);
  }
  assert.equal(scans.length,0);
  config(2);
  await child.send({child:"nonce"});
  assert.equal(tab.last().child,"nonce");
  assert.equal(other.last().child,undefined);
  await tab.send(job);
  await other.send(job);
  await child.send(job);
  assert.equal(child.last().busy,true);
  assert.equal(scans.length,2);
  host.receive({scan:scans[0].id,safe:true});
  assert.equal(tab.last().safe,true);
  config(3,"ready",5);
  host.receive({scan:scans[1].id,safe:true});
  assert.equal(other.last().safe,undefined);
  assert.ok(other.data.some(x=>x.safe===false));
  const url="https://cdn.example.org/example.jpg";
  completed({url,tabId:10,frameId:0,statusCode:200});
  await other.send({job:5,url});
  await child.send({job:6,url});
  assert.equal(fetches.length,0);
  await tab.send({job:7,url});
  assert.equal(fetches.length,1);
  assert.equal(options.credentials,"omit");
  assert.equal(options.redirect,"error");
  assert.equal(options.referrerPolicy,"no-referrer");
  assert.equal(options.cache,"no-store");
  assert.equal(tab.last().safe,false);
  host.sync(null);
  await tab.send(job);
  assert.equal(tab.last().safe,false);
  console.log("All-frame mask, pack states, bounded native calls, revision fencing, frame isolation, credential-free readback policy and disconnect passed.");
})().catch(e=>{console.error(e);process.exitCode=1;});
