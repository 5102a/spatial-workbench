"""Exercise the checks in disposable Git repositories without network access."""

import json
import os
from contextlib import chdir
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

try:
    from .check_conventions import check, create_branch, event_range, git, valid_branch, valid_title
except ImportError:
    from check_conventions import check, create_branch, event_range, git, valid_branch, valid_title


class NamesTest(unittest.TestCase):
    def test_short_branch_name(self):
        for name in ("docs/branch-naming", "fix/v2", "test/3d-case", "feat/a", "ci/checks"):
            self.assertTrue(valid_branch(name), name)
        for name in ("", "main", "fix", "fix/", "fix/123", "fix/1-2", "fix/A", "fix/中文",
                     "fix/a_b", "fix/a b", "fix/a/b", "fix//x", "fix/-a", "fix/a-",
                     "fix/a--b", "fix／a", "unknown/a", "bot/docs/x", "origin/fix/x",
                     "refs/heads/fix/x", "fix/topic\u00a0", "fix/a\n"):
            with self.subTest(name=name):
                self.assertFalse(valid_branch(name))

    def test_commit_title(self):
        for title in ("fix: #123", "fix: resolve links", "docs(apps): 更新说明", "feat!: new API",
                      "test(docs)!: cover cases", "ci: run tests"):
            self.assertTrue(valid_title(title), title)
        for title in ("", "unknown: x", "Fix: x", "fix(): x", "fix( ): x", "fix(: x",
                      "fix:x", "fix:  ", "fix:\tx", "fix!!: x", "fix: x\ny", "Merge branch"):
            with self.subTest(title=title):
                self.assertFalse(valid_title(title))


