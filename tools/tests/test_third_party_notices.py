# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
import importlib.util
import json
import os
import shutil
import tempfile
import unittest

TOOL = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "third_party_notices.py")
REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
REG = "registry+https://github.com/rust-lang/crates.io-index"


def load():
    spec = importlib.util.spec_from_file_location("third_party_notices", TOOL)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


class Notices(unittest.TestCase):
    def setUp(self):
        self.mod = load()
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d, True)
        self.crates = []

    def crate(self, name, licence, files=None, authors=("A Person <a@example.invalid>",), source=REG, deps_kind=None):
        base = os.path.join(self.d, f"{name}-1.0.0")
        os.makedirs(base, exist_ok=True)
        for fname, text in (files or {}).items():
            with open(os.path.join(base, fname), "w") as f:
                f.write(text)
        pkg = {"id": name, "name": name, "version": "1.0.0", "license": licence, "license_file": None, "authors": list(authors),
               "source": source, "manifest_path": os.path.join(base, "Cargo.toml")}
        self.crates.append((pkg, deps_kind))
        return pkg

    def meta(self):
        root = {"id": "root", "name": "root", "version": "0.1.0", "license": None, "authors": [], "source": None,
                "manifest_path": os.path.join(self.d, "Cargo.toml")}
        nodes = [{"id": "root", "deps": [{"pkg": p["id"], "dep_kinds": [{"kind": k}]} for p, k in self.crates]}]
        nodes += [{"id": p["id"], "deps": []} for p, _ in self.crates]
        return {"packages": [root] + [p for p, _ in self.crates], "resolve": {"root": "root", "nodes": nodes}}

    def run_tool(self, *extra):
        meta = os.path.join(self.d, "meta.json")
        with open(meta, "w") as f:
            json.dump(self.meta(), f)
        out = os.path.join(self.d, "out.txt")
        try:
            self.mod.main(["--repo", REPO, "--out", out, "--metadata", meta, *extra])
        except SystemExit as e:
            return e.code, out
        return 0, out

    def test_an_allowed_crate_is_listed_with_its_texts(self):
        self.crate("alpha", "MIT OR Apache-2.0", {"LICENSE-MIT": "Copyright (c) 2020 Alpha Authors\n\nMIT text\n"})
        code, out = self.run_tool()
        self.assertEqual(code, 0)
        text = open(out).read()
        self.assertIn("alpha 1.0.0 | MIT OR Apache-2.0 | MIT", text)
        self.assertIn("Copyright (c) 2020 Alpha Authors", text)
        self.assertIn("alpha 1.0.0 (LICENSE-MIT)", text)

    def test_a_licence_outside_the_allow_list_fails(self):
        self.crate("copyleft", "GPL-3.0-only", {"LICENSE": "x"})
        self.assertEqual(self.run_tool()[0], 1)

    def test_a_choice_is_taken_only_among_allowed_alternatives(self):
        self.crate("either", "GPL-3.0-only OR BSD-3-Clause", {"LICENSE": "bsd"})
        self.crate("both", "MIT AND GPL-3.0-only", {"LICENSE": "x"})
        self.assertEqual(self.run_tool()[0], 1)

    def test_a_licence_with_an_exception_is_not_assumed_allowed_but_its_alternatives_are(self):
        self.crate("llvm", "Apache-2.0 WITH LLVM-exception OR MIT", {"LICENSE": "x"})
        code, out = self.run_tool()
        self.assertEqual(code, 0)
        self.assertIn("llvm 1.0.0 | Apache-2.0 WITH LLVM-exception OR MIT | MIT", open(out).read())

    def test_mpl_is_allowed_only_for_the_named_crates(self):
        self.crate("option-ext", "MPL-2.0", {"LICENSE.txt": "mpl"})
        self.assertEqual(self.run_tool()[0], 0)
        self.crate("newcomer", "MPL-2.0", {"LICENSE.txt": "mpl"})
        self.assertEqual(self.run_tool()[0], 1)

    def test_a_crate_without_a_file_gets_the_standard_text_or_fails(self):
        self.crate("bare", "MIT OR Apache-2.0", authors=("The Project, Inc.", "Some One <s@example.invalid>"))
        code, out = self.run_tool()
        self.assertEqual(code, 0)
        text = open(out).read()
        self.assertIn("Copyright (c) The Project, Inc., Some One\n", text)
        self.assertNotIn("s@example.invalid", text)
        self.crate("odd", "BSD-3-Clause")
        self.assertEqual(self.run_tool()[0], 1)

    def test_a_crate_without_a_licence_field_or_outside_the_registry_fails(self):
        self.crate("nolic", None, {"LICENSE": "x"})
        self.assertEqual(self.run_tool()[0], 1)
        self.crates.clear()
        self.crate("pathdep", "MIT", {"LICENSE": "x"}, source=None)
        self.assertEqual(self.run_tool()[0], 1)

    def test_a_crate_from_another_registry_fails(self):
        self.crate("other", "MIT", {"LICENSE": "x"}, source="registry+https://example.invalid/index")
        self.assertEqual(self.run_tool()[0], 1)

    def test_cargo_metadata_runs_with_the_toolchain_auto_install_off(self):
        bindir = os.path.join(self.d, "bin")
        os.makedirs(bindir)
        seen = os.path.join(self.d, "seen.txt")
        with open(os.path.join(bindir, "cargo"), "w") as f:
            f.write('#!/bin/sh\necho "$RUSTUP_AUTO_INSTALL" > "%s"\necho "{}"\n' % seen)
        os.chmod(os.path.join(bindir, "cargo"), 0o755)
        saved = os.environ["PATH"]
        os.environ["PATH"] = bindir + os.pathsep + saved
        try:
            self.mod.cargo_metadata(self.d, "x86_64-linux-android")
        finally:
            os.environ["PATH"] = saved
        self.assertEqual(open(seen).read().strip(), "0")

    def test_build_and_dev_crates_are_not_shipped_and_not_checked(self):
        self.crate("buildonly", "GPL-3.0-only", {"LICENSE": "x"}, deps_kind="build")
        self.crate("devonly", "GPL-3.0-only", {"LICENSE": "x"}, deps_kind="dev")
        self.crate("real", "MIT", {"LICENSE": "mit"})
        code, out = self.run_tool()
        self.assertEqual(code, 0)
        text = open(out).read()
        self.assertIn("real 1.0.0", text)
        self.assertNotIn("buildonly", text)

    def test_nothing_found_fails_instead_of_passing(self):
        self.assertEqual(self.run_tool()[0], 1)

    def test_the_output_is_stable_and_check_mode_notices_a_stale_file(self):
        self.crate("alpha", "MIT", {"LICENSE": "mit"})
        code, out = self.run_tool()
        first = open(out).read()
        self.assertEqual(self.run_tool()[0], 0)
        self.assertEqual(open(out).read(), first)
        self.assertEqual(self.run_tool("--check")[0], 0)
        with open(out, "a") as f:
            f.write("edited\n")
        self.assertEqual(self.run_tool("--check")[0], 1)

    def test_expressions_are_read_with_brackets_and_slashes(self):
        parse, choose = self.mod.parse, self.mod.choose
        self.assertEqual(choose(parse("(MIT OR Apache-2.0) AND Unicode-3.0"), "x"), ["MIT", "Unicode-3.0"])
        self.assertEqual(choose(parse("Apache-2.0/MIT"), "x"), ["MIT"])
        self.assertEqual(choose(parse("Apache-2.0 AND ISC"), "x"), ["Apache-2.0", "ISC"])
        self.assertIsNone(choose(parse("LGPL-3.0-or-later"), "x"))
        for bad in ("", "MIT OR", "(MIT", "MIT MIT", "AND MIT"):
            with self.assertRaises(SystemExit, msg=bad):
                parse(bad)

    def test_the_committed_file_names_the_texts_it_must_carry(self):
        text = open(os.path.join(REPO, "THIRD-PARTY-NOTICES"), encoding="utf-8").read()
        for needle in ("Apache License", "Bouncy Castle Licence", "Classpath", "desugar_jdk_libs", "libyuv", "LibYuv Project Authors",
                       "The Go Authors", "Copyright 2019 The age Authors", "option-ext 0.2.0", "priority-queue 2.7.0", "Mozilla Public License"):
            self.assertIn(needle, text, needle)


if __name__ == "__main__":
    unittest.main()
