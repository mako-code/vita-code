#!/usr/bin/env python3
"""Test the release packaging with temporary keys, or check signed APKs by path."""

from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile

RELEASE = Path(__file__).resolve().parents[1] / "app/build/outputs/apk/release"
# Signed 0.23.1 bytes, before the 0.24 settings additions. See docs/RELEASING.md.
# Raise a baseline only after accounting for the new contents.
BASELINES = {
    "app-release.apk": 35_904_373,
    "app-arm64-v8a-release.apk": 31_324_454,
    "app-armeabi-v7a-release.apk": 30_578_996,
}


def part(name):
    if name.startswith("lib/") or name.endswith((".dex", ".arsc", "mermaid.min.js.lzma")):
        return name
    if name.endswith(".ttf"):
        return "Fonts"
    return {"res": "Other resources", "assets": "Other assets"}.get(name.split("/")[0], "Other files")


def check(path):
    name = path.name
    published = re.fullmatch(r"Vita-Code-\d+\.\d+\.\d+(-arm64|-armeabi-v7a)?\.apk", name)
    if published:
        split = {None: "", "-arm64": "-arm64-v8a", "-armeabi-v7a": "-armeabi-v7a"}[published[1]]
        name = f"app{split}-release.apk"
    if name not in BASELINES or not path.is_file():
        print(f"Missing APK or unknown baseline for {path}", file=sys.stderr)
        return False

    parts = Counter()
    with ZipFile(path) as apk:
        for entry in apk.infolist():
            parts[part(entry.filename)] += entry.compress_size
    size = path.stat().st_size
    parts["ZIP headers, alignment and signing"] = size - sum(parts.values())
    baseline = BASELINES[name]
    limit = baseline * 102 // 100
    print(f"{path.name}  {size:,} bytes  ({size - baseline:+,} vs baseline, limit {limit:,})")
    for name, count in parts.most_common():
        print(f"{count:>12,}  {name}")
    if size > limit:
        print(f"{path.name} grew by more than 2%", file=sys.stderr)
        return False
    return True


def build_tools():
    properties = Path(__file__).resolve().parents[1] / "local.properties"
    if properties.is_file():
        match = re.search(r"^\s*sdk\.dir\s*=\s*(.+)$", properties.read_text(), re.MULTILINE)
        if match:
            return Path(match[1].strip().replace(r"\ ", " ")) / "build-tools/36.0.0"
    if not os.environ.get("ANDROID_HOME"):
        sys.exit("Set ANDROID_HOME or sdk.dir in local.properties to test APK packaging")
    return Path(os.environ["ANDROID_HOME"]) / "build-tools/36.0.0"


def check_builds():
    """Include the signing lineage in the size budget without access to either release key."""
    tools = build_tools()
    signer = tools / "apksigner"
    aligner = tools / "zipalign"
    with TemporaryDirectory() as folder:
        work = Path(folder)
        lineage = work / "lineage"

        def test_key(name):
            key = work / name
            subprocess.run(["keytool", "-genkeypair", "-keystore", key, "-alias", "androiddebugkey",
                            "-keyalg", "RSA", "-keysize", "2048", "-validity", "10",
                            "-storepass", "android", "-keypass", "android", "-dname", f"CN=Packaging test {name}"],
                           check=True)
            return ["--ks", key, "--ks-key-alias", "androiddebugkey", "--ks-pass", "pass:android"]

        old, new = test_key("old"), test_key("new")
        subprocess.run([signer, "rotate", "--out", lineage, "--old-signer", *old, "--new-signer", *new], check=True)

        def package(name):
            aligned = work / ("aligned-" + name)
            signed = work / name
            subprocess.run([sys.executable, Path(__file__).with_name("prepare-apk.py"), aligner,
                            RELEASE / name, aligned], check=True)
            subprocess.run([signer, "sign", *old, "--next-signer", *new, "--lineage", lineage,
                            "--rotation-min-sdk-version", "28", "--out", signed, aligned], check=True)
            subprocess.run([aligner, "-P", "16", "-c", "4", signed], check=True)
            subprocess.run([signer, "verify", signed], check=True)
            return signed

        with ThreadPoolExecutor(max_workers=3) as workers:
            return [check(path) for path in workers.map(package, BASELINES)]


if __name__ == "__main__":
    results = [check(Path(arg)) for arg in sys.argv[1:]] if sys.argv[1:] else check_builds()
    sys.exit(0 if all(results) else 1)
