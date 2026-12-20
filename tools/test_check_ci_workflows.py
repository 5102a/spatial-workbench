"""Static and mock tests for the workflow-embedded CI Complete gate."""

import ast
import json
import re
import textwrap
import unittest
from pathlib import Path
from unittest.mock import patch

try:
    from .check_contract_matrix import parse_yaml
except ImportError:
    from check_contract_matrix import parse_yaml

REPO = Path(__file__).resolve().parents[1]
DOCS_WORKFLOW = REPO / ".github/workflows/docs.yml"
ANDROID_WORKFLOW = REPO / ".github/workflows/android.yml"
H1_SDK_COMMIT = "d08e1fda633a8ad3d09674634bfd5a9e56290613"
H1_SDK_BASE_URL = (
    "https://raw.githubusercontent.com/5102a/aether-desk/"
    f"{H1_SDK_COMMIT}/sdk/android/maven/com/aetherdesk/aether-client-sdk/0.8.4"
)
# Upstream SHA256SUMS.txt records the Windows CRLF hash for .pom, whereas the
# immutable Git blob served by raw.githubusercontent.com at H1_SDK_COMMIT uses LF.
H1_SDK_POM_CRLF_SHA256 = (
    "28567220ef0341b15f31181e1a0823b1fb7ef9e61e8dca35d89d548f078d3af8"
)
H1_SDK_POM_RAW_LF_SHA256 = (
    "636f44cf0f1c6fe67c6948f28b3e2393d198fba44bf195867c8f8d1ea3d658f3"
)
H1_SDK_AAR_SHA256 = (
    "b1ea910625662f50da6220f95f5456b9e446b0f370678c5e1f5232f2183dfce9"
)
H1_SDK_AAR_BYTES = "9019170"
H1_SDK_MODULE_SHA256 = (
    "dee70132c1565ae9fd1fa8647a15424311b3b1b3b1e684dc392a6efd2102fc5e"
)
H1_SDK_DOWNLOAD_STEP_NAME = (
    "Download pinned Aether SDK 0.8.4 from aether-desk static dir"
)
H1_SDK_PREFLIGHT_STEP_NAME = "Preflight mavenLocal Aether SDK dependency"
H1_SDK_FORBIDDEN_AUTH_PATTERNS = (
    ("secrets.", re.compile(r"\bsecrets\.")),
    ("GH_TOKEN", re.compile(r"\bGH_TOKEN\b")),
    ("GITHUB_TOKEN", re.compile(r"\bGITHUB_TOKEN\b")),
    ("Authorization", re.compile(r"\bAuthorization\b", re.IGNORECASE)),
)
H1_SDK_FORBIDDEN_BYPASS_PATTERNS = (
    ("|| true", re.compile(r"\|\|\s*true\b")),
    ("2>/dev/null", re.compile(r"2>\s*/dev/null\b")),
    ("exit 0", re.compile(r"^\s*exit\s+0\b", re.MULTILINE)),
)


