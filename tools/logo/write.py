#!/usr/bin/env python3
"""Writes every drawing of the mark from gather.py. With --check it only says whether they are up to date and hold the rules."""
import pathlib, sys
sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from math import hypot
from gather import MARK, SMALL

root = pathlib.Path(__file__).resolve().parents[2]
HEAD = "<!-- Written by tools/logo/write.py. Change the drawing in tools/logo/gather.py. -->\n"

# On a launcher icon of 108 the mark is this wide. A circle of 33 round the middle is never cut off, and it stays well within.
WIDE, SAFE = 48., 33.
x0, y0, x1, y1 = MARK.box()
SCALE = round(WIDE / (x1 - x0), 3)
# Between the middle of the circle round it and the middle of its weight, since the eye takes something from both.
(cx, cy, _), (ix, iy) = MARK.circle(), MARK.ink()
LEFT, TOP = round(54 - SCALE * (cx + ix) / 2, 2), round(54 - SCALE * (cy + iy) / 2, 2)

# The first set of the wave, as light on dark and as ink on paper.
SHINES = "#0FA66E", "#4DFFB0", "#35E0C8"
def ink(color, most=.2):
    channels = [int(color[i:i + 2], 16) / 255 for i in (1, 3, 5)]
    linear = [c / 12.92 if c <= .04045 else ((c + .055) / 1.055) ** 2.4 for c in channels]
    share = min(1, most / (.2126 * linear[0] + .7152 * linear[1] + .0722 * linear[2]))
    return "#" + "".join(f"{round(255 * (12.92 * c if c <= .0031308 else 1.055 * c ** (1 / 2.4) - .055)):02X}" for c in (v * share for v in linear))
INKS = tuple(ink(c) for c in SHINES)

def num(v): return f"{v:.2f}".rstrip("0").rstrip(".")
def vector(size, path, fill):
    colored = isinstance(fill, tuple)
    text = HEAD + '<vector xmlns:android="http://schemas.android.com/apk/res/android"' + (' xmlns:aapt="http://schemas.android.com/aapt"' if colored else "")
    text += f' android:width="{size}dp" android:height="{size}dp" android:viewportWidth="{size}" android:viewportHeight="{size}">\n'
    if not colored: return text + f'    <path android:fillColor="{fill}" android:pathData="{path}" />\n</vector>\n'
    text += f'    <path android:pathData="{path}">\n        <aapt:attr name="android:fillColor">\n            <gradient android:type="linear" android:startX="{num(x0 * SCALE + LEFT)}" android:startY="0" android:endX="{num(x1 * SCALE + LEFT)}" android:endY="0">\n'
    for offset, color in zip(("0", "0.6", "1"), fill): text += f'                <item android:offset="{offset}" android:color="{color}" />\n'
    return text + "            </gradient>\n        </aapt:attr>\n    </path>\n</vector>\n"

COLUMNS = 72
def table():
    """The edges for the mesh of the wave, in thousandths."""
    columns = MARK.mesh(COLUMNS)
    rows = [" ".join(f"{round(v * 1000)}" for point in column for v in point) for column in columns]
    text = '// Written by tools/logo/write.py from tools/logo/gather.py. Change the drawing there.\npackage dev.mako.vita.code.ui.opening\n\nimport androidx.compose.ui.graphics.Color\n\n'
    text += "/** The mark of the app as the wave can draw it: the edges of its threads, in as many columns as a thread of the wave has. */\ninternal object MarkShape {\n"
    text += f"    const val Threads = {MARK.threads}\n\n    /** Where it lies on an icon of [Icon]: a point of the drawing times [Scale], and then moved. */\n    const val Icon = 108f\n    const val Scale = {SCALE}f\n    const val Left = {LEFT}f\n    const val Top = {TOP}f\n\n"
    text += f"    /** From where to where its colors go, and how far along the second one is. */\n    const val Begins = {x0:.3f}f\n    const val Ends = {x1:.3f}f\n    const val Second = 0.6f\n"
    def colors(name, them): return f"    val {name} = listOf(" + ", ".join(f"Color(0xFF{c[1:]})" for c in them) + ")\n"
    text += colors("Shines", SHINES) + colors("Inks", INKS)
    text += "\n    /** Column after column, each edge from the inside out, x and y in thousandths. */\n    const val Edges =\n"
    lines = [" ".join(rows[i:i + 2]) for i in range(0, len(rows), 2)]
    return text + " +\n".join(f'        "{line}{" " if i < len(lines) - 1 else ""}"' for i, line in enumerate(lines)) + "\n}\n"

small = SMALL.box()
fit = 21. / (small[2] - small[0])
outline = MARK.outline(SCALE, LEFT, TOP)
res = root / "app/src/main/res/drawable"
files = {
    res / "ic_mark.xml": vector(108, outline, SHINES),
    res / "ic_mark_ink.xml": vector(108, outline, INKS),
    res / "ic_mono.xml": vector(108, outline, "#FFFFFFFF"),
    res / "ic_notice.xml": vector(24, SMALL.outline(fit, 12 - fit * (small[0] + small[2]) / 2, 12 - fit * (small[1] + small[3]) / 2), "#FFFFFFFF"),
    root / "core/src/main/kotlin/dev/mako/vita/code/ui/opening/MarkShape.kt": table(),
}

wrong = []
all_ = MARK.columns(400)
reach = max(hypot(x * SCALE + LEFT - 54, y * SCALE + TOP - 54) for column in all_ for x, y in column)
if reach > SAFE: wrong.append(f"the mark reaches {reach:.1f} from the middle of the icon, and a mask may cut at {SAFE}")
if SMALL.gap * fit < 1.8: wrong.append(f"the gap of the small drawing is {SMALL.gap * fit:.2f} wide on 24, and closes")
for path, text in files.items():
    if "--check" in sys.argv:
        if not path.exists() or path.read_text() != text: wrong.append(f"{path.name} is not what the drawing says, run tools/logo/write.py")
    else: path.write_text(text)
print("\n".join(wrong) or f"the mark reaches {reach:.1f} of {SAFE}, thread {MARK.thick * SCALE:.2f} and gap {MARK.gap * SCALE:.2f} on 108; small: thread {SMALL.thick * fit:.2f}, gap {SMALL.gap * fit:.2f} on 24")
sys.exit(1 if wrong else 0)
