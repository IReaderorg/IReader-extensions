import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))
from source_generator import generate, generate_id


class SourceGeneratorTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.output = Path(temp.name) / "sources"

    def test_each_template_has_a_matching_build_and_offline_test(self):
        for kind in ("html", "json", "madara"):
            name = "Book" + kind.title()
            package = name.lower()
            with self.subTest(kind=kind):
                module = generate(self.output, name, "example.org/", "ar", kind, nsfw=True)
                self.assertEqual(self.output / "ar" / package, module)
                build = (module / "build.gradle.kts").read_text()
                self.assertIn('libVersion = "2"', build)
                self.assertIn("nsfw = true", build)
                self.assertEqual(kind == "madara", "sources/multisrc/madara/main/src" in build)
                source = (module / f"main/src/ireader/{package}/{name}.kt").read_text()
                self.assertIn('"https://example.org"', source)
                test = (module / f"src/test/kotlin/ireader/{package}/{name}Test.kt").read_text()
                self.assertIn(f"{generate_id(name, 'ar')}L", test)
                self.assertIn("withSource(::Extension", test)

    def test_existing_work_is_never_overwritten(self):
        module = generate(self.output, "NovelDex", "https://example.org", "en", "html")
        self.assertEqual(7550046916586684998, generate_id("NovelDex", "en"))
        file = module / "build.gradle.kts"
        file.write_text("work in progress")
        with self.assertRaises(ValueError):
            generate(self.output, "Novel Dex", "https://example.com", "en", "json")
        self.assertEqual("work in progress", file.read_text())

    def test_invalid_inputs_fail_before_creating_any_files(self):
        for key, value in [("lang", "../other"), ("url", "file:///tmp/book"), ("url", "https://name:pwd@site.org"),
                           ("name", "123"), ("name", ".."), ("name", "Class"), ("url", "https://site.org?q=secret")]:
            inputs = dict(name="Book", url="https://example.org", lang="en", kind="html")
            inputs[key] = value
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                generate(self.output, **inputs)
        self.assertFalse(self.output.exists())

    def test_gradle_and_source_literals_escape_interpolation(self):
        module = generate(self.output, "BookSite", "https://example.org/$path", "en", "html",
                          description='The "Book" costs $5')
        build = (module / "build.gradle.kts").read_text()
        self.assertIn(r'description = "The \"Book\" costs \$5"', build)
        self.assertIn(r'"https://example.org/\$path"', next(module.rglob("BookSite.kt")).read_text())

    def test_legacy_entry_point_runs_in_a_windows_code_page(self):
        subprocess.run([sys.executable, "-B", SCRIPTS / "create-empty-source.py", "BookSite", "example.org", "en",
                        "--output", self.output, "--nsfw", "--description", "Public sample"],
                       env={**os.environ, "PYTHONIOENCODING": "cp1252"}, stdout=subprocess.PIPE, check=True)
        module = self.output / "en/booksite"
        self.assertTrue((module / "README.md").is_file())
        build = (module / "build.gradle.kts").read_text()
        self.assertIn("nsfw = true", build)
        self.assertIn('description = "Public sample"', build)
        self.assertIn('libVersion = "2"', build)


if __name__ == "__main__":
    unittest.main()