def validate_android_h1_sdk_pin(raw_text):
    """Return structural or anti-bypass violations for the H1 SDK pin step."""
    errors = []
    for label, pattern in H1_SDK_FORBIDDEN_AUTH_PATTERNS:
        if pattern.search(raw_text):
            errors.append(f"android workflow must not reference credential token: {label}")

    document = parse_yaml(raw_text)
    jobs = document.get("jobs", {})
    android_job = jobs.get("android")
    if not isinstance(android_job, dict):
        return errors + ["missing android job"]

    steps = android_job.get("steps", [])
    download_index = next(
        (
            index
            for index, step in enumerate(steps)
            if isinstance(step, dict) and step.get("name") == H1_SDK_DOWNLOAD_STEP_NAME
        ),
        None,
    )
    preflight_index = next(
        (
            index
            for index, step in enumerate(steps)
            if isinstance(step, dict) and step.get("name") == H1_SDK_PREFLIGHT_STEP_NAME
        ),
        None,
    )
    if download_index is None:
        return errors + [f"missing step: {H1_SDK_DOWNLOAD_STEP_NAME}"]
    if preflight_index is None:
        return errors + [f"missing step: {H1_SDK_PREFLIGHT_STEP_NAME}"]
    if download_index >= preflight_index:
        errors.append("H1 SDK download step must run before Preflight step")

    step = steps[download_index]
    if "continue-on-error" in step:
        errors.append("H1 SDK download step must not set continue-on-error")
    if "if" in step:
        errors.append("H1 SDK download step must not be conditional")

    env = step.get("env")
    if not isinstance(env, dict):
        errors.append("H1 SDK download step must declare pinned env constants")
        env = {}

    if env.get("AETHER_SDK_COMMIT") != H1_SDK_COMMIT:
        errors.append("AETHER_SDK_COMMIT must pin exact commit SHA")
    if env.get("AETHER_SDK_BASE_URL") != H1_SDK_BASE_URL:
        errors.append("AETHER_SDK_BASE_URL must pin exact raw aether-desk static dir URL")
    if env.get("EXPECTED_POM_SHA256") != H1_SDK_POM_RAW_LF_SHA256:
        errors.append("EXPECTED_POM_SHA256 must pin raw LF Git blob SHA-256")
    if env.get("EXPECTED_POM_SHA256") == H1_SDK_POM_CRLF_SHA256:
        errors.append("EXPECTED_POM_SHA256 must not use CRLF SHA256SUMS hash")
    if env.get("EXPECTED_AAR_SHA256") != H1_SDK_AAR_SHA256:
        errors.append("EXPECTED_AAR_SHA256 must pin authoritative AAR SHA-256")
    if str(env.get("EXPECTED_AAR_BYTES", "")) != H1_SDK_AAR_BYTES:
        errors.append("EXPECTED_AAR_BYTES must pin authoritative AAR byte size")
    if env.get("EXPECTED_MODULE_SHA256") != H1_SDK_MODULE_SHA256:
        errors.append("EXPECTED_MODULE_SHA256 must pin exact module SHA-256")

    run = step.get("run")
    if not isinstance(run, str):
        return errors + ["H1 SDK download step must define a shell run script"]

    for required_token in (
        "set -euo pipefail",
        "$HOME/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4",
        "curl -fsS",
        "sha256sum",
        "aether-client-sdk-0.8.4.pom",
        "aether-client-sdk-0.8.4.aar",
        "aether-client-sdk-0.8.4.module",
        "$EXPECTED_POM_SHA256",
        "$EXPECTED_AAR_SHA256",
        "$EXPECTED_MODULE_SHA256",
        "::error::H1_SDK_PIN_MISMATCH",
        "exit 1",
    ):
        if required_token not in run:
            errors.append(f"H1 SDK download script missing required token: {required_token}")

    for label, pattern in H1_SDK_FORBIDDEN_BYPASS_PATTERNS:
        if pattern.search(run):
            errors.append(f"H1 SDK download script contains forbidden bypass pattern: {label}")

    return errors


def embedded_scripts(text):
    return [
        textwrap.dedent(match)
        for match in re.findall(
            r"python3 -I -B - <<'PY'\n(.*?)\n\s*PY(?:\n|$)",
            text,
            re.S,
        )
    ]


