# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""The list of gallery entries that are allowed to scroll at the Note 5 size (411 x 731 dp, English) and the last measurement agree.

The measurement itself needs an emulator: `python3 tools/scroll_probe.py measure --out m.tsv` and then
`python3 tools/scroll_probe.py check --measured m.tsv --allow tools/scroll_allowed.txt`. This test keeps the list and the
recorded measurement (tools/scroll_baseline_en.tsv) honest without one: every entry that scrolled is on the list with a reason,
and every entry on the list exists in the gallery.
"""
import os
import subprocess
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
TOOLS = os.path.join(HERE, "..")
ROOT = os.path.join(TOOLS, "..")


def allowed():
    out = {}
    for line in open(os.path.join(TOOLS, "scroll_allowed.txt"), encoding="utf8"):
        body, _, why = line.partition("#")
        parts = body.split()
        if len(parts) >= 2:
            out[(parts[0], parts[1])] = why.strip()
    return out


def gallery():
    out = set()
    for line in open(os.path.join(ROOT, "app/src/debug/gallery-routes.txt"), encoding="utf8"):
        p = line.split()
        if p:
            out.add((p[0], p[1] if len(p) > 1 else "-"))
    return out


class ScrollGuard(unittest.TestCase):
    def test_every_allowed_entry_has_a_reason_and_exists(self):
        a, g = allowed(), gallery()
        self.assertTrue(a)
        for k, why in a.items():
            self.assertTrue(why, "%s needs a reason" % (k,))
            self.assertIn(k, g, "%s is not a gallery entry" % (k,))

    def test_the_recorded_measurement_passes_the_check(self):
        r = subprocess.run([sys.executable, os.path.join(TOOLS, "scroll_probe.py"), "check",
                            "--measured", os.path.join(TOOLS, "scroll_baseline_en.tsv"),
                            "--allow", os.path.join(TOOLS, "scroll_allowed.txt")], capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)

    def test_the_baseline_covers_the_gallery(self):
        seen = set()
        for line in open(os.path.join(TOOLS, "scroll_baseline_en.tsv"), encoding="utf8"):
            r, s, _, _ = line.rstrip("\n").split("\t")
            seen.add((r, s))
        self.assertEqual(seen, gallery())


if __name__ == "__main__":
    unittest.main()
