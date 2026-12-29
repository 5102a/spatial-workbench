"""Tests for the AgentOS D / L / A consumer verifier and its synthetic matrix.

Run from the repository root: python3 -B tools/agentos_contract_consumer/test_verify.py
"""

import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import fixtures
import verify

REQUIRED_REJECTS = {
    "D": ("cross_task", "expired", "revoked", "unknown_field", "privacy_leak", "schema",
          "out_of_order", "replay", "broken_chain", "broker_spoof", "unknown_version",
          "execution_not_permitted", "digest_mismatch"),
    "L": ("stale_generation", "expired", "revoked", "lease_not_active", "double_occupancy",
          "cross_task", "privacy_leak", "sdk_permission_claim", "schema", "ttl_mismatch",
          "idempotency_conflict", "digest_mismatch", "unknown_version", "broker_spoof",
          "out_of_order", "broken_chain", "unknown_field", "replay"),
    "A": ("weak_evidence_escalation", "deny_requested_spoof", "cross_task", "broken_chain",
          "privacy_leak", "schema", "stale_fencing_token", "revoked", "replay",
          "digest_mismatch", "unknown_version", "broker_spoof", "out_of_order",
          "unknown_field"),
}


class MatrixTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.engine = verify.SchemaEngine.vendored()
        cls.rows = verify.run_matrix(cls.engine)

    def test_every_case_matches_its_expected_code(self):
        self.assertEqual(len(self.rows), len(fixtures.CASES))
        for row in self.rows:
            with self.subTest(case=row["name"]):
                self.assertEqual(row["actual"], row["expect"], row["reason"])

    def test_matrix_names_are_unique(self):
        names = [case["name"] for case in fixtures.CASES]
        self.assertEqual(len(names), len(set(names)))

    def test_each_grid_has_two_accepts_and_four_rejects(self):
        for grid in "DLA":
            with self.subTest(grid=grid):
                rows = [row for row in self.rows if row["grid"] == grid]
                self.assertGreaterEqual(sum(1 for row in rows if row["expect"] == "accept"), 2)
                self.assertGreaterEqual(sum(1 for row in rows if row["expect"] != "accept"), 4)
                rejected = {row["expect"] for row in rows if row["expect"] != "accept"}
                self.assertTrue(set(REQUIRED_REJECTS[grid]) <= rejected, set(REQUIRED_REJECTS[grid]) - rejected)

    def test_positives_bind_to_one_task_context_and_carry_real_digests(self):
        for receipt in fixtures.POSITIVES:
            with self.subTest(receipt=receipt["receipt_id"]):
                for key in ("project_id", "run_id", "task_id"):
                    self.assertEqual(receipt["correlation"][key], fixtures.CONTEXT[key])
                for field in ("issued_at", "expires_at"):
                    self.assertIsNotNone(verify.parse_instant(receipt[field]))
                self.assertEqual(verify.canonical_digest(receipt), receipt["digest"])
                parent_id = receipt["correlation"]["parent_receipt_id"]
                if parent_id is not None:
                    self.assertEqual(fixtures.CONTEXT["parents"][parent_id],
                                     receipt["correlation"]["parent_digest"])

    def test_fixtures_only_use_placeholder_paths(self):
        absolute = re.compile(r"(?:^|[^A-Za-z0-9._~-])(/[A-Za-z0-9_.-]+)+/")
        for case in fixtures.CASES:
            for _, text in verify._iter_strings({"receipt": case["receipt"],
                                                 "context": fixtures.context(**case["context"])}):
                for match in absolute.finditer(text):
                    with self.subTest(case=case["name"], text=text):
                        self.assertTrue(text.startswith(fixtures.PATH_ROOT, match.start()))


