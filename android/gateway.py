"""Local HTTPS audio probe. Its data directory belongs to one test device."""

import argparse
import array
import asyncio
import concurrent.futures
import hmac
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import sqlite3
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import uuid
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import harness_input
import harness_reply
import speech_captions
import pa_update

RATE = 16_000
MAX_RECORD_BYTES = RATE * 2 * 20
EDGE_VOICE = "zh-CN-XiaoxiaoNeural"
TTS_PROVIDERS = ("macos", "edge")
MAX_PLAYBACK_BYTES = 2_000_000
THINKING_AFTER_SECONDS = 6
THINKING_VALID_SECONDS = 8
THINKING_AUDIO = Path(__file__).resolve().parent / "voice/thinking.wav"
TTS_UNAVAILABLE_AUDIO = THINKING_AUDIO.with_name("tts-unavailable.mp3")
MODEL = None


def database(root):
    return sqlite3.connect(root / "probe.sqlite3")


def config(root):
    return json.loads((root / "host.json").read_text())


def prepare(root, address, port, peer):
    address = str(ipaddress.IPv4Address(address))
    peer = str(ipaddress.IPv4Address(peer))
    root.mkdir(mode=0o700, parents=True, exist_ok=False)
    token = secrets.token_hex(32)
    with tempfile.NamedTemporaryFile("w") as spec:
        spec.write(
            "[req]\ndistinguished_name=dn\nx509_extensions=cert\nprompt=no\n"
            "[dn]\nCN=PA LX04 Mac\n[cert]\nbasicConstraints=critical,CA:TRUE\n"
            f"subjectAltName=IP:{address}\n"
        )
        spec.flush()
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "30",
                        "-config", spec.name, "-keyout", str(root / "key.pem"), "-out", str(root / "mac-ca.pem")],
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    (root / "host.json").write_text(json.dumps(dict(host=address, port=port, peer=peer, token=token)))
    (root / "probe.properties").write_text(f"origin=https://{address}:{port}\ntoken={token}\n")
    with database(root) as db:
        db.execute("""CREATE TABLE jobs (
            id TEXT PRIMARY KEY, source TEXT NOT NULL, seconds REAL, rms REAL, transcript TEXT,
            ready_at REAL, played_at REAL, state TEXT NOT NULL
        )""")


def speak(text, target, provider="macos"):
    with tempfile.TemporaryDirectory() as directory:
        metadata = None
        if provider == "edge":
            import edge_tts

            raw = Path(directory) / "audio.mp3"
            metadata = Path(directory) / "words.jsonl"
            message = edge_tts.Communicate(text, EDGE_VOICE, rate="-8%", boundary="WordBoundary",
                                           connect_timeout=5, receive_timeout=12)
            asyncio.run(asyncio.wait_for(message.save(str(raw), str(metadata)), timeout=30))
        else:
            raw = Path(directory) / "audio.aiff"
            names = subprocess.check_output(["/usr/bin/say", "-v", "?"], text=True).splitlines()
            voice = next(line.split("zh_CN", 1)[0].strip() for line in names if "zh_CN" in line)
            subprocess.run(["/usr/bin/say", "-v", voice, "-o", str(raw), text], check=True)
        if raw.suffix == target.suffix:
            shutil.copyfile(raw, target)
        else:
            codec = ["-c:a", "libmp3lame", "-b:a", "48k"] if target.suffix == ".mp3" else ["-c:a", "pcm_s16le"]
            subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-i", str(raw),
                            "-ac", "1", "-ar", str(RATE), *codec, str(target)], check=True)
        if not 0 < target.stat().st_size <= MAX_PLAYBACK_BYTES:
            raise ValueError("Speech audio is empty or exceeds the device limit")
        return speech_captions.encode(text, metadata)


def save_captions(db, clip_id, captions):
    if captions:
        db.execute("INSERT INTO playback_captions (clip_id, cues) VALUES (?, ?)", (clip_id, captions))


def queue_test(root, delay, text, provider):
    jid = uuid.uuid4().hex
    captions = speak(text, root / f"{jid}.wav", provider)
    with database(root) as db:
        prepare_playback(db)
        db.execute("INSERT INTO jobs (id,source,ready_at,state) VALUES (?,'fixture',?,'ready')",
                   (jid, time.time() + delay))
        save_captions(db, jid, captions)
    return jid


