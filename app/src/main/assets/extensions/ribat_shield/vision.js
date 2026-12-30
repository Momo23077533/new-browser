// SPDX-License-Identifier: Apache-2.0
"use strict";

// Originals stay covered. Even a safe result only paints the exact sampled
// bitmap, never a live video, an animated image or a second URL response.
const ribatVisual = (() => {
  const core = "img,video,canvas,svg";
  const stamps = new WeakMap();
  const live = new Map(), roots = new Map(), jobs = new Map(), cache = new Map();
  const own = new WeakSet(), queue = new Set();
  const off = "data-ribat-visual-off";
  const shadowMask = `
    img,video,canvas,svg,object,embed {opacity:0!important;filter:opacity(0)!important;transition:none!important}
    *,*::before,*::after {background-size:0 0!important;background-repeat:no-repeat!important;
      border-image-source:none!important;list-style-image:none!important}`;
  let port, config, report, last, timer, pending = 0, serial = 0, fastUntil = 0, lastScroll = 0;
  const ready = () => config?.mode && config.pack === "ready";
  const running = () => config?.mode !== 0;
  const level = state => { if (state !== last) report?.(last = state,"visualState"); };
  const media = el => el.matches(core) && !(el.localName === "svg" && el.ownerSVGElement);
  const streaming = el => el.localName === "canvas" || el.localName === "video" && !el.paused;
  const distance = el => {
    const r = el.getBoundingClientRect();
    return Math.max(0,-r.bottom,r.top-innerHeight,-r.right,r.left-innerWidth);
  };
  const background = el => {
    const value = getComputedStyle(el).backgroundImage;
    return /^url\("([^"]+)"\)$/.exec(value)?.[1] || "";
  };
  function key(el) {
    if (el.localName === "img") return el.currentSrc || el.src;
    if (el.localName === "video") return el.currentSrc + "|" + el.poster + "|" + el.videoWidth + "x" + el.videoHeight;
    return media(el) ? el.localName : background(el);
  }

  function remove(item) {
    if (!item) return;
    item.version++;
    if (item.box) {
      item.el.removeAttribute("data-ribat-background");
      resize.unobserve(item.el);
      item.box.remove();
    }
    item.box = null;
    item.votes = 0;
    item.manual = false;
    clearTimeout(item.repeat);
    clearTimeout(item.expire);
    queue.delete(item);
  }
  function discard(el) {
    remove(live.get(el));
    live.delete(el);
  }
  function invalidate(el) {
    discard(el);
    if (ready() && el.isConnected && distance(el) <= 300) consider(el);
  }
  function submit(item, delay = 0) {
    if (!ready() || live.get(item.el) !== item) return;
    clearTimeout(item.repeat);
    if (delay) {
      item.repeat = setTimeout(() => submit(item),delay);
      return;
    }
    if (item.busy) return;
    queue.add(item);
    clearTimeout(timer);
    timer = setTimeout(pump,0);
  }
  function consider(el) {
    if (!ready() || own.has(el) || live.has(el) || !el.isConnected) return;
    const r = el.getBoundingClientRect();
    if (r.width < 1 || r.height < 1 || (!media(el) && !background(el))) return;
    const item = {el, votes:0, version:0, source:key(el)};
    live.set(el,item);
    submit(item);
  }
  const viewport = new IntersectionObserver(entries => {
    for (const entry of entries) {
      if (entry.isIntersecting) consider(entry.target);
      else discard(entry.target);
    }
  },{rootMargin:"300px"});
  const resize = new ResizeObserver(entries => {
    for (const {target:el} of entries) if (live.get(el)?.box) position(live.get(el));
  });

  function position(item) {
    const {box,el} = item;
    if (!box) return;
    const bg = !media(el), r = el.getBoundingClientRect();
    const parent = box.offsetParent;
    const initial = !parent || (parent === document.body && getComputedStyle(parent).position === "static");
    const base = parent?.getBoundingClientRect();
    const x = initial ? r.left + scrollX : r.left - base.left + parent.scrollLeft - parent.clientLeft;
    const y = initial ? r.top + scrollY : r.top - base.top + parent.scrollTop - parent.clientTop;
    box.style.cssText = `all:initial!important;position:absolute!important;display:block!important;
      pointer-events:none!important;overflow:hidden!important;left:${x}px!important;top:${y}px!important;
      width:${r.width}px!important;height:${r.height}px!important;z-index:${bg ? -1 : "auto"}!important;
      border-radius:${getComputedStyle(el).borderRadius}!important`;
  }
  function paint(item, frame) {
    const el = item.el, bg = !media(el);
    if (!item.box) {
      const box = item.box = document.createElement("ribat-preview");
      own.add(box);
      box.setAttribute("aria-hidden","true");
      item.shadow = box.attachShadow({mode:"closed"});
      if (bg) {
        el.setAttribute("data-ribat-background","");
        el.prepend(box);
      }
      else (el.parentElement?.localName === "picture" ? el.parentElement : el).after(box);
      position(item);
      resize.observe(el);
    }
    const fit = bg ? "cover" : el.localName === "video" ? "contain" : getComputedStyle(el).objectFit;
    frame.style.cssText = "display:block;width:100%;height:100%;object-fit:" + fit;
    item.shadow.replaceChildren(frame);
  }

  function request(data) {
    return new Promise((resolve,reject) => {
      const job = ++serial;
      const timeout = setTimeout(() => { jobs.delete(job); reject(Error("Timeout")); },12000);
      jobs.set(job, value => { clearTimeout(timeout); resolve(value); });
      try { port.postMessage({job,...data}); }
      catch { clearTimeout(timeout); jobs.delete(job); reject(Error("Port")); }
    });
  }
  async function image(url) {
    const img = new Image();
    img.src = url;
    await img.decode();
    return img;
  }
  function raster(source) {
    const w = source.videoWidth || source.naturalWidth || source.width;
    const h = source.videoHeight || source.naturalHeight || source.height;
    if (!w || !h) throw Error("No frame");
    const scale = Math.min(1,640/Math.max(w,h));
    const canvas = document.createElement("canvas");
    canvas.width = Math.max(1,Math.round(w*scale));
    canvas.height = Math.max(1,Math.round(h*scale));
    const ctx = canvas.getContext("2d",{willReadFrequently:true});
    ctx.drawImage(source,0,0,canvas.width,canvas.height);
    return {canvas,bytes:ctx.getImageData(0,0,canvas.width,canvas.height).data};
  }
  async function capture(el) {
    let src = el, url;
    if (el.localName === "video") {
      if (el.mediaKeys || el.seeking || protectedMedia.has(el)) throw Error("Protected");
      if (el.readyState < 2 || (el.poster && el.paused && el.currentTime === 0)) {
        if (!el.poster) throw Error("Waiting");
        url = el.poster;
      }
    } else if (el.localName === "img") {
      if (!el.complete || !el.naturalWidth) throw Error("Loading");
      url = el.currentSrc || el.src;
    } else if (el.localName === "svg") {
      const xml = new XMLSerializer().serializeToString(el);
      if (xml.length > 200000 || /<foreignObject|<script|(?:href|url)\s*[=(]\s*["']?(?!#)/i.test(xml))
        throw Error("External vector");
      src = await image("data:image/svg+xml;charset=utf-8,"+encodeURIComponent(xml));
    } else if (el.localName !== "canvas") url = background(el);
    if (url && el.localName !== "img") src = await image(url);
    try { return raster(src); }
    catch (error) {
      if (!url || !/^https:\/\//i.test(url)) throw error;
      const answer = await request({url});
      if (!answer.pixels) throw Error("Unreadable");
      return raster(await image(answer.pixels));
    }
  }

  // Accept solid fills and simple, solid rectangular bars. A limited palette
  // alone is insufficient: silhouettes and line art still require inference.
  function geometric(bytes, width) {
    const data = new Uint32Array(bytes.buffer, bytes.byteOffset, bytes.byteLength/4);
    const bars = new Map();
    for (let i=1;i<data.length;i++) {
      const color = data[i];
      if (color === data[0]) continue;
      const x = i%width, y = Math.floor(i/width);
      let bar = bars.get(color);
      if (!bar) {
        if (bars.size >= 6) return false;
        bar = {left:x,right:x,top:y,bottom:y,count:0};
        bars.set(color,bar);
      }
      bar.left=Math.min(x,bar.left); bar.right=Math.max(x,bar.right);
      bar.bottom=y; bar.count++;
    }
    for (const bar of bars.values()) {
      if ((bar.right-bar.left+1)*(bar.bottom-bar.top+1) !== bar.count) return false;
      if (bars.size>1 && bar.bottom!==data.length/width-1) return false;
    }
    return true;
  }
  async function classify({canvas,bytes}, source) {
    if (geometric(bytes,canvas.width)) return true;
    const digest = await crypto.subtle.digest("SHA-256",bytes);
    const hash = Array.from(new Uint8Array(digest), x=>x.toString(16).padStart(2,"0")).join("");
    let canonical = "";
    try { const u = new URL(source); u.hash=""; if (/^https?:$/.test(u.protocol)) canonical=u.href; } catch {}
    const id = config.mode + ":" + canonical + ":" + canvas.width + ":" + canvas.height + ":" + hash;
    if (cache.has(id)) return cache.get(id);
    const jpeg = canvas.toDataURL("image/jpeg",.90).split(",")[1];
    const result = await request({jpeg});
    if (result.busy) return null;
    const safe = result.safe === true;
    cache.set(id,safe);
    if (cache.size > 192) cache.delete(cache.keys().next().value);
    return safe;
  }
  async function scan(item) {
    const {el,version,source} = item;
    const valid = () => ready() && live.get(el) === item && version === item.version &&
      el.isConnected && key(el) === source;
    let frame, safe = false;
    try {
      let deadline;
      try {
        frame = await Promise.race([capture(el),new Promise((_,fail) => {
          deadline = setTimeout(() => fail(Error("Decode timeout")),9000);
        })]);
      } finally { clearTimeout(deadline); }
      if (!valid()) {
        if (live.get(el) === item && source !== key(el)) invalidate(el);
        return;
      }
      safe = item.manual && !config.locked || await classify(frame,source);
    } catch {}
    if (!valid()) {
      if (live.get(el) === item && source !== key(el)) invalidate(el);
      return;
    }
    if (safe === null) return submit(item,160);
    const moving = streaming(el);
    if (safe && (!moving || ++item.votes >= 2)) {
      paint(item,frame.canvas);
      level(item.manual ? "manual" : "clear");
      clearTimeout(item.expire);
      if (moving) item.expire = setTimeout(() => { if (valid()) invalidate(el); },2500);
    } else if (!safe) {
      remove(item);
      level("blocked");
    }
    if (moving) submit(item,220);
  }
  function pump() {
    if (!ready() || document.hidden) return;
    const cap = performance.now() < fastUntil ? 1 : 2;
    const sorted = [...queue].map(i=>[i,distance(i.el)]).sort((a,b)=>a[1]-b[1]);
    for (const [item,d] of sorted) {
      if (pending >= cap) break;
      queue.delete(item);
      if (!item.el.isConnected || d>300) { discard(item.el); continue; }
      if (key(item.el)!==item.source) { invalidate(item.el); continue; }
      pending++;
      item.busy = true;
      scan(item).catch(() => { remove(item); level("blocked"); }).finally(() => {
        item.busy = false;
        pending--;
        if (queue.size) pump();
      });
    }
  }

  // A blob/data/srcdoc child must independently reach this extension through
  // the background port before its parent can remove the frame-level cover.
  const framed = new Map();
  function challenge(frame) {
    if (!frame.matches('iframe,frame')) return;
    framed.delete(stamps.get(frame));
    frame.removeAttribute("data-ribat-framed");
    if (!running() || (!frame.hasAttribute("srcdoc") && !/^(data|blob):/i.test(frame.src))) return;
    const nonce = Array.from(crypto.getRandomValues(new Uint32Array(4))).join("-");
    stamps.set(frame,nonce);
    framed.set(nonce,frame);
    if (framed.size > 128) framed.delete(framed.keys().next().value);
    frame.contentWindow?.postMessage({ribatChild:nonce},"*");
  }
  window.addEventListener("message",event => {
    const nonce = event.data?.ribatChild;
    if (event.source !== parent || parent === window || typeof nonce !== "string" ||
        !/^\d{1,10}(-\d{1,10}){3}$/.test(nonce) || !config?.mode || !document.documentElement ||
        document.documentElement.hasAttribute(off)) return;
    port?.postMessage({child:nonce});
  });
  const protectedMedia = new WeakSet();
  function event({target:el,type}) {
    if (!(el instanceof Element)) return;
    if (type === "load" && el.matches("iframe,frame")) challenge(el);
    if (el.localName === "video") {
      if (type === "encrypted") protectedMedia.add(el);
      if (type === "emptied") protectedMedia.delete(el);
    }
    if (media(el)) invalidate(el);
    if (el.matches("style,link")) refresh();
  }
  const events = ["load","error","loadedmetadata","loadeddata","encrypted","seeking","seeked",
    "playing","pause","resize","ratechange","emptied","loadstart","ended"];
  function inspect(el) {
    if (own.has(el)) return;
    if (el.matches("iframe,frame")) challenge(el);
    let root = el.shadowRoot;
    if (!root) {
      try { root = browser.dom?.openOrClosedShadowRoot?.(el); } catch {}
    }
    if (root) watch(root);
    if (ready()) viewport.observe(el);
  }
  function walk(node) {
    if (own.has(node)) return;
    if (node instanceof Element) inspect(node);
    for (const el of node.querySelectorAll?.("*") || []) inspect(el);
  }
  function mask(root) {
    if (root === document) {
      document.documentElement?.toggleAttribute(off,!running());
      return;
    }
    const info = roots.get(root);
    if (!running()) { info.style?.remove(); return; }
    if (info.style?.isConnected) return;
    const style = info.style = document.createElement("style");
    own.add(style);
    style.textContent = shadowMask;
    root.prepend(style);
  }
  function watch(root) {
    if (roots.has(root) || own.has(root.host)) return;
    const observer = new MutationObserver(records => {
      if (root === document && !document.documentElement) return;
      mask(root);
      if (!running()) return;
      for (const record of records) {
        const el = record.target;
        if (own.has(el)) continue;
        if (record.type === "childList") {
          for (const item of record.addedNodes) walk(item);
          for (const item of record.removedNodes) if (item instanceof Element && !own.has(item)) {
            for (const candidate of [item,...item.querySelectorAll("*")]) {
              viewport.unobserve(candidate);
              resize.unobserve(candidate);
              discard(candidate);
            }
          }
        } else if (el.matches?.("iframe,frame") && ["src","srcdoc"].includes(record.attributeName)) {
          challenge(el);
        } else if (el.localName === "source") {
          for (const item of el.parentElement?.querySelectorAll("img,video") || []) invalidate(item);
        } else if (media(el) || live.has(el) || el.ownerSVGElement) invalidate(el.ownerSVGElement || el);
        else if (ready() && distance(el)<=300) consider(el);
      }
    });
    roots.set(root,{observer});
    mask(root);
    observer.observe(root,{subtree:true,childList:true,attributes:true,
      attributeFilter:["src","srcdoc","srcset","sizes","poster","href","style","class","width","height",off]});
    for (const name of events) root.addEventListener(name,event,true);
    walk(root);
  }
  function refresh() {
    for (const el of live.keys()) discard(el);
    viewport.disconnect();
    resize.disconnect();
    queue.clear();
    framed.clear();
    for (const root of roots.keys()) {
      if (root.host && !root.host.isConnected) {
        roots.get(root).observer.disconnect();
        roots.delete(root);
      } else {
        mask(root);
        if (ready()) walk(root);
      }
    }
  }

  function configure(next) {
    config = next && [0,1,2,3].includes(next.mode) ? next : null;
    cache.clear();
    last = "";
    refresh();
    if (running()) level("waiting");
    if (window !== parent && config?.mode) port?.postMessage({frameReady:true});
  }
  function connect() {
    try {
      const endpoint = port = browser.runtime.connect({name:"ribat.visual"});
      endpoint.onMessage.addListener(msg => {
        if (port !== endpoint) return;
        if (msg.child) {
          const frame = framed.get(msg.child);
          framed.delete(msg.child);
          if (frame?.isConnected && running()) frame.setAttribute("data-ribat-framed","");
        } else if (msg.frameReady) {
          for (const frame of document.querySelectorAll("iframe,frame")) challenge(frame);
        } else if ("config" in msg) configure(msg.config);
        else {
          jobs.get(msg.job)?.(msg);
          jobs.delete(msg.job);
        }
      });
      endpoint.onDisconnect.addListener(() => {
        if (port !== endpoint) return;
        port = null;
        configure(null);
        setTimeout(connect,500);
      });
    } catch { configure(null); setTimeout(connect,1000); }
  }
  // Observe roots attached to existing hosts before their first descendants are painted.
  {
    try {
      const page = window.wrappedJSObject || window;
      const proto = page.Element.prototype, attach = proto.attachShadow;
      function guarded(options) {
        const root = attach.call(this,options);
        if (running() && !own.has(this)) watch(root);
        return root;
      }
      if (window.wrappedJSObject && typeof exportFunction === "function")
        exportFunction(guarded,proto,{defineAs:"attachShadow"});
      else proto.attachShadow = guarded;
    } catch {}
  }
  watch(document);
  connect();
  document.addEventListener("scroll",() => {
    const now = performance.now();
    if (now-lastScroll < 100) fastUntil=now+220;
    lastScroll=now;
  },true);
  document.addEventListener("visibilitychange",() => { if (!document.hidden) refresh(); });
  window.addEventListener("popstate",refresh);
  window.addEventListener("pagehide",() => { cache.clear(); for (const el of live.keys()) discard(el); });
  window.addEventListener("pageshow",refresh);
  browser.runtime.onMessage.addListener(msg => { if (msg.ribathistory) refresh(); });
  let hold;
  function cancel() { clearTimeout(hold); }
  document.addEventListener("pointerdown",event => {
    cancel();
    const el = event.composedPath()[0];
    if (!event.isTrusted || el?.localName !== "img" || !ready() || config.locked) return;
    const src = key(el);
    hold = setTimeout(() => {
      const item = live.get(el);
      if (!item || !ready() || config.locked || key(el) !== src) return;
      const show = !item.box;
      remove(item);
      if (show) {
        const fresh = {el,source:src,manual:true,votes:0,version:0};
        live.set(el,fresh);
        submit(fresh);
      } else level("blocked");
    },550);
  },true);
  for (const event of ["pointerup","pointercancel","scroll"]) document.addEventListener(event,cancel,true);
  return {reporter(fn) { report=fn; if (last) report(last,"visualState"); }};
})();
