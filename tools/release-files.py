#!/usr/bin/env python3
# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Collects the files of a signed release into one folder. No network, no upload.

usage: release-files.py [--root REPO] [--universal PATH] [--emulator PATH] [--out DIR] [--records-into REPO] [--unpinned]
                        [--desugar-source PATH]

Handles the universal phone APK and the x86_64 emulator APK. Refuses unless each APK verifies with apksigner (one signer, the
same certificate for both, and that certificate is the one pinned in releases/signing-certificate.sha256.txt), its seal
sidecar matches its bytes, the git tree is clean, each APK was built from HEAD (its META-INF/version-control-info.textproto)
and says the versionName of app/build.gradle.kts, and the tag of that versionName points at HEAD. Prints the signing
certificate SHA-256, the commit, the tag, the seal codes and the exact release asset names; writes SHA256SUMS over the
APK, its seal files and the certificate fingerprint file, and RELEASE.txt (with the versions of the tools).

Refuses while signing.properties exists in the checkout, a signing variable is set, a keystore lies in the checkout, or git
ignores a file outside the build folders (an ignored file can be packed into the APK without a clean-tree check seeing it).
It reads app/build/tor-toolchain.txt, written by the build, and copies the tools and the crate source it names into RELEASE.txt.

--desugar-source PATH is the GPL source archive of the desugaring library: its SHA-256 must equal gradle/desugar-source.sha256;
it is copied into the output folder and listed with the assets (required unless --unpinned).

--records-into REPO, after a verified run, also copies the non-APK files (seal sidecars and pictures, SHA256SUMS, the
certificate file, RELEASE.txt) into releases/<version>/ of REPO, normally the working repository, because the published
repository is replaced at every snapshot. It refuses if that folder exists, never overwrites, and prints the git add
command; it never runs git.

