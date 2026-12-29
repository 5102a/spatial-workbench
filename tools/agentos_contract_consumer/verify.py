"""Offline consumer verifier for the AgentOS base contracts D / L / A over correlation E.

Standard library only: no network, no clock, no third-party packages, no Gradle.
Reads and writes nothing outside stdout; the vendored schemas are verified against
pinned SHA-256 digests before use.

Modes (run from any directory with Python 3.12+):

    python3 -I -B tools/agentos_contract_consumer/verify.py
        Runs the self-contained spatial-workbench consumer matrix (fixtures.py).

    python3 -I -B tools/agentos_contract_consumer/verify.py --upstream <agentos-checkout>
        Additionally re-checks the frozen upstream checkout read-only: HEAD, the three
        manifest.json digests, every digest listed inside each manifest, the manifest
        completeness, and replays the upstream fixtures/index.json through this
        consumer verifier.

Exit codes: 0 all checks passed, 1 any mismatch, 2 usage error.
"""

import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import sys
from datetime import datetime, timedelta, timezone

HERE = Path(__file__).resolve().parent

SCHEMA_VERSION = "agentos.correlation/v1"
DECISION = "decision-receipt/v1"
LEASE = "resource-lease/v1"
ACTION = "action-receipt/v1"
CONTRACTS = (DECISION, LEASE, ACTION)
GRIDS = {DECISION: "D", LEASE: "L", ACTION: "A"}
MANIFEST_SCHEMA = "agentos.contract.manifest/v1"

# Frozen upstream coordinates. The checkout path is a CLI argument and is never stored here.
UPSTREAM_HEAD = "c2346a701682963009de6cad1c67863b76e3f0a6"
MANIFEST_SHA256 = {
    DECISION: "8072ed178afe822727dc8cb023e889f00a84228a5e5b44dd676bb3324f7fa80d",
    LEASE: "a9a2ba4403e524975bc4937575ca7ad4c3a6f2481c2e5079ecff3897348251b2",
    ACTION: "d2b7805198ba7d22e345c13af8916864a0c32d69acf968ec22064b76639b3e64",
}

# Vendored copies of the frozen schemas: upstream path -> (local file, SHA-256).
VENDORED = {
    "docs/contracts/common/correlation-v1.schema.json": (
        "correlation-v1.schema.json",
        "8763f0229c90264a6ee6c5ea78145c8653b3c225fc2b5faadf38cb636434dd65",
    ),
    "docs/contracts/decision-receipt/v1/decision-receipt.v1.schema.json": (
        "decision-receipt.v1.schema.json",
        "3c385ca8997dd6a861d1629f3db1b5002b24c40cdf6204250a307b2a1559c927",
    ),
    "docs/contracts/resource-lease/v1/resource-lease.v1.schema.json": (
        "resource-lease.v1.schema.json",
        "6a0eec0156acb1e422007fcd183b0942f8f70f81308eccf13167ea84b0ffff12",
    ),
    "docs/contracts/action-receipt/v1/action-receipt.v1.schema.json": (
        "action-receipt.v1.schema.json",
        "5029ca9161925bf8da3f1cd5b3d63ff9c44b07086783134a23e7f0e9f1a44e61",
    ),
}
COMMON_SCHEMA = "docs/contracts/common/correlation-v1.schema.json"
COMMON_DOC = "docs/contracts/common/correlation-v1.md"
COMMON_ID = "https://agentos.invalid/contracts/common/correlation-v1.schema.json"
SCHEMA_IDS = {
    DECISION: "https://agentos.invalid/contracts/decision-receipt/v1/decision-receipt.v1.schema.json",
    LEASE: "https://agentos.invalid/contracts/resource-lease/v1/resource-lease.v1.schema.json",
    ACTION: "https://agentos.invalid/contracts/action-receipt/v1/action-receipt.v1.schema.json",
}

ACCEPT = "accept"
WEAK_TIERS = ("policy", "observed", "reported")
STRONG_CONTROL_KINDS = ("fixed_put", "offline_verify_run")
STRONG_OUTCOMES = ("succeeded", "denied")
STRUCTURAL_CODES = ("unknown_field", "privacy_leak", "schema")

