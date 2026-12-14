"""No ADB server, device or real profile. Exercise the PA CLI and its shell commands."""
import contextlib
import io
import json
from pathlib import Path
import shlex
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]/"tools"))
import pa
import standby as st


class Pro8:
    def __init__(self):
        self.profile = "x8f"
        self.serial = "test-usb"
        self.build = list(st.BUILD)
        self.cfg = {st.SLEEP: '{"sm":false,"tsm":true,"ts":1345,"name":"A B"}',
                    st.SCREENSAVER: "1", st.OTA: "null"}
        self.pkgs = dict.fromkeys(st.PACKAGES, 0)
        self.pkgs["com.xiaomi.mico.appstore"] = 1
        self.enabled = ["com.xiaomi.mico.fallbackhome", "com.xiaomi.mico.settings", "com.xiaomi.wakeupservice"]
        self.home_name = pa.HOME
        self.apk = pa.APKS[pa.CURRENT]
        self.focus = "mCurrentFocus=Window{test u0 local.pa.lx04/local.pa.lx04.MainActivity}"
        self.power = "mDreamsEnabledSetting=false\nDisplay Power: state=ON"
        self.alarms = "Pending alarm batches: 1\nRTC system\nPendingIntent send count: 1\nRTC "+st.LAUNCHER
        self.jobs = "Registered 1 jobs:\n  JOB #1000/1: system"
        self.writes = []
        self.ignore = None

    def check(self):
        pass

    def installed(self):
        return self.apk

    def home(self):
        return self.home_name

    def shell(self, cmd):
        if cmd.startswith("getprop ro.product.model;"):
            return "\n".join(self.build)
        if cmd == "dumpsys window windows | grep mCurrentFocus":
            return self.focus
        if cmd == "getprop init.svc.audioserver":
            return "running"
        if cmd == "dumpsys alarm":
            return self.alarms
        if cmd == "dumpsys jobscheduler":
            return self.jobs
        if cmd == "dumpsys power":
            return self.power
        if cmd.startswith("cmd package resolve-activity"):
            return "com.xiaomi.mico.settings/.bigscreen.BigSettingActivity"
        if cmd == "pm list packages -e --user 0":
            return "\n".join("package:"+p for p in self.enabled)
        if cmd == "pm list packages -d --user 0":
            return "\n".join("package:"+p for p, mode in self.pkgs.items() if mode == 3)
        if cmd == "dumpsys package "+pa.APP:
            return "android.permission.RECORD_AUDIO: granted=true"
        if cmd.startswith("dumpsys package "):
            mode = self.pkgs[cmd.split()[-1]]
            return f"    User 0: installed=true hidden=false suspended=false stopped=false enabled={mode} instant=false"
        words = shlex.split(cmd)
        if words[:3] == ["settings","--user","0"]:
            action, namespace, key = words[3:6]
            assert namespace == st.SETTINGS[key]
            if action == "get":
                return self.cfg[key]
            assert action in ("put","delete")
            self.writes.append(key)
            if key != self.ignore:
                self.cfg[key] = "null" if action == "delete" else words[6]
            return ""
        if words[0] == "pm" and words[2:4] == ["--user","0"]:
            key = words[4]
            assert key in self.pkgs
            self.writes.append(key)
            if key != self.ignore:
                self.pkgs[key] = {"default-state":0,"enable":1,"disable-user":3}[words[1]]
            return ""
        raise AssertionError(cmd)


