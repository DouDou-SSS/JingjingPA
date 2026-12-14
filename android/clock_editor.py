"""Local editor for the paired PA. Validated clock settings travel over the paired PA connection."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import threading
import time

HERE = Path(__file__).resolve().parent
PAGE = HERE / "clock-editor"
SHADER = HERE / "assets" / "particles"
FILES = {"/": (PAGE/"index.html", "text/html; charset=utf-8"),
         "/style.css": (PAGE/"style.css", "text/css"),
         "/clock.js": (PAGE/"clock.js", "text/javascript"),
         "/renderer.js": (PAGE/"renderer.js", "text/javascript"),
         "/mesh.bin": (PAGE/"mesh.bin", "application/octet-stream"),
         "/particle.vert": (SHADER/"particle.vert", "text/plain"),
         "/point.frag": (SHADER/"point.frag", "text/plain")}
# v2 wire order is fixed, independent of the key order in the saved JSON.
DEFAULT_PATH = HERE.parent / "recovery/x8f/clock-layout.json"
BOUNDS = {
    "width": (35, 100),
    "height": (30, 100),
    "x": (-416, 416),
    "y": (-280, 280),
    "stroke": (16, 76),
    "density": (5, 100),
    "gap": (10, 34),
    "corner": (0, 36),
    "colon": (0, 160),
    "seconds": (0, 1),
    "hour12": (0, 1),
    "idle": (5, 600),
    "size": (35, 200),
    "variation": (0, 200),
    "brightness": (15, 200),
    "glow": (0, 220),
    "twinkle": (0, 200),
    "colorA": (0, 16777215),
    "colorB": (0, 16777215),
    "colorC": (0, 16777215),
    "colorD": (0, 16777215),
    "mix": (0, 100),
    "background": (0, 16777215),
    "speed": (0, 300),
    "drift": (0, 250),
    "flight": (0, 950),
    "bend": (0, 200),
    "trail": (0, 200),
}
DEFAULT = json.loads(DEFAULT_PATH.read_text())
if not isinstance(DEFAULT, dict) or DEFAULT.keys() != BOUNDS.keys():
    raise ValueError("Incomplete clock defaults")
SPECS = {key: (low, high, DEFAULT[key]) for key, (low, high) in BOUNDS.items()}
LEGACY = ("width", "height", "x", "y")


def normalize(data, base=DEFAULT):
    if not isinstance(data, dict) or set(data) not in (set(LEGACY), set(SPECS)):
        raise ValueError("schema")
    layout = {**base, **data}
    for key, (low, high, _) in SPECS.items():
        if type(layout[key]) is not int or not low <= layout[key] <= high:
            raise ValueError(key)
    if layout["corner"]*2 > layout["stroke"]:
        raise ValueError("corner")
    if (abs(layout["x"]) > (100-layout["width"])*640//100 or
            abs(layout["y"]) > (100-layout["height"])*4):
        raise ValueError("bounds")
    return layout


normalize(DEFAULT)


def wire(d):
    return "2," + ",".join(str(d[key]) for key in SPECS)


class Editor:
    def __init__(self, root):
        self.path = root / "clock-layout.json"
        self.lock = threading.Lock()
        self.layout = DEFAULT.copy()
        self.saved = False
        if self.path.exists():
            d = json.loads(self.path.read_text())
            self.layout = normalize(d)
            self.saved = True
        self.seen = -100.
        self.echo = None

    def offer(self, received):
        with self.lock:
            self.echo = received
            self.seen = time.monotonic()
            if not self.saved:
                return None
            if received and received.count(",") == 3:
                return ",".join(str(self.layout[key]) for key in LEGACY)
            return wire(self.layout)

    def save(self, layout):
        with self.lock:
            layout = normalize(layout, self.layout)
            pending = self.path.with_suffix(".tmp")
            pending.write_text(json.dumps(layout, ensure_ascii=False, indent=2)+"\n")
            os.replace(pending, self.path)
            self.layout, self.saved = layout, True

    def state(self):
        with self.lock:
            online = time.monotonic() - self.seen < 12
            return dict(layout=self.layout, schema=SPECS, saved=self.saved, online=online,
                        applied=online and self.echo == wire(self.layout))


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def allowed(self):
        return self.headers.get("Host") == f"127.0.0.1:{self.server.server_port}"

    def send_data(self, data, mime="application/json"):
        self.send_response(200)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Type", mime)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'; img-src 'self' data:")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if not self.allowed():
            return self.send_error(403)
        if self.path == "/state":
            return self.send_data(json.dumps(self.server.editor.state()).encode())
        if self.path not in FILES:
            return self.send_error(404)
        path, mime = FILES[self.path]
        self.send_data(path.read_bytes(), mime)

    def do_POST(self):
        if (not self.allowed() or self.path != "/save" or
                self.headers.get("Origin") != "http://" + self.headers["Host"] or
                self.headers.get_content_type() != "application/json"):
            return self.send_error(403)
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if not 1 <= length <= 1024:
                return self.send_error(400)
            self.server.editor.save(json.loads(self.rfile.read(length)))
        except ValueError:
            return self.send_error(400)
        except OSError:
            return self.send_error(500)
        self.send_data(json.dumps(self.server.editor.state()).encode())


def start(root, port=18450):
    editor = Editor(root)
    httpd = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    httpd.editor = editor
    threading.Thread(target=httpd.serve_forever, name="pa-clock-local", daemon=True).start()
    return httpd


if __name__ == "__main__":
    # build.sh compiles the validated editor defaults into the offline APK.
    print("package local.pa.lx04;")
    print("final class DialSpec { static final int[][] SPEC = {")
    for key, (low, high, default) in SPECS.items():
        print(f"    {{{low}, {high}, {default}}}, // {key}")
    print("}; }")
