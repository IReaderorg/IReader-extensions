import json
from pathlib import Path
import tempfile
import unittest

from check_catalog import stage


class CatalogAssetsTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.assets = self.root / "assets"
        self.assets.mkdir()
        (self.root / "apk").mkdir()
        self.entry = {"lang": "en", "id": 9007199254740993, "apk": "release.apk"}
        (self.root / "apk/release.apk").write_bytes(b"fixture")

    def write_index(self, entries):
        (self.root / "index.min.json").write_text(json.dumps(entries))

    def test_keeps_long_id_and_ignores_unlisted_files(self):
        self.write_index([self.entry])
        (self.root / "apk/unlisted.apk").write_bytes(b"fixture")
        stage(self.root, self.assets)
        sample = json.loads((self.assets / "sample.json").read_text())
        self.assertEqual("9007199254740993", sample["catalog"][0]["id"])
        self.assertFalse((self.assets / "catalog/unlisted.apk").exists())

    def test_rejects_duplicate_entry(self):
        self.write_index([self.entry, self.entry])
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            stage(self.root, self.assets)

    def test_rejects_path_outside_catalog(self):
        self.write_index([{**self.entry, "apk": "../other.apk"}])
        with self.assertRaisesRegex(ValueError, "Invalid"):
            stage(self.root, self.assets)

    def test_rejects_missing_apk(self):
        self.write_index([{**self.entry, "apk": "missing.apk"}])
        with self.assertRaises(FileNotFoundError):
            stage(self.root, self.assets)
