#!/usr/bin/env python3
"""Writes Icons.kt and icon/Pieces.kt from drawings.py. With --check it only says whether they are up to date and hold the rules."""
import pathlib, sys
sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from drawings import *

ui = pathlib.Path(__file__).resolve().parents[2] / "core/src/main/kotlin/dev/mako/vita/code/ui"
HEAD = "// Written by tools/icons/write.py from tools/icons/drawings.py. Change the drawings there.\n"

def piece(name, key): return name + key[:1].upper() + key[1:]

icons = [HEAD + "package dev.mako.vita.code.ui\n\nimport dev.mako.vita.code.ui.icon.Pieces\n", "/** Every line icon of the app, on a grid of 24, drawn as strokes so that it stays crisp and takes any color. See docs/ICONS.md. */", "object Icons {"]
pieces = [HEAD + "package dev.mako.vita.code.ui.icon\n", "/** What moves by itself within an icon. Together the pieces of one are the icon. */", "internal object Pieces {"]
for i, (title, names) in enumerate(GROUPS):
    if i: icons.append("")
    icons.append(f"    // {title}")
    for name in names:
        if name in NOTES: icons.append(f"    /** {NOTES[name]} */")
        parts = ICONS[name]
        if list(parts) == [""]: icons.append(f'    const val {name} = "{words(parts[""])}"'); continue
        for key, shape in parts.items(): pieces.append(f'    const val {piece(name, key)} = "{words(shape)}"')
        icons.append(f"    const val {name} = " + " + ".join("Pieces." + piece(name, key) for key in parts))
icons += ["", "    /** They show a direction in a line of reading, so they turn round where people read from the right. */", "    internal val Turned: Set<String> = hashSetOf("]
row = "       "
for name in sorted(MIRRORED):
    if len(row) + len(name) > 150: icons.append(row); row = "       "
    row += f" {name},"
icons += [row, "    )", "}"]
pieces.append("}")

wrong = []
for name, parts in ICONS.items():
    x0, y0, x1, y1 = bounds(sum(parts.values(), []))
    if min(x0, y0) < 3.4 or max(x1, y1) > 21.25: wrong.append(f"{name} leaves its field: {x0:.1f} {y0:.1f} {x1:.1f} {y1:.1f}")
files = {ui / "Icons.kt": icons, ui / "icon/Pieces.kt": pieces}
for path, lines in files.items():
    text = "\n".join(lines) + "\n"
    if "--check" in sys.argv:
        if not path.exists() or path.read_text() != text: wrong.append(f"{path.name} is not what the drawings say, run tools/icons/write.py")
    else: path.parent.mkdir(exist_ok=True); path.write_text(text)
print("\n".join(wrong) or f"{len(ICONS)} icons, all within the rules")
sys.exit(1 if wrong else 0)
