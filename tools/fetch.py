"""Fetch public files only. No USB, user account or firmware operations."""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile
from kit import APKS, CURRENT, HASHES, HOME, MAT, REC, ROOT, require, verified, verify

RELEASE = f"https://github.com/DouDou-SSS/JingjingPA/releases/download/v{CURRENT}/"
PLATFORM = "https://dl.google.com/android/repository/platform-tools_r37.0.3-darwin.zip"
WHISPER = "https://huggingface.co/Systran/faster-whisper-small/resolve/536b0662742c02347bc0e980a01041f333bce120/"
PROMPTS = "990fe4f55b168385c669d68a03c3c2caaa871c7a03908c38207e20e8f1ae7bb6"
X8F = "https://cdn.cnbj1.fds.api.mi-img.com/xiaoqiang/rom/temp/X8F/payload_2.0.121_183c2.bin"
WINE = "https://github.com/Gcenx/macOS_Wine_builds/releases/download/11.0_1/wine-stable-11.0_1-macos-x64.tar.xz"
# Material paths documented by huacao59109/deploy-nabu-lx04. Never run downloaded scripts.
MIRROR = {"sp5.5-image.zip":"/lx04/rom/官改/sp5.5-image.zip",
          "lx04-flashtool.zip":"/tools/Lx04官方刷机工具.zip"}


def curl(url, path=None, data=None):
    require(url.startswith("https://") and "\n" not in url and "\r" not in url, "HTTPS required")
    cmd = ["curl","-q","--proto","=https","--proto-redir","=https","-fsSL","--connect-timeout","25",
           "--max-time","3600"]
    if data:
        cmd.extend(["-H","Content-Type: application/json","--data",json.dumps(data)])
    if path:
        cmd.extend(["-o",str(path)])
    ret = subprocess.run(cmd+["--",url],stdout=subprocess.PIPE)
    require(ret.returncode==0, "Download failed. Check connectivity or stage the verified file manually.")
    return ret.stdout


def source(key):
    name = Path(key).name
    if key.startswith("whisper/"):
        return WHISPER+name
    if name in MIRROR:
        response = json.loads(curl("https://xiaoai.qgmzmy.me/api/fs/get",data={"path":MIRROR[name]}))
        require(response.get("code")==200 and response.get("data"),"Community mirror unavailable")
        return response["data"]["raw_url"]
    if name.endswith(".whl"):
        data = json.loads(curl("https://pypi.org/pypi/pyserial/3.5/json"))
        return next(e["url"] for e in data["urls"] if e["filename"]==name)
    if name=="wine-stable.tar.xz":
        return WINE
    if name==Path(X8F).name:
        return X8F
    raise ValueError("Unknown source "+key)


def stage(path, digest, producer, executable=False):
    path.parent.mkdir(mode=0o700,parents=True,exist_ok=True)
    if not path.exists():
        print("Preparing",path.name,flush=True)
        with tempfile.TemporaryDirectory(dir=path.parent) as temp:
            pending = Path(temp)/path.name
            producer(pending)
            verified(pending,digest)
            os.link(pending,path)
    verified(path,digest)
    if executable and not os.access(path,os.X_OK):
        path.chmod(0o700)


def member(archive, name, path):
    with zipfile.ZipFile(archive) as z, z.open(name) as src, path.open("xb") as out:
        shutil.copyfileobj(src,out)


def setup():
    name = f"JingjingPA-{CURRENT}.apk"
    stage(HOME/"release"/name, APKS[CURRENT], lambda p:curl(RELEASE+name,p))
    name = f"JingjingPA-prompts-{CURRENT}.zip"
    prompts = HOME/"release"/name
    stage(prompts, PROMPTS, lambda p:curl(RELEASE+name,p))
    for cue,digest in json.loads((REC/"prompts.json").read_text()).items():
        stage(ROOT/"android/voice"/cue,digest,lambda p:member(prompts,cue,p))
    with tempfile.TemporaryDirectory(dir=HOME) as d:
        archive = Path(d)/"platform.zip"
        def extract(dest):
            if not archive.is_file():
                curl(PLATFORM,archive)
            member(archive,key,dest)
        for key,digest in HASHES.items():
            if key.startswith("platform-tools/"):
                stage(MAT/key,digest,extract,Path(key).name in ("adb","fastboot"))
    group("whisper")
    verify()


def group(profile):
    for key,digest in HASHES.items():
        if key.startswith(profile+"/"):
            public = REC/"x8f/public"/Path(key).name
            def obtain(dest):
                if profile=="x8f" and public.is_file():
                    shutil.copyfile(public,dest)
                else:
                    curl(source(key),dest)
            stage(MAT/key,digest,obtain)
    print("OK",profile)


if __name__=="__main__":
    os.umask(0o077)
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile",choices=("setup","lx04","x8f"))
    choice=parser.parse_args().profile
    if choice=="setup":
        setup()
    else:
        group(choice)
