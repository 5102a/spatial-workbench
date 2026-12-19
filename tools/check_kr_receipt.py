"""Validate a KR3.1 P0 acceptance receipt without network access or writes."""

import argparse
from datetime import datetime
import hashlib
import ipaddress
import json
from pathlib import Path, PurePosixPath
import re
import sys

SCHEMA_VERSION = "kr31-receipt/v1"
SHA40 = re.compile(r"^[0-9a-f]{40}$")
SHA256 = re.compile(r"^[0-9a-f]{64}$")
REPO = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
BRANCH = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._/-]*$")
IDENTIFIER = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
SIGNATURE = re.compile(
    r"^(?:ed25519|ed25519-sha256|ecdsa|ecdsa-sha256|rsa|rsa-sha256|sigstore|cosign|gpg):"
    r"[A-Za-z0-9+/=_-]{16,}(?::sha256:[0-9a-f]{64})?$"
)
ALLOWED_RUNNERS = {"github-hosted", "local-isolated"}
ALLOWED_RESULTS = {"passed", "failed", "blocked", "not_run"}
ALLOWED_DECISIONS = {"CLEAN", "FINDINGS", "INCOMPLETE"}
ALLOWED_CONCLUSIONS = {"accepted", "rejected", "blocked", "unverified"}
ALLOWED_PROVENANCE = {"automated-capture", "reviewer-generated"}
ALLOWED_DEVICE_KEYS = {
    "model", "os", "android_api", "api", "pico_os", "abi", "alias", "device_alias",
}
SENSITIVE_KEY_EXACT = {
    "token", "access_token", "refresh_token", "auth_token", "id_token",
    "api_key", "apikey", "secret", "client_secret", "password", "passwd", "pwd",
    "cookie", "cookies", "set_cookie", "authorization", "proxy_authorization",
    "private_key", "credential", "credentials", "serial", "serial_number",
    "device_serial", "hardware_serial", "imei", "meid", "sn", "mac",
    "mac_address", "ip", "ip_address", "public_ip", "email", "phone",
}
SENSITIVE_KEY_SEGMENTS = {
    "token", "cookie", "cookies", "password", "passwd", "pwd", "authorization",
    "secret", "serial", "imei", "meid", "credential", "credentials", "email", "phone",
}
FORBIDDEN_MARKER_KEYS = {
    "manual", "manual_pass", "manual_passed", "manual_pass_marker", "hand_filled",
    "handwritten", "fabricated", "forged", "fake", "fake_pass", "mock_pass",
    "synthetic_pass", "force_pass", "override_pass", "skip_verification",
    "trusted_override", "self_attested", "claimed_pass", "assumed_pass",
}
FORBIDDEN_MARKER_FRAGMENTS = (
    "manual_pass", "hand_filled", "handwritten", "fabricated", "forged",
    "fake_pass", "mock_pass", "synthetic_pass", "force_pass", "override_pass",
    "skip_verification", "self_attested", "claimed_pass", "assumed_pass",
)
PLACEHOLDER_SIGNATURES = {
    "unsigned", "none", "null", "n/a", "na", "todo", "tbd", "placeholder",
    "manual", "self", "unsigned-review", "not-signed", "ed25519:base64...",
    "ed25519:base64", "signature", "sig",
}
SHELLS = {
    "sh", "bash", "zsh", "dash", "ksh", "fish", "cmd", "cmd.exe",
    "powershell", "powershell.exe", "pwsh", "pwsh.exe",
}
SHELL_FLAGS = {"-c", "/c", "-command", "-encodedcommand", "-enc"}
SUPPRESSION = re.compile(
    r"@(?:Ignore|Disabled|Suppress(?:Warnings)?|unittest\.skip\w*)\b"
    r"|\bpytest\.mark\.skip(?:if)?\b|\bself\.skipTest\b"
    r"|\|\|\s*(?:true\b|:(?:\s|$))|continue-on-error\s*:\s*true\b"
    r"|(?:^|\s)--skip(?:-tests)?\b|\bskipTests\b|\bignoreFailures\b",
    re.IGNORECASE,
)
MANUAL_MARKER = re.compile(
    r"(?i)(?<![a-z0-9])(?:manual[-_ ]?pass(?:ed)?|hand[-_ ]?filled|handwritten|"
    r"fabricated|forged|fake[-_ ]?pass|mock[-_ ]?pass|synthetic[-_ ]?pass|"
    r"force[-_ ]?pass|override[-_ ]?pass|skip[-_ ]?verification|"
    r"self[-_ ]?attested|claimed[-_ ]?pass|assumed[-_ ]?pass)(?![a-z0-9])"
    r"|手填通过|人工填通过|手工通过|伪造通过|伪造标记|假通过"
)
PRIVATE_KEY = re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----")
GITHUB_TOKEN = re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\b")
OPENAI_KEY = re.compile(r"\bsk-(?:proj-)?[A-Za-z0-9_-]{20,}\b")
AWS_KEY = re.compile(r"\bAKIA[0-9A-Z]{16}\b")
SLACK_TOKEN = re.compile(r"\bxox[baprs]-[A-Za-z0-9-]{10,}\b")
JWT = re.compile(r"\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b")
AUTH_HEADER = re.compile(
    r"(?i)\b(?:authorization|proxy-authorization|cookie|set-cookie)\s*:\s*\S+"
)
BEARER = re.compile(r"(?i)\b(?:bearer|basic)\s+[A-Za-z0-9._~+/=-]{12,}")
ASSIGNMENT = re.compile(
    r"(?i)(?<![a-z0-9])(?:[a-z0-9_-]*(?:password|passwd|pwd|token|secret|cookie)"
    r"|api[_-]?key|authorization)\s*[:=]\s*[\"']?[^\s\"',;&]{4,}"
)
URL_CREDENTIALS = re.compile(r"(?i)\b[a-z][a-z0-9+.-]*://[^/\s:@]+:[^/\s@]+@")
PERSONAL_PATH = re.compile(
    r"(?i)(?:[A-Za-z]:[\\/]Users[\\/][^\\/\s]+|/(?:Users|home)/[^/\s]+)"
)
SERIAL_ASSIGNMENT = re.compile(
    r"(?i)\b(?:serial(?:[_-]?number)?|device[_-]?serial|sn|imei|meid)"
    r"\s*[:=]\s*[\"']?[A-Za-z0-9-]{4,}"
)
SERIAL_LABEL = re.compile(r"(?i)\b(?:s/n|sn)\s*[:#]?\s*[A-Z0-9-]{8,}\b")
IMEI_NUMBER = re.compile(r"(?<!\d)\d{14,15}(?!\d)")
MAC_ADDRESS = re.compile(r"(?i)\b(?:[0-9a-f]{2}:){5}[0-9a-f]{2}\b")
IPV4_CANDIDATE = re.compile(r"(?<![\d.])(?:\d{1,3}\.){3}\d{1,3}(?![\d.])")
IPV6_CANDIDATE = re.compile(
    r"(?<![0-9A-Fa-f:])(?:[0-9A-Fa-f]{1,4}:){2,7}[0-9A-Fa-f]{0,4}(?![0-9A-Fa-f:])"
)
REQUIRED_TOP_LEVEL = (
    "schema_version", "requirement", "candidate", "environment", "commands",
    "tests", "artifacts", "device_runs", "models", "tracing",
    "independent_review", "conclusion", "integrity",
)
REQUIRED_REQUIREMENT = (
    "id", "title", "p0_scope", "out_of_scope", "owner", "reviewer",
)
REQUIRED_CANDIDATE = (
    "repo", "base_sha", "head_sha", "tree_sha", "branch", "pr_number",
    "generated_at",
)
REQUIRED_ENVIRONMENT = (
    "runner", "os", "jdk", "android_sdk", "pico_sdk", "abi", "device",
)
REQUIRED_COMMAND = (
    "cwd", "argv", "exit_code", "duration_ms", "started_at", "finished_at",
    "stdout_sha256", "stderr_sha256", "raw_log_path", "result",
)
REQUIRED_TESTS = (
    "total", "passed", "failed", "skipped", "errors", "flaky_first_attempt",
    "suites",
)
REQUIRED_ARTIFACT = ("kind", "path", "size_bytes", "sha256", "commit_sha")
REQUIRED_DEVICE_RUN = (
    "device_alias", "model", "pico_os", "android_api", "abi",
    "build_fingerprint", "app_version_code", "install_result", "launch_result",
    "test_case", "result", "evidence_paths", "evidence_hashes",
)
REQUIRED_MODELS = ("configured", "runtime")
REQUIRED_CONFIGURED = ("provider", "model", "effort", "config_path_redacted")
REQUIRED_RUNTIME = (
    "reported_provider", "reported_model", "reported_effort", "evidence_sha256",
    "observed_at",
)
REQUIRED_REVIEW = (
    "reviewer", "role", "reviewed_head_sha", "reviewed_base_sha",
    "reviewed_tree_sha", "decision", "complete", "report_path",
    "report_sha256", "signature", "signed_at",
)
REQUIRED_CONCLUSION = ("status", "blocking_items", "unverified_items", "waivers")
REQUIRED_INTEGRITY = ("receipt_sha256", "raw_inputs_sha256", "provenance")


