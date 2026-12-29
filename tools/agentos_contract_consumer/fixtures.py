"""Self-contained synthetic consumer fixtures for the spatial-workbench D / L / A matrix.

Every value is synthetic: identifiers carry a `sw-` / `synthetic` marker, the only
absolute paths use the placeholder prefix `/tmp/sw-synthetic/`, and no real account,
key, host or user path appears anywhere. Producers here seal receipts with the
correlation E canonical digest; the consumer verifier in verify.py recomputes it.

Scenario (one headset task, `now` = 2027-06-01T03:20:00Z):
  D  decision   takeover approval (broker, admitted) -> wait (policy) -> rejected
  L  lease      exclusive headset lease, then released / revoked lifecycle receipts
  A  action     broker offline verify run and estop denial, observed hook, client report
"""

import copy
import hashlib
import json

SCHEMA_VERSION = "agentos.correlation/v1"
DECISION = "decision-receipt/v1"
LEASE = "resource-lease/v1"
ACTION = "action-receipt/v1"

PROJECT_ID = "sw-synthetic-project"
RUN_ID = "sw-synthetic-run-0001"
TASK_ID = "sw-synthetic-task-0001"
DISPATCH_ID = "sw-synthetic-dispatch-0001"
NOW = "2027-06-01T03:20:00Z"
BROKER_ID = "sw-broker-synthetic"
BROKER_DIGEST = "sha256:" + "11" * 32
OTHER_DIGEST = "sha256:" + "22" * 32
PLACEHOLDER = "synthetic-placeholder-value"
PATH_ROOT = "/tmp/sw-synthetic/"
PATH_PLACEHOLDER = PATH_ROOT + "headset.log"

DROP = object()


