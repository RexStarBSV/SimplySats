# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
import importlib.util
import os
import shutil
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
RUN = os.path.join(HERE, "..", "mutants", "run.py")

spec = importlib.util.spec_from_file_location("mutants_run", RUN)
run = importlib.util.module_from_spec(spec)
spec.loader.exec_module(run)


class Mutate(unittest.TestCase):
    def test_replaces_the_one_occurrence(self):
        self.assertEqual(run.mutate("a == b\nc", "a == b", "a != b"), "a != b\nc")

    def test_refuses_text_that_is_gone(self):
        with self.assertRaises(run.Stale):
            run.mutate("a == b", "a >= b", "a > b")

    def test_refuses_text_that_occurs_twice(self):
        with self.assertRaises(run.Stale):
            run.mutate("x = 1\ny = 1\n", "= 1", "= 2")

    def test_refuses_a_mutant_that_changes_nothing(self):
        with self.assertRaises(run.Stale):
            run.mutate("a", "a", "a")

    def test_unescape(self):
        self.assertEqual(run.unescape("a\\nb\\tc\\\\d\\u0000"), "a\nb\tc\\d\\u0000")


class Table(unittest.TestCase):
    def test_the_shipped_table_loads_with_unique_ids_and_selectors(self):
        rows = run.load()
        self.assertGreater(len(rows), 40)
        for m in rows:
            self.assertTrue(m.selectors, m.id)
            self.assertTrue(m.why, m.id)
            self.assertTrue(os.path.isfile(os.path.join(run.REPO, m.file)), m.id)

    def test_every_mutant_still_matches_its_file_exactly_once(self):
        for m in run.load():
            with open(os.path.join(run.REPO, m.file), encoding="utf-8") as fh:
                text = fh.read()
            self.assertNotEqual(run.mutate(text, m.find, m.replace), text, m.id)

    def test_a_declared_equivalent_has_a_reason(self):
        for m in run.load():
            if m.equivalent:
                self.assertGreater(len(m.equivalent), 40, m.id)


class Copy(unittest.TestCase):
    def test_run_one_restores_the_copy_and_never_touches_the_repo(self):
        with tempfile.TemporaryDirectory() as d:
            target = os.path.join(d, "f.kt")
            with open(target, "w") as fh:
                fh.write("val a = 1\n")
            m = run.Mutant("T1", "t", "f.kt", "val a = 1", "val a = 2", ["*.X"], "w", "")
            seen = []
            real_admit, real_gradle, real_failures = run.admit, run.gradle, run.failures
            run.admit = lambda: None
            def fake_gradle(copy, selectors, log):
                with open(os.path.join(copy, "f.kt")) as fh:
                    seen.append(fh.read())
                with open(log, "w") as fh:
                    fh.write("")
                return 1
            run.gradle = fake_gradle
            run.failures = lambda copy: [("XTest.t", "boom")]
            try:
                verdict, kills, _, _ = run.run_one(m, d)
            finally:
                run.admit, run.gradle, run.failures = real_admit, real_gradle, real_failures
            self.assertEqual(seen, ["val a = 2\n"])
            self.assertEqual(verdict, "KILLED")
            with open(target) as fh:
                self.assertEqual(fh.read(), "val a = 1\n")

    def test_a_stale_mutant_is_reported_and_not_run(self):
        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "f.kt"), "w") as fh:
                fh.write("val a = 1\n")
            m = run.Mutant("T2", "t", "f.kt", "val b = 1", "val b = 2", ["*.X"], "w", "")
            verdict, _, _, note = run.run_one(m, d)
            self.assertEqual(verdict, "STALE")


if __name__ == "__main__":
    unittest.main()
