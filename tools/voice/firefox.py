# SPDX-License-Identifier: Apache-2.0
"""Desktop Firefox loop smoke test with the real worklet, worker and WASM.
Run after :app:prepareVoice, passing a local pinned DeepFilterNet3 archive.
Headless Linux requires a working audio sink (a PulseAudio null sink suffices).
A same-origin MessageChannel pair stands in for WebExtension runtime ports.
"""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import threading
from playwright.sync_api import sync_playwright


class Handler(SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass


fixture = """<!doctype html>
<audio loop></audio><button onclick="player.play()">Play</button>
<script>
const player = document.querySelector('audio'), historyLog = [], peaks = [], errors = [];
let onConnect;
let sent=0, returned=0, rawPeak=0, processedPeak=0, restarts=0;
const mark=(...args)=>console.log(Math.round(performance.now()),...args);
window.Worker=class extends Worker {
  constructor(url) {
    super(url);
    this.addEventListener("message", ({data})=>{ if(!data.pcm) mark("worker",JSON.stringify(data));
      else {returned++; processedPeak=Math.max(processedPeak,...data.pcm);} });
    this.addEventListener("error", e=>mark("worker error", e.message));
  }
  postMessage(data,...args) {
    if (data.pcm) {
      sent++;
      if (data.restart) restarts++;
      rawPeak=Math.max(rawPeak, ...data.pcm);
    } else mark("send",data.model?"model":JSON.stringify(data));
    super.postMessage(data,...args);
  }
};
const event = fn => ({addListener:fn});
function port(endpoint) {
  return {name:'ribat.pipeline', sender:{id:'local'}, onDisconnect:event(()=>{}),
    onMessage:event(f=>endpoint.onmessage=e=>f(e.data)), postMessage:m=>endpoint.postMessage(m)};
}
window.browser = {runtime:{id:'local', getURL:path=>new URL(path,location.href).href,
  onConnect:event(fn=>onConnect=fn), onMessage:event(()=>{}), connect(){
    const pair=new MessageChannel();
    onConnect(port(pair.port1));
    return port(pair.port2);
  }}};
const request = window.fetch;
window.fetch = (path,options)=>request('model', options);
player.addEventListener("seeking",()=>{
  mark("Loop",ribatVoice.context().state,historyLog.at(-1),sent,returned,rawPeak,processedPeak,restarts);
});
const connect = AudioWorkletNode.prototype.connect;
AudioWorkletNode.prototype.connect = function(...args) {
  const analyser=this.context.createAnalyser();
  connect.call(this,analyser);
  const frame=new Float32Array(1024), index=peaks.length;
  peaks.push(0);
  const id=setInterval(()=>{
    if(index!==peaks.length-1) return clearInterval(id);
    analyser.getFloatTimeDomainData(frame);
    for (const x of frame) peaks[index]=Math.max(peaks[index],Math.abs(x));
  },20);
  return connect.apply(this,args);
};
</script>
<script src="voice-host.js"></script>
<script src="voice.js"></script>
<script>
ribatVoice.reporter(value=>historyLog.push(value));
const sync=download=>ribatHost.sync({enabled:true,stereo:false,download},value=>{
  if(value==='missing') setTimeout(()=>sync(true),0);
  if(value==='ready') player.src='speech.wav';
  if(value==='invalid') errors.push(value);
});
sync(false);
</script>
"""
with tempfile.TemporaryDirectory() as tmp, sync_playwright() as playwright:
    folder = Path(tmp)
    for name in ("voice-host.js", "voice.js", "voice-worker.js", "isolation.js", "voice-worklet.js"):
        shutil.copy(Path("app/src/main/assets/extensions/ribat_shield") / name, folder)
    for name in ("post.bin", "filter.bin"):
        shutil.copy(Path("app/build/generated/voice/assets/extensions/ribat_shield") / name, folder)
    shutil.copy(sys.argv[1], folder/"model")
    (folder/"index.html").write_text(fixture)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i",
                    "flite=text='The quick brown fox ran over the hill. Please listen to the sound of my voice.':voice=slt",
                    "-t", "4", "-ar", "48000", str(folder/"speech.wav")], check=True)
    server = ThreadingHTTPServer(("127.0.0.1", 0), partial(Handler, directory=tmp))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    browser = playwright.firefox.launch(headless=True)
    page = browser.new_page()
    page.on("console", lambda msg: print(msg.text, flush=True))
    page_errors = []
    page.on("pageerror", lambda error: page_errors.append(str(error)))
    page.goto(f"http://127.0.0.1:{server.server_port}/")
    try:
        assert not page.evaluate("crossOriginIsolated")
        page.wait_for_function("player.readyState >= 2")
        page.get_by_role("button").click()
        page.wait_for_function("(peaks.length>=3 && peaks.slice(-3).every(x=>x>0.001)) || historyLog.includes('failed')", timeout=90000)
        assert not page.evaluate("historyLog.includes('failed') || errors.length")
        assert page.evaluate("historyLog.includes('filtered')")
        assert not page_errors, page_errors
    finally:
        print(page.evaluate("({historyLog,peaks,errors,time:player.currentTime})"))
        browser.close()
        server.shutdown()
