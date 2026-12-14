"""PA desktop and update policy for the final X8F system. No reboot or flash."""
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import tempfile

from kit import APKS, CURRENT, require, sha

APP = "local.pa.lx04"
SLEEP = "mico_sleep_moded"
SCREENSAVER = "screensaver_enabled"
OTA = "ota_disable_automatic_update"
LAUNCHER = "com.xiaomi.micolauncher"
SETTINGS = {SLEEP: "global", SCREENSAVER: "secure", OTA: "global"}
PACKAGES = {
    "com.xiaomi.mico.romupdate": "updates",
    "com.xiaomi.mico.appstore": "updates",
    "com.xiaomi.mico.screensaver": "desktop",
    LAUNCHER: "desktop",  # disable last, restore first
}
GROUP = {SLEEP: "desktop", SCREENSAVER: "desktop", OTA: "updates", **PACKAGES}
TARGET = {SLEEP: False, SCREENSAVER: "0", OTA: "1", **dict.fromkeys(PACKAGES, 3)}
PM = {0: "default-state", 1: "enable", 3: "disable-user"}
BUILD = ["X8F", "_b", "2.30.212", "409"]


def check_build(d):
    require(d.profile == "x8f", "仅支持 Pro 8")
    # Device also checks unique USB serial, mico_x8f, API 28, boot and user 0.
    info = d.shell("getprop ro.product.model; getprop ro.boot.slot_suffix; "
                   "getprop ro.mi.sw_ver; getprop ro.build.version.incremental")
    require(info.splitlines() == BUILD, "只在 X8F B 槽 2.30.212 / 409 执行，保留 A 槽调试入口")


def check_home(d):
    require(d.installed() == APKS[CURRENT], f"请先核对鲸鲸PA {CURRENT} 公开版安装包")
    require(d.home() in (APP+"/.MainActivity", APP+"/"+APP+".MainActivity"), "先将 PA 设为 HOME")
    focus = d.shell("dumpsys window windows | grep mCurrentFocus")
    require(APP+"/"+APP+".MainActivity" in focus, "请先回到 PA 前台")
    enabled = set(d.shell("pm list packages -e --user 0").splitlines())
    for pkg in ("com.xiaomi.mico.fallbackhome", "com.xiaomi.mico.settings", "com.xiaomi.wakeupservice"):
        require("package:"+pkg in enabled, "缺少备用桌面、设置或音频组件 "+pkg)
    settings = d.shell("cmd package resolve-activity --brief --user 0 -a com.mico.settings.big -p com.xiaomi.mico.settings")
    require("com.xiaomi.mico.settings/.bigscreen.BigSettingActivity" in settings, "小米设置入口不可用")
    require(d.shell("getprop init.svc.audioserver") == "running", "音频服务未就绪")
    require("android.permission.RECORD_AUDIO: granted=true" in d.shell("dumpsys package "+APP),
            "请先授予 PA 麦克风权限")


def sleep_config(d):
    raw = d.shell("settings --user 0 get global "+SLEEP)
    require(raw != "null", "请先在小米设置中初始化定时睡眠选项，再检查")
    cfg = json.loads(raw)
    require(isinstance(cfg, dict) and type(cfg.get("tsm")) is bool and cfg.get("sm") is False,
            "请先退出睡眠模式并核对定时设置格式")
    return cfg


def read(d, key):
    if key == SLEEP:
        return sleep_config(d)["tsm"]
    if key in SETTINGS:
        value = d.shell(f"settings --user 0 get {SETTINGS[key]} {key}")
        require(value in ("null", "0", "1"), "未知设置值 "+key)
        return value
    # Android 9 also dumps the factory copy of a system app updated via the store.
    # Its User 0 line describes the inactive copy, not the installed update.
    current = d.shell("dumpsys package "+key).partition("Hidden system packages:")[0]
    # The separate Package Changes section has an empty "User 0:" header.
    rows = [line for line in current.splitlines() if line.strip().startswith("User 0: ")]
    require(len(rows) == 1 and {"installed=true", "hidden=false", "suspended=false"} <= set(rows[0].split()),
            "组件不存在或不可用 "+key)
    match = re.search(r"\benabled=([013])\b", rows[0])
    require(match, "未知组件状态 "+key)
    return int(match[1])


def state(d, keys=TARGET):
    values = {key: read(d, key) for key in keys}
    disabled = set(d.shell("pm list packages -d --user 0").splitlines())
    for pkg in PACKAGES.keys() & values.keys():
        require(("package:"+pkg in disabled) == (values[pkg] == 3), "组件状态不一致 "+pkg)
    return values


