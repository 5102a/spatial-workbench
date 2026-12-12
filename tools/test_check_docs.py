"""Offline examples for the repository's Markdown conventions."""

import tempfile
import unittest
from pathlib import Path

from check_docs import check


class DocsTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in ("LICENSE", "README.md", "CONTRIBUTING.md", "apps/README.md",
                     "packages/README.md", "tools/README.md"):
            file = self.root / name
            file.parent.mkdir(exist_ok=True)
            file.touch()

    def test_local_paths_and_examples(self):
        (self.root / "tools/图 1.png").touch()
        (self.root / "apps/README.md").write_text(
            "[库](../packages/) [许可](../LICENSE#terms)\n"
            "![图](../tools/图%201.png) [外部](https://example.invalid/)\n"
            "[首页]: ../README.md\n"
            "`[示例](missing)`\n```md\n[示例](missing)\n```\n",
            encoding="utf-8",
        )
        self.assertEqual(check(self.root), [])

    def test_invalid_links(self):
        for link in ("[broken](missing.md)", "[case](Apps/README.md)",
                     "[case](tools/readme.md)", "![image](missing.png)",
                     "[escape](../README.md)", "[ref]: missing.md",
                     "[file](LICENSE/)", "[drive](C:/sample.md)",
                     "[local](file:///sample.md)"):
            with self.subTest(link=link):
                (self.root / "README.md").write_text("\n" + link, encoding="utf-8")
                errors = check(self.root)
                self.assertEqual(len(errors), 1)
                self.assertIn("README.md:2", errors[0])

    def test_truncated_utf8_and_recovery(self):
        doc = self.root / "apps/README.md"
        original = "[tools](../tools/) 示例".encode("utf-8")
        doc.write_bytes(original[:-1])
        errors = check(self.root)
        self.assertIn("apps/README.md: invalid UTF-8", errors)
        self.assertEqual(doc.read_bytes(), original[:-1])

        doc.write_bytes(original)
        self.assertEqual(check(self.root), [])
        self.assertEqual(doc.read_bytes(), original)

    def test_structure_even_without_links(self):
        (self.root / "apps/README.md").unlink()
        (self.root / "apps").rmdir()
        self.assertIn("apps/README.md", "\n".join(check(self.root)))


if __name__ == "__main__":
    unittest.main()
