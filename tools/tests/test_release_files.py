# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
import hashlib
import importlib.util
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

from apkfixtures import make_zip, sign, write

TOOL = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "release-files.py")
CERT = "ab" * 32
UNI, EMU = "simplysats-universal.apk", "simplysats-emulator-x86_64.apk"


def seal_meta(name, digest):
    anchor = hashlib.sha256(b"inkan/v1\0" + bytes([4]) + b"code" + digest.encode()).hexdigest()
    return {"file": name, "sha256": digest, "kind": "code", "anchor": anchor, "code": "ik1" + anchor, "short_code": "ik1" + anchor[:16]}


def sha(path):
    with open(path, "rb") as f:
        return hashlib.sha256(f.read()).hexdigest()


class ReleaseFiles(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d, True)
        self.repo = os.path.join(self.d, "repo")
        os.makedirs(os.path.join(self.repo, "app"))
        with open(os.path.join(self.repo, "app/build.gradle.kts"), "w") as f:
            f.write('versionCode = 7\nversionName = "1.2.3"\n')
        os.makedirs(os.path.join(self.repo, "releases"))
        write(os.path.join(self.repo, "releases", "version-codes.txt"), b"# codes\n1.2.2 6\n1.2.3 7\n")
        self.pin_file = os.path.join(self.repo, "releases", "signing-certificate.sha256.txt")
        self.set_pin("# comment\n" + CERT + "\n")
        self.desugar = write(os.path.join(self.d, "desugar.tar.gz"), b"source archive")
        os.makedirs(os.path.join(self.repo, "gradle"))
        write(os.path.join(self.repo, "gradle", "desugar-source.sha256"), (sha(self.desugar) + "\n").encode())
        subprocess.run(["git", "-C", self.repo, "init", "-q"], check=True)
        with open(os.path.join(self.repo, ".git", "info", "exclude"), "w") as f:
            f.write("build/\n.gradle/\n")
        os.makedirs(os.path.join(self.repo, "app", "build"))
        write(os.path.join(self.repo, "app", "build", "tor-toolchain.txt"),
              b"rustc 1.97.1 (abc 2026-01-01)\ncargo-ndk 4.1.2\nndk 27.3.13750724\ncrates: vendored (Cargo.lock sha256 aa)\ngradle 8.7\n")
        self.commit_all("x")
        subprocess.run(["git", "-C", self.repo, "tag", "-a", "1.2.3", "-m", "t"], check=True,
                       env=dict(os.environ, GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@t"))
        self.bin = os.path.join(self.d, "bin")
        os.makedirs(self.bin)
        self.stub(CERT, CERT)
        self.version = "1.2.3"
        self.revision = self.head()
        self.apks = os.path.join(self.d, "apks")
        os.makedirs(self.apks)
        self.uni = self.make(UNI, b"uni")
        self.emu = self.make(EMU, b"emu")

    def commit_all(self, msg):
        for c in (["add", "-A"], ["-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", msg]):
            subprocess.run(["git", "-C", self.repo, *c], check=True)

    def head(self):
        return subprocess.run(["git", "-C", self.repo, "rev-parse", "HEAD"], capture_output=True, text=True, check=True).stdout.strip()

    def set_pin(self, text):
        write(self.pin_file, text.encode())

    def stub(self, cert_uni, cert_emu):
        script = (
            "#!/bin/sh\n"
            'case "$3" in *emulator*) c=%s;; *) c=%s;; esac\n'
            'echo "Verifies"; echo "Signer #1 certificate SHA-256 digest: $c"\n' % (cert_emu, cert_uni)
        )
        p = os.path.join(self.bin, "apksigner")
        write(p, script.encode())
        os.chmod(p, 0o755)
        aapt = os.path.join(self.bin, "aapt2")
        write(aapt, b"#!/bin/sh\ncat \"$(dirname \"$0\")/badging.txt\"\n")
        os.chmod(aapt, 0o755)
        self.badging("1.2.3")

    def badging(self, version):
        write(os.path.join(self.bin, "badging.txt"),
              ("package: name='x.y' versionCode='1' versionName='%s' platformBuildVersionName='14'\n" % version).encode())

    def make(self, name, payload, seal_hash=None, revision=None):
        vcs = 'repositories {\n  system: GIT\n  revision: "%s"\n}\n' % (revision or self.revision)
        p = write(os.path.join(self.apks, name), sign(make_zip([("a", payload), ("META-INF/version-control-info.textproto", vcs)])))
        write(p + ".inkan.json", json.dumps(seal_meta(name, seal_hash or sha(p))).encode())
        write(p + ".inkan.png", b"png" + payload)
        return p

    def run_tool(self, *extra, out=None):
        out = out or os.path.join(self.d, "out")
        env = dict(os.environ, PATH=self.bin + os.pathsep + os.environ["PATH"])
        r = subprocess.run(
            [sys.executable, TOOL, "--root", self.repo, "--universal", self.uni, "--emulator", self.emu, "--out", out,
             "--desugar-source", self.desugar, *extra],
            capture_output=True, text=True, env=env)
        return r, out

    def test_writes_sums_cert_and_prints_tag_without_v(self):
        r, out = self.run_tool()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("tag (exactly, no v prefix): 1.2.3", r.stdout)
        self.assertIn(CERT, r.stdout)
        sums = open(os.path.join(out, "SHA256SUMS")).read()
        for n in (UNI, UNI + ".inkan.json", UNI + ".inkan.png", EMU, EMU + ".inkan.json", EMU + ".inkan.png", "signing-certificate.sha256.txt"):
            self.assertRegex(sums, r"(?m)^[0-9a-f]{64}  " + re.escape(n) + "$")
            self.assertTrue(os.path.isfile(os.path.join(out, n)))
        self.assertEqual(open(os.path.join(out, "signing-certificate.sha256.txt")).read().strip(), CERT)
        self.assertIn("(emulators only)", open(os.path.join(out, "RELEASE.txt")).read())

    def test_refuses_a_release_whose_version_line_is_missing_or_not_last(self):
        for text in (b"1.2.2 6\n", b"1.2.3 7\n1.2.4 8\n", b"1.2.3 6\n"):
            write(os.path.join(self.repo, "releases", "version-codes.txt"), text)
            self.commit_all("v")
            self.revision = self.head()
            subprocess.run(["git", "-C", self.repo, "tag", "-f", "-a", "1.2.3", "-m", "t"], check=True,
                           env=dict(os.environ, GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@t"))
            self.uni = self.make(UNI, b"uni")
            self.emu = self.make(EMU, b"emu")
            r, _ = self.run_tool()
            self.assertEqual(r.returncode, 1, text)
            self.assertIn("version-codes.txt", r.stderr)

    def test_lists_release_txt_and_the_desugar_archive_with_the_assets(self):
        r, out = self.run_tool()
        self.assertEqual(r.returncode, 0, r.stderr)
        assets = r.stdout.split("release assets", 1)[1]
        self.assertIn("  RELEASE.txt", assets)
        self.assertIn("  desugar_jdk_libs-2.0.4-source.tar.gz", assets)
        self.assertEqual(sha(os.path.join(out, "desugar_jdk_libs-2.0.4-source.tar.gz")), sha(self.desugar))
        self.assertNotIn("desugar", open(os.path.join(out, "SHA256SUMS")).read())

    def test_refuses_a_wrong_or_missing_desugar_archive(self):
        write(self.desugar, b"another archive")
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("desugar-source.sha256", r.stderr)
        r, _ = self.run_tool("--desugar-source", os.path.join(self.d, "absent.tar.gz"))
        self.assertEqual(r.returncode, 1)

    def test_records_do_not_take_the_desugar_archive(self):
        r, out = self.run_tool("--records-into", self.repo)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertFalse(os.path.exists(os.path.join(self.repo, "releases", "1.2.3", "desugar_jdk_libs-2.0.4-source.tar.gz")))
        self.assertTrue(os.path.isfile(os.path.join(self.repo, "releases", "1.2.3", "RELEASE.txt")))

    def test_release_txt_names_the_build_record_and_labels_the_verify_tools(self):
        r, out = self.run_tool()
        self.assertEqual(r.returncode, 0, r.stderr)
        release = open(os.path.join(out, "RELEASE.txt")).read()
        self.assertIn("crates: vendored (Cargo.lock sha256 aa)", release)
        self.assertIn("gradle 8.7", release)
        self.assertIn("apksigner (used to verify):", release)

    def test_refuses_without_a_build_record_naming_the_crate_source(self):
        os.remove(os.path.join(self.repo, "app", "build", "tor-toolchain.txt"))
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("tor-toolchain.txt", r.stderr)

    def test_refuses_while_signing_properties_or_a_signing_variable_exists(self):
        write(os.path.join(self.repo, "signing.properties"), b"storeFile=x\n")
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("signing.properties", r.stderr)
        os.remove(os.path.join(self.repo, "signing.properties"))
        env_saved = os.environ.get("SIMPLYSATS_KEY_ALIAS")
        os.environ["SIMPLYSATS_KEY_ALIAS"] = "a"
        try:
            r, _ = self.run_tool()
        finally:
            os.environ.pop("SIMPLYSATS_KEY_ALIAS") if env_saved is None else os.environ.update(SIMPLYSATS_KEY_ALIAS=env_saved)
        self.assertEqual(r.returncode, 1)
        self.assertIn("SIMPLYSATS_KEY_ALIAS", r.stderr)

    def test_refuses_a_keystore_or_another_ignored_file_in_the_checkout(self):
        with open(os.path.join(self.repo, ".git", "info", "exclude"), "a") as f:
            f.write("*.jks\nextra/\n")
        write(os.path.join(self.repo, "release.jks"), b"k")
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("keystore", r.stderr)
        os.remove(os.path.join(self.repo, "release.jks"))
        os.makedirs(os.path.join(self.repo, "extra"))
        write(os.path.join(self.repo, "extra", "libextra.so"), b"x")
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("extra/", r.stderr)

    def test_unpinned_is_refused_while_a_pin_is_filled(self):
        r, _ = self.run_tool("--unpinned")
        self.assertEqual(r.returncode, 1)
        self.assertIn("--unpinned", r.stderr)

    def test_an_unpinned_rehearsal_says_so_in_release_txt(self):
        self.set_pin("# no value\n")
        self.commit_all("y")
        subprocess.run(["git", "-C", self.repo, "tag", "-f", "-a", "1.2.3", "-m", "t"], check=True,
                       env=dict(os.environ, GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@t"))
        self.revision = self.head()
        self.uni = self.make(UNI, b"uni")
        self.emu = self.make(EMU, b"emu")
        r, out = self.run_tool("--unpinned")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("pinned: no", open(os.path.join(out, "RELEASE.txt")).read())

    def test_refuses_an_unsigned_name(self):
        self.uni = write(os.path.join(self.apks, "simplysats-universal-unsigned.apk"), make_zip([("a", b"x")]))
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("unsigned", r.stderr)

    def test_refuses_a_file_without_a_signing_block(self):
        self.uni = write(os.path.join(self.apks, UNI), make_zip([("a", b"x")]))
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("no signing block", r.stderr)

    def test_refuses_a_stale_sidecar(self):
        self.uni = self.make(UNI, b"uni", seal_hash="0" * 64)
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("seal sidecar does not match", r.stderr)

    def test_refuses_two_different_certificates(self):
        self.stub(CERT, "cd" * 32)
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("different certificates", r.stderr)

    def test_refuses_a_dirty_tree(self):
        write(os.path.join(self.repo, "stray.txt"), b"x")
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("not clean", r.stderr)

    def test_clears_its_own_old_output_but_refuses_a_foreign_folder(self):
        r, out = self.run_tool()
        write(os.path.join(out, "stale.apk"), b"old")
        r, out = self.run_tool(out=out)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertFalse(os.path.exists(os.path.join(out, "stale.apk")))
        foreign = os.path.join(self.d, "foreign")
        os.makedirs(foreign)
        write(os.path.join(foreign, "mine.txt"), b"x")
        r, _ = self.run_tool(out=foreign)
        self.assertEqual(r.returncode, 1)
        self.assertTrue(os.path.exists(os.path.join(foreign, "mine.txt")))

    def test_records_copies_only_the_allow_list_byte_identical(self):
        work = os.path.join(self.d, "work")
        os.makedirs(work)
        r, out = self.run_tool("--records-into", work)
        self.assertEqual(r.returncode, 0, r.stderr)
        dest = os.path.join(work, "releases", "1.2.3")
        want = sorted(n for n in os.listdir(out) if not n.endswith(".apk") and not n.endswith(".tar.gz"))
        self.assertEqual(sorted(os.listdir(dest)), want)
        self.assertEqual(len(want), 7)
        for n in want:
            self.assertEqual(sha(os.path.join(dest, n)), sha(os.path.join(out, n)))
        for line in open(os.path.join(dest, "SHA256SUMS")):
            d, n = line.rstrip("\n").split("  ")
            if not n.endswith(".apk"):
                self.assertEqual(sha(os.path.join(dest, n)), d)
        self.assertEqual(os.listdir(os.path.join(work, "releases")), ["1.2.3"])
        self.assertIn("git -C " + work, r.stdout)
        self.assertIn("add releases/1.2.3", r.stdout)
        self.assertEqual(sorted(os.listdir(os.path.join(self.repo, "releases"))), ["signing-certificate.sha256.txt", "version-codes.txt"])
        self.assertEqual(subprocess.run(["git", "-C", self.repo, "status", "--porcelain"], capture_output=True, text=True).stdout, "")

    def test_records_refuses_an_existing_folder_and_keeps_it(self):
        work = os.path.join(self.d, "work")
        keep = os.path.join(work, "releases", "1.2.3", "mine.txt")
        os.makedirs(os.path.dirname(keep))
        write(keep, b"x")
        r, _ = self.run_tool("--records-into", work)
        self.assertEqual(r.returncode, 1)
        self.assertIn("already exists", r.stderr)
        self.assertEqual(open(keep, "rb").read(), b"x")
        self.assertEqual(os.listdir(os.path.dirname(keep)), ["mine.txt"])

    def test_no_records_flag_writes_no_release_folder(self):
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(sorted(os.listdir(os.path.join(self.repo, "releases"))), ["signing-certificate.sha256.txt", "version-codes.txt"])

    def test_copy_records_refuses_apks_foreign_files_and_bad_versions(self):
        spec = importlib.util.spec_from_file_location("release_files", TOOL)
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        out = os.path.join(self.d, "o")
        os.makedirs(out)
        for n in ("SHA256SUMS", "a.apk", "notes.txt", "x.inkan.json"):
            write(os.path.join(out, n), b"x")
        cases = [("1.0.0", ["a.apk"]), ("1.0.0", ["notes.txt"]), ("v1.0.0", ["x.inkan.json"]),
                 ("../x", ["x.inkan.json"]), ("1/../..", ["x.inkan.json"]), ("..", ["x.inkan.json"]), ("", ["x.inkan.json"])]
        for ver, names in cases:
            with self.assertRaises(SystemExit, msg=(ver, names)):
                mod.copy_records(self.repo, out, ver, names)
        self.assertEqual(sorted(os.listdir(os.path.join(self.repo, "releases"))), ["signing-certificate.sha256.txt", "version-codes.txt"])

    def test_copy_records_removes_its_folder_when_a_copy_does_not_match_the_sums(self):
        spec = importlib.util.spec_from_file_location("release_files", TOOL)
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        out = os.path.join(self.d, "o2")
        os.makedirs(out)
        write(os.path.join(out, "x.inkan.json"), b"x")
        write(os.path.join(out, "SHA256SUMS"), b"0" * 64 + b"  x.inkan.json\n")
        with self.assertRaises(SystemExit):
            mod.copy_records(self.repo, out, "1.0.0", ["SHA256SUMS", "x.inkan.json"])
        self.assertFalse(os.path.exists(os.path.join(self.repo, "releases", "1.0.0")))

    def test_prints_the_seal_codes_and_records_the_tools(self):
        r, out = self.run_tool()
        self.assertEqual(r.returncode, 0, r.stderr)
        code = seal_meta(UNI, sha(self.uni))["code"]
        self.assertIn(code, r.stdout)
        self.assertIn("a label only", r.stdout)
        release = open(os.path.join(out, "RELEASE.txt")).read()
        self.assertIn("seal code: " + code, release)
        self.assertIn("tools:\n  rustc: ", release)
        self.assertIn("  android ndk: ", release)

    def test_refuses_a_seal_sidecar_whose_codes_are_not_the_apks(self):
        meta = seal_meta(UNI, sha(self.uni))
        meta["code"] = "ik1" + "0" * 64
        write(self.uni + ".inkan.json", json.dumps(meta).encode())
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("seal codes", r.stderr)

    def test_refuses_a_certificate_other_than_the_pinned_one(self):
        self.set_pin("cd" * 32 + "\n")
        self.commit_all("pin")
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("not the pinned one", r.stderr)

    def test_refuses_while_nothing_is_pinned_unless_told(self):
        self.set_pin("# nothing yet\n")
        self.commit_all("unpinned")
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("holds no certificate yet", r.stderr)
        self.assertIn("KEYSTORE", r.stderr)
        self.assertNotIn(CERT, r.stderr)
        self.revision = self.head()
        subprocess.run(["git", "-C", self.repo, "tag", "-f", "-a", "1.2.3", "-m", "t"], check=True, capture_output=True,
                       env=dict(os.environ, GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@t"))
        self.uni = self.make(UNI, b"uni")
        self.emu = self.make(EMU, b"emu")
        r, out = self.run_tool("--unpinned")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("pinned: no", open(os.path.join(out, "RELEASE.txt")).read())

    def test_unpinned_cannot_write_records_into_a_repository(self):
        self.set_pin("# nothing yet\n")
        self.commit_all("unpinned")
        r, _ = self.run_tool("--unpinned", "--records-into", self.repo)
        self.assertEqual(r.returncode, 1)
        self.assertIn("--unpinned and --records-into", r.stderr)
        self.assertFalse(os.path.exists(os.path.join(self.repo, "releases", "1.2.3")))

    def test_a_pinned_run_does_not_say_unpinned(self):
        r, out = self.run_tool()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertNotIn("pinned: no", open(os.path.join(out, "RELEASE.txt")).read())

    def test_refuses_a_malformed_pin_and_a_missing_pin_file(self):
        self.set_pin("abc\n")
        self.commit_all("bad")
        self.assertIn("64 lower-case hex", self.run_tool()[0].stderr)
        os.remove(self.pin_file)
        self.commit_all("gone")
        self.assertIn("is missing", self.run_tool()[0].stderr)

    def test_refuses_when_an_earlier_release_record_names_another_certificate(self):
        old = os.path.join(self.repo, "releases", "1.0.0", "signing-certificate.sha256.txt")
        os.makedirs(os.path.dirname(old))
        write(old, b"cd" * 32 + b"\n")
        self.commit_all("old record")
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("earlier release record", r.stderr)

    def test_refuses_apks_built_before_the_last_commit(self):
        self.commit_all("after the build")
        subprocess.run(["git", "-C", self.repo, "tag", "-f", "-a", "1.2.3", "-m", "t"], check=True, capture_output=True,
                       env=dict(os.environ, GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@t"))
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("not from HEAD", r.stderr)

    def test_refuses_apks_without_the_commit_entry(self):
        write(self.uni, sign(make_zip([("a", b"uni")])))
        write(self.uni + ".inkan.json", json.dumps(seal_meta(UNI, sha(self.uni))).encode())
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("version-control-info", r.stderr)

    def test_refuses_an_apk_that_says_another_version(self):
        self.badging("9.9.9")
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("says version '9.9.9'", r.stderr)

    def test_refuses_when_the_tag_is_missing_or_elsewhere(self):
        subprocess.run(["git", "-C", self.repo, "tag", "-d", "1.2.3"], check=True, capture_output=True)
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("does not exist", r.stderr)
        self.commit_all("later")
        subprocess.run(["git", "-C", self.repo, "tag", "-a", "1.2.3", "-m", "t", "HEAD~1"], check=True, capture_output=True,
                       env=dict(os.environ, GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@t"))
        self.uni = self.make(UNI, b"uni", revision=self.head())
        self.emu = self.make(EMU, b"emu", revision=self.head())
        r, _ = self.run_tool()
        self.assertEqual(r.returncode, 1)
        self.assertIn("points at", r.stderr)

    def test_the_tool_versions_are_read_with_the_toolchain_auto_install_off(self):
        spec = importlib.util.spec_from_file_location("release_files", TOOL)
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        os.makedirs(os.path.join(self.d, "root", "tor-shim"))
        seen = os.path.join(self.d, "seen.txt")
        write(os.path.join(self.bin, "rustc"), ('#!/bin/sh\necho "$RUSTUP_AUTO_INSTALL" > "%s"\necho rustc 1.97.1\n' % seen).encode())
        os.chmod(os.path.join(self.bin, "rustc"), 0o755)
        saved = os.environ["PATH"]
        os.environ["PATH"] = self.bin + os.pathsep + saved
        try:
            versions = dict(mod.tool_versions(os.path.join(self.d, "root"), "apksigner", "aapt2"))
        finally:
            os.environ["PATH"] = saved
        self.assertEqual(versions["rustc"], "rustc 1.97.1")
        self.assertEqual(open(seen).read().strip(), "0")

    def test_picks_build_tools_by_version_number(self):
        spec = importlib.util.spec_from_file_location("release_files", TOOL)
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        sdk = os.path.join(self.d, "sdk")
        for v in ("9.0.0", "35.0.0", "34.0.0"):
            os.makedirs(os.path.join(sdk, "build-tools", v))
            write(os.path.join(sdk, "build-tools", v, "apksigner"), b"")
        saved = dict(os.environ)
        try:
            os.environ["PATH"] = ""
            os.environ["ANDROID_HOME"] = sdk
            self.assertIn(os.path.join("35.0.0", "apksigner"), mod.find_apksigner())
        finally:
            os.environ.clear()
            os.environ.update(saved)


if __name__ == "__main__":
    unittest.main()
