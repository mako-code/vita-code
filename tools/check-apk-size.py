#!/usr/bin/env python3
"""Check all signed release APKs, or pass paths to individual APKs."""

from collections import Counter
from pathlib import Path
import sys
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
    if name.startswith("lib/") or name.endswith((".dex", ".arsc", "mermaid.min.js")):
        return name
    if name.endswith(".ttf"):
        return "Fonts"
    return {"res": "Other resources", "assets": "Other assets"}.get(name.split("/")[0], "Other files")


def check(path):
    if path.name not in BASELINES or not path.is_file():
        print(f"Missing APK or unknown baseline for {path}", file=sys.stderr)
        return False

    parts = Counter()
    with ZipFile(path) as apk:
        for entry in apk.infolist():
            parts[part(entry.filename)] += entry.compress_size
    size = path.stat().st_size
    parts["ZIP headers, alignment and signing"] = size - sum(parts.values())
    baseline = BASELINES[path.name]
    limit = baseline * 102 // 100
    print(f"{path.name}  {size:,} bytes  ({size - baseline:+,} vs baseline, limit {limit:,})")
    for name, count in parts.most_common():
        print(f"{count:>12,}  {name}")
    if size > limit:
        print(f"{path.name} grew by more than 2%", file=sys.stderr)
        return False
    return True


if __name__ == "__main__":
    paths = list(map(Path, sys.argv[1:])) or [RELEASE / name for name in BASELINES]
    results = [check(path) for path in paths]
    sys.exit(0 if all(results) else 1)