def seal(receipt):
    body = {key: value for key, value in receipt.items() if key != "digest"}
    text = json.dumps(body, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    receipt["digest"] = "sha256:" + hashlib.sha256(text.encode("utf-8")).hexdigest()
    return receipt


def edit(receipt, *changes, reseal=True):
    """Return a deep copy with `(path, value)` changes applied; DROP removes a field."""
    receipt = copy.deepcopy(receipt)
    receipt.pop("digest", None)
    for path, value in changes:
        node = receipt
        for key in path[:-1]:
            node = node[key]
        if value is DROP:
            del node[path[-1]]
        else:
            node[path[-1]] = value
    return seal(receipt) if reseal else receipt


def envelope(contract, receipt_id, sequence, parent, issued_at, expires_at, provenance, key, body):
    correlation = {
        "project_id": PROJECT_ID, "run_id": RUN_ID, "task_id": TASK_ID, "dispatch_id": DISPATCH_ID,
        "sequence": sequence,
        "parent_receipt_id": parent["receipt_id"] if parent else None,
        "parent_digest": parent["digest"] if parent else None,
    }
    return seal({
        "schema_version": SCHEMA_VERSION, "contract": contract, "receipt_id": receipt_id,
        "correlation": correlation, "issued_at": issued_at, "expires_at": expires_at,
        "status": "active", "revoked_at": None, "provenance": provenance, key: body,
    })


def broker():
    return {"tier": "broker", "issuer": "sw-issuer-synthetic", "policy_ref": None,
            "broker_id": BROKER_ID, "broker_digest": BROKER_DIGEST}


def policy():
    return {"tier": "policy", "issuer": "sw-issuer-synthetic", "policy_ref": "sw-policy-synthetic-estop-0001",
            "broker_id": None, "broker_digest": None}


def observed():
    return {"tier": "observed", "issuer": "sw-hook-synthetic-0001", "policy_ref": None,
            "broker_id": None, "broker_digest": None}


def reported():
    return {"tier": "reported", "issuer": "sw-client-synthetic-0001", "policy_ref": None,
            "broker_id": None, "broker_digest": None}


def decision_body(execution_allowed=True, admission="admitted", shortfall=0, refusals=()):
    recommended = execution_allowed
    return {
        "recommendation": {"status": "recommended" if recommended else "conditional",
                           "basis": "screened" if recommended else "conditional"},
        "admission": {"status": admission, "shortfall": shortfall},
        "execution_allowed": execution_allowed,
        "execution_blockers": [],
        "binding": {"client": "agy", "model": "gemini-4-neon", "effort": "high", "pool": "agy",
                    "vendor": "google", "no_extra_charge": True, "wallet": False}
        if execution_allowed else None,
        "refusal_reasons": list(refusals),
    }


def lease_body(state="active", acquired_at="2027-06-01T03:05:00Z", idempotency_key="sw-idem-headset-acquire-0001",
               reason=None):
    return {
        "lease_id": "sw-lease-headset-synthetic-0001",
        "scope": {"resource_type": "local_device", "resource_id": "sw-device-synthetic-01",
                  "exclusive": True, "holder": "sw-holder-synthetic-01"},
        "fencing_token": 6, "generation": 3, "ttl_seconds": 1800, "acquired_at": acquired_at,
        "idempotency_key": idempotency_key, "state": state,
        "released_at": acquired_at if state == "released" else None,
        "decision_receipt_id": "sw-rcpt-decision-takeover-0001",
        "grants_sdk_permission": False, "reason": reason,
    }


def action_body(action_id, action_kind, outcome, resolved_at, strong_audit=False,
                enforcement_confirmed=False, lease_receipt_id="sw-rcpt-lease-headset-0001",
                fencing_token=6, path_patterns=("artifacts/estop-verify/*.json",), reason=None):
    return {
        "action_id": action_id, "action_kind": action_kind, "evidence_tier": "broker",
        "decision_receipt_id": "sw-rcpt-decision-takeover-0001",
        "lease_receipt_id": lease_receipt_id, "fencing_token": fencing_token,
        "outcome": outcome, "resolved_at": resolved_at, "strong_audit": strong_audit,
        "enforcement_confirmed": enforcement_confirmed,
        "artifact_digests": ["sha256:" + "ab" * 32] if outcome == "succeeded" else [],
        "path_patterns": list(path_patterns), "reason": reason,
    }


# ---- D: decision receipts --------------------------------------------------------

D_ADMITTED = envelope(DECISION, "sw-rcpt-decision-takeover-0001", 1, None,
                      "2027-06-01T11:00:00+08:00", "2027-06-01T13:00:00+08:00", broker(),
                      "decision", decision_body())
D_WAIT = edit(envelope(DECISION, "sw-rcpt-decision-wait-0001", 2, D_ADMITTED,
                       "2027-06-01T03:05:00Z", "2027-06-01T05:05:00Z", policy(), "decision",
                       decision_body(False, "wait", 1, ({"code": "wait", "detail": None},))),
              (("decision", "recommendation", "status"), "hold"),
              (("decision", "recommendation", "basis"), "none"))
D_REJECTED = envelope(DECISION, "sw-rcpt-decision-rejected-0001", 2, D_ADMITTED,
                      "2027-06-01T03:06:00Z", "2027-06-01T05:06:00Z", broker(), "decision",
                      decision_body(False, "rejected", 0,
                                    ({"code": "author_or_vendor", "detail": None},)))

# ---- L: resource leases ----------------------------------------------------------

L_ACTIVE = envelope(LEASE, "sw-rcpt-lease-headset-0001", 2, D_ADMITTED,
                    "2027-06-01T03:05:00Z", "2027-06-01T03:35:00Z", broker(), "lease", lease_body())
L_RELEASED = envelope(LEASE, "sw-rcpt-lease-headset-release-0001", 3, L_ACTIVE,
                      "2027-06-01T03:15:00Z", "2027-06-01T03:45:00Z", broker(), "lease",
                      lease_body("released", "2027-06-01T03:15:00Z", "sw-idem-headset-release-0001"))
L_REVOKED = envelope(LEASE, "sw-rcpt-lease-headset-revoked-0001", 3, L_ACTIVE,
                     "2027-06-01T03:16:00Z", "2027-06-01T03:46:00Z", broker(), "lease",
                     lease_body("revoked", "2027-06-01T03:16:00Z", "sw-idem-headset-revoke-0001"))
L_REVOKED = edit(L_REVOKED, (("status",), "revoked"), (("revoked_at",), "2027-06-01T03:16:00Z"))

# ---- A: action receipts ----------------------------------------------------------

A_VERIFY = envelope(ACTION, "sw-rcpt-action-verify-0001", 3, L_ACTIVE,
                    "2027-06-01T03:10:00Z", "2027-06-01T04:10:00Z", broker(), "action",
                    action_body("sw-action-verify-0001", "offline_verify_run", "succeeded",
                                "2027-06-01T03:10:00Z", strong_audit=True))
A_ESTOP_DENIED = envelope(ACTION, "sw-rcpt-action-estop-0001", 3, L_ACTIVE,
                          "2027-06-01T03:12:00Z", "2027-06-01T04:12:00Z", broker(), "action",
                          action_body("sw-action-estop-0001", "offline_verify_run", "denied",
                                      "2027-06-01T03:12:00Z", strong_audit=True,
                                      enforcement_confirmed=True, path_patterns=(),
                                      reason="operator estop " + PLACEHOLDER))
A_HOOK = edit(envelope(ACTION, "sw-rcpt-action-hook-0001", 2, D_ADMITTED,
                       "2027-06-01T03:08:00Z", "2027-06-01T04:08:00Z", observed(), "action",
                       action_body("sw-action-hook-0001", "interactive_hook", "pending", None,
                                   lease_receipt_id=None, fencing_token=None,
                                   path_patterns=("artifacts/hook/*.json",))),
              (("action", "evidence_tier"), "observed"))
A_DENY_REQUESTED = edit(envelope(ACTION, "sw-rcpt-action-deny-request-0001", 2, D_ADMITTED,
                                 "2027-06-01T03:09:00Z", "2027-06-01T04:09:00Z", reported(), "action",
                                 action_body("sw-action-deny-request-0001", "client_report",
                                             "deny_requested", "2027-06-01T03:09:00Z",
                                             lease_receipt_id=None, fencing_token=None,
                                             path_patterns=("artifacts/report/*.json",))),
                        (("action", "evidence_tier"), "reported"))

POSITIVES = (D_ADMITTED, D_WAIT, D_REJECTED, L_ACTIVE, L_RELEASED, L_REVOKED,
             A_VERIFY, A_ESTOP_DENIED, A_HOOK, A_DENY_REQUESTED)

# ---- Receiver context ------------------------------------------------------------


def after(parent):
    """Chain anchors for the receipt that follows `parent` in this task."""
    return {"last_sequence": parent["correlation"]["sequence"], "last_receipt_id": parent["receipt_id"]}


CONTEXT = {
    "project_id": PROJECT_ID, "run_id": RUN_ID, "task_id": TASK_ID, "now": NOW, "last_sequence": 0,
    "seen_receipt_ids": ["sw-rcpt-seen-synthetic-0001"],
    "seen_action_ids": ["sw-action-seen-synthetic-0001"],
    "parents": {receipt["receipt_id"]: receipt["digest"] for receipt in POSITIVES},
    "trusted_brokers": {BROKER_ID: BROKER_DIGEST},
    "resource_anchors": {
        "sw-device-synthetic-01": {"fencing_token": 5, "generation": 2},
        "sw-slot-build-synthetic-02": {"fencing_token": 1, "generation": 1},
    },
    "lease_anchors": {},
    "idempotency": {},
    "active_leases": [{
        "resource_id": "sw-slot-build-synthetic-02", "lease_id": "sw-lease-build-other-synthetic-0001",
        "acquired_at": "2027-06-01T03:10:00Z", "expires_at": "2027-06-01T03:40:00Z", "state": "active",
    }],
    "decision_receipts": {D_ADMITTED["receipt_id"]: D_ADMITTED["digest"]},
    "lease_receipts": {L_ACTIVE["receipt_id"]: 5},
}


def context(**overrides):
    merged = copy.deepcopy(CONTEXT)
    merged.update(overrides)
    return merged


def seen(receipt, key="seen_receipt_ids"):
    return {key: CONTEXT[key] + [receipt["receipt_id"] if key == "seen_receipt_ids" else receipt["action"]["action_id"]]}


def case(contract, name, expect, receipt, **context_overrides):
    return {"contract": contract, "name": name, "expect": expect, "receipt": receipt,
            "context": context_overrides}


CASES = []

# ---- Positives: accept -----------------------------------------------------------

CASES += [
    case(DECISION, "d_admitted_takeover", "accept", D_ADMITTED),
    case(DECISION, "d_chained_wait_policy", "accept", D_WAIT, **after(D_ADMITTED)),
    case(DECISION, "d_rejected", "accept", D_REJECTED, **after(D_ADMITTED)),
    case(LEASE, "l_headset_lease_active", "accept", L_ACTIVE, **after(D_ADMITTED)),
    case(LEASE, "l_headset_lease_released", "accept", L_RELEASED, **after(L_ACTIVE)),
    case(LEASE, "l_headset_lease_revoked_lifecycle", "accept", L_REVOKED, **after(L_ACTIVE),
         accept_revocation=True),
    case(ACTION, "a_broker_offline_verify_succeeded", "accept", A_VERIFY, **after(L_ACTIVE)),
    case(ACTION, "a_broker_estop_denied_enforced", "accept", A_ESTOP_DENIED, **after(L_ACTIVE)),
    case(ACTION, "a_observed_hook_pending", "accept", A_HOOK, **after(D_ADMITTED)),
    case(ACTION, "a_reported_deny_requested", "accept", A_DENY_REQUESTED, **after(D_ADMITTED)),
]

# ---- D negatives: reject ---------------------------------------------------------

CASES += [
    case(DECISION, "d_cross_task", "cross_task",
         edit(D_ADMITTED, (("correlation", "task_id"), "sw-synthetic-task-0002"))),
    case(DECISION, "d_cross_project", "cross_task",
         edit(D_ADMITTED, (("correlation", "project_id"), "sw-synthetic-project-other"))),
    case(DECISION, "d_expired", "expired",
         edit(D_ADMITTED, (("expires_at",), NOW))),
    case(DECISION, "d_revoked", "revoked",
         edit(D_ADMITTED, (("status",), "revoked"), (("revoked_at",), "2027-06-01T03:10:00Z"))),
    case(DECISION, "d_sdk_permission_claim_is_undeclared", "unknown_field",
         edit(D_ADMITTED, (("decision", "grants_sdk_permission"), True))),
    case(DECISION, "d_privacy_path", "privacy_leak",
         edit(D_REJECTED, (("decision", "refusal_reasons", 0, "detail"), PATH_PLACEHOLDER)),
         **after(D_ADMITTED)),
    case(DECISION, "d_privacy_credential_keyword", "privacy_leak",
         edit(D_REJECTED, (("decision", "refusal_reasons", 0, "detail"), "bearer " + PLACEHOLDER)),
         **after(D_ADMITTED)),
    case(DECISION, "d_privacy_credential_prefix", "privacy_leak",
         edit(D_REJECTED, (("decision", "refusal_reasons", 0, "detail"), "sk-" + PLACEHOLDER)),
         **after(D_ADMITTED)),
    case(DECISION, "d_missing_required", "schema",
         edit(D_ADMITTED, (("decision", "admission"), DROP))),
    case(DECISION, "d_illegal_enum", "schema",
         edit(D_ADMITTED, (("decision", "recommendation", "status"), "approved"))),
    case(DECISION, "d_illegal_timestamp_no_zone", "schema",
         edit(D_ADMITTED, (("issued_at",), "2027-06-01T03:00:00"))),
    case(DECISION, "d_execution_not_permitted", "execution_not_permitted",
         edit(D_ADMITTED, (("decision", "recommendation", "status"), "hold"),
              (("decision", "recommendation", "basis"), "none"))),
    case(DECISION, "d_future_issued", "out_of_order",
         edit(D_ADMITTED, (("issued_at",), "2027-06-01T03:30:00Z"),
              (("expires_at",), "2027-06-01T04:30:00Z"))),
    case(DECISION, "d_sequence_regression", "out_of_order", D_WAIT),
    case(DECISION, "d_replay", "replay", D_ADMITTED, **seen(D_ADMITTED)),
    case(DECISION, "d_broken_chain_parent_digest", "broken_chain",
         edit(D_WAIT, (("correlation", "parent_digest"), OTHER_DIGEST)), **after(D_ADMITTED)),
    case(DECISION, "d_broken_chain_fork", "broken_chain",
         edit(D_WAIT, (("correlation", "sequence"), 3),
              (("correlation", "parent_receipt_id"), D_WAIT["receipt_id"]),
              (("correlation", "parent_digest"), D_WAIT["digest"])), **after(D_REJECTED)),
    case(DECISION, "d_broker_spoof_untrusted", "broker_spoof",
         edit(D_ADMITTED, (("provenance", "broker_digest"), OTHER_DIGEST))),
    case(DECISION, "d_unknown_version", "unknown_version",
         edit(D_ADMITTED, (("schema_version",), "agentos.correlation/v2"))),
    case(DECISION, "d_digest_mismatch", "digest_mismatch",
         edit(D_ADMITTED, (("digest",), OTHER_DIGEST), reseal=False)),
]

# ---- L negatives: reject ---------------------------------------------------------

CASES += [
    case(LEASE, "l_stale_fencing_token", "stale_generation",
         edit(L_ACTIVE, (("lease", "fencing_token"), 5)), **after(D_ADMITTED)),
    case(LEASE, "l_generation_regression", "stale_generation",
         edit(L_ACTIVE, (("lease", "generation"), 2)), **after(D_ADMITTED)),
    case(LEASE, "l_stale_lease_holder", "stale_generation", L_ACTIVE,
         lease_anchors={"sw-lease-headset-synthetic-0001": 6}, **after(D_ADMITTED)),
    case(LEASE, "l_expired", "expired", edit(L_ACTIVE, (("expires_at",), NOW)), **after(D_ADMITTED)),
    case(LEASE, "l_released_not_active", "lease_not_active", L_RELEASED,
         require_active=True, **after(L_ACTIVE)),
    case(LEASE, "l_revoked_consumed", "revoked", L_REVOKED, **after(L_ACTIVE)),
    case(LEASE, "l_cross_task", "cross_task",
         edit(L_ACTIVE, (("correlation", "task_id"), "sw-synthetic-task-0002")), **after(D_ADMITTED)),
    case(LEASE, "l_unknown_resource_type", "schema",
         edit(L_ACTIVE, (("lease", "scope", "resource_type"), "cloud_simulator")), **after(D_ADMITTED)),
    case(LEASE, "l_double_occupancy", "double_occupancy",
         edit(L_ACTIVE, (("lease", "scope", "resource_id"), "sw-slot-build-synthetic-02"),
              (("lease", "lease_id"), "sw-lease-build-synthetic-0001")), **after(D_ADMITTED)),
    case(LEASE, "l_privacy_path", "privacy_leak", edit(L_ACTIVE, (("lease", "reason"), PATH_PLACEHOLDER)),
         **after(D_ADMITTED)),
    case(LEASE, "l_privacy_credential_keyword", "privacy_leak",
         edit(L_ACTIVE, (("lease", "reason"), "api-key " + PLACEHOLDER)), **after(D_ADMITTED)),
    case(LEASE, "l_sdk_permission_claim", "sdk_permission_claim",
         edit(L_ACTIVE, (("lease", "grants_sdk_permission"), True)), **after(D_ADMITTED)),
    case(LEASE, "l_sdk_permission_not_boolean", "schema",
         edit(L_ACTIVE, (("lease", "grants_sdk_permission"), 0)), **after(D_ADMITTED)),
    case(LEASE, "l_ttl_mismatch", "ttl_mismatch", edit(L_ACTIVE, (("lease", "ttl_seconds"), 3600)),
         **after(D_ADMITTED)),
    case(LEASE, "l_ttl_out_of_bounds", "schema", edit(L_ACTIVE, (("lease", "ttl_seconds"), 90000)),
         **after(D_ADMITTED)),
    case(LEASE, "l_idempotency_conflict", "idempotency_conflict", L_ACTIVE,
         idempotency={"sw-idem-headset-acquire-0001": OTHER_DIGEST}, **after(D_ADMITTED)),
    case(LEASE, "l_missing_required", "schema",
         edit(L_ACTIVE, (("lease", "scope", "holder"), DROP)), **after(D_ADMITTED)),
    case(LEASE, "l_policy_missing_ref", "schema",
         edit(L_ACTIVE, (("provenance",), {"tier": "policy", "issuer": "sw-issuer-synthetic",
                                           "policy_ref": None, "broker_id": None, "broker_digest": None})),
         **after(D_ADMITTED)),
    case(LEASE, "l_illegal_calendar_timestamp", "schema",
         edit(L_ACTIVE, (("lease", "acquired_at"), "2027-02-30T03:05:00Z"),
              (("issued_at",), "2027-02-30T03:05:00Z"), (("expires_at",), "2027-02-28T03:35:00Z")),
         **after(D_ADMITTED)),
    case(LEASE, "l_digest_mismatch", "digest_mismatch",
         edit(L_ACTIVE, (("digest",), OTHER_DIGEST), reseal=False), **after(D_ADMITTED)),
    case(LEASE, "l_unknown_version", "unknown_version",
         edit(L_ACTIVE, (("contract",), "resource-lease/v2")), **after(D_ADMITTED)),
    case(LEASE, "l_broker_spoof_untrusted", "broker_spoof",
         edit(L_ACTIVE, (("provenance", "broker_digest"), OTHER_DIGEST)), **after(D_ADMITTED)),
    case(LEASE, "l_out_of_order_future_issued", "out_of_order",
         edit(L_ACTIVE, (("issued_at",), "2027-06-01T03:30:00Z"),
              (("expires_at",), "2027-06-01T04:30:00Z")), **after(D_ADMITTED)),
    case(LEASE, "l_broken_chain_parent_digest", "broken_chain",
         edit(L_ACTIVE, (("correlation", "parent_digest"), OTHER_DIGEST)), **after(D_ADMITTED)),
    case(LEASE, "l_unknown_field", "unknown_field",
         edit(L_ACTIVE, (("lease", "undeclared_field"), "synthetic")), **after(D_ADMITTED)),
    case(LEASE, "l_replay", "replay", L_ACTIVE, **seen(L_ACTIVE), **after(D_ADMITTED)),
]

# ---- A negatives: reject ---------------------------------------------------------

CASES += [
    case(ACTION, "a_weak_escalation_strong_audit", "weak_evidence_escalation",
         edit(A_HOOK, (("action", "strong_audit"), True)), **after(D_ADMITTED)),
    case(ACTION, "a_weak_escalation_enforcement", "weak_evidence_escalation",
         edit(A_HOOK, (("action", "enforcement_confirmed"), True)), **after(D_ADMITTED)),
    case(ACTION, "a_weak_escalation_strong_control", "weak_evidence_escalation",
         edit(A_DENY_REQUESTED, (("action", "action_kind"), "offline_verify_run"),
              (("action", "outcome"), "succeeded")), **after(D_ADMITTED)),
    case(ACTION, "a_deny_requested_spoof_enforced", "deny_requested_spoof",
         edit(A_DENY_REQUESTED, (("action", "enforcement_confirmed"), True)), **after(D_ADMITTED)),
    case(ACTION, "a_deny_requested_spoof_strong_audit", "deny_requested_spoof",
         edit(A_DENY_REQUESTED, (("action", "strong_audit"), True)), **after(D_ADMITTED)),
    case(ACTION, "a_cross_task", "cross_task",
         edit(A_VERIFY, (("correlation", "task_id"), "sw-synthetic-task-0002")), **after(L_ACTIVE)),
    case(ACTION, "a_decision_id_from_other_task", "broken_chain",
         edit(A_VERIFY, (("action", "decision_receipt_id"), "sw-rcpt-decision-other-task-0001")),
         **after(L_ACTIVE)),
    case(ACTION, "a_lease_id_from_other_task", "broken_chain",
         edit(A_VERIFY, (("action", "lease_receipt_id"), "sw-rcpt-lease-other-task-0001")),
         **after(L_ACTIVE)),
    case(ACTION, "a_privacy_path", "privacy_leak",
         edit(A_VERIFY, (("action", "path_patterns"), ["/tmp/sw-synthetic/out.json"])), **after(L_ACTIVE)),
    case(ACTION, "a_privacy_credential_keyword", "privacy_leak",
         edit(A_VERIFY, (("action", "reason"), "token " + PLACEHOLDER)), **after(L_ACTIVE)),
    case(ACTION, "a_parent_traversal_pattern", "schema",
         edit(A_VERIFY, (("action", "path_patterns"), ["artifacts/../out.json"])), **after(L_ACTIVE)),
    case(ACTION, "a_stale_fencing_token", "stale_fencing_token",
         edit(A_VERIFY, (("action", "fencing_token"), 5)), **after(L_ACTIVE)),
    case(ACTION, "a_revoked", "revoked",
         edit(A_VERIFY, (("status",), "revoked"), (("revoked_at",), "2027-06-01T03:11:00Z")),
         **after(L_ACTIVE)),
    case(ACTION, "a_evidence_tier_mismatch", "schema",
         edit(A_HOOK, (("action", "evidence_tier"), "broker")), **after(D_ADMITTED)),
    case(ACTION, "a_unclosed_pending_outcome", "schema",
         edit(A_HOOK, (("action", "resolved_at"), "2027-06-01T03:08:00Z")), **after(D_ADMITTED)),
    case(ACTION, "a_missing_required", "schema", edit(A_VERIFY, (("action", "outcome"), DROP)),
         **after(L_ACTIVE)),
    case(ACTION, "a_illegal_enum", "schema", edit(A_VERIFY, (("action", "action_kind"), "shell_exec")),
         **after(L_ACTIVE)),
    case(ACTION, "a_replay_action_id", "replay", A_VERIFY, **seen(A_VERIFY, "seen_action_ids"),
         **after(L_ACTIVE)),
    case(ACTION, "a_expired", "expired", edit(A_VERIFY, (("expires_at",), NOW)), **after(L_ACTIVE)),
    case(ACTION, "a_digest_mismatch", "digest_mismatch",
         edit(A_VERIFY, (("digest",), OTHER_DIGEST), reseal=False), **after(L_ACTIVE)),
    case(ACTION, "a_unknown_version", "unknown_version",
         edit(A_VERIFY, (("contract",), "action-receipt/v2")), **after(L_ACTIVE)),
    case(ACTION, "a_broker_spoof_untrusted", "broker_spoof",
         edit(A_VERIFY, (("provenance", "broker_digest"), OTHER_DIGEST)), **after(L_ACTIVE)),
    case(ACTION, "a_out_of_order_future_issued", "out_of_order",
         edit(A_VERIFY, (("issued_at",), "2027-06-01T03:30:00Z"),
              (("expires_at",), "2027-06-01T04:30:00Z")), **after(L_ACTIVE)),
    case(ACTION, "a_unknown_field", "unknown_field",
         edit(A_VERIFY, (("action", "undeclared_field"), "synthetic")), **after(L_ACTIVE)),
]
