"""Only the previously verified, unlocked Pro 8. No writes unless explicitly requested."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess as sp
from kit import IMAGES, check_images, material, require

from bind import matches
BOOT_B = "mico_x8f-f024f89-20260417184948-20261112061633"
PARTS = {"system":0xc0000000, "vendor":0x20000000, "dtbo":0x800000, "boot":0x1000000, "vbmeta":0xb40000}


COUNTS = dict(system=27, vendor=6, dtbo=1, boot=1, vbmeta=1)

def receipt(name, text, code):
    # This old bootloader lacks super. Ignore only the two known discovery lines.
    require(name in PARTS and code==0 and "Finished. Total time:" in text, "Incomplete Fastboot result")
    actions=[]
    for line in text.splitlines():
        if (line.startswith("Fetching super (offset=0, size=100000)") and
                line.endswith("FAILED (fetch:super:0x00000000:0x00100000 request failed: remote: 'unknown command')")):
            continue
        if line=="Failed to fetch first 1048576 bytes of super partition":
            continue
        require(not re.search(r"failed|error:|Erasing |Setting current slot",line,re.I), "Failed operation")
        if line.startswith(("Sending ","Writing ")):
            require("'"+name+"_a'" in line and "OKAY" in line, "Target mismatch or missing OKAY")
            actions.append(line)
    n=len(actions)//2
    require(n and len(actions)==2*n,"Missing receipts")
    for i in range(n):
        s,w=actions[2*i:2*i+2]
        require(s.startswith("Sending ") and w.startswith("Writing "), "Unpaired receipt")
        if n>1 or s.startswith("Sending sparse"):
            require(f"Sending sparse '{name}_a' {i+1}/{n} " in s,"Wrong sparse sequence")
    require(COUNTS[name]==n, "Unexpected segment count")
    return n


class Fastboot:
    def __init__(self, serial):
        require(matches("x8f", serial), "First bind your own Pro 8")
        self.cmd = [str(material("platform-tools/fastboot")), "-s", serial]
        devices=sp.check_output([self.cmd[0],"devices"],text=True,timeout=10).split()
        require(devices==[serial,"fastboot"],"Require one matching Fastboot target")

    def get(self, key):
        for attempt in range(2):
            p=sp.run([*self.cmd,"getvar",key],stdout=sp.PIPE,stderr=sp.STDOUT,text=True,timeout=8)
            if key=="product" and not attempt and "unknown command" in p.stdout:
                continue
            require(not p.returncode and "FAILED" not in p.stdout and "Finished." in p.stdout,key)
            vals=[s[len(key)+2:] for s in p.stdout.splitlines() if s.startswith(key+": ")]
            require(len(vals)==1,key)
            return vals[0]

    def guard(self):
        expected={"product":"mico_x8f","current-slot":"_b","version-bootloader":BOOT_B,
                  "slot-count":"2","unlocked":"yes","slot-unbootable:_b":"no",
                  "slot-successful:_b":"yes","battery-soc-ok":"yes","max-download-size":"0x8000000",
                  "partition-size:system_b":"c0000000"}
        for k,v in expected.items():
            require(self.get(k)==v,"Unexpected "+k)
        require(int(self.get("battery-voltage").removesuffix("mV"))>=3850,"Low battery")
        for name,size in PARTS.items():
            require(int(self.get("partition-size:"+name+"_a"),16)==size and IMAGES[name]["size"]<=size, name)
        print("Preflight OK, B active + successful, target A only.")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("images", type=Path)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--write-inactive-a",action="store_true")
    a=parser.parse_args()
    os.umask(0o077)
    dest=a.images.resolve()
    check_images(dest)
    fb=Fastboot(a.serial)
    fb.guard()
    if not a.write_inactive_a:
        return
    log=dest/"receipts"
    log.mkdir()
    for name in PARTS:
        fb.guard()
        target=name+"_a"
        image=dest/(name+".img")
        from kit import verified
        verified(image,IMAGES[name]["sha256"])
        print("Writing",target,flush=True)
        with (log/(name+".log")).open("x") as out:
            p=sp.run([*fb.cmd,"-S","64M","flash",target,image],stdout=out,stderr=sp.STDOUT)
        print(target, receipt(name,(log/(name+".log")).read_text(),p.returncode), "paired receipts", flush=True)
    fb.guard()
    print("All five A write receipts OK. Active slot unchanged. No readback performed.")


if __name__=="__main__":
    main()
