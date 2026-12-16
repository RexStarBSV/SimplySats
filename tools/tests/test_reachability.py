# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
"""Who calls this? (tools/reachability.py, docs/reachability-register.json)

A file the app cannot reach is a file the suite calls green. The question comes from a larger wallet
project, where one afternoon of asking it found seven defects no test could have caught, each the same shape:
a thing that exists, is tested, and nothing in the product reaches.

Held here: the gate finds what the register does not excuse, the register does not rot, every reason
is specific, the entry point it starts from is the one the manifest declares, the declaration scan
really understands Kotlin's modifiers, and — the part that keeps the rest honest — the gate catches an
unreachable file when it is given one.
"""
import importlib.util
import json
import os
import pathlib
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
TOOL = os.path.join(HERE, "..", "reachability.py")
REPO = pathlib.Path(HERE).parents[1]


def load():
    spec = importlib.util.spec_from_file_location("reachability", TOOL)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


class TheGate(unittest.TestCase):
    def setUp(self):
        self.tool = load()

    def test_every_production_file_is_reachable_or_registered(self):
        found = set(self.tool.unreached())
        held = set(self.tool.register())
        unregistered = sorted(found - held)
        self.assertEqual(unregistered, [],
                         "these production files exist and nothing reachable mentions them:\n  "
                         + "\n  ".join(unregistered)
                         + "\nWire it up, delete it, or add it to docs/reachability-register.json with "
                           "the reason it is deliberately not reached.")

    def test_the_register_names_nothing_that_is_reached_now(self):
        """A ledger that only grows is a ledger nobody reads."""
        stale = sorted(set(self.tool.register()) - set(self.tool.unreached()))
        self.assertEqual(stale, [],
                         "the register excuses these and they ARE reached now; take them out:\n  "
                         + "\n  ".join(stale))

    def test_every_entry_says_why_specifically_enough_to_act_on(self):
        entries = json.loads((REPO / "docs" / "reachability-register.json").read_text(encoding="utf-8"))["entries"]
        self.assertTrue(entries, "an empty register with a passing gate checks nothing")
        for path, reason in entries.items():
            self.assertTrue((REPO / path).is_file(), "%s is registered and is not in the tree" % path)
            self.assertGreaterEqual(
                len(reason), 80,
                "%s: the reason is too short to act on later. 'unused' and 'not needed' are not reasons; "
                "say what reads it, or what would have to change for the app to." % path)


class TheEntryPoint(unittest.TestCase):
    """A gate rooted at a file that no longer runs passes and checks nothing."""

    def setUp(self):
        self.tool = load()

    def test_the_manifest_declares_the_entry_the_gate_starts_from(self):
        manifest = (REPO / "app" / "src" / "main" / "AndroidManifest.xml").read_text(encoding="utf-8")
        for entry in self.tool.ENTRY_FILES:
            self.assertIn(entry[:-3], manifest,
                          "the gate starts from %s and the manifest does not name it" % entry)

    def test_the_entry_files_are_in_the_tree(self):
        names = {p.name for p in self.tool.production_files()}
        for entry in self.tool.ENTRY_FILES:
            self.assertIn(entry, names, "%s is not among the production files" % entry)

    def test_the_source_globs_find_the_app(self):
        self.assertGreater(len(self.tool.production_files()), 100,
                           "the source globs found almost nothing; a path probably moved")


