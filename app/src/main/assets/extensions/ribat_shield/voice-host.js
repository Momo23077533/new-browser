// SPDX-License-Identifier: Apache-2.0
"use strict";

// Only the extension origin can store the pack. No PCM or origin is persisted.
const ribatHost = (() => {
  const modelUrl = "https://raw.githubusercontent.com/Rikorose/DeepFilterNet/7b14b895fe7fc42cab72b4a4c1e49c982bd6404b/models/DeepFilterNet3_onnx.tar.gz";
  const hash = "c94d91f70911001c946e0fabb4aa9adc37045f45a03b56008cb0c8244cb63616";
  const ports = new Set();
  let token, settings, pack, report, state = "checking", owner, worker, loaded, epoch = 0, timer;
  function cache(value) {
    return new Promise((resolve, reject) => {
      const req = indexedDB.open("ribat.voice", 1);
      req.onupgradeneeded = () => req.result.createObjectStore("weights");
      req.onerror = req.onblocked = reject;
      req.onsuccess = () => {
        const db = req.result;
        const tx = db.transaction("weights", value ? "readwrite" : "readonly");
        const store = tx.objectStore("weights");
        const op = value ? store.put(value, hash) : store.get(hash);
        tx.oncomplete = () => { db.close(); resolve(op.result); };
        tx.onabort = () => { db.close(); reject(tx.error); };
      };
    });
  }
  function inform(port) {
    if (settings) {
      try { port.postMessage({config: settings, pack: state}); }
      catch { ports.delete(port); }
    }
  }
  function status(next) {
    state = next;
    report?.(state, "pack");
    for (const port of ports) inform(port);
  }
  async function verify(bytes) {
    if (!(bytes instanceof Uint8Array) || bytes.length !== 7983136) throw Error("Size");
    const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", bytes));
    if (Array.from(digest, x=>x.toString(16).padStart(2,"0")).join("") !== hash) throw Error("Digest");
    return bytes;
  }
  async function install(download) {
    status(download ? "downloading" : "checking");
    try {
      let bytes;
      if (download) {
        const controller = new AbortController();
        const timeout = setTimeout(() => controller.abort(), 120000);
        try {
          const res = await fetch(modelUrl, {credentials: "omit", redirect: "error",
            cache: "no-store", referrerPolicy: "no-referrer", signal: controller.signal});
          if (!res.ok) throw Error("Download");
          const reader = res.body.getReader();
          bytes = new Uint8Array(7983136);
          let offset = 0;
          while (true) {
            const {value, done} = await reader.read();
            if (done) break;
            bytes.set(value, offset);
            offset += value.length;
          }
          if (offset !== bytes.length) throw Error("Truncated");
        } finally { clearTimeout(timeout); controller.abort(); }
        await cache(await verify(bytes));
      }
      bytes = await cache();
      if (!bytes) return status("missing");
      pack = await verify(bytes);
      status("ready");
    } catch { pack = null; status("invalid"); }
  }
  function shutdown() {
    clearTimeout(timer);
    worker?.terminate();
    worker = owner = null;
    loaded = false;
    epoch++;
  }
  function fail() {
    const previous = owner;
    shutdown();
    previous?.postMessage({fault: true, token});
  }
  function reset(loopEpoch) {
    worker.postMessage({reset: true, epoch, loopEpoch, channels: settings.stereo ? 2 : 1});
  }
  function acquire(port, nextToken, loopEpoch) {
    if (!settings?.enabled || !pack) return port.postMessage({fault: true, token: nextToken});
    if (owner && owner !== port) owner.postMessage({replaced: true, token});
    token = nextToken;
    owner = port;
    epoch++;
    clearTimeout(timer);
    timer = setTimeout(fail, 45000);
    if (loaded) return reset(loopEpoch);
    if (worker) return;
    const instance = worker = new Worker(browser.runtime.getURL("voice-worker.js"));
    instance.onerror = instance.onmessageerror = () => { if (worker === instance) fail(); };
    instance.onmessage = ({data}) => {
      if (worker !== instance) return;
      if (data.fault) return fail();
      if (data.loaded) {
        loaded = true;
        if (owner) reset();
      } else if (owner && data.epoch === epoch) {
        if (data.ready) clearTimeout(timer);
        owner.postMessage({...data, token});
      }
    };
    worker.postMessage({model: pack});
  }
  browser.runtime.onConnect.addListener(port => {
    if (port.name !== "ribat.pipeline" || port.sender.id !== browser.runtime.id) return;
    ports.add(port);
    inform(port);
    port.onDisconnect.addListener(() => {
      ports.delete(port);
      if (port === owner) shutdown();
    });
    port.onMessage.addListener(data => {
      try {
        if (data.start) acquire(port, data.token, data.loopEpoch);
        else if (port === owner && data.stop) {
          owner = null;
          epoch++;
          clearTimeout(timer);
          timer = setTimeout(shutdown, 15000);
        } else if (port === owner && data.epoch === epoch && data.pcm) {
          worker.postMessage(data, [data.pcm.buffer]);
        }
      } catch { fail(); }
    });
  });
  return {
    sync(config, send) {
      if (!config) { settings = null; shutdown(); for (const port of ports) port.postMessage({hold:true}); return; }
      const first = !report;
      report = send;
      if (!config.enabled || settings?.stereo !== config.stereo) shutdown();
      settings = {enabled: config.enabled, stereo: config.stereo};
      if (first) install(false);
      else if (config.download && ["missing","invalid"].includes(state)) install(true);
      else status(state);
    }
  };
})();
