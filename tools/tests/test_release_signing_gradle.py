# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""The key-input rules of app/build.gradle.kts, run through Gradle. Opt in: SIMPLYSATS_GRADLE_TESTS=1, Gradle on PATH,
GRADLE_USER_HOME set to the offline cache, and SIMPLYSATS_VENDORED_CARGO_HOME naming a cargo home with the vendored source replacement. Uses an empty throwaway file as the keystore path; no key is ever made."""
import os
import shutil
import subprocess
import tempfile
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ENABLED = os.environ.get("SIMPLYSATS_GRADLE_TESTS") == "1" and shutil.which("gradle")
NAMES = ("SIMPLYSATS_KEYSTORE", "SIMPLYSATS_KEY_ALIAS", "SIMPLYSATS_KEYSTORE_PASSWORD", "SIMPLYSATS_KEY_PASSWORD")


@unittest.skipUnless(ENABLED, "set SIMPLYSATS_GRADLE_TESTS=1 with gradle on PATH")
class KeyInputRules(unittest.TestCase):
    def gradle(self, env_extra, *tasks):
        env = {k: v for k, v in os.environ.items() if k not in NAMES}
        if os.environ.get("SIMPLYSATS_VENDORED_CARGO_HOME"):
            env["CARGO_HOME"] = os.environ["SIMPLYSATS_VENDORED_CARGO_HOME"]
        env.update(env_extra)
        r = subprocess.run(["gradle", "--offline", "-q", *(tasks or ("help",))], cwd=ROOT, env=env, capture_output=True, text=True)
        return r.returncode, r.stdout + r.stderr

    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d, True)
        self.fake = os.path.join(self.d, "k.jks")
        open(self.fake, "w").close()
        self.props = os.path.join(ROOT, "signing.properties")
        self.assertFalse(os.path.exists(self.props))

    def tearDown(self):
        if os.path.exists(self.props):
            os.remove(self.props)

    def test_nothing_supplied_is_fine(self):
        self.assertEqual(self.gradle({})[0], 0)

    def test_a_partial_set_fails_and_names_what_is_missing(self):
        rc, out = self.gradle({"SIMPLYSATS_KEYSTORE": self.fake, "SIMPLYSATS_KEY_ALIAS": "a"})
        self.assertNotEqual(rc, 0)
        self.assertIn("incomplete", out)
        self.assertNotIn(self.fake, out)

    def test_an_empty_signing_properties_fails(self):
        open(self.props, "w").close()
        rc, out = self.gradle({})
        self.assertNotEqual(rc, 0)
        self.assertIn("holds no signing values", out)

    def test_a_missing_keystore_fails_without_printing_the_path(self):
        env = dict(zip(NAMES, (os.path.join(self.d, "absent.jks"), "a", "p1", "p2")))
        rc, out = self.gradle(env)
        self.assertNotEqual(rc, 0)
        self.assertNotIn("absent.jks", out)

    def key_env(self):
        return dict(zip(NAMES, (self.fake, "a", "p1", "p2")))

    def write_props(self):
        with open(self.props, "w") as f:
            f.write("storeFile=%s\nkeyAlias=a\nstorePassword=p1\nkeyPassword=p2\n" % self.fake)

    def assert_refused(self, env, *tasks):
        rc, out = self.gradle(env, *tasks)
        self.assertNotEqual(rc, 0, out)
        self.assertIn("runs third-party code", out)

    def test_the_unit_tests_refuse_while_the_signing_variables_are_set(self):
        self.assert_refused(self.key_env(), ":core:cleanTest", ":core:test", "--tests", "no.such.Test")

    def test_the_unit_tests_refuse_while_a_signing_file_is_present(self):
        self.write_props()
        self.assert_refused({}, ":core:cleanTest", ":core:test", "--tests", "no.such.Test")

    def test_the_rust_build_refuses_when_it_would_run_with_a_key_present(self):
        self.assert_refused(self.key_env(), ":app:buildTorShim", "--rerun-tasks")

    def test_the_rust_tests_refuse_when_they_would_run_with_a_key_present(self):
        self.write_props()
        self.assert_refused({}, ":app:cargoTestTorShim", "--rerun-tasks")

    def test_the_notices_check_refuses_with_a_key_present(self):
        self.assert_refused(self.key_env(), "checkThirdPartyNotices")

    def test_the_toolchain_check_runs_rustup_with_auto_install_off(self):
        bindir = os.path.join(self.d, "bin")
        os.makedirs(bindir)
        seen = os.path.join(self.d, "seen.txt")
        fake = os.path.join(bindir, "rustc")
        with open(fake, "w") as f:
            f.write('#!/bin/sh\necho "$RUSTUP_AUTO_INSTALL" >> "%s"\necho "rustc 0.0.0 (fake)"\n' % seen)
        os.chmod(fake, 0o755)
        env = {"PATH": bindir + os.pathsep + os.environ["PATH"], "RUSTUP_AUTO_INSTALL": "1"}
        rc, _ = self.gradle(env, "--no-daemon", ":app:checkTorToolchain", "--rerun-tasks")
        self.assertNotEqual(rc, 0)
        self.assertTrue(os.path.isfile(seen))
        self.assertEqual(set(open(seen).read().split()), {"0"})

    def fake_toolchain(self):
        """A CARGO_HOME whose bin holds fake rustc, cargo and cargo-ndk that record every call and the signing variables they saw."""
        home = os.path.join(self.d, "cargo-home")
        bindir = os.path.join(home, "bin")
        os.makedirs(bindir)
        self.seen = os.path.join(self.d, "tools-seen.txt")
        for name in ("rustc", "cargo", "cargo-ndk"):
            with open(os.path.join(bindir, name), "w") as f:
                f.write('#!/bin/sh\necho "%s $* [$SIMPLYSATS_KEYSTORE_PASSWORD]" >> "%s"\n' % (name, self.seen))
            os.chmod(os.path.join(bindir, name), 0o755)
        return home, bindir

    def keep_reports(self):
        build = os.path.join(ROOT, "app", "build")
        os.makedirs(build, exist_ok=True)
        for name in ("tor-toolchain.txt", "tor-toolchain-bin.txt"):
            path = os.path.join(build, name)
            if os.path.exists(path):
                keep = os.path.join(self.d, "kept-" + name)
                shutil.move(path, keep)
                self.addCleanup(shutil.move, keep, path)
            else:
                self.addCleanup(lambda p=path: os.path.exists(p) and os.remove(p))
        return build

    def test_the_toolchain_check_runs_no_tool_while_a_key_is_present(self):
        home, bindir = self.fake_toolchain()
        self.keep_reports()
        env = dict(self.key_env(), CARGO_HOME=home, PATH=bindir + os.pathsep + os.environ["PATH"])
        rc, out = self.gradle(env, "--no-daemon", ":app:checkTorToolchain")
        self.assertEqual(rc, 0, out)
        self.assertFalse(os.path.exists(self.seen), "a tool ran with the signing variables present")

    def test_the_notices_check_refuses_while_the_execution_history_holds_password_hashes(self):
        hist = os.path.join(ROOT, ".gradle", "0.0-test", "executionHistory")
        os.makedirs(hist)
        self.addCleanup(shutil.rmtree, os.path.join(ROOT, ".gradle", "0.0-test"), True)
        with open(os.path.join(hist, "executionHistory.bin"), "wb") as f:
            f.write(b"\x00storePasswordHash\x00")
        rc, out = self.gradle({}, "checkThirdPartyNotices")
        self.assertNotEqual(rc, 0, out)
        self.assertIn("execution history", out)
        self.assertIn("delete .gradle", out)

    def test_a_keystore_inside_the_repository_is_refused(self):
        inside = os.path.join(ROOT, "build", "k-inside.jks")
        os.makedirs(os.path.dirname(inside), exist_ok=True)
        open(inside, "w").close()
        self.addCleanup(os.remove, inside)
        rc, out = self.gradle(dict(zip(NAMES, (inside, "a", "p1", "p2"))))
        self.assertNotEqual(rc, 0)
        self.assertIn("inside the repository", out)
        self.assertNotIn("k-inside", out)

    def test_the_toolchain_check_refuses_crates_that_do_not_come_from_a_vendored_directory(self):
        home = os.path.join(self.d, "cargo-home")
        os.makedirs(home)
        rc, out = self.gradle({"CARGO_HOME": home}, "--no-daemon", ":app:checkTorToolchain", "--rerun-tasks")
        self.assertNotEqual(rc, 0)
        self.assertIn("vendored directory", out)

    def test_an_empty_private_names_file_fails_the_trace_check(self):
        empty = os.path.join(self.d, "names.txt")
        open(empty, "w").write("\n  \n")
        rc, out = self.gradle({"SIMPLYSATS_FORBIDDEN_NAMES": empty}, "checkNoDeveloperTraces")
        self.assertNotEqual(rc, 0)
        self.assertIn("empty file", out)

    def test_a_jnilibs_folder_in_the_app_is_refused(self):
        folder = os.path.join(ROOT, "app", "src", "main", "jniLibs")
        os.makedirs(folder)
        self.addCleanup(shutil.rmtree, folder, True)
        rc, out = self.gradle({})
        self.assertNotEqual(rc, 0)
        self.assertIn("jniLibs", out)


if __name__ == "__main__":
    unittest.main()
