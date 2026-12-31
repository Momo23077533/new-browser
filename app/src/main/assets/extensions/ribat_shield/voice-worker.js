// SPDX-License-Identifier: Apache-2.0
"use strict";
importScripts("isolation.js");

let make, pipeline, epoch, channels, used;
async function load(bytes) {
  const assets = await Promise.all(["filter.bin", "post.bin"].map(async name => {
    const res = await fetch(new URL(name, self.location.href));
    if (!res.ok) throw Error("Missing runtime");
    return new Uint8Array(await res.arrayBuffer());
  }));
  assets[0].set(bytes, 17488783);
  const expected = ["596034b83a03b546f33daa14b791bcdb59655cb3a07053ac39ddb0ba42c52fa4",
    "ee49c22e3e441e896506acef5734807e7c6a3df2c6bdc1fdcf7f0a4ccf488583"];
  for (const [i, blob] of assets.entries()) {
    const digest = await crypto.subtle.digest("SHA-256", blob);
    const hash = Array.from(new Uint8Array(digest), x => x.toString(16).padStart(2, "0")).join("");
    if (hash !== expected[i]) throw Error("Runtime verification failed");
  }
  make = await ribatNetworks(...assets);
}
self.onmessage = async ({data}) => {
  try {
    if (data.model) {
      await load(data.model);
      postMessage({loaded: true});
    } else if (data.reset) {
      // A slow cold start may span several loops. A pristine model needs no reset.
      if (!pipeline || channels !== data.channels || (used && data.loopEpoch !== epoch)) {
        pipeline?.free();
        channels = data.channels;
        pipeline = ribatPipeline(make, channels);
        used = false;
      } else if (used) {
        pipeline.reprime();
      }
      epoch = data.epoch;
      postMessage({ready: true, epoch});
    } else if (data.epoch === epoch && pipeline) {
      if (data.restart) pipeline.reprime();
      used = true;
      const pcm = pipeline.run(data.pcm);
      postMessage({epoch, pcm}, [pcm.buffer]);
    }
  } catch {
    postMessage({fault: true});
    self.close();
  }
};