class InstantTests(unittest.TestCase):
    def test_legal_instants_parse_with_offsets_and_fractions(self):
        expected = verify.parse_instant("2027-06-01T03:00:00Z")
        for text in ("2027-06-01T03:00:00Z", "2027-06-01T11:00:00+08:00",
                     "2027-06-01T02:00:00-01:00"):
            with self.subTest(text=text):
                self.assertEqual(verify.parse_instant(text), expected)
        self.assertEqual(verify.parse_instant("2027-06-01T03:00:00.123456789Z"),
                         expected.replace(microsecond=123456))

    def test_illegal_instants_fail_closed(self):
        for text in ("2027-06-01T03:00:00", "2027-06-01T24:00:00Z", "2027-02-30T03:00:00Z",
                     "2027-06-01T03:60:00Z", "2027-13-45T99:99:99Z", "2027-06-01 03:00:00Z",
                     "2027-06-01t03:00:00Z", "0001-01-01T00:00:00+00:01", "", None, 20270601):
            with self.subTest(text=text):
                self.assertIsNone(verify.parse_instant(text))

    def test_rfc3339_fail_open_bypasses_are_rejected(self):
        for text in ("2027-06-01T03:00:00-00:60", "2027-06-01T03:00:00+00:60",
                     "2027-06-01T03:00:00+01:99", "2027-06-01T03:00:00+24:00",
                     "2027-06-01T03:00:00Z\n", "٢٠٢٧-٠٦-٠١T03:00:00Z",
                     "2027-06-01T03:00:00Z\r\n", "2027-06-01T03:00:00+23:60"):
            with self.subTest(text=text):
                self.assertIsNone(verify.parse_instant(text))

    def test_verify_rejects_fail_open_instants_end_to_end(self):
        engine = verify.SchemaEngine.vendored()
        for receipt in (
                fixtures.edit(fixtures.D_ADMITTED, (("expires_at",), "2027-06-01T03:00:00-00:60")),
                fixtures.edit(fixtures.D_ADMITTED, (("issued_at",), "2027-06-01T03:00:00+00:60"),
                              (("expires_at",), "2027-06-01T13:00:00+08:00")),
                fixtures.edit(fixtures.D_ADMITTED, (("issued_at",), "2027-06-01T03:00:00+01:99"),
                              (("expires_at",), "2027-06-01T13:00:00+08:00")),
                fixtures.edit(fixtures.D_ADMITTED, (("issued_at",), "2027-06-01T03:00:00+24:00"),
                              (("expires_at",), "2027-06-01T13:00:00+08:00")),
                fixtures.edit(fixtures.D_ADMITTED, (("issued_at",), "2027-06-01T03:00:00Z\n")),
                fixtures.edit(fixtures.D_ADMITTED, (("issued_at",), "٢٠٢٧-٠٦-٠١T03:00:00Z"))):
            with self.subTest(issued_at=receipt["issued_at"], expires_at=receipt["expires_at"]):
                self.assertEqual(verify.verify(receipt, fixtures.context(), engine)[0], "schema")
        for now in ("2027-06-01T03:20:00Z\n", "٢٠٢٧-٠٦-٠١T03:20:00Z", "2027-06-01T03:20:00+00:60"):
            with self.subTest(now=now):
                code, _ = verify.verify(fixtures.D_ADMITTED, fixtures.context(now=now), engine)
                self.assertEqual(code, "schema")


class OrderAndContextTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.engine = verify.SchemaEngine.vendored()

    def test_action_broken_decision_anchor_precedes_broker_spoof(self):
        receipt = fixtures.edit(fixtures.A_VERIFY,
                                (("action", "decision_receipt_id"), "sw-rcpt-decision-other-task-0001"),
                                (("provenance", "broker_digest"), fixtures.OTHER_DIGEST))
        code, reason = verify.verify(receipt, fixtures.context(**fixtures.after(fixtures.L_ACTIVE)), self.engine)
        self.assertEqual(code, "broken_chain")
        self.assertEqual(reason, "action.decision_receipt_id")

    def test_action_broken_lease_anchor_precedes_broker_spoof(self):
        receipt = fixtures.edit(fixtures.A_VERIFY,
                                (("action", "lease_receipt_id"), "sw-rcpt-lease-other-task-0001"),
                                (("provenance", "broker_digest"), fixtures.OTHER_DIGEST))
        code, reason = verify.verify(receipt, fixtures.context(**fixtures.after(fixtures.L_ACTIVE)), self.engine)
        self.assertEqual(code, "broken_chain")
        self.assertEqual(reason, "action.lease_receipt_id")

    def test_action_broker_spoof_still_wins_over_stale_fencing_token(self):
        receipt = fixtures.edit(fixtures.A_VERIFY,
                                (("provenance", "broker_digest"), fixtures.OTHER_DIGEST),
                                (("action", "fencing_token"), 5))
        code, _ = verify.verify(receipt, fixtures.context(**fixtures.after(fixtures.L_ACTIVE)), self.engine)
        self.assertEqual(code, "broker_spoof")

    def test_valid_action_chain_with_wrong_broker_digest_is_broker_spoof(self):
        receipt = fixtures.edit(fixtures.A_VERIFY, (("provenance", "broker_digest"), fixtures.OTHER_DIGEST))
        code, _ = verify.verify(receipt, fixtures.context(**fixtures.after(fixtures.L_ACTIVE)), self.engine)
        self.assertEqual(code, "broker_spoof")

    def test_missing_active_leases_fails_closed(self):
        context = fixtures.context(**fixtures.after(fixtures.D_ADMITTED))
        del context["active_leases"]
        self.assertEqual(verify.verify(fixtures.L_ACTIVE, context, self.engine)[0], "schema")

    def test_non_integer_lease_receipt_anchor_is_schema(self):
        for anchor in (True, False, 5.0, "5", None):
            with self.subTest(anchor=anchor):
                context = fixtures.context(**fixtures.after(fixtures.L_ACTIVE),
                                           lease_receipts={fixtures.L_ACTIVE["receipt_id"]: anchor})
                self.assertEqual(verify.verify(fixtures.A_VERIFY, context, self.engine)[0], "schema")

    def test_non_integer_resource_anchor_is_schema(self):
        for value in (True, 5.0, "5", None):
            with self.subTest(value=value):
                context = fixtures.context(**fixtures.after(fixtures.D_ADMITTED),
                                           resource_anchors={"sw-device-synthetic-01":
                                                             {"fencing_token": value, "generation": 2}})
                self.assertEqual(verify.verify(fixtures.L_ACTIVE, context, self.engine)[0], "schema")

    def test_pattern_engine_rejects_trailing_newline(self):
        schema = {"$id": "urn:synthetic:pattern", "type": "string", "pattern": "^[a-z]+$"}
        engine = verify.SchemaEngine({schema["$id"]: schema})
        self.assertEqual(engine.errors("abc", schema["$id"]), [])
        self.assertTrue(engine.errors("abc\n", schema["$id"]))


class VendoredSchemaTests(unittest.TestCase):
    def test_vendored_schemas_match_pins(self):
        for local, digest in verify.VENDORED.values():
            with self.subTest(schema=local):
                self.assertEqual(hashlib.sha256((verify.HERE / "schemas" / local).read_bytes()).hexdigest(),
                                 digest)

    def test_tampered_pin_is_rejected(self):
        key = verify.COMMON_SCHEMA
        with patch.dict(verify.VENDORED, {key: (verify.VENDORED[key][0], "0" * 64)}):
            with self.assertRaises(ValueError):
                verify.SchemaEngine.vendored()