RFC3339 = re.compile(
    r"\A([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2}):([0-9]{2})"
    r"(?:\.([0-9]{1,9}))?(Z|[+-][0-9]{2}:[0-9]{2})\Z"
)


# ---- Draft 2020-12 subset engine -------------------------------------------------


class Issue:
    __slots__ = ("path", "keyword")

    def __init__(self, path, keyword):
        self.path = path
        self.keyword = keyword

    def __repr__(self):
        return "/".join(map(str, self.path)) or "<root>"


def _is_type(value, name):
    if name == "object":
        return isinstance(value, dict)
    if name == "array":
        return isinstance(value, list)
    if name == "string":
        return isinstance(value, str)
    if name == "integer":
        return isinstance(value, int) and not isinstance(value, bool)
    if name == "number":
        return isinstance(value, (int, float)) and not isinstance(value, bool)
    if name == "boolean":
        return isinstance(value, bool)
    if name == "null":
        return value is None
    raise ValueError(f"unsupported type {name}")


def _json_equal(left, right):
    if isinstance(left, bool) != isinstance(right, bool):
        return False
    return left == right


def _fragment(document, fragment):
    node = document
    for part in fragment.lstrip("/").split("/"):
        if part:
            node = node[part.replace("~1", "/").replace("~0", "~")]
    return node


class SchemaEngine:
    """Validates the Draft 2020-12 keywords used by the vendored AgentOS schemas."""

    def __init__(self, schemas):
        self.schemas = schemas

    @classmethod
    def vendored(cls):
        schemas = {}
        for local, digest in VENDORED.values():
            path = HERE / "schemas" / local
            actual = hashlib.sha256(path.read_bytes()).hexdigest()
            if actual != digest:
                raise ValueError(f"{local}: vendored schema sha256 {actual} != pin {digest}")
            schema = json.loads(path.read_text(encoding="utf-8"))
            schemas[schema["$id"]] = schema
        return cls(schemas)

    def errors(self, instance, schema_id):
        found = []
        self._check(instance, self.schemas[schema_id], self.schemas[schema_id], found, ())
        return found

    def _target(self, ref, doc):
        """Resolve `$ref` to (target, document); absolute refs switch to the referenced document."""
        base, _, fragment = ref.partition("#")
        if base:
            doc = self.schemas[base]
        return (_fragment(doc, fragment.lstrip("#")) if fragment else doc), doc

    def _check(self, value, schema, doc, found, path):
        if "$ref" in schema:
            target, target_doc = self._target(schema["$ref"], doc)
            self._check(value, target, target_doc, found, path)
        for sub in schema.get("allOf", ()):
            self._check(value, sub, doc, found, path)
        if "oneOf" in schema:
            hits = sum(1 for sub in schema["oneOf"] if not self._probe(value, sub, doc))
            if hits != 1:
                found.append(Issue(path, "oneOf"))
        if "not" in schema and self._probe(value, schema["not"], doc):
            found.append(Issue(path, "not"))
        if "if" in schema:
            branch = "then" if self._probe(value, schema["if"], doc) else "else"
            if branch in schema:
                self._check(value, schema[branch], doc, found, path)
        if "type" in schema:
            names = schema["type"] if isinstance(schema["type"], list) else [schema["type"]]
            if not any(_is_type(value, name) for name in names):
                found.append(Issue(path, "type"))
                return
        if "const" in schema and not _json_equal(value, schema["const"]):
            found.append(Issue(path, "const"))
        if "enum" in schema and not any(_json_equal(value, item) for item in schema["enum"]):
            found.append(Issue(path, "enum"))
        if isinstance(value, str):
            self._string(value, schema, path, found)
        if isinstance(value, (int, float)) and not isinstance(value, bool):
            if "minimum" in schema and value < schema["minimum"]:
                found.append(Issue(path, "minimum"))
            if "maximum" in schema and value > schema["maximum"]:
                found.append(Issue(path, "maximum"))
        if isinstance(value, list):
            self._array(value, schema, doc, found, path)
        if isinstance(value, dict):
            self._object(value, schema, doc, found, path)

    def _probe(self, value, schema, doc):
        found = []
        self._check(value, schema, doc, found, ())
        return not found

    def _string(self, value, schema, path, found):
        if "minLength" in schema and len(value) < schema["minLength"]:
            found.append(Issue(path, "minLength"))
        if "maxLength" in schema and len(value) > schema["maxLength"]:
            found.append(Issue(path, "maxLength"))
        if "pattern" in schema:
            pattern = schema["pattern"]
            match = re.search(pattern, value)
            # Python `$` matches before a trailing newline; an anchored pattern must cover the whole value.
            if match is None or (pattern.endswith("$") and not pattern.endswith("\\$") and match.end() != len(value)):
                found.append(Issue(path, "pattern"))

    def _array(self, value, schema, doc, found, path):
        if "minItems" in schema and len(value) < schema["minItems"]:
            found.append(Issue(path, "minItems"))
        if "maxItems" in schema and len(value) > schema["maxItems"]:
            found.append(Issue(path, "maxItems"))
        if schema.get("uniqueItems"):
            unique = {json.dumps(item, sort_keys=True) for item in value}
            if len(unique) != len(value):
                found.append(Issue(path, "uniqueItems"))
        if "items" in schema:
            for index, item in enumerate(value):
                self._check(item, schema["items"], doc, found, path + (index,))

    def _object(self, value, schema, doc, found, path):
        for name in schema.get("required", ()):
            if name not in value:
                found.append(Issue(path, "required"))
        properties = schema.get("properties", {})
        if schema.get("additionalProperties") is False:
            for name in value:
                if name not in properties:
                    found.append(Issue(path + (name,), "additionalProperties"))
        for name, sub in properties.items():
            if name in value:
                self._check(value[name], sub, doc, found, path + (name,))


