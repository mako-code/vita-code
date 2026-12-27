#!/usr/bin/env python3
"""Asks a model for every chat in tools/gaps/chats.json, with the rules as they were and as they are.

usage: tools/gaps/ask.py <folder> [--times 3] [--only ID ...] -- <command ...>

<folder> is where GapSetTest wrote the prompts (VITA_GAPS=<folder>). <command> gets one prompt on its input and prints the
answer. Each answer is kept, so a run that was stopped goes on where it was. Afterwards run the test once more with the
same folder: it reads the answers and writes table.md. Every call costs whoever pays for the command.
"""
import argparse
import subprocess
import sys
from pathlib import Path

split = sys.argv.index("--") if "--" in sys.argv else len(sys.argv)
parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("folder", type=Path)
parser.add_argument("--times", type=int, default=1)
parser.add_argument("--only", nargs="*")
options = parser.parse_args(sys.argv[1:split])
command = sys.argv[split + 1:]
if not command:
    parser.error("no command after --")

prompts = sorted(options.folder.glob("*/*.prompt.txt"))
if not prompts:
    parser.error(f"no prompts in {options.folder}. Run GapSetTest with VITA_GAPS={options.folder} first")
failed = 0
for prompt in prompts:
    name = prompt.name.removesuffix(".prompt.txt")
    if options.only and name not in options.only:
        continue
    for turn in range(1, options.times + 1):
        answer = prompt.with_name(f"{name}.answer{turn}.txt")
        if answer.exists():
            continue
        done = subprocess.run(command, input=prompt.read_text(), capture_output=True, text=True)
        if done.returncode or not done.stdout.strip():
            failed += 1
            print(f"{prompt.parent.name} {name}: no answer. {done.stderr.strip()[:200]}", file=sys.stderr)
            continue
        answer.write_text(done.stdout)
        print(f"{prompt.parent.name} {name} {turn}")
sys.exit(1 if failed else 0)
