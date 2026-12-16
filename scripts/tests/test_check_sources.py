import contextlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import check_sources as checks


class SourceSelectionTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for folder in ["en/one", "ar/two", "multisrc/family", "multisrc/family/child"]:
            module = self.root / folder
            module.mkdir(parents=True)
            (module / "build.gradle.kts").touch()
        (self.root / "en/no-build").mkdir()
        self.keys = checks.modules(self.root)

    def test_matrix_counts_top_level_builds_once(self):
        self.assertEqual(["ar/two", "en/one", "multisrc/family"], self.keys)
        with patch.object(checks, "modules", return_value=self.keys), \
                patch.object(sys, "argv", ["check_sources.py", "--matrix", "2"]), \
                contextlib.redirect_stdout(io.StringIO()) as out:
            self.assertEqual(0, checks.main())
        self.assertEqual({"chunk": [0, 1]}, json.loads(out.getvalue()))

    def test_module_paths_match_settings(self):
        self.assertEqual(":extensions:individual:en:one", checks.project("en/one"))
        self.assertEqual(":extensions:multisrc:family", checks.project("multisrc/family"))

    def test_flavor_tests_and_shared_readers_are_detected(self):
        flavor = self.root / "multisrc/family/src/testSite-en/kotlin"
        flavor.mkdir(parents=True)
        (flavor / "SiteTest.kt").touch()
        with patch.object(checks, "SOURCES", self.root):
            self.assertTrue(checks.has_tests("multisrc/family"))
            self.assertFalse(checks.has_tests("en/one"))
        known = ["en/novelbuddy", "en/novelfullme"]
        self.assertEqual(known, checks.affected(["sources/en/novelbuddy/main/shared.kt"], known))

    def test_changed_ignores_deleted_sources_and_deduplicates_family(self):
        paths = ["sources/en/gone/file", "sources/multisrc/family/child/src/Reader.kt",
                 "sources/multisrc/family/main/src/Base.kt", "README.md"]
        self.assertEqual(["multisrc/family"], checks.affected(paths, self.keys))
        self.assertEqual(self.keys, checks.affected(["extensions/test/Fixture.kt"], self.keys))

    def test_unknown_source_and_unbounded_live_run_fail_before_gradle(self):
        for args in [["en/missing"], ["--all", "--live"], ["multisrc/family", "--live"]]:
            with self.subTest(args=args), patch.object(checks, "modules", return_value=self.keys), \
                    patch.object(checks, "has_tests", return_value=True), \
                    patch.object(sys, "argv", ["check_sources.py"] + args), \
                    contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                checks.main()

    def test_empty_and_skipped_reports_are_not_successes(self):
        result = self.root / "en/one/build/test-results/testEnDebugUnitTest"
        result.mkdir(parents=True)
        xml = result / "TEST-reader.xml"
        with patch.object(checks, "SOURCES", self.root), contextlib.redirect_stdout(io.StringIO()):
            self.assertFalse(checks.report("en/one"))
            xml.write_text("<testsuite><testcase><skipped/></testcase></testsuite>")
            self.assertFalse(checks.report("en/one"))
            xml.write_text("<testsuite><testcase/></testsuite>")
            self.assertTrue(checks.report("en/one"))
            self.assertFalse(checks.report("en/one", "Another"))
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertFalse(checks.report("en/one", live=True))
            xml.write_text('<testsuite><testcase classname="ireader.test.SourceSmokeTest"/></testsuite>')
            self.assertTrue(checks.report("en/one", live=True))
