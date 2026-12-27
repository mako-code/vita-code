#!/usr/bin/env python3
"""Checks every translated strings file against the English one beside it.

usage: tools/check-translations.py [locale ...]     e.g. de b+zh+Hans
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PLURALS = {
    "de": {"one", "other"}, "sv": {"one", "other"},
    "es": {"one", "many", "other"}, "fr": {"one", "many", "other"}, "pt-rBR": {"one", "many", "other"},
    "pl": {"one", "few", "many", "other"}, "ru": {"one", "few", "many", "other"},
    "ja": {"other"}, "ko": {"other"}, "b+zh+Hans": {"other"},
}
PLACEHOLDER = re.compile(r"%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z%]")


def text(node):
    return "".join(node.itertext())


def marks(value):
    found = PLACEHOLDER.findall(value)
    return sorted(m for m in found if m != "%%")


def read(path):
    out = {}
    for node in ET.parse(path).getroot():
        if node.get("translatable") == "false" or node.tag not in ("string", "plurals", "string-array"):
            continue
        out[node.get("name")] = node
    return out


def check(locale):
    problems, total, missing = [], 0, 0
    for source in sorted(ROOT.glob("**/src/main/res/values/*.xml")):
        if "build" in source.parts:
            continue
        english = read(source)
        if not english:
            continue
        target = source.parent.parent / f"values-{locale}" / source.name
        where = target.relative_to(ROOT)
        total += len(english)
        if not target.exists():
            missing += len(english)
            problems.append(f"{where}: file missing ({len(english)} entries)")
            continue
        try:
            theirs = read(target)
        except ET.ParseError as error:
            problems.append(f"{where}: {error}")
            continue
        for name, node in english.items():
            other = theirs.get(name)
            if other is None:
                missing += 1
                problems.append(f"{where}: {name} missing")
            elif node.tag != other.tag:
                problems.append(f"{where}: {name} is <{other.tag}>, should be <{node.tag}>")
            elif node.tag == "string":
                if marks(text(node)) != marks(text(other)):
                    problems.append(f"{where}: {name} placeholders {marks(text(other))}, should be {marks(text(node))}")
                if not text(other).strip() and text(node).strip():
                    problems.append(f"{where}: {name} is empty")
            elif node.tag == "plurals":
                forms = {i.get("quantity"): text(i) for i in other}
                if set(forms) != PLURALS[locale]:
                    problems.append(f"{where}: {name} has {sorted(forms)}, needs {sorted(PLURALS[locale])}")
                wanted = marks(next(text(i) for i in node if i.get("quantity") == "other"))
                for form, value in forms.items():
                    got = marks(value)
                    if got != wanted and not (form == "one" and set(got) <= set(wanted)):
                        problems.append(f"{where}: {name}/{form} placeholders {got}, should be {wanted}")
            elif len(node) != len(other):
                problems.append(f"{where}: {name} has {len(other)} items, should have {len(node)}")
        problems += [f"{where}: {name} does not exist in English" for name in theirs.keys() - english.keys()]
    print(f"{locale}: {total - missing} of {total} entries, {len(problems)} problems")
    for line in problems[:40]:
        print("  " + line)
    return bool(problems)


if __name__ == "__main__":
    sys.exit(any([check(locale) for locale in (sys.argv[1:] or PLURALS)]))
