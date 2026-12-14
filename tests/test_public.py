"""Offline checks using fake serials, a synthetic GPT and temporary files."""
import hashlib
import json
import struct
import sys
import tempfile
import unittest
import zlib
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/"tools"))
import bind, fetch, lx04


def fake_gpt(change=False):
    raw = bytearray(32768)
    raw[512:520]=b"EFI PART"
    struct.pack_into("<I",raw,524,92)
    layout=json.loads((ROOT/"recovery/lx04/layout.json").read_text())
    if change:
        layout[-1][2]-=1
    for i,(name,start,end) in enumerate(layout):
        offset=1024+128*i
        struct.pack_into("<QQ",raw,offset+32,start,end)
        struct.pack_into("72s",raw,offset+56,name.encode("utf-16-le"))
    struct.pack_into("<QIII",raw,584,2,128,128,zlib.crc32(raw[1024:17408]))
    struct.pack_into("<I",raw,528,zlib.crc32(raw[512:604]))
    return raw


class Public(unittest.TestCase):
    def test_layout(self):
        buf=fake_gpt()
        self.assertEqual(lx04.check_layout(buf),hashlib.sha256(buf).hexdigest())
        self.assertRaises(RuntimeError,lx04.check_layout,fake_gpt(True))
        for i in (512,567,1400):
            bad=buf.copy()
            bad[i]^=1
            self.assertRaises(RuntimeError,lx04.check_layout,bad)

    def test_local_binding(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(bind,"HOME",Path(tmp)):
            self.assertFalse(bind.matches("x8f","unit-A"))
            folder=Path(tmp)/"bindings"
            folder.mkdir()
            fp=bind.fingerprint("salt","unit-A")
            (folder/"x8f.txt").write_text("salt "+fp)
            self.assertTrue(bind.matches("x8f","unit-A"))
            self.assertFalse(bind.matches("lx04","unit-A"))
            self.assertFalse(bind.matches("x8f","unit-B"))

    def test_no_silent_overwrite(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"test"
            good=hashlib.sha256(b"ok").hexdigest()
            self.assertRaises(RuntimeError,fetch.stage,path,good,lambda p:p.write_bytes(b"bad"))
            self.assertFalse(path.exists())
            fetch.stage(path,good,lambda p:p.write_bytes(b"ok"))
            path.write_bytes(b"changed")
            self.assertRaises(RuntimeError,fetch.stage,path,good,lambda p:p.write_bytes(b"ok"))
            self.assertEqual(path.read_bytes(),b"changed")
