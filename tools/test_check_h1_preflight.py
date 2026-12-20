"""Unit, isolation (-I -B), and adversarial tests for tools/check_h1_preflight.py."""

import copy
from datetime import date
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

try:
    from . import check_contract_gate as gate
    from . import check_h1_preflight as preflight
except ImportError:
    import check_contract_gate as gate
    import check_h1_preflight as preflight

REPO = Path(__file__).resolve().parents[1]
REPO_ALLOWLIST = REPO / ".github/scripts/contract-external-blockers.json"
PREFLIGHT_SCRIPT = REPO / "tools/check_h1_preflight.py"


def make_h1_allowlist(
    *,
    mode="keep_fail",
    include_h1=True,
    updated_at="2026-12-20",
    first_recorded="2026-12-20",
    entry_updated="2026-12-20",
    eta="2026-12-23",
    expires_on="2026-12-27",
    renewal_count=0,
):
    h1_entry = None
    if include_h1:
        h1_entry = {
            "id": gate.PINNED_H1_ID,
            "coordinate": gate.PINNED_H1_COORDINATE,
            "mode": mode,
            "blockerType": "external_upstream",
            "upstreamOwner": "AD / AetherDesk",
            "reason": "H1 pinned SDK 0.8.4 awaiting controlled Maven repo",
            "firstRecordedOn": first_recorded,
            "entryUpdatedAt": entry_updated,
            "upstreamCommittedEta": eta,
            "expiresOn": expires_on,
            "renewalCount": renewal_count,
            "trackingItem": "item-29",
            "owner": "@5102a",
            "escalationTarget": "chief-assistant",
        }
    return {
        "schemaVersion": 1,
        "policyVersion": "1.0.0",
        "updatedAt": updated_at,
        "approvedBy": "chief:msg_233117bfc4b1",
        "maxWindowDays": 14,
        "contractBlockers": [],
        "h1PreflightBlocker": h1_entry,
        "retiredBlockerHistory": {},
        "changelog": [
            {
                "version": "1.0.0",
                "date": updated_at,
                "author": "@5102a",
                "rulingRef": "chief:msg_233117bfc4b1",
                "summary": "H1 preflight test allowlist.",
            }
        ],
    }


