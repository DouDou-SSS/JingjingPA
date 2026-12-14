"""Mac SP5.5 maintenance for the recorded LX04. Each stage must be invoked separately."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import select
import subprocess
import sys
import time
import tty
import zipfile

from kit import ROOT, LX_EXTRA, material, require, sha, verified
from pa import Device

from bind import matches
import struct
import zlib


def check_layout(buf):
    require(len(buf)==32768 and buf[512:520]==b"EFI PART", "Missing GPT")
    header = bytearray(buf[512:604])
    size, crc = struct.unpack_from("<II", header, 12)
    header[16:20] = bytes(4)
    require(size==92 and zlib.crc32(header)==crc, "Invalid GPT header CRC")
    off, count, stride, checksum = struct.unpack_from("<QIII", header, 72)
    require((off,count,stride)==(2,128,128), "Unknown table")
    entries = buf[1024:1024+128*128]
    require(zlib.crc32(entries)==checksum, "Invalid GPT entry CRC")
    layout = []
    for i in range(0, len(entries), 128):
        row = entries[i:i+128]
        if any(row):
            layout.append([row[56:].decode("utf-16-le").rstrip(chr(0)), *struct.unpack_from("<QQ",row,32)])
    require(layout==json.loads((ROOT/"recovery/lx04/layout.json").read_text()),"Unsupported partition map")
    return hashlib.sha256(buf).hexdigest()


def saved_gpt():
    with (root/"backup/system-and-device.bin").open("rb") as f:
        return check_layout(f.read(32768))


CONFIG = {"readback": "37e94a4396a4ba246548f55b2f2491f6fbf3bafcf0895861bfaca0ecc8434306",
          "upgrade": "e96f141743f9a86edc6a81ed043368064b9212ad5af2b472541cf8dafb384e1b"}
REGIONS = {"boot1.bin": ("mmcblk0boot0", 0, 2097152),
           "boot2.bin": ("mmcblk0boot1", 0, 2097152),
           "gpt-tail.bin": ("mmcblk0", 3791618048, 32768),
           "system-and-device.bin": ("mmcblk0", 0, 2634022912)}
PARTS = ["preloader","lk_a","boot_a","odmdtbo_a","tee_a","system_a","system_b","vendor_a","userdata"]


def check_backup(folder):
    manifest = json.loads((folder/"manifest.json").read_text())
    require(manifest.keys() == REGIONS.keys(), "Incomplete backup")
    for name, spec in REGIONS.items():
        item = manifest[name]
        require((item["source"],item["offset"],item["size"]) == spec, "Incorrect backup map")
        require(verified(folder/name,item["sha256"]).stat().st_size == spec[2], name)
    with (folder/"system-and-device.bin").open("rb") as saved:
        check_layout(saved.read(32768))
    print("Verified LX04 backup and GPT")


def check_spft(folder):
    for name, digest in CONFIG.items():
        verified(folder/(name+".xml"), digest)
    for name, digest in LX_EXTRA.items():
        verified(folder/name, digest)
    for name in ("sp5.5-image.zip", "lx04-flashtool.zip"):
        with zipfile.ZipFile(material("lx04/"+name)) as z:
            for entry in z.infolist():
                path = folder/entry.filename
                if not entry.is_dir() and (entry.filename.startswith("sp5.5/") or
                        path.suffix.lower() in (".exe",".dll",".xsd")):
                    with z.open(entry) as src:
                        verified(path,hashlib.file_digest(src,"sha256").hexdigest())
    print("Verified SPFT, SP5.5 and command XML")


def check_receipt(tag, text):
    required = ["DA Connected","Readback Succeeded." if tag=="readback" else "Download Succeeded.",
                "All command exec done!", "Disconnect!"]
    require(tag in CONFIG and all(x in text for x in required) and
            not re.search(r"Exception:|failed|err_code",text,re.I), "Check SPFT log")
    names = re.findall(r"WRITE TO PARTITION \[ (\w+) \]",text)
    require(names == ([] if tag=="readback" else PARTS), "Unexpected partition list")
    if tag=="readback":
        require("32768 / 32768" in text and "Format Succeeded" not in text, "Not a GPT readback")
    else:
        require("Firmware Upgrade Command::Create" in text,"Wrong command")


def target_usb():
    dev.check()
    key = dev.call("shell","getprop ro.serialno")
    require(matches("lx04",dev.serial,key.decode().strip()), "Different LX04 serial")
    require(dev.shell("getprop ro.product.model; getprop ro.board.platform; id -u").splitlines()
            == ["LX04","mt8167","0"],"Need known LX04 with its existing root USB ADB")
    return dev.adb


def backup(folder):
    target_usb()
    require(int(dev.shell("cat /sys/block/mmcblk0/size"))*512==3791650816,"eMMC size changed")
    folder.mkdir(mode=0o700)
    manifest={}
    for name,(source,offset,size) in REGIONS.items():
        require(offset%4096==0 and size%4096==0,"Block map")
        target_usb()
        with (folder/name).open("xb") as out:
            subprocess.run([*dev.adb,"exec-out",f"dd if=/dev/block/{source} bs=4096 "
                            f"skip={offset//4096} count={size//4096} 2>/dev/null"],stdout=out,check=True)
        require((folder/name).stat().st_size==size, "Short backup")
        manifest[name]=dict(source=source, offset=offset, size=size, sha256=sha(folder/name))
        print("Saved",name,flush=True)
    (folder/"manifest.json").write_text(json.dumps(manifest,indent=2))
    check_backup(folder)
    (folder/"device.sha256").write_text(hashlib.sha256(dev.serial.encode()).hexdigest())


def baseline():
    target_usb()
    require(dev.shell("getprop ro.boot.verifiedbootstate; getprop ro.boot.slot_suffix").splitlines()
            ==["green","_a"], "Boot state")
    gpt=dev.call("exec-out","dd if=/dev/block/mmcblk0 bs=4096 count=8 2>/dev/null")
    require(check_layout(gpt)==saved_gpt(),"Post-flash GPT differs")
    output = dev.shell("find / -maxdepth 1 -type f -exec sha256sum {} +; "
                       "find /system /vendor /sbin -type f -exec sha256sum {} +",timeout=240)
    actual = {}
    for line in output.splitlines():
        digest,path = line.split(None,1)
        require(path not in actual, "Duplicate path")
        actual[path]=digest
    aggregate = hashlib.sha256(json.dumps(actual,sort_keys=True,separators=(",",":")).encode()).hexdigest()
    require(len(actual)==2363 and aggregate=="0d0165c5298fb0ef6721a347eaa4b9832b7e774eeef2e53d671f546cb14ca47e","OS baseline differs")
    require(not dev.shell("pm list packages -3") and not dev.shell("pm path local.pa.lx04 || true"),
            "Not a clean installation")
    print("Verified green boot, 2363 file hashes and clean preinstall state")


def log(*args):
    print(time.strftime('%H:%M:%S'),*args,flush=True)


def vendor_status(tag):
    out=(root/(tag+'.log')).read_text(errors='ignore')[-2048:]
    return 'All command exec done!' in out or 'Exception: err_code' in out or proc.poll() is not None


def relay(master, tag):
    term = None
    started = time.monotonic()
    first_seen=None
    rx=tx=0
    lasttick=started
    while term is None:
        if first_seen and os.path.exists(usb):
            ports=[p for p in comports() if p.device==usb and (p.vid,p.pid)==(0x0e8d,0x2000)]
            if len(ports)==1:
                term=serial.Serial(usb,baudrate=115200,timeout=0,write_timeout=2,exclusive=True)
                log("LX04 preloader connected")
                break
        if select.select([master],[],[],0.012)[0]:
            data=os.read(master,16384)
            if data and first_seen is None:
                first_seen=time.monotonic()
                log('Vendor port opened')
                subprocess.Popen(target_usb()+['reboot'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
                log("Rebooted verified LX04 via USB")
        now=time.monotonic()
        if now-lasttick > 0.5:
            if vendor_status(tag):
                log('Vendor app finished before hardware connected')
                return
            lasttick=now
        if now-started>190:
            log('No preloader before deadline')
            return
    native=term.fileno()
    os.set_blocking(native,False)
    os.set_blocking(master,False)
    outgoing={native:bytearray(),master:bytearray()}
    peer={master:native,native:master}
    lasttick=time.monotonic()
    next_milestone=1024*1024
    end_state=None
    while True:
        now=time.monotonic()
        if now-lasttick>1.0:
            if vendor_status(tag):
                if end_state is None:
                    end_state=now
                elif now-end_state>2:
                    log("Vendor finished")
                    break
            lasttick=now
        inputs=[src for src in peer if len(outgoing[peer[src]]) < 1024*1024]
        outputs=[dest for dest in peer if outgoing[dest]]
        reads,writes,_=select.select(inputs,outputs,[],0.05)
        for dest in writes:
            try:
                written=os.write(dest,outgoing[dest][:65536])
            except BlockingIOError:
                continue
            del outgoing[dest][:written]
            if dest==native:
                tx+=written
            else:
                rx+=written
        for src in reads:
            try:
                data=os.read(src,65536)
            except BlockingIOError:
                continue
            except OSError as e:
                log("Interface closed",e, "sent",tx,"received",rx)
                return
            if not data:
                log("Interface ended", "sent",tx,"received",rx)
                return
            outgoing[peer[src]].extend(data)
        if rx+tx>=next_milestone:
            log("sent",tx,"received",rx)
            next_milestone+=64*1024*1024
    log("Closed relay","sent",tx,"received",rx)


def execute(tag):
    global serial, comports, proc
    sys.path.insert(0, str(material("lx04/pyserial-3.5-py2.py3-none-any.whl")))
    import serial
    from serial.tools.list_ports import comports
    target_usb()
    require(not os.path.exists(usb), "Unexpected serial device already present")
    prefix=root/"prefix"
    winebin=root/"Wine Stable.app/Contents/Resources/wine/bin"
    env=dict(os.environ,WINEPREFIX=str(prefix),WINEDLLOVERRIDES='winemenubuilder.exe=d;mscoree=d;mshtml=d',
             WINEDEBUG='-all')
    if not prefix.exists():
        subprocess.run([winebin/"wineboot","-i"],env=env,check=True)
        (prefix/"drive_c/LX04").symlink_to(root/"spft")
    require((prefix/"drive_c/LX04").resolve()==root/"spft","Wine mapping")
    master,slave=os.openpty()
    try:
        tty.setraw(slave)
        link=prefix/"dosdevices/com8"
        if link.is_symlink():
            link.unlink()
        link.symlink_to(os.ttyname(slave))
        logfile=root/(tag+".log")
        with logfile.open("xb") as out:
            proc=subprocess.Popen([winebin/"wine",r"C:\LX04\FlashTool\_SPFT.exe","-i",
                                   "C:\\LX04\\"+tag+".xml"],cwd=prefix/"drive_c",
                                   env=env,stdout=out,stderr=subprocess.STDOUT)
        relay(master,tag)
    finally:
        os.close(master)
        os.close(slave)
    require(proc.wait(timeout=60)==0, "SPFT failed")
    check_receipt(tag,logfile.read_text(errors="ignore"))
    if tag=="readback":
        verified(root/"spft/readback.bin",saved_gpt())
    print("Verified",tag,"receipt. Stop and recheck device before proceeding.")


def main():
    global root, dev, usb
    os.umask(0o077)
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action",choices=["check","backup","readback","upgrade","baseline"])
    parser.add_argument("work",type=Path)
    parser.add_argument("--serial")
    parser.add_argument("--port")
    parser.add_argument("--erase-and-upgrade",action="store_true")
    args=parser.parse_args()
    root=args.work.resolve(strict=True)
    usb=args.port
    if args.action in ("readback","upgrade"):
        require(usb and re.fullmatch("/dev/cu.usbmodem[0-9]+",usb), "Specify the verified --port")
    require((args.action=="upgrade")==args.erase_and_upgrade, "Explicit --erase-and-upgrade only for upgrade")
    if args.action=="check":
        return check_spft(root/"spft")
    dev=Device("lx04",args.serial)
    if args.action=="baseline":
        return baseline()
    if args.action=="backup":
        return backup(root/"backup")
    check_spft(root/"spft")
    check_backup(root/"backup")
    if args.action=="upgrade":
        check_receipt("readback",(root/"readback.log").read_text(errors="ignore"))
        verified(root/"spft/readback.bin",saved_gpt())
    else:
        require(not (root/"spft/readback.bin").exists(), "Old readback present")
    # Bind this backup to the actual table and owner-approved device before rebooting.
    target_usb()
    require(int(dev.shell("cat /sys/block/mmcblk0/size"))*512==3791650816,"eMMC size changed")
    require(check_layout(dev.call("exec-out","dd if=/dev/block/mmcblk0 bs=4096 count=8 2>/dev/null"))==saved_gpt(),
            "Live GPT differs from backup")
    require((root/"backup/device.sha256").read_text()==hashlib.sha256(dev.serial.encode()).hexdigest(),
            "Backup belongs to a different device")
    if args.action=="upgrade":
        require((root/"readback.port").read_text()==usb,"Keep the same physical port")
    execute(args.action)
    if args.action=="readback":
        (root/"readback.port").write_text(usb)


if __name__=="__main__":
    main()
