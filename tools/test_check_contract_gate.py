"""Unit and adversarial tests for tools/check_contract_gate.py."""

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
    from .check_contract_matrix import build_report
except ImportError:
    import check_contract_gate as gate
    from check_contract_matrix import build_report

REPO = Path(__file__).resolve().parents[1]
REPO_ALLOWLIST = REPO / ".github/scripts/contract-external-blockers.json"
GATE_SCRIPT = REPO / "tools/check_contract_gate.py"

M1_EXPECTED = {
    "contract.a2a.baselineVersion": "0.3.0",
    "contract.tunnel.alpn": "aether-tunnel/1",
    "contract.gateway.loopback": "127.0.0.1:17860",
}


def make_matrix_payload(overrides=None, *, drop_ids=(), extra_checks=()):
    overrides = overrides or {}
    checks = []
    for cid in sorted(gate.EXPECTED_CHECK_IDS):
        if cid in drop_ids:
            continue
        item = {"id": cid, "status": "ok", "detail": f"{cid} ok"}
        if cid in M1_EXPECTED:
            item["expected"] = M1_EXPECTED[cid]
        if cid in overrides:
            item.update(overrides[cid])
        checks.append(item)
    checks.extend(extra_checks)
    ok = all(item["status"] == "ok" for item in checks)
    return json.dumps({"ok": ok, "checks": checks}), (0 if ok else 1)