def load_gate_namespace():
    scripts = embedded_scripts(DOCS_WORKFLOW.read_text(encoding="utf-8"))
    assert len(scripts) == 2, f"expected two embedded scripts, got {len(scripts)}"
    gate = scripts[1]
    tree = ast.parse(gate)
    selected = [
        node
        for node in tree.body
        if isinstance(node, (ast.Import, ast.ImportFrom, ast.Assign))
        or (
            isinstance(node, ast.FunctionDef)
            and node.name
            in {
                "metadata",
                "normalize_workflow_path",
                "valid_summary",
                "complete",
            }
        )
    ]
    module = ast.Module(body=selected, type_ignores=[])
    ast.fix_missing_locations(module)
    namespace = {}
    with patch.dict(
        "os.environ",
        {
            "RESULTS": '["success", "success"]',
            "GITHUB_RUN_ID": "900",
            "GITHUB_RUN_ATTEMPT": "1",
            "GITHUB_REPOSITORY": "5102a/spatial-workbench",
            "GITHUB_TOKEN": "test-token",
            "PR_HEAD": "1" * 40,
        },
        clear=False,
    ):
        exec(compile(module, "docs-gate.py", "exec"), namespace)
    return namespace


class FakeResponse:
    def __init__(self, status=200, payload=None, raw=None):
        self.status = status
        self._raw = (
            json.dumps(payload).encode("utf-8")
            if raw is None and payload is not None
            else (raw if raw is not None else b"")
        )

    def read(self):
        return self._raw

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


