"""Offline tests for check_design_tokens.py (KR1.1 WP-08)."""

import contextlib
import importlib.util
import io
import json
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

CHECKER_PATH = Path(__file__).resolve().with_name("check_design_tokens.py")
REPO_ROOT = CHECKER_PATH.parent.parent
TOKENS_RELATIVE = Path(
    "packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/"
    "spatialkit/SpatialDesignTokensV2.kt"
)
UPSTREAM_RELATIVE = Path("packages/spatial-core/src/test/resources/design-system-upstream")
WHITELIST_RELATIVE = Path("tools/design_token_color_whitelist.json")
FIXTURE_FILE = "apps/demo/src/main/Fixture.kt"


def load_checker_module():
    spec = importlib.util.spec_from_file_location("check_design_tokens_under_test", CHECKER_PATH)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class CheckerTestCase(unittest.TestCase):
    def setUp(self):
        self.checker = load_checker_module()

    def write_text(self, path, content):
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open("w", encoding="utf-8", newline="") as handle:
            handle.write(content)

    def write_json(self, path, payload):
        self.write_text(path, json.dumps(payload, ensure_ascii=False, indent=2) + "\n")

    def make_temp_root(self, copy_default_whitelist=True):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        (root / "apps").mkdir(parents=True)
        tokens_target = root / TOKENS_RELATIVE
        tokens_target.parent.mkdir(parents=True)
        shutil.copy2(REPO_ROOT / TOKENS_RELATIVE, tokens_target)
        shutil.copytree(REPO_ROOT / UPSTREAM_RELATIVE, root / UPSTREAM_RELATIVE)
        if copy_default_whitelist:
            whitelist_target = root / WHITELIST_RELATIVE
            whitelist_target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(REPO_ROOT / WHITELIST_RELATIVE, whitelist_target)
        return root

    def mutate_file(self, path, old, new):
        text = path.read_text(encoding="utf-8")
        self.assertEqual(text.count(old), 1, f"expected unique anchor {old!r} in {path.name}")
        self.write_text(path, text.replace(old, new, 1))

    def invoke(self, *args):
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            exit_code = self.checker.main([str(arg) for arg in args])
        return exit_code, json.loads(stdout.getvalue())

    def assert_has_failure(self, payload, code, path=None, category=None):
        matches = [
            item for item in payload["failures"]
            if item["code"] == code
            and (path is None or item["path"] == path)
            and (category is None or item["category"] == category)
        ]
        self.assertTrue(
            matches,
            f"missing failure code={code} path={path} category={category}; "
            f"got {[(item['code'], item['path']) for item in payload['failures'][:12]]}",
        )

    def single_whitelist_entry(self, literals, expires="2027-03-31"):
        return {
            "schemaVersion": 1,
            "entries": [
                {
                    "file": FIXTURE_FILE,
                    "owner": "wp08-tests",
                    "expiresOn": expires,
                    "ticket": "KR1.1-WP-08",
                    "reason": "test fixture",
                    "literals": literals,
                }
            ],
        }


