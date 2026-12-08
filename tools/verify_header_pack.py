#!/usr/bin/env python3
# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""
Independent check of the shipped mainnet header checkpoint pack and ladder.

Written from the 80-byte header format and the published difficulty rules, in Python with only the standard
library, and sharing no code with the Kotlin generator (core/.../tools/HeaderPackTool.kt). It re-reads the raw
headers from the genesis block and re-derives everything the shipped files claim.

    python3 -I tools/verify_header_pack.py RAW_HEADERS [RESOURCE_DIR]
    python3 -I tools/verify_header_pack.py --selftest RAW_HEADERS [RESOURCE_DIR]

RESOURCE_DIR defaults to core/src/main/resources/checkpoints. Exit 0 only when every check holds.
--selftest also checks that corrupted copies are refused (a flipped byte in the ladder, a wrong total work,
a flipped byte in the pack, a flipped byte in the raw headers, a short ladder).
"""
import hashlib
import os
import shutil
import sys
import tempfile

GENESIS = "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f"
POW_LIMIT = (1 << 224) - 1
TWO256 = 1 << 256
UAHF = 478559          # first block of the Bitcoin Cash / BSV chain
DAA_PARENT = 504031    # blocks whose parent is at or past this use the 144-block rule
PACK = 148             # headers in the pack: 147 of history and the checkpoint


class Fail(Exception):
    pass


def d256(b):
    return hashlib.sha256(hashlib.sha256(b).digest()).digest()


def u32(b, o):
    return int.from_bytes(b[o:o + 4], "little")


def target_of(bits):
    exp, man = bits >> 24, bits & 0x7FFFFF
    if bits & 0x800000:
        return 0
    return man >> (8 * (3 - exp)) if exp <= 3 else man << (8 * (exp - 3))


def compact(t):
    size = (t.bit_length() + 7) // 8
    man = t << (8 * (3 - size)) if size <= 3 else t >> (8 * (size - 3))
    if man & 0x800000:
        man >>= 8
        size += 1
    return man | (size << 24)


def work_of(bits):
    t = target_of(bits)
    return TWO256 // (t + 1) if t > 0 else 0


def check_chain(raw, cp, last_time):
    """Checks heights 0..cp of the raw file; returns (hashes, chainwork list)."""
    if len(raw) % 80 or len(raw) < 80 * (cp + 1):
        raise Fail("raw file too short for the checkpoint")
    hs = [raw[80 * i:80 * i + 80] for i in range(cp + 1)]
    hashes = [d256(h) for h in hs]
    time = [u32(h, 68) for h in hs]
    bits = [u32(h, 72) for h in hs]
    if hashes[0][::-1].hex() != GENESIS:
        raise Fail("height 0 is not the genesis block")
    if hs[0][4:36] != bytes(32):
        raise Fail("genesis has a previous hash")
    cw = [0] * (cp + 1)
    for i in range(cp + 1):
        t = target_of(bits[i])
        if t <= 0 or int.from_bytes(hashes[i], "little") > t:
            raise Fail("height %d fails proof of work" % i)
        cw[i] = (cw[i - 1] if i else 0) + work_of(bits[i])

    def med3(i):  # the median-time block of i-2, i-1, i
        trio = sorted([(time[i - 2], i - 2), (time[i - 1], i - 1), (time[i], i)])
        return trio[1][1]

    def mtp(i):
        return sorted(time[max(0, i - 10):i + 1])[len(time[max(0, i - 10):i + 1]) // 2]

    for h in range(1, cp + 1):
        if hs[h][4:36] != hashes[h - 1]:
            raise Fail("height %d does not link" % h)
        if time[h] <= sorted(time[max(0, h - 11):h])[len(time[max(0, h - 11):h]) // 2]:
            raise Fail("height %d time not past the median" % h)
        if time[h] > last_time + 7200:
            raise Fail("height %d time too far ahead" % h)
        p = h - 1
        if p >= DAA_PARENT:
            last, first = med3(p), med3(p - 144)
            w = (cw[last] - cw[first]) * 600
            span = min(max(time[last] - time[first], 72 * 600), 288 * 600)
            w //= span
            want = compact(min((TWO256 - w) // w, POW_LIMIT))
        elif h % 2016 == 0:
            span = min(max(time[p] - time[h - 2016], 1209600 // 4), 1209600 * 4)
            want = compact(min(target_of(bits[p]) * span // 1209600, POW_LIMIT))
        elif h < UAHF:
            want = bits[p]
        else:
            if mtp(p) - mtp(p - 6) >= 12 * 3600:
                t = target_of(bits[p])
                want = compact(min(t + (t >> 2), POW_LIMIT))
            else:
                want = bits[p]
        if bits[h] != want:
            raise Fail("height %d bits %08x, the rule gives %08x" % (h, bits[h], want))
    return hs, hashes, cw


def read_manifest(path):
    m = {}
    with open(path) as f:
        lines = f.read().split("\n")
    if lines[0] != "simplysats-header-pack-v1":
        raise Fail("manifest has the wrong first line")
    for ln in lines[1:]:
        if ln:
            k, v = ln.split(" ", 1)
            m[k] = v
    return m


def verify(raw_path, res):
    with open(raw_path, "rb") as f:
        raw = f.read()
    m = read_manifest(os.path.join(res, "mainnet-checkpoint.txt"))
    cp = int(m["height"])
    base = int(m["pack-base"])
    if cp % 1000 or base != cp - (PACK - 1) or int(m["pack-headers"]) != PACK:
        raise Fail("manifest heights are inconsistent")
    last_time = u32(raw[-80:], 68)
    hs, hashes, cw = check_chain(raw, cp, last_time)
    pack = open(os.path.join(res, "mainnet-%d.bin" % base), "rb").read()
    if pack != b"".join(hs[base:cp + 1]):
        raise Fail("the pack is not headers %d..%d of the raw chain" % (base, cp))
    lad = open(os.path.join(res, "mainnet-ladder.bin"), "rb").read()
    rungs = (base - 1) // 1000 + 1
    if len(lad) != 32 * rungs:
        raise Fail("the ladder has %d entries, %d expected" % (len(lad) // 32, rungs))
    for r in range(rungs):
        if lad[32 * r:32 * r + 32] != hashes[1000 * r]:
            raise Fail("ladder entry %d (height %d) is wrong" % (r, 1000 * r))
    if m["hash"] != hashes[cp][::-1].hex() or m["header"] != hs[cp].hex():
        raise Fail("the checkpoint hash or header differs")
    if m["chainwork"] != "%064x" % cw[cp]:
        raise Fail("the total work differs: manifest %s, derived %064x" % (m["chainwork"], cw[cp]))
    if m["pack-sha256"] != hashlib.sha256(pack).hexdigest() or m["ladder-sha256"] != hashlib.sha256(lad).hexdigest():
        raise Fail("a digest in the manifest differs")
    if int(m["ladder-entries"]) != rungs:
        raise Fail("ladder-entries differs")
    return "OK: checkpoint %d %s, total work %s, pack %d headers from %d, ladder %d entries (last at height %d)" % (
        cp, m["hash"], m["chainwork"], PACK, base, rungs, 1000 * (rungs - 1))


def selftest(raw_path, res):
    print(verify(raw_path, res))
    tmp = tempfile.mkdtemp(dir=os.environ.get("TMPDIR"))
    try:
        def fresh(name):
            d = os.path.join(tmp, name)
            shutil.copytree(res, d)
            return d

        def flip(path, off):
            b = bytearray(open(path, "rb").read())
            b[off] ^= 1
            open(path, "wb").write(bytes(b))

        m = read_manifest(os.path.join(res, "mainnet-checkpoint.txt"))
        base = int(m["pack-base"])
        cases = []
        d = fresh("ladder"); flip(os.path.join(d, "mainnet-ladder.bin"), 32 * 500 + 7); cases.append(("flipped ladder byte", d, raw_path))
        d = fresh("ladder0"); flip(os.path.join(d, "mainnet-ladder.bin"), 0); cases.append(("flipped genesis rung", d, raw_path))
        d = fresh("short"); p = os.path.join(d, "mainnet-ladder.bin"); data = open(p, "rb").read(); open(p, "wb").write(data[:-32]); cases.append(("ladder one entry short", d, raw_path))
        d = fresh("pack"); flip(os.path.join(d, "mainnet-%d.bin" % base), 80 * 100 + 40); cases.append(("flipped pack byte", d, raw_path))
        d = fresh("work")
        p = os.path.join(d, "mainnet-checkpoint.txt")
        txt = open(p).read().replace("chainwork " + m["chainwork"], "chainwork " + "%064x" % (int(m["chainwork"], 16) + 1))
        open(p, "w").write(txt); cases.append(("wrong total work", d, raw_path))
        d = fresh("hash")
        p = os.path.join(d, "mainnet-checkpoint.txt")
        txt = open(p).read().replace("hash " + m["hash"], "hash " + m["hash"][:-1] + ("1" if m["hash"][-1] != "1" else "2")); open(p, "w").write(txt); cases.append(("wrong checkpoint hash", d, raw_path))
        rawc = os.path.join(tmp, "raw-corrupt.bin")
        shutil.copyfile(raw_path, rawc); flip(rawc, 80 * 300000 + 70); cases.append(("flipped byte in the raw headers", res, rawc))
        bad = 0
        for name, d, r in cases:
            try:
                verify(r, d)
                print("NOT REFUSED:", name)
                bad += 1
            except Fail as e:
                print("refused (%s): %s" % (name, e))
        if bad:
            raise Fail("%d corrupted copies were accepted" % bad)
        print("selftest OK: all %d corrupted copies refused" % len(cases))
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def main(argv):
    st = argv and argv[0] == "--selftest"
    if st:
        argv = argv[1:]
    if not argv:
        print(__doc__)
        return 64
    res = argv[1] if len(argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "core", "src", "main", "resources", "checkpoints")
    try:
        if st:
            selftest(argv[0], res)
        else:
            print(verify(argv[0], res))
    except Fail as e:
        print("FAIL:", e)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
