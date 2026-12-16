from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from audit_catalog import problems


class CatalogTest(unittest.TestCase):
    def setUp(self):
        self.book = {"name": "Book", "pkg": "ireader.book.en", "id": 1, "apk": "book.apk"}

    def test_same_display_name_in_different_languages_is_valid(self):
        french = dict(self.book, pkg="ireader.book.fr", id=2, apk="book-fr.apk")
        self.assertEqual([], problems([self.book, french], {"book.apk", "book-fr.apk"}))

    def test_duplicate_package_and_id_across_versions(self):
        duplicate = dict(self.book, id="1", apk="old.apk")
        errors = problems([self.book, duplicate], {"book.apk", "old.apk"})
        self.assertIn("duplicate pkg ireader.book.en (2 entries)", errors)
        self.assertIn("duplicate id 1 (2 entries)", errors)

    def test_reused_apk_and_stale_files(self):
        other = dict(self.book, pkg="ireader.other.en", id=2)
        errors = problems([self.book, other], {"unused.apk"})
        self.assertIn("duplicate apk book.apk (2 entries)", errors)
        self.assertIn("missing APK book.apk", errors)
        self.assertIn("unlisted APK unused.apk", errors)

    def test_empty_or_incomplete_index_fails(self):
        self.assertTrue(problems([], set()))
        self.assertTrue(problems([None, {"pkg": "", "apk": 7}], set()))
