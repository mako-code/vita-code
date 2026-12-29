#!/usr/bin/env python3
"""Prepare MesloLGS NF Regular for Android. Only needed when updating the font.

Run with the original TTF from powerlevel10k-media and fonttools 4.69.1.
The 2.3.3 input has SHA-256 d97946186e97f8d7c0139e8983abf40a1d2d086924f2c5dbf1c29bd8f2c6e57d.
"""

import argparse
from io import BytesIO
from pathlib import Path

from fontTools.ttLib import TTFont


def prepare(source):
    data = BytesIO()
    with TTFont(source, lazy=True, recalcBBoxes=False, recalcTimestamp=False) as font:
        if font["post"].formatType != 2:
            raise ValueError("Expected the original MesloLGS NF Regular with glyph names")
        # Android draws the characters by glyph index. Format 3 retains the header
        # (including monospace and underline metrics) without a name per glyph.
        font["post"].formatType = 3.0
        font.save(data)
        packed = data.getvalue()
        with TTFont(data, lazy=True, checkChecksums=2) as result:
            if result["name"].getDebugName(6) != "MesloLGS-NF-Regular":
                raise ValueError("Expected MesloLGS NF Regular")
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
    target = Path(__file__).resolve().parents[1] / "core/src/main/res/font/meslo_nerd.ttf"
    target.write_bytes(prepare(parser.parse_args().source))