class RepositoryPassTests(CheckerTestCase):
    def test_real_repository_passes_via_subprocess_json(self):
        completed = subprocess.run(
            [sys.executable, "-I", "-B", str(CHECKER_PATH), "--json"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        self.assertEqual(completed.returncode, 0, completed.stderr)
        payload = json.loads(completed.stdout)
        self.assertTrue(payload["ok"])
        self.assertEqual(payload["verdict"], "PASSED")
        self.assertEqual(payload["exitCode"], 0)
        self.assertTrue(payload["upstreamLock"]["ok"])
        self.assertTrue(payload["tokenParity"]["ok"])
        self.assertGreaterEqual(payload["tokenParity"]["checkedFields"], 132)
        required_categories = {
            "schemaVersion", "colors", "alwaysDarkSurfaces", "typography", "weights",
            "spacing", "radii", "controlScale", "motion", "iconLibrary", "roleDomains",
        }
        self.assertTrue(required_categories.issubset(set(payload["tokenParity"]["categories"])))
        colors = payload["hardcodedColors"]
        self.assertTrue(colors["ok"])
        self.assertEqual(colors["mode"], "whitelist")
        # The repository baseline may reach zero once the whitelist is emptied;
        # non-zero waiver semantics are pinned by the isolated fixtures in
        # ColorGateTests instead of by the live repository state.
        self.assertGreaterEqual(colors["baselineCount"], 0)
        self.assertGreater(colors["scannedFiles"], 0)
        self.assertEqual(colors["baselineCount"], len(colors["occurrences"]))
        self.assertEqual(colors["baselineCount"], sum(colors["byPattern"].values()))
        self.assertEqual(colors["waivedCount"], colors["baselineCount"])
        self.assertEqual(colors["violations"], [])
        self.assertEqual(colors["configIssues"], [])
        self.assertEqual(colors["staleWhitelistEntries"], [])
        self.assertEqual(colors["expiredWhitelistEntries"], [])
        self.assertIn("named_color", colors["byPattern"])

    def test_scanner_detects_literals_and_ignores_comments_tests_build_and_packages(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(
            root / "apps/demo/src/main/Demo.kt",
            'package demo\n'
            '// Color(0xFF000001)\n'
            '/* #ABCDEF */\n'
            'val a = Color(0xFF112233)\n'
            'val b = "#AABBCC"\n'
            'val c = "rgba(10, 14, 22, 0.64)"\n'
            'val d = Color( 0xFF445566 )\n'
            'val e = rgba(1, 2, 3)\n',
        )
        self.write_text(root / "apps/demo/src/test/Test.kt", "val t = Color(0xFF999999)\n")
        self.write_text(root / "apps/demo/build/Gen.kt", "val g = Color(0xFF999999)\n")
        self.write_text(
            root / "apps/demo/res/layout.xml",
            '<view fillColor="#010203"/>\n<!-- #040506 -->\n',
        )
        self.write_text(
            root / "packages/spatial-core/src/tokens/Kotlin.kt",
            "val token = Color(0xFF123456)\n",
        )
        failures = []
        scan = self.checker.scan_hardcoded_colors(root / "apps", root, failures)
        self.assertEqual(failures, [])
        self.assertEqual(scan["scannedFiles"], 2)
        self.assertEqual(
            sorted(item["literal"] for item in scan["occurrences"]),
            sorted([
                "Color(0xFF112233)",
                "#AABBCC",
                "rgba(10, 14, 22, 0.64)",
                "Color(0xFF445566)",
                "rgba(1, 2, 3)",
                "#010203",
            ]),
        )
        self.assertEqual(
            scan["byPattern"],
            {"color_int": 2, "rgba_literal": 2, "hex_literal": 2, "named_color": 0},
        )

    def test_scanner_detects_named_colors_and_ignores_comments_strings_imports(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(
            root / "apps/demo/src/main/Named.kt",
            'package demo\n'
            'import androidx.compose.ui.graphics.Color\n'
            'import androidx.compose.ui.graphics.Color.White\n'
            'import androidx.compose.ui.graphics.Color.Companion.Black\n'
            '// Color.White\n'
            '/* outer /* inner */ Color.Black */\n'
            '/* Color.Red */\n'
            'val a = Color.White\n'
            'val b = Color.Black\n'
            'val c = Color.Red\n'
            'val d = Color . Transparent\n'
            'val e = Color.Companion\n'
            'val f = Color.copy(alpha = 0.5f)\n'
            'val g = MyColor.Red\n'
            'val h = Color.red\n'
            'val s1 = "Color.White"\n'
            'val s2 = """Color.Black"""\n'
            'val ch = \'"\'\n'
            'val raw = """\nColor.Red\n"""\n',
        )
        self.write_text(
            root / "apps/demo/src/main/Legacy.java",
            "class Legacy { Object c = Color.Red; }\n",
        )
        failures = []
        scan = self.checker.scan_hardcoded_colors(root / "apps", root, failures)
        self.assertEqual(failures, [])
        self.assertEqual(scan["scannedFiles"], 2)
        named = [item for item in scan["occurrences"] if item["pattern"] == "named_color"]
        self.assertEqual(
            [(item["file"], item["line"], item["column"], item["literal"]) for item in named],
            [
                ("apps/demo/src/main/Named.kt", 8, 9, "Color.White"),
                ("apps/demo/src/main/Named.kt", 9, 9, "Color.Black"),
                ("apps/demo/src/main/Named.kt", 10, 9, "Color.Red"),
                ("apps/demo/src/main/Named.kt", 11, 9, "Color.Transparent"),
            ],
        )
        self.assertEqual(scan["byPattern"]["named_color"], 4)
        self.assertEqual(
            [item["literal"] for item in scan["occurrences"]],
            ["Color.White", "Color.Black", "Color.Red", "Color.Transparent"],
        )

    def test_named_color_template_string_boundary_is_pinned(self):
        # Known masking boundary shared with check_conventions (Q9/Q11): quoted
        # segments inside Kotlin string templates are masked independently, so
        # code-shaped text in an embedded string is still reported.
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(
            root / "apps/demo/src/main/Template.kt",
            'val note = "${"Color.Red"}"\n'
            'val plain = "${Color.White}"\n',
        )
        failures = []
        scan = self.checker.scan_hardcoded_colors(root / "apps", root, failures)
        self.assertEqual(failures, [])
        named = [item for item in scan["occurrences"] if item["pattern"] == "named_color"]
        self.assertEqual(
            [(item["line"], item["literal"]) for item in named],
            [(1, "Color.Red")],
        )

    def test_scanner_detects_chained_companion_named_colors_and_preserves_exclusions(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(
            root / "apps/demo/src/main/Chained.kt",
            'package demo\n'
            'val a = Color.Companion.White\n'
            'val b = Color.Companion.Black\n'
            'val c = Color . Companion . Transparent\n'
            'val d = Color.Companion.White.copy(alpha = 0.5f)\n'
            'val e = Color.Companion\n'
            'val f = Color.copy(alpha = 0.5f)\n'
            'val g = Color.red\n'
            'val h = MyColor.Red\n'
            'val i = MyColor.Companion.White\n'
            '// Color.Companion.White\n'
            '/* Color.Companion.Black */\n'
            'val s1 = "Color.Companion.White"\n'
            'val s2 = """Color.Companion.Black"""\n'
            'val t1 = "${Color.Companion.White}"\n',
        )
        self.write_text(
            root / "apps/demo/src/main/Legacy.java",
            "class Legacy { Object c = Color.Companion.White; }\n",
        )
        failures = []
        scan = self.checker.scan_hardcoded_colors(root / "apps", root, failures)
        self.assertEqual(failures, [])
        self.assertEqual(scan["scannedFiles"], 2)
        self.assertEqual(
            scan["byPattern"],
            {"color_int": 0, "rgba_literal": 0, "hex_literal": 0, "named_color": 4},
        )
        named = [item for item in scan["occurrences"] if item["pattern"] == "named_color"]
        self.assertEqual(
            [(item["file"], item["line"], item["column"], item["literal"]) for item in named],
            [
                ("apps/demo/src/main/Chained.kt", 2, 9, "Color.White"),
                ("apps/demo/src/main/Chained.kt", 3, 9, "Color.Black"),
                ("apps/demo/src/main/Chained.kt", 4, 9, "Color.Transparent"),
                ("apps/demo/src/main/Chained.kt", 5, 9, "Color.White"),
            ],
        )


class TokenMutationTests(CheckerTestCase):
    def test_kotlin_color_and_alpha_mutations_fail(self):
        cases = (
            ('bg = colorToken("#0A0E17")', 'bg = colorToken("#0A0E18")', "meta.colors.dark.bg"),
            (
                'surface = colorToken("rgba(22, 29, 44, 0.74)")',
                'surface = colorToken("rgba(22, 29, 44, 0.75)")',
                "meta.colors.dark.surface",
            ),
            (
                'rgba(12, 18, 32, 0.90)',
                'rgba(12, 18, 32, 0.91)',
                "meta.colors.alwaysDarkSurfaces.safetyOrbBg",
            ),
        )
        for old, new, expected_path in cases:
            with self.subTest(expected_path=expected_path):
                root = self.make_temp_root()
                self.mutate_file(root / TOKENS_RELATIVE, old, new)
                code, payload = self.invoke("--root", root, "--json")
                self.assertEqual(code, 1)
                self.assert_has_failure(payload, "parity_mismatch", path=expected_path)

    def test_upstream_color_mutation_fails_parity_and_lock(self):
        root = self.make_temp_root()
        self.mutate_file(
            root / UPSTREAM_RELATIVE / "design-tokens.json",
            '"bg": "#0A0E17"',
            '"bg": "#0A0E18"',
        )
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "upstream_lock_mismatch")
        self.assert_has_failure(payload, "parity_mismatch", path="meta.colors.dark.bg")

    def test_typography_size_line_height_and_letter_spacing_mutations_fail(self):
        cases = (
            ("fontSizeSp = 20f,", "fontSizeSp = 21f,", "meta.typography.scale.pageTitle.size"),
            (
                "lineHeightMultiplier = 1.48f,",
                "lineHeightMultiplier = 1.49f,",
                "meta.typography.scale.body.lineHeight",
            ),
            ("letterSpacingEm = -0.02f,", "letterSpacingEm = -0.01f,", "meta.typography.scale.pageTitle.letterSpacing"),
            ('"size": 20', '"size": 21', "meta.typography.scale.pageTitle.size"),
        )
        for old, new, expected_path in cases:
            with self.subTest(expected_path=expected_path):
                root = self.make_temp_root()
                target = (
                    root / UPSTREAM_RELATIVE / "design-tokens.json"
                    if old.startswith('"size"')
                    else root / TOKENS_RELATIVE
                )
                self.mutate_file(target, old, new)
                code, payload = self.invoke("--root", root, "--json")
                self.assertEqual(code, 1)
                self.assert_has_failure(payload, "parity_mismatch", path=expected_path)

    def test_weight_mutations_fail(self):
        root = self.make_temp_root()
        self.mutate_file(root / TOKENS_RELATIVE, "SEMIBOLD(600),", "SEMIBOLD(650),")
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "parity_mismatch", path="meta.typography.scale.pageTitle.weight")
        root = self.make_temp_root()
        self.mutate_file(root / TOKENS_RELATIVE, "const val MEDIUM = 500", "const val MEDIUM = 501")
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "parity_mismatch", path="meta.weights.medium")

    def test_spacing_radii_control_and_hud_mutations_fail(self):
        cases = (
            ("cardPadSmDp = 14,", "cardPadSmDp = 15,", "meta.spacing.cardPadSm"),
            ("cardLgDp = 18,", "cardLgDp = 19,", "meta.radii.lg"),
            ("controlXsDp = 999,", "controlXsDp = 1000,", "tokens.radii.controlXsDp"),
            ("heightDp = 22,", "heightDp = 23,", "meta.controlScale.xs.height"),
            ("hudOverlayDp = 14,", "hudOverlayDp = 15,", "tokens.radii.hudOverlayDp"),
        )
        for old, new, expected_path in cases:
            with self.subTest(expected_path=expected_path):
                root = self.make_temp_root()
                self.mutate_file(root / TOKENS_RELATIVE, old, new)
                code, payload = self.invoke("--root", root, "--json")
                self.assertEqual(code, 1)
                self.assert_has_failure(payload, "parity_mismatch", path=expected_path)

    def test_motion_icon_roles_and_always_dark_mutations_fail(self):
        cases = (
            ("fastMs = 150,", "fastMs = 151,", "meta.motion.fastMs"),
            ("picoCompositorEyeGazeLatencyMs = 16,", "picoCompositorEyeGazeLatencyMs = 17,", "tokens.motion.picoCompositorEyeGazeLatencyMs"),
            ('const val VERSION = "2.1.1"', 'const val VERSION = "2.1.2"', "meta.iconLibrary.version"),
            ("listOf(12, 14, 16, 17, 18, 19)", "listOf(12, 14, 16, 18, 19)", "tokens.iconLibrary.allowedDisplaySizesPx"),
            ('DIAGNOSTICS("diagnostics"),', 'DIAGNOSTICS("telemetry"),', "meta.roleDomains"),
            ("const val SAFETY_ORB_SIZE_PT = 46", "const val SAFETY_ORB_SIZE_PT = 47", "meta.colors.alwaysDarkSurfaces.safetyOrbSizePt"),
            ('const val CSS_COLOR_SCHEME = "only dark"', 'const val CSS_COLOR_SCHEME = "light dark"', "tokens.alwaysDark.colorScheme"),
        )
        for old, new, expected_path in cases:
            with self.subTest(expected_path=expected_path):
                root = self.make_temp_root()
                self.mutate_file(root / TOKENS_RELATIVE, old, new)
                code, payload = self.invoke("--root", root, "--json")
                self.assertEqual(code, 1)
                self.assert_has_failure(payload, "parity_mismatch", path=expected_path)

    def test_missing_and_malformed_inputs_fail_closed(self):
        root = self.make_temp_root()
        (root / TOKENS_RELATIVE).unlink()
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "token_source_missing")
        self.assertFalse(payload["upstreamLock"]["ok"])

        root = self.make_temp_root()
        (root / UPSTREAM_RELATIVE / "design-tokens.json").unlink()
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "upstream_design_tokens_missing")

        root = self.make_temp_root()
        self.write_text(root / UPSTREAM_RELATIVE / "design-tokens.json", "{ broken json")
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "upstream_design_tokens_invalid_json")

        root = self.make_temp_root()
        self.mutate_file(
            root / UPSTREAM_RELATIVE / "design-tokens.json",
            '"bg": "#0A0E17"',
            '"bg": "rgb(10, 14, 23)"',
        )
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "parity_unparseable", path="meta.colors.dark.bg")

        root = self.make_temp_root()
        self.mutate_file(root / TOKENS_RELATIVE, 'fg = colorToken("#F4F7FC"),', "")
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "token_source_unparseable", path="tokens.colors")

        root = self.make_temp_root()
        css_path = root / UPSTREAM_RELATIVE / "tokens.css"
        self.write_text(css_path, css_path.read_text(encoding="utf-8") + "\n/* tampered */\n")
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "upstream_lock_mismatch")

        root = self.make_temp_root()
        self.mutate_file(
            root / TOKENS_RELATIVE,
            "UPSTREAM_TOKENS_JSON_SHA256 =\n        \"E064AC5FD228626EAA00893B815EAF2F2666779B67F9A30517B9753D88F0027E\"",
            "UPSTREAM_TOKENS_JSON_SHA256 =\n        \"0000000000000000000000000000000000000000000000000000000000000000\"",
        )
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "upstream_lock_pin_mismatch")

        root = self.make_temp_root()
        shutil.rmtree(root / "apps")
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "apps_missing")


