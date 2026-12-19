"""Static and mock tests for the workflow-embedded CI Complete gate."""

import ast
import json
import re
import tempfile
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
ANDROID_PATH = ".github/workflows/android.yml"
_DEFAULT_PULL_REQUESTS = object()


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
                "is_sha40",
                "pull_request_matches",
                "valid_android",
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
            "PR_MERGE_SHA": "3" * 40,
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


class FakeConnection:
    def __init__(self, responses, raises=None):
        self.responses = responses
        self.raises = raises or {}
        self.requests = []
        self.timeout = None

    def __call__(self, host, timeout=None):
        self.timeout = timeout
        return self

    def request(self, method, path, headers=None):
        self.requests.append((method, path, headers))
        if path in self.raises:
            raise self.raises[path]

    def getresponse(self):
        if not self.responses:
            raise AssertionError(f"unexpected request: {self.requests[-1]}")
        return self.responses.pop(0)

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


def pr_event():
    return {
        "pull_request": {
            "number": 42,
            "user": {"login": "5102a"},
            "head": {
                "sha": "1" * 40,
                "ref": "feature/ci",
                "repo": {"full_name": "fork-owner/spatial-workbench"},
            },
            "base": {
                "sha": "2" * 40,
                "ref": "main",
                "repo": {"full_name": "5102a/spatial-workbench"},
            },
        }
    }


def android_run(
    run_id=700,
    attempt=1,
    status="completed",
    conclusion="success",
    head="1" * 40,
    base="2" * 40,
    number=42,
    repository="5102a/spatial-workbench",
    path=ANDROID_PATH,
    pull_requests=_DEFAULT_PULL_REQUESTS,
    head_branch="feature/ci",
):
    if pull_requests is _DEFAULT_PULL_REQUESTS:
        pull_requests = [
            {
                "number": number,
                "base": {"sha": base},
                "head": {"sha": head},
            }
        ]
    return {
        "id": run_id,
        "run_attempt": attempt,
        "head_sha": head,
        "head_branch": head_branch,
        "repository": {"full_name": repository},
        "head_repository": {"full_name": "fork-owner/spatial-workbench"},
        "event": "pull_request",
        "path": path,
        "status": status,
        "conclusion": conclusion,
        "pull_requests": pull_requests,
    }


def android_jobs(
    run_id=700,
    attempt=1,
    head="1" * 40,
    overrides=None,
):
    rows = [
        {
            "id": 11,
            "name": "Contract matrix",
            "status": "completed",
            "conclusion": "success",
            "run_id": run_id,
            "run_attempt": attempt,
            "head_sha": head,
        },
        {
            "id": 12,
            "name": "Android unit tests, lint and debug APK",
            "status": "completed",
            "conclusion": "success",
            "run_id": run_id,
            "run_attempt": attempt,
            "head_sha": head,
        },
    ]
    for override in overrides or []:
        rows[override["index"]].update(override["values"])
    return {"total_count": len(rows), "jobs": rows}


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

    def test_ci_complete_waits_for_android_and_checks_fork_safe_metadata(self):
        document = parse_yaml(DOCS_WORKFLOW.read_text(encoding="utf-8"))
        job = document["jobs"]["ci-complete"]
        self.assertEqual(job["name"], "CI Complete")
        self.assertEqual(job["timeout-minutes"], 50)
        step = next(
            row
            for row in job["steps"]
            if row.get("name") == "Verify every job in this run attempt"
        )
        self.assertEqual(step["env"]["PR_MERGE_SHA"], "${{ github.sha }}")
        script = embedded_scripts(DOCS_WORKFLOW.read_text(encoding="utf-8"))[1]
        self.assertIn("valid_android()", script)
        self.assertIn("HTTPSConnection", script)
        start = script.index("def valid_android():")
        end = script.index("def complete():")
        self.assertNotIn("head_repository", script[start:end])
        self.assertNotIn("subprocess", script)


