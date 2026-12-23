# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Measure how far every screen, dialog and sheet of the debug gallery scrolls.

Each entry of app/src/debug/gallery-routes.txt is opened with the probe switched on; every scrolling part then logs its
range in dp (tag SCROLLPROBE). One row per entry and scrolling part: route, state, part, dp.

  python3 tools/scroll_probe.py measure --out scroll-en.tsv [--lang en] [--font 1.0] [--size 1080x1920 --density 420]
  python3 tools/scroll_probe.py check --measured scroll-en.tsv --allow tools/scroll_allowed.txt

The device is one emulator (adb must see exactly one) with the debug build installed. The default size is 411 x 731 dp, the
Note 5 desk set. "check" fails when an entry that is not on the allowed list scrolls (dp above the slack).
"""
import argparse
import os
import re
import subprocess
import sys
import time

PKG = "io.github.rexstarbsv.simplysats"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ROUTES = os.path.join(ROOT, "app/src/debug/gallery-routes.txt")
SLACK_DP = 2


def adb(*args):
    # a timeout, because an adb server restarted in the middle of a call can hold the pipe open for good
    try:
        return subprocess.run(["adb", *args], capture_output=True, check=False, stdin=subprocess.DEVNULL, timeout=90).stdout.decode(errors="replace")
    except subprocess.TimeoutExpired:
        return ""


def entries():
    for line in open(ROUTES, encoding="utf8"):
        parts = line.split()
        if parts:
            yield parts[0], (parts[1] if len(parts) > 1 else "-")


def measure(args):
    lines = [l for l in adb("devices").splitlines()[1:] if l.strip().endswith("device")]
    if len(lines) != 1:
        sys.exit("expected exactly one device, got %r" % lines)
    # the numbers are only meaningful on the Note 5 profile: refuse any other screen, whatever device adb picked
    phys = adb("shell", "wm", "size") + adb("shell", "wm", "density")
    if "Physical size: 1080x1920" not in phys or "Physical density: 420" not in phys:
        sys.exit("this device is not the Note 5 profile (1080x1920 at 420 dpi): %r. Set ANDROID_SERIAL to the Note5 emulator." % phys)
    adb("shell", "wm", "size", args.size)
    adb("shell", "wm", "density", str(args.density))
    adb("shell", "settings", "put", "system", "font_scale", str(args.font))
    done = set()
    if args.resume and os.path.exists(args.out):
        for l in open(args.out, encoding="utf8"):
            p = l.split("\t")
            if len(p) == 4:
                done.add((p[0], p[1]))
    out = open(args.out, "a" if args.resume else "w", encoding="utf8")
    only = set(args.only.split(",")) if args.only else None
    for route, state in entries():
        if (only and route not in only) or (route, state) in done:
            continue
        adb("logcat", "-c")
        adb("shell", "am", "force-stop", PKG)
        adb("shell", "am", "start", "-n", PKG + "/.GalleryActivity", "--es", "route", route, "--es", "state", state,
            "--es", "lang", args.lang, "--es", "theme", "dark", "--ez", "probe", "true")
        time.sleep(args.wait)
        last = {}
        for l in adb("logcat", "-d", "-s", "SCROLLPROBE").splitlines():
            m = re.search(r"SCROLLPROBE: (\S+) (\d+)$", l)
            if m:
                last[m.group(1)] = int(m.group(2))
        shown = {k: v for k, v in last.items() if v > SLACK_DP}
        if shown:
            # a page that scrolls is opened once more; the smaller of the two readings stands, so a screen caught half drawn is not counted
            adb("logcat", "-c")
            adb("shell", "am", "force-stop", PKG)
            adb("shell", "am", "start", "-n", PKG + "/.GalleryActivity", "--es", "route", route, "--es", "state", state,
                "--es", "lang", args.lang, "--es", "theme", "dark", "--ez", "probe", "true")
            time.sleep(args.wait * 2)
            again = {}
            for l in adb("logcat", "-d", "-s", "SCROLLPROBE").splitlines():
                m = re.search(r"SCROLLPROBE: (\S+) (\d+)$", l)
                if m:
                    again[m.group(1)] = int(m.group(2))
            # a part the second opening did not report in time (a slow page) keeps its first reading
            shown = {k: min(v, again.get(k, v)) for k, v in shown.items() if min(v, again.get(k, v)) > SLACK_DP}
        if not shown:
            out.write("%s\t%s\t-\t0\n" % (route, state))
        for k, v in sorted(shown.items()):
            out.write("%s\t%s\t%s\t%d\n" % (route, state, k, v))
        out.flush()
    out.close()
    adb("shell", "wm", "size", "reset")
    adb("shell", "wm", "density", "reset")
    adb("shell", "settings", "put", "system", "font_scale", "1.0")


def check(args):
    allowed = set()
    for l in open(args.allow, encoding="utf8"):
        l = l.split("#")[0].split()
        if len(l) >= 2:
            allowed.add((l[0], l[1]))
    bad = []
    for l in open(args.measured, encoding="utf8"):
        route, state, part, dp = l.rstrip("\n").split("\t")
        # a list or camera screen scrolls by itself and reports a range far beyond any page: it is not counted
        if SLACK_DP < int(dp) < 1000000 and (route, state) not in allowed:
            bad.append("%s %s scrolls %s dp (%s)" % (route, state, dp, part))
    if bad:
        sys.exit("screens that must not scroll do:\n" + "\n".join(bad))
    print("no listed screen scrolls")


p = argparse.ArgumentParser()
sub = p.add_subparsers(dest="cmd", required=True)
m = sub.add_parser("measure")
m.add_argument("--out", required=True)
m.add_argument("--lang", default="en")
m.add_argument("--font", default="1.0")
m.add_argument("--size", default="1080x1920")
m.add_argument("--density", type=int, default=420)
m.add_argument("--wait", type=float, default=2.0)
m.add_argument("--resume", action="store_true", help="continue a run that stopped: entries already in --out are kept")
m.add_argument("--only", default="", help="comma separated routes to measure, for a quick re-check")
c = sub.add_parser("check")
c.add_argument("--measured", required=True)
c.add_argument("--allow", required=True)
a = p.parse_args()
{"measure": measure, "check": check}[a.cmd](a)