class WorkflowStaticTest(unittest.TestCase):
    def test_workflows_parse_and_actions_are_sha_pinned(self):
        sha_pin = re.compile(r"^[^@\s]+@[0-9a-f]{40}$")
        for path in (DOCS_WORKFLOW, ANDROID_WORKFLOW):
            with self.subTest(path=path.name):
                document = parse_yaml(path.read_text(encoding="utf-8"))
                self.assertIsInstance(document, dict)
                for job in document["jobs"].values():
                    for step in job.get("steps", []):
                        uses = step.get("uses")
                        if uses is not None:
                            self.assertRegex(uses, sha_pin)
                        self.assertNotIn("continue-on-error", step)

    def test_docs_workflow_targets_main_and_runs_gate_tests(self):
        document = parse_yaml(DOCS_WORKFLOW.read_text(encoding="utf-8"))
        triggers = document["on"]
        self.assertEqual(triggers["pull_request"]["branches"], ["main"])
        for path in (DOCS_WORKFLOW, ANDROID_WORKFLOW):
            with self.subTest(path=path.name):
                runs = [
                    step.get("run", "")
                    for job in parse_yaml(path.read_text(encoding="utf-8"))["jobs"].values()
                    for step in job.get("steps", [])
                ]
                self.assertTrue(
                    any("tools/test_check_ci_workflows.py" in run for run in runs),
                    f"{path.name} must run tools/test_check_ci_workflows.py",
                )

    def test_jobs_do_not_use_unpinned_reusable_workflows_or_continue_on_error(self):
        sha_pin = re.compile(r"^[^@\s]+@[0-9a-f]{40}$")
        for path in (DOCS_WORKFLOW, ANDROID_WORKFLOW):
            with self.subTest(path=path.name):
                for name, job in parse_yaml(path.read_text(encoding="utf-8"))["jobs"].items():
                    uses = job.get("uses")
                    if uses is not None:
                        self.assertRegex(uses, sha_pin, name)
                    self.assertNotIn("continue-on-error", job, name)

    def test_embedded_python_scripts_compile(self):
        scripts = embedded_scripts(DOCS_WORKFLOW.read_text(encoding="utf-8"))
        self.assertEqual(len(scripts), 2)
        for index, script in enumerate(scripts):
            with self.subTest(script=index):
                compile(script, f"docs-embedded-{index}.py", "exec")

    def test_ci_complete_keeps_main_gates_without_android_binding(self):
        document = parse_yaml(DOCS_WORKFLOW.read_text(encoding="utf-8"))
        job = document["jobs"]["ci-complete"]
        self.assertEqual(job["name"], "CI Complete")
        self.assertEqual(job["needs"], ["docs", "conventions"])
        self.assertEqual(job["timeout-minutes"], 2)
        step = next(
            row
            for row in job["steps"]
            if row.get("name") == "Verify every job in this run attempt"
        )
        self.assertEqual(
            step["env"]["PR_HEAD"], "${{ github.event.pull_request.head.sha }}"
        )
        self.assertNotIn("PR_MERGE_SHA", step["env"])
        script = embedded_scripts(DOCS_WORKFLOW.read_text(encoding="utf-8"))[1]
        self.assertNotIn("Android", script)
        for symbol in ("valid_android", "pull_request_matches", "is_sha40"):
            self.assertNotIn(symbol, script)
        self.assertIn('job["head_sha"] != os.environ["PR_HEAD"]', script)
        self.assertIn("HTTPSConnection", script)
        self.assertNotIn("subprocess", script)

    def test_android_workflow_fetches_full_history_schedules_utc_and_runs_gate_tests(self):
        raw_text = ANDROID_WORKFLOW.read_text(encoding="utf-8")
        document = parse_yaml(raw_text)
        schedule = document["on"].get("schedule")
        self.assertIsInstance(schedule, list)
        self.assertIn({"cron": "0 1 * * *"}, schedule)

        jobs = document["jobs"]
        self.assertEqual(jobs["contract-matrix"]["name"], "Contract matrix")
        self.assertEqual(
            jobs["android"]["name"], "Android unit tests, lint and debug APK"
        )
        for job_id in ("contract-matrix", "android"):
            steps = jobs[job_id]["steps"]
            checkouts = [
                step
                for step in steps
                if str(step.get("uses", "")).startswith("actions/checkout@")
            ]
            self.assertTrue(checkouts, f"{job_id} missing actions/checkout")
            for step in checkouts:
                fetch_depth = step.get("with", {}).get("fetch-depth")
                self.assertIs(type(fetch_depth), int, job_id)
                self.assertEqual(fetch_depth, 0, job_id)

        matrix_runs = "\n".join(
            step.get("run", "") for step in jobs["contract-matrix"]["steps"]
        )
        self.assertIn("tools/test_check_contract_gate.py", matrix_runs)
        self.assertIn("tools/check_contract_gate.py", matrix_runs)
        self.assertIn("--allowlist .github/scripts/contract-external-blockers.json", matrix_runs)
        self.assertIn("--base-allowlist", matrix_runs)
        self.assertIn("--base-state", matrix_runs)

        android_runs = "\n".join(
            step.get("run", "") for step in jobs["android"]["steps"]
        )
        self.assertIn("tools/test_check_h1_preflight.py", android_runs)
        self.assertIn("tools/check_h1_preflight.py", android_runs)
        self.assertIn("--allowlist .github/scripts/contract-external-blockers.json", android_runs)
        self.assertIn("--base-allowlist", android_runs)
        self.assertIn("--base-state", android_runs)

        scripts = embedded_scripts(raw_text)
        self.assertEqual(len(scripts), 1)
        compile(scripts[0], "android-embedded-0.py", "exec")

    def test_android_workflow_pins_public_aether_sdk_download_before_preflight(self):
        raw_text = ANDROID_WORKFLOW.read_text(encoding="utf-8")
        self.assertEqual(validate_android_h1_sdk_pin(raw_text), [])
        self.assertIn(H1_SDK_COMMIT, raw_text)
        self.assertIn(H1_SDK_BASE_URL, raw_text)
        self.assertIn(H1_SDK_POM_RAW_LF_SHA256, raw_text)
        self.assertIn(H1_SDK_AAR_SHA256, raw_text)
        self.assertIn(H1_SDK_MODULE_SHA256, raw_text)
        self.assertNotIn(H1_SDK_POM_CRLF_SHA256, raw_text)

    def test_h1_sdk_pin_validator_rejects_tampered_workflows(self):
        baseline = ANDROID_WORKFLOW.read_text(encoding="utf-8")
        cases = {
            "missing_download_step": baseline.replace(
                H1_SDK_DOWNLOAD_STEP_NAME, "Other step"
            ),
            "wrong_commit": baseline.replace(H1_SDK_COMMIT, "0" * 40),
            "wrong_aar_sha": baseline.replace(H1_SDK_AAR_SHA256, "a" * 64),
            "crlf_pom_sha": baseline.replace(
                H1_SDK_POM_RAW_LF_SHA256, H1_SDK_POM_CRLF_SHA256
            ),
            "wrong_module_sha": baseline.replace(H1_SDK_MODULE_SHA256, "b" * 64),
            "swallow_or_true": baseline.replace(
                "exit 1\n            fi\n          }",
                "exit 1 || true\n            fi\n          }",
            ),
            "stderr_dev_null": baseline.replace(
                "curl -fsS", "curl -fsS 2>/dev/null"
            ),
            "continue_on_error": baseline.replace(
                "        id: download_aether_sdk\n",
                "        id: download_aether_sdk\n        continue-on-error: true\n",
            ),
            "secrets_reference": baseline.replace(
                "curl -fsS", 'curl -fsS -H "X-Key: ${{ secrets.SDK_KEY }}"'
            ),
            "github_token_reference": baseline.replace(
                "curl -fsS", 'curl -fsS -H "Authorization: Bearer $GITHUB_TOKEN"'
            ),
        }
        for label, mutated in cases.items():
            with self.subTest(case=label):
                self.assertNotEqual(mutated, baseline)
                self.assertTrue(
                    validate_android_h1_sdk_pin(mutated),
                    f"expected mutation {label} to fail validation",
                )

        # Moving download step after preflight must also fail.
        download_marker = f"      - name: {H1_SDK_DOWNLOAD_STEP_NAME}\n"
        preflight_marker = f"      - name: {H1_SDK_PREFLIGHT_STEP_NAME}\n"
        gradle_marker = "      - name: Run Gradle unit tests, lint and assembleDebug\n"
        download_pos = baseline.index(download_marker)
        preflight_pos = baseline.index(preflight_marker)
        gradle_pos = baseline.index(gradle_marker)
        reordered = (
            baseline[:download_pos]
            + baseline[preflight_pos:gradle_pos]
            + baseline[download_pos:preflight_pos]
            + baseline[gradle_pos:]
        )
        self.assertTrue(validate_android_h1_sdk_pin(reordered))


