"""Publish test counts and names of skipped tests without uploading test logs or fixture data."""

from collections import defaultdict
from html import escape
from pathlib import Path
import xml.etree.ElementTree as ET


def summary(root):
    modules = defaultdict(list)
    for pattern in ("*/build/test-results/*/TEST-*.xml", "feature/*/build/test-results/*/TEST-*.xml"):
        for path in sorted(root.glob(pattern)):
            module = path.parents[3].relative_to(root).as_posix()
            try:
                cases = ET.parse(path).findall("testcase")
            except ET.ParseError:
                yield f"Incomplete JUnit report in {module}"
                continue
            modules[module].extend(cases)
    if not modules:
        return
    yield "### JVM test results"
    yield ""
    yield "| Module | Passed | Failed | Skipped |"
    yield "|---|---:|---:|---:|"
    names = []
    for module, cases in sorted(modules.items()):
        skipped = [c for c in cases if c.find("skipped") is not None]
        failed = sum(c.find("failure") is not None or c.find("error") is not None for c in cases)
        yield f"| {module} | {len(cases) - len(skipped) - failed} | {failed} | {len(skipped)} |"
        for c in skipped:
            names.append(f"{module} · {c.get('classname', '').split('.')[-1]} · {c.get('name', '')}")
    if names:
        yield ""
        yield "<details><summary>Skipped tests</summary>"
        yield "<pre>" + "\n".join(escape(n) for n in sorted(names)) + "</pre>"
        yield "</details>"


if __name__ == "__main__":
    for line in summary(Path(__file__).resolve().parents[2]):
        print(line)
