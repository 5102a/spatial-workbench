"""Evaluate the contract matrix against the versioned external blocker allowlist."""

import argparse
from datetime import date, datetime, timedelta, timezone
import json
import os
from pathlib import Path
import re
import subprocess
import sys

# --- Frozen constants (hardcoded in protected script; cannot be bypassed by JSON) ---
EXPECTED_CHECK_IDS = frozenset({
    "contract.gradle.aetherSdk",
    "contract.acp.protocol",
    "contract.acp.selfDescription",
    "contract.acp.commands",
    "contract.a2a.jsonRpcMethods",
    "contract.a2a.jsonRpcVersion",
    "contract.a2a.directAcp",
    "contract.mcp.methods",
    "contract.mcp.protocolVersion",
    "contract.mcp.sessionHeader",
    "contract.mcp.jsonRpcVersion",
    "contract.agentHub.sdkDeclarations",
    "contract.agentHub.acpBridge",
    "contract.android.workflow",
    "contract.a2a.baselineVersion",
    "contract.tunnel.alpn",
    "contract.gateway.loopback",
})
FROZEN_VALUE_CHECK_IDS = frozenset({
    "contract.a2a.baselineVersion",
    "contract.tunnel.alpn",
    "contract.gateway.loopback",
})
# D9: Only the 3 M1 frozen constants may enter contractBlockers by default.
# Expanding this set requires a separate protected-script PR + Chief ruling.
ALLOWED_EXTERNAL_BLOCKER_IDS = FROZEN_VALUE_CHECK_IDS
PINNED_H1_ID = "preflight.mavenLocal.aetherClientSdk"
PINNED_H1_COORDINATE = "com.aetherdesk:aether-client-sdk:0.8.4"
MAX_HARD_TTL_DAYS = 14
MAX_CUMULATIVE_TTL_DAYS = 28
MAX_RENEWAL_COUNT = 2
DEFAULT_CHECKER_TIMEOUT_SEC = 60

VALID_NON_OK_STATUSES = frozenset({"missing", "drift", "unreadable"})
VALID_ALL_STATUSES = VALID_NON_OK_STATUSES | {"ok"}
VALID_H1_MODES = frozenset({"keep_fail", "blocked_by_upstream"})
VALID_BASE_STATES = frozenset({"present", "absent", "not_pr"})
PR_EVENT_NAMES = frozenset({"pull_request", "pull_request_target", "merge_group"})

