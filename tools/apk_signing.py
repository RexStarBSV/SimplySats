# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Finds the APK Signing Block the way the platform does: from the end of the central directory."""
import struct

MAGIC = b"APK Sig Block 42"


def locate(data):
    """Returns (block_start, central_directory_offset, eocd_index) for a signed APK; block_start is None when unsigned."""
    eocd = data.rfind(b"PK\x05\x06", max(0, len(data) - 65557))
    if eocd < 0 or eocd + 22 > len(data):
        raise ValueError("not a zip file")
    cd = struct.unpack_from("<I", data, eocd + 16)[0]
    if cd < 32 or cd > len(data) or data[cd - 16:cd] != MAGIC:
        return None, cd, eocd
    size = struct.unpack_from("<Q", data, cd - 24)[0]
    if size < 24 or size + 8 > cd:
        return None, cd, eocd
    start = cd - size - 8
    if struct.unpack_from("<Q", data, start)[0] != size:
        return None, cd, eocd
    return start, cd, eocd


def has_signing_block(path):
    with open(path, "rb") as f:
        return locate(f.read())[0] is not None


def strip_signing_block(data):
    """The APK without its signing block, central directory offset restored; unchanged when unsigned."""
    start, cd, eocd = locate(data)
    if start is None:
        return data
    out = bytearray(data[:start] + data[cd:])
    struct.pack_into("<I", out, eocd - (cd - start) + 16, start)
    return bytes(out)
