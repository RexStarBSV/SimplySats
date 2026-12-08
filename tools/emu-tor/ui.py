#!/usr/bin/env python3
"""Emulator UI helper: ui.py dump | tap TEXT [idx] | shot NAME | texts | type TEXT | wait TEXT [secs]. Emulator only (-s emulator-5554)."""
import subprocess, sys, re, time, xml.etree.ElementTree as ET
SER = "emulator-5554"; import os; OUT = os.environ.get("EMU_TOR_DIR", ".")
def adb(*a, **k): return subprocess.run(["adb", "-s", SER, *a], capture_output=True, **k)
def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
    x = adb("shell", "cat", "/sdcard/u.xml").stdout.decode("utf8", "replace")
    try: root = ET.fromstring(x[x.index("<"):])
    except Exception: return []
    r = []
    for n in root.iter("node"):
        b = re.findall(r"\d+", n.get("bounds", ""))
        if len(b) == 4:
            b = list(map(int, b)); r.append((n.get("text") or n.get("content-desc") or "", n.get("clickable") == "true", n.get("class"), b))
    return r
def find(sub, idx=0):
    m = [n for n in nodes() if n[0] and sub.lower() in n[0].lower()]
    return m[idx] if len(m) > idx else None
def tap(sub, idx=0):
    n = find(sub, idx)
    if not n: return False
    b = n[3]; adb("shell", "input", "tap", str((b[0]+b[2])//2), str((b[1]+b[3])//2)); return True
def shot(name):
    """FLAG_SECURE blocks screencap of the app: keep the uiautomator text dump as the screen record."""
    d = adb("exec-out", "screencap", "-p").stdout
    if len(d) > 1000: open(f"{OUT}/shots/{name}.png", "wb").write(d)
    open(f"{OUT}/shots/{name}.txt", "w").write("\n".join(f"{'*' if c else ' '} {b} {t}" for t, c, k, b in nodes() if t))
if __name__ == "__main__":
    c = sys.argv[1]
    if c == "texts":
        for t, cl, k, b in nodes():
            if t: print(("*" if cl else " "), b, t[:110].replace("\n", " | "))
    elif c == "tap": print("tapped" if tap(sys.argv[2], int(sys.argv[3]) if len(sys.argv) > 3 else 0) else "NOTFOUND")
    elif c == "shot": shot(sys.argv[2])
    elif c == "type": adb("shell", "input", "text", sys.argv[2].replace(" ", "%s"))
    elif c == "wait":
        t0 = time.time(); lim = float(sys.argv[3]) if len(sys.argv) > 3 else 60
        while time.time() - t0 < lim:
            if find(sys.argv[2]): print("found %.1fs" % (time.time()-t0)); break
            time.sleep(1.5)
        else: print("TIMEOUT")
