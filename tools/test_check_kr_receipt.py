"""Offline tests for the KR3.1 receipt checker. No network and no repository writes."""

from contextlib import redirect_stderr, redirect_stdout
from copy import deepcopy
import hashlib
from io import StringIO
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_kr_receipt as checker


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
            "report_sha256": "2" * 64,
            "signature": "ed25519:" + "A" * 44 + ":sha256:" + "3" * 64,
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


def create_evidence_files(directory, data):
    root = Path(directory)
    log_path = root / data["commands"][0]["raw_log_path"]
    log_path.parent.mkdir(parents=True, exist_ok=True)
    log_path.write_text("OK: layout and local Markdown paths\n", encoding="utf-8")
    artifact_path = root / data["artifacts"][0]["path"]
    artifact_path.parent.mkdir(parents=True, exist_ok=True)
    artifact_path.write_bytes(b"<testsuite tests=\"8\" failures=\"0\"/>\n")
    data["artifacts"][0]["size_bytes"] = artifact_path.stat().st_size
    data["artifacts"][0]["sha256"] = hashlib.sha256(artifact_path.read_bytes()).hexdigest()
    report_path = root / data["independent_review"]["report_path"]
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text("# Independent review\n\nDecision: CLEAN\n", encoding="utf-8")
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


if __name__ == "__main__":
    unittest.main()
