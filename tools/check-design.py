#!/usr/bin/env python3
"""Keeps screens on the shared visual language (docs/DESIGN.md).

Finds what a screen must not make by itself. A place may only stay if tools/design-allowed.json names its file and
rule and says why. An entry that allows more than there is fails too, so the list never hides a new place.
--write takes entries back to what is there. It never adds one and never allows more: a new place needs a person
who writes down its reason, or better, a shared part.
"""
import json, pathlib, re, sys

root = pathlib.Path(__file__).resolve().parent.parent
allowed_file = root / "tools/design-allowed.json"
rules = {
    "own color": re.compile(r"\bColor\(0x|\bColor\.(?:Black|White|Gray|Red|Blue|Green)\b|::Color\b"),
    "own corner": re.compile(r"RoundedCornerShape\("),
    "dialog or system menu": re.compile(r"\b(?:AlertDialog|BasicAlertDialog|DropdownMenu|Dialog|DatePickerDialog|TimePickerDialog)\("),
    "wheel": re.compile(r"\bWheel\("),
    "own timing": re.compile(r"\btween\("),
    "own text size": re.compile(r"\bfontSize = [\d.]+\.sp"),
}
shared = ("core/src/main/kotlin/dev/mako/vita/code/ui/",)
found = {}
for path in sorted(root.glob("**/src/main/**/*.kt")):
    name = path.relative_to(root).as_posix()
    if "/build/" in name or name.startswith(("protocol/", "benchmark/")) or name.startswith(shared):
        continue
    for number, line in enumerate(path.read_text().splitlines(), 1):
        code = line.split("//")[0]
        for rule, pattern in rules.items():
            for _ in pattern.findall(code):
                found.setdefault((name, rule), []).append(number)

entries = json.loads(allowed_file.read_text())
if "--write" in sys.argv:
    kept = []
    for entry in entries:
        there = len(found.get((entry["file"], entry["rule"]), []))
        if there and entry["why"].strip():
            kept.append({**entry, "count": min(entry["count"], there)})
    entries = sorted(kept, key=lambda entry: (entry["file"], entry["rule"]))
    allowed_file.write_text(json.dumps(entries, indent=2, ensure_ascii=False) + "\n")

allowed = {(entry["file"], entry["rule"]): entry for entry in entries}
unexplained = stale = 0
for (name, rule), lines in found.items():
    entry = allowed.get((name, rule))
    over = len(lines) - (entry["count"] if entry and entry["why"].strip() else 0)
    if over > 0:
        unexplained += over
        print(f"{rule}: {over} without a reason in {name}:{','.join(map(str, lines))}")
for (name, rule), entry in allowed.items():
    spare = entry["count"] - len(found.get((name, rule), []))
    if spare > 0:
        stale += spare
        print(f"{rule}: {spare} allowed that are gone from {name}, run --write")
print(f"{unexplained} unexplained, {sum(len(lines) for lines in found.values()) - unexplained} with a reason")
sys.exit(1 if unexplained or stale else 0)