class CompleteTest(unittest.TestCase):
    def setUp(self):
        self.namespace = load_gate_namespace()
        self.env = patch.dict(
            "os.environ",
            {
                "GITHUB_RUN_ID": "900",
                "GITHUB_RUN_ATTEMPT": "1",
                "GITHUB_REPOSITORY": "5102a/spatial-workbench",
                "GITHUB_TOKEN": "test-token",
                "PR_HEAD": "1" * 40,
            },
            clear=False,
        )
        self.env.start()
        self.addCleanup(self.env.stop)

    def test_complete_accepts_pr_head_and_rejects_other_heads(self):
        def jobs_page(head):
            jobs = [
                {
                    "id": 1,
                    "name": "docs",
                    "status": "completed",
                    "conclusion": "success",
                    "run_id": 900,
                    "run_attempt": 1,
                    "head_sha": head,
                },
                {
                    "id": 2,
                    "name": "conventions",
                    "status": "completed",
                    "conclusion": "success",
                    "run_id": 900,
                    "run_attempt": 1,
                    "head_sha": head,
                },
                {
                    "id": 3,
                    "name": "CI Complete",
                    "status": "in_progress",
                    "conclusion": None,
                    "run_id": 900,
                    "run_attempt": 1,
                    "head_sha": head,
                },
            ]
            return {"total_count": 3, "jobs": jobs}

        class Response:
            def __init__(self, payload):
                self.payload = payload
                self.status = 200

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

            def read(self):
                return json.dumps(self.payload).encode("utf-8")

        def connection_for(head):
            class Connection:
                def __init__(self, host, timeout=None):
                    pass

                def close(self):
                    pass

                def __enter__(self):
                    return self

                def __exit__(self, *args):
                    return False

                def request(self, *args, **kwargs):
                    pass

                def getresponse(self):
                    return Response(jobs_page(head))

            return Connection

        self.namespace["HTTPSConnection"] = connection_for("1" * 40)
        self.assertTrue(self.namespace["complete"]())

        self.namespace["HTTPSConnection"] = connection_for("3" * 40)
        with self.assertRaises(SystemExit) as context:
            self.namespace["complete"]()
        self.assertIn("Job identity does not match", str(context.exception))


