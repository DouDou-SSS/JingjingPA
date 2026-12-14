"""Device-specific PA setup. Read-only by default. No partition writes."""
import argparse
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import re
import shutil
import sqlite3
import subprocess as sp
import sys

from kit import ROOT, APKS, CURRENT, apk, material, require, whisper

sys.path.insert(0, str(ROOT/"android"))
import gateway
import pa_update
import harness_input

APP = "local.pa.lx04"
HOME = APP + "/.MainActivity"
PROFILES = {"lx04": ("mi_lx04", "27", 18443), "x8f": ("mico_x8f", "28", 18449)}
SUPPORT = Path.home()/"Library/Application Support"
SOCKET = Path(os.environ.get("DSH_HOME", Path.home()/".dsh"))/"pa-lx04/bridge.sock"
PAIR_FILES = ("probe.properties","mac-ca.pem")


def state(profile):
    return SUPPORT/("PA "+profile.upper())/("wifi-gateway-"+str(PROFILES[profile][2]))


def bridge():
    status = harness_input.request(SOCKET, {"op":"status"})
    require(status.get("workspacePath")==str(Path.home()/"LX04") and status.get("active") and
            status["active"] in status.get("sessionIds",[]) and not status.get("pending"),
            "Check Harness workspace or binding. Do not call init on an existing workspace.")
    print("Harness binding OK, sessions",len(status["sessionIds"]))
    if "workspaceTitle" not in status:
        print("Cartoon activity needs the updated PA plugin. Reload it before testing the whale UI.")
    elif status["workspaceTitle"] != "鲸鲸PA":
        print("Check PA workspace title. Existing sessions and path must be preserved.")


def profile_check(profile):
    root = state(profile)
    cfg = gateway.config(root)
    require(cfg["port"] == PROFILES[profile][2] and cfg["host"] != cfg["peer"], "Profile mismatch")
    require((root/"probe.properties").read_text() ==
            f"origin=https://{cfg['host']}:{cfg['port']}\ntoken={cfg['token']}\n", "Pairing mismatch")
    sp.run(["openssl","x509","-checkend","0","-noout","-in",root/"mac-ca.pem"],check=True)
    require((root/"key.pem").is_file() and (root/"probe.sqlite3").is_file(), "Incomplete gateway")
    return cfg


def status():
    for p in PROFILES:
        if not state(p).is_dir():
            print(p, "not paired at standard path")
            continue
        try:
            cfg = profile_check(p)
            print(p, "local profile valid, HTTPS port",cfg['port'])
            with sqlite3.connect((state(p)/"probe.sqlite3").as_uri()+"?mode=ro",uri=True) as db:
                for row in db.execute("SELECT source,state,count(*) FROM jobs GROUP BY source,state"):
                    print(*row)
        except (OSError, ValueError, KeyError, sqlite3.Error, RuntimeError, sp.CalledProcessError):
            print(p, "profile needs attention")
    try:
        bridge()
    except (OSError, ValueError, RuntimeError, harness_input.Rejected):
        print("Harness unavailable or not bound, see docs/部署与验收.md")


def prepare(profile, host, peer):
    for addr in (host, peer):
        require(ipaddress.IPv4Address(addr).is_private and not ipaddress.IPv4Address(addr).is_loopback,
                "Use LAN IPv4 addresses")
    require(host != peer, "Host and peer must differ")
    root = state(profile)
    other = state("lx04" if profile=="x8f" else "x8f")
    if (other/"host.json").is_file():
        require(gateway.config(other)["peer"] != peer, "Peer is already assigned to other device")
    require(not root.exists(), "Profile exists. Preserve it, see renewal instructions.")
    gateway.prepare(root, host, PROFILES[profile][2], peer)
    if profile=="x8f":
        shutil.copyfile(ROOT/"recovery/x8f/clock-layout.json",root/"clock-layout.json")
        (root/"clock-editor.enabled").touch()
    print("Prepared",profile,root)