def add_error(errors, field, reason):
    message = f"{field}: {reason}"
    if message not in errors:
        errors.append(message)


def field_path(parts):
    text = ""
    for part in parts:
        if isinstance(part, int):
            text += f"[{part}]"
        else:
            text += ("." if text else "") + str(part)
    return text or "$"


def is_integer(value):
    return type(value) is int


def is_nonempty_string(value):
    return isinstance(value, str) and bool(value.strip())


def require_object(container, key, path, errors):
    if key not in container:
        add_error(errors, f"{path}.{key}", "missing required field")
        return None
    value = container[key]
    if not isinstance(value, dict):
        add_error(errors, f"{path}.{key}", "expected an object")
        return None
    return value


def require_list(container, key, path, errors):
    if key not in container:
        add_error(errors, f"{path}.{key}", "missing required field")
        return None
    value = container[key]
    if not isinstance(value, list):
        add_error(errors, f"{path}.{key}", "expected an array")
        return None
    return value


def require_string(container, key, path, errors):
    field = f"{path}.{key}"
    if key not in container:
        add_error(errors, field, "missing required field")
        return None
    value = container[key]
    if not is_nonempty_string(value):
        add_error(errors, field, "expected a non-empty string")
        return None
    return value


def require_integer(container, key, path, errors, minimum=0):
    field = f"{path}.{key}"
    if key not in container:
        add_error(errors, field, "missing required field")
        return None
    value = container[key]
    if not is_integer(value) or value < minimum:
        add_error(errors, field, f"expected an integer >= {minimum}")
        return None
    return value


def validate_sha(container, key, path, errors, length=40):
    field = f"{path}.{key}"
    if key not in container:
        add_error(errors, field, "missing required field")
        return None
    value = container[key]
    pattern = SHA40 if length == 40 else SHA256
    if not isinstance(value, str) or not pattern.fullmatch(value):
        add_error(
            errors,
            field,
            f"expected {length} lowercase hexadecimal characters",
        )
        return None
    return value


def validate_enum(container, key, path, errors, allowed, label="value"):
    field = f"{path}.{key}"
    if key not in container:
        add_error(errors, field, "missing required field")
        return None
    value = container[key]
    if not isinstance(value, str) or value not in allowed:
        expected = ", ".join(sorted(allowed))
        add_error(errors, field, f"expected one of {expected}")
        return None
    return value


