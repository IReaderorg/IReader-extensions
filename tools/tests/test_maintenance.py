import contextlib
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import ireader
import ireader_versions
import maintenance as ops


def target(flavor="house-en"):
    return {"key": f"multisrc/family/{flavor}", "name": "House", "sourceDir": "house",
            "version": "2.3", "registeredId": "9007199254740993", "lang": "en", "packageName": "ireader.house.en"}


class MaintenanceTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.registry = self.root / "targets.json"
        self.registry.write_text(json.dumps([target()]))
        (self.root / "not-working-source.json").write_text('{"sources":["HOUSE"]}')
        self.enterContext(patch.multiple(ops, ROOT=self.root, REGISTRY=self.registry))
        self.enterContext(patch.object(ops.check_sources, "modules", return_value=["multisrc/family"]))

    def test_cached_index_preserves_ids_and_marks_disabled_sources(self):
        result = ops.inventory("HoUsE")
        self.assertEqual(1, result["total"])
        self.assertFalse(result["items"][0]["enabled"])
        self.assertEqual("9007199254740993", result["items"][0]["id"])
        self.assertEqual([], ops.inventory("missing")["items"])

    def test_partial_registry_does_not_hide_modules(self):
        with patch.object(ops.check_sources, "modules", return_value=["en/one", "multisrc/family"]):
            self.assertFalse(ops.registry())
            self.assertEqual("en/one", ops.inventory(limit=1)["items"][0]["module"])

    def test_unknown_inputs_never_reach_gradle(self):
        with patch.object(ops, "run") as run:
            for key, flavor in [("../root", None), ("multisrc/family", "-Ptask"), ("multisrc/family", "a&b")]:
                with self.subTest(module=key, flavor=flavor), self.assertRaises(ValueError):
                    ops.check(key, flavor)
            with self.assertRaises(ValueError):
                ops.check("multisrc/family", query="query")
            run.assert_not_called()

    def test_ambiguous_or_abbreviated_variants_are_rejected(self):
        targets = [target(), target("hill-en")]
        for value in [None, "h", "house"]:
            with self.assertRaisesRegex(ValueError, "house-en"):
                ops.select(targets, "multisrc/family", value)
        self.assertEqual(target(), ops.select(targets, "multisrc/family", "house-en"))
        self.registry.write_text(json.dumps([target(), target()]))
        with self.assertRaises(ops.CheckError):
            ops.registry()

    def test_one_variant_only_and_no_stale_report_for_missing_tests(self):
        output = "> Task :extensions:multisrc:family:testHouse-enDebugUnitTest NO-SOURCE\n"
        with patch.object(ops, "prepare", return_value=[target()]), \
                patch.object(ops, "verify_target", return_value={"ok": True}), \
                patch.object(ops.check_sources, "test_counts") as counts, \
                patch.object(ops, "run", return_value=output) as run:
            result = ops.check("multisrc/family", "house-en", test=True)
            counts.assert_not_called()
            self.assertIn("No fixtures", result["tests"])
            command = run.call_args.args[0]
            self.assertIn("-PsourceModules=multisrc/family", command)
            self.assertIn("-PsourceSmoke=false", command)
            self.assertIn("-PgeneratedIntegrationTests=false", command)
            self.assertIn(":extensions:multisrc:family:assembleHouse-enRelease", command)
            self.assertIn(":extensions:multisrc:family:packageHouse-enReleaseDesktop", command)
            self.assertNotIn("install", command)

    def test_skipped_and_missing_live_tests_fail(self):
        with patch.object(ops, "prepare", return_value=[target()]), \
                patch.object(ops, "verify_target", return_value={"ok": True}), \
                patch.object(ops, "run", return_value="") as run, \
                patch.object(ops.check_sources, "test_counts") as counts:
            counts.return_value = {"passed": 0, "failed": 0, "skipped": 1, "live": 0}
            with self.assertRaises(ops.CheckError):
                ops.check("multisrc/family", test=True)
            counts.return_value = {"passed": 2, "failed": 0, "skipped": 0, "live": 0}
            with self.assertRaises(ops.CheckError):
                ops.check("multisrc/family", test=True, live=True, query="A&B")
            self.assertNotIn("A&B", run.call_args.args[0])
            self.assertEqual("A&B", run.call_args.kwargs["extra"]["ORG_GRADLE_PROJECT_sourceQuery"])

    def test_metadata_selects_only_matching_release(self):
        folder = self.root / "sources/multisrc/family/build/outputs/apk/house-en/release"
        folder.mkdir(parents=True)
        meta = {"applicationId": "ireader.house.en", "variantName": "house-enRelease",
                "elements": [{"outputFile": "house.apk", "versionName": "2.3", "versionCode": 3}]}
        file = folder / "output-metadata.json"
        file.write_text(json.dumps(meta))
        apk, jar, entry = ops.artifact_pair(target())
        self.assertEqual(folder / "house.apk", apk)
        self.assertEqual("house-enRelease", jar.parent.name)
        self.assertEqual("9007199254740993", entry["id"])
        with self.assertRaises(ops.CheckError):
            ops.artifact_pair(dict(target(), version="2.2"))
        meta["elements"][0]["outputFile"] = "../old.apk"
        file.write_text(json.dumps(meta))
        with self.assertRaises(ops.CheckError):
            ops.artifact_pair(target())

    def test_reject_missing_jar_before_running_loaders(self):
        (self.root / "apk").mkdir()
        (self.root / "jar").mkdir()
        (self.root / "index.min.json").write_text('[{"id": 1, "apk": "book.apk", "pkg": "ireader.book"}]')
        with ZipFile(self.root / "apk/book.apk", "w") as archive:
            archive.writestr("AndroidManifest.xml", "manifest")
            archive.writestr("classes.dex", "dex")
        with patch.object(ops, "run") as run:
            with self.assertRaisesRegex(ops.CheckError, "matching desktop JAR"):
                ops.verify_catalog(self.root)
            run.assert_not_called()
            with ZipFile(self.root / "jar/book.jar", "w") as archive:
                archive.writestr("tachiyomix/extension/Extension.class", "class")
            self.assertTrue(ops.verify_catalog(self.root, "emulator-1234")["android"])
            self.assertEqual(2, run.call_count)

    def test_doctor_catches_version_drift(self):
        with patch.object(ireader_versions, "environment", return_value={"PATH": ""}), \
                patch.object(ireader_versions, "settings", side_effect=[
                    {"jvm": "21", "compileSdk": "37", "compileSdkMinor": "1", "sourceApi": "1"},
                    {"jvm": "21", "compileSdk": "37", "compileSdkMinor": "1", "sourceApi": "2"}]):
            result = ops.diagnose(self.root, self.root / "app")
            self.assertFalse(result["ok"])
            self.assertEqual({"sourceApi": {"extensions": "1", "app": "2"}}, result["differences"])

    def test_gradle_does_not_inherit_mcp_stdio(self):
        with patch.object(ops, "environment", return_value={}), \
                patch.object(ops.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, "ok")) as run:
            self.assertEqual("ok", ops.run(["gradle"]))
            self.assertEqual(subprocess.DEVNULL, run.call_args.kwargs["stdin"])
            self.assertEqual(subprocess.PIPE, run.call_args.kwargs["stdout"])

    def test_log_excerpt_is_bounded_and_redacted(self):
        error = subprocess.CompletedProcess(["gradle"], 1, stdout="Authorization: secret\n" + "X" * 6000)
        with patch.object(ops, "environment", return_value={}), \
                patch.object(ops.subprocess, "run", return_value=error), \
                self.assertRaises(ops.CheckError) as result:
            ops.run(["gradle"])
        self.assertNotIn("secret", str(result.exception))
        self.assertLess(len(str(result.exception)), 3600)

    def test_live_android_never_runs_a_second_live_jvm_test(self):
        with patch.object(ops, "check", return_value={"target": target()["key"], "ok": True}) as check, \
                patch.object(ops, "run") as run, contextlib.redirect_stdout(io.StringIO()):
            result = ireader.main(["test", "multisrc/family", "--live", "--serial", "emulator-1234", "--browser"])
            self.assertEqual(0, result)
            check.assert_called_once_with("multisrc/family", None, test=True)
            self.assertIn("--browser", run.call_args.args[0])
            self.assertIn("emulator-1234", run.call_args.args[0])


if __name__ == "__main__":
    unittest.main()