def check_runtime(d):
    power = d.shell("dumpsys power")
    require("mDreamsEnabledSetting=false" in power and "Display Power: state=ON" in power,
            "请检查系统屏保及亮屏状态")
    # History survives cancellation. Look only at pending alarms and registered jobs.
    alarms = d.shell("dumpsys alarm")
    jobs = d.shell("dumpsys jobscheduler")
    require("Pending alarm batches:" in alarms and "PendingIntent send count:" in alarms
            and re.search(r"Registered \d+ jobs:", jobs), "无法确认闹钟或作业状态")
    alarms = alarms.split("Pending alarm batches:", 1)[1].split("PendingIntent send count:", 1)[0]
    active = [s for s in alarms.splitlines() if re.search(r"RTC|ELAPSED|operation=|listener=|tag=", s)]
    active.extend(s for s in jobs.splitlines() if s.lstrip().startswith("JOB #"))
    for pkg in PACKAGES:
        require(not any(pkg in s for s in active), "仍有相关闹钟或作业，请核实 "+pkg)
    print("系统屏保已关闭，屏幕点亮，未见四个组件的待执行闹钟或已登记作业")


def snapshot(d, root, before):
    root.mkdir(mode=0o700, parents=True, exist_ok=True)
    folder = Path(tempfile.mkdtemp(dir=root, prefix="before-"))
    path = folder/"standby.json"
    data = {"schema": 1, "usb": hashlib.sha256(d.serial.encode()).hexdigest(),
            "build": BUILD, "before": before}
    with path.open("x") as f:
        json.dump(data, f, sort_keys=True)
        f.flush()
        os.fsync(f.fileno())
    (folder/"standby.sha256").write_text(sha(path)+"\n")
    require(load(d, path) == before, "快照回读失败")
    print("恢复快照", path, flush=True)
    return path


def load(d, path):
    require(path.name == "standby.json" and sha(path) == path.with_suffix(".sha256").read_text().strip(),
            "快照或校验文件不匹配")
    data = json.loads(path.read_text())
    require(data["schema"] == 1 and data["build"] == BUILD and
            data["usb"] == hashlib.sha256(d.serial.encode()).hexdigest(), "快照不属于此设备与版本")
    before = data["before"]
    require(before.keys() == TARGET.keys() and type(before[SLEEP]) is bool and
            all(before[k] in ("null", "0", "1") for k in (OTA, SCREENSAVER)) and
            all(type(before[k]) is int and before[k] in PM for k in PACKAGES), "快照字段有误")
    return before


def change(d, key, old, value):
    check_build(d)
    if key in PACKAGES:
        if key == LAUNCHER and value == 3:
            check_home(d)
        cmd = f"pm {PM[value]} --user 0 {key}"
    elif key == SLEEP:
        # Preserve all other preferences, including edits made since the snapshot.
        cfg = sleep_config(d)
        require(cfg["tsm"] == old, "定时睡眠已变化")
        cfg["tsm"] = value
        raw = json.dumps(cfg, separators=(",", ":"))
        cmd = "settings --user 0 put global "+key+" "+shlex.quote(raw)
    elif value == "null":
        cmd = f"settings --user 0 delete {SETTINGS[key]} {key}"
    else:
        cmd = f"settings --user 0 put {SETTINGS[key]} {key} {value}"
    if key != SLEEP:
        require(read(d, key) == old, "状态已变化 "+key)
    print("写入", key, value, flush=True)
    d.shell(cmd)
    require(read(d, key) == value, "回读不符，停止且不重试 "+key)
    if key == SLEEP:
        require(sleep_config(d) == cfg, "其他睡眠设置有变化，停止")


def run(d, root, args):
    check_build(d)
    goal = TARGET
    if args.restore:
        # Recovery must remain possible if PA has stopped working.
        original = load(d, args.restore)
        goal = {key: original[key] for key in reversed(TARGET)
                if (not args.scope or GROUP[key] == args.scope) and original[key] != TARGET[key]}
    before = state(d, goal)
    if args.restore:
        for key in goal:
            require(before[key] in (goal[key], TARGET[key]), "有后续人工改动，先核实 "+key)
    pending = [key for key in goal if goal[key] != before[key]]
    print("待变更", ", ".join(pending) or "无")
    if not args.restore:
        check_home(d)
    if not (args.apply or args.restore):
        if args.verify:
            require(not pending, "配置尚未完成")
            check_runtime(d)
        print("只读检查完成。请另行验收重启、Wi-Fi、语音和长待机。")
        return
    if not pending:
        print("无写入，保留现有快照")
        return
    if args.apply:
        snapshot(d, root, before)
    d.check()
    for key in pending:
        change(d, key, before[key], goal[key])
    require(state(d, goal) == goal, "最终状态不符，请只读检查")
    if args.apply:
        check_home(d)
    print("配置回读一致。请按手册正常重启并复核。")
