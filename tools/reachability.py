#!/usr/bin/env python3
# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Who calls this?

A file of this app that nothing reachable mentions is a file the app cannot run, however well it is
tested. The question comes from a larger wallet project, where one afternoon's pass asking it found seven
defects that no test could have caught: both watch-only spend screens existed, were tested, and
nothing called either, so a paired account could be watched and never spent from.

A green suite says each piece does what it says. It cannot say the pieces are joined.

WHAT IT MEASURES. A closure over FILES, not over single declarations. From the Android entry points,
follow every top-level name a reached file mentions to the file that declares it, until nothing is
new. A production file the closure never reaches is a finding.

Files, not declarations, on purpose. Kotlin has no standard parser here, so a declaration-level graph
would mean matching braces and expression bodies by hand, and getting that subtly wrong is how a gate
starts reporting things that are fine — which is how a gate gets switched off. A whole unreached file
is the finding worth having, and it is the shape every defect this question has found so far took.

Mentions, not calls: a Compose screen is named where it is composed and a handler is passed without
parentheses.

  tools/reachability.py            report, and exit 1 on drift
  tools/reachability.py --report   report and exit 0
  tools/reachability.py --json     the findings as JSON
"""
from __future__ import annotations

import argparse
import json
import pathlib
import re
import sys
from typing import Dict, List, Set

ROOT = pathlib.Path(__file__).resolve().parents[1]
REGISTER = ROOT / "docs" / "reachability-register.json"

#: Where the app starts. The manifest names MainActivity; the test below asserts the manifest still
#: agrees, so a renamed entry point cannot leave this gate rooted at a file that no longer runs.
ENTRY_FILES = ("MainActivity.kt",)

#: The production source roots. Tests are excluded: a test is a caller, so counting one would make
#: every tested thing reachable and the gate would answer nothing.
SOURCE_GLOBS = ("core/src/main/**/*.kt", "app/src/main/**/*.kt", "inkan/src/main/**/*.kt")

#: Kotlin's declaration modifiers, so a top-level declaration is found whatever it is spelled with.
#: Missing one is not a false alarm, it is a MISSED declaration whose file then looks unreached:
#: `abstract class Store<S>` and `sealed interface PaymentInput` were both missed by a first draft
#: that knew only `class` and `interface`, and all four files it then reported were fine.
_MODIFIERS = ("public|private|internal|protected|expect|actual|abstract|sealed|open|final|data|value|"
              "inline|noinline|crossinline|enum|annotation|companion|suspend|external|tailrec|"
              "operator|infix|lateinit|const|override")
#: The optional receiver of an extension, `Foo.` or `List<T>.`, so `fun Foo.bar()` is declared as `bar`
#: and not as `Foo`: recording the receiver let any file that mentioned Int keep an uncalled
#: `fun Int.toSats()` alive.
_RECEIVER = r"(?:[\w.<>?, ]*?\.)?"
_DECL = re.compile(
    r"^((?:(?:%s)\s+)*)(?:fun(?:\s*<[^>]*>)?|class|interface|object|val|var|typealias)\s+%s([A-Za-z_]\w*)"
    % (_MODIFIERS, _RECEIVER), re.M)
_PRIVATE = re.compile(r"\bprivate\b")
_IMPORT = re.compile(r"^[ \t]*(?:import|package)\b[^\n]*", re.M)
_ALIAS = re.compile(r"^[ \t]*import\s+[\w.]*?(\w+)\s+as\s+\w+", re.M)
_IDENT = re.compile(r"\b([A-Za-z_]\w*)\b")


def production_files() -> List[pathlib.Path]:
    out: List[pathlib.Path] = []
    for pattern in SOURCE_GLOBS:
        out.extend(p for p in ROOT.glob(pattern) if "build" not in p.relative_to(ROOT).parts)
    return sorted(set(out))


def _string_char(text: str, i: int, out: List[str], keep: bool) -> int:
    """Consume one unit of a string literal at i, return the next index. Outside keep mode only
    template expressions are emitted."""
    if keep:
        out.append(text[i])
        return i + 1
    if text[i] == "$":
        if text[i + 1:i + 2] == "{":
            depth, j = 1, i + 2
            while j < len(text) and depth:
                depth += (text[j] == "{") - (text[j] == "}")
                j += 1
            out.append(" " + strip_comments(text[i + 2:j - 1], False) + " ")
            return j
        m = _IDENT.match(text, i + 1)
        if m:
            out.append(" " + m.group(1) + " ")
            return m.end()
    return i + 1


def strip_comments(text: str, keep_strings: bool = True) -> str:
    """The code with its comments removed, for counting MENTIONS.

    A file must not be kept alive by prose. On 2026-12-14 this gate called wallet-core's SealV3
    reached, and the only thing outside the file that named it was a KDoc line in Inkan.kt: "The seal
    image itself is rendered by [SealV3]". The object had never been rendered by anything. A gate
    that a doc comment can satisfy is a gate that answers a different question from the one asked.

    A small state machine rather than a regular expression, because a `//` inside a string literal is
    not a comment and stripping from it would delete real code and invent findings. Strings, chars
    and both comment forms are tracked; Kotlin's nested block comments are counted.

    With keep_strings=False the text of string literals is dropped too, except what a template
    evaluates (`$name` and `${...}`): a log tag or message that happens to spell a type is prose, not
    a use of it.
    """
    out, i, n = [], 0, len(text)
    while i < n:
        c = text[i]
        two = text[i:i + 2]
        if two == "//":
            while i < n and text[i] != "\n":
                i += 1
        elif two == "/*":
            depth, i = 1, i + 2
            while i < n and depth:
                if text[i:i + 2] == "/*":
                    depth, i = depth + 1, i + 2
                elif text[i:i + 2] == "*/":
                    depth, i = depth - 1, i + 2
                else:
                    i += 1
        elif text[i:i + 3] == '"""':
            out.append('"""')
            i += 3
            while i < n and text[i:i + 3] != '"""':
                i = _string_char(text, i, out, keep_strings)
            i += 3
        elif c in '"\'':
            quote = c
            out.append(c)
            i += 1
            while i < n and text[i] != quote:
                if text[i] == "\\":
                    if keep_strings:
                        out.append(text[i])
                    i += 1
                if i < n:
                    i = _string_char(text, i, out, keep_strings)
            i += 1
        else:
            out.append(c)
            i += 1
    return "".join(out)