class UpstreamCheckTests(unittest.TestCase):
    """Synthetic checkout layout built from the vendored schemas and consumer fixtures."""

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.root = Path(self._tmp.name)
        self.files = {}
        for relative, (local, _) in verify.VENDORED.items():
            self._write(relative, (verify.HERE / "schemas" / local).read_bytes())
        self._write(verify.COMMON_DOC, b"# synthetic correlation E\n")
        self.pins = {}
        for contract, receipt, expect, context in (
                (verify.DECISION, fixtures.D_ADMITTED, "accept", {}),
                (verify.LEASE, fixtures.L_ACTIVE, "accept", fixtures.after(fixtures.D_ADMITTED)),
                (verify.ACTION, fixtures.A_VERIFY, "accept", fixtures.after(fixtures.L_ACTIVE))):
            base = f"docs/contracts/{contract}"
            self._write(f"{base}/fixtures/case.json", json.dumps(receipt).encode("utf-8"))
            self._write(f"{base}/fixtures/index.json", json.dumps({
                "schema": "agentos.contract.fixtures/v1", "contract": contract,
                "context": fixtures.context(), "cases": [{"file": "case.json", "expect": expect,
                                                          "context": context}]}).encode("utf-8"))
            files = [{"path": path, "sha256": "sha256:" + hashlib.sha256(data).hexdigest()}
                     for path, data in self.files.items() if path.startswith((verify.COMMON_SCHEMA, verify.COMMON_DOC, base))]
            manifest = {"schema": verify.MANIFEST_SCHEMA, "contract": contract, "algorithm": "sha256",
                        "files": files}
            self._write(f"{base}/manifest.json", json.dumps(manifest).encode("utf-8"))
            self.pins[contract] = hashlib.sha256(self._tmp_path(f"{base}/manifest.json").read_bytes()).hexdigest()
        self.head = self._commit()

    def _tmp_path(self, relative):
        return self.root / relative

    def _write(self, relative, data):
        path = self._tmp_path(relative)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        self.files[relative] = data

    def _commit(self):
        git = ["git", "-C", str(self.root), "-c", "user.name=synthetic", "-c",
               "user.email=synthetic@example.invalid", "-c", "commit.gpgsign=false"]
        subprocess.run(git + ["init", "-q"], check=True, capture_output=True)
        subprocess.run(git + ["add", "-A"], check=True, capture_output=True)
        subprocess.run(git + ["commit", "-q", "-m", "synthetic"], check=True, capture_output=True)
        return verify.read_head(self.root)

    def test_clean_checkout_passes_and_replays(self):
        report = verify.check_upstream(self.root, head=self.head, pins=self.pins, engine=verify.SchemaEngine.vendored())
        self.assertEqual(report["upstream_head"], self.head)
        self.assertEqual(report["problems"], [])
        self.assertEqual({name: item["cases"] for name, item in report["replay"].items()},
                         {verify.DECISION: 1, verify.LEASE: 1, verify.ACTION: 1})

    def test_head_mismatch_and_tampered_file_are_reported(self):
        self._write("docs/contracts/decision-receipt/v1/fixtures/case.json", b"{}\n")
        report = verify.check_upstream(self.root, head="0" * 40, pins=self.pins)
        self.assertIn(f"HEAD {self.head} != expected {'0' * 40}", report["problems"])
        self.assertTrue(any("fixtures/case.json sha256" in problem for problem in report["problems"]))

    def test_manifest_pin_and_unlisted_file_are_reported(self):
        base = "docs/contracts/resource-lease/v1"
        self._write(f"{base}/extra.json", b"{}")
        report = verify.check_upstream(self.root, head=self.head, pins=self.pins)
        self.assertIn(f"{verify.LEASE}: file not listed in manifest: {base}/extra.json", report["problems"])
        problems, _ = verify.check_contract(self.root, verify.LEASE, {verify.LEASE: "0" * 64})
        self.assertIn(f"{verify.LEASE}: manifest.json sha256 {self.pins[verify.LEASE]} != pin {'0' * 64}",
                      problems)

    def test_missing_manifest_is_reported(self):
        self._tmp_path("docs/contracts/action-receipt/v1/manifest.json").unlink()
        problems, listed = verify.check_contract(self.root, verify.ACTION, self.pins)
        self.assertEqual(problems, [f"{verify.ACTION}: manifest.json missing"])
        self.assertEqual(listed, {})

    def test_common_digests_missing_from_every_manifest_is_reported(self):
        pins = {}
        for contract in verify.CONTRACTS:
            base = f"docs/contracts/{contract}"
            manifest = json.loads(self._tmp_path(f"{base}/manifest.json").read_text(encoding="utf-8"))
            manifest["files"] = [entry for entry in manifest["files"]
                                 if entry["path"] not in (verify.COMMON_SCHEMA, verify.COMMON_DOC)]
            self._write(f"{base}/manifest.json", json.dumps(manifest).encode("utf-8"))
            pins[contract] = hashlib.sha256(self._tmp_path(f"{base}/manifest.json").read_bytes()).hexdigest()
        report = verify.check_upstream(self.root, head=self.head, pins=pins)
        self.assertIn("common correlation files missing from one or more manifests", report["problems"])


if __name__ == "__main__":
    unittest.main()
