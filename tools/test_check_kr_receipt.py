"""Offline tests for the KR3.1 receipt checker. No network and no repository writes."""

from contextlib import redirect_stderr, redirect_stdout
from copy import deepcopy
import base64
import hashlib
from io import StringIO
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_kr_receipt as checker


REPORT_CONTENT = "# Independent review\n\nDecision: CLEAN\n"
REPORT_SHA256 = "576bb2ed823a6f931294241d6e3713e0e51ad33765d74889a2736c900af26b36"
PUBLIC_KEY_B64 = "A6EHv/POEL4dcN0Y50vAmWfk1jCbpQ1fHdyGZBJVMbg="
PUBLIC_KEY_FINGERPRINT = "sha256:56475aa75463474c0285df5dbf2bcab73da651358839e9b77481b2eab107708c"
VALID_SIGNATURE = (
    "ed25519:eMDC1ykj+6H1xzBK3FDJ1fV5GvMpIzYzLvNgGU3gypAN5seMiUonjuov4hXsHIgchtnYj5sPdTO2fqbByGE0AQ=="
    + ":"
    + PUBLIC_KEY_FINGERPRINT
)


def sample_receipt():
    head_sha = "b" * 40
    base_sha = "a" * 40
    tree_sha = "c" * 40
    return {
        "schema_version": "kr31-receipt/v1",
        "requirement": {
            "id": "P0-01",
            "title": "SDK version pinning",
            "p0_scope": "Reproducible SDK resolution and ABI compliance",
            "out_of_scope": "Hosted runner provisioning",
            "owner": "worker-role",
            "reviewer": "independent-reviewer",
        },
        "candidate": {
            "repo": "5102a/spatial-workbench",
            "base_sha": base_sha,
            "head_sha": head_sha,
            "tree_sha": tree_sha,
            "branch": "feat/kr31-receipt-checker",
            "pr_number": 35,
            "generated_at": "2026-12-19T12:00:00+08:00",
        },
        "environment": {
            "runner": "local-isolated",
            "os": "Windows 11",
            "jdk": "17",
            "android_sdk": "35",
            "pico_sdk": "6.3.4",
            "abi": "arm64-v8a",
            "device": None,
        },
        "commands": [
            {
                "cwd": ".",
                "argv": ["python", "-X", "utf8", "-B", "tools/check_docs.py"],
                "exit_code": 0,
                "duration_ms": 575,
                "started_at": "2026-12-19T12:00:00+08:00",
                "finished_at": "2026-12-19T12:00:01+08:00",
                "stdout_sha256": "d" * 64,
                "stderr_sha256": "e" * 64,
                "raw_log_path": "logs/check_docs.stdout.log",
                "result": "passed",
            }
        ],
        "tests": {
            "total": 8,
            "passed": 8,
            "failed": 0,
            "skipped": 0,
            "errors": 0,
            "flaky_first_attempt": 0,
            "suites": [
                {
                    "name": "receipt-checker",
                    "file": "tools/test_check_kr_receipt.py",
                    "cases": 8,
                    "result": "passed",
                }
            ],
        },
        "artifacts": [
            {
                "kind": "test-report",
                "path": "artifacts/test-report.xml",
                "size_bytes": 128,
                "sha256": "f" * 64,
                "commit_sha": head_sha,
            }
        ],
        "device_runs": [],
        "models": {
            "configured": {
                "provider": "local-isolated",
                "model": "deepseek-v4.1-flash",
                "effort": "high",
                "config_path_redacted": "env:KR31_MODEL",
            },
            "runtime": {
                "reported_provider": "local-isolated",
                "reported_model": "deepseek-v4.1-flash",
                "reported_effort": "high",
                "evidence_sha256": "1" * 64,
                "observed_at": "2026-12-19T12:00:02+08:00",
            },
        },
        "tracing": {
            "aap_trace_id": None,
            "hub_trace_id": None,
            "pr_run_id": None,
            "run_attempt": None,
        },
        "independent_review": {
            "reviewer": "independent-reviewer",
            "role": "correctness",
            "reviewed_head_sha": head_sha,
            "reviewed_base_sha": base_sha,
            "reviewed_tree_sha": tree_sha,
            "decision": "CLEAN",
            "complete": True,
            "report_path": "reviews/P0-01.md",
            "report_sha256": REPORT_SHA256,
            "signature": VALID_SIGNATURE,
            "public_key": PUBLIC_KEY_B64,
            "public_key_fingerprint": PUBLIC_KEY_FINGERPRINT,
            "signed_at": "2026-12-19T12:05:00+08:00",
        },
        "conclusion": {
            "status": "accepted",
            "blocking_items": [],
            "unverified_items": [],
            "waivers": [],
        },
        "integrity": {
            "receipt_sha256": "4" * 64,
            "raw_inputs_sha256": ["5" * 64],
            "provenance": "automated-capture",
        },
    }


def write_receipt(directory, data):
    path = Path(directory, "receipt.json")
    path.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    return path


def run_cli(arguments):
    stdout = StringIO()
    stderr = StringIO()
    with redirect_stdout(stdout), redirect_stderr(stderr):
        status = checker.main(arguments)
    return status, stdout.getvalue(), stderr.getvalue()


def run_cli_subprocess(arguments):
    command = [sys.executable, "-B", str(Path(checker.__file__).resolve()), *arguments]
    completed = subprocess.run(
        command,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        timeout=30,
    )
    return completed.returncode, completed.stdout, completed.stderr


def create_evidence_files(directory, data):
    root = Path(directory)
    log_path = root / data["commands"][0]["raw_log_path"]
    log_path.parent.mkdir(parents=True, exist_ok=True)
    log_path.write_text("OK: layout and local Markdown paths\n", encoding="utf-8")
    data["commands"][0]["stdout_sha256"] = hashlib.sha256(log_path.read_bytes()).hexdigest()
    data["commands"][0]["raw_log_size_bytes"] = log_path.stat().st_size
    artifact_path = root / data["artifacts"][0]["path"]
    artifact_path.parent.mkdir(parents=True, exist_ok=True)
    artifact_path.write_bytes(b"<testsuite tests=\"8\" failures=\"0\"/>\n")
    data["artifacts"][0]["size_bytes"] = artifact_path.stat().st_size
    data["artifacts"][0]["sha256"] = hashlib.sha256(artifact_path.read_bytes()).hexdigest()
    report_path = root / data["independent_review"]["report_path"]
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_bytes(REPORT_CONTENT.encode("utf-8"))
    data["independent_review"]["report_sha256"] = hashlib.sha256(report_path.read_bytes()).hexdigest()