def synthesize(text, target, provider):
    if provider == "macos":
        return True, speak(text, target, provider)
    for attempt in range(1, 3):
        try:
            return True, speak(text, target, provider)
        except Exception as error:
            print(f"Edge TTS attempt {attempt} failed: {type(error).__name__}", file=sys.stderr, flush=True)
    shutil.copyfile(TTS_UNAVAILABLE_AUDIO, target)
    return False, speech_captions.encode("现在连不上语音服务，回答可以在电脑上查看。")


def queue_harness_reply(root, job_id, final_seq, text, provider, replayable):
    """Publish one complete audio file per answer so the device plays it without polling between clips."""
    speech = harness_reply.speech_text(text)
    clip_id = harness_reply.audio_id(job_id, 0)
    with tempfile.TemporaryDirectory(prefix=".reply-", dir=root) as staging:
        path = Path(staging) / f"{clip_id}.mp3"
        rendered, captions = synthesize(speech or "任务已结束，请在电脑上查看结果。", path, provider)
        expression = harness_reply.speech_expression(speech) if rendered and replayable else "gentle"
        with database(root) as db:
            saved = db.execute(
                "INSERT OR IGNORE INTO harness_replies (job_id, final_seq, clips, replayable) VALUES (?, ?, 1, ?)",
                (job_id, final_seq, bool(speech) and replayable),
            )
            if not saved.rowcount:
                return
            os.replace(path, root / path.name)
            db.execute("""INSERT INTO jobs (id,source,ready_at,state,expression)
                          VALUES (?,'harness_reply',?,'ready',?)""", (clip_id, time.time(), expression))
            save_captions(db, clip_id, captions)
        used = provider if rendered else "unavailable"
        print(f"PA queued Harness reply: {job_id} seq={final_seq} clips=1 tts={used}", flush=True)


def audio_path(root, clip_id):
    mp3 = root / f"{clip_id}.mp3"
    return mp3 if mp3.is_file() else root / f"{clip_id}.wav"


def prepare_playback(db):
    db.execute("""CREATE TABLE IF NOT EXISTS playback_captions (
        clip_id TEXT PRIMARY KEY REFERENCES jobs(id), cues TEXT NOT NULL
    )""")
    if "expression" not in {column[1] for column in db.execute("PRAGMA table_info(jobs)")}:
        db.execute("ALTER TABLE jobs ADD COLUMN expression TEXT")
    db.execute("""CREATE TABLE IF NOT EXISTS harness_replies (
        job_id TEXT PRIMARY KEY REFERENCES harness_requests(job_id),
        final_seq INTEGER NOT NULL,
        clips INTEGER NOT NULL,
        replayable INTEGER NOT NULL DEFAULT 1
    )""")
    columns = {column[1] for column in db.execute("PRAGMA table_info(harness_replies)")}
    if "replayable" not in columns:
        db.execute("ALTER TABLE harness_replies ADD COLUMN replayable INTEGER NOT NULL DEFAULT 1")
    db.execute("""CREATE TABLE IF NOT EXISTS replay_audio (
        playback_id TEXT PRIMARY KEY REFERENCES jobs(id),
        original_id TEXT NOT NULL REFERENCES jobs(id)
    )""")


def queue_latest_replay(root, request_id):
    """Queue fresh playback receipts for the last answer using its existing clips."""
    namespace = uuid.UUID(hex=request_id)
    with database(root) as db:
        # Serialize the latest-answer lookup and the admission of all its clips.
        db.execute("BEGIN IMMEDIATE")
        first_id = uuid.uuid5(namespace, "pa-replay-0").hex
        if db.execute("SELECT 1 FROM replay_audio WHERE playback_id = ?", (first_id,)).fetchone():
            return 204
        if db.execute("SELECT 1 FROM jobs WHERE source = 'replay' AND state = 'ready' LIMIT 1").fetchone():
            return 409
        reply = db.execute(
            "SELECT job_id, clips FROM harness_replies WHERE replayable = 1 ORDER BY rowid DESC LIMIT 1"
        ).fetchone()
        if reply is None:
            return 404
        job_id, count = reply
        originals = [harness_reply.audio_id(job_id, index) for index in range(count)]
        if not originals or any(not audio_path(root, clip).is_file() for clip in originals):
            return 410
        now = time.time()
        for index, original in enumerate(originals):
            playback_id = first_id if index == 0 else uuid.uuid5(namespace, f"pa-replay-{index}").hex
            db.execute(
                "INSERT INTO jobs (id, source, ready_at, state) VALUES (?, 'replay', ?, 'ready')",
                (playback_id, now + index / 1000),
            )
            db.execute("INSERT INTO replay_audio VALUES (?, ?)", (playback_id, original))
    print(f"PA queued replay: {request_id} reply={job_id} clips={count}", flush=True)
    return 204


