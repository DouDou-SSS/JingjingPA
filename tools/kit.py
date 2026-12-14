"""Offline operations. No subcommand opens a device, starts ADB or flashes hardware."""
import argparse
import bz2
import hashlib
import json
import lzma
import os
from pathlib import Path
import shutil
import struct
import subprocess as sp
import sys
import tempfile
from xml.etree import ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
REC = ROOT / "recovery"
HOME = Path(os.environ.get("PA_RECOVERY", Path.home() / "Library/Application Support/JingjingPA Recovery")).resolve()
MAT = HOME / "materials"
HASHES = json.loads((REC / "materials.json").read_text())
IMAGES = json.loads((REC / "x8f/images.json").read_text())
CURRENT = "0.23.0"
APKS = {CURRENT: "b9afe9a8e835db0d575f08ebef2c053e9d76cc4a861a0daca224dbee0cdcda89"}
CERT = "808618045e1591285d062170faa67e09dd073cbcbff708632a1fd2fb2e8dbb3d"
LX_EXTRA = {"DA_Mi_Hikaru-resign.bin": "1832cb312efdde35634ccf0a100131ac4c182ef9bd22e51c35a0685f9ab3e880",
            "auth_sv5.auth": "84a89c4e7acd004afef3cd9c775980164ecd735c8aaa8566c58cb574eeee9b3e"}


def require(value, msg):
    if not value:
        raise RuntimeError(msg)


def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def verified(p, digest):
    require(p.is_file() and not p.is_symlink() and sha(p) == digest, f"Missing or changed: {p}")
    return p


def material(name):
    return verified(MAT / name, HASHES[name])


def apk(version=CURRENT):
    return verified(HOME / "release" / f"JingjingPA-{version}.apk", APKS[version])


def whisper():
    for name in HASHES:
        if name.startswith("whisper/"):
            material(name)
    return MAT/"whisper"


def verify(all_files=False):
    with zipfile.ZipFile(apk()) as z:
        require(not z.testzip(), "APK integrity")
        for name in ("keywords.txt", "whale.txt"):
            require(z.read("assets/wake/"+name) == (ROOT/"android/wake"/name).read_bytes(),
                    "published wake words differ")
    for name, digest in json.loads((REC/"prompts.json").read_text()).items():
        verified(ROOT/"android/voice"/name,digest)
    print("OK APK and three prompts", CURRENT)
    names = [name for name in HASHES if all_files or name.startswith(("whisper/","platform-tools/"))]
    for name in names:
        material(name)
    print("OK", len(names), "external files", MAT)


def workspace(name):
    work = Path(os.environ.get('PA_WORK', HOME / 'work')).resolve()
    work.mkdir(mode=0o700, parents=True, exist_ok=True)
    dest = Path(tempfile.mkdtemp(prefix=name+"-", dir=work))
    print("WORK", dest, flush=True)
    return dest


def build():
    dest = workspace("android")
    env = dict(os.environ, PA_WAKE_DEPS=str(dest/"deps"))
    for var in ("JAVA_HOME","PA_ANDROID_JAR","PA_BUILD_TOOLS","PA_SIGNING_KEY","PA_SIGNING_PASS_FILE"):
        require(env.get(var) and Path(env[var]).is_absolute() and Path(env[var]).exists(),
                f"Please set {var}, see docs/开发.md")
    tools = Path(env["PA_BUILD_TOOLS"])
    sp.run([sys.executable, "-B", ROOT/"android/prepare-wake.py", dest/"deps",
            "--downloads", MAT/"build/cache"], env=env, check=True)
    sp.run(["/bin/sh", ROOT/"android/build.sh", dest/"apk"], env=env, check=True)
    # Also rebuild the clock preview from the production digit mesh.
    java = Path(env["JAVA_HOME"])/"bin"
    classes = dest/"testclasses"
    classes.mkdir()
    # Use the exact classes passed to d8, including the generated clock defaults.
    cp = os.pathsep.join([str(classes), str(dest/"apk/classes"), env["PA_ANDROID_JAR"]])
    sp.run([java/"javac","--release","8","-cp",cp,"-d",classes,ROOT/"android/mascot/DialLayoutTest.java",
            ROOT/"android/mascot/ParticleDialTest.java",ROOT/"android/clock-editor/ExportPreview.java"],check=True)
    defaults = json.loads((REC/"x8f/clock-layout.json").read_text())
    sp.run([java/"java","-cp",cp,"local.pa.lx04.DialLayoutTest",
            *(f"{k}={v}" for k,v in defaults.items())],check=True)
    sp.run([java/"java","-cp",cp,"local.pa.lx04.ParticleDialTest"],check=True)
    sp.run([java/"java","-cp",cp,"local.pa.lx04.ExportPreview",dest/"mesh.bin"],check=True)
    require(sha(dest/"mesh.bin")==sha(ROOT/"android/clock-editor/mesh.bin"),"Clock mesh drift")
    print("OK clock mesh")
    new = dest/"apk/JingjingPA.apk"
    print("Local build", new, sha(new))
    if not (HOME/"release"/f"JingjingPA-{CURRENT}.apk").is_file():
        return
    result = sp.check_output([tools/"apksigner", "verify", "--print-certs", apk()], env=env, text=True)
    require(f"certificate SHA-256 digest: {CERT}" in result, "Release signing identity mismatch")
    with zipfile.ZipFile(new) as a, zipfile.ZipFile(apk()) as b:
        entries = lambda z: sorted(p for p in z.namelist() if not p.startswith("META-INF/"))
        require(entries(a) == entries(b), "APK content list differs")
        diff = [p for p in entries(b) if a.read(p) != b.read(p)]
        if diff:
            print("Local build differs from release",diff)
            return
        print("OK signed rebuild, identical payload entries", len(entries(b)), new)


