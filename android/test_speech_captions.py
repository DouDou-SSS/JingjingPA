"""Run from the project root with python3 -B -m unittest discover -s android."""
import base64
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import uuid

import gateway
import harness_reply
import speech_captions


def decode(header):
    return json.loads(base64.b64decode(header, validate=True))


class CaptionTests(unittest.TestCase):
    def test_edge_word_offsets_and_punctuation(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "metadata"
            path.write_text(''.join(json.dumps(dict(text=w, offset=t)) + '\n' for w, t in [
                ('我', 540000), ('在', 2060000), ('第二', 14560000), ('句', 21560000)]))
            self.assertEqual(decode(speech_captions.encode('我在。第二句！', path)),
                             [0, [[0, '我在。'], [1456, '第二句！']]])
            path.write_text('broken')
            self.assertEqual(decode(speech_captions.encode('我在。第二句！', path)),
                             [7, [[0, '我在。'], [3, '第二句！']]])

    def test_long_reply_and_mixed_text(self):
        raw = "**回答**\n" + "回答比较长，字幕会自动翻页。PA 在这里！" * 90
        text = harness_reply.speech_text(raw)
        scale, cues = decode(speech_captions.encode(text))
        self.assertEqual(scale, len(text))
        self.assertEqual(''.join(line for _, line in cues), text.replace('\n', ''))
        self.assertTrue(all(0 < len(line) <= 28 for _, line in cues))
        self.assertEqual(sorted(set(pos for pos, _ in cues)), [pos for pos, _ in cues])
        self.assertIsNone(speech_captions.encode(' '))

    def test_no_silent_pages_or_orphaned_list_numbers(self):
        _, cues = decode(speech_captions.encode('---\n1. 第一项。\n🙂\n2. 第二项。'))
        self.assertEqual(cues[0][0], 0)
        self.assertEqual([line for _, line in cues], ['1. 第一项。', '2. 第二项。'])

    def test_replay_and_synthesis_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with gateway.database(root) as db:
                db.execute('CREATE TABLE jobs(id TEXT PRIMARY KEY,source TEXT,state TEXT,ready_at REAL)')
                gateway.prepare_playback(db)
                gateway.prepare_playback(db)
            job = uuid.uuid4().hex
            with patch.object(gateway, 'speak', side_effect=TimeoutError):
                gateway.queue_harness_reply(root, job, 123, '这条答案不应显示', 'edge', True)
            self.assertEqual(gateway.queue_latest_replay(root, uuid.uuid4().hex), 204)
            with gateway.database(root) as db:
                rows = db.execute('SELECT cues FROM replay_audio JOIN playback_captions ON clip_id=original_id').fetchall()
            self.assertEqual(len(rows), 1)
            self.assertEqual(decode(rows[0][0])[1][0][1], '现在连不上语音服务，回答可以在电脑上查看。')


if __name__ == "__main__":
    unittest.main()
