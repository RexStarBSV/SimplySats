# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Synthetic APKs for the tool tests: real zip files, plus a fake v2 signing block."""
import io
import os
import struct
import sys
import zipfile

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import apk_signing  # noqa: E402


def make_zip(entries, comment=b""):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in entries:
            z.writestr(name, data)
        z.comment = comment
    return buf.getvalue()


def sign(data, payload=b"\x00" * 8):
    """The zip with a signing block inserted before the central directory, as apksigner does."""
    assert apk_signing.locate(data)[0] is None
    cd, eocd = apk_signing.locate(data)[1:]
    size = len(payload) + 8 + 16
    block = struct.pack("<Q", size) + payload + struct.pack("<Q", size) + apk_signing.MAGIC
    out = bytearray(data[:cd] + block + data[cd:])
    struct.pack_into("<I", out, eocd + len(block) + 16, cd + len(block))
    return bytes(out)


def write(path, data):
    with open(path, "wb") as f:
        f.write(data)
    return path
