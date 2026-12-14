"""Find the completed native Harness turn for an accepted PA voice request."""

import re
import uuid

import harness_input


def history_since(address, session_id, after_seq):
    """Read backwards against a fixed log cut and return contiguous events."""
    query = {"op": "events", "sessionId": session_id, "maxMessages": 24}
    history = []
    while True:
        page = harness_input.request(address, query)
        events = [record["event"] for record in page["records"]]
        if not events:
            return history
        first = events[0]["seq"]
        before = query.get("beforeSeq")
        if before is not None and events[-1]["seq"] != before - 1:
            raise ValueError("Harness history page did not continue")
        previous = first - 1
        for event in events:
            if event["seq"] != previous + 1:
                raise ValueError("Harness history page is incomplete")
            previous = event["seq"]
        history = events + history
        # A queued prompt normally begins after the cursor. Also cover a turn
        # already open at that cursor so a shared turn can be detected.
        if not page["hasMore"] or (
            first <= after_seq and any(e["type"] == "turn/start" and e["seq"] <= after_seq for e in events)
        ):
            return history
        query.update(beforeSeq=first, throughSeq=page["cursor"])


def voice_turn(events, job_id, after_seq):
    """Return the final reply, if any, and whether the matched turn is still open."""
    request_id = str(uuid.UUID(hex=job_id))
    turn = None
    matching_input = other_input = False
    answer = ""
    for event in events:
        kind, data = event["type"], event["data"]
        if kind == "turn/start":
            turn = data["turn"]
            matching_input = other_input = False
            answer = ""
        elif kind == "user/message" and turn is not None:
            source = data.get("source", {})
            if source.get("kind") != "user":
                continue
            if source.get("rpcId") == request_id and event["seq"] > after_seq:
                matching_input = True
            else:
                other_input = True
        elif kind == "assistant/message" and matching_input and data.get("turn") == turn:
            message = data.get("message", {})
            answer = "\n".join(
                part["text"] for part in message.get("content", [])
                if part.get("type") == "text" and isinstance(part.get("text"), str)
            ).strip()
        elif kind == "turn/end" and data.get("turn") == turn:
            if matching_input:
                replayable = False
                if other_input:
                    answer = "这轮合并了多条消息，请在电脑上查看回答。"
                elif data.get("reason", {}).get("kind") != "completed":
                    answer = "这条语音任务没有正常完成，请在电脑上查看。"
                elif not answer:
                    answer = "任务已结束，请在电脑上查看结果。"
                else:
                    replayable = True
                return (event["seq"], answer, replayable), False
            turn = None
    return None, turn is not None and matching_input and not other_input


def speech_text(text):
    """Remove formatting and keep the spoken response brief."""
    text = re.sub(r"```[^\n]*\n[\s\S]*?```", " 代码请看电脑端。 ", text)
    text = re.sub(r"!?\[([^\]]+)\]\([^\n)]*\)", r"\1", text)
    text = re.sub(r"(?m)^\s{0,3}(?:#{1,6}\s+|[-*]\s+|>\s?)", "", text)
    text = text.replace("**", "").replace("`", "").strip()
    if len(text) > 1200:
        text = text[:1200].rstrip() + "。完整回答请在电脑上查看。"
    return text


def speech_expression(text):
    """Use an explicit opening cue to choose a face for playback."""
    opening = text.lstrip(" \t\n#*-0123456789.、")[:48]
    if opening.startswith(("抱歉", "对不起", "很遗憾", "辛苦了", "我理解你的感受", "听起来你很难过")):
        return "gentle"
    if opening.startswith(("哈哈", "恭喜", "太好了", "好消息", "真为你高兴", "替你高兴")):
        return "happy"
    return None


def audio_id(request_job, index):
    return uuid.uuid5(uuid.UUID(hex=request_job), f"pa-reply-{index}").hex
