# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
import hashlib
import os
import shutil
import subprocess
import tempfile
import unittest
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
TOOLS = os.path.join(ROOT, "tools")
GIT_ENV = dict(os.environ, GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_SYSTEM=os.devnull, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@example.invalid",
               GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@example.invalid")


def put(path, text, mode=None, binary=False):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb" if binary else "w") as f:
        f.write(text)
    if mode:
        os.chmod(path, mode)


class Pass2Shell(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.tmp, True)
        t = self.tmp
        self.zip = os.path.join(t, "gradle-8.7-bin.zip")
        with zipfile.ZipFile(self.zip, "w") as z:
            info = zipfile.ZipInfo("gradle-8.7/bin/gradle")
            info.external_attr = 0o755 << 16
            z.writestr(info, "#!/bin/sh\n")
        pin = hashlib.sha256(open(self.zip, "rb").read()).hexdigest()
        self.clone = os.path.join(t, "clone")
        put(os.path.join(self.clone, "gradle/wrapper/gradle-wrapper.properties"), "distributionSha256Sum=%s\n" % pin)
        put(os.path.join(self.clone, "app/build.gradle.kts"), "// build\n")
        put(os.path.join(self.clone, "gradlew"), "#!/bin/sh\n", 0o755)
        for args in (("init", "-q", "-b", "main"), ("add", "-A"), ("commit", "-q", "-m", "x"), ("tag", "1.0.0")):
            subprocess.run(["git", *args], cwd=self.clone, env=GIT_ENV, check=True, capture_output=True)
        self.old = os.path.join(t, "old-gradle")
        put(os.path.join(self.old, "caches/modules-2/files/a.jar"), "a")
        put(os.path.join(self.old, "init.d/evil.gradle"), "x")
        put(os.path.join(self.old, "wrapper/dists/gradle-8.7/lib/x.jar"), "x")
        self.java = os.path.join(t, "jdk")
        put(os.path.join(self.java, "bin/java"), "#!/bin/sh\n", 0o755)
        put(os.path.join(self.java, "lib/modules"), "m")
        self.sdk = os.path.join(t, "sdk")
        self.ndk = os.path.join(self.sdk, "ndk", "27")
        self.strip = os.path.join(self.ndk, "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip")
        put(self.strip, "#!/bin/sh\n", 0o755)
        put(os.path.join(self.ndk, "toolchains/llvm/prebuilt/linux-x86_64/lib/libz.so.1"), "z")
        self.cargo = os.path.join(t, "cargo")
        self.rustup = os.path.join(t, "rustup")
        os.makedirs(os.path.join(self.cargo, "bin"))
        os.makedirs(self.rustup)
        self.trusted = os.path.join(t, "trusted")
        os.makedirs(self.trusted)
        for n in ("pass2-shell.sh", "pass2-trust.py"):
            shutil.copy(os.path.join(TOOLS, n), self.trusted)
        self.record = os.path.join(t, "owner", "record.txt")
        os.makedirs(os.path.dirname(self.record))
        os.chmod(self.trusted, 0o755)
        os.chmod(os.path.dirname(self.record), 0o755)
        for n in ("pass2-shell.sh", "pass2-trust.py"):
            os.chmod(os.path.join(self.trusted, n), 0o755)
        r = self.helper("record", "--out", self.record, "--repo", self.clone, "--ref", "1.0.0", "--java-home", self.java, "--android-home", self.sdk,
                        "--ndk-home", self.ndk, "--cargo-home", self.cargo, "--rustup-home", self.rustup, "--gradle-zip", self.zip, "--tools-dir", self.trusted)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.fresh = os.path.join(t, "fresh")

    def helper(self, *args):
        return subprocess.run(["/usr/bin/python3", "-I", os.path.join(self.trusted, "pass2-trust.py"), *args], capture_output=True, text=True)

    def launch(self, env=None, record=None, fresh=None, cmd=("sh", "-c", "env"), direct=False, anchor=True):
        env = dict({"PATH": "/usr/bin:/bin"} if env is None else env)
        if anchor is True:
            env["PASS2_ANCHOR_UID"] = str(os.getuid())
        elif anchor:
            env["PASS2_ANCHOR_UID"] = str(anchor)
        script = os.path.join(self.trusted, "pass2-shell.sh")
        args = [record or self.record, self.clone, self.zip, self.old, fresh or self.fresh, "--", *cmd]
        argv = [script, *args] if direct else ["/usr/bin/env", "-i", *[f"{k}={v}" for k, v in env.items()], "/usr/bin/bash", "--noprofile", "--norc", script, *args]
        return subprocess.run(argv, env=env if direct else {}, capture_output=True, text=True)

    def refused(self, part, **kw):
        r = self.launch(**kw)
        self.assertNotEqual(r.returncode, 0, r.stdout)
        self.assertIn(part, r.stderr)
        self.assertFalse(os.path.exists(os.path.join(self.fresh, "dist")), "the new folder was filled before the refusal")

    def test_a_clean_environment_with_everything_checked(self):
        r = self.launch(env={"PATH": "/usr/bin:/bin", "TERM": "xterm", "SIMPLYSATS_KEYSTORE_PASSWORD": "x"})
        self.assertEqual(r.returncode, 0, r.stderr)
        env = dict(line.split("=", 1) for line in r.stdout.splitlines() if "=" in line)
        self.assertEqual(env["HOME"], os.path.join(self.fresh, "home"))
        self.assertEqual(env["TMPDIR"], os.path.join(self.fresh, "tmp"))
        self.assertEqual(env["GRADLE_USER_HOME"], os.path.join(self.fresh, "gradle-home"))
        self.assertEqual((env["CARGO_HOME"], env["RUSTUP_HOME"], env["JAVA_HOME"], env["ANDROID_NDK_HOME"]), (self.cargo, self.rustup, self.java, self.ndk))
        self.assertNotIn("SIMPLYSATS_KEYSTORE_PASSWORD", env)
        self.assertEqual(env["PATH"].split(os.pathsep), [os.path.join(self.fresh, "dist", "gradle-8.7", "bin"), os.path.join(self.java, "bin"), "/usr/bin", "/bin"])
        for gone in ("init.d", "wrapper"):
            self.assertFalse(os.path.exists(os.path.join(self.fresh, "gradle-home", gone)))
        self.assertTrue(os.path.isfile(os.path.join(self.fresh, "gradle-home/caches/modules-2/files/a.jar")))

    def test_the_shebang_is_absolute_and_a_planted_bash_on_path_does_not_run(self):
        for n in ("pass2-shell.sh", "publish-snapshot.sh"):
            self.assertEqual(open(os.path.join(TOOLS, n)).readline().strip(), "#!/bin/bash")
        planted = os.path.join(self.tmp, "planted")
        mark = os.path.join(self.tmp, "mark")
        put(os.path.join(planted, "bash"), "#!/bin/sh\ntouch %s\n" % mark, 0o755)
        r = self.launch(env={"PATH": planted + ":/usr/bin:/bin"}, direct=True)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertFalse(os.path.exists(mark))

    def test_a_changed_or_added_jdk_file_is_refused(self):
        put(os.path.join(self.java, "lib/modules"), "changed")
        self.refused("java_tree_sha256")

    def test_an_added_jdk_file_is_refused(self):
        put(os.path.join(self.java, "bin/extra"), "x")
        self.refused("java_tree_sha256")

    def test_a_planted_or_changed_ndk_lib_file_is_refused(self):
        lib = os.path.join(self.ndk, "toolchains/llvm/prebuilt/linux-x86_64/lib")
        put(os.path.join(lib, "libgcc_s.so.1"), "planted")
        self.refused("ndk_lib_tree_sha256")
        os.remove(os.path.join(lib, "libgcc_s.so.1"))
        put(os.path.join(lib, "libz.so.1"), "changed")
        self.refused("ndk_lib_tree_sha256")

    def test_the_record_and_tools_must_be_root_owned(self):
        r = self.launch(anchor=os.getuid() + 12345)  # an owner nobody here has: also holds when the tests run as root
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("is not owned by uid", r.stderr)
        self.assertFalse(os.path.exists(os.path.join(self.fresh, "dist")))

    def test_a_group_writable_tools_folder_is_refused(self):
        os.chmod(self.trusted, 0o775)
        self.refused("can be written by group or others")

    def test_the_real_check_refuses_a_group_writable_parent_and_a_foreign_owner(self):
        # the helper without the test layout flag: the way pass2-shell runs it in a real ceremony
        trust = os.path.join(self.trusted, "pass2-trust.py")
        def anchor(uid):
            return subprocess.run(["/usr/bin/python3", "-I", trust, "check-anchor", "--clone", self.clone, "--uid", str(uid), self.record],
                                  capture_output=True, text=True)
        self.assertNotEqual(anchor(os.getuid() + 12345).returncode, 0)
        parent = os.path.join(self.tmp, "owner")
        os.chmod(parent, 0o777)
        r = anchor(os.getuid())
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("refused", r.stderr)

    def test_the_tests_pass_wherever_the_repository_is_checked_out(self):
        # the layout above the fixture (this temp folder) is not judged in test layout, so a foreign-owned or group-writable parent does not matter
        os.chmod(self.tmp, 0o777)
        self.addCleanup(os.chmod, self.tmp, 0o700)
        self.assertEqual(self.launch().returncode, 0)

    def test_a_record_or_tools_inside_the_clone_are_refused(self):
        inside = os.path.join(self.clone, "trusted")
        shutil.copytree(self.trusted, inside)
        script = os.path.join(inside, "pass2-shell.sh")
        r = subprocess.run(["/usr/bin/env", "-i", "PATH=/usr/bin:/bin", "PASS2_ANCHOR_UID=%d" % os.getuid(), "/usr/bin/bash", "--noprofile", "--norc", script,
                            self.record, self.clone, self.zip, self.old, self.fresh, "--", "env"], capture_output=True, text=True)
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("lies inside the clone", r.stderr)

    def test_the_project_checksum_cache_is_removed_before_pass_2(self):
        put(os.path.join(self.clone, ".gradle/8.7/checksums/sha256-checksums.bin"), "x")
        put(os.path.join(self.clone, ".gradle/8.7/executionHistory/executionHistory.bin"), "x")
        self.assertEqual(self.launch().returncode, 0)
        self.assertFalse(os.path.exists(os.path.join(self.clone, ".gradle/8.7/checksums")))
        self.assertTrue(os.path.exists(os.path.join(self.clone, ".gradle/8.7/executionHistory/executionHistory.bin")))

    def test_a_record_with_a_repeated_key_is_refused(self):
        dup = os.path.join(self.tmp, "owner", "dup.txt")
        with open(self.record) as f, open(dup, "w") as g:
            g.write(f.read() + "java_home=/elsewhere\n")
        os.chmod(dup, 0o644)
        self.refused("names java_home twice", record=dup)

    def test_a_changed_ndk_strip_is_refused(self):
        put(self.strip, "#!/bin/sh\necho planted\n", 0o755)
        self.refused("ndk_bin_tree_sha256")

    def test_a_swapped_gradle_zip_is_refused(self):
        with zipfile.ZipFile(self.zip, "w") as z:
            z.writestr("gradle-8.7/bin/gradle", "evil")
        self.refused("gradle_zip_sha256")

    def test_a_changed_script_or_helper_copy_is_refused(self):
        with open(os.path.join(self.trusted, "pass2-trust.py"), "a") as f:
            f.write("# x\n")
        self.refused("pass2-trust.py is not the one")

    def test_a_changed_tracked_file_of_the_clone_is_refused_including_the_pin(self):
        put(os.path.join(self.clone, "gradle/wrapper/gradle-wrapper.properties"), "distributionSha256Sum=%s\n" % ("0" * 64))
        self.refused("differs from the tagged tree")

    def test_an_untracked_file_outside_the_build_folders_is_refused(self):
        for rel in ("local.properties", "buildSrc/build.gradle.kts", "tools/zipfile.py", "app/src/x.kt"):
            put(os.path.join(self.clone, rel), "x")
            self.refused("differs from the tagged tree")
            os.remove(os.path.join(self.clone, rel))

    def test_build_output_folders_are_not_part_of_the_check(self):
        put(os.path.join(self.clone, "app/build/outputs/x.apk"), "x")
        put(os.path.join(self.clone, ".gradle/8.7/x.bin"), "x")
        put(os.path.join(self.clone, "tools/__pycache__/x.pyc"), "x")
        self.assertEqual(self.launch().returncode, 0)

    def test_an_executable_bit_change_is_refused(self):
        os.chmod(os.path.join(self.clone, "gradlew"), 0o644)
        self.refused("differs from the tagged tree")

    def test_a_loader_or_option_variable_is_refused(self):
        for name in ("BASH_ENV", "LD_PRELOAD", "GRADLE_OPTS", "JAVA_TOOL_OPTIONS", "JAVA_OPTS", "ORG_GRADLE_PROJECT_x"):
            self.refused(name.split("_x")[0] if name.startswith("ORG") else name, env={"PATH": "/usr/bin:/bin", name: "/tmp/x"}) \
                if name.startswith("ORG") is False else self.refused("ORG_GRADLE_PROJECT", env={"PATH": "/usr/bin:/bin", name: "/tmp/x"})

    def test_an_exported_shell_function_is_refused(self):
        r = self.launch(env={"PATH": "/usr/bin:/bin", "BASH_FUNC_cp%%": "() { echo hi; }"})
        self.assertNotEqual(r.returncode, 0)

    def test_a_missing_record_is_refused(self):
        self.refused("is not a file", record=os.path.join(self.tmp, "none.txt"))

    def test_a_folder_inside_the_clone_is_refused_and_leaves_nothing(self):
        inside = os.path.join(self.clone, "p2")
        r = self.launch(fresh=inside)
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("inside the old Gradle home or the clone", r.stderr)
        self.assertFalse(os.path.exists(inside))

    def test_a_non_empty_folder_is_refused(self):
        put(os.path.join(self.fresh, "x"), "x")
        self.assertNotEqual(self.launch().returncode, 0)

    def test_a_record_is_never_overwritten(self):
        r = self.helper("record", "--out", self.record, "--repo", self.clone, "--ref", "1.0.0", "--java-home", self.java, "--android-home", self.sdk,
                        "--ndk-home", self.ndk, "--cargo-home", self.cargo, "--rustup-home", self.rustup, "--gradle-zip", self.zip, "--tools-dir", self.trusted)
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("never overwritten", r.stderr)


if __name__ == "__main__":
    unittest.main()