ISO_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
SEMVER_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)$")
CHECK_ID_RE = re.compile(r"^contract\.[a-zA-Z0-9]+(?:\.[a-zA-Z0-9]+)+$")
RULING_REF_RE = re.compile(r"^chief:msg_[0-9a-f]{8,32}$")
PLACEHOLDER_RE = re.compile(
    r"(?:^|[^A-Za-z0-9])(?:TBD|TODO|FIXME|XXX|PLACEHOLDER)(?:$|[^A-Za-z0-9])",
    re.IGNORECASE,
)
SECRET_PATTERNS = (
    ("private_key", re.compile(r"-----BEGIN [A-Z ]*" + r"PRIVATE KEY-----")),
    ("github_pat", re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_" + r"[A-Za-z0-9]{20,}\b")),
    ("aws_access_key", re.compile(r"\bAKIA" + r"[0-9A-Z]{16}\b")),
    ("api_secret_key", re.compile(r"\bsk-(?:proj-)?" + r"[A-Za-z0-9]{20,}\b")),
)

EXIT_PASSED = 0
EXIT_REGRESSION = 1
EXIT_STALE_ALLOWLIST = 2
EXIT_EXPIRED = 3
EXIT_STATUS_MISMATCH = 4
EXIT_ALLOWLIST_INVALID = 5
EXIT_CHECKER_ERROR = 6
EXIT_EXTERNAL_BLOCKED = 10
EXIT_H1_BLOCKED = 11


class CheckerError(ValueError):
    """Raised when the underlying contract matrix checker output is invalid."""


class AllowlistError(ValueError):
    """Raised when the external blocker allowlist fails schema or tamper checks."""


def unique_fields(pairs):
    obj = dict(pairs)
    if len(obj) != len(pairs):
        raise ValueError("duplicate JSON key detected")
    return obj


def is_nonempty_file(path: Path) -> bool:
    try:
        return path.is_file() and path.stat().st_size > 0
    except OSError:
        return False


def parse_semver(value, field_name):
    if not isinstance(value, str):
        raise AllowlistError(f"{field_name} must be a semver string")
    match = SEMVER_RE.fullmatch(value)
    if not match:
        raise AllowlistError(f"{field_name} must match X.Y.Z, got {value!r}")
    return tuple(int(part) for part in match.groups())


def parse_strict_iso_date(value, field_name):
    if not isinstance(value, str) or not ISO_DATE_RE.fullmatch(value):
        raise AllowlistError(f"{field_name} must be YYYY-MM-DD, got {value!r}")
    try:
        return date.fromisoformat(value)
    except ValueError as err:
        raise AllowlistError(f"{field_name} invalid calendar date: {err}") from None


def require_clean_text(value, field_name):
    if not isinstance(value, str) or not value.strip():
        raise AllowlistError(f"{field_name} must be a non-empty string")
    if PLACEHOLDER_RE.search(value):
        raise AllowlistError(
            f"{field_name} contains disallowed placeholder token: {value!r}"
        )
    return value.strip()


def require_ruling_ref(value, field_name):
    text = require_clean_text(value, field_name)
    if not RULING_REF_RE.fullmatch(text):
        raise AllowlistError(f"{field_name} must match chief:msg_<hex>, got {text!r}")
    return text


def scan_secrets(raw_text, source_label):
    for label, pattern in SECRET_PATTERNS:
        if pattern.search(raw_text):
            raise AllowlistError(f"{source_label}: potential secret detected ({label})")


def validate_checker_output(raw_stdout, raw_exit_code, raw_stderr=""):
    """Fail-closed validation anchoring the frozen 17-item EXPECTED_CHECK_IDS set."""
    if raw_exit_code not in (0, 1):
        raise CheckerError(f"unexpected checker exit code: {raw_exit_code}")
    if raw_stderr and raw_stderr.strip():
        raise CheckerError(
            f"checker emitted unexpected stderr: {raw_stderr.strip()[:200]}"
        )
    if not raw_stdout or not raw_stdout.strip():
        raise CheckerError("checker stdout is empty")
    try:
        payload = json.loads(raw_stdout, object_pairs_hook=unique_fields)
    except (ValueError, RecursionError) as err:
        raise CheckerError(f"invalid checker JSON: {err}") from None

    if not isinstance(payload, dict) or set(payload.keys()) != {"ok", "checks"}:
        raise CheckerError("checker JSON must contain exact keys {'ok', 'checks'}")
    if type(payload["ok"]) is not bool:
        raise CheckerError("checker JSON 'ok' must be bool")
    checks = payload["checks"]
    if not isinstance(checks, list) or len(checks) == 0:
        raise CheckerError("checker JSON 'checks' must be a non-empty list")

    by_id = {}
    for idx, item in enumerate(checks):
        if not isinstance(item, dict):
            raise CheckerError(f"checks[{idx}] must be an object")
        cid, status, detail = item.get("id"), item.get("status"), item.get("detail")
        if not isinstance(cid, str) or not cid:
            raise CheckerError(f"checks[{idx}] missing valid id")
        if cid in by_id:
            raise CheckerError(f"duplicate check id in matrix: {cid}")
        if status not in VALID_ALL_STATUSES:
            raise CheckerError(f"invalid status for {cid}: {status!r}")
        if not isinstance(detail, str):
            raise CheckerError(f"invalid detail for {cid}")
        by_id[cid] = item

    actual_ids = set(by_id.keys())
    if actual_ids != EXPECTED_CHECK_IDS:
        missing_ids = sorted(EXPECTED_CHECK_IDS - actual_ids)
        extra_ids = sorted(actual_ids - EXPECTED_CHECK_IDS)
        raise CheckerError(
            "contract matrix check ID set drifted from frozen 17-item set: "
            f"missing={missing_ids}, extra={extra_ids}"
        )

    computed_ok = all(item["status"] == "ok" for item in checks)
    if payload["ok"] != computed_ok:
        raise CheckerError(
            f"checker JSON inconsistent: ok={payload['ok']} vs computed={computed_ok}"
        )
    if (raw_exit_code == 0) != payload["ok"]:
        raise CheckerError(
            f"checker exit code {raw_exit_code} contradicts payload.ok={payload['ok']}"
        )
    return payload, by_id


def validate_blocker_dates_and_renewal(
    item, label, doc_updated_at, max_window, eval_date
):
    """Validate per-item lifecycle so renewing one item never locks untouched items."""
    first_recorded = parse_strict_iso_date(
        item["firstRecordedOn"], f"{label}.firstRecordedOn"
    )
    entry_updated = parse_strict_iso_date(
        item["entryUpdatedAt"], f"{label}.entryUpdatedAt"
    )
    eta = parse_strict_iso_date(
        item["upstreamCommittedEta"], f"{label}.upstreamCommittedEta"
    )
    expires_on = parse_strict_iso_date(item["expiresOn"], f"{label}.expiresOn")
    renewal_count = item["renewalCount"]

    if type(renewal_count) is not int or not (0 <= renewal_count <= MAX_RENEWAL_COUNT):
        raise AllowlistError(
            f"{label}.renewalCount must be int in 0..{MAX_RENEWAL_COUNT}"
        )
    if first_recorded > entry_updated:
        raise AllowlistError(
            f"{label}.firstRecordedOn {first_recorded} > entryUpdatedAt {entry_updated}"
        )
    if entry_updated > doc_updated_at:
        raise AllowlistError(
            f"{label}.entryUpdatedAt {entry_updated} > doc updatedAt {doc_updated_at}"
        )
    if entry_updated > eval_date:
        raise AllowlistError(
            f"{label}.entryUpdatedAt {entry_updated} is in the future ({eval_date})"
        )
    if expires_on < entry_updated:
        raise AllowlistError(
            f"{label}.expiresOn {expires_on} < entryUpdatedAt {entry_updated}"
        )
    if expires_on < eta:
        raise AllowlistError(
            f"{label}.expiresOn {expires_on} < upstreamCommittedEta {eta}"
        )
    if expires_on > entry_updated + timedelta(days=max_window):
        raise AllowlistError(
            f"{label}.expiresOn exceeds single-window maxWindowDays ({max_window}) "
            "from entryUpdatedAt"
        )
    if expires_on > first_recorded + timedelta(days=MAX_CUMULATIVE_TTL_DAYS):
        raise AllowlistError(
            f"{label}.expiresOn {expires_on} exceeds MAX_CUMULATIVE_TTL_DAYS "
            f"({MAX_CUMULATIVE_TTL_DAYS}) from firstRecordedOn {first_recorded}"
        )
    return first_recorded, entry_updated, eta, expires_on


def validate_h1_section(h1_cfg, doc_updated_at, max_window, eval_date):
    if h1_cfg is None:
        return None
    expected_keys = {
        "id",
        "coordinate",
        "mode",
        "blockerType",
        "upstreamOwner",
        "reason",
        "firstRecordedOn",
        "entryUpdatedAt",
        "upstreamCommittedEta",
        "expiresOn",
        "renewalCount",
        "trackingItem",
        "owner",
        "escalationTarget",
    }
    if not isinstance(h1_cfg, dict) or set(h1_cfg.keys()) != expected_keys:
        raise AllowlistError("h1PreflightBlocker keys mismatch")
    if h1_cfg["id"] != PINNED_H1_ID:
        raise AllowlistError(f"h1PreflightBlocker.id invalid: {h1_cfg['id']!r}")
    if h1_cfg["coordinate"] != PINNED_H1_COORDINATE:
        raise AllowlistError(
            f"h1PreflightBlocker.coordinate must be {PINNED_H1_COORDINATE!r}"
        )
    if h1_cfg["mode"] not in VALID_H1_MODES:
        raise AllowlistError(
            f"h1PreflightBlocker.mode must be in {sorted(VALID_H1_MODES)}"
        )
    if h1_cfg["blockerType"] != "external_upstream":
        raise AllowlistError(
            "h1PreflightBlocker.blockerType must be 'external_upstream'"
        )
    for field in ("upstreamOwner", "reason", "trackingItem", "owner", "escalationTarget"):
        require_clean_text(h1_cfg[field], f"h1PreflightBlocker.{field}")
    _, _, _, expires_on = validate_blocker_dates_and_renewal(
        h1_cfg, "h1PreflightBlocker", doc_updated_at, max_window, eval_date
    )
    return {**h1_cfg, "_expires_date": expires_on}


def validate_retired_history(history, doc_updated_at, eval_date):
    if not isinstance(history, dict):
        raise AllowlistError("retiredBlockerHistory must be an object")
    allowed_ids = ALLOWED_EXTERNAL_BLOCKER_IDS | {PINNED_H1_ID}
    for cid, entry in history.items():
        if cid not in allowed_ids:
            raise AllowlistError(f"retiredBlockerHistory contains unknown id: {cid!r}")
        if not isinstance(entry, dict) or set(entry.keys()) != {
            "firstRecordedOn",
            "maxRenewalCount",
            "retiredOn",
        }:
            raise AllowlistError(f"retiredBlockerHistory[{cid}] invalid keys")
        first_rec = parse_strict_iso_date(
            entry["firstRecordedOn"], f"retiredBlockerHistory[{cid}].firstRecordedOn"
        )
        retired_on = parse_strict_iso_date(
            entry["retiredOn"], f"retiredBlockerHistory[{cid}].retiredOn"
        )
        if first_rec > retired_on or retired_on > doc_updated_at or retired_on > eval_date:
            raise AllowlistError(f"retiredBlockerHistory[{cid}] date ordering invalid")
        rc = entry["maxRenewalCount"]
        if type(rc) is not int or not (0 <= rc <= MAX_RENEWAL_COUNT):
            raise AllowlistError(f"retiredBlockerHistory[{cid}].maxRenewalCount invalid")


def _validate_item_transition(
    cid, prev, curr, doc_updated_str, base_retired, curr_retired
):
    """Enforce exact +1 renewalCount, immutable firstRecordedOn, and archive on removal."""
    if prev is not None and curr is None:
        archived = curr_retired.get(cid)
        if archived is None:
            raise AllowlistError(
                f"{cid}: removing blocker requires archiving it in retiredBlockerHistory"
            )
        if archived["firstRecordedOn"] != prev["firstRecordedOn"]:
            raise AllowlistError(
                f"{cid}: archived firstRecordedOn must match removed entry"
            )
        if archived["maxRenewalCount"] < prev["renewalCount"]:
            raise AllowlistError(
                f"{cid}: archived maxRenewalCount cannot be less than removed renewalCount"
            )
        return

    if prev is None and curr is not None:
        if cid in base_retired:
            arch = base_retired[cid]
            if curr["firstRecordedOn"] != arch["firstRecordedOn"]:
                raise AllowlistError(
                    f"{cid}: re-adding retired blocker must preserve firstRecordedOn "
                    f"{arch['firstRecordedOn']}"
                )
            if curr["renewalCount"] != arch["maxRenewalCount"] + 1:
                raise AllowlistError(
                    f"{cid}: re-adding retired blocker must set renewalCount to "
                    f"{arch['maxRenewalCount'] + 1}"
                )
        else:
            if curr["renewalCount"] != 0:
                raise AllowlistError(
                    f"{cid}: newly added blocker must start with renewalCount=0"
                )
            if curr["firstRecordedOn"] != doc_updated_str:
                raise AllowlistError(
                    f"{cid}: newly added blocker firstRecordedOn must equal updatedAt"
                )
        if curr["entryUpdatedAt"] != doc_updated_str:
            raise AllowlistError(
                f"{cid}: newly added blocker entryUpdatedAt must equal updatedAt"
            )
        return

    if prev is None and curr is None:
        return

    if curr["firstRecordedOn"] != prev["firstRecordedOn"]:
        raise AllowlistError(
            f"{cid}: firstRecordedOn is immutable ({prev['firstRecordedOn']})"
        )
    if curr["entryUpdatedAt"] < prev["entryUpdatedAt"]:
        raise AllowlistError(f"{cid}: entryUpdatedAt cannot move backward")
    if curr["expiresOn"] > prev["expiresOn"]:
        if curr["renewalCount"] != prev["renewalCount"] + 1:
            raise AllowlistError(
                f"{cid}: extending expiresOn requires renewalCount == "
                f"{prev['renewalCount'] + 1}"
            )
        if curr["entryUpdatedAt"] != doc_updated_str:
            raise AllowlistError(
                f"{cid}: extending expiresOn requires entryUpdatedAt == updatedAt "
                f"({doc_updated_str})"
            )
    else:
        if curr["renewalCount"] != prev["renewalCount"]:
            raise AllowlistError(
                f"{cid}: renewalCount cannot change without extending expiresOn"
            )


def _validate_initial_introduction(current_doc):
    """R3-m2(c): Enforce initial-entry invariants when base-state is 'absent'."""
    if current_doc["retiredBlockerHistory"]:
        raise AllowlistError(
            "initial allowlist introduction (base-state=absent) must have empty "
            "retiredBlockerHistory"
        )
    updated_str = current_doc["updatedAt"]
    items = [(item["id"], item) for item in current_doc["contractBlockers"]]
    if current_doc["h1PreflightBlocker"] is not None:
        items.append((PINNED_H1_ID, current_doc["h1PreflightBlocker"]))
    for cid, item in items:
        if item["renewalCount"] != 0:
            raise AllowlistError(
                f"{cid}: initial allowlist introduction must start with renewalCount=0"
            )
        if item["firstRecordedOn"] != updated_str:
            raise AllowlistError(
                f"{cid}: initial allowlist introduction requires "
                f"firstRecordedOn == updatedAt ({updated_str})"
            )
        if item["entryUpdatedAt"] != updated_str:
            raise AllowlistError(
                f"{cid}: initial allowlist introduction requires "
                f"entryUpdatedAt == updatedAt ({updated_str})"
            )


def validate_against_base_allowlist(current_doc, base_doc):
    """Fail-closed diff check against the BASE_SHA allowlist snapshot."""
    base_log, curr_log = base_doc["changelog"], current_doc["changelog"]
    if len(curr_log) < len(base_log) or curr_log[: len(base_log)] != base_log:
        raise AllowlistError(
            "changelog history is append-only; prior entries cannot be edited/deleted"
        )

    base_retired = base_doc["retiredBlockerHistory"]
    curr_retired = current_doc["retiredBlockerHistory"]
    for cid, arch in base_retired.items():
        if cid not in curr_retired:
            raise AllowlistError(f"retiredBlockerHistory[{cid}] cannot be deleted")
        if curr_retired[cid]["firstRecordedOn"] != arch["firstRecordedOn"]:
            raise AllowlistError(
                f"retiredBlockerHistory[{cid}].firstRecordedOn is immutable"
            )
        if curr_retired[cid]["retiredOn"] != arch["retiredOn"]:
            raise AllowlistError(
                f"retiredBlockerHistory[{cid}].retiredOn is immutable"
            )
        if curr_retired[cid]["maxRenewalCount"] < arch["maxRenewalCount"]:
            raise AllowlistError(
                f"retiredBlockerHistory[{cid}].maxRenewalCount cannot decrease"
            )

    base_map = {item["id"]: item for item in base_doc["contractBlockers"]}
    curr_map = {item["id"]: item for item in current_doc["contractBlockers"]}
    for cid in sorted(set(base_map) | set(curr_map)):
        _validate_item_transition(
            cid,
            base_map.get(cid),
            curr_map.get(cid),
            current_doc["updatedAt"],
            base_retired,
            curr_retired,
        )

    _validate_item_transition(
        PINNED_H1_ID,
        base_doc["h1PreflightBlocker"],
        current_doc["h1PreflightBlocker"],
        current_doc["updatedAt"],
        base_retired,
        curr_retired,
    )

    if current_doc != base_doc:
        if parse_semver(current_doc["policyVersion"], "policyVersion") <= parse_semver(
            base_doc["policyVersion"], "base.policyVersion"
        ):
            raise AllowlistError("any allowlist change requires bumping policyVersion")
        if len(curr_log) <= len(base_log):
            raise AllowlistError(
                "any allowlist change requires appending a changelog entry"
            )


def resolve_base_allowlist(base_allowlist_path, base_state_path):
    """Fail-closed base snapshot resolution; returns (resolved_path, base_state)."""
    event_name = os.environ.get("GITHUB_EVENT_NAME")
    is_pr_event = event_name in PR_EVENT_NAMES

    if base_state_path is None:
        if base_allowlist_path is not None:
            if not is_nonempty_file(base_allowlist_path):
                raise AllowlistError(
                    f"explicit --base-allowlist is missing or empty: {base_allowlist_path}"
                )
            return base_allowlist_path, "present"
        if is_pr_event:
            raise AllowlistError(
                f"--base-state or --base-allowlist is required during {event_name!r} event"
            )
        return None, None

    try:
        state = base_state_path.read_text(encoding="utf-8").strip()
    except (OSError, UnicodeDecodeError) as err:
        raise AllowlistError(
            f"cannot read --base-state {base_state_path}: {err}"
        ) from None

    if state not in VALID_BASE_STATES:
        raise AllowlistError(
            f"invalid --base-state value {state!r}; expected one of "
            f"{sorted(VALID_BASE_STATES)}"
        )
    if is_pr_event and state == "not_pr":
        raise AllowlistError(
            f"--base-state cannot be 'not_pr' during a {event_name!r} event"
        )
    if state == "present":
        if base_allowlist_path is None or not is_nonempty_file(base_allowlist_path):
            raise AllowlistError(
                "base-state is 'present' but --base-allowlist file is missing or empty"
            )
        return base_allowlist_path, "present"
    return None, state


def _parse_and_validate_single_allowlist(path, eval_date):
    try:
        raw_text = path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError) as err:
        raise AllowlistError(f"cannot read allowlist {path}: {err}") from None
    scan_secrets(raw_text, str(path))
    try:
        data = json.loads(raw_text, object_pairs_hook=unique_fields)
    except (ValueError, RecursionError) as err:
        raise AllowlistError(f"cannot parse allowlist JSON {path}: {err}") from None

    expected_top_keys = {
        "schemaVersion",
        "policyVersion",
        "updatedAt",
        "approvedBy",
        "maxWindowDays",
        "contractBlockers",
        "h1PreflightBlocker",
        "retiredBlockerHistory",
        "changelog",
    }
    if not isinstance(data, dict) or set(data.keys()) != expected_top_keys:
        raise AllowlistError("allowlist top-level keys mismatch")
    if type(data["schemaVersion"]) is not int or data["schemaVersion"] != 1:
        raise AllowlistError("schemaVersion must be integer 1")
    policy_ver = parse_semver(data["policyVersion"], "policyVersion")
    updated_at = parse_strict_iso_date(data["updatedAt"], "updatedAt")
    if updated_at > eval_date:
        raise AllowlistError(
            f"updatedAt {updated_at} cannot be in the future (UTC {eval_date})"
        )
    require_ruling_ref(data["approvedBy"], "approvedBy")

    max_window = data["maxWindowDays"]
    if type(max_window) is not int or not (1 <= max_window <= MAX_HARD_TTL_DAYS):
        raise AllowlistError(f"maxWindowDays must be int in 1..{MAX_HARD_TTL_DAYS}")

    validate_retired_history(data["retiredBlockerHistory"], updated_at, eval_date)

    changelog = data["changelog"]
    if not isinstance(changelog, list) or len(changelog) == 0:
        raise AllowlistError("changelog must be a non-empty list")
    prev_ver, prev_date = None, None
    for idx, entry in enumerate(changelog):
        if not isinstance(entry, dict) or set(entry.keys()) != {
            "version",
            "date",
            "author",
            "rulingRef",
            "summary",
        }:
            raise AllowlistError(f"changelog[{idx}] invalid keys")
        ver = parse_semver(entry["version"], f"changelog[{idx}].version")
        entry_date = parse_strict_iso_date(entry["date"], f"changelog[{idx}].date")
        if entry_date > eval_date:
            raise AllowlistError(f"changelog[{idx}].date {entry_date} is in the future")
        if prev_ver is not None and ver <= prev_ver:
            raise AllowlistError(f"changelog[{idx}].version must strictly increase")
        if prev_date is not None and entry_date < prev_date:
            raise AllowlistError(f"changelog[{idx}].date must be non-decreasing")
        require_clean_text(entry["author"], f"changelog[{idx}].author")
        require_ruling_ref(entry["rulingRef"], f"changelog[{idx}].rulingRef")
        require_clean_text(entry["summary"], f"changelog[{idx}].summary")
        prev_ver, prev_date = ver, entry_date
    if prev_ver != policy_ver:
        raise AllowlistError("latest changelog version must equal policyVersion")
    if prev_date != updated_at:
        raise AllowlistError("latest changelog date must equal updatedAt")

    blockers = data["contractBlockers"]
    if not isinstance(blockers, list):
        raise AllowlistError("contractBlockers must be a list")
    item_keys = {
        "id",
        "expectedStatus",
        "expectedValue",
        "blockerType",
        "upstreamOwner",
        "reason",
        "firstRecordedOn",
        "entryUpdatedAt",
        "upstreamCommittedEta",
        "expiresOn",
        "renewalCount",
        "trackingItem",
        "owner",
        "escalationTarget",
    }
    parsed = {}
    for idx, item in enumerate(blockers):
        if not isinstance(item, dict) or set(item.keys()) != item_keys:
            raise AllowlistError(f"contractBlockers[{idx}] keys mismatch")
        cid = item["id"]
        if (
            not isinstance(cid, str)
            or not CHECK_ID_RE.fullmatch(cid)
            or cid not in EXPECTED_CHECK_IDS
        ):
            raise AllowlistError(f"invalid or unknown blocker id: {cid!r}")
        if cid not in ALLOWED_EXTERNAL_BLOCKER_IDS:
            raise AllowlistError(
                f"blocker id {cid!r} is not in ALLOWED_EXTERNAL_BLOCKER_IDS "
                "(expanding requires protected script PR + Chief ruling)"
            )
        if cid in parsed:
            raise AllowlistError(f"duplicate blocker id: {cid}")
        if item["expectedStatus"] not in VALID_NON_OK_STATUSES:
            raise AllowlistError(f"{cid}: expectedStatus invalid")
        if cid in FROZEN_VALUE_CHECK_IDS:
            require_clean_text(item["expectedValue"], f"{cid}.expectedValue")
        elif item["expectedValue"] is not None:
            require_clean_text(item["expectedValue"], f"{cid}.expectedValue")
        if item["blockerType"] != "external_upstream":
            raise AllowlistError(f"{cid}: blockerType must be 'external_upstream'")
        for field in ("upstreamOwner", "reason", "trackingItem", "owner", "escalationTarget"):
            require_clean_text(item[field], f"{cid}.{field}")
        _, _, _, expires_on = validate_blocker_dates_and_renewal(
            item, cid, updated_at, max_window, eval_date
        )
        parsed[cid] = {**item, "_expires_date": expires_on}

    h1_parsed = validate_h1_section(
        data["h1PreflightBlocker"], updated_at, max_window, eval_date
    )
    return data, parsed, h1_parsed