class ReceiptCheckerTest(unittest.TestCase):
    def test_complete_positive_and_json_output(self):
        data = sample_receipt()
        self.assertEqual(checker.validate_receipt(data), [])
        with tempfile.TemporaryDirectory() as directory:
            path = write_receipt(directory, data)
            before = path.read_bytes()
            status, stdout, stderr = run_cli([str(path)])
            self.assertEqual(status, 0)
            self.assertEqual(stderr, "")
            self.assertTrue(stdout.startswith("OK: KR3.1 receipt P0-01 accepted"))
            self.assertEqual(path.read_bytes(), before)
            status, stdout, stderr = run_cli(["--receipt", str(path), "--json"])
            self.assertEqual(status, 0)
            self.assertEqual(stderr, "")
            self.assertEqual(json.loads(stdout), {"valid": True, "errors": []})
            self.assertEqual(path.read_bytes(), before)

    def test_positive_with_device_run(self):
        data = sample_receipt()
        data["device_runs"] = [
            {
                "device_alias": "headset-a",
                "model": "PICO B3110",
                "pico_os": "6",
                "android_api": 36,
                "abi": "arm64-v8a",
                "build_fingerprint": "pico/swan/swan:16/API36",
                "app_version_code": "1",
                "install_result": "passed",
                "launch_result": "passed",
                "test_case": "connect-first-frame",
                "result": "passed",
                "evidence_paths": ["device/logcat.txt"],
                "evidence_hashes": ["6" * 64],
            }
        ]
        self.assertEqual(checker.validate_receipt(data), [])

    def test_sha_missing_or_invalid_is_rejected(self):
        mutations = (
            lambda data: data["candidate"].pop("head_sha"),
            lambda data: data["candidate"].__setitem__("head_sha", "B" * 40),
            lambda data: data["candidate"].__setitem__("head_sha", "b" * 39),
            lambda data: data["candidate"].__setitem__("base_sha", "latest"),
            lambda data: data["candidate"].__setitem__("tree_sha", 123),
        )
        for mutate in mutations:
            with self.subTest(mutate=mutate):
                data = sample_receipt()
                mutate(data)
                errors = checker.validate_receipt(data)
                self.assertTrue(any("candidate." in error for error in errors), errors)

    def test_model_receipt_missing_or_mismatched_is_rejected(self):
        data = sample_receipt()
        data["models"]["runtime"] = None
        errors = checker.validate_receipt(data)
        self.assertTrue(any("models.runtime" in error for error in errors), errors)
        data = sample_receipt()
        del data["models"]
        self.assertTrue(any("models" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["models"]["runtime"]["reported_model"] = "other-model"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("reported_model" in error for error in errors), errors)

    def test_manual_or_fabricated_markers_are_rejected(self):
        data = sample_receipt()
        data["integrity"]["provenance"] = "manual-pass"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("manual-pass" in error for error in errors), errors)
        data = sample_receipt()
        data["commands"][0]["manual_pass"] = True
        errors = checker.validate_receipt(data)
        self.assertTrue(any("manual or fabricated" in error for error in errors), errors)
        data = sample_receipt()
        data["tests"]["suites"][0]["name"] = "fabricated pass"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("fabricated" in error for error in errors), errors)
        data = sample_receipt()
        data["commands"][0]["argv"] = ["python", "|| true"]
        errors = checker.validate_receipt(data)
        self.assertTrue(any("suppression" in error for error in errors), errors)

    def test_skipped_or_suppressed_tests_are_rejected(self):
        data = sample_receipt()
        data["tests"]["total"] = 9
        data["tests"]["skipped"] = 1
        errors = checker.validate_receipt(data)
        self.assertTrue(any("tests.skipped" in error for error in errors), errors)
        for marker in ("@Ignore", "@Disabled", "@Suppress", "--skip-tests", "|| true"):
            with self.subTest(marker=marker):
                data = sample_receipt()
                data["commands"][0]["argv"] = ["python", marker]
                errors = checker.validate_receipt(data)
                self.assertTrue(any("suppression" in error for error in errors), errors)
        data = sample_receipt()
        data["tests"]["suites"][0]["result"] = "skipped"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("skipped or suppressed" in error for error in errors), errors)

    def test_failed_command_marked_passed_is_rejected(self):
        data = sample_receipt()
        data["commands"][0]["exit_code"] = 1
        errors = checker.validate_receipt(data)
        self.assertTrue(any("exit_code is non-zero" in error for error in errors), errors)
        data = sample_receipt()
        data["commands"][0]["result"] = "failed"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("must be 'passed'" in error for error in errors), errors)
        data = sample_receipt()
        data["commands"][0]["exit_code"] = "0"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("expected an integer" in error for error in errors), errors)

    def test_invalid_hash_formats_are_rejected(self):
        data = sample_receipt()
        data["commands"][0]["stdout_sha256"] = "D" * 64
        self.assertTrue(any("stdout_sha256" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["artifacts"][0]["sha256"] = "abc123"
        self.assertTrue(any("artifacts[0].sha256" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["independent_review"]["report_sha256"] = "0" * 63
        self.assertTrue(any("report_sha256" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["integrity"]["raw_inputs_sha256"] = ["not-a-hash"]
        self.assertTrue(any("raw_inputs_sha256" in error for error in checker.validate_receipt(data)))

    def test_test_count_mismatch_is_rejected(self):
        data = sample_receipt()
        data["tests"]["passed"] = 7
        errors = checker.validate_receipt(data)
        self.assertTrue(any("tests.total" in error for error in errors), errors)
        data = sample_receipt()
        data["tests"]["flaky_first_attempt"] = 1
        errors = checker.validate_receipt(data)
        self.assertTrue(any("flaky_first_attempt" in error for error in errors), errors)
        data = sample_receipt()
        data["tests"]["suites"][0]["result"] = "not_run"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("tests.suites[0].result" in error for error in errors), errors)

    def test_sensitive_fields_and_credentials_are_rejected(self):
        data = sample_receipt()
        data["environment"]["api_token"] = "redacted"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("sensitive field" in error for error in errors), errors)
        secrets = (
            "Authorization: Bearer abcdefghijklmnopqrstuvwxyz123456",
            "password=hunter2",
            "ghp_" + "A" * 30,
            "sk-proj-" + "B" * 24,
            "-----BEGIN OPENSSH " + "PRIVATE " + "KEY-----",
            "C:\\Users\\alice\\secret.txt",
            "https://example.com/?access_token=abcdef123456",
            "public host 8.8.8.8",
            "serial: PICO1234567890",
        )
        for value in secrets:
            with self.subTest(value=value):
                data = sample_receipt()
                data["requirement"]["title"] = value
                errors = checker.validate_receipt(data)
                self.assertTrue(any("sensitive" in error or "credential" in error for error in errors), errors)
        data = sample_receipt()
        data["environment"]["device"] = {"model": "PICO B3110", "public_ip": "8.8.8.8"}
        errors = checker.validate_receipt(data)
        self.assertTrue(any("environment.device.public_ip" in error for error in errors), errors)

    def test_missing_or_unsafe_evidence_paths_are_rejected(self):
        for value in ("", "../outside.log", "/absolute/path.log", "C:\\logs\\a.log", "logs\\a.log"):
            with self.subTest(value=value):
                data = sample_receipt()
                data["commands"][0]["raw_log_path"] = value
                errors = checker.validate_receipt(data)
                self.assertTrue(any("raw_log_path" in error for error in errors), errors)
        data = sample_receipt()
        del data["artifacts"][0]["path"]
        self.assertTrue(any("artifacts[0].path" in error for error in checker.validate_receipt(data)))

    def test_independent_review_requirements_are_rejected(self):
        data = sample_receipt()
        data["independent_review"]["signature"] = "ed25519:base64..."
        errors = checker.validate_receipt(data)
        self.assertTrue(any("signature" in error for error in errors), errors)
        data = sample_receipt()
        data["independent_review"].pop("signature")
        self.assertTrue(any("signature" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["independent_review"]["complete"] = False
        self.assertTrue(any("complete" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["independent_review"]["decision"] = "FINDINGS"
        self.assertTrue(any("decision" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["independent_review"]["reviewed_head_sha"] = "9" * 40
        self.assertTrue(any("reviewed_head_sha" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["independent_review"]["reviewer"] = data["requirement"]["owner"]
        self.assertTrue(any("reviewer" in error for error in checker.validate_receipt(data)))

    def test_cross_field_artifact_and_conclusion_rules(self):
        data = sample_receipt()
        data["artifacts"][0]["commit_sha"] = "9" * 40
        self.assertTrue(any("commit_sha" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["conclusion"]["status"] = "unverified"
        self.assertTrue(any("conclusion.status" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["conclusion"]["unverified_items"] = ["still pending"]
        self.assertTrue(any("unverified_items" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["conclusion"]["waivers"] = [{"reason": "temporary"}]
        errors = checker.validate_receipt(data)
        self.assertTrue(any("approver" in error for error in errors), errors)
        self.assertTrue(any("expires_at" in error for error in errors), errors)

    def test_strict_structure_and_cli_exit_codes(self):
        data = sample_receipt()
        data["commands"] = "python tools/check_docs.py"
        self.assertTrue(any("commands" in error for error in checker.validate_receipt(data)))
        data = sample_receipt()
        data["tests"]["passed"] = True
        self.assertTrue(any("tests.passed" in error for error in checker.validate_receipt(data)))
        for field in ("tracing", "artifacts", "models", "independent_review"):
            with self.subTest(missing_top_level=field):
                data = sample_receipt()
                del data[field]
                errors = checker.validate_receipt(data)
                self.assertTrue(any(f"$.{field}" in error for error in errors), errors)
        data = sample_receipt()
        del data["commands"][0]["exit_code"]
        errors = checker.validate_receipt(data)
        self.assertTrue(any("commands[0].exit_code" in error for error in errors), errors)
        data = sample_receipt()
        del data["independent_review"]["report_path"]
        errors = checker.validate_receipt(data)
        self.assertTrue(any("independent_review.report_path" in error for error in errors), errors)
        with tempfile.TemporaryDirectory() as directory:
            path = write_receipt(directory, sample_receipt())
            bad_path = Path(directory, "bad.json")
            bad_path.write_text("{not-json", encoding="utf-8")
            duplicate_path = Path(directory, "duplicate.json")
            duplicate_path.write_text('{"schema_version": "kr31-receipt/v1", "schema_version": "x"}', encoding="utf-8")
            invalid = sample_receipt()
            invalid["candidate"]["head_sha"] = "not-a-sha"
            invalid_path = write_receipt(directory, invalid)
            status, stdout, stderr = run_cli([str(invalid_path), "--json"])
            self.assertEqual(status, 1)
            self.assertEqual(stderr, "")
            payload = json.loads(stdout)
            self.assertFalse(payload["valid"])
            self.assertTrue(any("candidate.head_sha" in error for error in payload["errors"]))
            self.assertEqual(run_cli([str(Path(directory, "missing.json"))])[0], 2)
            self.assertEqual(run_cli([str(bad_path)])[0], 2)
            self.assertEqual(run_cli([str(duplicate_path)])[0], 2)
            self.assertEqual(run_cli([])[0], 2)
            self.assertEqual(run_cli([str(path), "--receipt", str(path)])[0], 2)
            status, stdout, stderr = run_cli([str(bad_path), "--json"])
            self.assertEqual(status, 2)
            self.assertEqual(stderr, "")
            self.assertFalse(json.loads(stdout)["valid"])

    def test_optional_file_checks_and_tampering(self):
        with tempfile.TemporaryDirectory() as directory:
            data = sample_receipt()
            create_evidence_files(directory, data)
            path = write_receipt(directory, data)
            self.assertEqual(run_cli([str(path), "--check-files", "--json"])[0], 0)
            tampered = deepcopy(data)
            artifact = Path(directory, tampered["artifacts"][0]["path"])
            artifact.write_bytes(b"tampered")
            status, stdout, stderr = run_cli([str(path), "--check-files", "--json"])
            self.assertEqual(status, 1)
            self.assertEqual(stderr, "")
            payload = json.loads(stdout)
            self.assertTrue(any("SHA-256 does not match" in error for error in payload["errors"]))
            missing = deepcopy(data)
            missing["commands"][0]["raw_log_path"] = "logs/missing.log"
            missing_path = write_receipt(directory, missing)
            status, stdout, _ = run_cli([str(missing_path), "--check-files", "--json"])
            self.assertEqual(status, 1)
            self.assertTrue(any("does not exist" in error for error in json.loads(stdout)["errors"]))
            escape = deepcopy(data)
            escape["commands"][0]["raw_log_path"] = "../outside.log"
            escape_path = write_receipt(directory, escape)
            self.assertEqual(run_cli([str(escape_path), "--check-files"])[0], 1)

    def test_zero_tests_empty_suites_and_suite_count_mismatch_are_rejected(self):
        mutations = (
            lambda data: data["tests"].update(total=0, passed=0, suites=[]),
            lambda data: data["tests"].update(suites=[]),
            lambda data: data["tests"]["suites"][0].update(cases=0),
            lambda data: data["tests"]["suites"][0].update(cases=8, count=0),
            lambda data: data["tests"]["suites"][0].update(cases=7),
            lambda data: data["tests"]["suites"][0].update(result="failed"),
        )
        for mutate in mutations:
            with self.subTest(mutate=mutate):
                data = sample_receipt()
                mutate(data)
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any(
                        "tests.total" in error
                        or "tests.suites" in error
                        or "tests.passed" in error
                        for error in errors
                    ),
                    errors,
                )

    def test_model_provider_and_reviewer_bindings_are_enforced(self):
        data = sample_receipt()
        data["models"]["runtime"]["reported_provider"] = "other-provider"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("reported_provider" in error for error in errors), errors)
        data = sample_receipt()
        data["models"]["configured"]["provider"] = ""
        errors = checker.validate_receipt(data)
        self.assertTrue(any("models.configured.provider" in error for error in errors), errors)
        data = sample_receipt()
        data["independent_review"]["reviewer"] = "other-reviewer"
        errors = checker.validate_receipt(data)
        self.assertTrue(any("independent_review.reviewer" in error for error in errors), errors)

    def test_camel_case_sensitive_keys_and_shell_suppression_bypasses_are_rejected(self):
        for key in ("accessToken", "passwordHash", "apiKey", "clientSecret"):
            with self.subTest(key=key):
                data = sample_receipt()
                data["requirement"][key] = "secretvalue123456"
                errors = checker.validate_receipt(data)
                self.assertTrue(any("sensitive field" in error for error in errors), errors)
        data = sample_receipt()
        data["requirement"]["manualPass"] = True
        errors = checker.validate_receipt(data)
        self.assertTrue(any("manual or fabricated" in error for error in errors), errors)
        for argv in (
            ["bash", "-lc", "pytest || exit 0"],
            ["sh", "-ec", "pytest || true"],
            ["mvn", "-Dmaven.test.skip=true", "test"],
            ["pytest", "@Test(enabled = false)"],
            ["pytest", "pytest.mark.xfail"],
        ):
            with self.subTest(argv=argv):
                data = sample_receipt()
                data["commands"][0]["argv"] = argv
                errors = checker.validate_receipt(data)
                self.assertTrue(any("suppression" in error or "shell" in error for error in errors), errors)

    def test_sensitive_key_plural_case_and_separator_variants_are_rejected(self):
        sensitive_keys = (
            "accessTokens",
            "apiKeys",
            "passwords",
            "secrets",
            "deviceSerials",
            "credentials",
            "cookies",
            "API__KEYS",
            "device-serials",
            "Authorization-Header",
            "ACCESS_TOKENS",
        )
        for key in sensitive_keys:
            with self.subTest(key=key):
                data = sample_receipt()
                data["requirement"][key] = "redacted-value-123"
                errors = checker.validate_receipt(data)
                self.assertTrue(any("sensitive field" in error for error in errors), errors)
        for key in ("model", "pico_os", "abi", "device_alias", "reviewer"):
            with self.subTest(non_sensitive_key=key):
                self.assertFalse(checker.is_sensitive_key(checker.normalize_key(key)))
        data = sample_receipt()
        data["requirement"]["reviewerNotes"] = "plain summary without secrets"
        self.assertEqual(checker.validate_receipt(data), [])

    def test_wrapped_shell_launchers_and_env_split_string_are_rejected(self):
        unsafe_argv = (
            ["env", "bash", "-lc", "pytest"],
            ["env", "bash", "-c", "pytest; true"],
            ["env", "sh", "-c", "pytest; exit 0"],
            ["xargs", "bash", "-c", "pytest"],
            ["command", "bash", "-lc", "pytest"],
            ["env", "-S", "bash -c pytest"],
            ["env", "-Sbash -c pytest"],
            ["env", "-s", "bash -c pytest"],
        )
        for argv in unsafe_argv:
            with self.subTest(argv=argv):
                data = sample_receipt()
                data["commands"][0]["argv"] = argv
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("shell string" in error or "split-string" in error for error in errors),
                    errors,
                )
        for argv in (["env", "VAR=1", "python", "-B", "tools/check_docs.py"], ["command", "python", "-B", "tools/check_docs.py"]):
            with self.subTest(safe_argv=argv):
                data = sample_receipt()
                data["commands"][0]["argv"] = argv
                self.assertEqual(checker.validate_receipt(data), [])

    def test_gradle_and_pytest_test_filters_are_rejected(self):
        unsafe_argv = (
            ["gradle", "-x", "test", "build"],
            ["gradle", "--exclude-task", "test", "build"],
            ["gradle", "--exclude-task=test", "build"],
            ["gradle", "--tests", "com.example.SomeTest"],
            ["gradle", "--tests=com.example.SomeTest"],
            ["env", "gradle", "-x", "test", "build"],
            ["pytest", "--ignore=tests/test_a.py"],
            ["pytest", "--ignore", "tests/test_a.py"],
            ["pytest", "--ignore-glob", "*slow*"],
            ["pytest", "-k", "not slow"],
            ["pytest", "-knot_slow"],
            ["pytest", "-m", "fast"],
            ["pytest", "--deselect", "tests/test_a.py"],
            ["pytest", "--collect-only"],
            ["python", "-m", "pytest", "-k", "foo"],
        )
        for argv in unsafe_argv:
            with self.subTest(argv=argv):
                data = sample_receipt()
                data["commands"][0]["argv"] = argv
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("Gradle" in error or "pytest" in error for error in errors),
                    errors,
                )
        for argv in (["gradle", "test"], ["pytest", "tests"], ["pytest", "-x"]):
            with self.subTest(safe_argv=argv):
                data = sample_receipt()
                data["commands"][0]["argv"] = argv
                self.assertEqual(checker.validate_receipt(data), [])

    def test_ed25519_requires_real_public_key_and_verifies_signature(self):
        data = sample_receipt()
        self.assertEqual(checker.validate_receipt(data), [])
        missing_key = sample_receipt()
        missing_key["independent_review"].pop("public_key")
        self.assertTrue(
            any("public_key" in error for error in checker.validate_receipt(missing_key))
        )
        forged = sample_receipt()
        forged["independent_review"]["signature"] = (
            "ed25519:" + base64.b64encode(bytes(range(64))).decode("ascii") + ":" + PUBLIC_KEY_FINGERPRINT
        )
        errors = checker.validate_receipt(forged)
        self.assertTrue(any("verification failed" in error for error in errors), errors)
        missing_fingerprint = sample_receipt()
        missing_fingerprint["independent_review"].pop("public_key_fingerprint")
        missing_fingerprint_errors = checker.validate_receipt(missing_fingerprint)
        self.assertNotEqual(missing_fingerprint_errors, [])
        self.assertTrue(any("fingerprint" in error or "public_key_fingerprint" in error for error in missing_fingerprint_errors), missing_fingerprint_errors)
        wrong_fingerprint = sample_receipt()
        wrong_fingerprint["independent_review"]["public_key_fingerprint"] = "sha256:" + "a" * 64
        errors = checker.validate_receipt(wrong_fingerprint)
        self.assertTrue(any("fingerprint" in error for error in errors), errors)
        wrong_embedded = sample_receipt()
        wrong_embedded["independent_review"]["signature"] = (
            "ed25519:" + VALID_SIGNATURE.split(":")[1] + ":sha256:" + "b" * 64
        )
        errors = checker.validate_receipt(wrong_embedded)
        self.assertTrue(any("fingerprint" in error for error in errors), errors)
        tampered_reviewer = sample_receipt()
        tampered_reviewer["independent_review"]["reviewer"] = "other-reviewer"
        errors = checker.validate_receipt(tampered_reviewer)
        self.assertTrue(any("verification failed" in error for error in errors), errors)
        tampered_report = sample_receipt()
        tampered_report["independent_review"]["report_sha256"] = "8" * 64
        errors = checker.validate_receipt(tampered_report)
        self.assertTrue(any("verification failed" in error for error in errors), errors)
        other_key = sample_receipt()
        other_key["independent_review"]["public_key"] = (
            "03a107bff3ce10be1d70dd18e74bc09967e4d6309ba50d5f1ddc8664125531b8"
        )
        errors = checker.validate_receipt(other_key)
        self.assertTrue(any("fingerprint" in error or "verification" in error for error in errors), errors)
        non_ed25519 = sample_receipt()
        non_ed25519["independent_review"]["signature"] = "rsa:" + VALID_SIGNATURE.split(":")[1] + ":" + PUBLIC_KEY_FINGERPRINT
        errors = checker.validate_receipt(non_ed25519)
        self.assertTrue(any("not supported" in error for error in errors), errors)

    def test_isolated_surrogate_returns_json_input_error(self):
        with tempfile.TemporaryDirectory() as directory:
            receipt_path = Path(directory, "surrogate.json")
            receipt_path.write_text(
                json.dumps(sample_receipt(), ensure_ascii=True)[:-1]
                + ', "note": "\\ud800token"}\n',
                encoding="utf-8",
            )
            for extra_args in ([], ["-X", "utf8"]):
                with self.subTest(extra_args=extra_args):
                    status, stdout, stderr = run_cli_subprocess(
                        [*extra_args, str(receipt_path), "--json"]
                    )
                    self.assertEqual(status, 2)
                    self.assertEqual(stderr, "")
                    self.assertNotIn("Traceback", stdout)
                    payload = json.loads(stdout)
                    self.assertFalse(payload["valid"])

    def test_optional_size_fields_require_non_negative_integers(self):
        for field in ("raw_log_size_bytes", "stdout_size_bytes", "stderr_size_bytes"):
            for value in ("not-an-int", True, 1.5, -1):
                with self.subTest(field=field, value=value):
                    with tempfile.TemporaryDirectory() as directory:
                        data = sample_receipt()
                        data["commands"][0][field] = value
                        path = write_receipt(directory, data)
                        status, stdout, stderr = run_cli(
                            [str(path), "--check-files", "--json"]
                        )
                        self.assertEqual(status, 2)
                        self.assertEqual(stderr, "")
                        payload = json.loads(stdout)
                        self.assertFalse(payload["valid"])
                        self.assertTrue(any(field in error for error in payload["errors"]))
        for field in ("raw_log_size_bytes", "stdout_size_bytes", "stderr_size_bytes"):
            with self.subTest(valid_field=field):
                with tempfile.TemporaryDirectory() as directory:
                    data = sample_receipt()
                    create_evidence_files(directory, data)
                    data["commands"][0].pop("stderr_size_bytes", None)
                    saboteur = Path(directory, data["commands"][0]["raw_log_path"])
                    saboteur.write_bytes(b"")
                    data["commands"][0]["stdout_sha256"] = hashlib.sha256(b"").hexdigest()
                    data["commands"][0]["raw_log_size_bytes"] = 0
                    data["commands"][0][field] = 0
                    path = write_receipt(directory, data)
                    self.assertEqual(run_cli([str(path), "--check-files", "--json"])[0], 0)

    def test_placeholder_all_zero_shas_are_rejected(self):
        mutations = (
            lambda data: data["candidate"].__setitem__("head_sha", "0" * 40),
            lambda data: data["candidate"].__setitem__("base_sha", "0" * 40),
            lambda data: data["candidate"].__setitem__("tree_sha", "0" * 40),
            lambda data: data["independent_review"].__setitem__("reviewed_head_sha", "0" * 40),
            lambda data: data["independent_review"].__setitem__("report_sha256", "0" * 64),
            lambda data: data["artifacts"][0].__setitem__("sha256", "0" * 64),
            lambda data: data["commands"][0].__setitem__("stdout_sha256", "0" * 64),
            lambda data: data["models"]["runtime"].__setitem__("evidence_sha256", "0" * 64),
            lambda data: data["integrity"].__setitem__("receipt_sha256", "0" * 64),
            lambda data: data["integrity"].__setitem__("raw_inputs_sha256", ["0" * 64]),
            lambda data: data.__setitem__(
                "device_runs",
                [
                    {
                        "device_alias": "headset-a",
                        "model": "PICO B3110",
                        "pico_os": "6",
                        "android_api": 36,
                        "abi": "arm64-v8a",
                        "build_fingerprint": "pico/swan/swan:16/API36",
                        "app_version_code": "1",
                        "install_result": "passed",
                        "launch_result": "passed",
                        "test_case": "connect-first-frame",
                        "result": "passed",
                        "evidence_paths": ["device/logcat.txt"],
                        "evidence_hashes": ["0" * 64],
                    }
                ],
            ),
        )
        for mutate in mutations:
            with self.subTest(mutate=mutate):
                data = sample_receipt()
                mutate(data)
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("all-zero SHA" in error or "non-placeholder SHA" in error for error in errors),
                    errors,
                )

    def test_provenance_type_and_deep_json_return_json_input_errors(self):
        with tempfile.TemporaryDirectory() as directory:
            for provenance in ({"manual": "pass"}, ["manual-pass"]):
                with self.subTest(provenance=provenance):
                    data = sample_receipt()
                    data["integrity"]["provenance"] = provenance
                    path = write_receipt(directory, data)
                    status, stdout, stderr = run_cli(["--json", str(path)])
                    self.assertEqual(status, 2)
                    self.assertEqual(stderr, "")
                    payload = json.loads(stdout)
                    self.assertFalse(payload["valid"])
                    self.assertTrue(any("provenance" in error for error in payload["errors"]))
            deep_path = Path(directory, "deep.json")
            deep_path.write_text("[" * 1000 + "0" + "]" * 1000, encoding="utf-8")
            status, stdout, stderr = run_cli(["--json", str(deep_path)])
            self.assertEqual(status, 2)
            self.assertEqual(stderr, "")
            self.assertFalse(json.loads(stdout)["valid"])

    def test_argparse_errors_emit_stable_json_and_exit_two(self):
        status, stdout, stderr = run_cli(["--json", "--unknown-flag"])
        self.assertEqual(status, 2)
        self.assertEqual(stderr, "")
        self.assertFalse(json.loads(stdout)["valid"])
        status, stdout, stderr = run_cli(["--json", "--receipt", "a.json", "--receipt", "b.json"])
        self.assertEqual(status, 2)
        self.assertEqual(stderr, "")
        self.assertFalse(json.loads(stdout)["valid"])
        status, stdout, stderr = run_cli(["--json"])
        self.assertEqual(status, 2)
        self.assertEqual(stderr, "")
        self.assertFalse(json.loads(stdout)["valid"])

    def test_signature_public_key_and_fingerprint_format_are_hardened(self):
        bad_values = (
            "ed25519:AAAAAAAAAAAAAAAA:sha256:" + "0" * 64,
            "ed25519:" + "A" * 44 + ":sha256:" + "3" * 64,
            "ed25519:not-base64!!!:sha256:" + "3" * 64,
        )
        for value in bad_values:
            with self.subTest(value=value):
                data = sample_receipt()
                data["independent_review"]["signature"] = value
                errors = checker.validate_receipt(data)
                self.assertTrue(any("signature" in error for error in errors), errors)
        data = sample_receipt()
        data["independent_review"]["public_key_fingerprint"] = "sha256:" + "1" * 64
        errors = checker.validate_receipt(data)
        self.assertTrue(any("fingerprint" in error for error in errors), errors)
        data = sample_receipt()
        data["independent_review"]["public_key"] = base64.b64encode(b"\x00" * 32).decode("ascii")
        errors = checker.validate_receipt(data)
        self.assertTrue(any("public_key" in error for error in errors), errors)

    def test_evidence_file_hashes_sizes_paths_and_device_alignment(self):
        with tempfile.TemporaryDirectory() as directory:
            data = sample_receipt()
            create_evidence_files(directory, data)
            path = write_receipt(directory, data)
            self.assertEqual(run_cli([str(path), "--check-files", "--json"])[0], 0)
            tampered = deepcopy(data)
            tampered["commands"][0]["stdout_sha256"] = "8" * 64
            tampered_path = write_receipt(directory, tampered)
            status, stdout, stderr = run_cli([str(tampered_path), "--check-files", "--json"])
            self.assertEqual(status, 1)
            self.assertEqual(stderr, "")
            self.assertTrue(any("SHA-256" in error for error in json.loads(stdout)["errors"]))
            raw_log = Path(directory, data["commands"][0]["raw_log_path"])
            raw_log.write_text("tampered log\n", encoding="utf-8")
            status, stdout, stderr = run_cli([str(path), "--check-files", "--json"])
            self.assertEqual(status, 1)
            self.assertEqual(stderr, "")
            self.assertTrue(any("SHA-256" in error for error in json.loads(stdout)["errors"]))
            raw_log.write_text("OK: layout and local Markdown paths\n", encoding="utf-8")
            size_bad = deepcopy(data)
            size_bad["commands"][0]["raw_log_size_bytes"] = 1
            size_bad_path = write_receipt(directory, size_bad)
            status, stdout, _ = run_cli([str(size_bad_path), "--check-files", "--json"])
            self.assertEqual(status, 1)
            self.assertTrue(any("size_bytes" in error for error in json.loads(stdout)["errors"]))
            stderr_log = Path(directory, "logs/check_docs.stderr.log")
            stderr_log.write_text("stderr line\n", encoding="utf-8")
            with_stderr = deepcopy(data)
            with_stderr["commands"][0]["stderr_log_path"] = "logs/check_docs.stderr.log"
            with_stderr["commands"][0]["stderr_sha256"] = hashlib.sha256(stderr_log.read_bytes()).hexdigest()
            with_stderr["commands"][0]["stderr_size_bytes"] = stderr_log.stat().st_size
            stderr_path = write_receipt(directory, with_stderr)
            self.assertEqual(run_cli([str(stderr_path), "--check-files", "--json"])[0], 0)
            stderr_bad = deepcopy(with_stderr)
            stderr_bad["commands"][0]["stderr_sha256"] = "8" * 64
            stderr_bad_path = write_receipt(directory, stderr_bad)
            status, stdout, _ = run_cli([str(stderr_bad_path), "--check-files", "--json"])
            self.assertEqual(status, 1)
            self.assertTrue(any("SHA-256" in error for error in json.loads(stdout)["errors"]))
            bad_root = Path(directory, "not-a-directory.txt")
            bad_root.write_text("x", encoding="utf-8")
            status, stdout, stderr = run_cli(
                [str(path), "--check-files", "--json", "--root", str(bad_root)]
            )
            self.assertEqual(status, 2)
            self.assertEqual(stderr, "")
            self.assertFalse(json.loads(stdout)["valid"])
            status, stdout, stderr = run_cli(["--json", "--root"])
            self.assertEqual(status, 2)
            self.assertEqual(stderr, "")
            self.assertFalse(json.loads(stdout)["valid"])
            for bad_path in ("logs/a:b.log", "logs/CON", "logs/NUL.txt", "logs/trailing."):
                with self.subTest(bad_path=bad_path):
                    bad = deepcopy(data)
                    bad["commands"][0]["raw_log_path"] = bad_path
                    bad_path_file = write_receipt(directory, bad)
                    self.assertEqual(run_cli([str(bad_path_file), "--check-files", "--json"])[0], 1)
            bad_artifact = deepcopy(data)
            bad_artifact["artifacts"][0]["size_bytes"] += 1
            bad_artifact_path = write_receipt(directory, bad_artifact)
            self.assertEqual(run_cli([str(bad_artifact_path), "--check-files", "--json"])[0], 1)
            bad_report = deepcopy(data)
            bad_report["independent_review"]["report_sha256"] = "8" * 64
            bad_report_path = write_receipt(directory, bad_report)
            self.assertEqual(run_cli([str(bad_report_path), "--check-files", "--json"])[0], 1)
            device_dir = Path(directory, "device")
            device_dir.mkdir(parents=True, exist_ok=True)
            device_log = device_dir / "logcat.txt"
            device_log.write_text("device evidence\n", encoding="utf-8")
            device = deepcopy(data)
            device["device_runs"] = [
                {
                    "device_alias": "headset-a",
                    "model": "PICO B3110",
                    "pico_os": "6",
                    "android_api": 36,
                    "abi": "arm64-v8a",
                    "build_fingerprint": "pico/swan/swan:16/API36",
                    "app_version_code": "1",
                    "install_result": "passed",
                    "launch_result": "passed",
                    "test_case": "connect-first-frame",
                    "result": "passed",
                    "evidence_paths": ["device/logcat.txt"],
                    "evidence_hashes": [hashlib.sha256(device_log.read_bytes()).hexdigest()],
                }
            ]
            device_path = write_receipt(directory, device)
            self.assertEqual(run_cli([str(device_path), "--check-files", "--json"])[0], 0)
            device_tampered = deepcopy(device)
            device_log.write_text("tampered\n", encoding="utf-8")
            status, stdout, _ = run_cli([str(device_path), "--check-files", "--json"])
            self.assertEqual(status, 1)
            self.assertTrue(any("SHA-256" in error for error in json.loads(stdout)["errors"]))
            device["device_runs"][0]["evidence_hashes"] = []
            device["device_runs"][0]["evidence_paths"] = ["device/logcat.txt"]
            errors = checker.validate_receipt(device)
            self.assertTrue(any("evidence_hashes" in error for error in errors), errors)

    def test_round3_sensitive_device_credential_and_homoglyph_keys_are_rejected(self):
        sensitive_keys = (
            "device_sn",
            "deviceSN",
            "deviceSNs",
            "deviceMac",
            "deviceMacAddress",
            "wifiMacAddress",
            "deviceIpAddress",
            "passphrase",
            "sshPassphrase",
            "passcode",
            "pinCode",
            "t\u043ekens",
            "p\u0430ssword",
            "s\u0435cret",
            "\u0430piKey",
            "d\u0435vice_sn",
            "t\uff4fken",
            "manualpass",
            "ipv4",
            "ipv6",
            "ipAddr",
            "clientIp",
            "macAddr",
            "wifi_mac",
            "bt_mac",
            "loginPass",
            "accessCode",
            "otp",
            "mfaCode",
            "priv_key",
            "sn_list",
        )
        for key in sensitive_keys:
            with self.subTest(sensitive_key=key):
                errors = []
                checker.scan_sensitive_and_markers({"requirement": {key: "SN123ABC"}}, [], errors)
                self.assertTrue(
                    any(
                        "sensitive field" in error
                        or "non-ASCII field" in error
                        or "manual or fabricated" in error
                        for error in errors
                    ),
                    errors,
                )
        for key in ("opinion", "snippet", "machine", "macro", "pinned_version", "package_name", "reviewerNotes"):
            with self.subTest(non_sensitive_key=key):
                errors = []
                checker.scan_sensitive_and_markers({"requirement": {key: "plain text"}}, [], errors)
                self.assertEqual(errors, [])
        # End-to-end validate_receipt check for representative report samples.
        for key in ("device_sn", "passphrase", "t\u043ekens"):
            with self.subTest(e2e_key=key):
                data = sample_receipt()
                data["requirement"][key] = "SN123ABC"
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("sensitive field" in error or "non-ASCII field" in error for error in errors),
                    errors,
                )

    def test_round3_wrapped_shell_launchers_and_deep_nesting_are_rejected(self):
        unsafe_argv = (
            ["env", "--debug", "bash", "-c", "pytest"],
            ["env", "-v", "bash", "-c", "pytest"],
            ["env", "--unknown-opt", "bash", "-c", "pytest"],
            ["env", "-iS", "bash -c pytest"],
            ["env", "PYTEST_ADDOPTS=-k foo", "pytest"],
            ["exec", "-a", "fake", "bash", "-c", "pytest"],
            ["exec", "-c", "bash", "-c", "pytest"],
            ["exec", "-l", "bash", "-c", "pytest"],
            ["xargs", "--replace", "X", "bash", "-c", "pytest"],
            ["xargs", "--arg-file", "input.txt", "bash", "-c", "pytest"],
            ["xargs", "--delimiter", ",", "bash", "-c", "pytest"],
            ["xargs", "--unknown", "bash", "-c", "pytest"],
            ["nice", "-n", "1"] * 17 + ["bash", "-c", "pytest; exit 0"],
            ["timeout", "5"] * 17 + ["bash", "-c", "pytest; exit 0"],
            ["nice", "-n", "1"] * 70 + ["bash", "-c", "pytest; exit 0"],
            ["sudo", "-s", "pytest"],
            ["sudo", "-i", "pytest"],
            ["setsid", "-w", "bash", "-c", "pytest"],
            ["find", ".", "-exec", "bash", "-c", "pytest", ";"],
        )
        for argv in unsafe_argv:
            with self.subTest(argv=argv[:6]):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertNotEqual(errors, [], f"expected rejection for {argv}")
        # End-to-end validate_receipt check for representative report samples.
        for argv in (
            ["env", "--debug", "bash", "-c", "pytest"],
            ["exec", "-a", "fake", "bash", "-c", "pytest"],
            ["xargs", "--arg-file", "input.txt", "bash", "-c", "pytest"],
            ["nice", "-n", "1"] * 17 + ["bash", "-c", "pytest; exit 0"],
            ["timeout", "5"] * 17 + ["bash", "-c", "pytest; exit 0"],
        ):
            with self.subTest(e2e_argv=argv[:4]):
                data = sample_receipt()
                data["commands"][0]["argv"] = argv
                self.assertNotEqual(checker.validate_receipt(data), [])

    def test_round3_gradle_and_pytest_indirect_filters_are_rejected(self):
        unsafe_argv = (
            ["bash", "gradlew", "-x", "test", "build"],
            ["bash", "./gradlew", "--exclude-task", "test", "build"],
            ["sh", "gradlew", "-x", "test", "build"],
            ["env", "bash", "gradlew", "-x", "test", "build"],
            ["bash", "gradlew", "--tests", "com.example.SomeTest"],
            ["bash", "-euopipefail", "./gradlew", "-x", "test", "build"],
            ["bash", "--debugger", "./gradlew", "-x", "test", "build"],
            ["bash", "--restricted", "./gradlew", "-x", "test", "build"],
            ["bash", "./gradlew.sh", "-x", "test", "build"],
            ["./gradlew.bat", "-x", "test", "build"],
            ["find", ".", "-exec", "gradlew", "-x", "test", ";"],
            ["python3.12", "-m", "pytest", "-k", "not slow"],
            ["python3.12", "-X", "utf8", "-m", "pytest", "-k", "foo"],
            ["python", "-mpytest", "-k", "foo"],
            ["python", "-Bm", "pytest", "-k", "foo"],
            ["python", "-Bmpytest", "-k", "foo"],
            ["python", "-BX", "utf8", "-m", "pytest", "-k", "foo"],
            ["py", "-3.12", "-m", "pytest", "-k", "foo"],
            ["uv", "run", "pytest", "-k", "not slow"],
            ["uv", "run", "--allow-insecure-host", "pypi.org", "pytest", "-k", "foo"],
            ["uv", "run", "--unknown-opt", "pytest", "-k", "foo"],
            ["uv", "run", "-mpytest", "-k", "foo"],
            ["uvx", "pytest", "-k", "foo"],
            ["poetry", "run", "pytest", "--ignore=tests/test_a.py"],
            ["poetry", "run", "--unknown-opt", "pytest", "-k", "foo"],
            ["pipenv", "run", "pytest", "-k", "foo"],
            ["pipenv", "run", "--unknown-opt", "pytest", "-k", "foo"],
            ["pipx", "run", "pytest", "-k", "foo"],
            ["pytest-3.12", "-k", "foo"],
            ["pytest", "-o", "addopts=-k not_slow"],
            ["pytest", "-oaddopts=-k not_slow"],
            ["pytest", "--override-ini", "addopts=-k not_slow"],
            ["pytest", "--override-ini", "addopts=--ignore=tests/test_a.py"],
            ["pytest", "--override-ini=addopts=-k not_slow"],
            ["pytest", "-p", "no:cacheprovider"],
            ["pytest", "--continue-on-collection-errors", "tests"],
            ["python", "-m", "pytest", "-o", "addopts=-k foo"],
            ["python", "-c", "import pytest; pytest.main(['-k', 'foo'])"],
            ["python", "-c", "import subprocess; subprocess.run(['pytest'])"],
        )
        for argv in unsafe_argv:
            with self.subTest(argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertNotEqual(errors, [], f"expected rejection for {argv}")
        safe_argv = (
            ["python3.12", "-m", "pytest", "tests"],
            ["py", "-3.12", "-m", "pytest", "tests"],
            ["uv", "run", "pytest", "tests"],
            ["poetry", "run", "pytest", "tests"],
            ["pipenv", "run", "pytest", "tests"],
            ["pipx", "run", "pytest", "tests"],
            ["bash", "./gradlew", "test"],
            ["bash", "./gradlew", "test", "--no-daemon"],
            ["pytest", "--color=yes", "tests"],
            ["python", "-B", "-c", "print(1)"],
            ["sudo", "-u", "root", "pytest", "tests"],
        )
        for argv in safe_argv:
            with self.subTest(safe_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertEqual(errors, [], f"unexpected rejection for {argv}: {errors}")
        # End-to-end validate_receipt check for key report samples.
        for argv in (
            ["bash", "./gradlew", "-x", "test", "build"],
            ["python3.12", "-m", "pytest", "-k", "not slow"],
            ["uv", "run", "pytest", "-k", "not slow"],
            ["poetry", "run", "pytest", "--ignore=tests/test_a.py"],
            ["pytest", "--override-ini", "addopts=-k not_slow"],
        ):
            with self.subTest(e2e_argv=argv):
                data = sample_receipt()
                data["commands"][0]["argv"] = argv
                self.assertNotEqual(checker.validate_receipt(data), [])


    def test_round4_python_quiet_option_and_interpreter_variants_are_rejected(self):
        for argv in (
            ["python", "-q", "-m", "pytest", "-k", "foo"],
            ["python3.12", "-q", "-m", "pytest", "-k", "not slow"],
            ["python", "-q", "-m", "pytest", "--ignore=tests/a.py"],
            ["python", "-I", "-q", "-m", "pytest", "-k", "foo"],
            ["uv", "run", "python", "-q", "-m", "pytest", "-k", "foo"],
            ["poetry", "run", "python", "-q", "-m", "pytest", "-k", "foo"],
            ["python", "-x", "-m", "pytest", "-k", "foo"],
            ["python", "-m", "pytest.__main__", "-k", "foo"],
            ["pythonw", "-m", "pytest", "-k", "foo"],
            ["pypy3", "-m", "pytest", "-k", "foo"],
            ["python3.13t", "-m", "pytest", "-k", "foo"],
        ):
            with self.subTest(argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("pytest test filtering" in error for error in errors), errors
                )
        for argv in (
            ["python", "-q", "-c", "import pytest; pytest.main(['-k', 'foo'])"],
            ["python", "-q", "-c", "import subprocess; subprocess.run(['pytest'])"],
            ["python", "-c", "import sys; getattr(__builtins__,'eval')('1')"],
        ):
            with self.subTest(inline_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("inline Python execution" in error for error in errors), errors
                )
        errors = []
        checker.validate_argv(
            ["python", "--unknown-python-option", "-m", "pytest", "-k", "foo"],
            "commands[0].argv",
            errors,
        )
        self.assertTrue(
            any("unparsed command wrapper option" in error for error in errors), errors
        )
        for argv in (
            ["python", "-q", "-m", "pytest", "tests"],
            ["python", "-X", "utf8", "-B", "tools/check_docs.py"],
            ["python", "-B", "-c", "print(1)"],
        ):
            with self.subTest(safe_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertEqual(errors, [], f"unexpected rejection for {argv}: {errors}")

    def test_round4_posix_shell_long_options_fail_closed(self):
        for argv in (
            ["bash", "--noediting", "./gradlew", "-x", "test", "build"],
            ["sh", "--noediting", "gradlew", "-x", "test", "build"],
            ["bash", "--posix", "--noediting", "./gradlew", "-x", "test", "build"],
            ["env", "bash", "--noediting", "./gradlew", "--exclude-task", "test", "build"],
        ):
            with self.subTest(argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("Gradle task exclusion" in error for error in errors), errors
                )
        for argv in (
            ["bash", "--unknown-shell-option", "./gradlew", "-x", "test", "build"],
            ["sh", "--unknown-shell-option", "./gradlew", "-x", "test", "build"],
        ):
            with self.subTest(unparsed_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("unparsed command wrapper option" in error for error in errors),
                    errors,
                )
        for argv in (
            ["bash", "--noediting", "./gradlew", "test"],
            ["bash", "--version"],
            ["bash", "./gradlew", "test", "--no-daemon"],
        ):
            with self.subTest(safe_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertEqual(errors, [], f"unexpected rejection for {argv}: {errors}")

    def test_round4_windows_shell_wrappers_are_rejected(self):
        for argv in (
            ["cmd", "/cpytest"],
            ["cmd.exe", "/cpytest"],
            ["cmd", "/s", "/cpytest"],
            ["cmd", "/s/c", "pytest"],
            ["cmd", "/kpytest"],
            ["powershell", "-Com", "pytest; exit 0"],
            ["pwsh", "-c", "pytest; exit 0"],
            ["powershell", "-EncodedCommand", "cHl0ZXN0"],
        ):
            with self.subTest(argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("shell string concatenation" in error for error in errors), errors
                )
        for argv in (
            ["powershell", "-NoProfile", "-File", "./gradlew.bat", "-x", "test", "build"],
            ["pwsh", "-f", "./gradlew.ps1", "-x", "test", "build"],
        ):
            with self.subTest(file_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("Gradle task exclusion" in error for error in errors), errors
                )
        for argv in (
            ["pwsh", "-File", "./run_tests.ps1", "-k", "foo"],
            ["powershell", "-UnknownParameter", "./gradlew.bat", "-x", "test"],
        ):
            with self.subTest(unparsed_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("unparsed command wrapper option" in error for error in errors),
                    errors,
                )
        for argv in (["cmd", "/?"], ["pwsh", "-NoProfile", "-NonInteractive"]):
            with self.subTest(safe_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertEqual(errors, [], f"unexpected rejection for {argv}: {errors}")

    def test_round4_other_test_launchers_and_unittest_filters_are_rejected(self):
        for argv in (
            ["pdm", "run", "pytest", "-k", "foo"],
            ["hatch", "run", "pytest", "-k", "foo"],
            ["hatch", "run", "test:pytest", "-k", "foo"],
            ["conda", "run", "-n", "env", "pytest", "-k", "foo"],
        ):
            with self.subTest(argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("pytest test filtering" in error for error in errors), errors
                )
        for argv in (
            ["tox", "-e", "py", "--", "-k", "foo"],
            ["nox", "-s", "tests", "--", "-k", "foo"],
            ["pdm", "run", "--unknown-option", "pytest", "-k", "foo"],
        ):
            with self.subTest(unparsed_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("unparsed command wrapper option" in error for error in errors),
                    errors,
                )
        errors = []
        checker.validate_argv(
            ["./gradlew", "-Dtest.single=FooTest", "test"], "commands[0].argv", errors
        )
        self.assertTrue(
            any("Gradle test filtering" in error for error in errors), errors
        )
        for argv, expected in (
            (["python", "-m", "unittest", "-k", "foo"], "unittest test filtering"),
            (["python", "-m", "unittest", "tests.test_a.TestX"], "unittest test selection"),
        ):
            with self.subTest(unittest_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(any(expected in error for error in errors), errors)
        for argv in (
            ["tox", "-e", "py"],
            ["nox", "-s", "tests"],
            ["python", "-m", "unittest", "discover"],
            ["pdm", "run", "pytest", "tests"],
        ):
            with self.subTest(safe_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertEqual(errors, [], f"unexpected rejection for {argv}: {errors}")

    def test_round4_sensitive_key_aliases_and_value_patterns_are_rejected(self):
        for key in (
            "wifimac", "btmac", "ethmac", "clientip", "hostip", "publicip", "privateip",
            "hwaddr", "bssid", "wpa_psk", "device_pw", "jwt", "bearer", "session_id",
            "hmac_key", "passw0rd", "puk", "android_id", "udid",
        ):
            with self.subTest(sensitive_key=key):
                errors = []
                checker.scan_sensitive_and_markers({"requirement": {key: "SN123ABC"}}, [], errors)
                self.assertTrue(
                    any("sensitive field name" in error for error in errors), errors
                )
        for value, expected in (
            ("aa-bb-cc-dd-ee-ff", "device serial or hardware identifier"),
            ("device_sn=PICO123456", "sensitive device serial identifier"),
            ("passphrase=mysecret", "plaintext credentials or sensitive data"),
            ("pin=123456", "plaintext credentials or sensitive data"),
        ):
            with self.subTest(value=value):
                errors = []
                checker.check_string_value(value, "requirement.notes", errors)
                self.assertTrue(any(expected in error for error in errors), errors)
        for key in ("pinned_version", "package_name", "reviewerNotes", "session_count"):
            with self.subTest(non_sensitive_key=key):
                errors = []
                checker.scan_sensitive_and_markers({"requirement": {key: "plain text"}}, [], errors)
                self.assertEqual(errors, [])

    def test_round4_real_cli_subprocess_rejects_bypasses_and_accepts_positive(self):
        with tempfile.TemporaryDirectory() as directory:
            for argv, expected in (
                (["python", "-q", "-m", "pytest", "-k", "foo"], "pytest test filtering"),
                (["bash", "--noediting", "./gradlew", "-x", "test", "build"], "Gradle task exclusion"),
                (["cmd", "/cpytest"], "shell string concatenation"),
                (["python", "-B", "tools/check_docs.py"], None),
            ):
                with self.subTest(argv=argv):
                    data = sample_receipt()
                    data["commands"][0]["argv"] = argv
                    path = write_receipt(directory, data)
                    status, stdout, stderr = run_cli_subprocess([str(path), "--json"])
                    payload = json.loads(stdout)
                    self.assertEqual(stderr, "")
                    if expected is None:
                        self.assertEqual(status, 0, payload)
                        self.assertEqual(payload, {"valid": True, "errors": []})
                    else:
                        self.assertEqual(status, 1, payload)
                        self.assertFalse(payload["valid"])
                        self.assertTrue(
                            any(expected in error for error in payload["errors"]),
                            payload,
                        )

    def test_round5_derived_fields_are_allowed_and_raw_fields_rejected(self):
        derived_values = {
            "hwaddrCount": 2,
            "bssidCount": 1,
            "jwtAlgorithm": "HS256",
            "bearerScheme": "Bearer",
            "sessionIdHash": "a" * 64,
            "hmacKeyId": "key-1",
            "pukReference": "docs/puk.md",
            "androidIdHash": "b" * 64,
            "udidHash": "c" * 64,
            "devicePwPolicy": "min_length=12",
            "passw0rdPolicy": "rotation=90d",
        }
        for key, value in derived_values.items():
            with self.subTest(derived_key=key):
                data = sample_receipt()
                data["requirement"][key] = value
                self.assertEqual(checker.validate_receipt(data), [])
        for key in (
            "sessionId", "androidId", "udid", "hwaddr", "bssid", "jwt",
            "bearer", "hmac_key", "puk", "device_pw", "passw0rd", "passwordHash",
        ):
            with self.subTest(raw_key=key):
                data = sample_receipt()
                data["requirement"][key] = "redacted-value"
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("sensitive field name" in error for error in errors), errors
                )
        data = sample_receipt()
        data["requirement"]["hwaddrHash"] = "aa-bb-cc-dd-ee-ff"
        errors = checker.validate_receipt(data)
        self.assertTrue(
            any("device serial or hardware identifier" in error for error in errors), errors
        )
        data = sample_receipt()
        data["requirement"]["sessionIdHash"] = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc123"
        errors = checker.validate_receipt(data)
        self.assertTrue(
            any("plaintext credentials or sensitive data" in error for error in errors), errors
        )
        with tempfile.TemporaryDirectory() as directory:
            data = sample_receipt()
            data["requirement"]["sessionIdHash"] = "a" * 64
            path = write_receipt(directory, data)
            status, stdout, stderr = run_cli_subprocess([str(path), "--json"])
            self.assertEqual(stderr, "")
            self.assertEqual(status, 0, stdout)
            self.assertEqual(json.loads(stdout), {"valid": True, "errors": []})
            bad = sample_receipt()
            bad["requirement"]["sessionId"] = "redacted-value"
            bad_path = write_receipt(directory, bad)
            status, stdout, stderr = run_cli_subprocess([str(bad_path), "--json"])
            self.assertEqual(stderr, "")
            self.assertEqual(status, 1, stdout)
            self.assertTrue(
                any("sensitive field name" in error for error in json.loads(stdout)["errors"])
            )

    def test_round5_residual_launchers_gradle_properties_and_scripts_are_rejected(self):
        for argv in (
            ["rye", "run", "pytest", "-k", "foo"],
            ["pixi", "run", "pytest", "-k", "foo"],
            ["micromamba", "run", "pytest", "-k", "foo"],
            ["npm", "run", "test", "--", "-k", "foo"],
            ["make", "test", "ARGS=-k foo"],
            ["just", "test", "-k", "foo"],
            ["rye", "run", "pytest", "tests"],
        ):
            with self.subTest(argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("uninspectable command wrapper" in error for error in errors), errors
                )
        for argv in (
            ["hatch", "shell", "pytest", "-k", "foo"],
        ):
            with self.subTest(unparsed_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("unparsed command wrapper option" in error for error in errors), errors
                )
        for argv in (
            ["python", "run_pytest.py", "-k", "foo"],
            ["python", "-B", "tools/run_gradlew.py", "-x", "test"],
            ["python", "tools/check_docs.py", "-k", "foo"],
        ):
            with self.subTest(script_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("uninspectable script argument" in error for error in errors), errors
                )
        for argv in (
            ["./gradlew", "-PtestFilter=foo", "test"],
            ["./gradlew", "-DtestFilter=foo", "test"],
            ["gradle", "-PtestInclude=**/*Foo*", "test"],
        ):
            with self.subTest(property_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertTrue(
                    any("Gradle test filtering" in error for error in errors), errors
                )
        for argv in (
            ["make", "test"],
            ["just", "test"],
            ["hatch", "shell"],
            ["python", "-B", "tools/check_docs.py"],
            ["python", "-B", "tools/test_check_kr_receipt.py"],
        ):
            with self.subTest(safe_argv=argv):
                errors = []
                checker.validate_argv(argv, "commands[0].argv", errors)
                self.assertEqual(errors, [], f"unexpected rejection for {argv}: {errors}")

    def test_round5_sensitive_keys_and_bare_jwt_values_are_rejected(self):
        for key in (
            "imsi", "oaid", "vaid", "aaid", "ssid", "SSID", "geo",
            "geo_location", "latitude", "longitude", "imsiHash",
        ):
            with self.subTest(sensitive_key=key):
                data = sample_receipt()
                data["requirement"][key] = "redacted-value"
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("sensitive field name" in error for error in errors), errors
                )
        for value in (
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc123",
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk-",
            "0123456789abcdef0123456789abcdef.0123456789abcdef0123456789abcdef.0123456789abcdef0123456789abcdef",
        ):
            with self.subTest(jwt_value=value[:24]):
                data = sample_receipt()
                data["requirement"]["title"] = value
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("plaintext credentials or sensitive data" in error for error in errors),
                    errors,
                )
        for key in ("pinned_version", "package_name", "reviewerNotes", "session_count"):
            with self.subTest(non_sensitive_key=key):
                errors = []
                checker.scan_sensitive_and_markers(
                    {"requirement": {key: "plain text"}}, [], errors
                )
                self.assertEqual(errors, [])

    def test_round6_sensitive_key_variants_and_padded_tokens_are_rejected(self):
        for key in (
            "ud_id", "u_did", "UdId", "udId", "udID", "uDid", "UDiD",
            "p_uk", "pUk", "pu_k", "s_n", "S_N", "sN",
        ):
            with self.subTest(sensitive_key=key):
                data = sample_receipt()
                data["requirement"][key] = "redacted-value"
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("sensitive field name" in error for error in errors), errors
                )
        data = sample_receipt()
        data["requirement"]["ud_id"] = "a1b2c3d4e5f60718"
        errors = checker.validate_receipt(data)
        self.assertTrue(
            any("sensitive field name" in error for error in errors), errors
        )
        for key, value in (
            ("udidHash", "c" * 64),
            ("pukReference", "docs/puk.md"),
            ("snmp_enabled", "enabled"),
            ("snapshot", "baseline"),
            ("pudding", "dessert"),
        ):
            with self.subTest(allowed_key=key):
                data = sample_receipt()
                data["requirement"][key] = value
                self.assertEqual(checker.validate_receipt(data), [])
        for value in (
            "eyJhbGciOiJIUzI1NiJ9==.eyJzdWIiOiIxIn0==.abc123==",
            "A" * 16 + "==." + "B" * 16 + "==." + "C" * 16 + "==",
        ):
            with self.subTest(padded_token=value[:24]):
                data = sample_receipt()
                data["requirement"]["title"] = value
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("plaintext credentials or sensitive data" in error for error in errors),
                    errors,
                )
        with tempfile.TemporaryDirectory() as directory:
            bad = sample_receipt()
            bad["requirement"]["ud_id"] = "a1b2c3d4e5f60718"
            bad_path = write_receipt(directory, bad)
            status, stdout, stderr = run_cli_subprocess([str(bad_path), "--json"])
            self.assertEqual(stderr, "")
            self.assertEqual(status, 1, stdout)
            self.assertTrue(
                any("sensitive field name" in error for error in json.loads(stdout)["errors"])
            )
            good = sample_receipt()
            good["requirement"]["snmp_enabled"] = "enabled"
            good_path = write_receipt(directory, good)
            status, stdout, stderr = run_cli_subprocess([str(good_path), "--json"])
            self.assertEqual(stderr, "")
            self.assertEqual(status, 0, stdout)
            self.assertEqual(json.loads(stdout), {"valid": True, "errors": []})

    def test_round7_adjacent_sn_fragment_keys_are_rejected(self):
        for key in (
            "s_n_id", "s_n_hash", "s_n_value", "S_N_ID", "sNId", "sn_id",
            "sn_hash", "snHash", "sn_value",
        ):
            with self.subTest(sensitive_key=key):
                data = sample_receipt()
                data["requirement"][key] = "redacted-value"
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("sensitive field name" in error for error in errors), errors
                )
        for key in ("s_n_id", "s_n_hash", "s_n_value"):
            with self.subTest(raw_serial_key=key):
                data = sample_receipt()
                data["requirement"][key] = "a1b2c3d4e5f60718"
                errors = checker.validate_receipt(data)
                self.assertTrue(
                    any("sensitive field name" in error for error in errors), errors
                )
        for key in (
            "snmp_enabled", "snapshot", "status_name", "step_number",
            "sample_name", "reason_summary", "snippet", "snake_case",
            "task_name", "session_name", "s_note", "pudding",
        ):
            with self.subTest(allowed_key=key):
                data = sample_receipt()
                data["requirement"][key] = "plain text"
                self.assertEqual(checker.validate_receipt(data), [])
        with tempfile.TemporaryDirectory() as directory:
            bad = sample_receipt()
            bad["requirement"]["s_n_id"] = "a1b2c3d4e5f60718"
            bad_path = write_receipt(directory, bad)
            status, stdout, stderr = run_cli_subprocess([str(bad_path), "--json"])
            self.assertEqual(stderr, "")
            self.assertEqual(status, 1, stdout)
            self.assertTrue(
                any("sensitive field name" in error for error in json.loads(stdout)["errors"])
            )
            good = sample_receipt()
            good["requirement"]["status_name"] = "passed"
            good_path = write_receipt(directory, good)
            status, stdout, stderr = run_cli_subprocess([str(good_path), "--json"])
            self.assertEqual(stderr, "")
            self.assertEqual(status, 0, stdout)
            self.assertEqual(json.loads(stdout), {"valid": True, "errors": []})


if __name__ == "__main__":
    unittest.main()
