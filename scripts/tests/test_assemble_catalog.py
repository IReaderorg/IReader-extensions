import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from assemble_catalog import assemble


class AssembleCatalogTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name) / "artifacts"
        self.dest = Path(temp.name) / "repo"

    def chunk(self, number, name, source_id, lang="en"):
        repo = self.root / f"chunk-{number}" / "master" / "build" / "repo"
        for directory in ("apk", "jar", "icon"):
            (repo / directory).mkdir(parents=True)
        stem = f"ireader-{lang}-{name.lower()}-v2.2"
        entry = {"name": name, "id": source_id, "lang": lang, "pkg": f"ireader.{name}.{lang}",
                 "apk": stem + ".apk", "version": "2.2", "code": 2}
        (repo / "index.min.json").write_text(json.dumps([entry]))
        with ZipFile(repo / "apk" / (stem + ".apk"), "w") as apk:
            apk.writestr("AndroidManifest.xml", "manifest")
            apk.writestr("classes.dex", "dex")
        with ZipFile(repo / "jar" / (stem + ".jar"), "w") as jar:
            jar.writestr("tachiyomix/extension/Extension.class", "entry")
        (repo / "icon" / (stem + ".png")).write_bytes(b"icon")
        return repo

    def test_selects_only_matching_artifacts_and_preserves_ids(self):
        self.chunk(1, "One", 9007199254740993)
        self.chunk(2, "Disabled", 2)
        self.chunk(3, "One", 3, "ru")
        assemble(self.root, self.dest, {"disabled"})
        compact = json.loads((self.dest / "index.min.json").read_text())
        self.assertEqual([9007199254740993, 3], [item["id"] for item in compact])
        self.assertEqual(compact, json.loads((self.dest / "index.json").read_text()))
        for folder in ("apk", "jar", "icon"):
            self.assertEqual(2, len(list((self.dest / folder).iterdir())))

    def test_incomplete_chunk_fails_before_publication(self):
        repo = self.chunk(1, "One", 1)
        next((repo / "jar").iterdir()).unlink()
        with self.assertRaisesRegex(ValueError, "Missing"):
            assemble(self.root, self.dest, set())
        self.assertFalse(self.dest.exists())

    def test_generated_tests_are_not_shipped(self):
        repo = self.chunk(1, "One", 1)
        with ZipFile(next((repo / "jar").iterdir()), "a") as jar:
            jar.writestr("test/ExampleUnitTest.class", "unit test")
        with self.assertRaisesRegex(ValueError, "Test code"):
            assemble(self.root, self.dest, set())
        self.assertFalse(self.dest.exists())

    def test_corrupt_apk_is_rejected(self):
        repo = self.chunk(1, "One", 1)
        next((repo / "apk").iterdir()).write_bytes(b"bad archive")
        with self.assertRaisesRegex(ValueError, "Invalid package"):
            assemble(self.root, self.dest, set())
        self.assertFalse(self.dest.exists())

    def test_duplicate_ids_across_chunks_are_rejected(self):
        self.chunk(1, "First", 1)
        self.chunk(2, "Second", 1)
        with self.assertRaisesRegex(ValueError, "duplicate id"):
            assemble(self.root, self.dest, set())

    def test_invalid_index_is_never_silently_skipped(self):
        repo = self.chunk(1, "One", 1)
        (repo / "index.min.json").write_text("invalid json")
        with self.assertRaises(ValueError):
            assemble(self.root, self.dest, set())

    def test_unsafe_and_legacy_entries_are_rejected(self):
        repo = self.chunk(1, "One", 1)
        index = repo / "index.min.json"
        item = json.loads(index.read_text())[0]
        for change in ({"apk": "../other.apk"}, {"version": "1.1"}):
            with self.subTest(change=change):
                index.write_text(json.dumps([{**item, **change}]))
                with self.assertRaises(ValueError):
                    assemble(self.root, self.dest, set())