def stop_playback(root, playback_id):
    with database(root) as db:
        db.execute("BEGIN IMMEDIATE")
        row = db.execute("SELECT source, state FROM jobs WHERE id=?", (playback_id,)).fetchone()
        if row is None:
            return 404
        source, state = row
        if state != "ready":
            # In particular, retrying an old stop must leave a newly queued replay alone.
            return 204
        if source == "replay":
            # Only one replay batch can be queued at a time.
            db.execute("UPDATE jobs SET state='stopped' WHERE source='replay' AND state='ready'")
        elif source == "harness_reply":
            for job_id, count in db.execute("SELECT job_id, clips FROM harness_replies WHERE clips > 1"):
                clips = [harness_reply.audio_id(job_id, index) for index in range(count)]
                if playback_id in clips:
                    db.executemany("UPDATE jobs SET state='stopped' WHERE id=? AND state='ready'",
                                   ((clip,) for clip in clips))
                    break
            else:
                db.execute("UPDATE jobs SET state='stopped' WHERE id=?", (playback_id,))
        else:
            db.execute("UPDATE jobs SET state='stopped' WHERE id=?", (playback_id,))
    return 204


def thinking_id(job_id):
    return uuid.uuid5(uuid.UUID(hex=job_id), "pa-thinking").hex


def queue_thinking(root, job_id):
    with database(root) as db:
        db.execute("""INSERT OR IGNORE INTO jobs (id,source,ready_at,state)
                      VALUES (?,'thinking',?,'ready')""", (thinking_id(job_id), time.time()))


def cancel_thinking(root, job_id):
    with database(root) as db:
        db.execute("UPDATE jobs SET state='canceled' WHERE id=? AND state='ready'", (thinking_id(job_id),))


def follow_harness_replies(root, address, provider, stop):
    failed = set()
    while not stop.is_set():
        try:
            with database(root) as db:
                pending = db.execute("""
                    SELECT r.job_id, r.session_id, r.after_seq,
                           CASE WHEN j.state='submitted' THEN j.ready_at END
                    FROM harness_requests r JOIN jobs j ON j.id = r.job_id
                    LEFT JOIN harness_replies p ON p.job_id = r.job_id
                    WHERE r.state = 'accepted' AND j.state <> 'processing' AND p.job_id IS NULL
                    ORDER BY j.rowid
                """).fetchall()
            for job_id, session_id, after_seq, submitted_at in pending:
                if stop.is_set():
                    break
                try:
                    events = harness_reply.history_since(address, session_id, after_seq)
                    reply, in_progress = harness_reply.voice_turn(events, job_id, after_seq)
                    if reply is not None:
                        cancel_thinking(root, job_id)
                        binding = harness_input.request(address, {"op": "status"})
                        final_seq, text, replayable = reply
                        if binding["active"] != session_id:
                            text = "鲸鲸PA 上一条会话的回复。\n" + text
                        queue_harness_reply(root, job_id, final_seq, text, provider, replayable)
                    elif in_progress and submitted_at is not None and time.time() - submitted_at >= THINKING_AFTER_SECONDS:
                        with database(root) as db:
                            offered = db.execute("SELECT 1 FROM jobs WHERE id=?", (thinking_id(job_id),)).fetchone()
                        if not offered and harness_input.request(address, {"op": "status"})["active"] == session_id:
                            queue_thinking(root, job_id)
                    failed.discard(job_id)
                except (OSError, ValueError, RuntimeError, KeyError, TypeError, sqlite3.Error,
                        subprocess.SubprocessError, harness_input.Rejected) as error:
                    if job_id not in failed:
                        print(f"PA could not read or queue reply {job_id}: {type(error).__name__}",
                              file=sys.stderr, flush=True)
                        failed.add(job_id)
        except sqlite3.Error as error:
            print(f"PA reply database unavailable: {type(error).__name__}", file=sys.stderr, flush=True)
        stop.wait(2)


