#!/usr/bin/env python3
"""Prepare the Android fonts from the original TTFs using fonttools 4.69.1."""

import argparse
import hashlib
from io import BytesIO
from pathlib import Path

from fontTools.ttLib import TTFont


FONTS = {
    "meslo_nerd": ("MesloLGS-NF-Regular", "d97946186e97f8d7c0139e8983abf40a1d2d086924f2c5dbf1c29bd8f2c6e57d"),
    "geist": ("Geist-Regular", "73894e0448cae90a92b6c2f8732b7bb9acb7b94c418bff559dad4a18e1de9659"),
    "geist_mono": ("GeistMono-Regular", "d00e590b8eb3a59acc329b2d044fd143ae935090b7da33199ebee27cc7de8196"),
}


def prepare(source, name):
    expected_name, digest = FONTS[name]
    if hashlib.sha256(source.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Expected the original {name} font. Check its source and version.")
    data = BytesIO()
    with TTFont(source, lazy=True, recalcBBoxes=False, recalcTimestamp=False) as font:
        if font["post"].formatType != 2:
            raise ValueError("Expected a font with glyph names")
        # Android draws the characters by glyph index. Format 3 retains the header
        # (including monospace and underline metrics) without a name per glyph.
        font["post"].formatType = 3.0
        font.save(data)
        packed = data.getvalue()
        with TTFont(data, lazy=True, checkChecksums=2) as result:
            if result["name"].getDebugName(6) != expected_name:
                raise ValueError(f"Expected {expected_name}")
            expected = {key: font.reader[key] for key in font.reader.keys()}
            actual = {key: result.reader[key] for key in result.reader.keys()}
            expected["post"] = b"\x00\x03\x00\x00" + expected["post"][4:32]
            # checkSumAdjustment changes when the table directory is rebuilt.
            expected["head"] = expected["head"][:8] + actual["head"][8:12] + expected["head"][12:]
            if actual != expected:
                raise ValueError("Unexpected change to the font tables")
    return packed


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("name", choices=FONTS)
    args = parser.parse_args()
    folder = "fonts" if args.name == "meslo_nerd" else "res/font"
    target = Path(__file__).resolve().parents[1] / "core/src/main" / folder / f"{args.name}.ttf"
    target.write_bytes(prepare(args.source, args.name))