class TheDeclarationScan(unittest.TestCase):
    """The first draft knew only `class` and `interface`, so `abstract class Store<S>` and
    `sealed interface PaymentInput` were missed, and all four files it reported were fine. A missed
    declaration is not a false alarm, it is a file that then looks unreached."""

    def setUp(self):
        self.tool = load()

    def test_it_finds_declarations_whatever_they_are_spelled_with(self):
        cases = {
            "abstract class Store<S>(initial: S) {": "Store",
            "sealed interface PaymentInput {": "PaymentInput",
            "object OnDeviceFormats {": "OnDeviceFormats",
            "internal data class Row(val a: Int)": "Row",
            "enum class Level { LOW }": "Level",
            "value class Sats(val n: Long)": "Sats",
            "suspend fun fetch(): Int = 1": "fetch",
            "fun <T> only(x: T): T = x": "only",
            "const val VERSION = 3": "VERSION",
            "typealias Handler = () -> Unit": "Handler",
        }
        with tempfile.TemporaryDirectory() as tmp:
            for line, name in cases.items():
                path = pathlib.Path(tmp) / "X.kt"
                path.write_text("package p\n\n" + line + "\n", encoding="utf-8")
                self.assertIn(name, self.tool.declarations(path),
                              "the scan missed %r in %r" % (name, line))

    def test_an_indented_declaration_is_not_top_level(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "X.kt"
            path.write_text("package p\n\nobject Outer {\n    fun inner() = 1\n}\n", encoding="utf-8")
            found = self.tool.declarations(path)
            self.assertIn("Outer", found)
            self.assertNotIn("inner", found, "a member is reached through its owner, not on its own")


class CommentsAreNotMentions(unittest.TestCase):
    """A file must not be kept alive by prose that names it.

    Found 2026-12-14: the gate called wallet-core's SealV3 reached, and the only thing outside the
    file that named it was a KDoc line, "The seal image itself is rendered by [SealV3]". Nothing had
    ever rendered one. Stripping comments from the mention scan turned 3 findings into 9, six of them
    files kept alive by documentation alone.
    """

    def setUp(self):
        self.tool = load()

    def test_a_line_comment_is_not_a_mention(self):
        self.assertNotIn("SealV3", self.tool.strip_comments("// rendered by SealV3\nval x = 1\n"))

    def test_a_block_comment_is_not_a_mention(self):
        self.assertNotIn("SealV3", self.tool.strip_comments("/* see SealV3 */\nval x = 1\n"))

    def test_a_kdoc_reference_is_not_a_mention(self):
        text = "/**\n * The seal is rendered by [SealV3].\n */\nclass Inkan\n"
        stripped = self.tool.strip_comments(text)
        self.assertNotIn("SealV3", stripped)
        self.assertIn("Inkan", stripped)

    def test_nested_block_comments_are_counted(self):
        self.assertNotIn("Hidden", self.tool.strip_comments("/* a /* b Hidden */ c */ val x = 1\n"))

    def test_a_double_slash_inside_a_string_is_not_a_comment(self):
        # Stripping from it would delete real code after it and invent a finding.
        kept = self.tool.strip_comments('val url = "http://host" ; val y = Wired.run()\n')
        self.assertIn("Wired", kept)

    def test_code_survives(self):
        kept = self.tool.strip_comments("fun go() = Wired.run()  // a comment\n")
        self.assertIn("Wired", kept)
        self.assertNotIn("comment", kept)


class TheGateCatchesOne(unittest.TestCase):
    """The test that keeps the others honest: a gate nobody has seen fail is a gate nobody knows works."""

    def test_an_unreached_file_is_reported_and_a_reached_one_is_not(self):
        tool = load()
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            app = root / "app" / "src" / "main"
            core = root / "core" / "src" / "main"
            app.mkdir(parents=True)
            core.mkdir(parents=True)
            (app / "MainActivity.kt").write_text(
                "package p\n\nclass MainActivity {\n    fun go() = Wired.run()\n}\n", encoding="utf-8")
            (core / "Wired.kt").write_text("package p\n\nobject Wired {\n    fun run() = 1\n}\n",
                                           encoding="utf-8")
            (core / "Orphan.kt").write_text("package p\n\nobject Orphan {\n    fun run() = 2\n}\n",
                                            encoding="utf-8")
            tool.ROOT = root
            tool.REGISTER = root / "docs" / "reachability-register.json"
            found = tool.unreached()
        self.assertIn("core/src/main/Orphan.kt", found)
        self.assertNotIn("core/src/main/Wired.kt", found, "named by MainActivity, so it is reached")
        self.assertNotIn("app/src/main/MainActivity.kt", found, "the entry point is reached by definition")

    def test_a_file_reached_only_through_another_reached_file_is_not_a_finding(self):
        """Two hops. A screen named by a screen named by MainActivity is reachable."""
        tool = load()
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            app = root / "app" / "src" / "main"
            core = root / "core" / "src" / "main"
            app.mkdir(parents=True)
            core.mkdir(parents=True)
            (app / "MainActivity.kt").write_text(
                "package p\n\nclass MainActivity {\n    fun go() = First.run()\n}\n", encoding="utf-8")
            (core / "First.kt").write_text(
                "package p\n\nobject First {\n    fun run() = Second.run()\n}\n", encoding="utf-8")
            (core / "Second.kt").write_text("package p\n\nobject Second {\n    fun run() = 3\n}\n",
                                            encoding="utf-8")
            tool.ROOT = root
            tool.REGISTER = root / "docs" / "reachability-register.json"
            self.assertEqual(tool.unreached(), [])


def _tree(files):
    """A throwaway repo with MainActivity plus the given {relative path: text}, gate pointed at it."""
    tool = load()
    tmp = tempfile.TemporaryDirectory()
    root = pathlib.Path(tmp.name)
    files = dict(files)
    files.setdefault("app/src/main/MainActivity.kt", "package p\n\nclass MainActivity {\n    fun go() = Int.MAX_VALUE\n}\n")
    for rel, text in files.items():
        target = root / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")
    tool.ROOT = root
    tool.REGISTER = root / "docs" / "reachability-register.json"
    return tool, tmp


class TheGateIsNotFooled(unittest.TestCase):
    def test_an_extension_is_declared_by_its_name_not_its_receiver(self):
        tool, tmp = _tree({"core/src/main/Ext.kt": "package p\n\nfun Int.toSats(): Long = 1L\n"
                                                     "val Context.store: Int get() = 1\n"
                                                     "fun <T> List<T>.second(): T = this[1]\n"})
        with tmp:
            names = tool.declarations(pathlib.Path(tmp.name) / "core/src/main/Ext.kt")
            self.assertEqual(names, {"toSats", "store", "second"})
            self.assertIn("core/src/main/Ext.kt", tool.unreached(),
                          "MainActivity mentions Int, which must not keep an uncalled Int extension alive")

    def test_a_called_extension_is_reached(self):
        tool, tmp = _tree({"app/src/main/MainActivity.kt": "package p\n\nclass MainActivity {\n    fun go() = 1.toSats()\n}\n",
                           "core/src/main/Ext.kt": "package p\n\nfun Int.toSats(): Long = 1L\n"})
        with tmp:
            self.assertEqual(tool.unreached(), [])

    def test_a_string_literal_is_not_a_mention(self):
        tool, tmp = _tree({"app/src/main/MainActivity.kt": 'package p\n\nclass MainActivity {\n    val tag = "SealV3 is rendered"\n    val raw = """SealV3"""\n}\n',
                           "core/src/main/SealV3.kt": "package p\n\nobject SealV3\n"})
        with tmp:
            self.assertEqual(tool.unreached(), ["core/src/main/SealV3.kt"])

    def test_a_template_expression_in_a_string_is_a_mention(self):
        tool, tmp = _tree({"app/src/main/MainActivity.kt": 'package p\n\nclass MainActivity {\n    val a = "x ${Wired.run()} y"\n    val b = "$Other"\n}\n',
                           "core/src/main/Wired.kt": "package p\n\nobject Wired { fun run() = 1 }\n",
                           "core/src/main/Other.kt": "package p\n\nobject Other\n"})
        with tmp:
            self.assertEqual(tool.unreached(), [])

    def test_an_import_alone_is_not_a_mention_but_an_aliased_use_is(self):
        tool, tmp = _tree({"app/src/main/MainActivity.kt": "package p\n\nimport q.Idle\nimport q.Real as R\n\nclass MainActivity {\n    val r = R.go()\n}\n",
                           "core/src/main/Idle.kt": "package q\n\nobject Idle\n",
                           "core/src/main/Real.kt": "package q\n\nobject Real { fun go() = 1 }\n"})
        with tmp:
            self.assertEqual(tool.unreached(), ["core/src/main/Idle.kt"])

    def test_a_private_top_level_name_does_not_make_a_file_reached(self):
        tool, tmp = _tree({"app/src/main/MainActivity.kt": 'package p\n\nclass MainActivity {\n    private val TAG = "a"\n    fun go() = TAG\n}\n',
                           "core/src/main/Dead.kt": 'package p\n\nprivate const val TAG = "dead"\n'})
        with tmp:
            self.assertEqual(tool.unreached(), ["core/src/main/Dead.kt"])

    def test_a_checkout_under_a_build_directory_still_has_its_files(self):
        tool = load()
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp) / "build" / "checkout"
            app = root / "app" / "src" / "main"
            app.mkdir(parents=True)
            (app / "MainActivity.kt").write_text("package p\n\nclass MainActivity\n", encoding="utf-8")
            (app / "Orphan.kt").write_text("package p\n\nobject Orphan\n", encoding="utf-8")
            tool.ROOT = root
            tool.REGISTER = root / "docs" / "reachability-register.json"
            self.assertEqual(tool.unreached(), ["app/src/main/Orphan.kt"])

    def test_a_build_directory_inside_the_repo_is_still_excluded(self):
        tool, tmp = _tree({"core/src/main/build/Gen.kt": "package p\n\nobject Gen\n"})
        with tmp:
            self.assertEqual([p.name for p in tool.production_files()], ["MainActivity.kt"])

    def test_no_entry_file_is_an_error_not_a_pass(self):
        tool = load()
        with tempfile.TemporaryDirectory() as tmp:
            tool.ROOT = pathlib.Path(tmp)
            with self.assertRaises(SystemExit):
                tool.unreached()


if __name__ == "__main__":
    unittest.main()