class ValidAndroidTest(unittest.TestCase):
    def setUp(self):
        self.namespace = load_gate_namespace()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.event_path = Path(self.tmp.name) / "event.json"
        self.event_path.write_text(json.dumps(pr_event()), encoding="utf-8")
        self.env = patch.dict(
            "os.environ",
            {
                "GITHUB_EVENT_PATH": str(self.event_path),
                "GITHUB_TOKEN": "test-token",
                "GITHUB_REPOSITORY": "5102a/spatial-workbench",
                "GITHUB_RUN_ID": "900",
                "GITHUB_RUN_ATTEMPT": "1",
                "PR_HEAD": "1" * 40,
                "PR_MERGE_SHA": "3" * 40,
            },
            clear=False,
        )
        self.env.start()
        self.addCleanup(self.env.stop)

    def invoke(self, metadata_fn, monotonic_values=None, sleep_fn=None):
        times = iter(monotonic_values or [0.0, 1.0])
        namespace = self.namespace
        namespace["metadata"] = metadata_fn
        with patch.object(
            namespace["time"], "monotonic", side_effect=lambda: next(times, 1.0)
        ), patch.object(namespace["time"], "sleep", side_effect=sleep_fn or (lambda _: None)):
            namespace["valid_android"]()

    def test_success_for_exact_pr_head_and_fork_pr(self):
        calls = []

        def metadata(route):
            calls.append(route)
            if route.startswith("actions/runs?head_sha="):
                return {"workflow_runs": [android_run()]}
            if route == f"actions/runs/700/attempts/1/jobs?per_page=100":
                return android_jobs()
            raise AssertionError(route)

        self.invoke(metadata)
        self.assertEqual(calls[0], f"actions/runs?head_sha={'1' * 40}&event=pull_request&per_page=100")
        self.assertIn(
            f"actions/runs?head_sha={'3' * 40}&event=pull_request&per_page=100",
            calls,
        )
        self.assertEqual(len(calls), 3)

    def test_success_with_normalized_path_and_null_or_empty_pull_requests(self):
        for path, pull_requests in (
            (".github/workflows/android.yml@main", None),
            ("5102a/spatial-workbench/.github/workflows/android.yml@main", []),
        ):
            with self.subTest(path=path, pull_requests=pull_requests):
                def metadata(route):
                    if route.startswith("actions/runs?head_sha="):
                        return {
                            "workflow_runs": [
                                android_run(path=path, pull_requests=pull_requests)
                            ]
                        }
                    if route == "actions/runs/700/attempts/1/jobs?per_page=100":
                        return android_jobs()
                    raise AssertionError(route)

                self.invoke(metadata)

    def test_success_with_multiple_pull_requests_containing_current_pr(self):
        multiple = [
            {"number": 99, "base": {"sha": "8" * 40}, "head": {"sha": "9" * 40}},
            {
                "number": 42,
                "base": {"sha": "2" * 40},
                "head": {"sha": "1" * 40},
            },
        ]

        def metadata(route):
            if route.startswith("actions/runs?head_sha="):
                return {"workflow_runs": [android_run(pull_requests=multiple)]}
            if route == "actions/runs/700/attempts/1/jobs?per_page=100":
                return android_jobs()
            raise AssertionError(route)

        self.invoke(metadata)

    def test_success_for_merge_sha_run_and_matching_jobs(self):
        merge = "3" * 40
        calls = []
        matching_prs = [
            {
                "number": 42,
                "base": {"sha": "2" * 40},
                "head": {"sha": "1" * 40},
            }
        ]

        def metadata(route):
            calls.append(route)
            if route == f"actions/runs?head_sha={'1' * 40}&event=pull_request&per_page=100":
                return {"workflow_runs": []}
            if route == f"actions/runs?head_sha={merge}&event=pull_request&per_page=100":
                return {
                    "workflow_runs": [
                        android_run(head=merge, pull_requests=matching_prs)
                    ]
                }
            if route == "actions/runs/700/attempts/1/jobs?per_page=100":
                return android_jobs(head=merge)
            raise AssertionError(route)

        self.invoke(metadata)
        self.assertEqual(len(calls), 3)

    def test_merge_sha_run_without_pull_requests_binds_merge_and_succeeds(self):
        merge = "3" * 40

        def metadata(route):
            if route == f"actions/runs?head_sha={'1' * 40}&event=pull_request&per_page=100":
                return {"workflow_runs": []}
            if route == f"actions/runs?head_sha={merge}&event=pull_request&per_page=100":
                return {"workflow_runs": [android_run(head=merge, pull_requests=[])]}
            if route == "actions/runs/700/attempts/1/jobs?per_page=100":
                return android_jobs(head=merge)
            raise AssertionError(route)

        self.invoke(metadata)

    def test_merge_sha_run_with_mismatched_branch_fails(self):
        merge = "3" * 40

        def metadata(route):
            if route == f"actions/runs?head_sha={'1' * 40}&event=pull_request&per_page=100":
                return {"workflow_runs": []}
            if route == f"actions/runs?head_sha={merge}&event=pull_request&per_page=100":
                return {
                    "workflow_runs": [
                        android_run(
                            head=merge,
                            pull_requests=[],
                            head_branch="feature/other",
                        )
                    ]
                }
            raise AssertionError(route)

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("does not match this pull request", str(context.exception))

    def test_latest_run_is_selected_across_head_and_merge_queries(self):
        merge = "3" * 40
        matching_prs = [
            {
                "number": 42,
                "base": {"sha": "2" * 40},
                "head": {"sha": "1" * 40},
            }
        ]

        def metadata(route):
            if route == f"actions/runs?head_sha={'1' * 40}&event=pull_request&per_page=100":
                return {"workflow_runs": [android_run(run_id=699)]}
            if route == f"actions/runs?head_sha={merge}&event=pull_request&per_page=100":
                return {
                    "workflow_runs": [
                        android_run(
                            run_id=700,
                            head=merge,
                            pull_requests=matching_prs,
                        )
                    ]
                }
            if route == "actions/runs/700/attempts/1/jobs?per_page=100":
                return android_jobs(head=merge)
            raise AssertionError(route)

        self.invoke(metadata)

    def test_failed_android_conclusion_fails_gate(self):
        def metadata(route):
            if route.startswith("actions/runs?head_sha="):
                return {"workflow_runs": [android_run(conclusion="failure")]}
            raise AssertionError(route)

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("Android CI must succeed", str(context.exception))

    def test_missing_android_run_times_out(self):
        times = iter([0.0, 0.0, 99999.0])
        namespace = self.namespace
        namespace["metadata"] = lambda route: {"workflow_runs": []}
        with patch.object(
            namespace["time"], "monotonic", side_effect=lambda: next(times)
        ), patch.object(namespace["time"], "sleep", lambda _: None):
            with self.assertRaises(SystemExit) as context:
                namespace["valid_android"]()
        self.assertIn("Timed out waiting for Android CI", str(context.exception))

    def test_waiting_android_run_is_polled_until_success(self):
        responses = [
            {"workflow_runs": [android_run(status="in_progress", conclusion=None)]},
            {"workflow_runs": []},
            {"workflow_runs": [android_run(status="completed", conclusion="success")]},
            {"workflow_runs": []},
            android_jobs(),
        ]

        def metadata(route):
            return responses.pop(0)

        sleeps = []
        self.invoke(metadata, monotonic_values=[0.0, 1.0, 2.0, 3.0], sleep_fn=sleeps.append)
        self.assertEqual(sleeps, [15])
        self.assertEqual(responses, [])

    def test_mismatched_job_set_fails(self):
        def metadata(route):
            if route.startswith("actions/runs?head_sha="):
                return {"workflow_runs": [android_run()]}
            return {
                "total_count": 2,
                "jobs": [
                    {"id": 11, "name": "Contract matrix"},
                    {"id": 12, "name": "Other"},
                ],
            }

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("exactly the expected jobs", str(context.exception))

    def test_mismatched_head_fails(self):
        def metadata(route):
            return {"workflow_runs": [android_run(head="9" * 40)]}

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("does not match this pull request", str(context.exception))

    def test_mismatched_base_fails(self):
        def metadata(route):
            return {"workflow_runs": [android_run(base="8" * 40)]}

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("does not match this pull request", str(context.exception))

    def test_mismatched_pr_number_fails(self):
        def metadata(route):
            return {"workflow_runs": [android_run(number=99)]}

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("does not match this pull request", str(context.exception))

    def test_mismatched_run_attempt_job_fails(self):
        def metadata(route):
            if route.startswith("actions/runs?head_sha="):
                return {"workflow_runs": [android_run(attempt=2)]}
            if route == "actions/runs/700/attempts/2/jobs?per_page=100":
                return android_jobs(attempt=1)
            raise AssertionError(route)

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("did not succeed on this PR head", str(context.exception))

    def test_invalid_run_attempt_fails(self):
        def metadata(route):
            return {"workflow_runs": [android_run(attempt=0)]}

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("does not match this pull request", str(context.exception))

    def test_invalid_job_identity_fails(self):
        def metadata(route):
            if route.startswith("actions/runs?head_sha="):
                return {"workflow_runs": [android_run()]}
            if route == "actions/runs/700/attempts/1/jobs?per_page=100":
                return android_jobs(overrides=[{"index": 1, "values": {"head_sha": "9" * 40}}])
            raise AssertionError(route)

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("did not succeed on this PR head", str(context.exception))

    def test_complete_accepts_pr_head_and_merge_sha_job_identity(self):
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

        for head in ("1" * 40, "3" * 40):
            with self.subTest(head=head):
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

                namespace = self.namespace
                namespace["HTTPSConnection"] = Connection
                namespace["valid_android"] = lambda: None
                with patch.object(namespace["time"], "sleep", lambda _: None):
                    self.assertTrue(namespace["complete"]())

    def test_unexpected_workflow_path_fails(self):
        def metadata(route):
            if route.startswith("actions/runs?head_sha="):
                return {
                    "workflow_runs": [
                        android_run(path=".github/workflows/other.yml")
                    ]
                }
            raise AssertionError(route)

        times = iter([0.0, 0.0, 99999.0])
        namespace = self.namespace
        namespace["metadata"] = metadata
        with patch.object(
            namespace["time"], "monotonic", side_effect=lambda: next(times)
        ), patch.object(namespace["time"], "sleep", lambda _: None):
            with self.assertRaises(SystemExit) as context:
                namespace["valid_android"]()
        self.assertIn("Timed out waiting for Android CI", str(context.exception))

    def test_mismatched_repository_fails(self):
        def metadata(route):
            if route.startswith("actions/runs?head_sha="):
                return {
                    "workflow_runs": [
                        android_run(repository="other/spatial-workbench")
                    ]
                }
            raise AssertionError(route)

        with self.assertRaises(SystemExit) as context:
            self.invoke(metadata)
        self.assertIn("does not match this pull request", str(context.exception))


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