def load_and_validate_allowlist(
    path, eval_date, *, base_allowlist_path=None, base_state_path=None
):
    data, parsed, h1_parsed = _parse_and_validate_single_allowlist(path, eval_date)
    resolved_base, base_state = resolve_base_allowlist(
        base_allowlist_path, base_state_path
    )
    allowlist_modified = False
    if resolved_base is not None:
        base_doc, _, _ = _parse_and_validate_single_allowlist(resolved_base, eval_date)
        validate_against_base_allowlist(data, base_doc)
        allowlist_modified = data != base_doc
    elif base_state == "absent":
        _validate_initial_introduction(data)
        allowlist_modified = True
    return data, parsed, h1_parsed, allowlist_modified


def compute_ci_exit(semantic_exit, gate_mode):
    if semantic_exit == EXIT_PASSED:
        return 0
    if (
        semantic_exit == EXIT_EXTERNAL_BLOCKED
        and gate_mode == "ci-allow-documented-blockers"
    ):
        return 0
    return semantic_exit


def make_result(
    *,
    verdict,
    semantic_exit,
    gate_mode,
    raw_ok,
    raw_exit_code,
    eval_date_utc,
    allowlist_version=None,
    actual_non_ok=None,
    active_external_blockers=None,
    unexpected_non_ok=None,
    stale_allowlist=None,
    status_or_value_mismatches=None,
    expired_entries=None,
    failures=None,
    errors=None,
    allowlist_modified=False,
):
    expired = expired_entries or []
    return {
        "schemaVersion": 1,
        "gate_verdict": verdict,
        "raw_contract_ok": raw_ok,
        "raw_exit_code": raw_exit_code,
        "semantic_exit_code": semantic_exit,
        "ci_exit_code": compute_ci_exit(semantic_exit, gate_mode),
        "gate_mode": gate_mode,
        "eval_date_utc": eval_date_utc,
        "allowlist_version": allowlist_version,
        "allowlist_modified_in_pr": allowlist_modified,
        "escalation_required": bool(expired),
        "actual_non_ok": actual_non_ok or {},
        "active_external_blockers": active_external_blockers or [],
        "unexpected_non_ok": unexpected_non_ok or [],
        "stale_allowlist": stale_allowlist or [],
        "status_or_value_mismatches": status_or_value_mismatches or [],
        "expired_entries": expired,
        "failures": failures or [],
        "errors": errors or [],
    }


