"""Stage the official ARMv7 Sherpa runtime and the PA wake-word models."""

import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import tarfile
import zipfile


RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download/"
MODEL = "sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01-mobile"
DOWNLOADS = {
    "runtime.aar": (
        RELEASES + "v1.12.23/sherpa-onnx-static-link-onnxruntime-1.12.23.aar",
        "a051bbb75282302f9b2703001232a4a24a8badd5d42ce2e387fd5fcacb1f7960",
    ),
    "kws-mobile.tar.bz2": (
        RELEASES + "kws-models/" + MODEL + ".tar.bz2",
        "b812a043aef628a6915f89cb9a94e55f8e87e89ff904b516f822d7e0a3e6de2b",
    ),
    "silero_vad.onnx": (
        RELEASES + "asr-models/silero_vad.onnx",
        "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
    ),
    "kotlin-stdlib.jar": (
        "https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.9.24/kotlin-stdlib-1.9.24.jar",
        "858b902696da9cf585ab9d98ffc1c2712269828354dfe9107e3711b084a36468",
    ),
    "sherpa-source.tar.gz": (
        "https://codeload.github.com/k2-fsa/sherpa-onnx/tar.gz/refs/tags/v1.12.23",
        "f7c7b0cc8a547b6b5653a67d206ab5963ccd509790c85b8939267685e3855a8e",
    ),
}


def download(cache, name):
    url, expected = DOWNLOADS[name]
    path = cache / name
    if not path.is_file():
        pending = path.with_suffix(path.suffix + ".part")
        subprocess.run(["curl", "--fail", "--location", "--silent", "--show-error", "--retry", "2",
                        "--max-time", "120", "--output", str(pending), url], check=True)
        candidate = pending
    else:
        candidate = path
    with candidate.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    if digest != expected:
        raise ValueError(f"Unexpected SHA-256 for {candidate}")
    if candidate != path:
        candidate.replace(path)
    return path


def stage(cache, out):
    cache.mkdir(parents=True, exist_ok=True)
    pinned = {name: download(cache, name) for name in DOWNLOADS}
    models = out / "assets/wake"
    native = out / "lib/armeabi-v7a"
    models.mkdir(parents=True, exist_ok=True)
    native.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(pinned["runtime.aar"]) as archive:
        (out / "sherpa.jar").write_bytes(archive.read("classes.jar"))
        (native / "libsherpa-onnx-jni.so").write_bytes(archive.read("jni/armeabi-v7a/libsherpa-onnx-jni.so"))
    def extract(archive, member, path):
        with archive.extractfile(member) as source, path.open("wb") as output:
            shutil.copyfileobj(source, output)
    with tarfile.open(pinned["kws-mobile.tar.bz2"]) as archive:
        for source, name in (
            ("encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx", "encoder.onnx"),
            ("decoder-epoch-12-avg-2-chunk-16-left-64.onnx", "decoder.onnx"),
            ("joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx", "joiner.onnx"),
            ("tokens.txt", "tokens.txt"),
            ("README.md", "wenetspeech-model-notice.txt"),
        ):
            extract(archive, f"{MODEL}/{source}", models / name)
    with tarfile.open(pinned["sherpa-source.tar.gz"]) as archive:
        extract(archive, "sherpa-onnx-1.12.23/LICENSE", models / "apache-2.0.txt")
    shutil.copyfile(pinned["silero_vad.onnx"], models / "silero.onnx")
    shutil.copyfile(pinned["kotlin-stdlib.jar"], out / "kotlin-stdlib.jar")
    for name in ("keywords.txt", "whale.txt"):
        shutil.copyfile(Path(__file__).parent / "wake" / name, models / name)
    (models / "sources.txt").write_text(
        "Sherpa-ONNX and WenetSpeech KWS model: Apache-2.0\n"
        "Kotlin standard library: Apache-2.0\n"
        "ONNX Runtime: MIT, https://github.com/microsoft/onnxruntime/blob/main/LICENSE\n"
        "Silero VAD: MIT, https://github.com/snakers4/silero-vad/blob/master/LICENSE\n"
        + "\n".join(f"{url} sha256={digest}" for url, digest in DOWNLOADS.values()) + "\n"
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--downloads", required=True, type=Path)
    args = parser.parse_args()
    stage(args.downloads, args.output)