class H1PreflightTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp = Path(tmp.name)
        env_patch = patch.dict(os.environ, {}, clear=False)
        env_patch.start()
        self.addCleanup(env_patch.stop)
        os.environ.pop("GITHUB_EVENT_NAME", None)

    def write_json(self, name, payload):
        path = self.tmp / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
        return path

    def write_text(self, name, text):
        path = self.tmp / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    def create_sdk_dir(self, name="sdk", *, pom_bytes=b"<project/>", aar_bytes=b"aar", jar_bytes=None):
        sdk_dir = self.tmp / name
        sdk_dir.mkdir(parents=True, exist_ok=True)
        if pom_bytes is not None:
            (sdk_dir / "aether-client-sdk-0.8.4.pom").write_bytes(pom_bytes)
        if aar_bytes is not None:
            (sdk_dir / "aether-client-sdk-0.8.4.aar").write_bytes(aar_bytes)
        if jar_bytes is not None:
            (sdk_dir / "aether-client-sdk-0.8.4.jar").write_bytes(jar_bytes)
        return sdk_dir

    def test_isolated_mode_help_and_runtime_smoke(self):
        # N1 mandatory: python -I -B --help exits 0 with no ModuleNotFoundError
        proc = subprocess.run(
            [sys.executable, "-I", "-B", str(PREFLIGHT_SCRIPT), "--help"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            check=False,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertNotIn("ModuleNotFoundError", proc.stderr)
        self.assertIn("--sdk-dir", proc.stdout)

        # Isolated runtime with decoy check_contract_gate.py in cwd & PYTHONPATH
        decoy_dir = self.tmp / "decoy"
        decoy_dir.mkdir()
        (decoy_dir / "check_contract_gate.py").write_text(
            'raise RuntimeError("PWNED_BY_DECOY")\n', encoding="utf-8"
        )
        today_str = date.today().isoformat()
        # Use UTC date to align with live runtime clock
        from datetime import datetime, timezone

        utc_today = datetime.now(timezone.utc).date()
        utc_str = utc_today.isoformat()
        from datetime import timedelta

        eta_str = (utc_today + timedelta(days=2)).isoformat()
        exp_str = (utc_today + timedelta(days=5)).isoformat()
        allow_path = self.write_json(
            "live_allow.json",
            make_h1_allowlist(
                mode="keep_fail",
                updated_at=utc_str,
                first_recorded=utc_str,
                entry_updated=utc_str,
                eta=eta_str,
                expires_on=exp_str,
            ),
        )
        state_path = self.write_text("not_pr.txt", "not_pr\n")
        status_out = self.tmp / "status.json"
        gh_out = self.tmp / "github_output.txt"
        env = {**os.environ, "PYTHONPATH": str(decoy_dir)}
        env.pop("GITHUB_EVENT_NAME", None)

        # Missing SDK under keep_fail -> exit 1
        proc_miss = subprocess.run(
            [
                sys.executable,
                "-I",
                "-B",
                str(PREFLIGHT_SCRIPT),
                "--sdk-dir",
                str(self.tmp / "nonexistent-sdk"),
                "--allowlist",
                str(allow_path),
                "--base-state",
                str(state_path),
                "--status-out",
                str(status_out),
                "--github-output",
                str(gh_out),
            ],
            cwd=str(decoy_dir),
            env=env,
            capture_output=True,
            text=True,
            encoding="utf-8",
            check=False,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
        self.assertEqual(proc_miss.returncode, 1, proc_miss.stderr)
        self.assertNotIn("PWNED_BY_DECOY", proc_miss.stderr)
        status_data = json.loads(status_out.read_text(encoding="utf-8"))
        self.assertEqual(status_data["verdict"], "H1_UPSTREAM_MISSING")
        self.assertEqual(status_data["preflight_status"], "missing")
        gh_lines = gh_out.read_text(encoding="utf-8")
        self.assertIn("preflight_status=missing", gh_lines)
        self.assertIn("semantic_exit_code=1", gh_lines)

        # Present non-empty SDK under keep_fail -> exit 0 (READY)
        sdk_dir = self.create_sdk_dir("ready_sdk")
        status_ready = self.tmp / "status_ready.json"
        proc_ok = subprocess.run(
            [
                sys.executable,
                "-I",
                "-B",
                str(PREFLIGHT_SCRIPT),
                "--sdk-dir",
                str(sdk_dir),
                "--allowlist",
                str(allow_path),
                "--base-state",
                str(state_path),
                "--status-out",
                str(status_ready),
            ],
            cwd=str(decoy_dir),
            env=env,
            capture_output=True,
            text=True,
            encoding="utf-8",
            check=False,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
        self.assertEqual(proc_ok.returncode, 0, proc_ok.stderr)
        ready_data = json.loads(status_ready.read_text(encoding="utf-8"))
        self.assertEqual(ready_data["verdict"], "READY")
        self.assertEqual(ready_data["preflight_status"], "ready")
        self.assertTrue(today_str)

    def test_keep_fail_null_and_blocked_by_upstream_modes(self):
        missing_dir = self.tmp / "absent-sdk"

        # keep_fail before expiry -> exit 1
        keep_path = self.write_json("keep.json", make_h1_allowlist(mode="keep_fail"))
        res = preflight.evaluate_h1_preflight(
            missing_dir, keep_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["verdict"], "H1_UPSTREAM_MISSING")
        self.assertEqual(res["semantic_exit_code"], 1)
        self.assertEqual(res["ci_exit_code"], 1)
        self.assertFalse(res["escalation_required"])

        # keep_fail after expiry -> exit 3 + escalation
        exp_keep = preflight.evaluate_h1_preflight(
            missing_dir, keep_path, _today_utc_for_test=date(2026, 12, 28)
        )
        self.assertEqual(exp_keep["verdict"], "H1_EXPIRED_ESCALATE_CHIEF")
        self.assertEqual(exp_keep["semantic_exit_code"], 3)
        self.assertEqual(exp_keep["ci_exit_code"], 3)
        self.assertTrue(exp_keep["escalation_required"])
        self.assertEqual(exp_keep["overdueDays"], 1)

        # null h1PreflightBlocker missing -> exit 1; present (.jar) -> exit 0
        null_path = self.write_json("null_h1.json", make_h1_allowlist(include_h1=False))
        res_null = preflight.evaluate_h1_preflight(
            missing_dir, null_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res_null["verdict"], "H1_UPSTREAM_MISSING")
        self.assertEqual(res_null["ci_exit_code"], 1)
        jar_sdk = self.create_sdk_dir("jar_sdk", aar_bytes=None, jar_bytes=b"jar")
        res_jar = preflight.evaluate_h1_preflight(
            jar_sdk, null_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res_jar["verdict"], "READY")
        self.assertEqual(res_jar["ci_exit_code"], 0)

        # blocked_by_upstream before expiry -> sem=11, ci=0; after expiry -> sem=3, ci=3
        opt_b_path = self.write_json(
            "opt_b.json", make_h1_allowlist(mode="blocked_by_upstream")
        )
        res_b = preflight.evaluate_h1_preflight(
            missing_dir, opt_b_path, _today_utc_for_test=date(2026, 12, 26)
        )
        self.assertEqual(res_b["verdict"], "H1_BLOCKED_BY_UPSTREAM")
        self.assertEqual(res_b["preflight_status"], "blocked_by_upstream")
        self.assertEqual(res_b["semantic_exit_code"], 11)
        self.assertEqual(res_b["ci_exit_code"], 0)
        self.assertFalse(res_b["gradle_executed"])
        self.assertFalse(res_b["apk_verified"])

        exp_b = preflight.evaluate_h1_preflight(
            missing_dir, opt_b_path, _today_utc_for_test=date(2026, 12, 28)
        )
        self.assertEqual(exp_b["verdict"], "H1_EXPIRED_ESCALATE_CHIEF")
        self.assertEqual(exp_b["semantic_exit_code"], 3)
        self.assertEqual(exp_b["ci_exit_code"], 3)
        self.assertTrue(exp_b["escalation_required"])

    def test_zero_byte_artifacts_rejected_and_stale_waiver_detected(self):
        opt_b_path = self.write_json(
            "opt_b.json", make_h1_allowlist(mode="blocked_by_upstream")
        )
        keep_path = self.write_json("keep.json", make_h1_allowlist(mode="keep_fail"))

        # 0-byte .pom must NOT count as ready
        zero_pom = self.create_sdk_dir("zero_pom", pom_bytes=b"", aar_bytes=b"aar")
        res = preflight.evaluate_h1_preflight(
            zero_pom, keep_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["verdict"], "H1_UPSTREAM_MISSING")
        self.assertEqual(res["missing"], ["non-empty .pom"])

        # 0-byte .aar must NOT count as ready
        zero_aar = self.create_sdk_dir("zero_aar", pom_bytes=b"<p/>", aar_bytes=b"")
        res = preflight.evaluate_h1_preflight(
            zero_aar, opt_b_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["verdict"], "H1_BLOCKED_BY_UPSTREAM")
        self.assertEqual(res["missing"], ["non-empty .aar/.jar"])

        # Ready SDK + blocked_by_upstream -> stale exit 2
        ready_sdk = self.create_sdk_dir("ready_stale")
        stale = preflight.evaluate_h1_preflight(
            ready_sdk, opt_b_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(stale["verdict"], "H1_ALLOWLIST_STALE")
        self.assertEqual(stale["semantic_exit_code"], 2)
        self.assertEqual(stale["ci_exit_code"], 2)

        # Ready SDK + keep_fail -> READY exit 0
        ready = preflight.evaluate_h1_preflight(
            ready_sdk, keep_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(ready["verdict"], "READY")
        self.assertEqual(ready["ci_exit_code"], 0)

    def test_base_state_fail_closed_and_invalid_allowlist(self):
        missing_dir = self.tmp / "absent-sdk"
        allow_path = self.write_json("allow.json", make_h1_allowlist())

        # Corrupt allowlist
        bad_path = self.write_text("bad.json", "{not-json")
        res = preflight.evaluate_h1_preflight(
            missing_dir, bad_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["verdict"], "FAIL_ALLOWLIST_INVALID")
        self.assertEqual(res["semantic_exit_code"], 5)
        self.assertEqual(res["ci_exit_code"], 5)

        # present with missing base file -> exit 5
        present_state = self.write_text("present.txt", "present\n")
        res = preflight.evaluate_h1_preflight(
            missing_dir,
            allow_path,
            base_allowlist_path=self.tmp / "missing_base.json",
            base_state_path=present_state,
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(res["semantic_exit_code"], 5)

        # pull_request event with not_pr or omitted base args -> exit 5
        not_pr_state = self.write_text("not_pr.txt", "not_pr\n")
        with patch.dict(os.environ, {"GITHUB_EVENT_NAME": "pull_request"}, clear=False):
            res_not_pr = preflight.evaluate_h1_preflight(
                missing_dir,
                allow_path,
                base_state_path=not_pr_state,
                _today_utc_for_test=date(2026, 12, 20),
            )
            self.assertEqual(res_not_pr["semantic_exit_code"], 5)

            res_omit = preflight.evaluate_h1_preflight(
                missing_dir,
                allow_path,
                _today_utc_for_test=date(2026, 12, 20),
            )
            self.assertEqual(res_omit["semantic_exit_code"], 5)

    def test_symlink_sibling_gate_module_refused_and_main_annotations(self):
        # R3-m3(c): symlink defense in depth
        with patch.object(Path, "is_symlink", return_value=True):
            with self.assertRaises(ImportError) as ctx:
                preflight._load_gate_module()
            self.assertIn("symlinked sibling gate module", str(ctx.exception))

        # Main emits escalation annotation on expired result and handles write error
        expired_result = {
            "verdict": "H1_EXPIRED_ESCALATE_CHIEF",
            "preflight_status": "expired",
            "semantic_exit_code": 3,
            "ci_exit_code": 3,
            "gradle_executed": False,
            "apk_verified": False,
            "coordinate": gate.PINNED_H1_COORDINATE,
            "eval_date_utc": "2026-12-28",
            "expiresOn": "2026-12-27",
            "overdueDays": 1,
            "trackingItem": "item-29",
            "escalationTarget": "chief-assistant",
            "escalation_required": True,
            "missing": ["dir"],
        }
        status_out = self.tmp / "exp_status.json"
        buf = io.StringIO()
        with patch.object(preflight, "evaluate_h1_preflight", return_value=expired_result):
            with patch("sys.stdout", buf):
                rc = preflight.main(
                    [
                        "--sdk-dir",
                        str(self.tmp / "absent"),
                        "--allowlist",
                        str(REPO_ALLOWLIST),
                        "--status-out",
                        str(status_out),
                    ]
                )
        self.assertEqual(rc, 3)
        self.assertIn("::error::[ESCALATE TO chief-assistant] H1_EXPIRED", buf.getvalue())

        # OSError writing status_out returns EXIT_CHECKER_ERROR (6)
        dir_target = self.tmp / "is_a_dir"
        dir_target.mkdir()
        with patch.object(preflight, "evaluate_h1_preflight", return_value=expired_result):
            with patch("sys.stdout", io.StringIO()), patch("sys.stderr", io.StringIO()):
                rc = preflight.main(
                    [
                        "--sdk-dir",
                        str(self.tmp / "absent"),
                        "--allowlist",
                        str(REPO_ALLOWLIST),
                        "--status-out",
                        str(dir_target),
                    ]
                )
        self.assertEqual(rc, gate.EXIT_CHECKER_ERROR)

    def test_repository_allowlist_option_a_keep_fail(self):
        missing_dir = self.tmp / "no-sdk-here"
        active = preflight.evaluate_h1_preflight(
            missing_dir, REPO_ALLOWLIST, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(active["verdict"], "H1_UPSTREAM_MISSING")
        self.assertEqual(active["semantic_exit_code"], 1)
        self.assertEqual(active["ci_exit_code"], 1)
        self.assertEqual(active["expiresOn"], "2026-12-27")
        self.assertEqual(active["daysRemaining"], 7)

        expired = preflight.evaluate_h1_preflight(
            missing_dir, REPO_ALLOWLIST, _today_utc_for_test=date(2026, 12, 28)
        )
        self.assertEqual(expired["verdict"], "H1_EXPIRED_ESCALATE_CHIEF")
        self.assertEqual(expired["semantic_exit_code"], 3)
        self.assertEqual(expired["ci_exit_code"], 3)
        self.assertTrue(expired["escalation_required"])


if __name__ == "__main__":
    unittest.main()