def validate_iso8601(container, key, path, errors):
    field = f"{path}.{key}"
    if key not in container:
        add_error(errors, field, "missing required field")
        return None
    value = container[key]
    if not isinstance(value, str) or not value.strip():
        add_error(errors, field, "expected an ISO-8601 timestamp with timezone")
        return None
    candidate = value[:-1] + "+00:00" if value.endswith("Z") else value
    try:
        parsed = datetime.fromisoformat(candidate)
    except ValueError:
        add_error(errors, field, "expected an ISO-8601 timestamp with timezone")
        return None
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        add_error(errors, field, "timezone is required")
        return None
    return parsed


def validate_relative_path(value, field, errors, allow_dot=False):
    if not is_nonempty_string(value):
        add_error(errors, field, "missing relative evidence path")
        return False
    if "\x00" in value or "\\" in value or value.startswith("~"):
        add_error(errors, field, "expected a POSIX-style relative path")
        return False
    if re.match(r"^[A-Za-z]:", value):
        add_error(errors, field, "expected a relative path, not a drive path")
        return False
    path = PurePosixPath(value)
    if path.is_absolute() or any(part == ".." for part in path.parts):
        add_error(errors, field, "path must stay within the evidence root")
        return False
    if not allow_dot and (value in {".", "./"} or not path.parts):
        add_error(errors, field, "expected a file path, not the root directory")
        return False
    return True


def normalize_key(key):
    return re.sub(r"[^a-z0-9]+", "_", key.lower()).strip("_")


def is_sensitive_key(normalized):
    if normalized in SENSITIVE_KEY_EXACT:
        return True
    if "private_key" in normalized:
        return True
    return any(part in SENSITIVE_KEY_SEGMENTS for part in normalized.split("_"))


def is_forbidden_marker_key(normalized):
    if normalized in FORBIDDEN_MARKER_KEYS:
        return True
    return any(fragment in normalized for fragment in FORBIDDEN_MARKER_FRAGMENTS)


def has_public_ip(value):
    for match in IPV4_CANDIDATE.finditer(value):
        try:
            address = ipaddress.ip_address(match.group(0))
        except ValueError:
            continue
        if address.is_global:
            return True
    for match in IPV6_CANDIDATE.finditer(value):
        try:
            address = ipaddress.ip_address(match.group(0))
        except ValueError:
            continue
        if address.is_global:
            return True
    return False


def looks_like_serial(value):
    return bool(
        isinstance(value, str)
        and re.fullmatch(r"[A-Za-z0-9]{10,}", value)
        and any(ch.isdigit() for ch in value)
        and any(ch.isalpha() for ch in value)
    )


def check_string_value(value, field, errors):
    if SUPPRESSION.search(value):
        add_error(errors, field, "contains a test suppression marker")
    if MANUAL_MARKER.search(value):
        add_error(errors, field, "contains a manual-pass or fabricated marker")
    if (
        PRIVATE_KEY.search(value)
        or GITHUB_TOKEN.search(value)
        or OPENAI_KEY.search(value)
        or AWS_KEY.search(value)
        or SLACK_TOKEN.search(value)
        or JWT.search(value)
        or AUTH_HEADER.search(value)
        or BEARER.search(value)
        or ASSIGNMENT.search(value)
        or URL_CREDENTIALS.search(value)
    ):
        add_error(errors, field, "contains plaintext credentials or sensitive data")
    if PERSONAL_PATH.search(value):
        add_error(errors, field, "contains a sensitive personal filesystem path")
    if has_public_ip(value):
        add_error(errors, field, "contains a sensitive public IP address")
    if SERIAL_ASSIGNMENT.search(value):
        add_error(errors, field, "contains a sensitive device serial identifier")
    elif SERIAL_LABEL.search(value) or IMEI_NUMBER.search(value) or MAC_ADDRESS.search(value):
        add_error(errors, field, "contains a sensitive device serial or hardware identifier")


def scan_sensitive_and_markers(value, path, errors):
    if isinstance(value, dict):
        for key, item in value.items():
            child = path + [key]
            if isinstance(key, str):
                normalized = normalize_key(key)
                if is_sensitive_key(normalized):
                    add_error(errors, field_path(child), "sensitive field name is not allowed")
                if is_forbidden_marker_key(normalized):
                    add_error(errors, field_path(child), "manual or fabricated marker is not allowed")
            scan_sensitive_and_markers(item, child, errors)
    elif isinstance(value, list):
        for index, item in enumerate(value):
            scan_sensitive_and_markers(item, path + [index], errors)
    elif isinstance(value, str):
        check_string_value(value, field_path(path), errors)


def validate_requirement(data, errors):
    requirement = require_object(data, "requirement", "$", errors)
    if requirement is None:
        return None
    for key in REQUIRED_REQUIREMENT:
        require_string(requirement, key, "requirement", errors)
    identifier = requirement.get("id")
    if isinstance(identifier, str) and identifier.strip() and not IDENTIFIER.fullmatch(identifier):
        add_error(errors, "requirement.id", "expected a stable identifier without whitespace")
    owner = requirement.get("owner")
    reviewer = requirement.get("reviewer")
    if (
        is_nonempty_string(owner)
        and is_nonempty_string(reviewer)
        and owner.strip() == reviewer.strip()
    ):
        add_error(errors, "requirement.reviewer", "must differ from requirement.owner")
    return requirement


