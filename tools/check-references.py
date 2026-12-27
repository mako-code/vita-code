#!/usr/bin/env python3
"""Finds references to functions declared inside a composable, such as onClick = ::send.

Two references to one local function are equal whatever each has captured. So rememberUpdatedState,
and anything else that keeps a value until an unequal one comes, goes on calling the first one with
what it captured. A lambda, onClick = { send() }, does not have this trouble. LocalReferenceTest in
:feature:composer shows both.

Finds also members of a class that are called like a function of the coroutines, such as delay. Inside the class
every delay(…) means that member. One of them sent a ping, and a phone at rest sent three hundred a second.

usage: tools/check-references.py [folder ...]     without one, every module
"""
import re
import sys
from bisect import bisect_right
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# These call the function before they return, so nothing keeps it.
AT_ONCE = set("""
all also any apply associate associateBy associateWith binarySearchBy count distinctBy dropLastWhile dropWhile filter
filterIndexed filterKeys filterNot filterTo filterValues find findLast first firstNotNullOf firstNotNullOfOrNull
firstOrNull flatMap flatMapTo fold forEach forEachIndexed getOrElse getOrPut groupBy indexOfFirst indexOfLast
joinToString last lastOrNull let map mapIndexed mapKeys mapNotNull mapNotNullTo mapTo mapValues maxBy maxByOrNull maxOf
maxOfOrNull minBy minByOrNull minOf minOfOrNull none onEach partition reduce removeAll repeat replace require run
runCatching single singleOrNull sortedBy sortedByDescending sumOf takeIf takeUnless takeWhile with
""".split())
DECLARED = re.compile(r"\bfun\s+(?:<[^<>]*(?:<[^<>]*>[^<>]*)*>\s*)?(?:[\w.<>?, ]+\.)?(\w+)\s*\(")
REFERENCE = re.compile(r"(?<![\w)\]>?}])::(\w+)")
HIDES = re.compile(r"\bfun\s+(delay|yield|withTimeout|withTimeoutOrNull|withContext|coroutineScope|awaitCancellation|withFrameNanos|withFrameMillis)\s*\(")
OPENS = re.compile(r"(?<!::)\b(class|interface|object|fun|val|var|init|get|set|if|else|for|while|when|try|catch|finally|do)\b|->|=")


def code_only(source):
    """The same text with comments and strings blanked, apart from the code inside templates."""
    out = list(source)
    size = len(source)

    def blank(start, end):
        for index in range(start, min(end, size)):
            if out[index] != "\n":
                out[index] = " "

    def string(at):
        triple = source.startswith('"""', at)
        start = at
        at += 3 if triple else 1
        while at < size:
            if triple and source.startswith('"""', at):
                at += 3
                while at < size and source[at] == '"':
                    at += 1
                break
            if not triple and source[at] in '"\n':
                at += 1
                break
            if not triple and source[at] == "\\":
                at += 2
            elif source.startswith("${", at):
                blank(start, at + 1)
                at = code(at + 2, True)
                start = at
            else:
                at += 1
        blank(start, at)
        return at

    def code(at, template):
        depth = 0
        while at < size:
            char = source[at]
            if source.startswith("//", at):
                end = source.find("\n", at)
                end = size if end < 0 else end
                blank(at, end)
                at = end
            elif source.startswith("/*", at):
                level, end = 1, at + 2
                while end < size and level:
                    if source.startswith("/*", end):
                        level, end = level + 1, end + 2
                    elif source.startswith("*/", end):
                        level, end = level - 1, end + 2
                    else:
                        end += 1
                blank(at, end)
                at = end
            elif char == '"':
                at = string(at)
            elif char == "'":
                end = at + 2 if source[at + 1:at + 2] != "\\" else at + 3
                while end < size and source[end] not in "'\n":
                    end += 1
                blank(at, end + 1)
                at = end + 1
            else:
                if char == "{":
                    depth += 1
                elif char == "}":
                    if template and depth == 0:
                        return at + 1
                    depth -= 1
                at += 1
        return at

    code(0, False)
    return "".join(out)


