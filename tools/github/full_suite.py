"""Record the full app suite locally or in CI. Only tag a tree with complete evidence."""

import argparse
import json
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
REPORTS = ROOT / "app/build/test-results/testDebugUnitTest"
SHARDS = {f"{i}/12" for i in range(1, 13)}


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()


def revision():
    if git("status", "--porcelain"):
        raise ValueError("Commit the release changes first. Test records belong outside the checkout.")
    return git("rev-parse", "HEAD"), git("rev-parse", "HEAD^{tree}")


def results(reports):
    skipped = []
    count = 0
    for report in sorted(reports.glob("TEST-*.xml")):
        suite = ET.parse(report)
        cases = suite.findall("testcase")
        attributes = suite.getroot().attrib
        if (suite.find(".//failure") is not None or suite.find(".//error") is not None
                or int(attributes.get("failures", 0)) or int(attributes.get("errors", 0))
                or len(cases) != int(attributes["tests"])):
            raise ValueError(f"Failed or incomplete test report: {report.name}")
        count += len(cases)
        skipped.extend(case.attrib["classname"] + "#" + case.attrib["name"]
                       for case in cases if case.find("skipped") is not None)
    if count <= len(skipped) or count != int((reports / "verified-count").read_text()):
        raise ValueError("Empty or incomplete app test run")
    return count, skipped


def record(directory, part):
    commit, tree = revision()
    directory.mkdir(parents=True, exist_ok=True)
    file = directory / ("suite-" + part.replace("/", "-") + ".json")
    # A failed rerun must never leave the old receipt in its place.
    file.unlink(missing_ok=True)
    (REPORTS / "verified-count").unlink(missing_ok=True)
    job = "full" if part == "all" else "full-" + part
    subprocess.run(["tools/github/ci.sh", job], check=True, cwd=ROOT)
    # ci.gradle also checks that JUnit accounted for every compiled test in this partition.
    tests, skipped = results(REPORTS)
    if revision() != (commit, tree):
        raise ValueError("The checkout changed during the tests")
    data = dict(commit=commit, tree=tree, part=part, expected=tests, failed=0,
                passed=tests - len(skipped), skipped=skipped)
    file.write_text(json.dumps(data, indent=2) + "\n")
    print(f"{part}: {data['passed']} passed, {len(skipped)} skipped. Recorded in {file}")


def verify(directory, tree):
    seen = set()
    passed = skipped = 0
    for file in sorted(directory.rglob("suite-*.json")):
        data = json.loads(file.read_text())
        part = data["part"]
        if data["tree"] != tree:
            raise ValueError(f"{file.name} belongs to another source tree")
        if (part in seen or data.get("failed") != 0
                or type(data["passed"]) is not int or data["passed"] <= 0
                or not isinstance(data["skipped"], list)
                or not all(isinstance(name, str) and name for name in data["skipped"])
                or len(set(data["skipped"])) != len(data["skipped"])
                or data["passed"] + len(data["skipped"]) != data.get("expected")):
            raise ValueError(f"Invalid or duplicate test record: {file.name}")
        seen.add(part)
        passed += data["passed"]
        skipped += len(data["skipped"])
    if seen != {"all"} and seen != SHARDS:
        raise ValueError("Provide one full local run or all 12 CI shards for this tree")
    print(f"Full app suite for {tree}: {passed} passed, {skipped} skipped")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    run = commands.add_parser("run")
    run.add_argument("directory", type=Path)
    run.add_argument("--part", default="all", choices=["all", *sorted(SHARDS)])
    commands.add_parser("check").add_argument("directory", type=Path)
    tag = commands.add_parser("tag")
    tag.add_argument("directory", type=Path)
    tag.add_argument("version")
    tag.add_argument("commit")
    args = parser.parse_args()
    if args.command == "run":
        return record(args.directory, args.part)
    commit, tree = revision()
    verify(args.directory, tree)
    if args.command == "tag":
        if args.commit != commit or not re.fullmatch(r"\d+\.\d+\.\d+", args.version):
            raise ValueError("Expected the checked-out release commit and a version like 1.2.3")
        if f'versionName = "{args.version}"' not in (ROOT / "app/build.gradle.kts").read_text():
            raise ValueError("Version does not match the app")
        git("tag", "-s", "v" + args.version, "-m", "Vita Code " + args.version, commit)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError, ET.ParseError) as error:
        sys.exit(f"Release check failed: {error}")