def validate_candidate(data, errors):
    candidate = require_object(data, "candidate", "$", errors)
    if candidate is None:
        return None
    for key in REQUIRED_CANDIDATE:
        if key not in candidate:
            add_error(errors, f"candidate.{key}", "missing required field")
    repo = candidate.get("repo")
    if "repo" in candidate and (not isinstance(repo, str) or not REPO.fullmatch(repo)):
        add_error(errors, "candidate.repo", "expected owner/repo without credentials or paths")
    for key in ("base_sha", "head_sha", "tree_sha"):
        validate_sha(candidate, key, "candidate", errors)
    branch = candidate.get("branch")
    if "branch" in candidate and (
        not isinstance(branch, str) or not BRANCH.fullmatch(branch)
    ):
        add_error(errors, "candidate.branch", "expected a branch name without whitespace")
    if "pr_number" in candidate:
        require_integer(candidate, "pr_number", "candidate", errors)
    if "generated_at" in candidate:
        validate_iso8601(candidate, "generated_at", "candidate", errors)
    return candidate


def validate_environment(data, errors):
    environment = require_object(data, "environment", "$", errors)
    if environment is None:
        return
    for key in REQUIRED_ENVIRONMENT:
        if key not in environment:
            add_error(errors, f"environment.{key}", "missing required field")
    validate_enum(environment, "runner", "environment", errors, ALLOWED_RUNNERS)
    for key in ("os", "jdk", "android_sdk", "pico_sdk", "abi"):
        if key in environment:
            require_string(environment, key, "environment", errors)
    device = environment.get("device")
    if device is None:
        return
    if not isinstance(device, dict):
        add_error(errors, "environment.device", "expected an object or null")
        return
    for key, value in device.items():
        field = f"environment.device.{key}"
        if key not in ALLOWED_DEVICE_KEYS:
            add_error(errors, field, "only model, OS, API, ABI and an anonymous alias are allowed")
            continue
        if key in {"model", "os", "pico_os", "abi", "alias", "device_alias"}:
            if not is_nonempty_string(value):
                add_error(errors, field, "expected a non-empty string")
            elif key in {"alias", "device_alias"} and looks_like_serial(value):
                add_error(errors, field, "must be an anonymous alias, not a device serial")
        elif key in {"android_api", "api"}:
            if not (
                (is_integer(value) and value >= 0)
                or (isinstance(value, str) and value.strip().isdigit())
            ):
                add_error(errors, field, "expected a non-negative API level")


def validate_argv(argv, field, errors):
    if not isinstance(argv, list):
        add_error(errors, field, "expected an array of command arguments")
        return
    if not argv:
        add_error(errors, field, "command argv must not be empty")
        return
    for index, item in enumerate(argv):
        if not is_nonempty_string(item):
            add_error(errors, f"{field}[{index}]", "expected a non-empty string argument")
    if is_nonempty_string(argv[0]):
        executable = Path(argv[0]).name.lower()
        if executable in SHELLS:
            for item in argv[1:]:
                if isinstance(item, str) and item.lower() in SHELL_FLAGS:
                    add_error(errors, field, "shell string concatenation is not allowed; pass argv directly")
                    break


def validate_command(command, index, errors):
    path = f"commands[{index}]"
    if not isinstance(command, dict):
        add_error(errors, path, "expected an object")
        return
    for key in REQUIRED_COMMAND:
        if key not in command:
            add_error(errors, f"{path}.{key}", "missing required field")
    if "cwd" in command:
        validate_relative_path(command.get("cwd"), f"{path}.cwd", errors, allow_dot=True)
    if "argv" in command:
        validate_argv(command.get("argv"), f"{path}.argv", errors)
    exit_code = require_integer(command, "exit_code", path, errors, minimum=-255)
    require_integer(command, "duration_ms", path, errors, minimum=0)
    started = validate_iso8601(command, "started_at", path, errors) if "started_at" in command else None
    finished = validate_iso8601(command, "finished_at", path, errors) if "finished_at" in command else None
    if started is not None and finished is not None and finished < started:
        add_error(errors, f"{path}.finished_at", "must not precede started_at")
    for key in ("stdout_sha256", "stderr_sha256"):
        validate_sha(command, key, path, errors, length=64)
    if "raw_log_path" in command:
        validate_relative_path(command.get("raw_log_path"), f"{path}.raw_log_path", errors)
    result = validate_enum(command, "result", path, errors, ALLOWED_RESULTS)
    if result == "passed" and exit_code not in (None, 0):
        add_error(errors, f"{path}.result", "cannot be 'passed' when exit_code is non-zero")


def validate_commands(data, errors):
    commands = require_list(data, "commands", "$", errors)
    if commands is None:
        return []
    if not commands:
        add_error(errors, "commands", "must contain at least one executed command")
    for index, command in enumerate(commands):
        validate_command(command, index, errors)
    return commands


def validate_suite(suite, index, errors):
    path = f"tests.suites[{index}]"
    if not isinstance(suite, dict):
        add_error(errors, path, "expected an object")
        return
    for key in ("name", "file", "result"):
        if key not in suite:
            add_error(errors, f"{path}.{key}", "missing required field")
        elif not is_nonempty_string(suite[key]):
            add_error(errors, f"{path}.{key}", "expected a non-empty string")
    if "file" in suite:
        validate_relative_path(suite.get("file"), f"{path}.file", errors)
    cases_keys = [key for key in ("cases", "count", "test_count") if key in suite]
    if not cases_keys:
        add_error(errors, f"{path}.cases", "missing suite case count")
    for key in cases_keys:
        value = suite[key]
        if not is_integer(value) or value < 0:
            add_error(errors, f"{path}.{key}", "expected an integer >= 0")
    result = suite.get("result")
    if isinstance(result, str):
        if result.lower() in {"skipped", "ignored", "disabled", "suppressed"}:
            add_error(errors, f"{path}.result", "skipped or suppressed suites are not allowed")
        elif result not in ALLOWED_RESULTS:
            add_error(errors, f"{path}.result", "expected passed, failed, blocked or not_run")


