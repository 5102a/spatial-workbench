"""H1 mavenLocal Aether SDK preflight gate compatible with python3 -I -B."""

import argparse
from datetime import datetime, timezone
import importlib.util
import json
from pathlib import Path
import sys


def _load_gate_module():
    """Load sibling tools/check_contract_gate.py explicitly under python3 -I -B."""
    gate_path = Path(__file__).resolve().with_name("check_contract_gate.py")
    if gate_path.is_symlink():
        raise ImportError(f"refusing to load symlinked sibling gate module: {gate_path}")
    if not gate_path.is_file():
        raise FileNotFoundError(f"missing sibling gate module: {gate_path}")
    spec = importlib.util.spec_from_file_location("_contract_gate_sibling", gate_path)
    if spec is None or spec.loader is None:
        raise ImportError(f"cannot create module spec for {gate_path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


_GATE = _load_gate_module()


def load_validated_h1_config(
    allowlist_path: Path, eval_date, *, base_allowlist_path=None, base_state_path=None
):
    _, _, h1_parsed, _ = _GATE.load_and_validate_allowlist(
        allowlist_path,
        eval_date,
        base_allowlist_path=base_allowlist_path,
        base_state_path=base_state_path,
    )
    return h1_parsed


def evaluate_h1_preflight(
    sdk_dir: Path,
    allowlist_path: Path,
    *,
    base_allowlist_path=None,
    base_state_path=None,
    _today_utc_for_test=None,
):
    eval_date = (
        _today_utc_for_test
        if _today_utc_for_test is not None
        else datetime.now(timezone.utc).date()
    )
    try:
        h1_cfg = load_validated_h1_config(
            allowlist_path,
            eval_date,
            base_allowlist_path=base_allowlist_path,
            base_state_path=base_state_path,
        )
    except _GATE.AllowlistError as err:
        return {
            "verdict": "FAIL_ALLOWLIST_INVALID",
            "preflight_status": "invalid",
            "semantic_exit_code": _GATE.EXIT_ALLOWLIST_INVALID,
            "ci_exit_code": _GATE.EXIT_ALLOWLIST_INVALID,
            "gradle_executed": False,
            "apk_verified": False,
            "coordinate": _GATE.PINNED_H1_COORDINATE,
            "eval_date_utc": eval_date.isoformat(),
            "escalation_required": False,
            "error": str(err),
        }

    pom = sdk_dir / "aether-client-sdk-0.8.4.pom"
    aar = sdk_dir / "aether-client-sdk-0.8.4.aar"
    jar = sdk_dir / "aether-client-sdk-0.8.4.jar"
    has_dir = sdk_dir.is_dir()
    has_pom = _GATE.is_nonempty_file(pom)
    has_archive = _GATE.is_nonempty_file(aar) or _GATE.is_nonempty_file(jar)
    sdk_ready = has_dir and has_pom and has_archive

    if sdk_ready:
        if h1_cfg is not None and h1_cfg["mode"] == "blocked_by_upstream":
            return {
                "verdict": "H1_ALLOWLIST_STALE",
                "preflight_status": "stale",
                "semantic_exit_code": _GATE.EXIT_STALE_ALLOWLIST,
                "ci_exit_code": _GATE.EXIT_STALE_ALLOWLIST,
                "gradle_executed": False,
                "apk_verified": False,
                "coordinate": _GATE.PINNED_H1_COORDINATE,
                "eval_date_utc": eval_date.isoformat(),
                "escalation_required": False,
                "error": (
                    "Pinned SDK artifacts are present; remove h1PreflightBlocker "
                    "waiver to enforce Gradle."
                ),
            }
        return {
            "verdict": "READY",
            "preflight_status": "ready",
            "semantic_exit_code": _GATE.EXIT_PASSED,
            "ci_exit_code": _GATE.EXIT_PASSED,
            "gradle_executed": None,
            "apk_verified": None,
            "coordinate": _GATE.PINNED_H1_COORDINATE,
            "eval_date_utc": eval_date.isoformat(),
            "escalation_required": False,
        }

    missing_parts = [
        name
        for name, ok in (
            ("dir", has_dir),
            ("non-empty .pom", has_pom),
            ("non-empty .aar/.jar", has_archive),
        )
        if not ok
    ]
    if h1_cfg is None:
        return {
            "verdict": "H1_UPSTREAM_MISSING",
            "preflight_status": "missing",
            "semantic_exit_code": _GATE.EXIT_REGRESSION,
            "ci_exit_code": _GATE.EXIT_REGRESSION,
            "gradle_executed": False,
            "apk_verified": False,
            "coordinate": _GATE.PINNED_H1_COORDINATE,
            "eval_date_utc": eval_date.isoformat(),
            "escalation_required": False,
            "missing": missing_parts,
        }

    expires_date = h1_cfg["_expires_date"]
    if eval_date > expires_date:
        return {
            "verdict": "H1_EXPIRED_ESCALATE_CHIEF",
            "preflight_status": "expired",
            "semantic_exit_code": _GATE.EXIT_EXPIRED,
            "ci_exit_code": _GATE.EXIT_EXPIRED,
            "gradle_executed": False,
            "apk_verified": False,
            "coordinate": _GATE.PINNED_H1_COORDINATE,
            "eval_date_utc": eval_date.isoformat(),
            "expiresOn": h1_cfg["expiresOn"],
            "overdueDays": (eval_date - expires_date).days,
            "trackingItem": h1_cfg["trackingItem"],
            "escalationTarget": h1_cfg["escalationTarget"],
            "escalation_required": True,
            "missing": missing_parts,
        }

    if h1_cfg["mode"] == "keep_fail":
        return {
            "verdict": "H1_UPSTREAM_MISSING",
            "preflight_status": "missing",
            "semantic_exit_code": _GATE.EXIT_REGRESSION,
            "ci_exit_code": _GATE.EXIT_REGRESSION,
            "gradle_executed": False,
            "apk_verified": False,
            "coordinate": _GATE.PINNED_H1_COORDINATE,
            "eval_date_utc": eval_date.isoformat(),
            "expiresOn": h1_cfg["expiresOn"],
            "daysRemaining": (expires_date - eval_date).days,
            "trackingItem": h1_cfg["trackingItem"],
            "escalation_required": False,
            "missing": missing_parts,
        }

    return {
        "verdict": "H1_BLOCKED_BY_UPSTREAM",
        "preflight_status": "blocked_by_upstream",
        "semantic_exit_code": _GATE.EXIT_H1_BLOCKED,
        "ci_exit_code": 0,
        "gradle_executed": False,
        "apk_verified": False,
        "coordinate": _GATE.PINNED_H1_COORDINATE,
        "eval_date_utc": eval_date.isoformat(),
        "expiresOn": h1_cfg["expiresOn"],
        "daysRemaining": (expires_date - eval_date).days,
        "trackingItem": h1_cfg["trackingItem"],
        "escalation_required": False,
        "missing": missing_parts,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description="H1 mavenLocal Aether SDK preflight gate.")
    parser.add_argument("--sdk-dir", type=Path, required=True)
    parser.add_argument("--allowlist", type=Path, required=True)
    parser.add_argument("--base-allowlist", type=Path, default=None)
    parser.add_argument("--base-state", type=Path, default=None)
    parser.add_argument("--status-out", type=Path, required=True)
    parser.add_argument("--github-output", type=Path, default=None)
    args = parser.parse_args(argv)

    result = evaluate_h1_preflight(
        args.sdk_dir,
        args.allowlist,
        base_allowlist_path=args.base_allowlist,
        base_state_path=args.base_state,
    )
    payload = json.dumps(result, ensure_ascii=False, indent=2) + "\n"
    print(payload, end="")
    days_remaining = result.get("daysRemaining")
    soon = "[EXPIRY SOON: <=2d] " if days_remaining is not None and days_remaining <= 2 else ""
    if result["verdict"] == "H1_BLOCKED_BY_UPSTREAM":
        print(
            f"::warning::{soon}H1 BLOCKED_BY_UPSTREAM — Gradle NOT executed, "
            f"APK NOT verified; expires {result['expiresOn']} ({result['trackingItem']})"
        )
    elif result["escalation_required"]:
        print(
            f"::error::[ESCALATE TO {result['escalationTarget']}] H1_EXPIRED "
            f"(overdueDays={result['overdueDays']}, trackingItem={result['trackingItem']})"
        )
    elif result["ci_exit_code"] != 0:
        print(
            f"::error::{soon}{result['verdict']}: "
            f"{result.get('error') or result.get('missing')}"
        )

    try:
        _GATE.write_text_atomic(args.status_out, payload)
        if args.github_output is not None:
            with args.github_output.open("a", encoding="utf-8") as fh:
                fh.write(f"preflight_status={result['preflight_status']}\n")
                fh.write(f"semantic_exit_code={result['semantic_exit_code']}\n")
    except OSError as err:
        print(f"::error::failed to write H1 preflight outputs: {err}", file=sys.stderr)
        return _GATE.EXIT_CHECKER_ERROR
    return result["ci_exit_code"]


if __name__ == "__main__":
    sys.exit(main())