class ColorGateTests(CheckerTestCase):
    def test_whitelist_active_expiry_boundary_and_expired_failure(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(root / FIXTURE_FILE, "val c = Color(0xFF112233)\n")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color(0xFF112233)": 1}),
        )
        code, payload = self.invoke("--root", root, "--today", "2027-03-30", "--json")
        self.assertEqual(code, 0, payload["failures"])
        self.assertEqual(payload["hardcodedColors"]["baselineCount"], 1)
        self.assertEqual(payload["hardcodedColors"]["waivedCount"], 1)
        code, payload = self.invoke("--root", root, "--today", "2027-03-31", "--json")
        self.assertEqual(code, 0)
        code, payload = self.invoke("--root", root, "--today", "2027-04-01", "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "whitelist_expired")
        self.assertEqual(len(payload["hardcodedColors"]["expiredWhitelistEntries"]), 1)

    def test_nonzero_whitelist_fixture_waives_every_baseline_color(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(
            root / FIXTURE_FILE,
            'val a = Color(0xFF112233)\n'
            'val b = "#AABBCC"\n'
            'val c = "rgba(10, 14, 22, 0.64)"\n'
            'val d = Color.White\n',
        )
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({
                "Color(0xFF112233)": 1,
                "#AABBCC": 1,
                "rgba(10, 14, 22, 0.64)": 1,
                "Color.White": 1,
            }),
        )
        for today in ("2027-03-30", "2027-03-31"):
            with self.subTest(today=today):
                code, payload = self.invoke("--root", root, "--today", today, "--json")
                self.assertEqual(code, 0, payload["failures"])
                colors = payload["hardcodedColors"]
                self.assertEqual(colors["mode"], "whitelist")
                self.assertGreater(colors["baselineCount"], 0)
                self.assertEqual(colors["baselineCount"], 4)
                self.assertGreater(colors["waivedCount"], 0)
                self.assertEqual(colors["waivedCount"], colors["baselineCount"])
                self.assertEqual(
                    colors["byPattern"],
                    {"color_int": 1, "rgba_literal": 1, "hex_literal": 1, "named_color": 1},
                )
                self.assertEqual(colors["violations"], [])
                self.assertEqual(colors["staleWhitelistEntries"], [])
                self.assertEqual(colors["expiredWhitelistEntries"], [])
                self.assertEqual(colors["configIssues"], [])

    def test_empty_whitelist_zero_baseline_passes_before_and_after_expiry(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(root / FIXTURE_FILE, "val safe = 1\n")
        self.write_json(root / WHITELIST_RELATIVE, {"schemaVersion": 1, "entries": []})
        for today in (None, "2027-04-01"):
            with self.subTest(today=today):
                args = ["--root", root, "--json"] if today is None else [
                    "--root", root, "--today", today, "--json",
                ]
                code, payload = self.invoke(*args)
                self.assertEqual(code, 0, payload["failures"])
                self.assertTrue(payload["ok"])
                self.assertEqual(payload["verdict"], "PASSED")
                self.assertEqual(payload["exitCode"], 0)
                colors = payload["hardcodedColors"]
                self.assertEqual(colors["mode"], "whitelist")
                self.assertEqual(colors["baselineCount"], 0)
                self.assertEqual(colors["waivedCount"], 0)
                self.assertEqual(colors["occurrences"], [])
                self.assertEqual(colors["violations"], [])
                self.assertEqual(colors["staleWhitelistEntries"], [])
                self.assertEqual(colors["expiredWhitelistEntries"], [])
                self.assertEqual(colors["configIssues"], [])
                self.assertGreater(colors["scannedFiles"], 0)

    def test_empty_whitelist_fails_on_any_new_hardcoded_color(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        fixture = root / FIXTURE_FILE
        self.write_json(root / WHITELIST_RELATIVE, {"schemaVersion": 1, "entries": []})
        cases = (
            ("val c = Color(0xFF112233)\n", "Color(0xFF112233)", "color_int"),
            ('val c = "#AABBCC"\n', "#AABBCC", "hex_literal"),
            ('val c = "rgba(10, 14, 22, 0.64)"\n', "rgba(10, 14, 22, 0.64)", "rgba_literal"),
            ("val c = Color.White\n", "Color.White", "named_color"),
        )
        for source, literal, pattern in cases:
            with self.subTest(pattern=pattern):
                self.write_text(fixture, "val safe = 1\n")
                code, payload = self.invoke("--root", root, "--json")
                self.assertEqual(code, 0, payload["failures"])
                self.assertEqual(payload["hardcodedColors"]["baselineCount"], 0)
                self.write_text(fixture, source)
                code, payload = self.invoke("--root", root, "--json")
                self.assertEqual(code, 1)
                self.assertFalse(payload["ok"])
                self.assertEqual(payload["verdict"], "FAILED")
                self.assertEqual(payload["exitCode"], 1)
                self.assert_has_failure(payload, "hardcoded_color_unwaived", category="hardcoded_color")
                colors = payload["hardcodedColors"]
                self.assertEqual(colors["baselineCount"], 1)
                self.assertEqual(colors["waivedCount"], 0)
                self.assertEqual(len(colors["violations"]), 1)
                violation = colors["violations"][0]
                self.assertEqual(violation["code"], "hardcoded_color_unwaived")
                self.assertEqual(violation["file"], FIXTURE_FILE)
                self.assertEqual(violation["literal"], literal)
                self.assertEqual(violation["pattern"], pattern)
                self.assertEqual(violation["waiver"], "none")
                self.assertEqual(colors["staleWhitelistEntries"], [])
                self.assertEqual(colors["expiredWhitelistEntries"], [])

    def test_expired_whitelist_entry_fails_even_without_occurrences(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(root / FIXTURE_FILE, "val safe = 1\n")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color(0xFF112233)": 1}, expires="2026-01-01"),
        )
        code, payload = self.invoke("--root", root, "--today", "2026-12-20", "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "whitelist_expired", path=f"whitelist:{FIXTURE_FILE}")
        self.assertEqual(payload["hardcodedColors"]["baselineCount"], 0)
        self.assertEqual(len(payload["hardcodedColors"]["staleWhitelistEntries"]), 1)

    def test_stale_whitelist_entry_fails_while_exact_match_passes(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        fixture = root / FIXTURE_FILE
        self.write_text(fixture, "val c = Color(0xFF112233)\n")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color(0xFF112233)": 1}),
        )
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 0, payload["failures"])
        self.assertEqual(payload["hardcodedColors"]["staleWhitelistEntries"], [])
        self.assertEqual(payload["hardcodedColors"]["violations"], [])
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color(0xFF112233)": 2}),
        )
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        expected_path = f"whitelist:{FIXTURE_FILE}:Color(0xFF112233)"
        self.assert_has_failure(payload, "stale_whitelist_entry", path=expected_path)
        self.assertEqual(
            payload["hardcodedColors"]["staleWhitelistEntries"],
            [{
                "file": FIXTURE_FILE,
                "literal": "Color(0xFF112233)",
                "allowed": 2,
                "actual": 1,
            }],
        )
        stale = [
            item for item in payload["hardcodedColors"]["violations"]
            if item["code"] == "stale_whitelist_entry"
        ]
        self.assertEqual(len(stale), 1)
        self.assertEqual(
            (stale[0]["path"], stale[0]["file"], stale[0]["literal"],
             stale[0]["expected"], stale[0]["actual"], stale[0]["allowed"]),
            (expected_path, FIXTURE_FILE, "Color(0xFF112233)", 2, 1, 2),
        )

    def test_missing_or_ghost_whitelist_target_fails_as_stale(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        fixture = root / FIXTURE_FILE
        self.write_text(fixture, "val safe = 1\n")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color(0xFF112233)": 1}),
        )
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(
            payload, "stale_whitelist_entry", path=f"whitelist:{FIXTURE_FILE}:Color(0xFF112233)"
        )
        ghost_file = "apps/demo/src/main/Ghost.kt"
        document = self.single_whitelist_entry({"Color(0xFF112233)": 1})
        document["entries"][0]["file"] = ghost_file
        self.write_json(root / WHITELIST_RELATIVE, document)
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(
            payload, "stale_whitelist_entry", path=f"whitelist:{ghost_file}:Color(0xFF112233)"
        )
        self.assertFalse((root / ghost_file).exists())

    def test_new_or_excess_hardcoded_color_fails_whitelist(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        fixture = root / FIXTURE_FILE
        self.write_text(fixture, "val c = Color(0xFF112233)\n")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color(0xFF112233)": 1}),
        )
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 0)
        self.write_text(fixture, "val c = Color(0xFF112233)\nval d = #AABBCC\n")
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "hardcoded_color_unwaived")
        self.write_text(fixture, "val c = Color(0xFF112233)\nval d = Color(0xFF112233)\n")
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        violations = payload["hardcodedColors"]["violations"]
        self.assertEqual(len(violations), 1)
        self.assertEqual(violations[0]["waiver"], "whitelist")
        self.assertEqual(payload["hardcodedColors"]["waivedCount"], 1)

    def test_invalid_whitelist_inputs_fail_closed(self):
        cases = (
            ("missing owner", lambda entry: entry.pop("owner"), "whitelist_invalid"),
            ("placeholder ticket", lambda entry: entry.update({"ticket": "TODO"}), "whitelist_invalid"),
            ("bad date", lambda entry: entry.update({"expiresOn": "2027-02-30"}), "whitelist_invalid"),
            ("unknown key", lambda entry: entry.update({"extra": 1}), "whitelist_invalid"),
            ("non apps path", lambda entry: entry.update({"file": "packages/x.kt"}), "whitelist_invalid"),
            ("zero count", lambda entry: entry.update({"literals": {"Color(0xFF112233)": 0}}), "whitelist_invalid_count"),
            ("bad literal", lambda entry: entry.update({"literals": {"0xFF112233": 1}}), "whitelist_invalid_literal"),
            ("bad named literal", lambda entry: entry.update({"literals": {"Color.white": 1}}), "whitelist_invalid_literal"),
        )
        for label, mutate, expected_code in cases:
            with self.subTest(label=label):
                root = self.make_temp_root(copy_default_whitelist=False)
                self.write_text(root / FIXTURE_FILE, "val c = Color(0xFF112233)\n")
                document = self.single_whitelist_entry({"Color(0xFF112233)": 1})
                mutate(document["entries"][0])
                self.write_json(root / WHITELIST_RELATIVE, document)
                code, payload = self.invoke("--root", root, "--json")
                self.assertEqual(code, 1)
                self.assert_has_failure(payload, expected_code)
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(root / FIXTURE_FILE, "val c = Color(0xFF112233)\n")
        self.write_json(root / WHITELIST_RELATIVE, {"schemaVersion": 1, "entries": []})
        entry = self.single_whitelist_entry({"Color(0xFF112233)": 1})["entries"][0]
        self.write_json(root / WHITELIST_RELATIVE, {"schemaVersion": 1, "entries": [entry, entry]})
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "whitelist_duplicate_file")
        self.write_text(root / WHITELIST_RELATIVE, "{not json")
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "whitelist_invalid_json")
        (root / WHITELIST_RELATIVE).unlink()
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "whitelist_missing")

    def test_base_state_allows_existing_blocks_new_and_validates_input(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        fixture = root / FIXTURE_FILE
        self.write_text(fixture, "val c = Color(0xFF112233)\nval d = #AABBCC\n")
        base_state = {
            "schemaVersion": 1,
            "baseline": [
                {"file": FIXTURE_FILE, "literal": "Color(0xFF112233)", "count": 1},
                {"file": FIXTURE_FILE, "literal": "#AABBCC", "count": 1},
            ],
        }
        base_path = root / "base_state.json"
        self.write_json(base_path, base_state)
        code, payload = self.invoke("--root", root, "--base-state", base_path, "--json")
        self.assertEqual(code, 0, payload["failures"])
        self.assertEqual(payload["hardcodedColors"]["mode"], "baseState")
        self.assertEqual(payload["hardcodedColors"]["waivedCount"], 2)
        self.write_text(fixture, "val c = Color(0xFF112233)\nval d = #AABBCC\nval e = Color(0xFF445566)\n")
        code, payload = self.invoke("--root", root, "--base-state", base_path, "--json")
        self.assertEqual(code, 1)
        violation = payload["hardcodedColors"]["violations"]
        self.assertEqual(len(violation), 1)
        self.assertEqual(violation[0]["waiver"], "none")
        self.write_text(fixture, "val c = Color(0xFF112233)\nval c2 = Color(0xFF112233)\nval d = #AABBCC\n")
        code, payload = self.invoke("--root", root, "--base-state", base_path, "--json")
        self.assertEqual(code, 1)
        violation = payload["hardcodedColors"]["violations"]
        self.assertEqual(len(violation), 1)
        self.assertEqual(violation[0]["waiver"], "baseState")
        self.write_text(fixture, "val c = Color(0xFF112233)\n")
        code, payload = self.invoke("--root", root, "--base-state", base_path, "--json")
        self.assertEqual(code, 0, payload["failures"])
        self.assertEqual(len(payload["hardcodedColors"]["staleBaseEntries"]), 1)
        self.assertEqual(payload["hardcodedColors"]["violations"], [])
        self.write_text(base_path, "{broken")
        code, payload = self.invoke("--root", root, "--base-state", base_path, "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "base_state_invalid_json")
        code, payload = self.invoke("--root", root, "--base-state", root / "missing.json", "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(payload, "base_state_missing")

    def test_named_color_whitelist_exact_stale_and_unwaived_json(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        fixture = root / FIXTURE_FILE
        self.write_text(fixture, "val c = Color.White\n")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color.White": 1}),
        )
        code, payload = self.invoke("--root", root, "--today", "2027-03-30", "--json")
        self.assertEqual(code, 0, payload["failures"])
        colors = payload["hardcodedColors"]
        self.assertEqual(colors["baselineCount"], 1)
        self.assertEqual(colors["waivedCount"], 1)
        self.assertEqual(colors["byPattern"]["named_color"], 1)
        self.assertEqual(colors["occurrences"][0]["pattern"], "named_color")
        self.assertEqual(colors["occurrences"][0]["literal"], "Color.White")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color.White": 2}),
        )
        code, payload = self.invoke("--root", root, "--today", "2027-03-30", "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(
            payload, "stale_whitelist_entry", path=f"whitelist:{FIXTURE_FILE}:Color.White"
        )
        self.write_text(fixture, "val c = Color.White\nval d = Color.Black\n")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color.White": 1}),
        )
        code, payload = self.invoke("--root", root, "--today", "2027-03-30", "--json")
        self.assertEqual(code, 1)
        violations = [
            item for item in payload["hardcodedColors"]["violations"]
            if item["code"] == "hardcoded_color_unwaived"
        ]
        self.assertEqual(len(violations), 1)
        self.assertEqual(violations[0]["pattern"], "named_color")
        self.assertEqual(violations[0]["literal"], "Color.Black")
        self.assertEqual(violations[0]["waiver"], "none")

    def test_chained_companion_named_color_whitelist_stale_and_unwaived_json(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        fixture = root / FIXTURE_FILE
        self.write_text(fixture, "val c = Color.Companion.White\n")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color.White": 1}),
        )
        code, payload = self.invoke("--root", root, "--today", "2027-03-30", "--json")
        self.assertEqual(code, 0, payload["failures"])
        colors = payload["hardcodedColors"]
        self.assertEqual(colors["baselineCount"], 1)
        self.assertEqual(colors["waivedCount"], 1)
        self.assertEqual(colors["byPattern"]["named_color"], 1)
        self.assertEqual(colors["occurrences"][0]["pattern"], "named_color")
        self.assertEqual(colors["occurrences"][0]["literal"], "Color.White")
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color.White": 2}),
        )
        code, payload = self.invoke("--root", root, "--today", "2027-03-30", "--json")
        self.assertEqual(code, 1)
        self.assert_has_failure(
            payload, "stale_whitelist_entry", path=f"whitelist:{FIXTURE_FILE}:Color.White"
        )
        self.assertEqual(
            payload["hardcodedColors"]["staleWhitelistEntries"],
            [{"file": FIXTURE_FILE, "literal": "Color.White", "allowed": 2, "actual": 1}],
        )
        self.write_text(
            fixture,
            "val c = Color.Companion.White\nval d = Color.Companion.Black\n",
        )
        self.write_json(
            root / WHITELIST_RELATIVE,
            self.single_whitelist_entry({"Color.White": 1}),
        )
        code, payload = self.invoke("--root", root, "--today", "2027-03-30", "--json")
        self.assertEqual(code, 1)
        violations = [
            item for item in payload["hardcodedColors"]["violations"]
            if item["code"] == "hardcoded_color_unwaived"
        ]
        self.assertEqual(len(violations), 1)
        self.assertEqual(violations[0]["pattern"], "named_color")
        self.assertEqual(violations[0]["literal"], "Color.Black")
        self.assertEqual(violations[0]["waiver"], "none")

    def test_token_source_outside_apps_is_not_scanned(self):
        root = self.make_temp_root(copy_default_whitelist=False)
        self.write_text(
            root / "packages/spatial-core/src/main/kotlin/Tokens.kt",
            "val token = Color(0xFF123456)\n",
        )
        self.write_json(root / WHITELIST_RELATIVE, {"schemaVersion": 1, "entries": []})
        code, payload = self.invoke("--root", root, "--json")
        self.assertEqual(code, 0, payload["failures"])
        self.assertEqual(payload["hardcodedColors"]["baselineCount"], 0)