class RepositoryTest(unittest.TestCase):
    def setUp(self):
        tmp = self.enterContext(tempfile.TemporaryDirectory())
        self.enterContext(chdir(tmp))
        env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull)
        self.enterContext(patch.dict(os.environ, env, clear=True))
        git("init", "-q", "-b", "main", "--template=")
        git("config", "user.name", "Example")
        git("config", "user.email", "example@example.invalid")
        self.base = self.commit("historical title")
        create_branch("fix/link-case")

    def commit(self, title):
        git("add", "-A")
        git("commit", "-q", "--allow-empty", "-m", title)
        return git("rev-parse", "HEAD").strip()

    def test_event_and_creation(self):
        with self.assertRaises(ValueError):
            create_branch("fix/link/case")
        self.assertEqual(git("branch", "--show-current").strip(), "fix/link-case")
        head = self.commit("fix: 标题")
        pr = {"head": {"ref": "docs/guide", "sha": head}, "base": {"sha": self.base}}
        Path("event.json").write_text(json.dumps({"pull_request": pr}), encoding="utf-8")
        self.assertEqual(event_range(Path("event.json")), ("docs/guide", self.base, head))

    def test_range_and_merge(self):
        git("switch", "-q", "-c", "test/cases")
        bad = self.commit("Merge fake")
        git("switch", "-q", "fix/link-case")
        good = self.commit("fix: detect errors")
        self.assertEqual(check("fix/link-case", self.base, good), [])
        git("merge", "-q", "--no-ff", "-m", "actual merge", "test/cases")
        head = self.commit("test: after merge")
        errors = check("fix/link-case", self.base, head)
        self.assertEqual(len(errors), 1)
        self.assertIn(bad[:8], errors[0])
        self.assertTrue(check("fix/link/case", self.base, good))

    def test_missing_baseline_and_corrected_title(self):
        Path("example.txt").write_text("example", encoding="utf-8")
        head = self.commit("bad title")
        self.assertTrue(check("fix/link-case", self.base, head))
        git("commit", "-q", "--amend", "-m", "fix: corrected")
        fixed = git("rev-parse", "HEAD").strip()
        self.assertEqual(check("fix/link-case", self.base, fixed), [])
        with self.assertRaises(ValueError):
            check("fix/link-case", "0" * 40, fixed)

    def test_governance_prefixes(self):
        Path(".github/workflows").mkdir(parents=True)
        Path(".github/workflows/docs.yml").touch()
        first = self.commit("fix: workflow")
        self.assertTrue(check("ci/checks", self.base, first))
        Path("CONTRIBUTING.md").touch()
        second = self.commit("docs: guide")
        self.assertTrue(check("docs/guide", first, second))
        Path(".github/workflows/docs.yml").write_text("name: tests", encoding="utf-8")
        self.commit("ci: update workflow")
        Path("CONTRIBUTING.md").write_text("guide", encoding="utf-8")
        good = self.commit("docs(contributing): update guide")
        self.assertEqual(check("docs/guide", second, good), [])

    def test_raw_first_line(self):
        for message in ("fix: \nbody", "fix: title\u00a0", "fix: \u00a0"):
            with self.subTest(message=message):
                git("commit", "-q", "--allow-empty", "--cleanup=verbatim", "-m", message)
                head = git("rev-parse", "HEAD").strip()
                self.assertTrue(check("fix/title", self.base, head))
                self.base = head

    def test_multiple_commits_and_diverged_base(self):
        bad = self.commit("not conventional")
        head = self.commit("fix: second change")
        git("switch", "-q", "main")
        base = self.commit("existing unrelated title")
        errors = check("fix/link-case", base, head)
        self.assertEqual(len(errors), 1)
        self.assertIn(bad[:8], errors[0])

    def test_paired_files(self):
        for filename in ("README.md", "README.zh-CN.md", "tools/check_example.py",
                         "tools/test_check_example.py"):
            path = Path(filename)
            path.parent.mkdir(exist_ok=True)
            path.write_text("VALUE = 1\ndef read_value(): return VALUE\n", encoding="utf-8")
        head = self.commit("ci: example")
        self.assertEqual(check("feat/example", self.base, head), [])


    def test_checker_removal_and_rename(self):
        Path("tools").mkdir()
        tool = Path("tools/check_sample.py")
        test = Path("tools/test_check_sample.py")
        tool.touch()
        test.touch()
        start = self.commit("ci: add checker")
        tool.unlink()
        removed = self.commit("ci: remove checker")
        self.assertTrue(check("fix/remove", start, removed))
        test.unlink()
        both = self.commit("ci: remove obsolete test")
        self.assertEqual(check("fix/remove", start, both), [])

        tool.touch()
        test.touch()
        again = self.commit("ci: restore checker")
        tool.rename("tools/check_other.py")
        renamed = self.commit("ci: rename checker")
        self.assertTrue(check("fix/rename", again, renamed))
        test.rename("tools/test_check_other.py")
        end = self.commit("ci: rename test")
        self.assertEqual(check("fix/rename", again, end), [])

    def test_nested_helpers_are_not_checkers(self):
        folder = Path("tools/check_helpers")
        folder.mkdir(parents=True)
        (folder / "util.py").touch()
        self.assertEqual(check("feat/helper", self.base, self.commit("feat: helper")), [])

    def test_changed_files(self):
        Path("tools").mkdir()
        Path("tools/Bad.py").write_text("limit = 1\ndef doIt(): pass\n", encoding="utf-8")
        Path("tools/broken.py").write_text("def ???", encoding="utf-8")
        Path("tools/check_docs.py").touch()
        Path("cache.pyc").touch()
        Path("README.md").touch()
        errors = check("test/files", self.base, self.commit("test: malformed inputs"))
        for kind in ("module", "function", "constant", "syntax", "cache",
                     "README.zh-CN.md", "test_check_docs.py"):
            self.assertIn(kind, "\n".join(errors))

    def test_protected_isolation_and_prefix(self):
        Path("docs").mkdir()
        Path("docs/control-partition.md").write_text("# partition\n", encoding="utf-8")
        bad_prefix = self.commit("docs: update partition")
        self.assertIn("protected path", "\n".join(check("docs/partition", self.base, bad_prefix)))

        git("reset", "-q", "--hard", self.base)
        Path("docs").mkdir(exist_ok=True)
        Path("docs/control-partition.md").write_text("# partition\n", encoding="utf-8")
        Path("apps/demo").mkdir(parents=True)
        Path("apps/demo/Main.kt").write_text("fun main() {}\n", encoding="utf-8")
        mixed = self.commit("ci: mixed change")
        self.assertIn("Separate protected governance", "\n".join(check("ci/mixed", self.base, mixed)))

        git("reset", "-q", "--hard", self.base)
        Path(".github").mkdir(exist_ok=True)
        Path(".github/CODEOWNERS").write_text("* @5102a\n", encoding="utf-8")
        Path("docs").mkdir(exist_ok=True)
        Path("docs/control-partition.md").write_text("# partition\n", encoding="utf-8")
        good = self.commit("ci: add governance baseline")
        self.assertEqual(check("ci/governance", self.base, good), [])

    def test_kotlin_and_python_anti_tampering(self):
        Path("apps/agent/src/test/kotlin").mkdir(parents=True)
        kt_test = Path("apps/agent/src/test/kotlin/AgentStateTest.kt")
        kt_test.write_text(
            "class AgentStateTest {\n"
            "  fun keeps_state() {\n"
            "    assertEquals(1, 1)\n"
            "    assertTrue(true)\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        baseline = self.commit("feat: add kotlin unit test")
        self.assertEqual(check("feat/agent", self.base, baseline), [])

        Path("apps/agent/Main.kt").write_text(
            "@" + "Suppress(\"UNUSED\")\nfun run() {}\n",
            encoding="utf-8",
        )
        kt_test.write_text(
            "class AgentStateTest {\n"
            "  @" + "Ignore\n"
            "  fun keeps_state() {\n"
            "    assertEquals(1, 1)\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        tampered = self.commit("fix: weaken checks")
        errors = "\n".join(check("fix/agent", baseline, tampered))
        self.assertIn("kotlin_suppress", errors)
        self.assertIn("junit_skip", errors)
        self.assertIn("net assertion decrease", errors)

    def test_contribution_prefix_is_specific_to_the_guide(self):
        Path("AGENTS.md").touch()
        end = self.commit("docs(contributing): update agent rules")
        self.assertIn("protected path", "\n".join(check("docs/guide", self.base, end)))

    def test_ci_title_cannot_exempt_product_tests(self):
        path = Path("apps/demo/src/test/StateTest.kt")
        path.parent.mkdir(parents=True)
        path.write_text("fun test() { assertTrue(true) }\n", encoding="utf-8")
        start = self.commit("test: cover state")
        path.write_text("fun test() {}\n", encoding="utf-8")
        end = self.commit("ci: edit product tests")
        errors = check("ci/checks", start, end)
        self.assertIn("net assertion decrease", "\n".join(errors))

    def test_checker_tests_are_scanned_too(self):
        path = Path("tools/test_check_conventions.py")
        path.parent.mkdir()
        path.write_text("VALUE = 1  # " + "noqa\n", encoding="utf-8")
        end = self.commit("ci: edit a checker test")
        self.assertIn("prohibited lint", "\n".join(check("ci/checks", self.base, end)))

    def test_skip_detection_respects_language_and_literals(self):
        Path("Main.kt").write_text(
            'val first = stream.skip(4)\nval s = "@Ignore @Disabled"\n'
            'val sample = """\n@org.junit.Ignore\n"""\n// @Ignore\n', encoding="utf-8")
        Path("demo.py").write_text('EXAMPLE = "@Ignore # noqa"\n', encoding="utf-8")
        Path("demo.ts").write_text('const note = "test.skip(1)"\n', encoding="utf-8")
        clean = self.commit("test: show examples")
        self.assertEqual(check("test/examples", self.base, clean), [])

        Path("Main.kt").write_text("@org.junit.Ignore\nclass Example\n", encoding="utf-8")
        Path("demo.py").write_text(
            "from unittest import skip\n@skip('ignored')\ndef test_example(): pass\n", encoding="utf-8")
        Path("demo.ts").write_text('test.skip("example", () => {})\n', encoding="utf-8")
        bad = self.commit("test: disabled cases")
        errors = "\n".join(check("test/examples", clean, bad))
        for tag in ("python_skip", "junit_skip", "js_skip"):
            self.assertIn(tag, errors)

    def test_assume_skip_detection(self):
        path = Path("apps/agent/src/test/kotlin/StateTest.kt")
        path.parent.mkdir(parents=True)
        path.write_text(
            "class StateTest {\n"
            "  fun kept() {\n"
            "    assumeTrue(condition)\n"
            "    assumeTrue(x == y)\n"
            "    assumeFalse(flag)\n"
            "    // assumeTrue(false)\n"
            "    /* assumeFalse(true) */\n"
            "    val note = \"assumeTrue(false)\"\n"
            "    val raw = \"\"\"\nassumeFalse(true)\n\"\"\"\n"
            "    assertTrue(true)\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        clean = self.commit("test: add normal assumptions")
        self.assertEqual(check("test/assume", self.base, clean), [])

        path.write_text(
            "class StateTest {\n"
            "  fun kept() {\n"
            "    assumeTrue(condition)\n"
            "    assumeFalse(flag)\n"
            "    assertTrue(true)\n"
            "  }\n"
            "  fun skipped() {\n"
            "    org.junit.Assume.assumeTrue(false)\n"
            "    assumeFalse(true)\n"
            "    assumeTrue( false )\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        bad = self.commit("test: add skipped cases")
        errors = check("test/assume", clean, bad)
        text = "\n".join(errors)
        self.assertEqual(len(errors), 3, text)
        for line in (8, 9, 10):
            self.assertIn(f"StateTest.kt':{line}:", text)
        self.assertIn("junit_assume_skip", text)
        self.assertIn("assumeTrue(false)", text)
        self.assertIn("assumeFalse(true)", text)
        self.assertIn("assumeTrue( false )", text)

    def test_assume_skips_coexist_with_existing_junit_skip(self):
        path = Path("apps/agent/src/test/StateTest.kt")
        path.parent.mkdir(parents=True)
        path.write_text("class StateTest { fun ok() { assertTrue(true) } }\n", encoding="utf-8")
        baseline = self.commit("test: add baseline test")
        path.write_text(
            "class StateTest {\n"
            "  @" + "Ignore\n"
            "  fun ignored() { assertTrue(true) }\n"
            "  fun assumed() {\n"
            "    assumeTrue(false)\n"
            "    assertTrue(true)\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        bad = self.commit("test: combine skip forms")
        errors = "\n".join(check("test/assume", baseline, bad))
        self.assertIn("junit_skip", errors)
        self.assertIn("junit_assume_skip", errors)
        self.assertIn("StateTest.kt':5:", errors)

    def test_assume_skip_message_arguments_and_boolean_expressions(self):
        path = Path("apps/agent/src/test/kotlin/StateTest.kt")
        path.parent.mkdir(parents=True)
        path.write_text(
            "class StateTest {\n"
            "  fun kept(x: Boolean) {\n"
            "    assumeTrue(false == x)\n"
            "    assumeFalse(true == x)\n"
            "    assumeTrue(false || x)\n"
            "    assumeFalse(true && x)\n"
            "    assertTrue(true)\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        clean = self.commit("test: add boolean assumptions")
        self.assertEqual(check("test/assume", self.base, clean), [])

        path.write_text(
            "class StateTest {\n"
            "  fun kept(x: Boolean) {\n"
            "    assumeTrue(false == x)\n"
            "    assertTrue(true)\n"
            "  }\n"
            "  fun skipped() {\n"
            "    assumeTrue(false, \"disabled\")\n"
            "    org.junit.Assume.assumeFalse(true, \"disabled\")\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        bad = self.commit("test: add message assumptions")
        errors = check("test/assume", clean, bad)
        name = "apps/agent/src/test/kotlin/StateTest.kt"
        self.assertEqual(errors, [
            f"{name!r}:7: prohibited test skip (junit_assume_skip): assumeTrue(false,",
            f"{name!r}:8: prohibited test skip (junit_assume_skip): assumeFalse(true,",
        ])

    def test_kotlin_nested_block_comments_are_masked(self):
        path = Path("apps/agent/src/test/kotlin/StateTest.kt")
        path.parent.mkdir(parents=True)
        path.write_text(
            "class StateTest {\n"
            "  fun kept() {\n"
            "    /* outer /* inner */ @Ignore assumeTrue(false) */\n"
            "    assertEquals(1, 1)\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        clean = self.commit("test: add nested comment")
        self.assertEqual(check("test/assume", self.base, clean), [])

        path.write_text(
            "class StateTest {\n"
            "  /* outer /* inner */ ktlint-disable */\n"
            "  fun kept() { assertTrue(true) }\n"
            "}\n",
            encoding="utf-8",
        )
        suppressed = self.commit("test: nested suppression")
        self.assertIn("ktlint_disable", "\n".join(check("test/assume", clean, suppressed)))

    def test_kotlin_template_string_boundary_is_pinned(self):
        # Known masking boundary: quoted segments inside Kotlin string templates are
        # parsed independently, so code-shaped text in an embedded string is reported.
        path = Path("apps/agent/src/test/kotlin/StateTest.kt")
        path.parent.mkdir(parents=True)
        path.write_text(
            "class StateTest {\n"
            "  fun kept() { assertTrue(true) }\n"
            "}\n",
            encoding="utf-8",
        )
        baseline = self.commit("test: add baseline test")
        path.write_text(
            "class StateTest {\n"
            "  fun kept() {\n"
            "    val note = \"${\"assumeTrue(false)\"}\"\n"
            "    assertTrue(true)\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        end = self.commit("test: template string boundary")
        errors = check("test/assume", baseline, end)
        self.assertEqual(len(errors), 1, errors)
        self.assertIn("StateTest.kt':3:", errors[0])
        self.assertIn("prohibited test skip (junit_assume_skip)", errors[0])
        self.assertIn("assumeTrue(false)", errors[0])

    def test_assume_skip_snippet_uses_original_source(self):
        path = Path("apps/agent/src/test/kotlin/StateTest.kt")
        path.parent.mkdir(parents=True)
        path.write_text("class StateTest { fun ok() { assertTrue(true) } }\n", encoding="utf-8")
        baseline = self.commit("test: add baseline test")
        path.write_text(
            "class StateTest {\n"
            "  fun skipped() {\n"
            "    assumeTrue(/* reason */ false)\n"
            "    assumeFalse(\n"
            "        true,\n"
            "        \"disabled\"\n"
            "    )\n"
            "    assertTrue(true)\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        bad = self.commit("test: add commented and multiline assumptions")
        errors = check("test/assume", baseline, bad)
        name = "apps/agent/src/test/kotlin/StateTest.kt"
        self.assertEqual(errors, [
            f"{name!r}:3: prohibited test skip (junit_assume_skip): assumeTrue(/* reason */ false)",
            f"{name!r}:4: prohibited test skip (junit_assume_skip): assumeFalse( true,",
        ])

    def test_real_suppression_comments_and_skip_aliases(self):
        Path("demo.py").write_text(
            "from unittest import skipIf as disabled\n"
            "@disabled(True, 'reason')\ndef test_x(): pass  # type: ignore\n", encoding="utf-8")
        Path("Main.kt").write_text("// ktlint-disable\n", encoding="utf-8")
        Path("sample.ts").write_text("/* eslint-disable */\n// @ts-ignore\n", encoding="utf-8")
        end = self.commit("test: add suppressions")
        errors = "\n".join(check("test/examples", self.base, end))
        for tag in ("type_ignore", "python_skip", "ktlint_disable", "eslint_disable", "ts_ignore"):
            self.assertIn(tag, errors)

    def test_assertions_must_still_execute(self):
        cases = {
            "SampleTest.kt": ("assertTrue(true)", "// assertTrue(true)"),
            "OtherTest.kt": ("assertTrue(true)", 'val note = "assertTrue(true)"'),
            "test_python.py": ("def test_x(self): self.assertTrue(True)",
                               "def test_x(self): pass  # self.assertTrue(True)"),
            "test_inline.py": ("def test_x(): assert True", "def test_x(): pass"),
            "test_string.py": ("def test_x(self): self.assertTrue(True)",
                               'def test_x(self): "self.assertTrue(True)"'),
        }
        for filename, (before, _) in cases.items():
            Path(filename).write_text(before + "\n", encoding="utf-8")
        start = self.commit("test: original assertions")
        for filename, (_, after) in cases.items():
            Path(filename).write_text(after + "\n", encoding="utf-8")
        end = self.commit("test: replace tests with examples")
        errors = "\n".join(check("test/assertions", start, end))
        for filename in cases:
            self.assertIn(f"{filename!r}: net assertion decrease", errors)

    def test_checker_tests_require_governance(self):
        Path("tools").mkdir()
        Path("tools/test_check_docs.py").touch()
        bad = self.commit("test: modify gate tests")
        self.assertIn("protected path", "\n".join(check("test/docs", self.base, bad)))
        Path("apps").mkdir()
        Path("apps/sample.kt").touch()
        Path("tools/test_check_future.py").touch()
        mixed = self.commit("ci: mix tests with an app")
        self.assertIn("Separate protected governance", "\n".join(check("ci/docs", bad, mixed)))

    def test_secret_detection_in_added_code(self):
        Path("apps/agent").mkdir(parents=True)
        sample = "ghp_" + "0" * 24
        Path("apps/agent/config.py").write_text(f"VALUE = '{sample}'\n", encoding="utf-8")
        leaked = self.commit("feat: add config")
        self.assertIn("github_pat", "\n".join(check("feat/config", self.base, leaked)))


if __name__ == "__main__":
    unittest.main()
