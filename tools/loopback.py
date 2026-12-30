"""Serve the opt-in request-header fixture through two adb reverse mappings."""
import io
import math
import struct
import threading
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

samples = io.BytesIO()
with wave.open(samples, "wb") as wav:
    wav.setparams((1, 2, 48000, 0, "NONE", ""))
    wav.writeframes(b"".join(struct.pack("<h", int(1600 * math.sin(i * math.tau * 440 / 48000)))
                             for i in range(192000)))

PAGE = b"""<!doctype html><meta name="viewport" content="width=device-width">
<h2>Ribat loopback</h2><p>Switch the header experiment, then reload.</p>
<audio controls crossorigin="anonymous" src="http://127.0.0.1:8788/tone.wav"></audio>
<p id="result">Waiting</p>
<script>
const media = document.querySelector('audio');
media.onerror = () => result.textContent = 'Media blocked';
media.oncanplay = () => result.textContent = 'Media ready';
</script>"""


class Fixture(BaseHTTPRequestHandler):
    def do_GET(self):
        port = self.server.server_port
        if (port, self.path) == (8787, "/fixture.html"):
            body, mime = PAGE, "text/html"
        elif (port, self.path) == (8788, "/tone.wav"):
            body, mime = samples.getvalue(), "audio/wav"
        else:
            self.send_error(404)
            return
        self.send_response(200)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    media = ThreadingHTTPServer(("127.0.0.1", 8788), Fixture)
    threading.Thread(target=media.serve_forever, daemon=True).start()
    ThreadingHTTPServer(("127.0.0.1", 8787), Fixture).serve_forever()
