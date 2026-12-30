// SPDX-License-Identifier: Apache-2.0
const fs = require("node:fs"), vm = require("node:vm"), assert = require("node:assert/strict");
const [dir, ...names] = process.argv.slice(2);
const path = "app/build/generated/voice/assets/extensions/ribat_shield/";
vm.runInThisContext(fs.readFileSync("app/src/main/assets/extensions/ribat_shield/isolation.js", "utf8"));
(async () => {
  const wasm = fs.readFileSync(path + "filter.bin");
  fs.readFileSync(dir + "/model").copy(wasm, 17488783);
  assert.equal(require("node:crypto").createHash("sha256").update(wasm).digest("hex"),
    "596034b83a03b546f33daa14b791bcdb59655cb3a07053ac39ddb0ba42c52fa4");
  const make = await ribatNetworks(wasm, fs.readFileSync(path + "post.bin"));
  for (const name of names) {
    const data = new Float32Array(fs.readFileSync(dir + "/" + name).buffer);
    const out = new Float32Array(Math.floor(data.length/480)*480);
    const engine = ribatPipeline(make, 1);
    const stats = [];
    for (let i=0; i<out.length; i+=480) {
      const t = performance.now();
      out.set(engine.run(data.subarray(i,i+480)),i);
      stats.push(performance.now()-t);
    }
    engine.free();
    stats.sort((a,b)=>a-b);
    console.log(name, "10 ms frames", stats.length, "p50/p95/p99 ms",
      ...[.5,.95,.99].map(q=>stats[Math.floor(stats.length*q)].toFixed(3)));
    fs.writeFileSync(dir + "/" + name + ".out", out);
  }
  const stereo = ribatPipeline(make, 2);
  for (let i=0; i<12; i++) assert.ok(stereo.run(new Float32Array(960)).every(v=>v===0));
  assert.throws(()=>stereo.run(new Float32Array(960).fill(NaN)));
  stereo.free();
})().catch(e=>{console.error(e);process.exitCode=1;});
