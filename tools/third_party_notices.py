#!/usr/bin/env python3
# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Checks the licences of the Rust crates in the Tor library and writes THIRD-PARTY-NOTICES.

usage: third_party_notices.py [--repo DIR] [--out FILE] [--check] [--metadata FILE ...]

The crates are those of tor-shim/Cargo.lock that reach the library through normal dependencies for each of the three
Android targets (cargo metadata, offline and locked; build-only and test-only crates are not shipped and are left out).
The run fails when a crate has a licence outside the allow-list below, when a crate is not from the crates.io registry,
or when a crate has no licence file and no standard text can stand in for it. The notices file is written to --out
(default THIRD-PARTY-NOTICES in the repository); with --check it is compared with that file and the run fails when they
differ. --metadata reads saved `cargo metadata` output instead of running cargo (tests).
"""
import argparse
import json
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CRATES_IO = "registry+https://github.com/rust-lang/crates.io-index"
TARGETS = ("aarch64-linux-android", "armv7-linux-androideabi", "x86_64-linux-android")

# Cheapest first: when a crate offers a choice, the cheapest allowed alternative is the one it is used under.
PREFERENCE = ["MIT", "Apache-2.0", "BSD-3-Clause", "BSD-2-Clause", "ISC", "Zlib", "Unicode-3.0", "0BSD", "CC0-1.0",
              "Unlicense", "MPL-2.0"]
ALLOWED = set(PREFERENCE) - {"MPL-2.0"}
# MPL-2.0 is file-level copyleft: allowed only for the crates named here, each looked at by a person.
ALLOWED_FOR = {"MPL-2.0": {"option-ext", "priority-queue"}}
TEMPLATES = {"Apache-2.0": "apache-2.0.txt", "MPL-2.0": "mpl-2.0.txt"}
LICENCE_FILE = re.compile(r"^(LICEN[SC]E|COPYING|UNLICENSE|NOTICE|COPYRIGHT)([-_.].*)?$", re.I)
INCLUDE = re.compile(r"^@include (\S+)$")


def fail(msg):
    print("REFUSED: " + msg, file=sys.stderr)
    sys.exit(1)


def tokens(expr):
    return re.findall(r"\(|\)|/|[A-Za-z0-9.+-]+", expr)


def parse(expr):
    """An SPDX expression as a tree: ("id", name), ("and", [..]) or ("or", [..]). "/" means OR (old crates)."""
    toks = tokens(expr)
    pos = 0

    def peek():
        return toks[pos] if pos < len(toks) else None

    def take():
        nonlocal pos
        pos += 1
        return toks[pos - 1]

    def atom():
        t = take() if peek() else fail(f"licence expression {expr!r} ends too early")
        if t == "(":
            node = or_expr()
            if peek() != ")":
                fail(f"licence expression {expr!r} has an unclosed bracket")
            take()
            return node
        if t in (")", "/", "AND", "OR", "WITH"):
            fail(f"licence expression {expr!r} is not understood")
        if peek() == "WITH":
            take()
            t = t + " WITH " + (take() if peek() else fail(f"licence expression {expr!r} ends after WITH"))
        return ("id", t)

    def and_expr():
        items = [atom()]
        while peek() == "AND":
            take()
            items.append(atom())
        return items[0] if len(items) == 1 else ("and", items)

    def or_expr():
        items = [and_expr()]
        while peek() in ("OR", "/"):
            take()
            items.append(and_expr())
        return items[0] if len(items) == 1 else ("or", items)

    node = or_expr()
    if pos != len(toks):
        fail(f"licence expression {expr!r} is not understood")
    return node


def cost(ids):
    return max(PREFERENCE.index(i) if i in PREFERENCE else len(PREFERENCE) for i in ids)


def choose(node, name):
    """The licences the crate is used under, or None when no alternative is on the allow-list."""
    kind = node[0]
    if kind == "id":
        i = node[1]
        return [i] if i in ALLOWED or name in ALLOWED_FOR.get(i, ()) else None
    parts = [choose(n, name) for n in node[1]]
    if kind == "and":
        return None if any(p is None for p in parts) else sorted(set(sum(parts, [])), key=lambda i: cost([i]))
    ok = [p for p in parts if p is not None]
    return min(ok, key=cost) if ok else None


def cargo_metadata(shim, triple):
    cmd = ["cargo", "metadata", "--offline", "--locked", "--format-version", "1", "--filter-platform", triple]
    try:
        r = subprocess.run(cmd, cwd=shim, capture_output=True, text=True,
                           env=dict(os.environ, RUSTUP_AUTO_INSTALL="0"))
    except FileNotFoundError:
        # Without this the gate dies on a Python traceback, which says nothing about what to do. The
        # Rust toolchain here is not installed system-wide: it is on the work drive and reached by
        # sourcing the environment file, so a shell that has not done that has no cargo at all.
        fail("cargo is not on PATH, so the crate licences cannot be read. Source the Android/Rust "
             "environment file for this machine and run it again.")
    if r.returncode != 0:
        fail(f"cargo metadata failed for {triple}: {r.stderr.strip()}")
    return json.loads(r.stdout)


def shipped(meta):
    """The packages reachable from the root through normal dependencies, as {id: package}, without the root."""
    pk = {p["id"]: p for p in meta["packages"]}
    nodes = {n["id"]: n for n in meta["resolve"]["nodes"]}
    root = meta["resolve"]["root"]
    seen, stack = set(), [root]
    while stack:
        i = stack.pop()
        if i in seen:
            continue
        seen.add(i)
        stack += [d["pkg"] for d in nodes[i]["deps"] if any(k["kind"] is None for k in d["dep_kinds"])]
    seen.discard(root)
    return {i: pk[i] for i in seen}


def read_text(path):
    with open(path, "rb") as f:
        raw = f.read()
    text = raw.decode("utf-8", "replace").replace("\r\n", "\n").replace("\r", "\n")
    return "\n".join(line.rstrip() for line in text.split("\n")).strip("\n")


def licence_files(pkg):
    base = os.path.dirname(pkg["manifest_path"])
    found = {n for n in os.listdir(base) if os.path.isfile(os.path.join(base, n)) and LICENCE_FILE.match(n)}
    lf = pkg.get("license_file")
    if lf and os.path.isfile(os.path.join(base, lf)):
        found.add(lf)
    return sorted(found), base


def authors_of(pkg):
    names = [re.sub(r"\s*<[^>]*>", "", a).strip() for a in pkg.get("authors") or []]
    return ", ".join(n for n in names if n)


def collect(metas, read_template):
    """Returns (rows, blocks): one row per crate, and the licence texts with the crates each one covers."""
    pkgs = {}
    for meta in metas:
        for p in shipped(meta).values():
            pkgs[(p["name"], p["version"])] = p
    if not pkgs:
        fail("no crates found: nothing would be checked")
    rows, blocks, problems = [], {}, []
    for (name, version), p in sorted(pkgs.items()):
        src = p.get("source") or ""
        if src != CRATES_IO:
            problems.append(f"{name} {version}: not from the crates.io registry ({src or 'local path'})")
            continue
        expr = p.get("license")
        if not expr:
            problems.append(f"{name} {version}: the manifest names no licence")
            continue
        used = choose(parse(expr), name)
        if used is None:
            problems.append(f"{name} {version}: licence {expr!r} is outside the allow-list")
            continue
        rows.append((name, version, expr, " AND ".join(used)))
        files, base = licence_files(p)
        if files:
            for f in files:
                blocks.setdefault(read_text(os.path.join(base, f)), []).append(f"{name} {version} ({f})")
            continue
        authors = authors_of(p)
        for i in used:
            if i in TEMPLATES:
                blocks.setdefault(read_template(TEMPLATES[i]), []).append(f"{name} {version} (standard text)")
            elif i == "MIT" and authors:
                text = f"Copyright (c) {authors}\n\n" + read_template("mit-terms.txt")
                blocks.setdefault(text, []).append(f"{name} {version} (standard text, holders as named in its manifest)")
            else:
                problems.append(f"{name} {version}: no licence file in the crate and no standard text for {i}")
    if problems:
        fail("\n".join(problems))
    return rows, blocks


def wrap(items, width=118, indent="  "):
    lines, cur = [], indent
    for it in items:
        piece = it + ";"
        if len(cur) + len(piece) + 1 > width and cur.strip():
            lines.append(cur.rstrip())
            cur = indent
        cur += piece + " "
    lines.append(cur.rstrip().rstrip(";"))
    return "\n".join(lines)


def render(repo, rows, blocks):
    tdir = os.path.join(repo, "tools", "notice-texts")

    def include(path):
        full = os.path.join(repo, path)
        if not os.path.isfile(full):
            fail(f"{path} is missing")
        return read_text(full)

    out = []
    for line in read_text(os.path.join(tdir, "components.txt")).split("\n"):
        m = INCLUDE.match(line)
        out.append(include(m.group(1)) if m else line)
    out.append("")
    out.append("2.1 The crates")
    out.append("--------------")
    out.append("")
    out.append("crate version | licence in its manifest | used under")
    out.append("")
    for name, version, expr, used in rows:
        out.append(f"{name} {version} | {expr} | {used}")
    out.append("")
    out.append("2.2 The licence texts")
    out.append("---------------------")
    ordered = sorted(blocks.items(), key=lambda kv: (sorted(kv[1])[0], kv[0]))
    for n, (text, who) in enumerate(ordered, 1):
        out.append("")
        out.append(f"Text {n}, for:")
        out.append(wrap(sorted(who)))
        out.append("")
        out.append(text)
    return "\n".join(out).rstrip("\n") + "\n"


def build(repo, metadata_files):
    if metadata_files:
        metas = [json.load(open(f)) for f in metadata_files]
    else:
        metas = [cargo_metadata(os.path.join(repo, "tor-shim"), t) for t in TARGETS]
    tdir = os.path.join(repo, "tools", "notice-texts")
    rows, blocks = collect(metas, lambda n: read_text(os.path.join(tdir, n)))
    return render(repo, rows, blocks)


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=ROOT)
    ap.add_argument("--out", default=None)
    ap.add_argument("--check", action="store_true")
    ap.add_argument("--metadata", action="append", default=[])
    a = ap.parse_args(argv)
    repo = os.path.abspath(a.repo)
    out = a.out or os.path.join(repo, "THIRD-PARTY-NOTICES")
    text = build(repo, a.metadata)
    if a.check:
        have = open(out, encoding="utf-8").read() if os.path.isfile(out) else None
        if have != text:
            fail(f"{os.path.relpath(out, repo)} is not what tools/third_party_notices.py writes: run it and commit the result")
        print(f"{os.path.relpath(out, repo)} is current")
    else:
        with open(out, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
        print(f"wrote {out}")


if __name__ == "__main__":
    main()