def evaluate_gate(
    raw_stdout,
    raw_exit_code,
    allowlist_path,
    *,
    raw_stderr="",
    gate_mode="strict",
    base_allowlist_path=None,
    base_state_path=None,
    _today_utc_for_test=None,
):
    """Pure deterministic evaluator. _today_utc_for_test is private for unit tests ONLY."""
    eval_date = (
        _today_utc_for_test
        if _today_utc_for_test is not None
        else datetime.now(timezone.utc).date()
    )
    eval_date_str = eval_date.isoformat()

    try:
        payload, checks_by_id = validate_checker_output(
            raw_stdout, raw_exit_code, raw_stderr
        )
    except CheckerError as err:
        return make_result(
            verdict="FAIL_CHECKER_ERROR",
            semantic_exit=EXIT_CHECKER_ERROR,
            gate_mode=gate_mode,
            raw_ok=None,
            raw_exit_code=raw_exit_code,
            eval_date_utc=eval_date_str,
            failures=["CHECKER_ERROR"],
            errors=[str(err)],
        )

    try:
        allowlist_doc, allowed, _, allowlist_modified = load_and_validate_allowlist(
            allowlist_path,
            eval_date,
            base_allowlist_path=base_allowlist_path,
            base_state_path=base_state_path,
        )
    except AllowlistError as err:
        return make_result(
            verdict="FAIL_ALLOWLIST_INVALID",
            semantic_exit=EXIT_ALLOWLIST_INVALID,
            gate_mode=gate_mode,
            raw_ok=payload["ok"],
            raw_exit_code=raw_exit_code,
            eval_date_utc=eval_date_str,
            failures=["ALLOWLIST_INVALID"],
            errors=[str(err)],
        )

    actual_non_ok = {
        cid: item["status"]
        for cid, item in checks_by_id.items()
        if item["status"] != "ok"
    }
    expected_non_ok = {cid: entry["expectedStatus"] for cid, entry in allowed.items()}

    unexpected_non_ok = sorted(set(actual_non_ok) - set(expected_non_ok))
    stale_allowlist = sorted(set(expected_non_ok) - set(actual_non_ok))
    mismatches = []
    for cid in sorted(set(actual_non_ok) & set(expected_non_ok)):
        if actual_non_ok[cid] != expected_non_ok[cid]:
            mismatches.append(
                {
                    "id": cid,
                    "reason": "status_mismatch",
                    "expectedStatus": expected_non_ok[cid],
                    "actualStatus": actual_non_ok[cid],
                }
            )
        elif allowed[cid]["expectedValue"] is not None:
            actual_expected = checks_by_id[cid].get("expected")
            if actual_expected != allowed[cid]["expectedValue"]:
                mismatches.append(
                    {
                        "id": cid,
                        "reason": "expected_value_mismatch",
                        "allowlistExpectedValue": allowed[cid]["expectedValue"],
                        "matrixExpectedValue": actual_expected,
                    }
                )

    expired = [
        {
            "id": cid,
            "expiresOn": entry["expiresOn"],
            "upstreamCommittedEta": entry["upstreamCommittedEta"],
            "trackingItem": entry["trackingItem"],
            "escalationTarget": entry["escalationTarget"],
            "overdueDays": (eval_date - entry["_expires_date"]).days,
        }
        for cid, entry in sorted(allowed.items())
        if eval_date > entry["_expires_date"]
    ]

    failure_list = []
    if unexpected_non_ok:
        failure_list.append((EXIT_REGRESSION, "FAIL_UNEXPECTED_NON_OK"))
    if mismatches:
        failure_list.append((EXIT_STATUS_MISMATCH, "FAIL_STATUS_OR_VALUE_MISMATCH"))
    if expired:
        failure_list.append((EXIT_EXPIRED, "FAIL_ALLOWLIST_EXPIRED"))
    if stale_allowlist:
        failure_list.append((EXIT_STALE_ALLOWLIST, "FAIL_STALE_ALLOWLIST"))

    if failure_list:
        priority = {
            EXIT_REGRESSION: 0,
            EXIT_STATUS_MISMATCH: 1,
            EXIT_EXPIRED: 2,
            EXIT_STALE_ALLOWLIST: 3,
        }
        failure_list.sort(key=lambda pair: priority[pair[0]])
        top_exit, top_verdict = failure_list[0]
        return make_result(
            verdict=top_verdict,
            semantic_exit=top_exit,
            gate_mode=gate_mode,
            raw_ok=payload["ok"],
            raw_exit_code=raw_exit_code,
            eval_date_utc=eval_date_str,
            allowlist_version=allowlist_doc["policyVersion"],
            actual_non_ok=actual_non_ok,
            unexpected_non_ok=unexpected_non_ok,
            stale_allowlist=stale_allowlist,
            status_or_value_mismatches=mismatches,
            expired_entries=expired,
            failures=[label for _, label in failure_list],
            allowlist_modified=allowlist_modified,
        )

    assert actual_non_ok == expected_non_ok
    if not actual_non_ok:
        return make_result(
            verdict="PASSED",
            semantic_exit=EXIT_PASSED,
            gate_mode=gate_mode,
            raw_ok=True,
            raw_exit_code=0,
            eval_date_utc=eval_date_str,
            allowlist_version=allowlist_doc["policyVersion"],
            allowlist_modified=allowlist_modified,
        )

    active = [
        {
            "id": cid,
            "status": actual_non_ok[cid],
            "expiresOn": allowed[cid]["expiresOn"],
            "daysRemaining": (allowed[cid]["_expires_date"] - eval_date).days,
            "trackingItem": allowed[cid]["trackingItem"],
            "upstreamOwner": allowed[cid]["upstreamOwner"],
        }
        for cid in sorted(allowed)
    ]
    return make_result(
        verdict="EXTERNAL_BLOCKED_NON_BLOCKING",
        semantic_exit=EXIT_EXTERNAL_BLOCKED,
        gate_mode=gate_mode,
        raw_ok=False,
        raw_exit_code=1,
        eval_date_utc=eval_date_str,
        allowlist_version=allowlist_doc["policyVersion"],
        actual_non_ok=actual_non_ok,
        active_external_blockers=active,
        allowlist_modified=allowlist_modified,
    )


