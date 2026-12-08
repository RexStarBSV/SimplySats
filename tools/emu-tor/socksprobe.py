#!/usr/bin/env python3
"""Host-side SOCKS5 probe of the shim through `adb forward` (emulator only). Library + CLI."""
import socket, struct, subprocess, sys, time
def fwd(port):
    out = subprocess.run(["adb","-s","emulator-5554","forward","tcp:0",f"tcp:{port}"],capture_output=True,text=True).stdout.strip()
    return int(out)
def hs(h, user, pw, timeout=15):
    s = socket.create_connection(("127.0.0.1", h), timeout=timeout)
    s.sendall(b"\x05\x01\x02"); r = s.recv(2)
    if r != b"\x05\x02": return s, None, r
    s.sendall(b"\x01"+bytes([len(user)])+user+bytes([len(pw)])+pw); a = s.recv(2)
    return s, a == b"\x01\x00", a
def connect(s, host, port):
    hb = host.encode(); s.sendall(b"\x05\x01\x00\x03"+bytes([len(hb)])+hb+struct.pack(">H",port))
    r = b""
    while len(r) < 10:
        c = s.recv(10-len(r))
        if not c: break
        r += c
    return r
