"""Mac-only PA layout preview. No gateway, Android or model calls."""
import argparse
import json
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import NamedTemporaryFile
from urllib.parse import urlsplit

HERE = Path(__file__).resolve().parent
CONTROLS = set("avatar time connect newSession sessions style settings caption "
               "voiceWake talk replay stopSpeech".split())
DEVICES = {"x8f": (1280, 800), "lx04": (800, 480)}
SCENES = ("01", "02", "03", "04")
ORIGINAL = "rest greeting listening waiting working speaking happy gentle rice".split()
IDLE = "wave dance nap hop hum tail token stretch peek book ponder nod".split()
POSES = ORIGINAL + IDLE


def validate(data, *, reading=False):
    if (not isinstance(data, dict) or set(data) != {"version", "background", "devices"}
            or type(data["version"]) is not int or data["version"] not in (1, 2)
            or data["background"] not in SCENES
            or not isinstance(data["devices"], dict) or data["devices"].keys() != DEVICES.keys()):
        raise ValueError("layout")
    for key, (width, height) in DEVICES.items():
        model = data["devices"][key]
        expected = CONTROLS | ({"battery"} if key == "x8f" else set())
        if not reading or (isinstance(model, dict) and isinstance(model.get("items"), dict)
                           and "clockLayout" in model["items"]):
            expected.add("clockLayout")
        fields = {"width", "height", "items"}
        if data["version"] == 2:
            fields.add("poseScales")
        if (not isinstance(model, dict) or set(model) != fields
                or (model["width"], model["height"]) != (width, height)
                or not isinstance(model["items"], dict) or model["items"].keys() != expected):
            raise ValueError(key)
        if data["version"] == 2:
            scales = model["poseScales"]
            if (not isinstance(scales, dict) or (set(scales) != set(POSES) and not (reading and set(scales) == set(ORIGINAL)))
                    or any(type(n) is not int or not 40 <= n <= 160 for n in scales.values())):
                raise ValueError("poseScales")
        for name, pos in model["items"].items():
            low, high = (25, 155) if name == "avatar" else (55, 180)
            if (not isinstance(pos, dict) or set(pos) != {"x", "y", "scale"}
                    or any(type(n) is not int for n in pos.values())
                    or not 0 <= pos["x"] <= width or not 0 <= pos["y"] <= height
                    or not low <= pos["scale"] <= high):
                raise ValueError(name)


def load_layout(path):
    if not path.exists():
        return b"null"
    content = path.read_bytes()
    validate(json.loads(content), reading=True)
    return content


def save_layout(path, data):
    validate(data)
    # Read old layouts in place. An old tab must not drop pose scales or the clock control.
    if data["version"] != 2:
        raise ValueError("reload the editor")
    # Don't overwrite a corrupted or incompatible file.
    load_layout(path)
    with NamedTemporaryFile("w", dir=path.parent, delete=False, encoding="utf-8") as tmp:
        json.dump(data, tmp, ensure_ascii=False, indent=2)
        tmp.write("\n")
    try:
        os.replace(tmp.name, path)
    finally:
        Path(tmp.name).unlink(missing_ok=True)
    return load_layout(path)


def create_server(root, port, target):
    files = {"/": (HERE / "index.html", "text/html; charset=utf-8"),
             "/layout.css": (HERE / "layout.css", "text/css; charset=utf-8"),
             "/coiny-clock.js": (HERE.parents[2] / "assets/mascot/coiny-clock.js", "text/javascript; charset=utf-8"),
             "/idle-clips.js": (HERE.parents[2] / "assets/mascot/idle-clips.js", "text/javascript; charset=utf-8"),
             "/layout.js": (HERE / "layout.js", "text/javascript; charset=utf-8")}
    for code in SCENES:
        files[f"/{code}.png"] = ((root / "scenes" if (root / "scenes").is_dir() else root) / f"{code}.png", "image/png")
    for pose in POSES:
        for suffix in (".webp", "-still.webp"):
            name = f"whale/{pose}{suffix}"
            location = HERE.parents[2]/"assets/mascot" if pose in IDLE else root
            files["/" + name] = (location / name, "image/webp")
    for file, _ in files.values():
        if not file.is_file():
            raise FileNotFoundError(file)

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def reply(self, content, mime="application/json", status=200):
            self.send_response(status)
            self.send_header("Content-Type", mime)
            self.send_header("Content-Length", str(len(content)))
            self.send_header("Cache-Control", "private, max-age=600" if mime.startswith("image/") else "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Cross-Origin-Resource-Policy", "same-origin")
            self.send_header("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; "
                                                        "object-src 'none'; frame-ancestors 'none'; base-uri 'none'")
            self.end_headers()
            self.wfile.write(content)

        def do_GET(self):
            if self.headers.get("Host") != host:
                return self.send_error(403)
            path = urlsplit(self.path).path
            if path == "/layout":
                try:
                    return self.reply(load_layout(target))
                except (ValueError, OSError):
                    return self.send_error(409)
            if path not in files:
                return self.send_error(404)
            file, mime = files[path]
            self.reply(file.read_bytes(), mime)

        def do_POST(self):
            if (self.headers.get("Host") != host or self.headers.get("Origin") != "http://" + host
                    or self.path != "/layout" or self.headers.get_content_type() != "application/json"):
                return self.send_error(403)
            try:
                size = int(self.headers.get("Content-Length", 0))
                if not 0 < size <= 16384:
                    return self.send_error(413)
                data = json.loads(self.rfile.read(size))
                self.reply(save_layout(target, data))
            except (ValueError, TypeError, RecursionError):
                self.send_error(400)
            except OSError:
                self.send_error(500)

    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    host = f"127.0.0.1:{server.server_port}"
    return server


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("assets", type=Path, help="Folder with 01.png … 04.png and whale/")
    parser.add_argument("--port", type=int, default=18451)
    parser.add_argument("--output", type=Path, help="Layout file outside the project")
    args = parser.parse_args()
    target = args.output or Path(os.environ.get("PA_RECOVERY",Path.home()/"Library/Application Support/JingjingPA Recovery")) / "卡通布局.json"
    target.parent.mkdir(parents=True, mode=0o700, exist_ok=True)
    if not target.exists() and (args.assets/"layout.json").is_file():
        with target.open("xb") as f:
            f.write((args.assets/"layout.json").read_bytes())
    with create_server(args.assets, args.port, target) as http:
        print(f"http://127.0.0.1:{http.server_port}/", flush=True)
        http.serve_forever()
