// SPDX-License-Identifier: Apache-2.0
"use strict";

// Only this background endpoint can request native inference. No browsing URL
// accompanies pixels to the native classifier, and no pixels are written to disk.
const visionHost = (() => {
  const ports = new Set(), pending = new Map(), observed = new Map();
  let serial = 0, config, send;
  const relay = (port, msg) => {
    try { port.postMessage(msg); } catch { ports.delete(port); }
  };
  function finish(id, safe) {
    const item = pending.get(id);
    if (!item) return;
    pending.delete(id);
    clearTimeout(item.timer);
    relay(item.port, {job:item.job, safe:safe === true});
  }
  // A page cannot use the privileged reader as an arbitrary fetch proxy.
  browser.webRequest.onCompleted?.addListener(details => {
    if (config?.mode === 0 || details.tabId < 0 || details.statusCode !== 200) return;
    const key = details.tabId + ":" + details.frameId + ":" + details.url;
    observed.set(key, Date.now());
    if (observed.size > 512) observed.delete(observed.keys().next().value);
  }, {urls:["https://*/*"], types:["image"]});

  async function raster(port, request) {
    const url = new URL(request.url);
    url.hash = "";
    const {tab, frameId} = port.sender;
    const key = tab.id + ":" + frameId + ":" + url.href;
    if (url.protocol !== "https:" || url.username || url.password || !observed.has(key) ||
        Date.now() - observed.get(key) > 120000 || current.decide(url.href,false).reason) throw Error("Origin");
    const abort = new AbortController(), timer = setTimeout(() => abort.abort(), 6000);
    try {
      const response = await fetch(url.href, {credentials:"omit", cache:"no-store",
        redirect:"error", referrerPolicy:"no-referrer", signal:abort.signal});
      const type = response.headers.get("content-type")?.split(";")[0];
      if (!response.ok || !/^image\/(jpeg|webp|png|avif|gif)$/i.test(type)) throw Error("Type");
      const reader = response.body.getReader(), chunks = [];
      let size = 0;
      for (;;) {
        const {value, done} = await reader.read();
        if (done) break;
        if ((size += value.byteLength) > 6291456) throw Error("Limit");
        chunks.push(value);
      }
      const bitmap = await createImageBitmap(new Blob(chunks, {type}));
      try {
        const scale = Math.min(1, 640/Math.max(bitmap.width, bitmap.height));
        const canvas = document.createElement("canvas");
        canvas.width = Math.max(1,Math.round(bitmap.width * scale));
        canvas.height = Math.max(1,Math.round(bitmap.height * scale));
        canvas.getContext("2d").drawImage(bitmap,0,0,canvas.width,canvas.height);
        // Only this fetched snapshot may be shown. The original can have different cookies or pixels.
        return canvas.toDataURL("image/png");
      } finally { bitmap.close(); }
    } finally { clearTimeout(timer); abort.abort(); }
  }

  let readers = 0;
  browser.runtime.onConnect.addListener(port => {
    if (port.name !== "ribat.visual" || port.sender.id !== browser.runtime.id || !port.sender.tab) return;
    ports.add(port);
    relay(port,{config:config || null});
    port.onDisconnect.addListener(() => {
      ports.delete(port);
      for (const [id,item] of pending) if (item.port === port) finish(id,false);
    });
    port.onMessage.addListener(async request => {
      if (port.sender.frameId > 0 && (request.frameReady || typeof request.child === "string")) {
        if (!config?.mode) return;
        for (const peer of ports) if (peer !== port && peer.sender.tab.id === port.sender.tab.id)
          relay(peer,request.frameReady ? {frameReady:true} : {child:request.child});
        return;
      }
      const {job, jpeg, url} = request;
      if (!Number.isSafeInteger(job) || !config?.mode || config.pack !== "ready")
        return relay(port,{job,safe:false});
      if (url && readers < 2) {
        readers++;
        const initial = config;
        try {
          const pixels = await raster(port, request);
          if (initial === config) return relay(port,{job,pixels});
        } catch {} finally { readers--; }
        return relay(port,{job,safe:false});
      }
      if (typeof jpeg !== "string" || jpeg.length > 600000 || pending.size >= 2)
        return relay(port,{job,busy:true});
      const id = ++serial;
      pending.set(id,{port,job,timer:setTimeout(() => finish(id,false), 10000)});
      send({id,jpeg},"scan");
    });
  });
  return {
    sync(state, bridge) {
      send = bridge;
      const next = state?.vision ? {...state.vision, revision:state.ruleRevision} : null;
      if (JSON.stringify(next) === JSON.stringify(config)) return;
      for (const id of pending.keys()) finish(id,false);
      config = next;
      if (!config?.mode) observed.clear();
      for (const port of ports) relay(port,{config});
    },
    receive(msg) { finish(msg.scan, msg.safe); },
    enabled: () => !!config?.mode
  };
})();
