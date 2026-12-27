"""Fail if Gradle succeeded but CodeQL missed Kotlin compilation in the app."""
import subprocess
import sys
import zipfile
from pathlib import Path

root = Path.cwd()
tracked = subprocess.check_output(
    ["git", "ls-files", "-z", "app/src/main", "core/src/main", "feature", "protocol/src/main"]
).decode().split("\0")
expected = {path for path in tracked if "/src/main/" in path and path.endswith(".kt")}
with zipfile.ZipFile(Path(sys.argv[1]) / "src.zip") as archive:
    prefix = root.as_posix().lstrip("/") + "/"
    scanned = {name.lstrip("/").removeprefix(prefix) for name in archive.namelist()}
missing = sorted(expected - scanned)
if not expected or missing:
    sys.exit(f"CodeQL missed {len(missing)} of {len(expected)} Kotlin sources. First missing files: {missing[:5]}")
print(f"CodeQL extracted all {len(expected)} production Kotlin sources.")
