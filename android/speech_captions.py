"""Short pages of the actual spoken text, in the audio file's time base."""

import base64
import json
import re

# A single line at normal size on the X8F. The smaller screen can wrap it.
PAGE = 26
END = re.compile(r'[。！？!?；;…\n]|(?<!\d)\.(?=\s|$)')
PAUSE = re.compile(r'[，、,：:]|\s')
CLOSING = "。，、！？：；,.!?:;”’」』）)]》…"


def pages(text):
    """Retain punctuation and source positions for alignment with the synthesizer."""
    start = 0
    while start < len(text):
        if text[start].isspace():
            start += 1
            continue
        limit = min(start + PAGE, len(text))
        stop = END.search(text, start, limit)
        if stop:
            end = stop.end()
        elif limit == len(text):
            end = limit
        else:
            # Prefer a natural pause to splitting a word or a number.
            cuts = [m.end() for m in PAUSE.finditer(text, start + 6, limit)]
            end = cuts[-1] if cuts else limit
        while end < len(text) and text[end] in CLOSING and end < limit + 2:
            end += 1
        line = text[start:end].strip()
        # Skip silent dividers, emoji-only lines and closing marks left over
        # after a page break. They have no separate spoken start time.
        if any(char.isalnum() for char in line):
            yield start, line
        start = end


def timed_starts(text, lines, marks):
    """Match Edge words to the source, keeping punctuation the voice skips."""
    if len(lines) == 1:
        return [0]
    starts = [0]
    cursor = 0
    for mark in marks:
        word = mark["text"].strip()
        if not word:
            continue
        pos = text.find(word, cursor, cursor + len(word) + 32)
        if pos < 0:
            continue
        cursor = pos + len(word)
        if cursor <= lines[len(starts)][0]:
            continue
        ms = int(mark["offset"]) // 10_000  # Edge offsets are in 100 ns ticks.
        skipped = text[lines[len(starts)][0]:pos]
        if sum(char.isalnum() for char in skipped) > 4 or ms <= starts[-1] or ms > 600_000:
            break
        starts.append(ms)
        if len(starts) == len(lines):
            return starts
    return None


def encode(text, metadata=None):
    """Return a bounded ASCII header. Missing timing must never block playback."""
    text = re.sub(r'[^\S\n]+', ' ', text).strip()
    if not text or len(text) > 4096:
        return None
    lines = list(pages(text))
    if not lines or len(lines) > 256:
        return None
    starts = None
    if metadata is not None:
        try:
            with metadata.open(encoding="utf-8") as stream:
                starts = timed_starts(text, lines, (json.loads(row) for row in stream))
        except (OSError, KeyError, TypeError, ValueError, OverflowError, AttributeError):
            pass
    # scale=0 means absolute ms. Otherwise scale source offsets to media duration.
    first = lines[0][0]
    cues = [[starts[i] if starts else pos - first, line] for i, (pos, line) in enumerate(lines)]
    raw = json.dumps([0 if starts else len(text) - first, cues], ensure_ascii=False, separators=(',', ':'))
    header = base64.b64encode(raw.encode("utf-8")).decode("ascii")
    return header if len(header) <= 16_384 else None