def make_allowlist(
    *,
    policy_version="1.0.0",
    updated_at="2026-12-20",
    approved_by="chief:msg_233117bfc4b1",
    max_window_days=14,
    blocker_ids=None,
    first_recorded="2026-12-20",
    entry_updated="2026-12-20",
    eta="2026-12-23",
    expires_on="2026-12-27",
    renewal_count=0,
    h1_mode="keep_fail",
    include_h1=True,
    retired_history=None,
    changelog=None,
):
    if blocker_ids is None:
        blocker_ids = sorted(M1_EXPECTED)
    blockers = []
    for cid in blocker_ids:
        blockers.append(
            {
                "id": cid,
                "expectedStatus": "missing",
                "expectedValue": M1_EXPECTED.get(cid),
                "blockerType": "external_upstream",
                "upstreamOwner": "AD / AetherDesk",
                "reason": f"M1 frozen constant for {cid} awaiting upstream delivery",
                "firstRecordedOn": first_recorded,
                "entryUpdatedAt": entry_updated,
                "upstreamCommittedEta": eta,
                "expiresOn": expires_on,
                "renewalCount": renewal_count,
                "trackingItem": "item-29",
                "owner": "@5102a",
                "escalationTarget": "chief-assistant",
            }
        )
    h1_entry = None
    if include_h1:
        h1_entry = {
            "id": gate.PINNED_H1_ID,
            "coordinate": gate.PINNED_H1_COORDINATE,
            "mode": h1_mode,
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
    if changelog is None:
        changelog = [
            {
                "version": policy_version,
                "date": updated_at,
                "author": "@5102a",
                "rulingRef": approved_by,
                "summary": "Initial M1 external blocker allowlist.",
            }
        ]
    return {
        "schemaVersion": 1,
        "policyVersion": policy_version,
        "updatedAt": updated_at,
        "approvedBy": approved_by,
        "maxWindowDays": max_window_days,
        "contractBlockers": blockers,
        "h1PreflightBlocker": h1_entry,
        "retiredBlockerHistory": {} if retired_history is None else retired_history,
        "changelog": changelog,
    }


class ContractGateTest(unittest.TestCase):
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

    def m1_missing_matrix(self):
        return make_matrix_payload(
            {cid: {"status": "missing"} for cid in M1_EXPECTED}
        )

    def test_clean_pass_17_ok_with_empty_blockers(self):
        raw_out, raw_rc = make_matrix_payload()
        allowlist = self.write_json("allow.json", make_allowlist(blocker_ids=[]))
        result = gate.evaluate_gate(
            raw_out,
            raw_rc,
            allowlist,
            gate_mode="strict",
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(result["gate_verdict"], "PASSED")
        self.assertTrue(result["raw_contract_ok"])
        self.assertEqual(result["semantic_exit_code"], gate.EXIT_PASSED)
        self.assertEqual(result["ci_exit_code"], 0)

    def test_exact_m1_match_strict_and_ci_modes_and_t48h_warning(self):
        raw_out, raw_rc = self.m1_missing_matrix()
        allowlist = self.write_json("allow.json", make_allowlist())

        strict_res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            allowlist,
            gate_mode="strict",
            _today_utc_for_test=date(2026, 12, 27),
        )
        self.assertEqual(strict_res["gate_verdict"], "EXTERNAL_BLOCKED_NON_BLOCKING")
        self.assertFalse(strict_res["raw_contract_ok"])
        self.assertEqual(strict_res["raw_exit_code"], 1)
        self.assertEqual(strict_res["semantic_exit_code"], gate.EXIT_EXTERNAL_BLOCKED)
        self.assertEqual(strict_res["ci_exit_code"], gate.EXIT_EXTERNAL_BLOCKED)
        self.assertEqual(len(strict_res["active_external_blockers"]), 3)

        ci_res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            allowlist,
            gate_mode="ci-allow-documented-blockers",
            _today_utc_for_test=date(2026, 12, 26),
        )
        self.assertEqual(ci_res["gate_verdict"], "EXTERNAL_BLOCKED_NON_BLOCKING")
        self.assertEqual(ci_res["semantic_exit_code"], 10)
        self.assertEqual(ci_res["ci_exit_code"], 0)
        buf = io.StringIO()
        with patch("sys.stdout", buf):
            gate.emit_annotations(ci_res)
        ann = buf.getvalue()
        self.assertIn("::warning::[EXPIRY SOON: <=2d] Contract matrix NOT PASS", ann)

    def test_bidirectional_regression_and_stale_allowlist(self):
        allowlist = self.write_json("allow.json", make_allowlist())

        # Extra regression (undocumented non-ok)
        overrides = {cid: {"status": "missing"} for cid in M1_EXPECTED}
        overrides["contract.acp.protocol"] = {"status": "drift"}
        raw_out, raw_rc = make_matrix_payload(overrides)
        reg = gate.evaluate_gate(
            raw_out,
            raw_rc,
            allowlist,
            gate_mode="ci-allow-documented-blockers",
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(reg["gate_verdict"], "FAIL_UNEXPECTED_NON_OK")
        self.assertEqual(reg["semantic_exit_code"], gate.EXIT_REGRESSION)
        self.assertEqual(reg["ci_exit_code"], gate.EXIT_REGRESSION)
        self.assertEqual(reg["unexpected_non_ok"], ["contract.acp.protocol"])

        # Stale allowlist (one M1 delivered -> ok)
        partial = {
            "contract.tunnel.alpn": {"status": "missing"},
            "contract.gateway.loopback": {"status": "missing"},
        }
        raw_out, raw_rc = make_matrix_payload(partial)
        stale = gate.evaluate_gate(
            raw_out,
            raw_rc,
            allowlist,
            gate_mode="ci-allow-documented-blockers",
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(stale["gate_verdict"], "FAIL_STALE_ALLOWLIST")
        self.assertEqual(stale["semantic_exit_code"], gate.EXIT_STALE_ALLOWLIST)
        self.assertEqual(stale["ci_exit_code"], gate.EXIT_STALE_ALLOWLIST)
        self.assertEqual(stale["stale_allowlist"], ["contract.a2a.baselineVersion"])

    def test_anti_count_swap_and_anti_substring_matching(self):
        allowlist = self.write_json("allow.json", make_allowlist())
        # Same count (3 non-ok), but 1 M1 recovered + 1 regression added
        swap_overrides = {
            "contract.tunnel.alpn": {"status": "missing"},
            "contract.gateway.loopback": {"status": "missing"},
            "contract.mcp.methods": {"status": "drift"},
        }
        raw_out, raw_rc = make_matrix_payload(swap_overrides)
        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            allowlist,
            gate_mode="ci-allow-documented-blockers",
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(res["gate_verdict"], "FAIL_UNEXPECTED_NON_OK")
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_REGRESSION)
        self.assertEqual(res["unexpected_non_ok"], ["contract.mcp.methods"])
        self.assertEqual(res["stale_allowlist"], ["contract.a2a.baselineVersion"])

        # Wildcard / prefix / approximate ID rejected
        for bad_id in ("contract.a2a.*", "contract.a2a", "a2a.baselineVersion"):
            with self.subTest(bad_id=bad_id):
                doc = make_allowlist()
                doc["contractBlockers"][0]["id"] = bad_id
                bad_path = self.write_json("bad_id.json", doc)
                raw_out, raw_rc = self.m1_missing_matrix()
                bad_res = gate.evaluate_gate(
                    raw_out,
                    raw_rc,
                    bad_path,
                    _today_utc_for_test=date(2026, 12, 20),
                )
                self.assertEqual(bad_res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

    def test_frozen_17_id_anchor_fallback_ids_and_status_value_mismatch(self):
        allowlist = self.write_json("allow.json", make_allowlist())

        # Silent shrink 17 -> 16
        raw_out, raw_rc = make_matrix_payload(drop_ids=("contract.mcp.methods",))
        res = gate.evaluate_gate(
            raw_out, raw_rc, allowlist, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_CHECKER_ERROR)
        self.assertIn("contract.mcp.methods", res["errors"][0])

        # N6 fallback exception IDs trigger fail-closed exit 6
        for drop_id, fallback_id in (
            ("contract.gradle.aetherSdk", "contract.gradle.catalog"),
            ("contract.acp.protocol", "contract.acp.catalog"),
            ("contract.android.workflow", "contract.android.buildEntrypoints"),
            ("contract.mcp.methods", "apps/agent-workbench/missing.kt"),
        ):
            with self.subTest(fallback_id=fallback_id):
                raw_out, raw_rc = make_matrix_payload(
                    drop_ids=(drop_id,),
                    extra_checks=(
                        {"id": fallback_id, "status": "missing", "detail": "fallback"},
                    ),
                )
                res = gate.evaluate_gate(
                    raw_out, raw_rc, allowlist, _today_utc_for_test=date(2026, 12, 20)
                )
                self.assertEqual(res["semantic_exit_code"], gate.EXIT_CHECKER_ERROR)
                self.assertIn(fallback_id, res["errors"][0])

        # M1 frozen expectedValue null rejected
        doc_null = make_allowlist()
        doc_null["contractBlockers"][0]["expectedValue"] = None
        null_path = self.write_json("null_val.json", doc_null)
        raw_out, raw_rc = self.m1_missing_matrix()
        res = gate.evaluate_gate(
            raw_out, raw_rc, null_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Status mismatch (drift instead of missing) -> exit 4
        overrides = {cid: {"status": "missing"} for cid in M1_EXPECTED}
        overrides["contract.tunnel.alpn"] = {"status": "drift"}
        raw_out, raw_rc = make_matrix_payload(overrides)
        res = gate.evaluate_gate(
            raw_out, raw_rc, allowlist, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_STATUS_MISMATCH)
        self.assertEqual(res["status_or_value_mismatches"][0]["reason"], "status_mismatch")

        # Expected value mismatch -> exit 4
        overrides = {cid: {"status": "missing"} for cid in M1_EXPECTED}
        overrides["contract.a2a.baselineVersion"] = {"status": "missing", "expected": "0.4.0"}
        raw_out, raw_rc = make_matrix_payload(overrides)
        res = gate.evaluate_gate(
            raw_out, raw_rc, allowlist, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_STATUS_MISMATCH)
        self.assertEqual(
            res["status_or_value_mismatches"][0]["reason"], "expected_value_mismatch"
        )

    def test_allowed_external_blocker_ids_blocks_acp_smuggling(self):
        doc = make_allowlist(
            blocker_ids=sorted(M1_EXPECTED) + ["contract.acp.protocol"]
        )
        doc["contractBlockers"][-1]["expectedStatus"] = "drift"
        doc["contractBlockers"][-1]["expectedValue"] = None
        path = self.write_json("smuggle_acp.json", doc)
        raw_out, raw_rc = self.m1_missing_matrix()
        res = gate.evaluate_gate(
            raw_out, raw_rc, path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)
        self.assertIn("ALLOWED_EXTERNAL_BLOCKER_IDS", res["errors"][0])

    def test_per_item_renewal_does_not_lock_untouched_h1(self):
        base = make_allowlist()
        renewed = copy.deepcopy(base)
        renewed["policyVersion"] = "1.0.1"
        renewed["updatedAt"] = "2026-12-28"
        for item in renewed["contractBlockers"]:
            item["entryUpdatedAt"] = "2026-12-28"
            item["upstreamCommittedEta"] = "2027-01-05"
            item["expiresOn"] = "2027-01-10"
            item["renewalCount"] = 1
        renewed["changelog"].append(
            {
                "version": "1.0.1",
                "date": "2026-12-28",
                "author": "@5102a",
                "rulingRef": "chief:msg_233117bfc4b2",
                "summary": "Renew M1 entries only; H1 remains untouched.",
            }
        )
        base_path = self.write_json("base.json", base)
        curr_path = self.write_json("curr.json", renewed)
        state_path = self.write_text("state.txt", "present\n")
        raw_out, raw_rc = self.m1_missing_matrix()

        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            curr_path,
            gate_mode="ci-allow-documented-blockers",
            base_allowlist_path=base_path,
            base_state_path=state_path,
            _today_utc_for_test=date(2026, 12, 28),
        )
        self.assertEqual(res["gate_verdict"], "EXTERNAL_BLOCKED_NON_BLOCKING")
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_EXTERNAL_BLOCKED)
        self.assertEqual(res["ci_exit_code"], 0)
        self.assertTrue(res["allowlist_modified_in_pr"])

    def test_future_dates_cumulative_ttl_exact_plus_one_and_retired_history(self):
        raw_out, raw_rc = self.m1_missing_matrix()
        base = make_allowlist()
        base_path = self.write_json("base.json", base)
        state_path = self.write_text("state.txt", "present\n")

        # Future updatedAt
        fut = make_allowlist(updated_at="2099-12-01", first_recorded="2099-12-01", entry_updated="2099-12-01", eta="2099-12-02", expires_on="2099-12-05")
        res = gate.evaluate_gate(
            raw_out, raw_rc, self.write_json("fut.json", fut), _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Exceeds MAX_CUMULATIVE_TTL_DAYS (28 days from 2026-12-20 = 2027-01-17)
        over_cum = copy.deepcopy(base)
        over_cum["policyVersion"] = "1.0.2"
        over_cum["updatedAt"] = "2027-01-16"
        over_cum["changelog"].append(
            {
                "version": "1.0.2",
                "date": "2027-01-16",
                "author": "@5102a",
                "rulingRef": "chief:msg_233117bfc4b2",
                "summary": "Attempt cumulative TTL breach.",
            }
        )
        over_cum["contractBlockers"][0]["entryUpdatedAt"] = "2027-01-16"
        over_cum["contractBlockers"][0]["upstreamCommittedEta"] = "2027-01-17"
        over_cum["contractBlockers"][0]["expiresOn"] = "2027-01-19"
        over_cum["contractBlockers"][0]["renewalCount"] = 1
        res = gate.evaluate_gate(
            raw_out, raw_rc, self.write_json("over_cum.json", over_cum), _today_utc_for_test=date(2027, 1, 16)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)
        self.assertIn("MAX_CUMULATIVE_TTL_DAYS", res["errors"][0])

        # Exact +1 renewal violation (staying 0 or jumping +2)
        for bad_rc in (0, 2):
            with self.subTest(bad_renewal_count=bad_rc):
                bad = copy.deepcopy(base)
                bad["policyVersion"] = "1.0.1"
                bad["updatedAt"] = "2026-12-25"
                bad["contractBlockers"][0]["entryUpdatedAt"] = "2026-12-25"
                bad["contractBlockers"][0]["expiresOn"] = "2026-12-30"
                bad["contractBlockers"][0]["renewalCount"] = bad_rc
                bad["changelog"].append(
                    {
                        "version": "1.0.1",
                        "date": "2026-12-25",
                        "author": "@5102a",
                        "rulingRef": "chief:msg_233117bfc4b2",
                        "summary": "Bad renewal increment.",
                    }
                )
                res = gate.evaluate_gate(
                    raw_out,
                    raw_rc,
                    self.write_json(f"bad_rc_{bad_rc}.json", bad),
                    base_allowlist_path=base_path,
                    base_state_path=state_path,
                    _today_utc_for_test=date(2026, 12, 25),
                )
                self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Mutating renewalCount without extending expiresOn
        no_ext = copy.deepcopy(base)
        no_ext["policyVersion"] = "1.0.1"
        no_ext["updatedAt"] = "2026-12-21"
        no_ext["contractBlockers"][0]["renewalCount"] = 1
        no_ext["changelog"].append(
            {
                "version": "1.0.1",
                "date": "2026-12-21",
                "author": "@5102a",
                "rulingRef": "chief:msg_233117bfc4b2",
                "summary": "Unjustified renewalCount change.",
            }
        )
        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            self.write_json("no_ext.json", no_ext),
            base_allowlist_path=base_path,
            base_state_path=state_path,
            _today_utc_for_test=date(2026, 12, 21),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Removing without archiving in retiredBlockerHistory -> exit 5
        unarchived = copy.deepcopy(base)
        unarchived["policyVersion"] = "1.0.1"
        unarchived["updatedAt"] = "2026-12-21"
        removed = unarchived["contractBlockers"].pop(0)
        unarchived["changelog"].append(
            {
                "version": "1.0.1",
                "date": "2026-12-21",
                "author": "@5102a",
                "rulingRef": "chief:msg_233117bfc4b2",
                "summary": "Removed without archive.",
            }
        )
        partial_out, partial_rc = make_matrix_payload(
            {
                cid: {"status": "missing"}
                for cid in M1_EXPECTED
                if cid != removed["id"]
            }
        )
        res = gate.evaluate_gate(
            partial_out,
            partial_rc,
            self.write_json("unarch.json", unarchived),
            base_allowlist_path=base_path,
            base_state_path=state_path,
            _today_utc_for_test=date(2026, 12, 21),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Valid removal with archive -> succeeds
        archived_doc = copy.deepcopy(unarchived)
        archived_doc["retiredBlockerHistory"][removed["id"]] = {
            "firstRecordedOn": removed["firstRecordedOn"],
            "maxRenewalCount": removed["renewalCount"],
            "retiredOn": "2026-12-21",
        }
        archived_path = self.write_json("archived.json", archived_doc)
        res = gate.evaluate_gate(
            partial_out,
            partial_rc,
            archived_path,
            gate_mode="ci-allow-documented-blockers",
            base_allowlist_path=base_path,
            base_state_path=state_path,
            _today_utc_for_test=date(2026, 12, 21),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_EXTERNAL_BLOCKED)
        self.assertEqual(res["ci_exit_code"], 0)

        # R3-m1: Mutating retiredOn in retiredBlockerHistory -> exit 5
        mut_ret = copy.deepcopy(archived_doc)
        mut_ret["policyVersion"] = "1.0.2"
        mut_ret["updatedAt"] = "2026-12-22"
        mut_ret["retiredBlockerHistory"][removed["id"]]["retiredOn"] = "2026-12-22"
        mut_ret["changelog"].append(
            {
                "version": "1.0.2",
                "date": "2026-12-22",
                "author": "@5102a",
                "rulingRef": "chief:msg_233117bfc4b3",
                "summary": "Attempt to mutate retiredOn.",
            }
        )
        res = gate.evaluate_gate(
            partial_out,
            partial_rc,
            self.write_json("mut_ret.json", mut_ret),
            base_allowlist_path=archived_path,
            base_state_path=state_path,
            _today_utc_for_test=date(2026, 12, 22),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)
        self.assertIn("retiredOn is immutable", res["errors"][0])

        # Delete-and-readd trying to reset renewalCount=0 -> exit 5
        readd_reset = copy.deepcopy(archived_doc)
        readd_reset["policyVersion"] = "1.0.2"
        readd_reset["updatedAt"] = "2026-12-22"
        readd_item = copy.deepcopy(removed)
        readd_item["firstRecordedOn"] = "2026-12-22"
        readd_item["entryUpdatedAt"] = "2026-12-22"
        readd_item["renewalCount"] = 0
        readd_reset["contractBlockers"].append(readd_item)
        readd_reset["changelog"].append(
            {
                "version": "1.0.2",
                "date": "2026-12-22",
                "author": "@5102a",
                "rulingRef": "chief:msg_233117bfc4b3",
                "summary": "Attempt delete-and-readd reset.",
            }
        )
        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            self.write_json("readd_reset.json", readd_reset),
            base_allowlist_path=archived_path,
            base_state_path=state_path,
            _today_utc_for_test=date(2026, 12, 22),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Valid re-add preserving firstRecordedOn and renewalCount = maxRenewalCount + 1
        readd_ok = copy.deepcopy(readd_reset)
        readd_ok["contractBlockers"][-1]["firstRecordedOn"] = removed["firstRecordedOn"]
        readd_ok["contractBlockers"][-1]["renewalCount"] = 1
        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            self.write_json("readd_ok.json", readd_ok),
            gate_mode="ci-allow-documented-blockers",
            base_allowlist_path=archived_path,
            base_state_path=state_path,
            _today_utc_for_test=date(2026, 12, 22),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_EXTERNAL_BLOCKED)
        self.assertEqual(res["ci_exit_code"], 0)

        # Change without policyVersion bump -> exit 5
        no_bump = copy.deepcopy(base)
        no_bump["contractBlockers"][0]["reason"] = "Updated reason without bump"
        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            self.write_json("no_bump.json", no_bump),
            base_allowlist_path=base_path,
            base_state_path=state_path,
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

    def test_base_state_and_base_allowlist_fail_closed(self):
        raw_out, raw_rc = self.m1_missing_matrix()
        curr_path = self.write_json("curr.json", make_allowlist())

        # Missing base-state file
        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            curr_path,
            base_state_path=self.tmp / "nonexistent-state.txt",
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Invalid base-state value
        bad_state = self.write_text("bad_state.txt", "maybe\n")
        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            curr_path,
            base_state_path=bad_state,
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # present with missing or 0-byte base allowlist
        present_state = self.write_text("present.txt", "present\n")
        empty_base = self.write_text("empty_base.json", "")
        for base_arg in (None, self.tmp / "missing.json", empty_base):
            with self.subTest(base_arg=base_arg):
                res = gate.evaluate_gate(
                    raw_out,
                    raw_rc,
                    curr_path,
                    base_allowlist_path=base_arg,
                    base_state_path=present_state,
                    _today_utc_for_test=date(2026, 12, 20),
                )
                self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # R3-m2(a) & (b): PR / pull_request_target / merge_group events reject not_pr and omitted base args
        not_pr_state = self.write_text("not_pr.txt", "not_pr\n")
        for event_name in ("pull_request", "pull_request_target", "merge_group"):
            with patch.dict(os.environ, {"GITHUB_EVENT_NAME": event_name}, clear=False):
                with self.subTest(event=event_name, mode="not_pr"):
                    res = gate.evaluate_gate(
                        raw_out,
                        raw_rc,
                        curr_path,
                        base_state_path=not_pr_state,
                        _today_utc_for_test=date(2026, 12, 20),
                    )
                    self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)
                with self.subTest(event=event_name, mode="omit_both"):
                    res = gate.evaluate_gate(
                        raw_out,
                        raw_rc,
                        curr_path,
                        _today_utc_for_test=date(2026, 12, 20),
                    )
                    self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # R3-m2(c): base-state=absent enforces initial-entry invariants
        absent_state = self.write_text("absent.txt", "absent\n")
        with patch.dict(os.environ, {"GITHUB_EVENT_NAME": "pull_request"}, clear=False):
            ok_intro = gate.evaluate_gate(
                raw_out,
                raw_rc,
                curr_path,
                gate_mode="ci-allow-documented-blockers",
                base_state_path=absent_state,
                _today_utc_for_test=date(2026, 12, 20),
            )
            self.assertEqual(ok_intro["semantic_exit_code"], gate.EXIT_EXTERNAL_BLOCKED)
            self.assertTrue(ok_intro["allowlist_modified_in_pr"])

            bad_intro_doc = make_allowlist(
                first_recorded="2026-12-10",
                entry_updated="2026-12-20",
                renewal_count=2,
            )
            bad_intro_path = self.write_json("bad_intro.json", bad_intro_doc)
            bad_intro = gate.evaluate_gate(
                raw_out,
                raw_rc,
                bad_intro_path,
                base_state_path=absent_state,
                _today_utc_for_test=date(2026, 12, 20),
            )
            self.assertEqual(bad_intro["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

    def test_placeholders_ruling_refs_changelog_and_secrets(self):
        raw_out, raw_rc = self.m1_missing_matrix()

        # Placeholders
        for token in ("chief:msg_TBD_after_review", "TBD_2026", "foo_TODO_bar", "PLACEHOLDER"):
            with self.subTest(placeholder=token):
                doc = make_allowlist()
                doc["contractBlockers"][0]["reason"] = f"Reason with {token}"
                res = gate.evaluate_gate(
                    raw_out,
                    raw_rc,
                    self.write_json("ph.json", doc),
                    _today_utc_for_test=date(2026, 12, 20),
                )
                self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Invalid rulingRef
        bad_ref = make_allowlist(approved_by="chief:not-a-valid-ref")
        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            self.write_json("bad_ref.json", bad_ref),
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Duplicate JSON key
        dup_path = self.write_text(
            "dup.json", '{"schemaVersion": 1, "schemaVersion": 1}\n'
        )
        res = gate.evaluate_gate(
            raw_out, raw_rc, dup_path, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Changelog version non-increasing & history tampering
        base = make_allowlist()
        base_path = self.write_json("base_cl.json", base)
        state_path = self.write_text("state_cl.txt", "present\n")
        tampered = copy.deepcopy(base)
        tampered["policyVersion"] = "1.0.1"
        tampered["changelog"][0]["summary"] = "Rewritten history."
        tampered["changelog"].append(
            {
                "version": "1.0.1",
                "date": "2026-12-20",
                "author": "@5102a",
                "rulingRef": "chief:msg_233117bfc4b2",
                "summary": "Appended entry.",
            }
        )
        res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            self.write_json("tampered_cl.json", tampered),
            base_allowlist_path=base_path,
            base_state_path=state_path,
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)

        # Secret scanning (construct synthetic tokens dynamically)
        secrets = (
            "ghp_" + "A" * 24,
            "AKIA" + "0" * 16,
            "sk-proj-" + "b" * 24,
            "-----BEGIN RSA " + "PRIVATE KEY-----",
        )
        for idx, secret in enumerate(secrets):
            with self.subTest(secret_idx=idx):
                doc = make_allowlist()
                doc["contractBlockers"][0]["reason"] = f"leak {secret}"
                res = gate.evaluate_gate(
                    raw_out,
                    raw_rc,
                    self.write_json(f"sec_{idx}.json", doc),
                    _today_utc_for_test=date(2026, 12, 20),
                )
                self.assertEqual(res["semantic_exit_code"], gate.EXIT_ALLOWLIST_INVALID)
                self.assertIn("potential secret detected", res["errors"][0])

    def test_expiry_and_compound_failure_independent_escalation(self):
        allowlist = self.write_json("allow.json", make_allowlist())
        raw_out, raw_rc = self.m1_missing_matrix()

        # Expired alone -> exit 3 + escalation
        exp = gate.evaluate_gate(
            raw_out,
            raw_rc,
            allowlist,
            gate_mode="ci-allow-documented-blockers",
            _today_utc_for_test=date(2026, 12, 28),
        )
        self.assertEqual(exp["gate_verdict"], "FAIL_ALLOWLIST_EXPIRED")
        self.assertEqual(exp["semantic_exit_code"], gate.EXIT_EXPIRED)
        self.assertEqual(exp["ci_exit_code"], gate.EXIT_EXPIRED)
        self.assertTrue(exp["escalation_required"])
        self.assertEqual(len(exp["expired_entries"]), 3)

        # Compound failure: regression + expired + stale -> exit 1 AND independent escalation
        compound_overrides = {
            "contract.tunnel.alpn": {"status": "missing"},
            "contract.gateway.loopback": {"status": "missing"},
            "contract.mcp.protocolVersion": {"status": "drift"},
        }
        comp_out, comp_rc = make_matrix_payload(compound_overrides)
        comp = gate.evaluate_gate(
            comp_out,
            comp_rc,
            allowlist,
            gate_mode="ci-allow-documented-blockers",
            _today_utc_for_test=date(2026, 12, 28),
        )
        self.assertEqual(comp["gate_verdict"], "FAIL_UNEXPECTED_NON_OK")
        self.assertEqual(comp["semantic_exit_code"], gate.EXIT_REGRESSION)
        self.assertIn("FAIL_ALLOWLIST_EXPIRED", comp["failures"])
        self.assertIn("FAIL_STALE_ALLOWLIST", comp["failures"])
        self.assertTrue(comp["escalation_required"])

        buf = io.StringIO()
        with patch("sys.stdout", buf):
            gate.emit_annotations(comp)
        ann = buf.getvalue()
        self.assertIn("::error::FAIL_UNEXPECTED_NON_OK", ann)
        self.assertIn("::error::[ESCALATE TO chief-assistant]", ann)

    def test_checker_errors_timeout_stderr_utf8_and_write_failure(self):
        allowlist = self.write_json("allow.json", make_allowlist())
        raw_out, raw_rc = self.m1_missing_matrix()

        # Non-empty stderr
        res = gate.evaluate_gate(
            raw_out, raw_rc, allowlist, raw_stderr="boom", _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_CHECKER_ERROR)

        # Unexpected exit code 2
        res = gate.evaluate_gate(
            raw_out, 2, allowlist, _today_utc_for_test=date(2026, 12, 20)
        )
        self.assertEqual(res["semantic_exit_code"], gate.EXIT_CHECKER_ERROR)

        # Corrupt JSON / empty stdout / inconsistent ok
        for bad_out, bad_rc in (
            ("", 1),
            ("{not json", 1),
            (json.dumps({"ok": True, "checks": json.loads(raw_out)["checks"]}), 0),
            (raw_out, 0),
        ):
            with self.subTest(bad_rc=bad_rc, snippet=bad_out[:20]):
                res = gate.evaluate_gate(
                    bad_out, bad_rc, allowlist, _today_utc_for_test=date(2026, 12, 20)
                )
                self.assertEqual(res["semantic_exit_code"], gate.EXIT_CHECKER_ERROR)

        # Timeout in run_contract_matrix_subprocess
        with patch.object(
            subprocess, "run", side_effect=subprocess.TimeoutExpired(cmd="x", timeout=1)
        ):
            _, _, rc, err = gate.run_contract_matrix_subprocess(REPO, timeout_sec=1)
            self.assertEqual(rc, -1)
            self.assertIn("timed out", err)

        # R3-m3(a): Non-UTF-8 output fails closed
        with patch.object(
            subprocess,
            "run",
            side_effect=UnicodeDecodeError("utf-8", b"\xff", 0, 1, "bad byte"),
        ):
            _, _, rc, err = gate.run_contract_matrix_subprocess(REPO, timeout_sec=5)
            self.assertEqual(rc, -1)
            self.assertIn("non-UTF-8", err)

        # Write failure in main() returns EXIT_CHECKER_ERROR (6)
        blocking_dir = self.tmp / "unwritable_target"
        blocking_dir.mkdir()
        with patch.object(
            gate, "run_contract_matrix_subprocess", return_value=(raw_out, "", raw_rc, None)
        ):
            with patch("sys.stdout", io.StringIO()), patch("sys.stderr", io.StringIO()):
                rc = gate.main(
                    [
                        "--allowlist",
                        str(allowlist),
                        "--gate-out",
                        str(blocking_dir),
                    ]
                )
            self.assertEqual(rc, gate.EXIT_CHECKER_ERROR)

    def test_cli_rejects_bypass_flags_and_non_positive_timeout(self):
        allowlist = self.write_json("allow.json", make_allowlist())
        for bad_args in (
            ["--allowlist", str(allowlist), "--today", "2026-12-20"],
            ["--allowlist", str(allowlist), "--skip-expiry"],
            ["--allowlist", str(allowlist), "--ignore-blockers"],
            ["--allowlist", str(allowlist), "--timeout", "0"],
            ["--allowlist", str(allowlist), "--timeout", "-5"],
        ):
            with self.subTest(bad_args=bad_args):
                with patch("sys.stderr", io.StringIO()):
                    with self.assertRaises(SystemExit) as ctx:
                        gate.main(bad_args)
                self.assertEqual(ctx.exception.code, 2)

    def test_repository_allowlist_and_live_matrix_integration(self):
        report = build_report(REPO)
        raw_out = json.dumps(report.as_dict())
        raw_rc = 0 if report.ok else 1
        self.assertEqual(raw_rc, 0)

        ci_res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            REPO_ALLOWLIST,
            gate_mode="ci-allow-documented-blockers",
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(ci_res["gate_verdict"], "PASSED")
        self.assertTrue(ci_res["raw_contract_ok"])
        self.assertEqual(ci_res["raw_exit_code"], 0)
        self.assertEqual(ci_res["semantic_exit_code"], gate.EXIT_PASSED)
        self.assertEqual(ci_res["ci_exit_code"], 0)
        self.assertEqual(ci_res["active_external_blockers"], [])
        self.assertEqual(ci_res["stale_allowlist"], [])

        allowlist_doc = json.loads(REPO_ALLOWLIST.read_text(encoding="utf-8"))
        self.assertEqual(allowlist_doc["contractBlockers"], [])
        self.assertEqual(
            set(allowlist_doc["retiredBlockerHistory"].keys()),
            set(M1_EXPECTED),
        )

        strict_res = gate.evaluate_gate(
            raw_out,
            raw_rc,
            REPO_ALLOWLIST,
            gate_mode="strict",
            _today_utc_for_test=date(2026, 12, 20),
        )
        self.assertEqual(strict_res["gate_verdict"], "PASSED")
        self.assertEqual(strict_res["ci_exit_code"], gate.EXIT_PASSED)


if __name__ == "__main__":
    unittest.main()