class Source:
    def __init__(self, text):
        self.text = code_only(text)
        self.lines = [0] + [match.end() for match in re.finditer("\n", self.text)]
        self.pair = {}
        self.around = {}
        stack = []
        for at, char in enumerate(self.text):
            if char in "({[":
                self.around[at] = stack[-1] if stack else None
                stack.append(at)
            elif char in ")}]" and stack:
                start = stack.pop()
                self.pair[start], self.pair[at] = at, start
        self.starts = sorted(self.around)

    def line(self, at):
        return bisect_right(self.lines, at)

    def enclosing(self, at):
        """The brackets around a place, from the inside out."""
        index = bisect_right(self.starts, at - 1) - 1
        found = self.starts[index] if index >= 0 else None
        while found is not None and self.pair.get(found, len(self.text)) < at:
            found = self.around[found]
        while found is not None:
            yield found
            found = self.around[found]

    def header(self, brace):
        """What stands before a brace, up to the statement before it, without what is in brackets."""
        parts, at = [], brace - 1
        while at >= 0 and self.text[at] not in "({[};":
            if self.text[at] in ")]":
                at = self.pair.get(at, 0) - 1
                parts.append("()")
            else:
                parts.append(self.text[at])
                at -= 1
        return "".join(part[::-1] if len(part) == 1 else part for part in reversed(parts))

    def in_class(self, brace):
        last = None
        for last in OPENS.finditer(self.header(brace)):
            pass
        return last is not None and last.group(1) in ("class", "interface", "object")

    def composable(self, brace):
        """Whether what this brace opens is a composable function or a screen's content."""
        head = self.header(brace)
        if re.search(r"\bsetContent\s*(?:\(\))?\s*$", head):
            return True
        last = head.rfind("fun ")
        return last >= 0 and "@Composable" in head[:last].rsplit("fun ", 1)[-1]

    def local_functions(self):
        for match in DECLARED.finditer(self.text):
            around = list(self.enclosing(match.start()))
            blocks = [at for at in around if self.text[at] == "{"]
            if not blocks or around[0] != blocks[0] or self.in_class(blocks[0]):
                continue
            if any(self.composable(block) for block in blocks):
                yield match.group(1), match.start(), blocks[0], self.pair.get(blocks[0], len(self.text)), match.end() - 1

    def callee(self, at):
        """Who gets the reference, or None when it is kept, returned or given a name."""
        for bracket in self.enclosing(at):
            if self.text[bracket] != "(":
                return None
            name = re.search(r"(\w+)\s*(?:<[^()]*>)?\s*$", self.text[:bracket][-200:])
            if name and name.group(1) not in ("if", "when", "while", "else", "return"):
                return name.group(1)
        return None


def findings(path):
    source = Source(path.read_text())
    functions = list(source.local_functions())
    for match in REFERENCE.finditer(source.text):
        at = match.start()
        seen = [one for one in functions if one[0] == match.group(1) and one[1] < at and one[2] < at < one[3]]
        if seen and source.callee(at) not in AT_ONCE:
            yield source, at, max(seen, key=lambda one: one[2])


def hiding(path):
    source = Source(path.read_text())
    for match in HIDES.finditer(source.text):
        block = next((at for at in source.enclosing(match.start()) if source.text[at] == "{"), None)
        if block is not None and source.in_class(block):
            yield source, match.start(), match.group(1)


def main():
    folders = [Path(name).resolve() for name in sys.argv[1:]] or [ROOT]
    files = sorted(path for folder in folders for path in folder.glob("**/src/main/**/*.kt") if "build" not in path.relative_to(ROOT).parts)
    total = 0
    for path in files:
        for source, at, function in findings(path):
            total += 1
            print(f"{path.relative_to(ROOT)}:{source.line(at)}: ::{function[0]} is a function inside a composable (line {source.line(function[1])}). Write {{ {function[0]}(…) }}.")
        for source, at, name in hiding(path):
            total += 1
            print(f"{path.relative_to(ROOT)}:{source.line(at)}: inside this class every {name}(…) means this one and not the coroutines' own. Name it otherwise.")
    print(f"{len(files)} files, {total} references that can go stale or names that hide others")
    return 1 if total else 0


if __name__ == "__main__":
    sys.exit(main())
