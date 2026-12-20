"""Offline examples for the repository's Markdown conventions."""

import json
import tempfile
import unittest
from pathlib import Path

try:
    from .check_docs import check
except ImportError:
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
        (self.root / "AGENTS.md").write_text("[Skills](.harness/skills.json)", encoding="utf-8")
        (self.root / "tools/check_docs.py").touch()
        self.manifest = self.root / ".harness/skills.json"
        self.manifest.parent.mkdir()
        self.write_manifest()

    def write_manifest(self, **changes):
        data = {
            "schema": 1,
            "skills": {key: "a" * 64 for key in (
                "session-coordinator", "engineering-controls-auditor",
                "quality-assurance-coordinator", "skill-evaluator",
            )},
            "guide": "AGENTS.md",
            "check": "tools/check_docs.py",
        }
        self.manifest.write_text(json.dumps({**data, **changes}), encoding="utf-8")

    def test_skill_manifest(self):
        self.assertEqual(check(self.root), [])
        valid = json.loads(self.manifest.read_text(encoding="utf-8"))
        skills = valid["skills"]
        for key in skills:
            with self.subTest(missing=key):
                data = {k: v for k, v in skills.items() if k != key}
                self.write_manifest(skills=data)
                self.assertIn("skill names", "\n".join(check(self.root)))
        self.write_manifest(skills={**skills, "unknown": "a" * 64})
        self.assertIn("invalid skill names", "\n".join(check(self.root)))
        for value in ("a" * 63, "A" * 64, "g" * 64, 123):
            with self.subTest(fingerprint=value):
                self.write_manifest(skills={**skills, "skill-evaluator": value})
                self.assertIn("fingerprint", "\n".join(check(self.root)))

    def test_manifest_structure_and_paths(self):
        for key, value in (("schema", True), ("schema", 1.0), ("schema", 2),
                           ("skills", []), ("guide", "../AGENTS.md"),
                           ("check", "/tools/check_docs.py"), ("check", "README.md"),
                           ("guide", "agents.md"), ("check", "tools/missing.py")):
            with self.subTest(field=key, value=value):
                self.write_manifest(**{key: value})
                self.assertTrue(any(error.startswith(f".harness/skills.json: {key}")
                                    for error in check(self.root)))
        self.write_manifest()
        valid = self.manifest.read_text(encoding="utf-8")
        for text in ("{", "[]", '{"schema": 1, ' + valid[1:]):
            with self.subTest(text=text):
                self.manifest.write_text(text, encoding="utf-8")
                self.assertIn(".harness/skills.json", "\n".join(check(self.root)))

    def test_manifest_references(self):
        (self.root / "tools/check_docs.py").unlink()
        self.assertIn("tools/check_docs.py", "\n".join(check(self.root)))
        (self.root / "tools/check_docs.py").touch()
        guide = self.root / "AGENTS.md"
        guide.write_text("'.harness/skills.json'", encoding="utf-8")
        self.assertIn("AGENTS.md", "\n".join(check(self.root)))
        guide.write_text("`[Skills](.harness/skills.json)`", encoding="utf-8")
        self.assertIn("missing link", "\n".join(check(self.root)))
        guide.unlink()
        self.assertIn("AGENTS.md", "\n".join(check(self.root)))
        self.manifest.unlink()
        self.assertIn("Missing file: .harness/skills.json", check(self.root))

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
