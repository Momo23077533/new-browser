// SPDX-License-Identifier: Apache-2.0
"use strict";

(() => {
  let enabled = false;
  let audio;
  let moduleReady;
  let frameTimer;
  let budget = 24;
  let resetAt = 0;
  let number = 0;
  const tracks = new WeakMap();
  const seen = new WeakMap();
  const frames = new WeakMap();
  browser.runtime.onMessage.addListener(message => {
    if (message.ribathistory && message.source === location.href && message.destination) {
      location.replace(message.destination);
    }
  });
  let feeds;
  function applyFeeds() {
    if (!document.documentElement || !feeds) return;
    document.documentElement.toggleAttribute("data-ribat-show-shorts", !feeds.shorts);
    document.documentElement.toggleAttribute("data-ribat-show-reels", !feeds.reels);
  }
  document.addEventListener("DOMContentLoaded", applyFeeds, {once: true});
  const bridge = ribatBridge(state => {
    ribatVoice.reporter(bridge);
    feeds = state.feeds;
    applyFeeds();
    if (enabled !== (state.diagnostics && !state.voice.enabled)) {
      enabled = state.diagnostics && !state.voice.enabled;
      if (enabled) start();
      else stop();
    }
    document.documentElement?.setAttribute("data-ribat-ready", "");
  });

  ribatVoice.reporter(bridge);
  if (typeof ribatVisual !== "undefined") ribatVisual.reporter(bridge);
  function log(text) {
    if (!enabled) return;
    if (performance.now() >= resetAt) {
      budget = 24;
      resetAt = performance.now() + 1000;
    }
    if (budget-- > 0) bridge(text);
  }

  function sourceKind(element) {
    if (location.protocol === "moz-extension:" && element.dataset.ribatType) return element.dataset.ribatType;
    if (element.mediaKeys) return "protected";
    if (element.srcObject) return "stream";
    if (element.currentSrc.startsWith("blob:")) return "blob/MSE candidate";
    return "direct";
  }

  function audioContext() {
    if (!audio) {
      audio = ribatVoice.context();
      audio.onstatechange = () => log("Context " + audio.state);
    }
    return audio;
  }

  function resume() {
    if (enabled && audio?.state === "suspended") {
      audio.resume().catch(error => log("Resume " + error.name));
    }
  }

  async function sample(element) {
    if (!ribatVoice.allowProbe() || !enabled || element.paused || !element.isConnected) return;
    if (element.mediaKeys) return log("Audio protected · skipped");
    if (tracks.has(element)) {
      resume();
      return;
    }
    const track = {id: ++number};
    tracks.set(element, track);
    try {
      audioContext();
      resume();
      if (!audio.audioWorklet) throw new DOMException("", "NotSupportedError");
      moduleReady ??= audio.audioWorklet.addModule(browser.runtime.getURL("rms.js"));
      await moduleReady;
      if (!enabled || !ribatVoice.allowProbe() || !element.isConnected) {
        tracks.delete(element);
        return;
      }
      const node = new AudioWorkletNode(audio, "ribat-rms", {outputChannelCount: [2]});
      node.port.onmessage = ({data}) => {
        if (element.paused || !element.isConnected) return;
        const level = data === null ? "no input" : data === 0 ? "0 (silent)" : data.toFixed(5);
        log("AudioWorklet #" + track.id + " " + sourceKind(element) + " RMS " + level +
            " · " + document.visibilityState);
      };
      // Only reroute after module and processor initialization have succeeded.
      const input = ribatVoice.source(element);
      input.disconnect();
      track.node = node;
      input.connect(node);
      node.connect(audio.destination);
      node.onprocessorerror = () => {
        input.disconnect(node);
        if (enabled && ribatVoice.allowProbe()) input.connect(audio.destination);
        log("Processor failed · routing restored");
      };
      log("Attached #" + track.id + " " + audio.sampleRate + " Hz · " + audio.state);
    } catch (error) {
      log("Audio attach " + error.name);
    }
  }

  function read(source, kind) {
    if (source.mediaKeys) return log(kind + " protected");
    try {
      const canvas = document.createElement("canvas");
      canvas.width = canvas.height = 1;
      const ctx = canvas.getContext("2d", {willReadFrequently: true});
      ctx.drawImage(source, 0, 0, 1, 1);
      ctx.getImageData(0, 0, 1, 1);
      log(kind + " readable");
    } catch (error) {
      log(kind + (error.name === "SecurityError" ? " CORS-tainted" : " unavailable " + error.name));
    }
  }

  function frame(video) {
    if (!enabled || !video.isConnected || video.paused || frames.has(video)) return;
    if (!video.requestVideoFrameCallback) {
      if (video.readyState >= 2) read(video, "Video fallback");
      video.removeAttribute("data-ribat-frame");
      return;
    }
    const tick = time => {
      frames.delete(video);
      if (!enabled || !video.isConnected || video.paused) return;
      const last = seen.get(video)?.time || 0;
      if (!last || time - last > 2000) {
        read(video, "Video frame");
        video.removeAttribute("data-ribat-frame");
        if (seen.has(video)) seen.get(video).time = time;
      }
      frame(video);
    };
    frames.set(video, video.requestVideoFrameCallback(tick));
  }

  function inspect(element, url, kind) {
    const state = seen.get(element) || {};
    if (state[kind] === url && element.hasAttribute("data-ribat-seen")) return;
    state[kind] = url;
    seen.set(element, state);
    element.removeAttribute("data-ribat-seen");
    const masked = getComputedStyle(element).opacity === "0";
    log(kind + " mask " + (masked ? "observed" : "late/unavailable"));
    const finish = () => {
      if (enabled && state[kind] === url) element.setAttribute("data-ribat-seen", "");
    };
    if (!url) {
      finish();
    } else if (kind === "Image") {
      if (element.complete && element.naturalWidth) {
        read(element, kind);
        finish();
      } else {
        element.addEventListener("load", () => { read(element, kind); finish(); }, {once: true});
      }
    } else {
      const image = new Image();
      image.referrerPolicy = "no-referrer";
      image.onload = () => { if (enabled) read(image, kind); finish(); };
      image.onerror = () => { log(kind + " unavailable"); finish(); };
      image.src = url;
    }
    // The probe measures masking, then restores visibility even for inaccessible pixels.
    setTimeout(finish, 1400);
  }

  function scan(root, subtree = true) {
    if (!enabled || !(root instanceof Element)) return;
    const visit = element => {
      if (element instanceof HTMLMediaElement) {
        sample(element);
        if (element instanceof HTMLVideoElement) {
          inspect(element, element.poster, "Poster");
          frame(element);
        }
      } else if (element instanceof HTMLImageElement) {
        inspect(element, element.currentSrc || element.src, "Image");
      }
      const bg = getComputedStyle(element).backgroundImage;
      const match = /^url\("([^"]+)"\)/.exec(bg);
      if (match) {
        element.setAttribute("data-ribat-bg", "");
        inspect(element, match[1], "CSS background");
      }
    };
    visit(root);
    if (!subtree) return;
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
    let left = 600;
    while (left-- && walker.nextNode()) visit(walker.currentNode);
  }

  const observer = new MutationObserver(changes => {
    for (const change of changes) {
      if (change.type === "attributes") scan(change.target, false);
      else for (const node of change.addedNodes) scan(node);
    }
  });

  function start() {
    const root = document.documentElement;
    if (!root) {
      document.addEventListener("DOMContentLoaded", () => { if (enabled) start(); }, {once: true});
      return;
    }
    root.setAttribute("data-ribat-probe", "");
    const style = document.createElement("style");
    style.id = "ribat-probe-css";
    style.textContent = "video[data-ribat-frame],:root[data-ribat-probe] :is(img,video,[data-ribat-bg]):not([data-ribat-seen]){opacity:0!important}";
    root.append(style);
    observer.observe(root, {subtree: true, childList: true, attributes: true,
      attributeFilter: ["src", "srcset", "poster", "style", "class"]});
    scan(root);
    frameTimer = setInterval(() => {
      for (const media of document.querySelectorAll("video,audio")) {
        if (media.paused) continue;
        sample(media);
        if (media instanceof HTMLVideoElement && !media.requestVideoFrameCallback) frame(media);
      }
      if (audio && audio.state !== "running") log("Context " + audio.state);
    }, 3000);
  }

  function stop() {
    observer.disconnect();
    clearInterval(frameTimer);
    document.getElementById("ribat-probe-css")?.remove();
    document.documentElement?.removeAttribute("data-ribat-probe");
    for (const element of document.querySelectorAll("[data-ribat-seen],[data-ribat-bg],[data-ribat-frame]")) {
      element.removeAttribute("data-ribat-frame");
      element.removeAttribute("data-ribat-seen");
      element.removeAttribute("data-ribat-bg");
    }
  }

  for (const type of ["play", "playing", "loadedmetadata", "seeking", "seeked",
                       "waiting", "emptied", "pause", "ended", "encrypted", "error"]) {
    document.addEventListener(type, ({target}) => {
      if (!enabled || !(target instanceof HTMLMediaElement)) return;
      log(type + " · " + sourceKind(target));
      if (type === "seeking" || type === "emptied") tracks.get(target)?.node?.port.postMessage("reset");
      if (target instanceof HTMLVideoElement && (type === "play" || type === "seeking")) {
        target.setAttribute("data-ribat-frame", "");
        log("Video pre-display mask " + (getComputedStyle(target).opacity === "0" ? "observed" : "late"));
        setTimeout(() => target.removeAttribute("data-ribat-frame"), 1500);
      }
      if (type === "playing" || type === "seeked") scan(target);
    }, true);
  }
  for (const type of ["pointerdown", "keydown", "touchend"]) {
    document.addEventListener(type, () => {
      if (!enabled) return;
      audioContext();
      resume();
    }, {capture: true, passive: true});
  }
  document.addEventListener("visibilitychange", () => log("Page " + document.visibilityState));
  function transition() {
    if (!enabled) return;
    log(location.pathname.startsWith("/shorts/") ? "Short-form transition" : "SPA transition");
    scan(document.documentElement);
  }
  browser.runtime.onMessage.addListener(message => { if (message.ribathistory) transition(); });
  window.addEventListener("popstate", transition);
  window.addEventListener("pageshow", transition);
})();