class Standby(unittest.TestCase):
    def setUp(self):
        self.d = Pro8()
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.enterContext(patch.object(pa, "SUPPORT", self.root))
        self.device = self.enterContext(patch.object(pa, "Device", return_value=self.d))
        self.enterContext(contextlib.redirect_stdout(io.StringIO()))
        self.enterContext(contextlib.redirect_stderr(io.StringIO()))
        self.enterContext(patch("subprocess.run",side_effect=AssertionError))

    def cli(self, *opts, action="standby", profile="x8f"):
        with patch.object(sys, "argv", ["pa.py",action,profile,"--serial",self.d.serial,*map(str,opts)]):
            pa.main()

    def backup(self):
        path, = self.root.rglob("standby.json")
        return path

    def test_default_readonly_and_strict_verify(self):
        self.cli()
        self.assertRaises(RuntimeError, self.cli, "--verify")
        self.assertFalse(self.d.writes)
        self.assertFalse(list(self.root.iterdir()))

    def test_active_update_and_hidden_factory_copy(self):
        user = "    User 0: installed=true hidden=false suspended=false enabled="
        active = "Packages:\n  Package [com.xiaomi.micolauncher]\n"+user+"3\n"
        stock = "Hidden system packages:\n  Package [com.xiaomi.micolauncher]\n"+user+"0\n"
        with patch.object(self.d, "shell", return_value=active+stock):
            self.assertEqual(st.read(self.d,st.LAUNCHER),3)
        with patch.object(self.d, "shell", return_value=active+"Package Changes:\n  User 0:\n    seq=0"):
            self.assertEqual(st.read(self.d,st.LAUNCHER),3)
        for ambiguous in (stock,active+active+stock):
            with patch.object(self.d, "shell", return_value=ambiguous):
                self.assertRaises(RuntimeError,st.read,self.d,st.LAUNCHER)

    def test_cli_rejects_wrong_profile_and_action(self):
        self.assertRaises(SystemExit, self.cli, "--apply", profile="lx04")
        self.assertRaises(SystemExit, self.cli, "--apply", action="home")
        self.assertRaises(SystemExit, self.cli, "--apply", "--verify")
        self.assertRaises(SystemExit, self.cli, "--scope", "updates")
        self.assertRaises(SystemExit, self.cli, "--apply", "--version", "0.13.0")
        self.device.assert_not_called()

    def test_guards_before_first_write(self):
        for key, value in (("build",["X8F","_a","2.0.121","271"]),("build",["X8F","_b","2.30.212","410"]),
                           ("apk","unknown"),("home_name",st.LAUNCHER+"/.Launcher"),("focus","null"),
                           ("enabled",[]),("profile","lx04")):
            with self.subTest(key=key), patch.object(self.d,key,value):
                self.assertRaises(RuntimeError,self.cli,"--apply")
        for raw in ('null','{"tsm":1,"sm":false}','{"tsm":true,"sm":true}'):
            with patch.dict(self.d.cfg,{st.SLEEP:raw}):
                self.assertRaises(RuntimeError,self.cli,"--apply")
        with patch.dict(self.d.pkgs,{st.LAUNCHER:2}):
            self.assertRaises(RuntimeError,self.cli,"--apply")
        self.assertFalse(self.d.writes)
        self.assertFalse(list(self.root.iterdir()))

    def test_apply_repeat_verify_and_scoped_recovery(self):
        old = st.state(self.d)
        self.cli("--apply")
        self.assertEqual(self.d.writes, [st.SLEEP,st.SCREENSAVER,st.OTA,"com.xiaomi.mico.romupdate",
                        "com.xiaomi.mico.appstore","com.xiaomi.mico.screensaver",st.LAUNCHER])
        backup = self.backup()
        self.assertNotIn(self.d.serial,backup.read_text())
        self.assertNotIn("A B",backup.read_text())
        self.assertEqual(st.state(self.d),st.TARGET)
        self.d.writes.clear()
        self.cli("--verify")
        self.cli("--apply")
        self.assertFalse(self.d.writes)
        self.assertEqual(self.backup(),backup)
        cfg = json.loads(self.d.cfg[st.SLEEP])
        self.assertEqual(cfg,{"tsm":False,"sm":False,"ts":1345,"name":"A B"})
        self.d.cfg[st.SLEEP] = json.dumps({**cfg,"ts":1200})
        sleep = self.d.cfg[st.SLEEP]
        self.d.cfg[st.SLEEP] = "null"
        self.cli("--restore",backup,"--scope","updates")
        self.d.cfg[st.SLEEP] = sleep
        self.assertEqual(self.d.pkgs[st.LAUNCHER],3)
        self.assertEqual(self.d.pkgs["com.xiaomi.mico.appstore"],1)
        self.assertEqual(self.d.cfg[st.OTA],"null")
        self.d.focus = "null"
        self.cli("--restore",backup,"--scope","desktop")
        self.assertEqual(st.state(self.d),old)
        self.assertEqual(json.loads(self.d.cfg[st.SLEEP])["ts"],1200)

    def test_verify_rejects_pending_work_or_missing_evidence(self):
        self.cli("--apply")
        self.d.writes.clear()
        for name, value in (("alarms",self.d.alarms.replace("RTC system","ELAPSED "+st.LAUNCHER)),
                            ("jobs",self.d.jobs+"\n  JOB #1001/2: com.xiaomi.mico.appstore/.Update"),
                            ("power","mDreamsEnabledSetting=true\nDisplay Power: state=ON"),
                            ("alarms","Permission denied"),("jobs","")):
            with self.subTest(name=name), patch.object(self.d,name,value):
                self.assertRaises(RuntimeError,self.cli,"--verify")
        self.assertFalse(self.d.writes)

    def test_partial_no_retry_and_safe_undo(self):
        self.d.pkgs["com.xiaomi.mico.romupdate"] = 3
        self.d.ignore = "com.xiaomi.mico.appstore"
        old = st.state(self.d)
        self.assertRaises(RuntimeError,self.cli,"--apply")
        self.assertEqual(self.d.writes,[st.SLEEP,st.SCREENSAVER,st.OTA,self.d.ignore])
        self.cli("--restore",self.backup())
        self.assertEqual(st.state(self.d),old)
        self.assertNotIn("com.xiaomi.mico.romupdate",self.d.writes)

    def test_wrong_device_corrupt_file_or_later_change(self):
        self.cli("--apply")
        self.d.writes.clear()
        path = self.backup()
        with patch.object(self.d,"serial","other"):
            self.assertRaises(RuntimeError,self.cli,"--restore",path)
        with patch.dict(self.d.pkgs,{st.LAUNCHER:1}):
            self.assertRaises(RuntimeError,self.cli,"--restore",path)
        path.write_text("{}")
        self.assertRaises(RuntimeError,self.cli,"--restore",path)
        self.assertFalse(self.d.writes)
