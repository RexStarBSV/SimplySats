# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

from apkfixtures import make_zip, sign, write

TOOL = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "compare-apk.py")
ENTRIES = [("AndroidManifest.xml", b"manifest"), ("classes.dex", b"dex" * 50), ("lib/arm64-v8a/x.so", b"so" * 80)]


def run(a, b):
    r = subprocess.run([sys.executable, TOOL, a, b], capture_output=True, text=True)
    return r.returncode, r.stdout


class CompareApk(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d, True)
        self.unsigned = write(os.path.join(self.d, "u.apk"), make_zip(ENTRIES))

    def signed_of(self, entries=ENTRIES, comment=b""):
        return write(os.path.join(self.d, "s.apk"), sign(make_zip(entries, comment)))

    def test_identical_apart_from_the_signing_block_passes(self):
        rc, out = run(self.unsigned, self.signed_of())
        self.assertEqual(rc, 0, out)

    def test_changed_entry_is_refused(self):
        rc, out = run(self.unsigned, self.signed_of([ENTRIES[0], ("classes.dex", b"DEX" * 50), ENTRIES[2]]))
        self.assertEqual(rc, 1)
        self.assertIn("differs: classes.dex", out)

    def test_extra_entry_is_refused(self):
        rc, out = run(self.unsigned, self.signed_of(ENTRIES + [("extra", b"x")]))
        self.assertEqual(rc, 1)
        self.assertIn("only in the signed APK: extra", out)

    def test_a_layout_difference_outside_the_entries_is_refused(self):
        rc, out = run(self.unsigned, self.signed_of(comment=b"hello"))
        self.assertEqual(rc, 1)
        self.assertIn("outside the signing block", out)

    def test_entry_order_is_refused(self):
        rc, out = run(self.unsigned, self.signed_of(list(reversed(ENTRIES))))
        self.assertEqual(rc, 1)

    def test_an_unsigned_file_given_as_signed_is_refused(self):
        rc, out = run(self.unsigned, self.unsigned)
        self.assertEqual(rc, 1)
        self.assertIn("not a signed APK", out)

    def test_a_signed_file_given_as_unsigned_is_refused(self):
        s = self.signed_of()
        rc, out = run(s, s)
        self.assertEqual(rc, 1)
        self.assertIn("not the unsigned APK", out)

    def test_the_signing_string_in_an_unsigned_file_does_not_count_as_a_signature(self):
        tricky = write(os.path.join(self.d, "t.apk"), make_zip(ENTRIES + [("note", b"APK Sig Block 42")]))
        rc, out = run(tricky, tricky)
        self.assertEqual(rc, 1)
        self.assertIn("not a signed APK", out)


if __name__ == "__main__":
    unittest.main()
