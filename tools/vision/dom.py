# SPDX-License-Identifier: Apache-2.0
"""Run in desktop Firefox with the production masking code and a controlled decision port."""
from pathlib import Path
from playwright.sync_api import sync_playwright
import base64
import struct
import zlib

base = Path("app/src/main/assets/extensions/ribat_shield")
css = (base / "vision.css").read_text()
script = (base / "vision.js").read_text()


def tile(value):
    def block(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag+data))
    pixels = b"".join(b"\0" + bytes((value, y*8, 101))*24 for y in range(24))
    raw = b"\x89PNG\r\n\x1a\n" + block(b"IHDR",struct.pack(">IIBBBBB",24,24,8,2,0,0,0))
    raw += block(b"IDAT",zlib.compress(pixels)) + block(b"IEND",b"")
    return "data:image/png;base64," + base64.b64encode(raw).decode()


red, green = tile(222), tile(32)
html = f"""<!doctype html><style>{css}</style><body>
<picture><source srcset="{red}"><img width="24" height="24" id="img" src="{red}"></picture>
<div id="bg" style="width:48px;height:48px;background-image:url({red})"></div>
<video id="vid" poster="{red}" width="96" height="72"></video>
<svg width="24" height="24" id="vector"><rect width="24" height="24" fill="green"/></svg>
<canvas width="32" height="24" id="draw"></canvas><div id="host"></div>
<script>host.attachShadow({{mode:"open"}}).innerHTML='<img width="24" height="24" src="{red}">';
window.flash=[];
function frame() {{
 if (!document.documentElement.hasAttribute("data-ribat-visual-off")) {{
   for (let el of [img,vid,vector,draw,host.shadowRoot.querySelector("img")])
     if (getComputedStyle(el).opacity !== "0") flash.push(el.id||"shadow");
   if (getComputedStyle(bg).backgroundSize !== "0px 0px") flash.push("bg");
 }}
 requestAnimationFrame(frame);
}}
requestAnimationFrame(frame)</script>"""

mock = """
window.jobs=[]; window.decision=false;
window.browser={runtime:{onMessage:{addListener(f){window.route=f}},connect:()=>({
    onMessage:{addListener(f){window.dispatch=f}},onDisconnect:{addListener(f){window.disconnect=f}},
    postMessage(msg){jobs.push(msg); if (decision!==null) setTimeout(()=>dispatch({job:msg.job,safe:decision}),10)}
})}};
window.mode = (mode,pack="ready",locked=false)=>dispatch({config:{mode,pack,locked}});
"""

