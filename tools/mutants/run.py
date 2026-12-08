#!/usr/bin/env python3
# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Hand-written mutation runner for :core (stdlib only). See README.md in this folder.

One mutant at a time is applied to a COPY of the tree, never to the repository. The copy is compiled
and the selected tests are run in one Gradle call; the copy is discarded at the end.
"""
import argparse
import csv
import hashlib
import os
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
TABLE = os.path.join(HERE, "mutants.tsv")
TMP = os.environ.get("SIMPLYSATS_MUT_TMP") or os.path.join(tempfile.gettempdir(), "simplysats-mutants")
ENV_SH = os.environ.get("SIMPLYSATS_MUT_ENV", "")
ADMIT = os.environ.get("SIMPLYSATS_MUT_ADMIT", "")
TIMEOUT = shutil.which("timeout") or ""
SKIP_DIRS = {".git", ".gradle", "build", ".idea", "captures", "releases"}
COLUMNS = ["id", "area", "file", "find", "replace", "selectors", "why", "equivalent"]


class Stale(Exception):
    """The text a mutant looks for does not occur exactly once in its file."""


@dataclass
class Mutant:
    id: str
    area: str
    file: str
    find: str
    replace: str
    selectors: list
    why: str
    equivalent: str


def unescape(s):
    out, i = [], 0
    while i < len(s):
        if s[i] == "\\" and i + 1 < len(s) and s[i + 1] in "nt\\":
            out.append({"n": "\n", "t": "\t", "\\": "\\"}[s[i + 1]])
            i += 2
        else:
            out.append(s[i])
            i += 1
    return "".join(out)


def load(path=TABLE):
    rows = []
    with open(path, newline="", encoding="utf-8") as fh:
        for n, line in enumerate(fh, 1):
            line = line.rstrip("\n")
            if not line or line.startswith("#"):
                continue
            cells = line.split("\t")
            cells += [""] * (len(COLUMNS) - len(cells))
            if len(cells) != len(COLUMNS):
                raise SystemExit(f"{path}:{n}: expected {len(COLUMNS)} columns")
            d = dict(zip(COLUMNS, cells))
            rows.append(Mutant(d["id"], d["area"], d["file"], unescape(d["find"]), unescape(d["replace"]),
                               [s for s in d["selectors"].split(",") if s], d["why"], d["equivalent"]))
    ids = [m.id for m in rows]
    if len(ids) != len(set(ids)):
        raise SystemExit("duplicate mutant id")
    return rows


def mutate(text, find, replace):
    """The text with the one occurrence of find replaced. Raises Stale unless find occurs exactly once."""
    if find == replace:
        raise Stale("the mutant changes nothing")
    n = text.count(find)
    if n != 1:
        raise Stale(f"the text to find occurs {n} times, not once")
    return text.replace(find, replace, 1)


def sha(path):
    with open(path, "rb") as fh:
        return hashlib.sha256(fh.read()).hexdigest()


def git_status():
    return subprocess.run(["git", "-C", REPO, "status", "--porcelain=v1", "-uall"], capture_output=True, text=True,
                          check=True).stdout


def make_copy(dest):
    """Copy the tree to dest (no build output, no .git). An existing copy is brought up to date file by file, so its
    build output is kept and a later run compiles only what changed."""
    for root, dirs, files in os.walk(REPO):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        rel = os.path.relpath(root, REPO)
        os.makedirs(os.path.join(dest, rel), exist_ok=True)
        for name in files:
            src, dst = os.path.join(root, name), os.path.join(dest, rel, name)
            if os.path.islink(src):
                continue
            if not os.path.exists(dst) or sha(src) != sha(dst):
                shutil.copy2(src, dst)
    for root, dirs, files in os.walk(dest):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        rel = os.path.relpath(root, dest)
        for name in files:
            if name not in ("mutant.log", "baseline.log") and not os.path.exists(os.path.join(REPO, rel, name)):
                os.remove(os.path.join(root, name))


def admit():
    if not ADMIT:
        return
    for _ in range(20):
        r = subprocess.run(shlex.split(ADMIT), capture_output=True, text=True)
        if r.returncode == 0:
            return
        print("admit: " + (r.stdout + r.stderr).strip(), flush=True)
        time.sleep(30)
    raise SystemExit("the admit command did not allow a run")


def gradle(copy, selectors, log):
    args = ["--offline", "--no-daemon", "--no-build-cache", "-q", "-Pkotlin.compiler.execution.strategy=in-process",
            ":core:compileKotlin", ":core:test"]
    for s in selectors:
        args += ["--tests", s]
    source = f"source {shlex.quote(ENV_SH)}; " if ENV_SH else ""
    limit = f"{shlex.quote(TIMEOUT)} 1500 " if TIMEOUT else ""
    cmd = f'{source}cd {shlex.quote(copy)} && exec {limit}gradle ' + " ".join(f"'{a}'" for a in args)
    with open(log, "w") as fh:
        return subprocess.run(["bash", "-c", cmd], stdout=fh, stderr=subprocess.STDOUT).returncode


def failures(copy):
    out = []
    d = os.path.join(copy, "core", "build", "test-results", "test")
    if not os.path.isdir(d):
        return out
    for name in sorted(os.listdir(d)):
        if not name.endswith(".xml"):
            continue
        for case in ET.parse(os.path.join(d, name)).getroot().iter("testcase"):
            f = case.find("failure")
            if f is None:
                f = case.find("error")
            if f is not None:
                out.append((case.get("classname", "").rsplit(".", 1)[-1] + "." + case.get("name", ""),
                            (f.get("message") or "")[:100].replace("\n", " ")))
    return out


def run_one(m, copy):
    """Apply m to the copy, run, restore the copy's file. Returns (verdict, kills, seconds, note)."""
    target = os.path.join(copy, m.file)
    with open(target, "rb") as fh:
        original = fh.read()
    text = original.decode("utf-8")
    try:
        mutated = mutate(text, m.find, m.replace)
    except Stale as e:
        return "STALE", [], 0.0, str(e)
    log = os.path.join(copy, "mutant.log")
    shutil.rmtree(os.path.join(copy, "core", "build", "test-results"), ignore_errors=True)
    start = time.time()
    try:
        with open(target, "wb") as fh:
            fh.write(mutated.encode("utf-8"))
        admit()
        code = gradle(copy, m.selectors, log)
    finally:
        with open(target, "wb") as fh:
            fh.write(original)
    secs = time.time() - start
    with open(log, errors="replace") as fh:
        out = fh.read()
    if "compileKotlin" in out and ("e: file://" in out or "Compilation error" in out or "Execution failed for task ':core:compile" in out):
        return "INVALID", [], secs, "does not compile"
    if code == 0:
        return ("EQUIVALENT" if m.equivalent else "SURVIVED"), [], secs, m.equivalent
    fails = failures(copy)
    if fails:
        return "KILLED", fails, secs, ""
    tail = out.strip().splitlines()[-3:]
    return "ERROR", [], secs, " | ".join(tail)[:200]


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--only", help="run only these mutant ids (comma separated)")
    ap.add_argument("--area", help="run only this area")
    ap.add_argument("--list", action="store_true", help="list the mutants and check each against its file, run nothing")
    ap.add_argument("--baseline", help="run these test selectors (comma separated) on the unchanged copy: new tests must pass here")
    ap.add_argument("--clean", action="store_true", help="delete the working copy when done (it is kept by default so the next run is incremental)")
    a = ap.parse_args(argv)
    if a.baseline:
        copy = os.path.join(TMP, "mut-work")
        make_copy(copy)
        shutil.rmtree(os.path.join(copy, "core", "build", "test-results"), ignore_errors=True)
        admit()
        code = gradle(copy, a.baseline.split(","), os.path.join(copy, "baseline.log"))
        fails = failures(copy)
        print("baseline " + ("PASS" if code == 0 else "FAIL"))
        for name, msg in fails:
            print(f"  {name} [{msg}]")
        if a.clean:
            shutil.rmtree(copy, ignore_errors=True)
        return 0 if code == 0 else 1
    mutants = [m for m in load() if (not a.only or m.id in a.only.split(",")) and (not a.area or m.area == a.area)]
    if not mutants:
        raise SystemExit("no mutant selected")
    if a.list:
        bad = 0
        for m in mutants:
            try:
                with open(os.path.join(REPO, m.file), encoding="utf-8") as fh:
                    mutate(fh.read(), m.find, m.replace)
                state = "ok"
            except (Stale, OSError) as e:
                state, bad = f"STALE: {e}", bad + 1
            print(f"{m.id:8} {m.area:8} {m.file.rsplit('/', 1)[-1]:28} {','.join(m.selectors)[:50]:50} {state}")
        return 1 if bad else 0
    before = git_status()
    watched = {m.file: sha(os.path.join(REPO, m.file)) for m in mutants}
    copy = os.path.join(TMP, "mut-work")
    make_copy(copy)
    rows = []
    try:
        for m in mutants:
            verdict, kills, secs, note = run_one(m, copy)
            rows.append((m, verdict, kills, secs, note))
            first = f"{kills[0][0]} [{kills[0][1]}]" if kills else note
            more = f" (+{len(kills) - 1})" if len(kills) > 1 else ""
            print(f"{m.id:8} {verdict:10} {secs:6.0f}s  {first}{more}", flush=True)
    finally:
        if a.clean:
            shutil.rmtree(copy, ignore_errors=True)
    for f, h in watched.items():
        assert sha(os.path.join(REPO, f)) == h, f"the real {f} changed"
    assert git_status() == before, "the real repository's git status changed during the run"
    counts = {}
    for _, v, _, _, _ in rows:
        counts[v] = counts.get(v, 0) + 1
    print("\n" + ", ".join(f"{k} {v}" for k, v in sorted(counts.items())))
    return 0 if set(counts) <= {"KILLED", "EQUIVALENT"} else 1


if __name__ == "__main__":
    sys.exit(main())
