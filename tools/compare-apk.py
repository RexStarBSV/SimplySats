#!/usr/bin/env python3
# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Reproducibility check: an unsigned and a signed APK must be identical apart from the signature.

usage: compare-apk.py UNSIGNED.apk SIGNED.apk

The release is signed with v2 and v3 only, so the signed file is the unsigned file plus the signing block (found from
the central directory) with the central directory offset moved. Compared: the entries (compression method and
uncompressed bytes, to say which differ) and then every byte outside the signing block. The signed file must carry a
signing block and the unsigned one must not. Exit 0 when identical, 1 on any difference.
"""
import hashlib
import os
import re
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import apk_signing  # noqa: E402

SIGNATURE_FILE = re.compile(r"^META-INF/(MANIFEST\.MF|[^/]+\.(SF|RSA|DSA|EC))$")


def entries(path):
    out = {}
    with zipfile.ZipFile(path) as z:
        bad = z.testzip()
        if bad:
            raise SystemExit(f"{path}: corrupt entry {bad}")
        for info in z.infolist():
            if info.filename in out:
                raise SystemExit(f"{path}: duplicate entry {info.filename}")
            if SIGNATURE_FILE.match(info.filename):
                continue
            out[info.filename] = (info.compress_type, hashlib.sha256(z.read(info)).hexdigest())
    return out


def main(argv):
    if len(argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    unsigned, signed = argv[1], argv[2]
    problems = []
    if apk_signing.has_signing_block(unsigned):
        problems.append("the first file already carries a signing block: it is not the unsigned APK")
    if not apk_signing.has_signing_block(signed):
        problems.append("the second file has no signing block: it is not a signed APK")
    a, b = entries(unsigned), entries(signed)
    for name in sorted(a.keys() - b.keys()):
        problems.append(f"only in the unsigned APK: {name}")
    for name in sorted(b.keys() - a.keys()):
        problems.append(f"only in the signed APK: {name}")
    for name in sorted(a.keys() & b.keys()):
        if a[name] != b[name]:
            problems.append(f"differs: {name}")
    if not problems:
        with open(unsigned, "rb") as f:
            raw_unsigned = f.read()
        with open(signed, "rb") as f:
            raw_signed = apk_signing.strip_signing_block(f.read())
        if raw_unsigned != raw_signed:
            problems.append("the files differ outside the signing block (zip layout, order, gaps or comment)")
    if problems:
        print("NOT IDENTICAL:")
        for p in problems:
            print("  " + p)
        return 1
    print(f"IDENTICAL: {len(a)} entries match; the files are byte-identical apart from the signing block.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