def validate_tests(data, errors):
    tests = require_object(data, "tests", "$", errors)
    if tests is None:
        return None
    counts = {}
    for key in REQUIRED_TESTS:
        if key == "suites":
            continue
        counts[key] = require_integer(tests, key, "tests", errors, minimum=0)
    if all(value is not None for value in counts.values()):
        expected = counts["passed"] + counts["failed"] + counts["errors"] + counts["skipped"]
        if counts["total"] != expected:
            add_error(
                errors,
                "tests.total",
                "must equal passed + failed + errors + skipped "
                f"({counts['total']} != {expected})",
            )
        if counts["flaky_first_attempt"] > counts["total"]:
            add_error(errors, "tests.flaky_first_attempt", "must not exceed tests.total")
    if counts.get("skipped", 0) not in (None, 0):
        add_error(errors, "tests.skipped", "must be 0 for a passing receipt")
    if counts.get("flaky_first_attempt", 0) not in (None, 0):
        add_error(
            errors,
            "tests.flaky_first_attempt",
            "must be 0; flaky first attempts must be separately recorded and fixed",
        )
    suites = require_list(tests, "suites", "tests", errors)
    if suites is not None:
        for index, suite in enumerate(suites):
            validate_suite(suite, index, errors)
    return tests


def validate_artifact(artifact, index, candidate, errors):
    path = f"artifacts[{index}]"
    if not isinstance(artifact, dict):
        add_error(errors, path, "expected an object")
        return
    for key in REQUIRED_ARTIFACT:
        if key not in artifact:
            add_error(errors, f"{path}.{key}", "missing required field")
    if "kind" in artifact and not is_nonempty_string(artifact.get("kind")):
        add_error(errors, f"{path}.kind", "expected a non-empty string")
    if "path" in artifact:
        validate_relative_path(artifact.get("path"), f"{path}.path", errors)
    if "size_bytes" in artifact:
        require_integer(artifact, "size_bytes", path, errors, minimum=0)
    sha = validate_sha(artifact, "sha256", path, errors, length=64) if "sha256" in artifact else None
    commit = validate_sha(artifact, "commit_sha", path, errors) if "commit_sha" in artifact else None
    if commit and candidate and candidate.get("head_sha") and commit != candidate["head_sha"]:
        add_error(errors, f"{path}.commit_sha", "must match candidate.head_sha")
    return sha


def validate_artifacts(data, candidate, errors):
    artifacts = require_list(data, "artifacts", "$", errors)
    if artifacts is None:
        return []
    if not artifacts:
        add_error(errors, "artifacts", "must contain at least one evidence artifact")
    for index, artifact in enumerate(artifacts):
        validate_artifact(artifact, index, candidate, errors)
    return artifacts


def validate_device_run(run, index, errors):
    path = f"device_runs[{index}]"
    if not isinstance(run, dict):
        add_error(errors, path, "expected an object")
        return
    for key in REQUIRED_DEVICE_RUN:
        if key not in run:
            add_error(errors, f"{path}.{key}", "missing required field")
    for key in ("device_alias", "model", "pico_os", "abi", "build_fingerprint", "test_case"):
        if key in run and not is_nonempty_string(run.get(key)):
            add_error(errors, f"{path}.{key}", "expected a non-empty string")
    alias = run.get("device_alias")
    if is_nonempty_string(alias) and looks_like_serial(alias):
        add_error(errors, f"{path}.device_alias", "must be an anonymous alias, not a device serial")
    for key in ("android_api", "app_version_code"):
        if key in run:
            value = run.get(key)
            if not (
                (is_integer(value) and value >= 0)
                or (isinstance(value, str) and value.strip().isdigit())
            ):
                add_error(errors, f"{path}.{key}", "expected a non-negative integer or digit string")
    for key in ("install_result", "launch_result"):
        if key in run:
            validate_enum(run, key, path, errors, ALLOWED_RESULTS)
    if "result" in run:
        validate_enum(run, "result", path, errors, ALLOWED_RESULTS)
    paths = run.get("evidence_paths")
    hashes = run.get("evidence_hashes")
    if "evidence_paths" in run:
        if not isinstance(paths, list) or not paths:
            add_error(errors, f"{path}.evidence_paths", "must be a non-empty array of paths")
        else:
            for item_index, item in enumerate(paths):
                validate_relative_path(item, f"{path}.evidence_paths[{item_index}]", errors)
    if "evidence_hashes" in run:
        if not isinstance(hashes, list) or not hashes:
            add_error(errors, f"{path}.evidence_hashes", "must be a non-empty array of SHA-256 hashes")
        else:
            for item_index, item in enumerate(hashes):
                if not isinstance(item, str) or not SHA256.fullmatch(item):
                    add_error(
                        errors,
                        f"{path}.evidence_hashes[{item_index}]",
                        "expected 64 lowercase hexadecimal characters",
                    )
    if isinstance(paths, list) and isinstance(hashes, list) and len(paths) != len(hashes):
        add_error(errors, f"{path}.evidence_hashes", "must align one-to-one with evidence_paths")


def validate_device_runs(data, errors):
    runs = require_list(data, "device_runs", "$", errors)
    if runs is None:
        return []
    for index, run in enumerate(runs):
        validate_device_run(run, index, errors)
    return runs