def lx04():
    import re
    dest = workspace("lx04")
    s = dest/"spft"
    s.mkdir()
    for f in ("lx04-flashtool.zip", "sp5.5-image.zip"):
        with zipfile.ZipFile(material("lx04/"+f)) as z:
            for item in z.infolist():
                p = Path(item.filename)
                require(p.parts[0] in ("FlashTool", "sp5.5") and ".." not in p.parts, "Invalid archive")
                if not item.is_dir():
                    z.extract(item, s)
                    if p.name in LX_EXTRA:
                        shutil.copyfile(verified(s/p, LX_EXTRA[p.name]), s/p.name)
    for name, digest in LX_EXTRA.items():
        verified(s/name, digest)
    scatter = (s/"sp5.5/Scatter_Mi_Hikaru-resign.txt").read_text()
    names = re.findall(r"file_name:\s*(\S+)\s+is_download:\s*true", scatter)
    require(set(names) == {"preloader_mi_lx04.bin", "lk.img", "boot.img", "odmdtbo.img", "tee.img",
                           "system.img", "system_other.img", "vendor.img", "userdata.img"} and len(names)==9,
            "Unexpected LX04 download list")
    require(all((s/"sp5.5"/n).is_file() for n in names), "Incomplete SP5.5 files")
    for xml, op in (("readback.xml", "readback"), ("upgrade.xml", "firmware-upgrade")):
        p = REC/"lx04"/xml
        commands = ET.parse(p).find("commands")
        require(len(commands)==1 and commands[0].tag==op, "Wrong operation")
        sp.run(["xmllint", "--noout", "--schema", s/"FlashTool/console_mode.xsd", p], check=True)
        shutil.copyfile(p, s/xml)
    sp.run(["tar","-xf", material("lx04/wine-stable.tar.xz"), "-C", dest], check=True)
    require((dest/"Wine Stable.app/Contents/Resources/wine/bin/wine").is_file(), "Wine layout")
    material("lx04/pyserial-3.5-py2.py3-none-any.whl")
    print("OK LX04 9 images, signed DA and matching auth, SPFT XML, Wine. Device untouched.")


def varint(buf, i):
    value = 0
    for shift in range(0,64,7):
        b = buf[i]
        i += 1
        value |= (b & 127) << shift
        if b < 128:
            return value, i
    raise ValueError("Bad varint")


def fields(buf):
    i = 0
    while i < len(buf):
        tag, i = varint(buf, i)
        wire = tag & 7
        if wire == 0:
            v, i = varint(buf, i)
        elif wire == 2:
            size, i = varint(buf, i)
            v = buf[i:i+size]
            i += size
        else:
            raise ValueError("Unexpected wire type")
        require(i <= len(buf), "Truncated protobuf")
        yield tag >> 3, v


def check_images(dest):
    for name, spec in IMAGES.items():
        p = verified(dest/(name+".img"), spec["sha256"])
        require(p.stat().st_size == spec["size"], name+" size")
    sp.run([sys.executable, "-B", material("x8f/avbtool.py"), "verify_image", "--image", dest/"vbmeta.img",
            "--expected_chain_partition", "system:2:"+str(material("x8f/reference-system.avbpubkey")),
            "--follow_chain_partitions"], check=True)


def x8f():
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import padding, utils
    dest = workspace("x8f")
    key = serialization.load_der_public_key(material("x8f/ota-public.der").read_bytes())

    def verify_signed(digest, sig):
        value = dict(fields(dict(fields(sig))[1]))[2]
        key.verify(value, digest, padding.PKCS1v15(), utils.Prehashed(hashes.SHA256()))

    with material("x8f/payload_2.0.121_183c2.bin").open("rb") as f:
        header = f.read(24)
        magic, ver, size, sig = struct.unpack(">4sQQI", header)
        require(magic==b"CrAU" and ver==2 and size==101617, "Wrong X8F package")
        meta = header + f.read(size)
        digest = hashlib.sha256(meta)
        verify_signed(digest.digest(), f.read(sig))
        start = f.tell()
        parts = list(fields(meta[24:]))
        desc = dict(parts)
        remaining = desc[4]
        while remaining:
            data = f.read(min(remaining, 1<<20))
            require(data, "Truncated OTA")
            digest.update(data)
            remaining -= len(data)
        verify_signed(digest.digest(), f.read(desc[5]))
        require(not f.read(1), "OTA trailing data")
        print("OK X8F metadata + payload signatures", flush=True)
        for tag, value in parts:
            if tag != 13:
                continue
            part = dict(fields(value))
            name = part[1].decode()
            if name not in IMAGES:
                continue
            info = dict(fields(part[7]))
            require(6 not in part and IMAGES[name] == {"size": info[1], "sha256": info[2].hex()}, "Image info")
            with (dest/(name+".img")).open("xb") as out:
                for k, item in fields(value):
                    if k != 8:
                        continue
                    op = dict(fields(item))
                    f.seek(start+op.get(2,0))
                    data = f.read(op[3])
                    require(hashlib.sha256(data).digest()==op[8], "Invalid operation digest")
                    extent = dict(fields(op[6]))
                    data = {0:lambda b:b, 1:bz2.decompress, 8:lzma.decompress}[op[1]](data)
                    require(out.tell()==extent.get(1,0)*4096 and len(data)==extent[2]*4096, "Invalid extent")
                    out.write(data)
            print("extracted",name,flush=True)
    check_images(dest)
    print("OK X8F 5 images verified. Device untouched.")


if __name__ == "__main__":
    os.umask(0o077)
    commands = {"verify":verify, "verify-all":lambda:verify(True), "build":build, "lx04":lx04, "x8f":x8f}
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=commands)
    commands[parser.parse_args().action]()