# ---- Receipt semantics ----------------------------------------------------------


def parse_instant(text):
    """Return an aware UTC datetime for a legal RFC 3339 instant, else None.

    Strict on the RFC 3339 grammar (hour 00-23, minute/second 00-59, explicit
    offset) and fail-closed on calendar or range errors, so an illegal value
    never crashes the verifier or ranks as a zero value.
    """
    if not isinstance(text, str):
        return None
    match = RFC3339.match(text)
    if match is None:
        return None
    year, month, day, hour, minute, second, fraction, zone = match.groups()
    if hour > "23" or minute > "59" or second > "59":
        return None
    if zone != "Z" and (zone[1:3] > "23" or zone[4:6] > "59"):
        return None
    try:
        if zone == "Z":
            offset = timedelta(0)
        else:
            offset = timedelta(hours=int(zone[1:3]), minutes=int(zone[4:6]))
            if zone[0] == "-":
                offset = -offset
        parsed = datetime(
            int(year), int(month), int(day), int(hour), int(minute), int(second),
            int(fraction.ljust(6, "0")[:6]) if fraction else 0, tzinfo=timezone(offset),
        )
        return parsed.astimezone(timezone.utc)
    except (ValueError, OverflowError):
        return None


def canonical_digest(receipt):
    body = {key: value for key, value in receipt.items() if key != "digest"}
    text = json.dumps(body, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    return "sha256:" + hashlib.sha256(text.encode("utf-8")).hexdigest()


def _iter_strings(value, path=()):
    if isinstance(value, str):
        yield path, value
    elif isinstance(value, list):
        for index, item in enumerate(value):
            yield from _iter_strings(item, path + (index,))
    elif isinstance(value, dict):
        for name, item in value.items():
            yield from _iter_strings(item, path + (name,))


def _is_count(value):
    return isinstance(value, int) and not isinstance(value, bool)


def _escalation(receipt):
    """Weak evidence claiming broker-grade audit or enforcement (rule 2 of A)."""
    action = receipt.get("action")
    provenance = receipt.get("provenance")
    if not isinstance(action, dict) or not isinstance(provenance, dict):
        return None
    tier = provenance.get("tier")
    declared = action.get("evidence_tier")
    strong = action.get("strong_audit") is True
    enforced = action.get("enforcement_confirmed") is True
    outcome = action.get("outcome")
    kind = action.get("action_kind")
    if outcome == "deny_requested" and (strong or enforced):
        return "deny_requested_spoof"
    if tier in WEAK_TIERS or declared in WEAK_TIERS:
        if strong or enforced:
            return "weak_evidence_escalation"
        if kind in STRONG_CONTROL_KINDS and outcome in STRONG_OUTCOMES:
            return "weak_evidence_escalation"
    return None


def _classify(issues, receipt, engine):
    if not issues:
        return None
    if any(issue.keyword == "additionalProperties" for issue in issues):
        return "unknown_field"
    patterns = [sub["not"]["pattern"] for sub in engine.schemas[COMMON_ID]["$defs"]["safe_text"]["allOf"]]
    for _, text in _iter_strings(receipt):
        if any(re.search(pattern, text) for pattern in patterns):
            return "privacy_leak"
    return "schema"


def _broker_check(receipt, context):
    provenance = receipt["provenance"]
    broker_id = provenance["broker_id"]
    broker_digest = provenance["broker_digest"]
    trusted = context.get("trusted_brokers", {})
    if provenance["tier"] == "broker":
        if broker_id is None or trusted.get(broker_id) != broker_digest:
            return "broker_spoof"
    elif broker_id is not None or broker_digest is not None:
        return "broker_spoof"
    return None


def _chain_check(receipt, context):
    correlation = receipt["correlation"]
    parent_id = correlation["parent_receipt_id"]
    parent_digest = correlation["parent_digest"]
    if parent_id == receipt["receipt_id"]:
        return "broken_chain"
    parents = context.get("parents", {})
    if correlation["sequence"] == 1:
        if parent_id is not None or parent_digest is not None:
            return "broken_chain"
    else:
        if parent_id is None:
            return "broken_chain"
        last_receipt_id = context.get("last_receipt_id")
        if last_receipt_id is not None and parent_id != last_receipt_id:
            return "broken_chain"
        if parents.get(parent_id) is None or parents[parent_id] != parent_digest:
            return "broken_chain"
    return None


def verify(receipt, context, engine=None):
    """Return (code, reason) for one receipt; code is "accept" or a contract error code."""
    engine = engine or SchemaEngine.vendored()
    if not isinstance(receipt, dict):
        return "schema", "receipt is not an object"
    if receipt.get("schema_version") != SCHEMA_VERSION:
        return "unknown_version", "schema_version"
    contract = receipt.get("contract")
    if contract not in CONTRACTS:
        return "unknown_version", "contract"
    if contract == LEASE:
        lease = receipt.get("lease")
        if isinstance(lease, dict) and lease.get("grants_sdk_permission") is True:
            return "sdk_permission_claim", "lease.grants_sdk_permission"
        if isinstance(lease, dict) and lease.get("grants_sdk_permission") is not False:
            return "schema", "lease.grants_sdk_permission must be boolean false"
    if contract == ACTION:
        code = _escalation(receipt)
        if code:
            return code, "action evidence boundary"

    code = _classify(engine.errors(receipt, SCHEMA_IDS[contract]), receipt, engine)
    if code:
        return code, "structure"

    correlation = receipt["correlation"]
    for key in ("project_id", "run_id", "task_id"):
        if correlation[key] != context.get(key):
            return "cross_task", f"correlation.{key}"

    if parse_instant(context.get("now")) is None:
        return "schema", "context.now"
    instants = [("issued_at", receipt["issued_at"]), ("expires_at", receipt["expires_at"]),
                ("revoked_at", receipt["revoked_at"])]
    if contract == LEASE:
        instants += [("lease.acquired_at", receipt["lease"]["acquired_at"]),
                     ("lease.released_at", receipt["lease"]["released_at"])]
    if contract == ACTION:
        instants += [("action.resolved_at", receipt["action"]["resolved_at"])]
    for name, text in instants:
        if text is not None and parse_instant(text) is None:
            return "schema", name
    last_sequence = context.get("last_sequence")
    if last_sequence is not None and (not _is_count(last_sequence) or last_sequence < 0):
        return "schema", "context.last_sequence"
    if contract == LEASE:
        active_leases = context.get("active_leases")
        if not isinstance(active_leases, (list, tuple)):
            return "schema", "context.active_leases"
        for other in active_leases:
            if not isinstance(other, dict) or parse_instant(other.get("acquired_at")) is None \
                    or parse_instant(other.get("expires_at")) is None \
                    or not isinstance(other.get("resource_id"), str) \
                    or not isinstance(other.get("lease_id"), str):
                return "schema", "context.active_leases"

    issued_at = parse_instant(receipt["issued_at"])
    expires_at = parse_instant(receipt["expires_at"])
    now = parse_instant(context.get("now"))
    if expires_at <= issued_at or issued_at > now:
        return "out_of_order", "issued_at/expires_at"
    if last_sequence is not None and correlation["sequence"] != last_sequence + 1:
        return "out_of_order", "correlation.sequence"
    if receipt["receipt_id"] in context.get("seen_receipt_ids", ()):
        return "replay", "receipt_id"
    if contract == ACTION and receipt["action"]["action_id"] in context.get("seen_action_ids", ()):
        return "replay", "action.action_id"
    revoked = receipt["status"] == "revoked" or receipt["revoked_at"] is not None
    if contract == LEASE:
        if now >= expires_at or (receipt["lease"]["state"] == "expired" and not context.get("accept_expiry")):
            return "expired", "expires_at/lease.state"
        if revoked and not (context.get("accept_revocation") and receipt["lease"]["state"] == "revoked"):
            return "revoked", "status/revoked_at"
    else:
        if now >= expires_at:
            return "expired", "expires_at"
        if revoked:
            return "revoked", "status/revoked_at"

    chain = _chain_check(receipt, context)
    if chain:
        return chain, "correlation.parent_receipt_id"
    if contract == ACTION:
        action_problem = _action_chain(receipt, context)
        if action_problem:
            return action_problem
    broker = _broker_check(receipt, context)
    if broker:
        return broker, "provenance.broker_id"

    if contract == DECISION:
        decision = receipt["decision"]
        if decision["execution_allowed"] and decision["recommendation"]["status"] != "recommended":
            return "execution_not_permitted", "decision.recommendation.status"
    if contract == LEASE:
        lease_problem = _lease_rules(receipt, context, issued_at, expires_at)
        if lease_problem:
            return lease_problem
    if contract == ACTION:
        action_problem = _action_rules(receipt, context)
        if action_problem:
            return action_problem
    if canonical_digest(receipt) != receipt["digest"]:
        return "digest_mismatch", "digest"
    return ACCEPT, "ok"


def _lease_rules(receipt, context, issued_at, expires_at):
    lease = receipt["lease"]
    acquired_at = parse_instant(lease["acquired_at"])
    if acquired_at != issued_at or (expires_at - issued_at).total_seconds() != lease["ttl_seconds"]:
        return "ttl_mismatch", "lease.acquired_at/ttl_seconds"
    if context.get("require_active") and lease["state"] != "active":
        return "lease_not_active", "lease.state"
    scope = lease["scope"]
    anchor = context.get("resource_anchors", {}).get(scope["resource_id"])
    if anchor is not None:
        if not isinstance(anchor, dict) or not all(
                _is_count(anchor.get(key)) for key in ("fencing_token", "generation")):
            return "schema", "context.resource_anchors"
        if lease["fencing_token"] <= anchor["fencing_token"] or lease["generation"] <= anchor["generation"]:
            return "stale_generation", "lease.fencing_token/generation"
    held = context.get("lease_anchors", {}).get(lease["lease_id"])
    if held is not None:
        if not _is_count(held):
            return "schema", "context.lease_anchors"
        if lease["fencing_token"] <= held:
            return "stale_generation", "lease.fencing_token"
    recorded = context.get("idempotency", {}).get(lease["idempotency_key"])
    if recorded is not None and recorded != lease_fingerprint(lease):
        return "idempotency_conflict", "lease.idempotency_key"
    if lease["state"] == "active" and scope["exclusive"]:
        for other in context["active_leases"]:
            if other.get("state", "active") != "active":
                continue
            if other["resource_id"] != scope["resource_id"] or other["lease_id"] == lease["lease_id"]:
                continue
            other_acquired = parse_instant(other["acquired_at"])
            other_expires = parse_instant(other["expires_at"])
            if other_acquired < expires_at and acquired_at < other_expires:
                return "double_occupancy", "lease.scope.resource_id"
    return None


def _action_chain(receipt, context):
    """A's broken_chain anchors; upstream order puts them before broker_spoof."""
    action = receipt["action"]
    decisions = context.get("decision_receipts")
    if decisions is not None and action["decision_receipt_id"] not in decisions:
        return "broken_chain", "action.decision_receipt_id"
    leases = context.get("lease_receipts")
    lease_id = action["lease_receipt_id"]
    if leases is not None and lease_id is not None and lease_id not in leases:
        return "broken_chain", "action.lease_receipt_id"
    return None


def _action_rules(receipt, context):
    action = receipt["action"]
    leases = context.get("lease_receipts")
    lease_id = action["lease_receipt_id"]
    if leases is not None and lease_id is not None:
        anchor = leases[lease_id]
        if not _is_count(anchor):
            return "schema", "context.lease_receipts"
        if action["fencing_token"] <= anchor:
            return "stale_fencing_token", "action.fencing_token"
    return None


def lease_fingerprint(lease):
    body = {key: lease[key] for key in (
        "lease_id", "scope", "fencing_token", "generation", "ttl_seconds", "acquired_at")}
    text = json.dumps(body, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    return "sha256:" + hashlib.sha256(text.encode("utf-8")).hexdigest()


# ---- Consumer matrix ------------------------------------------------------------


def load_fixtures():
    spec = importlib.util.spec_from_file_location("agentos_contract_consumer_fixtures", HERE / "fixtures.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def run_matrix(engine=None):
    """Verify every consumer fixture; return rows {grid, name, expect, actual, reason}."""
    engine = engine or SchemaEngine.vendored()
    fixtures = load_fixtures()
    rows = []
    for case in fixtures.CASES:
        context = fixtures.context(**case["context"])
        actual, reason = verify(case["receipt"], context, engine)
        rows.append({"grid": GRIDS[case["contract"]], "name": case["name"], "expect": case["expect"],
                     "actual": actual, "reason": reason})
    return rows


# ---- Upstream frozen-checkout re-check ------------------------------------------


def read_head(root):
    result = subprocess.run(
        ["git", "--no-optional-locks", "-C", str(root), "rev-parse", "HEAD"],
        capture_output=True, text=True,
    )
    return result.stdout.strip() if result.returncode == 0 else None


def sha256_file(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def check_contract(root, contract, pins=MANIFEST_SHA256):
    """Return (problems, listed) for one contract package under `root`."""
    problems = []
    manifest_path = root / "docs" / "contracts" / contract / "manifest.json"
    if not manifest_path.is_file():
        return [f"{contract}: manifest.json missing"], {}
    digest = sha256_file(manifest_path)
    if digest != pins[contract]:
        problems.append(f"{contract}: manifest.json sha256 {digest} != pin {pins[contract]}")
    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    except (ValueError, UnicodeDecodeError):
        return problems + [f"{contract}: manifest.json is not valid JSON"], {}
    for key, expected in (("schema", MANIFEST_SCHEMA), ("contract", contract), ("algorithm", "sha256")):
        if manifest.get(key) != expected:
            problems.append(f"{contract}: manifest {key} is {manifest.get(key)!r}, expected {expected!r}")
    listed = {}
    for entry in manifest.get("files", []):
        relative = entry.get("path")
        path = root / relative if isinstance(relative, str) else None
        if path is None or not path.resolve().is_relative_to((root / "docs" / "contracts").resolve()):
            problems.append(f"{contract}: listed path outside docs/contracts: {relative!r}")
            continue
        actual = "sha256:" + sha256_file(path) if path.is_file() else None
        if actual != entry.get("sha256"):
            problems.append(f"{contract}: {relative} sha256 {actual} != manifest {entry.get('sha256')}")
        listed[relative] = actual
    for path in sorted((root / "docs" / "contracts" / contract).rglob("*")):
        if path.is_file() and path != manifest_path and path.relative_to(root).as_posix() not in listed:
            problems.append(f"{contract}: file not listed in manifest: {path.relative_to(root).as_posix()}")
    return problems, listed


def check_upstream(root, head=UPSTREAM_HEAD, pins=MANIFEST_SHA256, engine=None):
    """Re-check a frozen upstream checkout read-only; return a JSON-serialisable report."""
    root = Path(root)
    report = {"upstream_head": read_head(root), "expected_head": head, "problems": [], "contracts": {},
              "replay": {}}
    if report["upstream_head"] != head:
        report["problems"].append(f"HEAD {report['upstream_head']} != expected {head}")
    engine = engine or SchemaEngine.vendored()
    common_digests = []
    for contract in CONTRACTS:
        problems, listed = check_contract(root, contract, pins)
        report["problems"] += problems
        report["contracts"][contract] = {"files": len(listed), "problems": problems}
        common_digests.append((listed.get(COMMON_SCHEMA), listed.get(COMMON_DOC)))
    if len(set(common_digests)) != 1:
        report["problems"].append("common correlation files carry different digests across the three manifests")
    if any(digest is None for pair in common_digests for digest in pair):
        report["problems"].append("common correlation files missing from one or more manifests")
    for relative, (local, digest) in VENDORED.items():
        upstream_path = root / relative
        actual = sha256_file(upstream_path) if upstream_path.is_file() else None
        if actual != digest:
            report["problems"].append(f"{relative}: upstream sha256 {actual} != vendored pin {digest}")
    for contract in CONTRACTS:
        index_path = root / "docs" / "contracts" / contract / "fixtures" / "index.json"
        if not index_path.is_file():
            report["problems"].append(f"{contract}: fixtures/index.json missing")
            continue
        index = json.loads(index_path.read_text(encoding="utf-8"))
        disagreements = []
        for case in index["cases"]:
            context = dict(index["context"])
            context.update(case.get("context", {}))
            receipt = json.loads((index_path.parent / case["file"]).read_text(encoding="utf-8"))
            actual, reason = verify(receipt, context, engine)
            if actual != case["expect"]:
                disagreements.append({"file": case["file"], "expect": case["expect"], "actual": actual,
                                      "reason": reason})
        report["replay"][contract] = {"cases": len(index["cases"]), "disagreements": disagreements}
        report["problems"] += [f"{contract}: {item['file']} expected {item['expect']}, got {item['actual']}"
                               for item in disagreements]
    return report


# ---- CLI ------------------------------------------------------------------------


def _print_matrix(rows):
    passed = sum(1 for row in rows if row["actual"] == row["expect"])
    print(f"consumer matrix: {passed}/{len(rows)} cases agree with expectation")
    for grid in "DLA":
        grid_rows = [row for row in rows if row["grid"] == grid]
        accepted = [row["name"] for row in grid_rows if row["expect"] == ACCEPT]
        rejected = [(row["name"], row["expect"]) for row in grid_rows if row["expect"] != ACCEPT]
        print(f"[{grid}] accept {len(accepted)}: " + ", ".join(accepted))
        for name, code in rejected:
            print(f"[{grid}] reject {name} -> {code}")
    for row in rows:
        if row["actual"] != row["expect"]:
            print(f"MISMATCH [{row['grid']}] {row['name']}: expected {row['expect']}, got {row['actual']}"
                  f" ({row['reason']})")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--upstream", metavar="DIR", help="frozen AgentOS checkout to re-check read-only")
    parser.add_argument("--json", action="store_true", help="print a JSON report instead of text")
    args = parser.parse_args()
    try:
        rows = run_matrix()
        report = {"matrix": rows, "matrix_passed": sum(1 for row in rows if row["actual"] == row["expect"]),
                  "matrix_total": len(rows)}
        if args.upstream:
            report["upstream"] = check_upstream(args.upstream)
        failed = report["matrix_passed"] != report["matrix_total"] or bool(
            report.get("upstream", {}).get("problems"))
    except (OSError, ValueError, KeyError, TypeError) as error:
        if args.json:
            print(json.dumps({"error": str(error)}))
        else:
            print(f"ERROR: {error}")
        return 1
    if args.json:
        print(json.dumps(report, indent=2, ensure_ascii=False))
    else:
        _print_matrix(rows)
        if args.upstream:
            upstream = report["upstream"]
            print(f"upstream HEAD: {upstream['upstream_head']} (expected {upstream['expected_head']})")
            for contract, summary in upstream["contracts"].items():
                print(f"{contract}: {summary['files']} manifest files checked, "
                      f"{len(summary['problems'])} problems")
            for contract, summary in upstream["replay"].items():
                print(f"{contract}: {summary['cases']} upstream fixtures replayed, "
                      f"{len(summary['disagreements'])} disagreements")
            for problem in upstream["problems"]:
                print(f"PROBLEM: {problem}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