def validate_models(data, errors):
    models = require_object(data, "models", "$", errors)
    if models is None:
        return None
    for key in REQUIRED_MODELS:
        if key not in models:
            add_error(errors, f"models.{key}", "missing required field")
    configured = models.get("configured")
    if "configured" in models:
        if not isinstance(configured, dict):
            add_error(errors, "models.configured", "expected an object")
        else:
            for key in REQUIRED_CONFIGURED:
                require_string(configured, key, "models.configured", errors)
    runtime = models.get("runtime")
    if "runtime" in models:
        if runtime is None:
            add_error(
                errors,
                "models.runtime",
                "missing runtime model receipt; configured model cannot substitute",
            )
        elif not isinstance(runtime, dict):
            add_error(errors, "models.runtime", "expected an object")
        else:
            for key in REQUIRED_RUNTIME:
                if key == "evidence_sha256":
                    validate_sha(runtime, key, "models.runtime", errors, length=64)
                elif key == "observed_at":
                    validate_iso8601(runtime, key, "models.runtime", errors)
                else:
                    require_string(runtime, key, "models.runtime", errors)
    if isinstance(configured, dict) and isinstance(runtime, dict):
        for configured_key, runtime_key in (
            ("model", "reported_model"),
            ("effort", "reported_effort"),
        ):
            configured_value = configured.get(configured_key)
            runtime_value = runtime.get(runtime_key)
            if (
                is_nonempty_string(configured_value)
                and is_nonempty_string(runtime_value)
                and configured_value != runtime_value
            ):
                add_error(
                    errors,
                    f"models.runtime.{runtime_key}",
                    f"must match models.configured.{configured_key}",
                )
    return models


def validate_tracing(data, errors):
    tracing = require_object(data, "tracing", "$", errors)
    if tracing is None:
        return
    for key in ("aap_trace_id", "hub_trace_id", "pr_run_id", "run_attempt"):
        if key not in tracing:
            add_error(errors, f"tracing.{key}", "missing required field")
            continue
        value = tracing[key]
        if value is None:
            continue
        if key == "run_attempt":
            if not is_integer(value) or value <= 0:
                add_error(errors, f"tracing.{key}", "expected a positive integer or null")
        elif not is_nonempty_string(value) and not is_integer(value):
            add_error(errors, f"tracing.{key}", "expected a non-empty string, integer or null")


def validate_signature(container, path, errors):
    field = f"{path}.signature"
    if "signature" not in container:
        return
    value = container.get("signature")
    if not is_nonempty_string(value):
        add_error(errors, field, "missing independent review signature")
        return
    if value.strip().lower() in PLACEHOLDER_SIGNATURES or "..." in value:
        add_error(errors, field, "signature is a placeholder")
        return
    if not SIGNATURE.fullmatch(value):
        add_error(errors, field, "expected '<algorithm>:<signature>' with an Ed25519 or equivalent signature")
        return
    fingerprint = container.get("public_key_fingerprint")
    signature_fingerprint = re.search(r":sha256:([0-9a-f]{64})$", value)
    if signature_fingerprint is None and fingerprint is None:
        add_error(errors, field, "must include a public key fingerprint")
    if fingerprint is not None:
        if not isinstance(fingerprint, str) or not re.fullmatch(r"(?:sha256:)?[0-9a-f]{64}", fingerprint):
            add_error(
                errors,
                f"{path}.public_key_fingerprint",
                "expected sha256:<64 lowercase hex characters>",
            )


def validate_independent_review(data, candidate, requirement, errors):
    review = require_object(data, "independent_review", "$", errors)
    if review is None:
        return None
    for key in REQUIRED_REVIEW:
        if key not in review:
            add_error(errors, f"independent_review.{key}", "missing required field")
    for key in ("reviewer", "role"):
        if key in review:
            require_string(review, key, "independent_review", errors)
    reviewer = review.get("reviewer")
    owner = requirement.get("owner") if requirement else None
    if is_nonempty_string(reviewer) and is_nonempty_string(owner) and reviewer.strip() == owner.strip():
        add_error(errors, "independent_review.reviewer", "must differ from requirement.owner")
    for key in ("reviewed_head_sha", "reviewed_base_sha", "reviewed_tree_sha"):
        validate_sha(review, key, "independent_review", errors)
    if candidate:
        for review_key, candidate_key in (
            ("reviewed_head_sha", "head_sha"),
            ("reviewed_base_sha", "base_sha"),
            ("reviewed_tree_sha", "tree_sha"),
        ):
            if review.get(review_key) and candidate.get(candidate_key) and review[review_key] != candidate[candidate_key]:
                add_error(errors, f"independent_review.{review_key}", f"must match candidate.{candidate_key}")
    decision = validate_enum(review, "decision", "independent_review", errors, ALLOWED_DECISIONS)
    if decision in ALLOWED_DECISIONS and decision != "CLEAN":
        add_error(errors, "independent_review.decision", "must be CLEAN for a passing receipt")
    complete = review.get("complete")
    if "complete" in review and type(complete) is not bool:
        add_error(errors, "independent_review.complete", "expected a boolean")
    elif complete is False:
        add_error(errors, "independent_review.complete", "must be true for a passing receipt")
    if "report_path" in review:
        validate_relative_path(review.get("report_path"), "independent_review.report_path", errors)
    if "report_sha256" in review:
        validate_sha(review, "report_sha256", "independent_review", errors, length=64)
    validate_signature(review, "independent_review", errors)
    if "signed_at" in review:
        validate_iso8601(review, "signed_at", "independent_review", errors)
    return review


def validate_string_list(container, key, path, errors):
    field = f"{path}.{key}"
    if key not in container:
        return None
    value = container[key]
    if not isinstance(value, list):
        add_error(errors, field, "expected an array")
        return None
    for index, item in enumerate(value):
        if not is_nonempty_string(item):
            add_error(errors, f"{field}[{index}]", "expected a non-empty string")
    return value


