# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
import hashlib
import os
import re
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SCREENS = os.path.join(ROOT, "docs", "screens")


def manifest():
    with open(os.path.join(SCREENS, "MANIFEST.txt")) as f:
        lines = f.read().splitlines()
    version = next(l.split(": ", 1)[1] for l in lines if l.startswith("version: "))
    panels = {}
    for l in lines:
        m = re.fullmatch(r"([0-9a-f]{64})  (\S+\.png)", l)
        if m:
            panels[m.group(2)] = m.group(1)
    return version, panels


class ScreenPanels(unittest.TestCase):
    def test_manifest_version_is_the_app_version_name(self):
        with open(os.path.join(ROOT, "app", "build.gradle.kts")) as f:
            name = re.search(r'versionName = "([^"]+)"', f.read()).group(1)
        self.assertEqual(manifest()[0], name, "the screen panels were taken for another version: retake them and update docs/screens/MANIFEST.txt")

    def test_every_panel_is_listed_with_its_hash(self):
        _, panels = manifest()
        on_disk = sorted(f for f in os.listdir(SCREENS) if f.endswith(".png"))
        self.assertEqual(sorted(panels), on_disk)
        for name, digest in panels.items():
            with open(os.path.join(SCREENS, name), "rb") as f:
                self.assertEqual(hashlib.sha256(f.read()).hexdigest(), digest, name)

    def test_the_readme_shows_every_panel(self):
        with open(os.path.join(ROOT, "README.md")) as f:
            readme = f.read()
        for name in manifest()[1]:
            self.assertIn("docs/screens/" + name, readme)


if __name__ == "__main__":
    unittest.main()