def _top_level(text: str) -> str:
    """The lines that start at column zero: where a top-level declaration lives. An annotation or a
    blank line between is harmless, since each line is matched on its own."""
    return "\n".join(line for line in text.splitlines() if line and not line[0].isspace())


def declarations(path: pathlib.Path) -> Set[str]:
    """Top-level names another file can name. A private one cannot be named from outside its file, so
    it never makes the file reachable."""
    text = path.read_text(encoding="utf-8", errors="replace")
    return {name for mods, name in _DECL.findall(_top_level(text)) if not _PRIVATE.search(mods)}


def mention_names(text: str) -> Set[str]:
    """The identifiers code USES: no comments, no string text, no import or package lines. An aliased
    import keeps the imported name, since the alias is what the file then uses."""
    aliased = set(_ALIAS.findall(text))
    body = _IMPORT.sub("", strip_comments(text, keep_strings=False))
    return set(_IDENT.findall(body)) | aliased


def unreached() -> List[str]:
    """Production files the closure from the entry points never reaches, repository-relative."""
    files = production_files()
    declares: Dict[pathlib.Path, Set[str]] = {}
    mentions: Dict[pathlib.Path, Set[str]] = {}
    owner: Dict[str, Set[pathlib.Path]] = {}
    for path in files:
        text = path.read_text(encoding="utf-8", errors="replace")
        declares[path] = declarations(path)
        # Comments are stripped for MENTIONS only: a file must not be kept alive by prose that
        # names it. See strip_comments for the case that found this.
        mentions[path] = mention_names(text)
        for name in declares[path]:
            owner.setdefault(name, set()).add(path)

    roots = [p for p in files if p.name in ENTRY_FILES]
    if not roots:
        raise SystemExit("who calls this? no entry file (%s) among %d production files; the gate "
                         "would check nothing" % (", ".join(ENTRY_FILES), len(files)))
    reached: Set[pathlib.Path] = set(roots)
    frontier = list(roots)
    while frontier:
        current = frontier.pop()
        for name in mentions[current]:
            for owning in owner.get(name, ()):
                if owning not in reached:
                    reached.add(owning)
                    frontier.append(owning)
    return sorted(p.relative_to(ROOT).as_posix() for p in set(files) - reached)


def register() -> Dict[str, str]:
    if not REGISTER.is_file():
        return {}
    return json.loads(REGISTER.read_text(encoding="utf-8"))["entries"]


def main() -> int:
    parser = argparse.ArgumentParser(description="Who calls this? Production files the app cannot reach.")
    parser.add_argument("--report", action="store_true", help="print findings, never fail")
    parser.add_argument("--json", action="store_true", help="print the findings as JSON")
    args = parser.parse_args()

    found = unreached()
    if args.json:
        print(json.dumps(found, indent=2))
        return 0

    held = register()
    unregistered = [f for f in found if f not in held]
    stale = sorted(set(held) - set(found))

    if unregistered:
        print("who calls this? %d production file(s) nothing reachable mentions:" % len(unregistered))
        for f in unregistered:
            print("  " + f)
        print("  Wire it up, delete it, or add it to docs/reachability-register.json with the reason it")
        print("  is deliberately not reached. A file the app cannot run is a file the suite calls green.")
    if stale:
        print("the register names %d file(s) that ARE reached now; take them out:" % len(stale))
        for f in stale:
            print("  %s  (registered because: %s)" % (f, held[f]))

    if args.report:
        if not unregistered and not stale:
            print("who calls this? every production file is reachable or registered (%d registered)"
                  % len(held))
        return 0
    return 1 if (unregistered or stale) else 0


if __name__ == "__main__":
    sys.exit(main())