def recognize(audio, root, jid, provider, harness_socket=None):
    global MODEL
    try:
        if MODEL is None:
            from faster_whisper import WhisperModel
            models = Path.home() / ".cache/huggingface/hub/models--Systran--faster-whisper-small/snapshots"
            model = os.environ.get("PA_WHISPER_MODEL") or next(
                p for p in sorted(models.glob("*"))
                if (p / "model.bin").is_file() and (p / "tokenizer.json").is_file())
            MODEL = WhisperModel(str(model), device="cpu", compute_type="int8", cpu_threads=4, local_files_only=True)
        with tempfile.TemporaryDirectory() as directory:
            capture = Path(directory) / "recorded.wav"
            with wave.open(str(capture), "wb") as output:
                output.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
                output.writeframes(audio)
            segments, _ = MODEL.transcribe(str(capture), language="zh", beam_size=1)
            text = "".join(segment.text for segment in segments).strip()
        if text and harness_socket is not None:
            with database(root) as db:
                db.execute("UPDATE jobs SET transcript=? WHERE id=?", (text, jid))
                reply = harness_input.submit(db, harness_socket, jid, text)
                accepted = db.execute(
                    "SELECT 1 FROM harness_requests WHERE job_id=? AND state='accepted'", (jid,)
                ).fetchone()
                if accepted:
                    db.execute("UPDATE jobs SET ready_at=?,state='submitted' WHERE id=?", (time.time(), jid))
                    return
        else:
            reply = "听到了。" + text if text else "收到了录音，未识别到清晰文字。"
        result = root / f"{jid}.mp3"
        rendered, captions = synthesize(reply, result, provider)
        with database(root) as db:
            db.execute("UPDATE jobs SET transcript=?,ready_at=?,state='ready',expression=? WHERE id=?",
                       (text, time.time(), None if text and rendered else "gentle", jid))
            save_captions(db, jid, captions)
        used = provider if rendered else "unavailable"
        print(f"PA reply synthesized with {used}: {jid}", flush=True)
    except Exception as error:
        with database(root) as db:
            db.execute("UPDATE jobs SET state='failed' WHERE id=?", (jid,))
        print(f"local transcription failed: {type(error).__name__}", file=sys.stderr, flush=True)


def create_session(root, address, request_id):
    with database(root) as db:
        return harness_input.create_session(db, address, request_id)


def cartoon_phase(address, view):
    # Bounded, optional, and independent of playback. Older plugins simply omit the hint.
    if view != "whale" or address is None:
        return None
    try:
        hint = harness_input.request(address, {"op": "activity", "view": "whale"}, timeout=0.45)
        phase = hint.get("phase")
        if phase in ("thinking", "working", "idle"):
            return phase
    except (OSError, ValueError, KeyError, TypeError, harness_input.Rejected):
        pass
    return None