--unpinned lets a run pass while releases/signing-certificate.sha256.txt holds no certificate yet (rehearsals only). It cannot
be combined with --records-into, and RELEASE.txt then says "pinned: no".
"""
import argparse
import glob
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import apk_signing  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CERT_FILE = "signing-certificate.sha256.txt"
PIN_FILE = os.path.join("releases", CERT_FILE)
HEX64 = re.compile(r"^[0-9a-f]{64}$")


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def fail(msg):
    print("REFUSED: " + msg, file=sys.stderr)
    sys.exit(1)


def version_key(path):
    return [int(p) if p.isdigit() else 0 for p in re.split(r"[.\-]", os.path.basename(os.path.dirname(path)))]


def find_tool(name):
    found = shutil.which(name)
    if found:
        return found
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if sdk:
        cands = sorted(glob.glob(os.path.join(sdk, "build-tools", "*", name)), key=version_key)
        if cands:
            return cands[-1]
    fail(f"{name} not found (put it on PATH or set ANDROID_HOME)")


def find_apksigner():
    return find_tool("apksigner")


def find_aapt2(apksigner):
    beside = os.path.join(os.path.dirname(os.path.realpath(apksigner)), "aapt2")
    return beside if os.path.isfile(beside) else find_tool("aapt2")


def git(root, *args):
    return subprocess.run(["git", "-C", root, *args], capture_output=True, text=True, check=True).stdout.strip()


VCS_ENTRY = "META-INF/version-control-info.textproto"
SEAL_KIND = b"code"


def apk_revision(apk):
    with zipfile.ZipFile(apk) as z:
        try:
            text = z.read(VCS_ENTRY).decode("utf-8", "replace")
        except KeyError:
            fail(f"{os.path.basename(apk)} has no {VCS_ENTRY}: it was not built from a git checkout")
    found = re.findall(r'revision:\s*"([0-9a-f]{40})"', text)
    if len(found) != 1:
        fail(f"{os.path.basename(apk)}: {VCS_ENTRY} does not name exactly one commit")
    return found[0]


def check_version_code(root, tag):
    with open(os.path.join(root, "app/build.gradle.kts")) as f:
        m = re.search(r'(?m)^\s*versionCode\s*=\s*(\d+)\s*$', f.read())
    if not m:
        fail("versionCode not found in app/build.gradle.kts")
    path = os.path.join(root, "releases", "version-codes.txt")
    try:
        with open(path) as f:
            lines = [l.split() for l in f.read().splitlines() if l.strip() and not l.startswith("#")]
    except OSError:
        fail("releases/version-codes.txt is missing: add the line for this release")
    if not lines or lines[-1] != [tag, m.group(1)]:
        fail(f"the last line of releases/version-codes.txt must be '{tag} {m.group(1)}' (the versionName and versionCode being released)")


def apk_version_name(aapt2, apk):
    r = subprocess.run([aapt2, "dump", "badging", apk], capture_output=True, text=True)
    m = re.search(r"^package:.*?\bversionName='([^']*)'", r.stdout, re.M)
    if r.returncode != 0 or not m:
        fail(f"aapt2 cannot read the version of {os.path.basename(apk)}")
    return m.group(1)


def seal_codes(apk_hash, meta):
    anchor = hashlib.sha256(b"inkan/v1\0" + bytes([len(SEAL_KIND)]) + SEAL_KIND + apk_hash.encode()).hexdigest()
    if meta.get("anchor") != anchor or meta.get("code") != "ik1" + anchor or meta.get("short_code") != "ik1" + anchor[:16]:
        return None
    return meta["code"], meta["short_code"]


def check_apk(apksigner, aapt2, apk):
    if not os.path.isfile(apk):
        fail(f"{apk} does not exist")
    if "unsigned" in os.path.basename(apk):
        fail(f"{os.path.basename(apk)} is unsigned: that is not a release")
    if not apk_signing.has_signing_block(apk):
        fail(f"{os.path.basename(apk)} has no signing block")
    r = subprocess.run([apksigner, "verify", "--print-certs", apk], capture_output=True, text=True)
    if r.returncode != 0:
        fail(f"apksigner does not verify {os.path.basename(apk)}: " + (r.stderr.strip() or r.stdout.strip()))
    certs = re.findall(r"Signer #(\d+) certificate SHA-256 digest: ([0-9a-f]{64})", r.stdout)
    if len(certs) != 1:
        fail(f"expected exactly one signer in {os.path.basename(apk)}, found {len(certs)}")
    sidecar, png = apk + ".inkan.json", apk + ".inkan.png"
    for f in (sidecar, png):
        if not os.path.isfile(f):
            fail(f"{os.path.basename(f)} is missing (run sealApks)")
    apk_hash = sha256(apk)
    with open(sidecar) as f:
        meta = json.load(f)
    if meta.get("sha256") != apk_hash or meta.get("file") != os.path.basename(apk):
        fail(f"the seal sidecar does not match {os.path.basename(apk)}")
    codes = seal_codes(apk_hash, meta)
    if codes is None:
        fail(f"the seal codes in the sidecar of {os.path.basename(apk)} are not the ones computed from its SHA-256")
    return {"cert": certs[0][1], "hash": apk_hash, "files": [apk, sidecar, png], "code": codes[0], "short_code": codes[1],
            "revision": apk_revision(apk), "version": apk_version_name(aapt2, apk)}


SIGNING_VARIABLES = ("SIMPLYSATS_KEYSTORE", "SIMPLYSATS_KEY_ALIAS", "SIMPLYSATS_KEYSTORE_PASSWORD", "SIMPLYSATS_KEY_PASSWORD")
BUILD_DIR_NAMES = {"build", ".gradle", ".cxx", ".externalNativeBuild", "__pycache__", ".idea"}
BUILD_PATH_PREFIXES = ("tor-shim/target/",)
KEYSTORE_SUFFIXES = (".jks", ".keystore", ".p12")
DESUGAR_ARCHIVE = "desugar_jdk_libs-2.0.4-source.tar.gz"
DESUGAR_HASH_FILE = os.path.join("gradle", "desugar-source.sha256")


def check_no_signing_leftovers(root):
    if os.path.exists(os.path.join(root, "signing.properties")):
        fail("signing.properties still exists in the checkout: delete it, then delete app/build and .gradle, then run this again")
    held = [v for v in SIGNING_VARIABLES if os.environ.get(v)]
    if held:
        fail("a signing variable is still set (" + ", ".join(held) + "): unset it and close the shell that held it")
    out = subprocess.run(["git", "-C", root, "status", "--porcelain", "--untracked-files=all", "--ignored", "-z"],
                         capture_output=True, text=True, check=True).stdout
    for entry in out.split("\0"):
        if not entry.startswith("!! "):
            continue
        path = entry[3:]
        parts = path.rstrip("/").split("/")
        if path.lower().rstrip("/").endswith(KEYSTORE_SUFFIXES):
            fail(f"a keystore lies in the checkout ({path}): the key belongs outside any clone")
        if path.startswith(BUILD_PATH_PREFIXES) or any(p in BUILD_DIR_NAMES for p in parts) or path == "local.properties":
            continue
        fail(f"git ignores {path}, which is outside the build folders: it could be packed into the APK without any check seeing it. Remove it")


def check_desugar_source(root, path):
    try:
        want = open(os.path.join(root, DESUGAR_HASH_FILE)).read().split()[0]
    except (OSError, IndexError):
        fail(f"{DESUGAR_HASH_FILE} is missing or empty")
    if not path or not os.path.isfile(path):
        fail(f"--desugar-source must name the {DESUGAR_ARCHIVE} file (GPL-2.0 source offer, docs/reference/release-signing.md)")
    if sha256(path) != want:
        fail(f"{os.path.basename(path)} does not match the SHA-256 in {DESUGAR_HASH_FILE}")
    return path


def build_record(root):
    """The lines the build wrote to app/build/tor-toolchain.txt, or None."""
    try:
        with open(os.path.join(root, "app", "build", "tor-toolchain.txt")) as f:
            lines = [ln.rstrip("\n") for ln in f if ln.strip()]
    except OSError:
        return None
    return lines if any(ln.startswith("crates: ") for ln in lines) else None


VERSION_RE = re.compile(r"^[0-9A-Za-z][0-9A-Za-z.+-]*$")
RECORD_FIXED = {"SHA256SUMS", CERT_FILE, "RELEASE.txt"}


def record_allowed(name):
    return name in RECORD_FIXED or (name.endswith((".inkan.json", ".inkan.png")) and "/" not in name and "\\" not in name)


def copy_records(root, out, version, names):
    """Copies the allow-listed non-APK files from out into root/releases/<version>/. Returns the folder."""
    if not VERSION_RE.match(version) or ".." in version or version[0] in "vV":
        fail(f"version {version!r} is not usable as a records folder name (no v prefix, no path parts)")
    for n in names:
        if n.lower().endswith(".apk"):
            fail(f"{n} is an APK: APKs are never copied into the records folder")
        if not record_allowed(n):
            fail(f"{n} is not on the records allow-list")
    releases = os.path.join(root, "releases")
    dest = os.path.join(releases, version)
    if os.path.lexists(dest):
        fail(f"{dest} already exists: records are never overwritten")
    os.makedirs(dest)
    try:
        for n in names:
            shutil.copyfile(os.path.join(out, n), os.path.join(dest, n))
        sums = os.path.join(dest, "SHA256SUMS")
        if not os.path.isfile(sums):
            fail("SHA256SUMS is missing from the records")
        for line in open(sums):
            digest, _, listed = line.rstrip("\n").partition("  ")
            if listed.lower().endswith(".apk"):
                continue
            if not os.path.isfile(os.path.join(dest, listed)) or sha256(os.path.join(dest, listed)) != digest:
                fail(f"the copy of {listed} does not match SHA256SUMS")
    except BaseException:
        shutil.rmtree(dest, ignore_errors=True)
        raise
    return dest


def read_pin(path):
    """The certificate pinned in [path]: None when the file holds no value yet, else 64 lower-case hex digits."""
    if not os.path.isfile(path):
        fail(f"{path} is missing: the pinned release certificate must be committed")
    values = [ln.strip() for ln in open(path) if ln.strip() and not ln.lstrip().startswith("#")]
    if not values:
        return None
    if len(values) != 1 or not HEX64.match(values[0]):
        fail(f"{path} must hold exactly one value, 64 lower-case hex digits")
    return values[0]


def check_pin(root, extra_dirs, cert, unpinned):
    pin = read_pin(os.path.join(root, PIN_FILE))
    if pin is None:
        if not unpinned:
            fail(f"{PIN_FILE} holds no certificate yet. Pin the certificate of the release KEYSTORE, read with keytool -list -v "
                 "on the keystore (docs/reference/release-signing.md), never the one of an APK you are about to publish; "
                 "or pass --unpinned for a rehearsal")
    elif pin != cert:
        fail(f"the APKs are signed with a certificate that is not the pinned one in {PIN_FILE}")
    for base in [root] + extra_dirs:
        for rec in sorted(glob.glob(os.path.join(base, "releases", "*", CERT_FILE))):
            old = open(rec).read().strip()
            if old != cert:
                fail(f"an earlier release record ({os.path.relpath(rec, base)}) names another signing certificate")


def first_line(cmd, cwd=None):
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, cwd=cwd, timeout=60, env=dict(os.environ, RUSTUP_AUTO_INSTALL="0"))
    except (OSError, subprocess.SubprocessError):
        return "not found"
    out = (r.stdout.strip() or r.stderr.strip()).splitlines()
    return out[0].strip() if r.returncode == 0 and out else "not found"


def ndk_revision():
    ndk = os.environ.get("ANDROID_NDK_HOME")
    if not ndk:
        sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
        found = sorted(glob.glob(os.path.join(sdk, "ndk", "*")), key=lambda p: [int(x) if x.isdigit() else 0 for x in re.split(r"\.", os.path.basename(p))]) if sdk else []
        ndk = found[-1] if found else None
    try:
        with open(os.path.join(ndk, "source.properties")) as f:
            m = re.search(r"^Pkg\.Revision\s*=\s*(\S+)", f.read(), re.M)
        return m.group(1) if m else "not found"
    except (OSError, TypeError):
        return "not found"


def tool_versions(root, apksigner, aapt2):
    shim = os.path.join(root, "tor-shim")
    wrapper = "not found"
    try:
        m = re.search(r"gradle-([0-9][^/]*?)-(?:bin|all)\.zip", open(os.path.join(root, "gradle/wrapper/gradle-wrapper.properties")).read())
        wrapper = m.group(1) if m else wrapper
    except OSError:
        pass
    return [
        ("rustc", first_line(["rustc", "--version"], cwd=shim)),
        ("cargo-ndk", first_line(["cargo-ndk", "--version"], cwd=shim) if shutil.which("cargo-ndk") else first_line(["cargo", "ndk", "--version"], cwd=shim)),
        ("android ndk", ndk_revision()),
        ("gradle", wrapper),
        ("java", first_line(["java", "-version"])),
        ("apksigner (used to verify)", first_line([apksigner, "--version"])),
        ("aapt2 (used to verify)", first_line([aapt2, "version"])),
    ]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=ROOT, help="the checkout the APKs were built in (default: this one)")
    ap.add_argument("--universal", default=None,
                    help="the sideload APK for phones (arm64-v8a, armeabi-v7a)")
    ap.add_argument("--emulator", default=None,
                    help="the x86_64 APK for emulators only")
    ap.add_argument("--out", default=None)
    ap.add_argument("--records-into", default=None, metavar="REPO",
                    help="after a verified run, copy the non-APK files into REPO/releases/<version>/ (no overwrite, no git)")
    ap.add_argument("--desugar-source", default=None, metavar="PATH",
                    help="the GPL source archive of the desugaring library (checked against gradle/desugar-source.sha256)")
    ap.add_argument("--unpinned", action="store_true",
                    help="pass while releases/signing-certificate.sha256.txt holds no certificate yet (rehearsals)")
    a = ap.parse_args()
    if a.unpinned and a.records_into:
        fail("--unpinned and --records-into together would write a rehearsal into the working repository: use one or the other")
    root = os.path.abspath(a.root)
    records_repo = os.path.abspath(a.records_into) if a.records_into else None
    a.universal = a.universal or os.path.join(root, "app/build/outputs/apk/release/simplysats-universal.apk")
    a.emulator = a.emulator or os.path.join(root, "app/build/outputs/apk/releaseEmulator/simplysats-emulator-x86_64.apk")
    a.out = a.out or os.path.join(root, "app/build/release-files")

    check_no_signing_leftovers(root)
    if a.unpinned and read_pin(os.path.join(root, PIN_FILE)) is not None:
        fail(f"--unpinned is for rehearsals while {PIN_FILE} holds no certificate; a pinned release is never run with it")
    desugar = None
    if a.desugar_source or not a.unpinned:
        desugar = check_desugar_source(root, a.desugar_source and os.path.abspath(a.desugar_source))
    recorded = build_record(root)
    if recorded is None and not a.unpinned:
        fail("app/build/tor-toolchain.txt is missing or names no crate source: build in this checkout (the build writes it)")
    apksigner = find_apksigner()
    aapt2 = find_aapt2(apksigner)
    uni = check_apk(apksigner, aapt2, os.path.abspath(a.universal))
    emu = check_apk(apksigner, aapt2, os.path.abspath(a.emulator))
    if uni["cert"] != emu["cert"]:
        fail("the two APKs are signed with different certificates")
    cert = uni["cert"]
    check_pin(root, [records_repo] if records_repo else [], cert, a.unpinned)

    if git(root, "status", "--porcelain"):
        fail("the git tree is not clean")
    commit = git(root, "rev-parse", "HEAD")
    with open(os.path.join(root, "app/build.gradle.kts")) as f:
        m = re.search(r'versionName\s*=\s*"([^"]+)"', f.read())
    if not m:
        fail("versionName not found in app/build.gradle.kts")
    tag = m.group(1)
    if not a.unpinned:
        check_version_code(root, tag)
    for label, apk in (("universal", uni), ("emulator", emu)):
        if apk["revision"] != commit:
            fail(f"the {label} APK was built from commit {apk['revision']}, not from HEAD {commit}: build again at HEAD")
        if apk["version"] != tag:
            fail(f"the {label} APK says version {apk['version']!r}, app/build.gradle.kts says {tag!r}")
    try:
        tag_commit = git(root, "rev-parse", "--verify", "-q", f"refs/tags/{tag}^{{commit}}")
    except subprocess.CalledProcessError:
        fail(f"the tag {tag} does not exist in {root}: the release is built at the tagged commit")
    if tag_commit != commit:
        fail(f"the tag {tag} points at {tag_commit}, not at HEAD {commit}")

    if records_repo and os.path.lexists(os.path.join(records_repo, "releases", tag)):
        fail(f"releases/{tag} already exists in {records_repo}: records are never overwritten")
    out = os.path.abspath(a.out)
    if os.path.isdir(out) and os.listdir(out):
        if not os.path.isfile(os.path.join(out, "RELEASE.txt")):
            fail(f"{out} is not empty and is not a folder this tool made")
        shutil.rmtree(out)
    os.makedirs(out, exist_ok=True)
    names = []
    for p in uni["files"] + emu["files"]:
        shutil.copyfile(p, os.path.join(out, os.path.basename(p)))
        names.append(os.path.basename(p))
    with open(os.path.join(out, CERT_FILE), "w") as f:
        f.write(cert + "\n")
    names.append(CERT_FILE)
    with open(os.path.join(out, "SHA256SUMS"), "w") as f:
        for n in names:
            f.write(f"{sha256(os.path.join(out, n))}  {n}\n")
    assets = names + ["SHA256SUMS", "RELEASE.txt"]
    if desugar:
        shutil.copyfile(desugar, os.path.join(out, DESUGAR_ARCHIVE))
        assets.append(DESUGAR_ARCHIVE)
    uni_name, emu_name = os.path.basename(uni["files"][0]), os.path.basename(emu["files"][0])
    tools = tool_versions(root, apksigner, aapt2)
    with open(os.path.join(out, "RELEASE.txt"), "w") as f:
        f.write(f"tag: {tag}\ncommit: {commit}\nsigning certificate SHA-256: {cert}\n")
        if a.unpinned or read_pin(os.path.join(root, PIN_FILE)) is None:
            f.write("pinned: no (rehearsal, not a release)\n")
        f.write(f"{uni_name} (phones) SHA-256: {uni['hash']}\n{emu_name} (emulators only) SHA-256: {emu['hash']}\n")
        f.write(f"{uni_name} seal code: {uni['code']}\n{emu_name} seal code: {emu['code']}\n")
        f.write("built with (written by the build):\n")
        for ln in recorded or ["not recorded (rehearsal)"]:
            f.write(f"  {ln}\n")
        f.write("tools:\n")
        for k, v in tools:
            f.write(f"  {k}: {v}\n")
        f.write("assets:\n")
        for n in assets:
            f.write(f"  {n}\n")

    print(f"tag (exactly, no v prefix): {tag}")
    print(f"commit: {commit}")
    print(f"signing certificate SHA-256: {cert}")
    print(f"{uni_name} (phones) SHA-256: {uni['hash']}")
    print(f"  seal code {uni['code']} (label {uni['short_code']}: a label only, never a check)")
    print(f"{emu_name} (emulators only) SHA-256: {emu['hash']}")
    print(f"  seal code {emu['code']} (label {emu['short_code']}: a label only, never a check)")
    print("built with:")
    for ln in recorded or ["not recorded (rehearsal)"]:
        print(f"  {ln}")
    print("tools:")
    for k, v in tools:
        print(f"  {k}: {v}")
    print(f"folder: {out}")
    print("release assets (GitHub upload is manual):")
    for n in assets:
        print("  " + n)
    if records_repo:
        rec = [n for n in assets if not n.lower().endswith(".apk") and n != DESUGAR_ARCHIVE]
        dest = copy_records(records_repo, out, tag, rec)
        print(f"records copied to {dest}:")
        for n in rec:
            print("  " + n)
        print(f"next, by hand: git -C {records_repo} add releases/{tag}")
    print("then delete app/build and .gradle in the clone and close the shell that held the signing values")


if __name__ == "__main__":
    main()
