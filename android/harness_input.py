"""Send transcribed LX04 input to the selected local Harness socket."""

import json
import socket
import uuid


class Rejected(Exception):
    """Harness replied with an explicit rejection."""


def request(address, payload, *, timeout=12):
    limit = {"list": 4_194_304, "events": 16_777_216}.get(payload["op"], 32_768)
    with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as client:
        client.settimeout(timeout)
        client.connect(str(address))
        client.sendall(json.dumps(payload, ensure_ascii=False).encode("utf-8") + b"\n")
        with client.makefile("rb") as stream:
            raw = stream.readline(limit + 1)
    if len(raw) > limit or not raw.endswith(b"\n"):
        raise ValueError("Incomplete or excessive Harness receipt")
    result = json.loads(raw)
    if result["ok"] is False:
        raise Rejected()
    if result["ok"] is not True or not isinstance(result["value"], dict):
        raise ValueError("Invalid Harness receipt")
    return result["value"]


def prepare(db):
    db.execute("""
        CREATE TABLE IF NOT EXISTS harness_requests (
            job_id TEXT PRIMARY KEY REFERENCES jobs(id),
            operation TEXT NOT NULL,
            workspace_id TEXT NOT NULL,
            session_id TEXT,
            after_seq INTEGER,
            state TEXT NOT NULL CHECK (state IN ('pending', 'accepted', 'rejected', 'unknown'))
        )
    """)
    db.execute("""
        CREATE TABLE IF NOT EXISTS harness_session_requests (
            request_id TEXT PRIMARY KEY,
            workspace_id TEXT NOT NULL,
            session_id TEXT
        )
    """)


def acknowledgement(state):
    if state == "accepted":
        return "DeepSeek 已收到这条消息。"
    if state == "rejected":
        return "DeepSeek 返回了错误，请查看电脑端。"
    return "暂未确认 DeepSeek 是否收到，请在电脑上查看。"


def submit(db, address, job_id, text):
    existing = db.execute("SELECT state FROM harness_requests WHERE job_id=?", (job_id,)).fetchone()
    if existing:
        return acknowledgement(*existing)

    try:
        binding = request(address, {"op": "status"})
        workspace_id = binding["workspaceId"]
        session_id = binding["active"]
        if binding.get("pending"):
            return "上一次会话切换还没有确认，请查看电脑端。"
        if not workspace_id or not session_id or session_id not in binding["sessionIds"]:
            return "鲸鲸PA 工作区还没有可用的当前会话，请查看电脑端。"
    except (OSError, ValueError, KeyError, TypeError, Rejected):
        return "PA 暂时无法连接 DeepSeek。"

    payload = {"op": "send", "requestId": str(uuid.UUID(hex=job_id)), "sessionId": session_id, "text": text}
    with db:
        saved = db.execute("""
            INSERT INTO harness_requests (job_id,operation,workspace_id,session_id,state)
            VALUES (?,'send',?,?,'pending') ON CONFLICT(job_id) DO NOTHING
        """, (job_id, workspace_id, session_id))
    if not saved.rowcount:
        return acknowledgement(*db.execute(
            "SELECT state FROM harness_requests WHERE job_id=?", (job_id,)
        ).fetchone())

    cursor = None
    try:
        result = request(address, payload)
        if (result.get("accepted") is not True or result.get("sessionId") != session_id
                or result.get("requestId") != payload["requestId"] or type(result.get("afterSeq")) is not int):
            raise ValueError("Invalid prompt acceptance")
        cursor = result["afterSeq"]
        state = "accepted"
    except Rejected:
        state = "rejected"
    except (OSError, ValueError, KeyError, TypeError):
        state = "unknown"

    with db:
        db.execute("UPDATE harness_requests SET state=?,after_seq=? WHERE job_id=?", (state, cursor, job_id))
    return acknowledgement(state)


def create_session(db, address, request_id):
    previous = db.execute("SELECT workspace_id,session_id FROM harness_session_requests WHERE request_id=?",
                          (request_id,)).fetchone()
    try:
        binding = request(address, {"op": "status"})
        workspace = binding["workspaceId"]
        if not workspace or binding["active"] not in binding["sessionIds"]:
            return 409
        if previous is not None:
            old_workspace, old_session = previous
            if old_workspace != workspace:
                return 409
            if old_session is not None:
                return 204 if binding["active"] == old_session else 409
        else:
            if binding.get("pending"):
                return 409
            with db:
                db.execute("INSERT INTO harness_session_requests (request_id,workspace_id) VALUES (?,?)",
                           (request_id, workspace))
        result = request(address, {"op": "new", "requestId": str(uuid.UUID(hex=request_id))})
        if result.get("workspaceId") != workspace or not result.get("sessionId"):
            return 503
    except (OSError, ValueError, KeyError, TypeError, Rejected):
        return 503

    with db:
        db.execute("UPDATE harness_session_requests SET session_id=? WHERE request_id=?",
                   (result["sessionId"], request_id))
    return 204 if result.get("active") is True else 409


def select_session(address, session_id):
    selected = request(address, {"op": "select", "sessionId": session_id})
    if selected.get("sessionId") != session_id or selected.get("active") is not True:
        raise ValueError("Invalid session selection receipt")