def run_contract_matrix_subprocess(
    root: Path, timeout_sec: int = DEFAULT_CHECKER_TIMEOUT_SEC
):
    checker = root / "tools/check_contract_matrix.py"
    env = {**os.environ, "PYTHONUTF8": "1", "PYTHONIOENCODING": "utf-8"}
    try:
        proc = subprocess.run(
            [sys.executable, "-I", "-B", str(checker), "--root", str(root), "--json"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            timeout=timeout_sec,
            check=False,
            env=env,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
        return proc.stdout, proc.stderr, proc.returncode, None
    except subprocess.TimeoutExpired:
        return "", "", -1, f"check_contract_matrix.py timed out after {timeout_sec}s"
    except UnicodeDecodeError as err:
        return "", "", -1, f"check_contract_matrix.py emitted non-UTF-8 output: {err}"
    except OSError as err:
        return "", "", -1, f"failed to launch check_contract_matrix.py: {err}"


def write_text_atomic(path: Path, text: str):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(text, encoding="utf-8")
    tmp.replace(path)


def emit_annotations(result):
    verdict = result["gate_verdict"]
    if verdict == "EXTERNAL_BLOCKED_NON_BLOCKING":
        soon = [b for b in result["active_external_blockers"] if b["daysRemaining"] <= 2]
        prefix = "[EXPIRY SOON: <=2d] " if soon else ""
        earliest = min(b["expiresOn"] for b in result["active_external_blockers"])
        print(
            f"::warning::{prefix}Contract matrix NOT PASS — "
            f"{len(result['active_external_blockers'])} documented M1 external blockers "
            f"active (0 regressions); earliest expires {earliest}"
        )
    elif verdict != "PASSED":
        print(
            f"::error::{verdict} (semantic_exit={result['semantic_exit_code']}): "
            f"failures={result['failures']} errors={result['errors']}"
        )
    if result["escalation_required"]:
        for entry in result["expired_entries"]:
            print(
                f"::error::[ESCALATE TO {entry['escalationTarget']}] "
                f"Allowlist expired for {entry['id']} "
                f"(expiresOn={entry['expiresOn']}, overdueDays={entry['overdueDays']}, "
                f"trackingItem={entry['trackingItem']}, "
                f"eta={entry['upstreamCommittedEta']})"
            )


def _positive_int(raw):
    try:
        value = int(raw)
    except ValueError as err:
        raise argparse.ArgumentTypeError(f"invalid int value: {raw!r}") from err
    if value <= 0:
        raise argparse.ArgumentTypeError(f"must be > 0, got {value}")
    return value


def main(argv=None):
    # CLI must NEVER expose --today / --skip-expiry / --ignore-blockers bypass flags.
    parser = argparse.ArgumentParser(
        description="Evaluate contract matrix against versioned external blocker allowlist."
    )
    parser.add_argument("--allowlist", type=Path, required=True)
    parser.add_argument("--base-allowlist", type=Path, default=None)
    parser.add_argument("--base-state", type=Path, default=None)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument(
        "--gate-mode",
        choices=("strict", "ci-allow-documented-blockers"),
        default="strict",
    )
    parser.add_argument("--matrix-out", type=Path, default=None)
    parser.add_argument("--gate-out", type=Path, default=None)
    parser.add_argument(
        "--timeout", type=_positive_int, default=DEFAULT_CHECKER_TIMEOUT_SEC
    )
    args = parser.parse_args(argv)

    stdout, stderr, rc, launch_err = run_contract_matrix_subprocess(
        args.root, timeout_sec=args.timeout
    )
    if launch_err is not None:
        result = make_result(
            verdict="FAIL_CHECKER_ERROR",
            semantic_exit=EXIT_CHECKER_ERROR,
            gate_mode=args.gate_mode,
            raw_ok=None,
            raw_exit_code=rc,
            eval_date_utc=datetime.now(timezone.utc).date().isoformat(),
            failures=["CHECKER_LAUNCH_OR_TIMEOUT"],
            errors=[launch_err],
        )
    else:
        result = evaluate_gate(
            stdout,
            rc,
            args.allowlist,
            raw_stderr=stderr,
            gate_mode=args.gate_mode,
            base_allowlist_path=args.base_allowlist,
            base_state_path=args.base_state,
        )

    if stdout:
        print(stdout, end="" if stdout.endswith("\n") else "\n")
    gate_json = json.dumps(result, ensure_ascii=False, indent=2) + "\n"
    print(gate_json, end="")
    emit_annotations(result)

    try:
        if args.matrix_out is not None:
            matrix_payload = (
                stdout
                if stdout.strip()
                else json.dumps(
                    {"ok": False, "error": launch_err or "empty checker output"}
                )
                + "\n"
            )
            write_text_atomic(args.matrix_out, matrix_payload)
        if args.gate_out is not None:
            write_text_atomic(args.gate_out, gate_json)
    except OSError as err:
        print(
            f"::error::CHECKER_ERROR: failed to write report artifacts: {err}",
            file=sys.stderr,
        )
        return EXIT_CHECKER_ERROR

    return result["ci_exit_code"]


if __name__ == "__main__":
    sys.exit(main())
