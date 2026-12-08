Emulator-only helpers for the built-in Tor checks (never a physical phone; emulator-5554, debug build, adb root).
Run from a scratch folder with EMU_TOR_DIR set to it. ui.py: uiautomator dump/tap helper (the app is FLAG_SECURE, so
there are no screenshots). get_secret.py: reads this start's SOCKS secret from a debug heap dump and writes secret.txt.
socksprobe.py: SOCKS5 client through `adb forward`. socks_probe_cases.py: reply-code cases. paymail_probe.py: PayMail
discovery and a made-up-alias destination request over the shim (no money, no payment).