class CliTests(CheckerTestCase):
    def test_help_usage_errors_and_text_mode(self):
        helper = subprocess.run(
            [sys.executable, "-I", "-B", str(CHECKER_PATH), "--help"],
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        self.assertEqual(helper.returncode, 0)
        self.assertIn("--json", helper.stdout)
        self.assertIn("Exit codes", helper.stdout)
        usage_error = subprocess.run(
            [sys.executable, "-I", "-B", str(CHECKER_PATH), "--today", "not-a-date"],
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        self.assertEqual(usage_error.returncode, 2)
        unknown = subprocess.run(
            [sys.executable, "-I", "-B", str(CHECKER_PATH), "--bogus"],
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        self.assertEqual(unknown.returncode, 2)
        passed = subprocess.run(
            [sys.executable, "-I", "-B", str(CHECKER_PATH)],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        self.assertEqual(passed.returncode, 0, passed.stderr)
        self.assertTrue(passed.stdout.startswith("PASSED:"))
        root = self.make_temp_root()
        self.mutate_file(root / TOKENS_RELATIVE, "fastMs = 150,", "fastMs = 151,")
        failed_json = subprocess.run(
            [sys.executable, "-I", "-B", str(CHECKER_PATH), "--root", str(root), "--json"],
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        self.assertEqual(failed_json.returncode, 1)
        payload = json.loads(failed_json.stdout)
        self.assertFalse(payload["ok"])
        self.assertEqual(payload["exitCode"], 1)
        failed_text = subprocess.run(
            [sys.executable, "-I", "-B", str(CHECKER_PATH), "--root", str(root)],
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        self.assertEqual(failed_text.returncode, 1)
        self.assertTrue(failed_text.stdout.startswith("FAILED:"))


if __name__ == "__main__":
    unittest.main()