class ProbeHandler(BaseHTTPRequestHandler):
    def authorized(self):
        return self.client_address[0] == self.server.peer and hmac.compare_digest(
            self.headers.get("Authorization", ""), self.server.auth
        )

    def answer(self, code, body=b"", job=None, content_type=None, thinking=False, expression=None, captions=None):
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        if self.path == "/next" and code in (200, 204):
            pa_update.notify(self)
            editor = getattr(self.server, "clock_editor", None)
            if editor is not None:
                value = editor.offer(self.headers.get("X-PA-Clock"))
                if value:
                    self.send_header("X-PA-Clock", value)
            if code == 204 or thinking:
                phase = cartoon_phase(getattr(self.server, "harness_socket", None), self.headers.get("X-PA-View"))
                if phase:
                    self.send_header("X-PA-Phase", phase)
        if job:
            self.send_header("X-PA-Job", job)
        if thinking:
            self.send_header("X-PA-Progress", "thinking")
        if expression:
            self.send_header("X-PA-Expression", expression)
        if captions and self.headers.get("X-PA-Captions") == "1":
            self.send_header("X-PA-Captions", captions)
        if content_type:
            self.send_header("Content-Type", content_type)
        self.end_headers()
        if body:
            self.wfile.write(body)

    def do_GET(self):
        if not self.authorized():
            return self.answer(403)
        if self.path == pa_update.META or self.path.startswith(pa_update.BASE):
            return pa_update.respond(self)
        if self.path == "/sessions":
            if self.server.harness_socket is None:
                return self.answer(501)
            try:
                sessions = self.harness_work(harness_input.request, self.server.harness_socket, {"op": "list"})
                return self.answer(200, json.dumps(sessions, ensure_ascii=False).encode("utf-8"),
                                   content_type="application/json; charset=utf-8")
            except (OSError, ValueError, KeyError, TypeError, harness_input.Rejected):
                return self.answer(503)
        if self.path != "/next":
            return self.answer(404)
        with database(self.server.root) as db:
            now = time.time()
            row = db.execute("""
                SELECT j.id, COALESCE(r.original_id, j.id), j.source, COALESCE(original.expression, j.expression), c.cues
                FROM jobs j LEFT JOIN replay_audio r ON r.playback_id = j.id
                LEFT JOIN jobs original ON original.id = r.original_id
                LEFT JOIN playback_captions c ON c.clip_id = COALESCE(r.original_id, j.id)
                WHERE j.state='ready' AND j.ready_at<=? AND (j.source<>'thinking' OR j.ready_at>?)
                ORDER BY CASE WHEN j.source='thinking' THEN 1 ELSE 0 END, j.ready_at, j.rowid LIMIT 1
                """, (now, now - THINKING_VALID_SECONDS)).fetchone()
        if row is None:
            return self.answer(204)
        jid, audio_id, source, expression, captions = row
        thinking = source == "thinking"
        audio = THINKING_AUDIO if thinking else audio_path(self.server.root, audio_id)
        content_type = "audio/mpeg" if audio.suffix == ".mp3" else "audio/wav"
        self.answer(200, audio.read_bytes(), jid, content_type=content_type, thinking=thinking,
                    expression=expression, captions=captions)

    def do_POST(self):
        if not self.authorized():
            return self.answer(403)
        if self.path.startswith("/replay/latest/"):
            request_id = self.path.removeprefix("/replay/latest/")
            if not re.fullmatch(r"[a-f0-9]{32}", request_id):
                return self.answer(400)
            try:
                return self.answer(queue_latest_replay(self.server.root, request_id))
            except sqlite3.Error as error:
                print(f"PA replay database unavailable: {type(error).__name__}", file=sys.stderr, flush=True)
                return self.answer(503)
        if self.path.startswith("/sessions/select/"):
            session_id = self.path.removeprefix("/sessions/select/")
            if not re.fullmatch(r"[A-Za-z0-9_-]{1,160}", session_id):
                return self.answer(400)
            if self.server.harness_socket is None:
                return self.answer(501)
            try:
                self.harness_work(harness_input.select_session, self.server.harness_socket, session_id)
                return self.answer(204)
            except harness_input.Rejected:
                return self.answer(409)
            except (OSError, ValueError, KeyError, TypeError):
                return self.answer(503)
        if self.path.startswith("/sessions/new/"):
            request_id = self.path.removeprefix("/sessions/new/")
            if not re.fullmatch(r"[a-f0-9]{32}", request_id):
                return self.answer(400)
            server = self.server
            if server.harness_socket is None:
                return self.answer(501)
            try:
                return self.answer(self.harness_work(create_session, server.root, server.harness_socket, request_id))
            except TimeoutError:
                return self.answer(503)
        if self.path.startswith("/stopped/"):
            jid = self.path.removeprefix("/stopped/")
            if not re.fullmatch(r"[a-f0-9]{32}", jid):
                return self.answer(400)
            try:
                return self.answer(stop_playback(self.server.root, jid))
            except sqlite3.Error as error:
                print(f"PA stop receipt unavailable: {type(error).__name__}", file=sys.stderr, flush=True)
                return self.answer(503)
        if self.path.startswith("/played/"):
            jid = self.path.rsplit("/", 1)[1]
            with database(self.server.root) as db:
                result = db.execute("""UPDATE jobs SET state='played', played_at=COALESCE(played_at, ?)
                                      WHERE id=? AND (state IN ('ready','played')
                                         OR source='thinking' AND state='canceled')""", (time.time(), jid))
            return self.answer(204 if result.rowcount else 404)
        if self.path != "/audio":
            return self.answer(404)
        try:
            size = int(self.headers.get("Content-Length", 0))
        except ValueError:
            return self.answer(400)
        if size < RATE // 2 or size > MAX_RECORD_BYTES or size % 2:
            return self.answer(400)
        audio = self.rfile.read(size)
        if len(audio) != size:
            return self.answer(400)
        samples = array.array("h", audio)
        if sys.byteorder != "little":
            samples.byteswap()
        rms = (sum(sample * sample for sample in samples) / len(samples)) ** 0.5
        jid = uuid.uuid4().hex
        with database(self.server.root) as db:
            db.execute("INSERT INTO jobs (id,source,seconds,rms,state) VALUES (?,'microphone',?,?,'processing')",
                       (jid, len(samples) / RATE, rms))
        self.server.worker.submit(recognize, audio, self.server.root, jid, self.server.tts, self.server.harness_socket)
        self.answer(202)

    def harness_work(self, operation, *args):
        task = self.server.worker.submit(operation, *args)
        try:
            return task.result(timeout=26)
        except TimeoutError:
            task.cancel()
            raise

    def log_message(self, fmt, *args):
        return


