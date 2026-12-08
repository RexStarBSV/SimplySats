#!/usr/bin/python3 -I
# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""The owner's trust record for release pass 2 (docs/reference/release-signing.md).

  pass2-trust.py record --out FILE --repo CLONE --ref TAG --java-home D --android-home D --ndk-home D --cargo-home D --rustup-home D --gradle-zip ZIP --tools-dir D
      Run once per release, from a state you trust, BEFORE pass 1. Writes SHA-256 values of the JDK folder, the NDK's llvm bin and lib folders, the Gradle
      zip, the two pass 2 tools in --tools-dir and the manifest of the tagged tree of the clone (taken from the clone's git objects before pass 1 ran).
  pass2-trust.py verify --file FILE --tools-dir D     Recomputes the JDK, NDK, zip and tool hashes and refuses on any difference.
  pass2-trust.py check-clone --file FILE --clone CLONE   Refuses unless every file of the clone outside its build folders is byte-identical to the
      tagged tree (modes and symlinks included), and no other file exists (local.properties, buildSrc, init scripts...). Reads no git config.
Keep FILE outside the clone and outside any folder build code can write (see the doc); this program cannot protect a file it is not given safely.
"""
import argparse
import glob
import hashlib
import os
import subprocess
import sys

PRUNE_NAMES = {"build", ".gradle", ".git", ".cxx", ".externalNativeBuild", "__pycache__"}
PRUNE_PATHS = {"tor-shim/target"}
KEYS = ("java_home", "java_tree_sha256", "android_home", "ndk_home", "ndk_bin_tree_sha256", "ndk_lib_tree_sha256", "cargo_home", "rustup_home",
        "gradle_zip_sha256", "script_sha256", "helper_sha256", "tree_manifest_sha256")


def fail(msg):
    print("refused: " + msg, file=sys.stderr)
    sys.exit(1)


def file_sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def tree_sha(root):
    """One digest over every entry of a folder: path, kind, executable bit, and content (or link target)."""
    h = hashlib.sha256()
    if not os.path.isdir(root):
        fail("%s is not a folder" % root)
    for dirpath, dirnames, filenames in os.walk(root, followlinks=False):
        dirnames.sort()
        for name in sorted(filenames + [d for d in dirnames if os.path.islink(os.path.join(dirpath, d))]):
            p = os.path.join(dirpath, name)
            rel = os.path.relpath(p, root).encode()
            if os.path.islink(p):
                h.update(b"L %s -> %s\n" % (rel, os.readlink(p).encode()))
            else:
                h.update(b"F %s %d %s\n" % (rel, 1 if os.access(p, os.X_OK) else 0, file_sha(p).encode()))
    return h.hexdigest()


def ndk_lib_digest(ndk_home):
    """The llvm lib folder next to bin (the NDK tools load libraries from it first); 'absent' when there is none."""
    lib = os.path.join(os.path.dirname(ndk_bin(ndk_home)), "lib")
    return tree_sha(lib) if os.path.isdir(lib) else "absent"


def ndk_bin(ndk_home):
    found = sorted(glob.glob(os.path.join(ndk_home, "toolchains", "llvm", "prebuilt", "*", "bin")))
    if len(found) != 1:
        fail("%s holds no single toolchains/llvm/prebuilt/*/bin folder" % ndk_home)
    return found[0]


def blob_sha(path, st):
    import stat
    if stat.S_ISLNK(st.st_mode):
        data = os.readlink(path).encode()
    else:
        with open(path, "rb") as f:
            data = f.read()
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


def manifest_digest(lines):
    return hashlib.sha256(("".join(sorted(lines))).encode()).hexdigest()


def tagged_lines(repo, ref):
    out = subprocess.run(["/usr/bin/git", "--no-replace-objects", "-C", repo, "-c", "core.fsmonitor=false", "ls-tree", "-r", "-z", ref], capture_output=True, check=True).stdout
    lines = []
    for rec in out.split(b"\0"):
        if not rec:
            continue
        meta, path = rec.split(b"\t", 1)
        mode, kind, sha = meta.decode().split()
        if kind != "blob":
            fail("the tagged tree holds a non-file entry: " + path.decode(errors="replace"))
        lines.append("%s %s %s\n" % (mode, sha, path.decode()))
    return lines


def worktree_lines(clone):
    import stat
    lines, extra = [], []
    for dirpath, dirnames, filenames in os.walk(clone, followlinks=False):
        rel_dir = os.path.relpath(dirpath, clone)
        rel_dir = "" if rel_dir == "." else rel_dir
        keep = []
        for d in sorted(dirnames):
            rel = os.path.join(rel_dir, d)
            if os.path.islink(os.path.join(dirpath, d)):
                filenames.append(d)
            elif d in PRUNE_NAMES or rel in PRUNE_PATHS:
                continue
            else:
                keep.append(d)
        dirnames[:] = keep
        for name in filenames:
            if rel_dir == "" and name == ".git":
                continue
            p = os.path.join(dirpath, name)
            st = os.lstat(p)
            mode = "120000" if stat.S_ISLNK(st.st_mode) else ("100755" if st.st_mode & 0o111 else "100644")
            if not (stat.S_ISLNK(st.st_mode) or stat.S_ISREG(st.st_mode)):
                extra.append(os.path.join(rel_dir, name))
                continue
            lines.append("%s %s %s\n" % (mode, blob_sha(p, st), os.path.join(rel_dir, name)))
    return lines, extra


def read_record(path):
    rec = {}
    with open(path) as f:
        for line in f:
            line = line.rstrip("\n")
            if line and not line.startswith("#"):
                k, _, v = line.partition("=")
                if k in rec:
                    fail("the trust record names %s twice" % k)
                rec[k] = v
    for k in KEYS:
        if not rec.get(k):
            fail("the trust record %s has no %s" % (path, k))
    return rec


def compute(args_tools_dir, java_home, ndk_home, zip_path):
    return {
        "java_tree_sha256": tree_sha(java_home),
        "ndk_bin_tree_sha256": tree_sha(ndk_bin(ndk_home)),
        "ndk_lib_tree_sha256": ndk_lib_digest(ndk_home),
        "gradle_zip_sha256": file_sha(zip_path) if zip_path else None,
        "script_sha256": file_sha(os.path.join(args_tools_dir, "pass2-shell.sh")),
        "helper_sha256": file_sha(os.path.join(args_tools_dir, "pass2-trust.py")),
    }


def check_anchor(paths, clone, uid, lenient_parents=False):
    """Every given path and all its parents must be owned by uid, not writable by group or others (nor by us when we are not uid), and lie outside the clone."""
    clone = os.path.realpath(clone)
    for given in paths:
        real = os.path.realpath(given)
        if real == clone or real.startswith(clone + os.sep):
            fail("%s lies inside the clone" % given)
        p = real
        while True:
            if lenient_parents and p != real:
                break  # test layouts only: the folders above the fixture belong to whoever checked the repository out
            st = os.stat(p)
            sticky_root_parent = p != real and st.st_uid == 0 and st.st_mode & 0o1000
            if st.st_uid not in (uid, 0):
                fail("%s is not owned by uid %d (the record and the tools belong in a root-owned folder, see the doc)" % (p, uid))
            if p == real and st.st_uid != uid:
                fail("%s is not owned by uid %d (the record and the tools belong in a root-owned folder, see the doc)" % (p, uid))
            if st.st_mode & 0o022 and not sticky_root_parent:
                fail("%s can be written by group or others" % p)
            if uid != os.getuid() and os.access(p, os.W_OK):
                fail("%s can be written by the current user" % p)
            if p == os.sep:
                break
            p = os.path.dirname(p)


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    r = sub.add_parser("record")
    for n in ("out", "repo", "ref", "java-home", "android-home", "ndk-home", "cargo-home", "rustup-home", "gradle-zip", "tools-dir"):
        r.add_argument("--" + n, required=True)
    v = sub.add_parser("verify")
    v.add_argument("--file", required=True)
    v.add_argument("--tools-dir", required=True)
    v.add_argument("--gradle-zip")
    k = sub.add_parser("check-anchor")
    k.add_argument("--clone", required=True)
    k.add_argument("--uid", type=int, default=0)
    k.add_argument("--test-layout", action="store_true", help="tests only: do not judge the folders above the checked paths")
    k.add_argument("paths", nargs="+")
    c = sub.add_parser("check-clone")
    c.add_argument("--file", required=True)
    c.add_argument("--clone", required=True)
    a = ap.parse_args()
    if a.cmd == "record":
        if os.path.exists(a.out):
            fail("%s exists; a trust record is never overwritten" % a.out)
        vals = compute(a.tools_dir, a.java_home, a.ndk_home, a.gradle_zip)
        vals.update(java_home=os.path.abspath(a.java_home), android_home=os.path.abspath(a.android_home), ndk_home=os.path.abspath(a.ndk_home),
                    cargo_home=os.path.abspath(a.cargo_home), rustup_home=os.path.abspath(a.rustup_home),
                    tree_manifest_sha256=manifest_digest(tagged_lines(a.repo, a.ref)))
        if any("\n" in str(x) for x in vals.values()):
            fail("a value holds a line break")
        fd = os.open(a.out, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o444)
        with os.fdopen(fd, "w") as f:
            f.write("# SimplySats pass 2 trust record. Keep it outside the clone and outside any folder build code can write.\n")
            for k in KEYS:
                f.write("%s=%s\n" % (k, vals[k]))
        print("wrote %s" % a.out)
    elif a.cmd == "check-anchor":
        check_anchor(a.paths, a.clone, a.uid, a.test_layout)
        print("the record and the tools are in a protected place")
    elif a.cmd == "verify":
        rec = read_record(a.file)
        got = compute(a.tools_dir, rec["java_home"], rec["ndk_home"], a.gradle_zip)
        for k, val in got.items():
            if val is not None and val != rec[k]:
                fail("%s differs from the trust record" % k)
        print("trust record verified")
    else:
        rec = read_record(a.file)
        clone = os.path.abspath(a.clone)
        lines, extra = worktree_lines(clone)
        if extra:
            fail("the clone holds a file that is not a regular file or link: " + extra[0])
        want = rec["tree_manifest_sha256"]
        if manifest_digest(lines) != want:
            fail("the clone differs from the tagged tree recorded before pass 1 (a tracked file changed, or an untracked file such as local.properties or buildSrc exists outside the build folders)")
        print("clone matches the recorded tree")


if __name__ == "__main__":
    main()
