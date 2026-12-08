# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
import os
import shutil
import subprocess
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "..", "publish-snapshot.sh")
ENV = dict(os.environ, GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_SYSTEM=os.devnull,
           GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@example.invalid", GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@example.invalid")


def git(cwd, *args):
    subprocess.run(["git", *args], cwd=cwd, env=ENV, check=True, capture_output=True)


class Gate(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.src = os.path.join(self.tmp, "src")
        self.dst = os.path.join(self.tmp, "dst")
        os.makedirs(os.path.join(self.src, "tools"))
        os.makedirs(os.path.join(self.src, "app"))
        shutil.copy(SCRIPT, os.path.join(self.src, "tools", "publish-snapshot.sh"))
        self.write("app/build.gradle.kts", 'versionName = "1.0.0"\n')
        self.write("README.md", "plain text\n")
        os.makedirs(os.path.join(self.src, "releases"))
        self.write("releases/signing-certificate.sha256.txt", "# pin\n" + "ab" * 32 + "\n")
        os.makedirs(self.dst)
        git(self.dst, "init", "-q", "-b", "main")
        self.names = os.path.join(self.tmp, "names.txt")
        with open(self.names, "w") as fh:
            fh.write("zzprivate\n\n")

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)

    def write(self, rel, text):
        with open(os.path.join(self.src, rel), "w") as fh:
            fh.write(text)

    def run_script(self, names="default", version="1.0.0", when=None, extra=()):
        git(self.src, "init", "-q") if not os.path.isdir(os.path.join(self.src, ".git")) else None
        git(self.src, "add", "-A")
        env = dict(ENV, GIT_COMMITTER_DATE=when) if when else ENV
        subprocess.run(["git", "commit", "-q", "--allow-empty", "-m", "x"], cwd=self.src, env=env, check=True, capture_output=True)
        env = dict(ENV)
        env.pop("SIMPLYSATS_FORBIDDEN_NAMES", None)
        if names == "default":
            env["SIMPLYSATS_FORBIDDEN_NAMES"] = self.names
        elif names is not None:
            env["SIMPLYSATS_FORBIDDEN_NAMES"] = names
        return subprocess.run(["bash", os.path.join(self.src, "tools", "publish-snapshot.sh"), *extra, version, self.dst],
                              cwd=self.src, env=env, capture_output=True, text=True)

    def test_a_clean_tree_is_published(self):
        r = self.run_script()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("1.0.0", subprocess.run(["git", "tag"], cwd=self.dst, capture_output=True, text=True).stdout)

    def test_a_developer_path_is_refused_and_not_printed(self):
        self.write("docs.md", "see " + "/ho" + "me/someone/notes\n")
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("docs.md:1", r.stderr)
        self.assertNotIn("someone", r.stderr)

    def test_a_process_word_from_the_names_file_is_refused(self):
        with open(self.names, "a") as fh:
            fh.write("\\bhandov" + "er\\b\n")
        self.write("notes.txt", "fine\n" + "see Hand" + "over.md\n")
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("notes.txt:2", r.stderr)

    def test_a_private_name_is_refused_and_not_printed(self):
        self.write("page.md", "this holds ZZPrivate in the text\n")
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("page.md:1", r.stderr)
        self.assertNotIn("zzprivate", (r.stderr + r.stdout).lower())

    def test_a_private_name_in_a_file_name_is_refused(self):
        self.write("zzprivate.txt", "clean\n")
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0)

    def test_no_names_file_is_refused(self):
        self.assertNotEqual(self.run_script(names=None).returncode, 0)
        self.assertNotEqual(self.run_script(names=os.path.join(self.tmp, "missing.txt")).returncode, 0)

    def test_an_empty_names_file_is_refused(self):
        open(self.names, "w").close()
        self.assertNotEqual(self.run_script().returncode, 0)

    def test_untracked_and_ignored_files_of_the_clone_survive_a_second_snapshot(self):
        self.write(".gitignore", "signing.properties\n*.jks\n")
        self.assertEqual(self.run_script().returncode, 0)
        for name in ("signing.properties", "release.jks"):
            with open(os.path.join(self.dst, name), "w") as fh:
                fh.write("secret " + name)
        self.write("app/build.gradle.kts", 'versionName = "1.0.1"\n')
        self.write("README.md", "changed\n")
        r = self.run_script(version="1.0.1")
        self.assertEqual(r.returncode, 0, r.stderr)
        for name in ("signing.properties", "release.jks"):
            self.assertEqual(open(os.path.join(self.dst, name)).read(), "secret " + name)

    def test_a_file_removed_from_the_source_is_removed_from_the_clone(self):
        self.write("old.txt", "x\n")
        self.assertEqual(self.run_script().returncode, 0)
        os.remove(os.path.join(self.src, "old.txt"))
        self.write("app/build.gradle.kts", 'versionName = "1.0.1"\n')
        self.assertEqual(self.run_script(version="1.0.1").returncode, 0)
        self.assertFalse(os.path.exists(os.path.join(self.dst, "old.txt")))

    def test_commit_and_tag_are_in_utc_at_a_fixed_time_of_day(self):
        r = self.run_script(when="2026-03-04T22:15:30-0600")
        self.assertEqual(r.returncode, 0, r.stderr)
        for fmt, ref in (("%ad%n%cd", "HEAD"), ("%ad", "1.0.0")):
            out = subprocess.run(["git", "log", "-1", "--date=iso-strict", "--format=" + fmt, ref], cwd=self.dst,
                                 env=dict(ENV, TZ="America/Denver"), capture_output=True, text=True).stdout.replace("+00:00", "Z").split()
            self.assertEqual(out, ["2026-03-05T00:00:00Z"] * len(out))
        tagger = subprocess.run(["git", "for-each-ref", "--format=%(taggerdate:iso-strict)", "refs/tags/1.0.0"], cwd=self.dst,
                                env=dict(ENV, TZ="America/Denver"), capture_output=True, text=True).stdout.strip()
        self.assertEqual(tagger.replace("+00:00", "Z"), "2026-03-05T00:00:00Z")

    def test_a_tracked_file_that_an_ignore_rule_hides_is_refused_before_any_commit(self):
        self.write(".gitignore", "hidden.txt\n")
        self.write("hidden.txt", "tracked anyway\n")
        git(self.src, "init", "-q")
        git(self.src, "add", "-f", "hidden.txt")
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("not exactly the tracked files", r.stderr)
        self.assertEqual(subprocess.run(["git", "status", "--porcelain"], cwd=self.dst, capture_output=True, text=True).stdout, "")
        self.assertFalse(os.path.exists(os.path.join(self.dst, "README.md")))
        self.assertIn("not exactly the tracked files", self.run_script().stderr)
        self.assertEqual(subprocess.run(["git", "tag"], cwd=self.dst, capture_output=True, text=True).stdout, "")
        self.assertEqual(subprocess.run(["git", "status", "--porcelain"], cwd=self.dst, capture_output=True, text=True).stdout.count("A "), 0)

    def test_a_fill_in_marker_in_the_readme_or_a_release_note_is_refused(self):
        for rel, text in (("README.md", "date [to confirm]\n"), ("docs/release-notes/1.0.0.md", "hash [fill in]\n")):
            os.makedirs(os.path.join(self.src, "docs", "release-notes"), exist_ok=True)
            self.write(rel, text)
            r = self.run_script()
            self.assertNotEqual(r.returncode, 0, rel)
            self.assertIn(rel + ":1", r.stderr)
            self.write(rel, "clean\n")
        self.assertEqual(self.run_script().returncode, 0)

    def test_a_git_grep_error_in_the_marker_scan_refuses_the_run(self):
        real = shutil.which("git")
        bindir = os.path.join(self.tmp, "fakebin")
        os.makedirs(bindir)
        wrapper = os.path.join(bindir, "git")
        with open(wrapper, "w") as fh:
            fh.write('#!/bin/sh\ncase "$1 $*" in "grep "*"to confirm"*) exit 2;; esac\nexec %s "$@"\n' % real)
        os.chmod(wrapper, 0o755)
        git(self.src, "init", "-q")
        self.write("README.md", "date [to confirm]\n")
        git(self.src, "add", "-A")
        subprocess.run(["git", "commit", "-q", "-m", "x"], cwd=self.src, env=ENV, check=True, capture_output=True)
        env = dict(ENV, SIMPLYSATS_FORBIDDEN_NAMES=self.names, PATH=bindir + os.pathsep + os.environ["PATH"])
        r = subprocess.run(["bash", os.path.join(self.src, "tools", "publish-snapshot.sh"), "1.0.0", self.dst],
                           cwd=self.src, env=env, capture_output=True, text=True)
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("git grep failed", r.stderr)

    def test_an_untagged_ancestor_in_the_clone_is_refused(self):
        git(self.dst, "commit", "-q", "--allow-empty", "-m", "old working snapshot")
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("not a tagged release", r.stderr)
        self.assertEqual(subprocess.run(["git", "tag"], cwd=self.dst, capture_output=True, text=True).stdout, "")

    def test_a_tagged_ancestor_is_accepted_and_an_untagged_one_after_it_is_not(self):
        self.assertEqual(self.run_script().returncode, 0)
        git(self.dst, "commit", "-q", "--allow-empty", "-m", "stray")
        self.write("app/build.gradle.kts", 'versionName = "1.0.1"\n')
        self.assertNotEqual(self.run_script(version="1.0.1").returncode, 0)

    def test_orphan_starts_a_history_of_one_commit_over_an_untagged_clone(self):
        git(self.dst, "commit", "-q", "--allow-empty", "-m", "old working snapshot")
        r = self.run_script(extra=["--orphan"])
        self.assertEqual(r.returncode, 0, r.stderr)
        count = subprocess.run(["git", "rev-list", "--count", "HEAD"], cwd=self.dst, capture_output=True, text=True).stdout.strip()
        self.assertEqual(count, "1")
        self.assertIn("1.0.0", subprocess.run(["git", "tag"], cwd=self.dst, capture_output=True, text=True).stdout)

    def test_a_trace_in_a_tagged_ancestor_tree_is_refused(self):
        self.assertEqual(self.run_script().returncode, 0)
        with open(os.path.join(self.dst, "old.txt"), "w") as fh:
            fh.write("see " + "/ho" + "me/x\n")
        git(self.dst, "add", "-A")
        git(self.dst, "commit", "-q", "-m", "tagged but dirty")
        git(self.dst, "tag", "-a", "0.9.0", "-m", "x")
        self.write("app/build.gradle.kts", 'versionName = "1.0.1"\n')
        r = self.run_script(version="1.0.1")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("ancestor", r.stderr)

    def test_a_lower_case_word_from_the_names_file_is_refused(self):
        with open(self.names, "w") as fh:
            fh.write("\\bzzword\\b\n")
        self.write("a.txt", "has ZzWord here\n")
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("a.txt:1", r.stderr)
        self.write("a.txt", "has zzword here\n")
        self.assertNotEqual(self.run_script().returncode, 0)

    def test_the_public_script_holds_no_process_word(self):
        with open(SCRIPT) as fh:
            text = fh.read().lower().replace("[", "").replace("]", "")
        for word in ("claud" + "e", "opu" + "s", "anthropi" + "c", "t4" + "80", "handov" + "er"):
            self.assertNotIn(word, text)

    def test_a_names_file_with_a_byte_order_mark_still_catches_its_first_name(self):
        with open(self.names, "wb") as fh:
            fh.write(b"\xef\xbb\xbfzzfirst\r\nzzsecond\r\n")
        self.write("a.txt", "has zzfirst here\n")
        self.assertNotEqual(self.run_script().returncode, 0)

    def test_an_empty_certificate_pin_is_refused_unless_rehearsal(self):
        self.write("releases/signing-certificate.sha256.txt", "# no value yet\n")
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("certificate", r.stderr)
        r = self.run_script(extra=["--rehearsal"])
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("REHEARSAL", r.stdout)

    def refused_with(self, stderr_part):
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0, r.stdout)
        self.assertIn(stderr_part, r.stderr)
        self.assertEqual(subprocess.run(["git", "tag"], cwd=self.dst, capture_output=True, text=True).stdout, "")

    def test_a_tracked_keystore_or_signing_file_is_refused_by_name(self):
        for name in ("release.jks", "app/my.keystore", "keystore.properties", "signing.properties", "k/x.p12"):
            os.makedirs(os.path.dirname(os.path.join(self.src, name)), exist_ok=True)
            self.write(name, "x\n")
            self.refused_with("key or signing file")
            git(self.src, "rm", "-q", "-f", "--", name)
            git(self.src, "commit", "-q", "-m", "rm")

    def test_a_renamed_java_key_store_is_refused_by_its_first_bytes(self):
        with open(os.path.join(self.src, "assets.bin"), "wb") as fh:
            fh.write(bytes.fromhex("feedfeed") + b"\x00" * 40)
        self.refused_with("Java key store")

    def test_a_private_key_in_a_text_file_is_refused(self):
        self.write("notes.txt", "x\n-----BEGIN " + "RSA PRIVATE " + "KEY-----\nabc\n")
        self.refused_with("private key")

    def test_the_one_test_certificate_is_allowed(self):
        os.makedirs(os.path.join(self.src, "core/src/test/resources/tls"))
        with open(os.path.join(self.src, "core/src/test/resources/tls/test-server.p12"), "wb") as fh:
            fh.write(b"\x30\x82\x01\x00")
        self.assertEqual(self.run_script().returncode, 0)

    def test_an_indented_line_of_the_names_file_still_matches(self):
        with open(self.names, "w") as fh:
            fh.write("   zzprivate\n")
        self.write("README.md", "has zzprivate in it\n")
        self.assertNotEqual(self.run_script().returncode, 0)

    def test_the_scan_reads_the_committed_file_not_the_worktree(self):
        self.write("a.txt", "see " + "/ho" + "me/x\n")
        git(self.src, "init", "-q")
        git(self.src, "add", "-A")
        git(self.src, "commit", "-q", "-m", "with trace")
        git(self.src, "update-index", "--assume-unchanged", "a.txt")
        self.write("a.txt", "clean\n")
        r = self.run_script()
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("developer path", r.stderr)

    def test_the_published_identity_wins_over_the_environment(self):
        self.assertEqual(self.run_script().returncode, 0)
        out = subprocess.run(["git", "log", "-1", "--format=%an %ae %cn %ce"], cwd=self.dst, capture_output=True, text=True).stdout.strip()
        self.assertEqual(out, "RexStarBSV RexStarBSV@protonmail.com RexStarBSV RexStarBSV@protonmail.com")

    def test_the_printed_push_names_head_main_and_is_atomic(self):
        r = self.run_script()
        self.assertIn("push --atomic origin HEAD:main 1.0.0", r.stdout)

    def test_an_orphan_push_names_the_orphan_branch(self):
        r = self.run_script(extra=["--orphan"])
        self.assertIn("push --atomic origin orphan-1.0.0:main 1.0.0", r.stdout)

    def test_a_snapshot_after_an_orphan_release_is_refused_off_main(self):
        self.assertEqual(self.run_script(extra=["--orphan"]).returncode, 0)
        self.write("app/build.gradle.kts", 'versionName = "1.0.1"\n')
        r = self.run_script(version="1.0.1")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("not main", r.stderr)
        self.assertEqual(subprocess.run(["git", "tag"], cwd=self.dst, capture_output=True, text=True).stdout.split(), ["1.0.0"])

    def test_a_rehearsal_prints_no_push_command(self):
        r = self.run_script(extra=["--rehearsal"])
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertNotIn("push", r.stdout)


    def test_a_large_tracked_binary_does_not_stop_the_gate(self):
        with open(os.path.join(self.src, "big.bin"), "wb") as fh:
            fh.write(b"\x7fELF" + os.urandom(4 * 1024 * 1024))
        r = self.run_script()
        self.assertEqual(r.returncode, 0, r.stderr)

    def test_a_tracked_pkcs12_by_content_or_a_pem_block_is_refused(self):
        with open(os.path.join(self.src, "keys.bin"), "wb") as fh:
            fh.write(bytes.fromhex("30820a4c020103") + b"\x00" * 40)
        self.refused_with("PKCS12")
        os.remove(os.path.join(self.src, "keys.bin"))
        with open(os.path.join(self.src, "blob.dat"), "wb") as fh:
            fh.write(b"-----BEGIN CERTIFICATE-----\n\x00\x01")
        self.refused_with("PEM block")

    def test_a_pgp_private_key_block_is_refused(self):
        self.write("k.txt", "x\n-----BEGIN " + "PGP PRIVATE " + "KEY BLOCK-----\nabc\n")
        self.refused_with("private key")

    def test_the_real_tree_passes_the_gate(self):
        root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        clone = os.path.join(self.tmp, "real")
        subprocess.run(["git", "clone", "-q", "--no-hardlinks", root, clone], env=ENV, check=True, capture_output=True)
        real_names = os.path.join(self.tmp, "real-names.txt")
        with open(real_names, "w") as fh:
            fh.write("qqnomatch" + "xyz\n")
        version = [ln for ln in open(os.path.join(clone, "app/build.gradle.kts")) if "versionName =" in ln][0].split('"')[1]
        r = subprocess.run(["bash", os.path.join(clone, "tools", "publish-snapshot.sh"), "--rehearsal", version, self.dst],
                           cwd=clone, env=dict(ENV, SIMPLYSATS_FORBIDDEN_NAMES=real_names), capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("snapshot " + version, r.stdout)


if __name__ == "__main__":
    unittest.main()