def validate_waiver(waiver, index, errors):
    path = f"conclusion.waivers[{index}]"
    if not isinstance(waiver, dict):
        add_error(errors, path, "expected an object")
        return
    approver_key = "approver" if "approver" in waiver else "approved_by" if "approved_by" in waiver else None
    if approver_key is None or not is_nonempty_string(waiver.get(approver_key)):
        add_error(errors, f"{path}.approver", "waiver requires an approver")
    if not is_nonempty_string(waiver.get("reason")):
        add_error(errors, f"{path}.reason", "waiver requires a reason")
    expiry_key = "expires_at" if "expires_at" in waiver else "expiry" if "expiry" in waiver else "expires" if "expires" in waiver else None
    if expiry_key is None:
        add_error(errors, f"{path}.expires_at", "waiver requires an expiry timestamp")
    else:
        expiry = waiver.get(expiry_key)
        if not is_nonempty_string(expiry):
            add_error(errors, f"{path}.expires_at", "waiver requires an ISO-8601 expiry timestamp")
        else:
            probe = {expiry_key: expiry}
            validate_iso8601(probe, expiry_key, path, errors)


def validate_conclusion(data, errors):
    conclusion = require_object(data, "conclusion", "$", errors)
    if conclusion is None:
        return None
    for key in REQUIRED_CONCLUSION:
        if key not in conclusion:
            add_error(errors, f"conclusion.{key}", "missing required field")
    status = validate_enum(conclusion, "status", "conclusion", errors, ALLOWED_CONCLUSIONS)
    blocking = validate_string_list(conclusion, "blocking_items", "conclusion", errors)
    unverified = validate_string_list(conclusion, "unverified_items", "conclusion", errors)
    waivers = conclusion.get("waivers")
    if "waivers" in conclusion and not isinstance(waivers, list):
        add_error(errors, "conclusion.waivers", "expected an array")
        waivers = None
    if isinstance(waivers, list):
        for index, waiver in enumerate(waivers):
            validate_waiver(waiver, index, errors)
    if status is not None and status != "accepted":
        add_error(errors, "conclusion.status", "must be 'accepted' for a passing receipt")
    if status == "accepted":
        if blocking:
            add_error(errors, "conclusion.blocking_items", "must be empty for an accepted receipt")
        if unverified:
            add_error(errors, "conclusion.unverified_items", "must be empty for an accepted receipt")
    return conclusion


def validate_integrity(data, errors):
    integrity = require_object(data, "integrity", "$", errors)
    if integrity is None:
        return
    for key in REQUIRED_INTEGRITY:
        if key not in integrity:
            add_error(errors, f"integrity.{key}", "missing required field")
    if "receipt_sha256" in integrity:
        validate_sha(integrity, "receipt_sha256", "integrity", errors, length=64)
    raw_hashes = integrity.get("raw_inputs_sha256")
    if "raw_inputs_sha256" in integrity:
        if not isinstance(raw_hashes, list):
            add_error(errors, "integrity.raw_inputs_sha256", "expected an array of SHA-256 hashes")
        else:
            for index, value in enumerate(raw_hashes):
                if not isinstance(value, str) or not SHA256.fullmatch(value):
                    add_error(
                        errors,
                        f"integrity.raw_inputs_sha256[{index}]",
                        "expected 64 lowercase hexadecimal characters",
                    )
    provenance = integrity.get("provenance")
    if "provenance" in integrity:
        if provenance not in ALLOWED_PROVENANCE:
            if provenance == "manual-pass":
                add_error(errors, "integrity.provenance", "manual-pass is forbidden")
            else:
                add_error(
                    errors,
                    "integrity.provenance",
                    "expected automated-capture or reviewer-generated",
                )


def validate_accepted_cross_checks(data, errors):
    conclusion = data.get("conclusion")
    if not isinstance(conclusion, dict) or conclusion.get("status") != "accepted":
        return
    commands = data.get("commands")
    if isinstance(commands, list):
        for index, command in enumerate(commands):
            if not isinstance(command, dict):
                continue
            if command.get("result") != "passed":
                add_error(errors, f"commands[{index}].result", "must be 'passed' for an accepted receipt")
            if is_integer(command.get("exit_code")) and command["exit_code"] != 0:
                add_error(errors, f"commands[{index}].exit_code", "must be 0 for an accepted receipt")
    tests = data.get("tests")
    if isinstance(tests, dict):
        for key in ("failed", "errors", "skipped", "flaky_first_attempt"):
            value = tests.get(key)
            if is_integer(value) and value != 0:
                add_error(errors, f"tests.{key}", "must be 0 for an accepted receipt")
        suites = tests.get("suites")
        if isinstance(suites, list):
            for index, suite in enumerate(suites):
                if isinstance(suite, dict) and suite.get("result") != "passed":
                    add_error(
                        errors,
                        f"tests.suites[{index}].result",
                        "must be 'passed' for an accepted receipt",
                    )
    runs = data.get("device_runs")
    if isinstance(runs, list):
        for index, run in enumerate(runs):
            if not isinstance(run, dict):
                continue
            for key in ("install_result", "launch_result", "result"):
                if run.get(key) in ALLOWED_RESULTS and run.get(key) != "passed":
                    add_error(errors, f"device_runs[{index}].{key}", "must be 'passed' for an accepted receipt")


def verify_file(root, relative_path, field, errors, expected_sha=None, expected_size=None):
    if not validate_relative_path(relative_path, field, errors):
        return
    root_path = Path(root).resolve()
    target = (root_path / relative_path).resolve()
    try:
        target.relative_to(root_path)
    except ValueError:
        add_error(errors, field, "resolved path escapes the evidence root")
        return
    if not target.is_file():
        add_error(errors, field, "evidence file does not exist")
        return
    if expected_size is not None and target.stat().st_size != expected_size:
        add_error(errors, field, "size_bytes does not match file size")
    if expected_sha is not None:
        digest = hashlib.sha256()
        with target.open("rb") as handle:
            for chunk in iter(lambda: handle.read(1024 * 1024), b""):
                digest.update(chunk)
        if digest.hexdigest() != expected_sha:
            add_error(errors, field, "SHA-256 does not match file contents")


