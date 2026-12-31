#!/usr/bin/env python3
"""Pack Android resources and fill native library alignment gaps before signing."""

import argparse
from copy import copy
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile

PAGE = 16 * 1024
TABLE = "resources.arsc"


def library(entry):
    return entry.filename.startswith("lib/") and entry.filename.endswith(".so")


def layout(entries):
    """The space between consecutive aligned libraries depends only on the first one's size."""
    if len({item.filename for item in entries}) != len(entries):
        raise ValueError("Duplicate APK entries")
    if any(item.compress_type != ZIP_STORED for item in entries if library(item)):
        raise ValueError("Expected uncompressed native libraries")
    # Leave the first library alone. Its position depends on the DEX and profile sizes.
    # Only move small, deflated notices from after the last library.
    end = max((i for i, item in enumerate(entries) if library(item)), default=-1)
    notices = sorted((item for item in entries[end + 1:] if item.filename.startswith("assets/")
                      and item.filename.endswith(".txt") and item.compress_type == ZIP_DEFLATED),
                     key=lambda item: -item.compress_size)
    moved = set()
    order = []
    for index, item in enumerate(entries):
        if index and library(item) and library(entries[index - 1]):
            # 30 bytes of local header, followed by the name. zipalign supplies the padding.
            room = -(entries[index - 1].file_size + 30 + len(item.filename.encode())) % PAGE
            for notice in notices:
                size = 30 + len(notice.filename.encode()) + notice.compress_size
                if notice.filename not in moved and size <= room:
                    order.append(notice)
                    moved.add(notice.filename)
                    room -= size
        if item.filename not in moved:
            order.append(item)
    return order


def sparse_table(aapt2, source, original, optimized):
    """Avoid allocating empty slots for every string in partially translated locales."""
    if TABLE not in original.namelist() or original.getinfo(TABLE).compress_type != ZIP_STORED:
        raise ValueError("Expected an uncompressed resource table")
    badging = subprocess.check_output([aapt2, "dump", "badging", source])
    minimum = re.search(rb"^(?:minSdkVersion|sdkVersion):'(\d+)'$", badging, re.MULTILINE)
    if not minimum or int(minimum[1]) < 26:
        raise ValueError("Sparse resource tables require Android 8 (API 26) or later")
    # Keep Gradle's value deduplication. Use only the table from AAPT2's output.
    subprocess.run([aapt2, "optimize", "--force-sparse-encoding", "--deduplicate-entry-values",
                    "-o", optimized, source], check=True)
    with ZipFile(optimized) as candidate:
        if candidate.getinfo(TABLE).file_size < original.getinfo(TABLE).file_size:
            return candidate.read(TABLE)
    return original.read(TABLE)


def prepare(aligner, source, destination):
    if destination.exists():
        raise FileExistsError(destination)
    with TemporaryDirectory(dir=destination.parent) as folder, ZipFile(source) as original:
        packed = Path(folder) / "packed.apk"
        aligned = Path(folder) / "aligned.apk"
        order = layout(original.infolist())
        aapt2 = aligner.with_name("aapt2")
        table = sparse_table(aapt2, source, original, Path(folder) / "sparse.apk")

        def payload(item):
            return table if item.filename == TABLE else original.read(item)

        with ZipFile(packed, "w") as archive:
            for item in order:
                # The Gradle signature and old local alignment padding are intentionally
                # left behind. writestr mutates its ZipInfo, so keep the original for comparison.
                archive.writestr(copy(item), payload(item))
        subprocess.run([aligner, "-P", "16", "-z", "4", packed, aligned], check=True)
        subprocess.run([aligner, "-P", "16", "-c", "4", aligned], check=True)
        with ZipFile(aligned) as result:
            if result.namelist() != [item.filename for item in order]:
                raise ValueError("APK entry list changed during alignment")
            for item in order:
                if result.getinfo(item.filename).compress_type != item.compress_type or result.read(item.filename) != payload(item):
                    raise ValueError(f"Changed APK entry: {item.filename}")
        resources = subprocess.check_output([aapt2, "dump", "resources", source])
        if not resources or subprocess.check_output([aapt2, "dump", "resources", aligned]) != resources:
            raise ValueError("APK resources changed during preparation")
        aligned.rename(destination)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("zipalign", type=Path)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    prepare(args.zipalign, args.source, args.destination)
