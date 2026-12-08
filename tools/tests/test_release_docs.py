# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
import os
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def text(rel):
    with open(os.path.join(ROOT, rel)) as f:
        return f.read()


class ReleaseDocs(unittest.TestCase):
    def test_one_ordered_list_pushes_before_the_release_page_and_has_an_undo(self):
        s = text("docs/reference/release-signing.md")
        self.assertIn("gh release create <version> --verify-tag --prerelease", s)
        self.assertLess(s.index("git push --atomic origin HEAD:main <version>"), s.index("gh release create"))
        self.assertIn("git tag -d <version>", s)
        self.assertIn("private vulnerability reporting", s)
        self.assertIn("fresh `HOME`", s)
        self.assertIn("git branch -D orphan-<version>", s)
        self.assertIn("push --atomic origin orphan-<version>:main <version>", s)
        self.assertIn("one regular expression per line", s)
        self.assertNotIn("The build enforces this", s)

    def test_pass_2_docs_use_a_trusted_copy_a_trust_record_and_a_clean_launch(self):
        s = text("docs/reference/release-signing.md")
        self.assertIn("env -i PATH=/usr/bin:/bin", s)
        self.assertIn("/usr/bin/bash --noprofile --norc /opt/simplysats-release/pass2-shell.sh", s)
        self.assertIn("sudo install -d -o root -g root -m 0755 /opt/simplysats-release", s)
        self.assertIn("sudo useradd -m", s)
        self.assertIn("sudo -u ss-build", s)
        self.assertIn("userdel -r ss-build", s)
        self.assertIn("lib` folders", s)
        self.assertIn("The content of the APK", s)
        self.assertIn("pass2-trust.py", s)
        self.assertIn("record", s)
        self.assertIn("llvm-strip", s)
        self.assertIn("What this protects and what it does not", s)
        self.assertIn("A process that pass 1", s)
        self.assertNotIn("before any crate code ran", s)
        self.assertNotIn("must not be writable by build code (system", s)
        self.assertNotIn("tor-toolchain-bin", s)

    def test_maintaining_points_to_the_one_list(self):
        s = text("docs/reference/maintaining.md")
        self.assertIn("release-signing.md", s)
        self.assertNotIn("push the commit and the tag by hand", s)

    def test_the_vendored_directory_is_the_only_crate_source(self):
        s = text("docs/reference/build-and-release.md")
        self.assertIn("cargo vendor --locked", s)
        self.assertNotIn("fill the cargo cache", s)
        self.assertNotIn("filled cargo cache", text("README.md"))

    def test_the_certificate_file_names_no_apk_source(self):
        self.assertNotIn("apksigner", text("releases/signing-certificate.sha256.txt"))

    def test_no_tracked_ignore_file_names_local_tooling(self):
        s = text(".gitignore").lower()
        for word in ("claud" + "e", "claud" + "e.md"):
            self.assertNotIn(word, s)


if __name__ == "__main__":
    unittest.main()