class MetadataTest(unittest.TestCase):
    def setUp(self):
        self.namespace = load_gate_namespace()
        self.env = patch.dict(
            "os.environ",
            {
                "GITHUB_TOKEN": "test-token",
                "GITHUB_REPOSITORY": "5102a/spatial-workbench",
            },
            clear=False,
        )
        self.env.start()
        self.addCleanup(self.env.stop)

    def test_normalize_workflow_path_accepts_github_suffixes(self):
        normalize = self.namespace["normalize_workflow_path"]
        self.assertEqual(
            normalize(".github/workflows/pr-agent-review.yml"),
            ".github/workflows/pr-agent-review.yml",
        )
        self.assertEqual(
            normalize(
                "5102a/spatial-workbench/.github/workflows/android.yml@main"
            ),
            ".github/workflows/android.yml",
        )
        self.assertIsNone(normalize(".github/workflows/nested/other.yml"))
        self.assertIsNone(normalize("README.md"))

    def test_metadata_uses_https_and_parses_json(self):
        seen = {}

        class Connection:
            def __init__(self, host, timeout=None):
                seen["host"] = host
                seen["timeout"] = timeout

            def close(self):
                pass

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

            def request(self, method, path, headers=None):
                seen["method"] = method
                seen["path"] = path
                seen["headers"] = headers

            def getresponse(self):
                return FakeResponse(status=200, payload={"ok": True})

        self.namespace["HTTPSConnection"] = Connection
        result = self.namespace["metadata"]("commits/abc/check-runs")
        self.assertEqual(result, {"ok": True})
        self.assertEqual(seen["host"], "api.github.com")
        self.assertEqual(seen["method"], "GET")
        self.assertEqual(seen["path"], "/repos/5102a/spatial-workbench/commits/abc/check-runs")
        self.assertEqual(seen["headers"]["Authorization"], "Bearer test-token")

    def test_metadata_non_200_fails(self):
        class Connection:
            def __init__(self, host, timeout=None):
                pass

            def close(self):
                pass

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

            def request(self, *args, **kwargs):
                pass

            def getresponse(self):
                return FakeResponse(status=403)

        self.namespace["HTTPSConnection"] = Connection
        with self.assertRaises(SystemExit) as context:
            self.namespace["metadata"]("commits/abc/check-runs")
        self.assertIn("HTTP 403", str(context.exception))

    def test_metadata_timeout_fails(self):
        class Connection:
            def __init__(self, host, timeout=None):
                pass

            def close(self):
                pass

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

            def request(self, *args, **kwargs):
                raise TimeoutError("timed out")

        self.namespace["HTTPSConnection"] = Connection
        with self.assertRaises(SystemExit) as context:
            self.namespace["metadata"]("commits/abc/check-runs")
        self.assertIn("failed or timed out", str(context.exception))

    def test_metadata_bad_json_fails(self):
        class Connection:
            def __init__(self, host, timeout=None):
                pass

            def close(self):
                pass

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

            def request(self, *args, **kwargs):
                pass

            def getresponse(self):
                return FakeResponse(status=200, raw=b"{not-json")

        self.namespace["HTTPSConnection"] = Connection
        with self.assertRaises(SystemExit) as context:
            self.namespace["metadata"]("commits/abc/check-runs")
        self.assertIn("Cannot parse review metadata", str(context.exception))


if __name__ == "__main__":
    unittest.main()
