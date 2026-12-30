// SPDX-License-Identifier: Apache-2.0
"use strict";

// All frames start held. A clear route exists only after an explicit Off configuration.
const ribatVoice = (() => {
  const sources = new WeakMap(), holds = new Map(), encrypted = new WeakSet();
  let config, pack, link, audio, moduleReady, active, node, epoch, timer, token = 0, report;
  let last = "";
  const media = () => document.querySelectorAll("audio,video");
  function status(next) {
    if (last !== next) report?.(next, "voice");
    last = next;
  }
  function context() {
    if (!audio) audio = new AudioContext({sampleRate: 48000, latencyHint: "interactive"});
    return audio;
  }
  function source(element) {
    let input = sources.get(element);
    if (!input) {
      input = context().createMediaElementSource(element);
      sources.set(element, input);
    }
    return input;
  }
  function hold(element) {
    if (!holds.has(element)) holds.set(element, element.muted);
    element.muted = true;
  }
  function release(element) {
    if (holds.has(element)) {
      const muted = holds.get(element);
      holds.delete(element);
      element.muted = muted;
    }
  }
  function send(message) {
    try { link?.postMessage(message); } catch { close("failed"); }
  }
  function close(reason) {
    clearTimeout(timer);
    token++;
    if (active) {
      hold(active);
      sources.get(active)?.disconnect();
      active = null;
    }
    if (node) {
      node.disconnect();
      node.port.close();
      node = null;
    }
    if (epoch != null) epoch = null;
    if (reason) status(reason);
  }
  function stop(reason) {
    close(reason);
    send({stop:true});
  }
  function protect(el) {
    return encrypted.has(el) || !!el.mediaKeys;
  }
  function arm(el) {
    if (config?.enabled === false) return;
    if (el === active && node && !protect(el)) return;
    hold(el);
    if (protect(el) && config?.enabled) {
      if (el === active) stop("protected");
      return status("protected");
    }
    if (!config || el.paused || el.seeking || !el.isConnected || !link) return;
    if (el === active) return;
    stop();
    if (pack !== "ready") return status("missing");
    active = el;
    status("warming");
    try {
      const ctx = context();
      if (!ctx.audioWorklet || ctx.sampleRate !== 48000) throw Error("Format");
      ctx.resume().catch(() => { if (active === el) stop("failed"); });
      source(el).disconnect();
      moduleReady ??= ctx.audioWorklet.addModule(browser.runtime.getURL("voice-worklet.js"));
      moduleReady.catch(() => { moduleReady = null; if (active === el) stop("failed"); });
      timer = setTimeout(() => stop("failed"), 22000);
      send({start:true, token});
    } catch { stop("failed"); }
  }
  async function attach(data) {
    const el = active;
    if (!el || data.token !== token) return;
    try {
      await moduleReady;
      if (active !== el || data.token !== token || el.paused) return;
      if (protect(el)) return stop("protected");
      epoch = data.epoch;
      const channels = config.stereo ? 2 : 1;
      const next = node = new AudioWorkletNode(audio, "ribat-voice", {
        outputChannelCount:[channels], processorOptions:{epoch, channels}
      });
      next.onprocessorerror = () => { if (node === next) stop("failed"); };
      next.port.onmessage = ({data: input}) => {
        if (node !== next) return;
        if (protect(el)) return stop("protected");
        if (input.fault) return stop("failed");
        if (input.silent) return status("unreadable");
        if (input.audible) return status("filtered");
        if (input.pcm) send(input);
      };
      source(el).connect(next);
      next.connect(audio.destination);
      release(el);
      clearTimeout(timer);
      timer = setTimeout(() => { if (node === next) stop("failed"); }, 3500);
    } catch { if (active === el) stop("failed"); }
  }
  function configure(next, availability) {
    if (next && config && next.enabled === config.enabled && next.stereo === config.stereo &&
        availability === pack) return;
    stop();
    config = next;
    pack = availability;
    if (!config || config.enabled) {
      status(!config ? "failed" : pack === "ready" ? "waiting" : "missing");
      for (const el of media()) { hold(el); sources.get(el)?.disconnect(); }
      for (const el of media()) if (!el.paused) arm(el);
    } else {
      for (const el of new Set([...holds.keys(), ...media()])) {
        const input = sources.get(el);
        if (input) { input.disconnect(); input.connect(audio.destination); }
        release(el);
      }
      status("off");
    }
  }
  function connect() {
    try {
      const port = link = browser.runtime.connect({name:"ribat.pipeline"});
      port.onDisconnect.addListener(() => {
        if (port !== link) return;
        link = null;
        configure(null);
        setTimeout(connect, 500);
      });
      port.onMessage.addListener(data => {
        if (port !== link) return;
        if (data.hold) configure(null);
        else if (data.config) configure(data.config, data.pack);
        else if (data.fault) stop("failed");
        else if (data.ready) attach(data);
        else if (node && data.epoch === epoch && data.pcm) {
          if (timer) { clearTimeout(timer); timer = null; status("filtered"); }
          node.port.postMessage(data);
        }
      });
    } catch { configure(null); setTimeout(connect, 1000); }
  }
  function reset() {
    if (config?.enabled && active) {
      const el = active;
      stop("waiting");
      arm(el);
    }
  }
  for (const name of ["play","playing","pause","ended","encrypted","emptied","seeking","seeked",
                      "loadstart","ratechange","resize","volumechange","error","loadedmetadata"]) {
    document.addEventListener(name, ({target: el}) => {
      if (!(el instanceof HTMLMediaElement)) return;
      if (name === "emptied") encrypted.delete(el);
      if (name === "encrypted") encrypted.add(el);
      if (config?.enabled === false) return;
      if (name === "volumechange") {
        if (holds.has(el) && !el.muted) el.muted = true;
        return;
      }
      if (el === active && !["play","playing","loadedmetadata"].includes(name))
        stop(name === "encrypted" ? "protected" : "waiting");
      if (!["pause","ended","emptied","seeking","error","loadstart"].includes(name)) arm(el);
      else hold(el);
    }, true);
  }
  const observer = new MutationObserver(records => {
    if (active && !active.isConnected) stop("waiting");
    for (const el of holds.keys()) if (!el.isConnected) holds.delete(el);
    if (config?.enabled === false) return;
    for (const record of records) for (const item of record.addedNodes) {
      if (item instanceof HTMLMediaElement) arm(item);
      else if (item instanceof Element) for (const el of item.querySelectorAll("audio,video")) arm(el);
    }
  });
  observer.observe(document, {childList:true,subtree:true});
  for (const el of media()) hold(el);
  for (const name of ["pointerdown","keydown","touchend"]) document.addEventListener(name, () => {
    if (!config?.enabled) return;
    if (audio?.state === "suspended") audio.resume().catch(() => stop("failed"));
    if (!active) for (const el of media()) if (!el.paused) arm(el);
  }, true);
  window.addEventListener("pagehide", () => stop("waiting"));
  window.addEventListener("pageshow", () => { if (config?.enabled) for (const el of media()) arm(el); });
  window.addEventListener("popstate", reset);
  browser.runtime.onMessage.addListener(message => { if (message.ribathistory) reset(); });
  connect();
  return {context, source, allowProbe: () => config?.enabled === false,
    reporter(fn) { report = fn; if (last) report(last, "voice"); }};
})();