def verify_evidence_files(data, root, errors):
    commands = data.get("commands")
    if isinstance(commands, list):
        for index, command in enumerate(commands):
            if isinstance(command, dict) and is_nonempty_string(command.get("raw_log_path")):
                verify_file(
                    root,
                    command["raw_log_path"],
                    f"commands[{index}].raw_log_path",
                    errors,
                )
    artifacts = data.get("artifacts")
    if isinstance(artifacts, list):
        for index, artifact in enumerate(artifacts):
            if not isinstance(artifact, dict) or not is_nonempty_string(artifact.get("path")):
                continue
            expected_sha = artifact.get("sha256") if isinstance(artifact.get("sha256"), str) else None
            expected_size = artifact.get("size_bytes") if is_integer(artifact.get("size_bytes")) else None
            verify_file(
                root,
                artifact["path"],
                f"artifacts[{index}].path",
                errors,
                expected_sha=expected_sha,
                expected_size=expected_size,
            )
    review = data.get("independent_review")
    if isinstance(review, dict) and is_nonempty_string(review.get("report_path")):
        expected_sha = review.get("report_sha256") if isinstance(review.get("report_sha256"), str) else None
        verify_file(
            root,
            review["report_path"],
            "independent_review.report_path",
            errors,
            expected_sha=expected_sha,
        )
    runs = data.get("device_runs")
    if isinstance(runs, list):
        for index, run in enumerate(runs):
            if not isinstance(run, dict):
                continue
            paths = run.get("evidence_paths")
            hashes = run.get("evidence_hashes")
            if isinstance(paths, list) and isinstance(hashes, list):
                for item_index, (path, expected_sha) in enumerate(zip(paths, hashes)):
                    verify_file(
                        root,
                        path,
                        f"device_runs[{index}].evidence_paths[{item_index}]",
                        errors,
                        expected_sha=expected_sha if isinstance(expected_sha, str) else None,
                    )


def validate_receipt(data, check_files=False, root=None):
    errors = []
    if not isinstance(data, dict):
        return ["$: receipt must be a JSON object"]
    for key in REQUIRED_TOP_LEVEL:
        if key not in data:
            add_error(errors, f"$.{key}", "missing required field")
    if "schema_version" in data and data.get("schema_version") != SCHEMA_VERSION:
        add_error(errors, "schema_version", f"expected '{SCHEMA_VERSION}'")
    requirement = validate_requirement(data, errors)
    candidate = validate_candidate(data, errors)
    validate_environment(data, errors)
    validate_commands(data, errors)
    validate_tests(data, errors)
    validate_artifacts(data, candidate, errors)
    validate_device_runs(data, errors)
    validate_models(data, errors)
    validate_tracing(data, errors)
    validate_independent_review(data, candidate, requirement, errors)
    validate_conclusion(data, errors)
    validate_integrity(data, errors)
    validate_accepted_cross_checks(data, errors)
    scan_sensitive_and_markers(data, [], errors)
    if check_files:
        verify_evidence_files(data, root if root is not None else Path.cwd(), errors)
    return errors


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON field: {key}")
        result[key] = value
    return result


def reject_constant(value):
    raise ValueError(f"non-finite JSON number is not allowed: {value}")


def load_receipt(path):
    text = path.read_text(encoding="utf-8")
    return json.loads(text, object_pairs_hook=unique_object, parse_constant=reject_constant)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("receipt_pos", nargs="?", type=Path, metavar="RECEIPT")
    parser.add_argument("--receipt", dest="receipt_opt", type=Path, metavar="FILE")
    parser.add_argument("--json", action="store_true", dest="json_output")
    parser.add_argument("--check-files", action="store_true")
    parser.add_argument("--root", type=Path, help="base directory for --check-files")
    try:
        args = parser.parse_args(argv)
    except SystemExit as exc:
        return int(exc.code) if isinstance(exc.code, int) else 2
    if (args.receipt_pos is None) == (args.receipt_opt is None):
        message = "provide exactly one receipt path (positional or --receipt)"
        if args.json_output:
            print(json.dumps({"valid": False, "errors": [f"input: {message}"]}))
        else:
            parser.print_usage(sys.stderr)
            print(f"ERROR: input: {message}", file=sys.stderr)
        return 2
    path = args.receipt_opt if args.receipt_opt is not None else args.receipt_pos
    if args.check_files and args.root is not None and not args.root.is_dir():
        message = "evidence root does not exist or is not a directory"
        if args.json_output:
            print(json.dumps({"valid": False, "errors": [f"input: {message}"]}))
        else:
            print(f"ERROR: input: {message}", file=sys.stderr)
        return 2
    try:
        data = load_receipt(path)
    except (OSError, UnicodeError, ValueError, RecursionError) as error:
        message = f"cannot read receipt JSON: {error}"
        if args.json_output:
            print(json.dumps({"valid": False, "errors": [f"input: {message}"]}))
        else:
            print(f"ERROR: input: {message}", file=sys.stderr)
        return 2
    root = args.root if args.root is not None else path.resolve().parent
    errors = validate_receipt(data, check_files=args.check_files, root=root)
    if args.json_output:
        print(json.dumps({"valid": not errors, "errors": errors}, ensure_ascii=False))
    elif errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
    else:
        requirement_id = data.get("requirement", {}).get("id", "unknown")
        head_sha = data.get("candidate", {}).get("head_sha", "unknown")
        print(f"OK: KR3.1 receipt {requirement_id} accepted ({head_sha})")
    return 0 if not errors else 1


if __name__ == "__main__":
    sys.exit(main())