with sync_playwright() as pw:
    browser = pw.firefox.launch(headless=True)
    page = browser.new_page()
    errors = []
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.route("https://fixture.test/", lambda route: route.fulfill(content_type="text/html",body=html))
    page.add_init_script(script=mock+script)
    page.goto("https://fixture.test/",wait_until="load")
    page.set_default_timeout(25000)
    page.wait_for_timeout(160)
    assert not errors, errors

    def blank():
        page.wait_for_timeout(120)
        assert page.locator("ribat-preview").count()==0
        assert page.evaluate("flash.length")==0, page.evaluate("flash.slice(0,8)")
        assert not errors,errors

    blank()
    for status in ("missing","invalid","downloading"):
        page.evaluate("s=>mode(3,s)",status)
        blank()
    assert page.evaluate("jobs.length")==0
    print("Initial paint, 24px, picture/srcset, CSS, canvas, SVG, poster, open shadow root and missing pack passed")
    page.evaluate('mode(3)')
    page.wait_for_function('jobs.length>0')
    page.wait_for_timeout(350)
    assert page.locator("picture + ribat-preview, #bg ribat-preview, video + ribat-preview").count()==0
    assert page.locator("canvas + ribat-preview").count()==1
    page.evaluate("decision=true; mode(2)")
    page.wait_for_function('document.querySelector("video + ribat-preview") && document.querySelector("#bg ribat-preview") && host.shadowRoot.querySelector("ribat-preview")')
    assert page.locator("picture + ribat-preview").count()==1
    print("Blocked responses stayed covered. Checked background, poster, image and shadow previews appeared")
    page.evaluate('decision=null')
    assert page.evaluate("""() => {
        vid.dispatchEvent(new Event("seeking"));
        return !document.querySelector("video + ribat-preview");
    }""")
    page.evaluate('mode(3)')
    page.evaluate('mode(3,"invalid"); for(const m of jobs)dispatch({job:m.job,safe:true})')
    blank()
    page.evaluate('decision=true; mode(2)')
    page.wait_for_selector("picture + ribat-preview", state="attached")
    page.evaluate("""src=>{decision=false;document.querySelector('source').srcset=src;img.src=src}""",green)
    page.wait_for_timeout(400)
    assert page.locator("picture + ribat-preview").count()==0
    page.evaluate("route({ribathistory:true});mode(3,'missing')")
    blank()
    print("Seek, stale replies, source replacement and history transitions passed")
    page.evaluate("decision=false;mode(2)")
    page.wait_for_timeout(650)
    def hold():
        box = page.locator("#img").bounding_box()
        page.mouse.move(box["x"] + 5, box["y"] + 5)
        page.mouse.down()
        page.wait_for_timeout(850)
        page.mouse.up()
    hold()
    assert page.locator("picture + ribat-preview").count()==1
    hold()
    assert page.locator("picture + ribat-preview").count()==0
    page.evaluate('mode(2,"ready",true)')
    page.wait_for_timeout(450)
    hold()
    assert page.locator("picture + ribat-preview").count()==0
    print("Trusted hold reveal, re-mask and Focus lock passed")
    page.evaluate("""src=>{
        decision=true;
        mode(2);
        const obj=document.body.appendChild(document.createElement("div"));
        window.secret=obj.attachShadow({mode:"closed"});
        secret.innerHTML='<img width=24 height=24 src="'+src+'">';
        window.lazy=document.body.appendChild(document.createElement("img"));
        lazy.width=24; lazy.height=24; lazy.loading="lazy";lazy.src=src;
    }""",red)
    page.wait_for_function('secret.querySelector("ribat-preview") && lazy.nextElementSibling?.localName==="ribat-preview"')
    assert page.evaluate('getComputedStyle(secret.querySelector("img")).opacity')=="0"
    print("Closed shadow root and dynamically inserted lazy image passed")
    page.evaluate("""() => {
        const buf=document.createElement("canvas");buf.width=96;buf.height=72;
        let i=0;
        const ctx=buf.getContext("2d");
        window.anim=setInterval(()=>{
          ctx.fillStyle="blue"; ctx.fillRect(0,0,96,72);
          ctx.fillStyle="yellow";ctx.fillRect(10+i++%16,4,10,10);
          ctx.fillStyle="red";ctx.fillRect(18,22,5,5);
        },40);
        vid.muted=true;vid.removeAttribute("poster");vid.srcObject=buf.captureStream(10);
        return vid.play()
    }""")
    page.wait_for_function('document.querySelector("video + ribat-preview")')
    assert page.evaluate("""() => {
        vid.dispatchEvent(new Event("encrypted"));
        clearInterval(anim);
        return !document.querySelector("video + ribat-preview");
    }""")
    page.wait_for_timeout(400)
    assert not page.locator("video + ribat-preview").count()
    print("Moving stream, sampled-frame recovery and protected-source reset passed")
    page.evaluate("mode(0)")
    page.wait_for_timeout(100)
    assert page.evaluate("getComputedStyle(img).opacity")== "1"
    assert page.evaluate("getComputedStyle(host.shadowRoot.querySelector('img')).opacity")=="1"
    assert page.evaluate("flash.length")==0, page.evaluate("flash.slice(0,8)")
    assert not errors, errors
    print("Off restoration and animation-frame flash sentinel passed")
    browser.close()
