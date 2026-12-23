# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Retake the README screen panels in docs/screens/ from the debug gallery on an emulator.

Release gate: for every release compare every panel with the changes since it was taken and retake only those whose screen
changed (--only), then update docs/screens/MANIFEST.txt: version, source commit, one sha256 per panel, and a "checked:" line
with the commit up to which the panels were compared. tools/tests/test_screen_panels.py checks it.

Device: the Shot34 emulator (Pixel 6 profile, API 34, 1080x2400, 420 dpi), debug build, dark theme, English,
airplane mode on, status-bar clock fixed by demo mode. Sample data only: the gallery never opens the real vault.

Usage (adb must see exactly the emulator; this script refuses to run when more than one device is attached):
  python3 tools/capture_screen_panels.py capture --apk app/build/outputs/apk/debug/app-debug.apk --out docs/screens
  python3 tools/capture_screen_panels.py manifest --out docs/screens
  python3 tools/capture_screen_panels.py sheet --out docs/screens --png contact-sheet.png

Starting the emulator (headless) and building the APK are done by the caller:
  emulator -avd Shot34 -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect
  ./gradlew --no-daemon --offline :app:assembleDebug
"""
import argparse
import hashlib
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

PKG = "io.github.rexstarbsv.simplysats"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# (file name, gallery route, gallery state or None, text to tap once the screen is up, "@scroll" to swipe the review box up once, or None)
# The route and state are the entries of app/src/debug/gallery-routes.txt.
PANELS = [
    ("01-home.png", "home", None, None),
    ("02-set-up.png", "level3off", "setup-choose", None),
    ("03-your-words.png", "setup", "words", None),
    ("04-prove-the-backup.png", "setup", "gate", None),
    ("05-request-an-amount.png", "home", "request", None),
    ("06-check-this-payment.png", "send", "confirm", None),
    ("07-history.png", "history", None, None),
    ("08-network.png", "network", None, None),
    ("09-sweep.png", "sweep", "review-apart", None),
    ("10-restore-from-words.png", "setup", "restore", None),
    ("11-backup-wallet.png", "backup", "words", None),
    ("12-print-backup-sheet.png", "print", None, None),
    ("13-backup-file.png", "backupfile", "select", None),
    ("14-change-cold-level.png", "changelevel", None, None),
    ("15-unlock.png", "unlock", None, None),
    ("16-about.png", "about", None, None),
    ("17-inkan-checker.png", "inkanchecker", "any", None),
    ("18-paper-backup-sheet.png", "sheet-words", None, None),
    ("19-paper-watch-card.png", "sheet-watch", None, None),
    ("20-paper-receive-card.png", "sheet-receive", None, None),
    ("21-show-to-payer.png", "home", "request-present", None),
    ("22-request-any-amount.png", "home", "request-any", None),
    ("23-pay-me-any-amount.png", "home", "request-any-present", None),
    ("24-restore-gap-notice.png", "home", "gap-warn", None),
    ("25-sweep-keep-apart-review.png", "sweep", "review-apart", "@scroll"),
    ("26-sweep-partly-sent.png", "sweep", "unsent", None),
    ("27-home-waiting-for-sweep.png", "home", "waiting", None),
    ("28-history-automatic-notes.png", "history", "notes", None),
    ("29-send-my-wallets.png", "send", None, "My wallets"),
]


def adb(*args, check=True, binary=False):
    r = subprocess.run(["adb", *args], capture_output=True, check=check)
    return r.stdout if binary else r.stdout.decode()


def one_device():
    lines = [l for l in adb("devices").splitlines()[1:] if l.strip().endswith("device")]
    if len(lines) != 1 or not lines[0].startswith("emulator-"):
        sys.exit("expected exactly one device and it must be an emulator, got: %r" % lines)


def settle():
    """uiautomator dump waits for the UI to be idle, so it doubles as the wait for a drawn screen."""
    return adb("exec-out", "uiautomator", "dump", "/dev/tty")


def tap_text(text):
    xml = settle()
    xml = xml[xml.index("<?xml"):xml.rindex("</hierarchy>") + len("</hierarchy>")]
    for n in ET.fromstring(xml).iter("node"):
        if n.get("text") == text or n.get("content-desc") == text:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            return
    sys.exit("no node with text %r to tap" % text)


def prepare():
    adb("shell", "settings", "put", "global", "airplane_mode_on", "1")
    adb("shell", "cmd", "connectivity", "airplane-mode", "enable", check=False)
    adb("shell", "settings", "put", "global", "sysui_demo_allowed", "1")
    adb("shell", "am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", "enter")
    adb("shell", "am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", "clock", "-e", "hhmm", "1200")


def capture(apk, out, only=None):
    one_device()
    adb("install", "-r", "-g", apk)
    prepare()
    for name, route, state, tap in PANELS:
        if only and name not in only:
            continue
        adb("shell", "am", "force-stop", PKG)
        cmd = ["shell", "am", "start", "-W", "-n", PKG + "/.GalleryActivity", "--activity-clear-top",
               "--es", "route", route, "--es", "theme", "dark", "--es", "lang", "en"]
        if state:
            cmd += ["--es", "state", state]
        adb(*cmd)
        settle()
        if tap == "@scroll":
            adb("shell", "input", "swipe", "540", "1700", "540", "1200", "400")
        elif tap:
            tap_text(tap)
        settle()
        png = adb("exec-out", "screencap", "-p", binary=True)
        with open(os.path.join(out, name), "wb") as f:
            f.write(png)
        print("captured", name, route, state or "-")
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", "exit")


def manifest(out, source, version, device):
    names = sorted(n for n in os.listdir(out) if n.endswith(".png"))
    head = "version: %s\nsource: %s\ndevice: %s\n" % (version, source, device)
    body = "".join("%s  %s\n" % (hashlib.sha256(open(os.path.join(out, n), "rb").read()).hexdigest(), n) for n in names)
    with open(os.path.join(out, "MANIFEST.txt"), "w") as f:
        f.write(head + body)


def sheet(out, png, cols=6):
    from PIL import Image, ImageDraw
    files = sorted(f for f in os.listdir(out) if f.endswith(".png"))
    tw, th = 270, 600
    rows = (len(files) + cols - 1) // cols
    img = Image.new("RGB", (cols * (tw + 10) + 10, rows * (th + 40) + 10), "white")
    d = ImageDraw.Draw(img)
    for i, f in enumerate(files):
        x, y = 10 + (i % cols) * (tw + 10), 10 + (i // cols) * (th + 40)
        img.paste(Image.open(os.path.join(out, f)).convert("RGB").resize((tw, th)), (x, y))
        d.text((x, y + th + 4), f[:-4], fill="black")
    img.save(png)


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("cmd", choices=["capture", "manifest", "sheet"])
    ap.add_argument("--apk", default=os.path.join(ROOT, "app/build/outputs/apk/debug/app-debug.apk"))
    ap.add_argument("--out", default=os.path.join(ROOT, "docs/screens"))
    ap.add_argument("--png")
    ap.add_argument("--only", nargs="*")
    ap.add_argument("--source")
    ap.add_argument("--version", default="0.1.0-rc5")
    ap.add_argument("--device", default=None)
    a = ap.parse_args()
    if a.cmd == "capture":
        capture(a.apk, a.out, a.only)
    elif a.cmd == "manifest":
        old = open(os.path.join(a.out, "MANIFEST.txt")).read().splitlines()
        dev = a.device or next(l.split(": ", 1)[1] for l in old if l.startswith("device: "))
        src = a.source or subprocess.check_output(["git", "-C", ROOT, "rev-parse", "HEAD"]).decode().strip()
        manifest(a.out, src, a.version, dev)
    else:
        sheet(a.out, a.png)