class Device:
    def __init__(self, profile, serial):
        require(serial and re.fullmatch(r"[A-Za-z0-9._/-]+", serial), "Set --serial to the USB serial")
        self.profile = profile
        self.serial = serial
        self.adb = [str(material("platform-tools/adb")),"-P","15141","-s",serial]
        self.check()

    def call(self, *args, data=None, timeout=20):
        return sp.run([*self.adb,*args],input=data,stdout=sp.PIPE,check=True,timeout=timeout).stdout

    def shell(self, cmd, timeout=20):
        return self.call("shell",cmd,timeout=timeout).decode().strip()

    def check(self):
        # Require exactly one authorized USB device. Do not accept a network serial.
        unique = sp.check_output(self.adb[:3]+["-d","get-serialno"],text=True,timeout=10).strip()
        require(unique==self.serial, "USB identity mismatch")
        model,sdk,_ = PROFILES[self.profile]
        props = self.shell("getprop ro.product.device; getprop ro.build.version.sdk; getprop sys.boot_completed; am get-current-user")
        require(props.splitlines()==[model,sdk,"1","0"],"Wrong device, API, boot state or user")

        print("USB",model,"API",sdk,"slot",self.shell("getprop ro.boot.slot_suffix"))

    def installed(self):
        path = self.shell("pm path "+APP).removeprefix("package:")
        require(re.fullmatch(r"/data/app/[A-Za-z0-9=._+/-]+/base\.apk",path), "Unexpected PA path")
        return self.shell("sha256sum "+path).split()[0]

    def inspect(self):
        for prop in ("ro.product.model","ro.mi.sw_ver","ro.build.version.incremental","ro.board.platform","ro.boot.verifiedbootstate","init.svc.mivpm"):
            print(prop, self.shell("getprop "+prop))
        print(self.shell("ip -4 addr show wlan0 | grep 'inet ' || true"))
        print(self.shell("dumpsys package "+APP+" | grep -E 'versionName=|RECORD_AUDIO: granted=' || true"))
        print("HOME",self.home())

    def home(self):
        return self.shell("cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME").splitlines()[-1]

    def install(self, version):
        require(b"Success" in self.call("install","-r",str(apk(version)),timeout=180), "Installation failed")
        require(self.installed()==APKS[version], "Installed APK differs")
        print("Installed APK verified",version)

    def pair(self):
        cfg = profile_check(self.profile)
        require(self.installed() in APKS.values(), "Unknown APK, verify installation first")
        addr = self.shell("ip -4 addr show wlan0")
        require("inet "+cfg["peer"]+"/" in addr, "Device IP differs from configured peer")
        self.shell("am force-stop "+APP)
        self.shell("run-as "+APP+" mkdir -p files")
        for f in PAIR_FILES:
            raw=(state(self.profile)/f).read_bytes()
            self.call("shell","-T",f'run-as {APP} sh -c "umask 077; cat > files/{f}.new"',data=raw)
            require(self.shell(f"run-as {APP} sha256sum files/{f}.new").split()[0]==hashlib.sha256(raw).hexdigest(),
                    "Copy mismatch")
        for f in PAIR_FILES:
            self.shell(f"run-as {APP} mv files/{f}.new files/{f}")
        print(self.shell("am start -W -n "+HOME))
        print("Private files verified. Confirm microphone permission on the screen.")

    def set_home(self):
        require(self.installed() in APKS.values(), "Unknown PA version")
        print("Previous HOME",self.home())
        self.shell("cmd package set-home-activity --user 0 "+HOME)
        require(self.home() in (HOME, APP+"/"+APP+".MainActivity"), "Could not set HOME")
        self.shell("input keyevent KEYCODE_HOME")
        print("HOME",self.home())


def main():
    os.umask(0o077)
    parser=argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("action",nargs="?",default="status",
                        choices=["status","update","withdraw","update-status","prepare","serve","inspect","install","pair","home","standby"])
    parser.add_argument("profile",nargs="?",choices=PROFILES)
    parser.add_argument("--host")
    parser.add_argument("--peer")
    parser.add_argument("--serial")
    parser.add_argument("--version",choices=APKS,default=CURRENT)
    policy=parser.add_mutually_exclusive_group()
    policy.add_argument("--apply",action="store_true",help="standby x8f: save current settings and apply PA defaults")
    policy.add_argument("--verify",action="store_true",help="standby x8f: require PA defaults and working HOME")
    policy.add_argument("--restore",type=Path,metavar="SNAPSHOT",help="standby x8f: restore saved settings")
    parser.add_argument("--scope",choices=["desktop","updates"],help="restore just one group")
    a=parser.parse_args()
    if a.scope and not a.restore:
        parser.error("--scope requires --restore")
    if a.action=="standby":
        if a.profile!="x8f" or not a.serial:
            parser.error(f"Use standby x8f --serial USB_SERIAL with PA {CURRENT}")
        import standby
        return standby.run(Device(a.profile,a.serial), SUPPORT/"PA X8F"/"standby", a)
    if a.apply or a.verify or a.restore:
        parser.error("Standby options require standby x8f")
    if a.action=="status":
        return status()
    if not a.profile:
        parser.error("Choose lx04 or x8f")
    if a.action in ("update","withdraw","update-status"):
        folder = state(a.profile)
        if a.action == "withdraw":
            pa_update.withdraw(folder)
            print(a.profile, "已撤回更新，已下载的文件不受影响")
            return
        profile_check(a.profile)
        if a.action == "update":
            if a.version != CURRENT:
                parser.error("仅能发布当前版本")
            data = pa_update.publish(folder, ROOT/"android/AndroidManifest.xml", apk(), APKS[CURRENT])
            print(a.profile, data["version"], "已备好，24 小时内有效。请在设备上确认安装。")
        else:
            data = pa_update.offer(folder)
            if not data:
                print(a.profile, "当前没有可用更新")
            else:
                print(a.profile, data["version"], "设备已回报相同的安装包摘要" if
                      pa_update.confirmed(folder, data) else "未收到安装校验回执")
        return
    if a.action=="prepare":
        if not a.host or not a.peer:
            parser.error("Set --host and --peer")
        return prepare(a.profile,a.host,a.peer)
    if a.action=="serve":
        profile_check(a.profile)
        bridge()
        os.environ["HF_HUB_OFFLINE"]="1"
        os.environ["PA_WHISPER_MODEL"]=str(whisper())
        return gateway.serve(state(a.profile),"edge",SOCKET)
    d=Device(a.profile,a.serial)
    if a.action=="inspect":
        d.inspect()
    elif a.action=="install":
        d.install(a.version)
    elif a.action=="pair":
        d.pair()
    elif a.action=="home":
        d.set_home()


if __name__=="__main__":
    main()
