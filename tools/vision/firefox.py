# SPDX-License-Identifier: Apache-2.0
"""Install the real all-frame scripts in a disposable desktop Firefox profile.
Replace the Android bridge with deterministic test replies.
"""
import zipfile
import json
import os
from pathlib import Path
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from marionette_driver.marionette import Marionette
from marionette_driver.addons import Addons

base = Path("app/src/main/assets/extensions/ribat_shield")
manifest = json.loads((base / "manifest.json").read_text())
manifest["permissions"] = ["https://*/*","http://*/*","webRequest"]
manifest["content_scripts"] = manifest["content_scripts"][:1]
manifest["background"]["scripts"] = ["vision-host.js","fixture.js"]
manifest.pop("web_accessible_resources")
background = """
const current = {decide:()=>({})};
visionHost.sync({ruleRevision:1, vision:{mode:3, locked:true, pack:"ready"}},
  job => setTimeout(()=>visionHost.receive({scan:job.id,safe:job.jpeg?.startsWith("/9j/")}),50));
"""
frame = '<body><canvas width=32 height=32></canvas></body>'
html = '''<!doctype html><body><img width=24 height=24><video></video><div id="shadow"></div>
<canvas width="24" height="24"></canvas>
<iframe src="/child"></iframe>
<iframe srcdoc="<canvas></canvas>"></iframe>
<iframe src="data:text/html,%3Ccanvas%3E%3C/canvas%3E"></iframe>
<script>
const raster=document.querySelector("canvas");
const ctx=raster.getContext("2d");
for (let i=0;i<24;i++) {
  ctx.fillStyle="rgb("+i+",0,0)";
  ctx.fillRect(i,0,1,24);
}
const f=document.body.appendChild(document.createElement("iframe"));
f.src=URL.createObjectURL(new Blob(["<canvas></canvas>"],{type:"text/html"}));
const host=document.getElementById("shadow");
host.attachShadow({mode:"open"}).innerHTML="<img width=24 height=24>";
window.flashes=[];
function probe(){
 for(let el of [document.querySelector("img"),document.querySelector("video"),host.shadowRoot.querySelector("img")])
  if(getComputedStyle(el).opacity!=="0") flashes.push(el.localName);
 requestAnimationFrame(probe);
}
requestAnimationFrame(probe);
</script>'''


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.send_header("Content-Type", "text/html")
        self.end_headers()
        self.wfile.write((frame if self.path == "/child" else html).encode())


with tempfile.TemporaryDirectory() as tmp:
    folder = Path(tmp)
    for file in ("vision-host.js","vision.js","vision.css"):
        (folder/file).write_bytes((base/file).read_bytes())
    (folder/"fixture.js").write_text(background)
    (folder/"manifest.json").write_text(json.dumps(manifest))
    sources = list(folder.iterdir())
    with zipfile.ZipFile(folder/"test.xpi","w") as xpi:
        for source in sources:
            xpi.write(source,source.name)
    server = ThreadingHTTPServer(("127.0.0.1",0), Handler)
    threading.Thread(target=server.serve_forever,daemon=True).start()
    os.environ["MOZ_HEADLESS"] = "1"
    browser = Marionette(bin=os.environ["RIBAT_FIREFOX"], port=0, headless=True,
                         startup_timeout=120, gecko_log=os.path.join(tmp,"gecko.log"))
    try:
        browser.start_session()
        print("Installed",Addons(browser).install(path=str(folder/"test.xpi"),temp=True))
        browser.navigate("http://127.0.0.1:%s/" % server.server_port)
        time.sleep(2)
        result = browser.execute_script("""return [window.wrappedJSObject.flashes.length,
          getComputedStyle(document.querySelector("img")).opacity,
          getComputedStyle(document.getElementById("shadow").shadowRoot.querySelector("img")).opacity,
          !!document.querySelector("ribat-preview"),
          Array.from(document.querySelectorAll("iframe"),f=>getComputedStyle(f).opacity)]""")
        print("Flash count, original, shadow, checked canvas and iframe visibility", result)
        for index in range(4):
            browser.switch_to_frame(index)
            state = browser.execute_script("""return [getComputedStyle(document.querySelector("canvas")).opacity,
                 !!document.querySelector("ribat-preview")]""")
            print("Frame",index,state)
            assert state[0]=="0" or result[4][index]=="0"
            browser.switch_to_frame()
        assert result[:4]==[0,"0","0",True]
        delta = browser.execute_script("""const a=document.querySelector("canvas").getBoundingClientRect();
            const b=document.querySelector("ribat-preview").getBoundingClientRect();
            return Math.max(Math.abs(a.left-b.left), Math.abs(a.top-b.top))""")
        print("Checked snapshot position error in CSS pixels",delta)
        assert delta <= 1
    finally:
        browser.cleanup()
        del browser
        import gc
        gc.collect()
        server.shutdown()
