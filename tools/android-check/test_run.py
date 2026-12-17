import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, call, patch

import run

PASS = "INSTRUMENTATION_RESULT: result=PASS\nINSTRUMENTATION_CODE: -1\n"
APK = Path("test.apk")


class DeviceCheckTest(unittest.TestCase):
    def setUp(self):
        quiet = patch("builtins.print")
        quiet.start()
        self.addCleanup(quiet.stop)

    def test_temporary_install_uses_no_replace_flag_and_is_removed(self):
        adb = Mock(side_effect=["device", "", "Success\n", PASS, "Success\n"])
        run.run_test(adb, APK)
        self.assertEqual([
            call("get-state"),
            call("shell", "pm", "list", "packages", "-u", run.PACKAGE),
            call("install", "--no-streaming", "-t", str(APK)),
            call("shell", "am", "instrument", "-w", run.PACKAGE + "/.Smoke"),
            call("uninstall", run.PACKAGE),
        ], adb.call_args_list)

    def test_do_not_touch_an_existing_install_or_unavailable_device(self):
        for replies in (["offline"], ["device", "package:" + run.PACKAGE]):
            with self.subTest(replies=replies):
                adb = Mock(side_effect=replies)
                with self.assertRaises(RuntimeError):
                    run.run_test(adb, APK)
                self.assertEqual(len(replies), adb.call_count)

    def test_never_uninstall_after_rejected_installation(self):
        adb = Mock(side_effect=["device", "", "Failure"])
        with self.assertRaisesRegex(RuntimeError, "installation"):
            run.run_test(adb, APK)
        self.assertEqual(3, adb.call_count)

    def test_failed_or_interrupted_instrumentation_is_cleaned_up(self):
        for response in ("INSTRUMENTATION_CODE: -1", "INSTRUMENTATION_RESULT: result=PASS",
                         "INSTRUMENTATION_CODE: 0", TimeoutError()):
            with self.subTest(response=response):
                adb = Mock(side_effect=["device", "", "Success", response, "Success"])
                with self.assertRaises((RuntimeError, TimeoutError)):
                    run.run_test(adb, APK)
                adb.assert_called_with("uninstall", run.PACKAGE)

    def test_report_cleanup_failure(self):
        adb = Mock(side_effect=["device", "", "Success", PASS, "Failure"])
        with self.assertRaisesRegex(RuntimeError, "could not remove"):
            run.run_test(adb, APK)

    def test_chapter_path_and_capture_use_one_relative_key(self):
        key = "/novel/42/chapter-11?service=web"
        args = run.parse_args(["en/wtrlab", "--serial", "device", "--chapter-path", key,
                               "--capture-selector", "#chapter-11 p"])
        self.assertEqual(key, args.chapter_path)
        self.assertEqual("#chapter-11 p", args.capture_selector)

    def test_invalid_direct_chapter_options_are_rejected_before_install(self):
        for options in (["--capture-selector", "p"], ["--chapter-path", "/c", "--chapter", "3"],
                        ["--chapter-path", "/c", "--cover"], ["--chapter-path", "/c", "--path", "/book"],
                        ["--chapter-path", "/c", "--capture-selector", "  "],
                        ["--chapter-path", "https://elsewhere.example/c"], ["--chapter-path", "//elsewhere"],
                        ["--chapter-path", "/../c"], ["--chapter-path", "/\\elsewhere"]):
            with self.subTest(options=options), patch("sys.stderr"), self.assertRaises(SystemExit):
                run.parse_args(["en/wtrlab", "--serial", "device", *options])

    def test_select_built_variant_and_reject_an_apk_outside_it(self):
        with tempfile.TemporaryDirectory() as temp, patch.object(run, "ROOT", Path(temp)):
            output = Path(temp) / "sources/multisrc/family/build/outputs/apk/book-en/release"
            output.mkdir(parents=True)
            metadata = output / "output-metadata.json"
            apk = output / "book.apk"
            apk.touch()
            metadata.write_text(json.dumps({"elements": [{"outputFile": apk.name}]}))
            self.assertEqual(apk.resolve(), run.extension("multisrc/family", "book-en"))
            with self.assertRaises(ValueError):
                run.extension("multisrc/family", None)
            other = output.parent / "outside.apk"
            other.touch()
            metadata.write_text(json.dumps({"elements": [{"outputFile": "../outside.apk"}]}))
            with self.assertRaises(ValueError):
                run.extension("multisrc/family", "book-en")