def serve(root, tts, harness_socket):
    profile = config(root)
    with database(root) as db:
        prepare_playback(db)
        if harness_socket is not None:
            harness_input.prepare(db)
            db.execute("UPDATE jobs SET state='canceled' WHERE source='thinking' AND state='ready'")
            # A previous Mac process might have accepted the native request
            # before it updated the recording's local state.
            db.execute("""UPDATE jobs SET state='submitted' WHERE state='processing' AND id IN (
                SELECT job_id FROM harness_requests WHERE state='accepted'
            )""")
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(root / "mac-ca.pem", root / "key.pem")
    with ThreadingHTTPServer((profile["host"], profile["port"]), ProbeHandler) as server, \
            concurrent.futures.ThreadPoolExecutor(max_workers=1) as worker:
        server.root, server.worker, server.tts = root, worker, tts
        server.harness_socket = harness_socket
        server.peer, server.auth = profile["peer"], "Bearer " + profile["token"]
        server.socket = tls.wrap_socket(server.socket, server_side=True)
        local_clock = None
        if (root / "clock-editor.enabled").is_file():
            try:
                import clock_editor
                local_clock = clock_editor.start(root)
                server.clock_editor = local_clock.editor
                print("Clock editor ready at http://127.0.0.1:18450/", flush=True)
            except (ImportError, OSError, ValueError) as error:
                print("Clock editor unavailable:", type(error).__name__, flush=True)
        print(f"PA test gateway ready (TTS: {tts})", flush=True)
        stop = threading.Event()
        if harness_socket is not None:
            threading.Thread(target=follow_harness_replies, args=(root, harness_socket, tts, stop),
                             daemon=True).start()
        try:
            server.serve_forever()
        finally:
            stop.set()
            if local_clock is not None:
                local_clock.shutdown()
                local_clock.server_close()


def main():
    os.umask(0o077)
    os.environ["HF_HUB_OFFLINE"] = "1"
    parser = argparse.ArgumentParser()
    parser.add_argument("--state", type=Path, required=True)
    subs = parser.add_subparsers(dest="command", required=True)
    setup = subs.add_parser("prepare")
    setup.add_argument("--bind", required=True)
    setup.add_argument("--peer", required=True)
    setup.add_argument("--port", type=int, default=18443)
    serve_command = subs.add_parser("serve")
    serve_command.add_argument("--tts", choices=TTS_PROVIDERS, default="macos")
    serve_command.add_argument("--harness-socket", type=Path)
    queue = subs.add_parser("queue")
    queue.add_argument("--delay", type=int, default=0)
    queue.add_argument("--text", required=True)
    queue.add_argument("--tts", choices=TTS_PROVIDERS, default="macos")
    subs.add_parser("status")
    args = parser.parse_args()
    root = args.state.resolve()
    if args.command == "prepare":
        prepare(root, args.bind, args.port, args.peer)
    elif args.command == "serve":
        serve(root, args.tts, args.harness_socket)
    elif args.command == "queue":
        print(queue_test(root, args.delay, args.text, args.tts))
    else:
        with database(root) as db:
            db.row_factory = sqlite3.Row
            print(json.dumps([dict(r) for r in db.execute("SELECT * FROM jobs ORDER BY rowid")], ensure_ascii=False))


if __name__ == "__main__":
    main()
