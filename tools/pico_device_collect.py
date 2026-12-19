#!/usr/bin/env python3
"""PICO device evidence collector for KR3.3 WP5 acceptance.

By default only explicitly allow-listed passive/read-only ``pico-cli`` queries
are executed. ``capture screenshot`` is never a default command and must be
requested explicitly; pico-cli may implement it with host/device temporary
writes.

Files under ``raw/`` are redacted evidence files rather than byte-for-byte
originals. Artifact SHA-256 values cover the redacted files as written to disk.
``receipt.json`` records ``artifact_hash_scope``; its ``receipt_sha256`` is the
SHA-256 of the serialized receipt before that hash field is embedded.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import re
import shutil
import stat
import struct
import subprocess
import sys
import tempfile
from typing import Callable, Sequence
import zlib

SCRIPT_VERSION = "1.0.0"
RECEIPT_SCHEMA_VERSION = "pico-device-evidence/v1"
ARTIFACT_HASH_SCOPE = "redacted_evidence_files"

DEFAULT_COMMANDS = (
    ("device-list", ["device", "list", "--format", "json"]),
    ("device-info", ["device", "info", "--format", "json"]),
    ("device-battery", ["device", "battery", "--format", "json"]),
    ("device-props", ["device", "props", "--format", "json"]),
    ("app-list", ["app", "list", "--format", "json"]),
    ("log-snapshot", ["log", "--lines", "100", "--format", "json"]),
)

# Exact command positions, not merely top-level groups.  Commands whose
# side-effect boundary cannot be established from the wrapper contract, such as
# ``perf session list``, are intentionally excluded.
ALLOWED_POSITIONS = {
    ("device", "battery"),
    ("device", "info"),
    ("device", "list"),
    ("device", "props"),
    ("app", "info"),
    ("app", "list"),
    ("app", "logcat"),
    ("log",),
    ("capture", "screenshot"),
}
DEVICE_TARGETED = ALLOWED_POSITIONS - {("device", "list")}
POSITIONAL_COUNTS = {
    ("app", "info"): (1, 1),
}
JSON_REQUIRED_POSITIONS = {
    ("device", "info"),
    ("device", "list"),
    ("capture", "screenshot"),
}
LOG_OPTIONS = {
    "--device": True,
    "--format": True,
    "--lines": True,
    "--tag": True,
    "--level": True,
    "--filter": True,
    "--out-format": True,
    "--buffer": True,
    "--pid": True,
    "--regex": True,
    "--timeout": True,
}
LOG_SHORT_OPTIONS = {
    "-d": ("--device", True),
    "-n": ("--lines", True),
    "-t": ("--tag", True),
    "-l": ("--level", True),
    "-F": ("--filter", True),
    "-b": ("--buffer", True),
    "-e": ("--regex", True),
}
APP_LOGCAT_OPTIONS = {**LOG_OPTIONS, "--package": True}
APP_LOGCAT_SHORT_OPTIONS = {**LOG_SHORT_OPTIONS, "-p": ("--package", True)}
# These read-only command positions accept ``--format json``.  Parsing is
# required only when the caller actually requests JSON for that invocation.
JSON_COMMANDS = {
    ("device", "battery"),
    ("device", "info"),
    ("device", "list"),
    ("device", "props"),
    ("app", "info"),
    ("app", "list"),
    ("app", "logcat"),
    ("log",),
    ("capture", "screenshot"),
}
OPTION_SPECS = {
    ("device", "list"): {"--long": False, "--format": True, "--timeout": True},
    ("device", "info"): {"--device": True, "--format": True, "--timeout": True},
    ("device", "battery"): {"--device": True, "--format": True, "--timeout": True},
    ("device", "props"): {
        "--device": True, "--format": True, "--filter": True, "--timeout": True,
    },
    ("app", "list"): {"--device": True, "--format": True, "--timeout": True},
    ("app", "info"): {"--device": True, "--format": True, "--timeout": True},
    ("app", "logcat"): APP_LOGCAT_OPTIONS,
    ("log",): LOG_OPTIONS,
    ("capture", "screenshot"): {
        "--device": True, "--out": True, "--format": True, "--timeout": True,
    },
}
SHORT_OPTION_SPECS = {
    ("device", "list"): {"-l": ("--long", False)},
    ("device", "info"): {"-d": ("--device", True)},
    ("device", "battery"): {"-d": ("--device", True)},
    ("device", "props"): {
        "-d": ("--device", True),
        "-e": ("--filter", True),
    },
    ("app", "list"): {"-d": ("--device", True)},
    ("app", "info"): {"-d": ("--device", True)},
    ("app", "logcat"): APP_LOGCAT_SHORT_OPTIONS,
    ("log",): LOG_SHORT_OPTIONS,
    ("capture", "screenshot"): {
        "-d": ("--device", True),
        "-o": ("--out", True),
    },
}
FORBIDDEN_COMMAND_TOKENS = {
    "install", "uninstall", "clear", "kill", "stop", "reboot", "connect",
    "disconnect", "push", "pull", "mkdir", "rm", "delete", "launch", "record",
    "start", "reset", "shell", "exec", "set", "disable", "enable", "fix",
    "close", "cleanup", "update", "sync", "execute", "run",
}
FORBIDDEN_OPTION_PREFIXES = (
    "--clear", "--follow", "--fix", "--replace", "--launch", "--detach",
    "--reset", "--kill", "--stop", "--install", "--uninstall",
)
FORBIDDEN_OUTPUT_KEY_PARTS = (
    "token", "secret", "password", "passwd", "pwd", "cookie", "authorization",
    "private_key", "privatekey", "credential", "credentials", "api_key",
    "apikey", "serial", "serialno", "imei", "meid", "mac_address", "email",
    "phone", "access_key", "refresh_key",
)
SERIAL_KEYS = {
    "id", "device_id", "deviceid", "serial", "serial_number", "serialnumber",
    "device_serial", "deviceserial", "hardware_serial", "hardwareserial", "sn",
    "adb_serial", "adbserial",
}
CREDENTIAL_PATTERNS = (
    re.compile(
        r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?"
        r"-----END [A-Z0-9 ]*PRIVATE KEY-----"
    ),
    re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\b"),
    re.compile(r"\bsk-(?:proj-)?[A-Za-z0-9_-]{20,}\b"),
    re.compile(r"\bAKIA[0-9A-Z]{16}\b"),
    re.compile(r"\bxox[baprs]-[A-Za-z0-9-]{10,}\b"),
    re.compile(
        r"\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b"
    ),
)
SENSITIVE_ASSIGNMENT = re.compile(
    r"(?i)(\b(?:authorization|proxy-authorization|cookie|set-cookie|token|"
    r"access_token|refresh_token|password|passwd|pwd|secret|client_secret|"
    r"api[_-]?key|access[_-]?key|credential|extra[_-]?token)\b[\"']?\s*[:=]\s*[\"']?)([^\r\n]+)"
)
SENSITIVE_BEARER = re.compile(r"(?i)\b(bearer|basic)\s+([A-Za-z0-9._~+/=-]{8,})")
SERIAL_ASSIGNMENT = re.compile(
    r"(?i)(\b(?:serial(?:[_-]?(?:number|no))?|device[_-]?serial|hardware[_-]?serial|"
    r"device[_-]?id|adb[_-]?serial|ro\.serialno|sn|imei|meid)\b[\"']?\s*[:=]\s*[\"']?)"
    r"([A-Za-z0-9._:/-]{4,})"
)
URL_CREDENTIALS = re.compile(r"(?i)\b([a-z][a-z0-9+.-]*://)[^/\s:@]+:[^/\s@]+@")
IPV4_ADDRESS = re.compile(r"\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{2,5})?\b")
IPV6_ADDRESS = re.compile(
    r"(?<![0-9A-Fa-f:])(?:"
    r"(?:[0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}"
    r"|(?:[0-9a-fA-F]{1,4}:){1,7}:"
    r"|(?:[0-9a-fA-F]{1,4}:){1,6}:[0-9a-fA-F]{1,4}"
    r"|:(?::[0-9a-fA-F]{1,4}){1,7}"
    r"|::"
    r")(?![0-9A-Fa-f:])"
)
MAC_ADDRESS = re.compile(r"\b(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}\b")
SAFE_NAME = re.compile(r"[^a-z0-9._-]+")
WINDOWS_CMD_UNSAFE_CHARS = frozenset('%!"&|<>^\r\n\t\0')
WINDOWS_ILLEGAL_FILENAME_CHARS = frozenset('<>:"/\\|?*')
WINDOWS_RESERVED_NAMES = frozenset(
    {
        "CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$", "CLOCK$",
        *(f"COM{i}" for i in range(1, 10)),
        *(f"LPT{i}" for i in range(1, 10)),
    }
)
RESERVED_EVIDENCE_NAMES = frozenset({"raw", "receipt.json"})
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
MAX_PNG_DIMENSION = 32768
MAX_PNG_RAW_BYTES = 256 * 1024 * 1024
ENVELOPE_META_KEYS = frozenset(
    {
        "tool_name", "toolName", "tool_status", "toolStatus", "status",
        "success", "summary", "errors", "warnings", "duration_ms", "durationMs",
    }
)

RUNNER = Callable[[Sequence[str], float], subprocess.CompletedProcess[str]]


@dataclass(frozen=True)
class CollectorError(Exception):
    """A deterministic collector failure with a non-zero CLI exit code."""

    message: str
    exit_code: int = 2


def utc_now() -> str:
    return datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _no_window_flags() -> int:
    return getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000) if os.name == "nt" else 0


def _windows_cmd_quote(argument: str) -> str:
    """Quote one argument for ``cmd.exe /d /s /c`` without shell expansion."""
    forbidden = WINDOWS_CMD_UNSAFE_CHARS | {"%", "!", '"'}
    if any(ch in forbidden for ch in argument):
        raise CollectorError("Windows cmd shim argument contains an unsafe character")
    if not argument:
        return '""'
    return '"' + argument + '"'


def _prepare_command(argv: Sequence[str]) -> list[str] | str:
    """Resolve Windows npm .cmd shims and launch them without a console window."""
    resolved = list(argv)
    if not resolved:
        return resolved
    executable = resolved[0]
    located = shutil.which(executable)
    if located:
        resolved[0] = located
    elif Path(executable).suffix.lower() not in {".exe", ".com", ".bat", ".cmd"}:
        for suffix in (".exe", ".cmd", ".bat"):
            candidate = Path(executable + suffix)
            if candidate.is_file():
                resolved[0] = str(candidate)
                break
    if Path(resolved[0]).suffix.lower() in {".cmd", ".bat"}:
        comspec = os.environ.get("COMSPEC") or "cmd.exe"
        if '"' in comspec or any(ch in WINDOWS_CMD_UNSAFE_CHARS for ch in comspec):
            raise CollectorError("COMSPEC contains an unsafe character")
        quoted = " ".join(_windows_cmd_quote(part) for part in resolved)
        return f'"{comspec}" /d /s /c "{quoted}"'
    return resolved


def default_runner(argv: Sequence[str], timeout: float) -> subprocess.CompletedProcess[str]:
    env = os.environ.copy()
    env["PICO_CLI_NO_TELEMETRY"] = "1"
    kwargs: dict[str, object] = {
        "capture_output": True,
        "text": True,
        "encoding": "utf-8",
        "errors": "replace",
        "timeout": timeout,
        "shell": False,
        "env": env,
    }
    if os.name == "nt":
        kwargs["creationflags"] = _no_window_flags()
    return subprocess.run(_prepare_command(argv), **kwargs)


def _git_output(args: Sequence[str], cwd: Path) -> subprocess.CompletedProcess[str] | None:
    kwargs: dict[str, object] = {
        "capture_output": True,
        "text": True,
        "encoding": "utf-8",
        "errors": "replace",
        "shell": False,
        "timeout": 10,
    }
    if os.name == "nt":
        kwargs["creationflags"] = _no_window_flags()
    try:
        return subprocess.run(["git", *args], cwd=str(cwd), **kwargs)
    except OSError:
        return None


def _is_inside_worktree(target: Path, cwd: Path) -> bool:
    # Check the target's own ancestors first. The caller's cwd may be outside
    # any repository while the requested absolute output path sits in a
    # different repository.
    for parent in (target, *target.parents):
        if os.path.lexists(parent / ".git"):
            return True

    probe = target
    while not os.path.lexists(probe) and probe.parent != probe:
        probe = probe.parent
    while not probe.is_dir() and probe.parent != probe:
        probe = probe.parent
    locations = {cwd.resolve(), probe.resolve()}
    for location in locations:
        top = _git_output(["rev-parse", "--show-toplevel"], location)
        if top is not None and top.returncode == 0 and top.stdout.strip():
            root = Path(top.stdout.strip()).resolve()
            if _is_relative_to(target, root):
                return True
        for option in ("--git-common-dir", "--git-dir"):
            result = _git_output(["rev-parse", option], location)
            if result is None or result.returncode != 0 or not result.stdout.strip():
                continue
            git_dir = (location / result.stdout.strip()).resolve()
            if _is_relative_to(target, git_dir):
                return True
    return False


def _is_windows_reserved_name(component: str) -> bool:
    stem = component.split(".", 1)[0].rstrip(" .").upper()
    return stem in WINDOWS_RESERVED_NAMES


def _has_disallowed_colon(value: str) -> bool:
    """Reject alternate data streams and drive-relative paths; allow only C:\\ or C:/."""
    if ":" not in value:
        return False
    if (
        len(value) >= 3
        and value[0].isascii()
        and value[0].isalpha()
        and value[1] == ":"
        and value[2] in {"/", "\\"}
        and ":" not in value[2:]
    ):
        return False
    return True


def _normalize_windows_component(part: str, *, context: str = "output path") -> str:
    if any(ord(ch) < 32 or ord(ch) == 127 for ch in part):
        raise CollectorError(f"{context} contains a control character")
    if ":" in part:
        raise CollectorError(
            f"{context} must not contain ':' (drive or alternate data stream)"
        )
    if any(ch in WINDOWS_ILLEGAL_FILENAME_CHARS for ch in part):
        raise CollectorError(f"{context} contains an illegal Windows filename character")
    normalized = part.rstrip(" .")
    if not normalized:
        raise CollectorError(f"{context} contains an invalid path component")
    if _is_windows_reserved_name(normalized):
        raise CollectorError(
            f"{context} uses a reserved Windows device name: {normalized!r}"
        )
    return normalized


def _normalize_relative_output_path(
    relative: str, *, context: str = "output path"
) -> str:
    """Canonicalize a relative evidence path using Windows alias rules."""
    if not isinstance(relative, str) or not relative:
        raise CollectorError(f"{context} is empty")
    if any(ord(ch) < 32 or ord(ch) == 127 for ch in relative):
        raise CollectorError(f"{context} contains a control character")
    if relative.startswith(("/", "\\")):
        raise CollectorError(f"{context} escapes the external output directory")
    if relative.endswith(("/", "\\")):
        raise CollectorError(f"{context} must refer to a file, not a directory")
    if ":" in relative:
        raise CollectorError(
            f"{context} must not contain ':' (drive or alternate data stream)"
        )
    normalized_parts: list[str] = []
    for part in re.split(r"[/\\]+", relative):
        if part in {"", "."}:
            continue
        if part == "..":
            raise CollectorError(f"{context} escapes the external output directory")
        normalized_parts.append(_normalize_windows_component(part, context=context))
    if not normalized_parts:
        raise CollectorError(f"{context} is empty")
    return "/".join(normalized_parts)


def _validate_output_dir_components(target: Path) -> None:
    anchor = target.anchor
    for part in target.parts:
        if part == anchor or part in {"", ".", ".."}:
            continue
        normalized = _normalize_windows_component(part, context="output directory")
        if part != normalized:
            raise CollectorError(
                f"output directory component must not have trailing dots or spaces: {part!r}"
            )


def _path_collision_key(path: Path, output_dir: Path) -> str:
    try:
        relative = path.relative_to(output_dir)
    except ValueError:
        return os.path.normcase(str(path))
    return _normalize_relative_output_path(relative.as_posix()).lower()


def validate_output_dir(output_dir: Path, cwd: Path | None = None) -> Path:
    """Resolve output_dir and reject paths inside any current Git worktree."""
    raw_output = str(output_dir)
    if any(ord(ch) < 32 or ord(ch) == 127 for ch in raw_output):
        raise CollectorError("output directory contains a control character")
    if _has_disallowed_colon(raw_output):
        raise CollectorError(
            "output directory must not contain ':' (drive or alternate data stream)"
        )
    base = (cwd or Path.cwd()).resolve()
    candidate = output_dir.expanduser()
    if not candidate.is_absolute():
        candidate = base / candidate
    target = candidate.resolve(strict=False)
    _validate_output_dir_components(target)
    if _is_inside_worktree(target, base):
        raise CollectorError("output directory must be outside the Git repository/worktree")
    if target.exists() and not target.is_dir():
        raise CollectorError("output path exists and is not a directory")
    return target


def _safe_output_target(output_dir: Path, relative: str) -> Path:
    normalized_relative = _normalize_relative_output_path(relative)
    relative_path = Path(*normalized_relative.split("/"))
    if relative_path.is_absolute() or ".." in relative_path.parts:
        raise CollectorError("output path escapes the external output directory")
    target = output_dir / relative_path
    _assert_safe_path_components(output_dir, target)
    resolved = target.resolve(strict=False)
    if not _is_relative_to(resolved, output_dir):
        raise CollectorError("output path escapes the external output directory")
    _assert_safe_writable_target(target)
    return resolved


def _is_link_or_reparse(path: Path) -> bool:
    try:
        info = os.lstat(path)
    except FileNotFoundError:
        return False
    except OSError as error:
        raise CollectorError(f"cannot inspect output path {path.name}: {error}") from error
    if stat.S_ISLNK(info.st_mode):
        return True
    attributes = getattr(info, "st_file_attributes", 0)
    return bool(attributes & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0))


def _assert_safe_path_components(output_dir: Path, target: Path) -> None:
    try:
        relative = target.relative_to(output_dir)
    except ValueError as error:
        raise CollectorError("output path escapes the external output directory") from error
    current = output_dir
    for part in relative.parts[:-1]:
        current = current / part
        if not os.path.lexists(current):
            continue
        if _is_link_or_reparse(current):
            raise CollectorError(
                f"refusing symlink, junction, or reparse point in output path: {relative}"
            )
        if not current.is_dir():
            raise CollectorError(f"output path component is not a directory: {relative}")


def _assert_safe_writable_target(target: Path) -> None:
    try:
        info = os.lstat(target)
    except FileNotFoundError:
        return
    except OSError as error:
        raise CollectorError(f"cannot inspect output target {target.name}: {error}") from error
    if _is_link_or_reparse(target):
        raise CollectorError(
            f"refusing to write through symlink, junction, or reparse point: {target.name}"
        )
    if not stat.S_ISREG(info.st_mode):
        raise CollectorError(f"output target is not a regular file: {target.name}")
    if info.st_nlink != 1:
        raise CollectorError(f"refusing to write to hard-linked output target: {target.name}")


def _ensure_safe_directory(output_dir: Path, directory: Path) -> None:
    try:
        relative = directory.relative_to(output_dir)
    except ValueError as error:
        raise CollectorError("directory escapes the external output directory") from error
    current = output_dir
    for part in relative.parts:
        current = current / part
        if not os.path.lexists(current):
            try:
                current.mkdir()
            except FileExistsError:
                pass
            except OSError as error:
                raise CollectorError(
                    f"cannot create output directory {relative}: {error}"
                ) from error
        if _is_link_or_reparse(current):
            raise CollectorError(
                f"refusing symlink, junction, or reparse point in output path: {relative}"
            )
        if not current.is_dir():
            raise CollectorError(f"output path component is not a directory: {relative}")


def _cleanup_partial_path(path: Path) -> None:
    """Remove only a unique regular stale screenshot; never follow links."""
    try:
        info = os.lstat(path)
    except FileNotFoundError:
        return
    except OSError as error:
        raise CollectorError(f"cannot inspect screenshot destination {path.name}: {error}") from error
    if _is_link_or_reparse(path):
        raise CollectorError(f"refusing linked screenshot destination: {path.name}")
    if not stat.S_ISREG(info.st_mode):
        raise CollectorError(f"screenshot destination is not a regular file: {path.name}")
    if info.st_nlink != 1:
        raise CollectorError(f"refusing hard-linked screenshot destination: {path.name}")
    try:
        path.unlink()
    except OSError as error:
        raise CollectorError(f"cannot clear stale screenshot {path.name}: {error}") from error


def _write_bytes_safely(output_dir: Path, relative: str, data: bytes) -> None:
    target = _safe_output_target(output_dir, relative)
    _ensure_safe_directory(output_dir, target.parent)
    _assert_safe_path_components(output_dir, target)
    _assert_safe_writable_target(target)
    temp_path: Path | None = None
    try:
        descriptor, temp_name = tempfile.mkstemp(
            prefix=f".{target.name}.", suffix=".tmp", dir=str(target.parent)
        )
        temp_path = Path(temp_name)
        with os.fdopen(descriptor, "wb") as handle:
            handle.write(data)
            handle.flush()
            os.fsync(handle.fileno())
        _assert_safe_path_components(output_dir, target)
        _assert_safe_writable_target(target)
        os.replace(temp_path, target)
        temp_path = None
    except CollectorError:
        raise
    except OSError as error:
        raise CollectorError(f"cannot write {relative}: {error}") from error
    finally:
        if temp_path is not None:
            try:
                temp_path.unlink()
            except OSError:
                pass


def _read_existing_artifact(output_dir: Path, target: Path) -> tuple[Path, bytes]:
    try:
        relative = target.relative_to(output_dir)
    except ValueError as error:
        raise ValueError("artifact path is outside the output directory") from error
    try:
        resolved = _safe_output_target(output_dir, relative.as_posix())
        info = os.lstat(resolved)
    except FileNotFoundError as error:
        raise ValueError("artifact file does not exist") from error
    except CollectorError as error:
        raise ValueError(error.message) from error
    if not stat.S_ISREG(info.st_mode):
        raise ValueError("artifact is not a regular file")
    if info.st_nlink != 1:
        raise ValueError("artifact is hard-linked and cannot be trusted")
    try:
        data = resolved.read_bytes()
    except OSError as error:
        raise ValueError(f"artifact cannot be read: {error}") from error
    return resolved, data


def _safe_slug(value: str, fallback: str) -> str:
    slug = SAFE_NAME.sub("-", value.strip().lower()).strip("-._")
    slug = re.sub(r"-{2,}", "-", slug)
    candidate = (slug or fallback)[:64].rstrip("-._") or fallback
    if _is_windows_reserved_name(candidate):
        candidate = f"cmd-{candidate}"[:64].rstrip("-._") or fallback
    return candidate


def _safe_name(value: str, fallback: str) -> str:
    return _safe_slug(value, fallback)


def parse_command_manifest(text: str) -> list[tuple[str, list[str]]]:
    """Parse a JSON list of string argv arrays or objects with name/argv."""
    try:
        data = json.loads(text)
    except ValueError as error:
        raise CollectorError(f"invalid --commands JSON: {error}") from error
    if not isinstance(data, list) or not data:
        raise CollectorError("--commands must be a non-empty JSON array")
    commands: list[tuple[str, list[str]]] = []
    used_names: set[str] = set()
    for index, item in enumerate(data):
        if isinstance(item, list) and all(isinstance(part, str) and part for part in item):
            raw_name, argv = f"custom-{index + 1}", item
        elif (
            isinstance(item, dict)
            and isinstance(item.get("argv"), list)
            and item["argv"]
            and all(isinstance(part, str) and part for part in item["argv"])
            and isinstance(item.get("name", f"custom-{index + 1}"), str)
            and bool(item.get("name", f"custom-{index + 1}").strip())
        ):
            raw_name = item.get("name", f"custom-{index + 1}")
            argv = item["argv"]
        elif isinstance(item, dict) and "name" in item and "argv" not in item:
            raise CollectorError(
                f"--commands entry {index + 1} object requires an argv array"
            )
        else:
            raise CollectorError(
                "--commands entries must be argv arrays or {name, argv} objects"
            )
        argv = list(argv)
        if argv[0].lower().endswith(("pico-cli", "pico-cli.exe", "pico-cli.cmd")):
            argv = argv[1:]
        if not argv:
            raise CollectorError(f"--commands entry {index + 1} has no pico-cli argv")
        base_name = _safe_name(raw_name, f"custom-{index + 1}")
        name = base_name
        suffix = 2
        while name in used_names:
            name = f"{base_name}-{suffix}"
            suffix += 1
        used_names.add(name)
        commands.append((name, argv))
    return commands


@dataclass(frozen=True)
class ParsedCommand:
    name: str
    argv: tuple[str, ...]
    position: tuple[str, ...]


def _option_name(part: str) -> str:
    if part.startswith("--"):
        return part.split("=", 1)[0].lower()
    if part.startswith("-") and len(part) > 1:
        return part[:2].lower()
    return part.lower()


def _position_for(tokens: Sequence[str]) -> tuple[str, ...] | None:
    lowered = [part.lower() for part in tokens]
    for shape in ALLOWED_POSITIONS:
        size = len(shape)
        if tuple(lowered[:size]) == shape:
            return shape
    return None


def _parse_options(
    name: str,
    rest: Sequence[str],
    specs: dict[str, bool],
    short_specs: dict[str, tuple[str, bool]],
) -> list[str]:
    """Accept only documented read-only options and collect positional args."""
    positionals: list[str] = []
    seen_options: set[str] = set()
    index = 0
    while index < len(rest):
        part = rest[index]
        if part == "--":
            raise CollectorError(f"command {name!r} must not use the option terminator")
        if part.startswith("--"):
            if "=" in part:
                key, value = part.split("=", 1)
                canonical = key.lower()
                if canonical not in specs:
                    raise CollectorError(
                        f"command {name!r} has unsupported option {key!r}"
                    )
                if canonical in seen_options:
                    raise CollectorError(
                        f"command {name!r} repeats option {canonical!r}"
                    )
                seen_options.add(canonical)
                if not specs[canonical]:
                    raise CollectorError(
                        f"command {name!r} option {key!r} does not take a value"
                    )
                if not value:
                    raise CollectorError(
                        f"command {name!r} option {key!r} has an empty value"
                    )
                index += 1
                continue
            canonical = part.lower()
            if canonical not in specs:
                raise CollectorError(f"command {name!r} has unsupported option {part!r}")
            if canonical in seen_options:
                raise CollectorError(
                    f"command {name!r} repeats option {canonical!r}"
                )
            seen_options.add(canonical)
            if specs[canonical]:
                if index + 1 >= len(rest):
                    raise CollectorError(
                        f"command {name!r} option {part!r} requires a value"
                    )
                if not rest[index + 1]:
                    raise CollectorError(
                        f"command {name!r} option {part!r} has an empty value"
                    )
                index += 2
            else:
                index += 1
            continue
        if part.startswith("-") and len(part) > 1:
            if part not in short_specs:
                raise CollectorError(f"command {name!r} has unsupported option {part!r}")
            canonical, takes_value = short_specs[part]
            if canonical in seen_options:
                raise CollectorError(
                    f"command {name!r} repeats option {canonical!r}"
                )
            seen_options.add(canonical)
            if takes_value:
                if index + 1 >= len(rest) or not rest[index + 1]:
                    raise CollectorError(
                        f"command {name!r} option {part!r} requires a value"
                    )
                index += 2
            else:
                index += 1
            continue
        positionals.append(part)
        index += 1
    return positionals


def _has_json_format(tokens: Sequence[str]) -> bool:
    for index, part in enumerate(tokens):
        lowered = part.lower()
        if lowered == "--format" and index + 1 < len(tokens):
            if tokens[index + 1].lower() == "json":
                return True
        elif lowered.startswith("--format=") and lowered.split("=", 1)[1] == "json":
            return True
    return False


def validate_command(name: str, argv: Sequence[str]) -> ParsedCommand:
    """Validate an invocation against the exact read-only command allowlist."""
    if not argv or not all(isinstance(part, str) and part.strip() for part in argv):
        raise CollectorError(f"command {name!r} has an empty or non-string argv")
    if any(any(ord(ch) < 32 or ord(ch) == 127 for ch in part) for part in argv):
        raise CollectorError(f"command {name!r} contains a control character")
    if Path(argv[0]).name.lower() in {
        "sh", "bash", "zsh", "cmd", "cmd.exe", "powershell", "pwsh", "pwsh.exe",
    }:
        raise CollectorError(f"command {name!r} must pass argv directly, not via a shell")
    tokens = list(argv)
    if Path(tokens[0]).name.lower() in {"pico-cli", "pico-cli.exe", "pico-cli.cmd"}:
        tokens = tokens[1:]
    if not tokens:
        raise CollectorError(f"command {name!r} has no pico-cli subcommand")
    for part in tokens:
        lowered = part.lower()
        if lowered.startswith(FORBIDDEN_OPTION_PREFIXES):
            raise CollectorError(f"command {name!r} contains a side-effectful option")
    position = _position_for(tokens)
    if position is None:
        raise CollectorError(
            f"command {name!r} is outside the exact read-only pico-cli allowlist"
        )
    rest = list(tokens[len(position):])
    positionals = _parse_options(
        name,
        rest,
        OPTION_SPECS[position],
        SHORT_OPTION_SPECS[position],
    )
    minimum, maximum = POSITIONAL_COUNTS.get(position, (0, 0))
    if not minimum <= len(positionals) <= maximum:
        raise CollectorError(
            f"command {name!r} has an unexpected number of positional arguments"
        )
    for part in positionals:
        if part.lower() in FORBIDDEN_COMMAND_TOKENS:
            raise CollectorError(
                f"command {name!r} contains a side-effectful positional argument"
            )
        if part in {".", ".."} or "/" in part or "\\" in part:
            raise CollectorError(
                f"command {name!r} contains an unsafe argv path component"
            )
    if position in JSON_REQUIRED_POSITIONS and not _has_json_format(tokens):
        raise CollectorError(f"command {name!r} must request --format json")
    return ParsedCommand(name=name, argv=tuple(tokens), position=position)


def _find_device_options(argv: Sequence[str]) -> list[tuple[int, str]]:
    found: list[tuple[int, str]] = []
    for index, part in enumerate(argv):
        lowered = part.lower()
        if lowered in {"-d", "--device"}:
            value = argv[index + 1] if index + 1 < len(argv) else ""
            found.append((index, value))
        elif lowered.startswith("--device="):
            found.append((index, part.split("=", 1)[1]))
    return found


def _is_relative_to(path: Path, parent: Path) -> bool:
    return path == parent or parent in path.parents


def _is_reserved_evidence_path(target: Path, output_dir: Path) -> bool:
    try:
        relative = target.relative_to(output_dir)
    except ValueError:
        return True
    if not relative.parts:
        return True
    try:
        normalized = _normalize_relative_output_path(relative.as_posix())
    except CollectorError:
        return True
    first = normalized.split("/", 1)[0].lower()
    return first in RESERVED_EVIDENCE_NAMES


def _build_invocation(
    command: ParsedCommand,
    device: str,
    output_dir: Path,
    screenshot_index: int,
) -> tuple[list[str], Path | None]:
    argv = list(command.argv)
    if command.position in DEVICE_TARGETED:
        explicit = _find_device_options(argv)
        if len(explicit) > 1:
            raise CollectorError(f"command {command.name!r} specifies --device more than once")
        if explicit:
            if explicit[0][1] != device:
                raise CollectorError(
                    f"command {command.name!r} specifies a different device than --device"
                )
        else:
            argv.extend(["--device", device])
    screenshot_path: Path | None = None
    if command.position == ("capture", "screenshot"):
        outs = [
            (
                index,
                part.split("=", 1)[1]
                if "=" in part
                else (argv[index + 1] if index + 1 < len(argv) else ""),
            )
            for index, part in enumerate(argv)
            if part.lower() in {"-o", "--out"} or part.lower().startswith("--out=")
        ]
        if len(outs) > 1:
            raise CollectorError(f"command {command.name!r} specifies --out more than once")
        for _, supplied_value in outs:
            if not supplied_value:
                raise CollectorError("capture screenshot --out value is empty")
        default_path = output_dir / "artifacts" / f"screenshot-{screenshot_index:02d}.png"
        if not outs:
            argv.extend(["--out", str(default_path)])
            screenshot_path = _safe_output_target(
                output_dir, default_path.relative_to(output_dir).as_posix()
            )
        else:
            supplied_index, supplied_value = outs[0]
            if any(ord(ch) < 32 or ord(ch) == 127 for ch in supplied_value):
                raise CollectorError("capture screenshot --out contains a control character")
            if _has_disallowed_colon(supplied_value):
                raise CollectorError(
                    "capture screenshot --out must not contain ':' (drive or alternate data stream)"
                )
            if supplied_value.endswith(("/", "\\")):
                raise CollectorError(
                    "capture screenshot --out must refer to a file, not a directory"
                )
            supplied_raw = Path(supplied_value).expanduser()
            is_abs_or_rooted = (
                supplied_raw.is_absolute() or supplied_value.startswith(("/", "\\"))
            )
            if is_abs_or_rooted:
                try:
                    supplied_rel_str = supplied_raw.relative_to(output_dir).as_posix()
                except ValueError:
                    raise CollectorError(
                        "capture screenshot --out must stay inside the external output directory"
                    )
            else:
                supplied_rel_str = supplied_value
            normalized_relative = _normalize_relative_output_path(
                supplied_rel_str, context="capture screenshot --out"
            )
            normalized_path = output_dir / Path(*normalized_relative.split("/"))
            if _is_reserved_evidence_path(normalized_path, output_dir):
                raise CollectorError(
                    "capture screenshot --out must not overlap raw evidence or receipt.json"
                )
            if not Path(normalized_relative.split("/")[-1]).suffix:
                normalized_relative = normalized_relative + ".png"
            supplied = _safe_output_target(output_dir, normalized_relative)
            if argv[supplied_index].lower().startswith("--out="):
                argv[supplied_index] = "--out=" + str(supplied)
            else:
                argv[supplied_index + 1] = str(supplied)
            screenshot_path = supplied
        if _is_reserved_evidence_path(screenshot_path, output_dir):
            raise CollectorError(
                "capture screenshot --out must not overlap raw evidence or receipt.json"
            )
    return argv, screenshot_path


def _json_requested(command: ParsedCommand) -> bool:
    if command.position not in JSON_COMMANDS:
        return False
    tokens = list(command.argv)
    for index, part in enumerate(tokens):
        lowered = part.lower()
        value = ""
        if lowered == "--format" and index + 1 < len(tokens):
            value = tokens[index + 1]
        elif lowered.startswith("--format="):
            value = part.split("=", 1)[1]
        if value.lower() == "json":
            return True
    return False


def _normalize_key(key: str) -> str:
    spaced = re.sub(r"([a-z0-9])([A-Z])", r"\1_\2", key)
    return re.sub(r"[^a-z0-9]+", "_", spaced.lower()).strip("_")


def _is_serial_key(key: str) -> bool:
    return _normalize_key(key) in SERIAL_KEYS


def _is_serial_prop_key(key: str) -> bool:
    normalized = _normalize_key(key)
    return (
        _is_serial_key(key)
        or "serial" in normalized
        or "serialno" in normalized
        or "imei" in normalized
        or "meid" in normalized
    )


def _is_sensitive_key(key: str) -> bool:
    normalized = _normalize_key(key)
    if normalized in SERIAL_KEYS:
        return True
    compact = normalized.replace("_", "")
    return any(
        part in normalized or part.replace("_", "") in compact
        for part in FORBIDDEN_OUTPUT_KEY_PARTS
    )


def _only_requested_serial(value: str, requested_serial: str) -> bool:
    pattern = (
        r"serialno\s*[:=]\s*"
        + re.escape(requested_serial)
        + r"|ro\.serialno\s*[:=]\s*"
        + re.escape(requested_serial)
        + r"|"
        + re.escape(requested_serial)
        + r"\s*\|?"
    )
    return re.fullmatch(pattern, value.strip(), flags=re.IGNORECASE) is not None


def _redact_value(value: object, include_serial: bool, requested_serial: str) -> object:
    if isinstance(value, dict):
        prop_key = value.get("key", value.get("name"))
        if (
            isinstance(prop_key, str)
            and any(
                key in value
                for key in ("value", "values", "content", "data", "result", "text")
            )
            and _is_sensitive_key(prop_key)
        ):
            prop_value = value.get("value")
            value_keys = [
                key
                for key in ("value", "values", "content", "data", "result", "text")
                if key in value
            ]
            if (
                include_serial
                and isinstance(prop_value, str)
                and requested_serial
                and _is_serial_prop_key(prop_key)
            ):
                allowed_value: object = (
                    prop_value
                    if _only_requested_serial(prop_value, requested_serial)
                    else "[REDACTED]"
                )
            else:
                allowed_value = "[REDACTED]"
            copied = dict(value)
            redacted_serial_value = isinstance(allowed_value, str) and (
                allowed_value == prop_value
            )
            if not redacted_serial_value:
                allowed_value = "[REDACTED]"
            for value_key in value_keys:
                copied[value_key] = allowed_value
            for key, item in value.items():
                if key not in {"key", "name", *value_keys}:
                    copied[key] = _redact_value(item, include_serial, requested_serial)
            return copied
        result: dict[str, object] = {}
        for key, item in value.items():
            if isinstance(key, str) and _is_sensitive_key(key):
                if (
                    include_serial
                    and _is_serial_key(key)
                    and isinstance(item, str)
                    and item == requested_serial
                    and _normalize_key(key)
                    in {
                        "serial", "serial_number", "serialnumber", "device_serial",
                    "adb_serial", "adbserial",
                    }
                ):
                    result[key] = item
                else:
                    result[key] = "[REDACTED]"
            else:
                result[key] = _redact_value(item, include_serial, requested_serial)
        return result
    if isinstance(value, list):
        return [_redact_value(item, include_serial, requested_serial) for item in value]
    if isinstance(value, str):
        return redact_text(
            value, include_serial=include_serial, requested_serial=requested_serial
        )
    return value


def redact_text(text: str, *, include_serial: bool, requested_serial: str = "") -> str:
    for pattern in CREDENTIAL_PATTERNS:
        text = pattern.sub("[REDACTED]", text)
    text = SENSITIVE_ASSIGNMENT.sub(lambda match: match.group(1) + "[REDACTED]", text)
    text = SENSITIVE_BEARER.sub(lambda match: match.group(1) + " [REDACTED]", text)
    text = URL_CREDENTIALS.sub(lambda match: match.group(1) + "[REDACTED]@", text)
    placeholder = ""
    if requested_serial:
        if include_serial:
            placeholder = f"__PICO_SERIAL_KEEP_{sha256_bytes(requested_serial.encode('utf-8'))[:12]}__"
            text = text.replace(requested_serial, placeholder)
        else:
            text = text.replace(requested_serial, "[REDACTED]")
    text = SERIAL_ASSIGNMENT.sub(
        lambda match: match.group(1) + "[REDACTED]",
        text,
    )
    text = IPV4_ADDRESS.sub("[REDACTED]", text)
    text = IPV6_ADDRESS.sub("[REDACTED]", text)
    text = MAC_ADDRESS.sub("[REDACTED]", text)
    if placeholder:
        text = text.replace(placeholder, requested_serial)
    return text


def redact_json_output(
    text: str, *, include_serial: bool, requested_serial: str = ""
) -> str:
    """Redact parsed JSON structurally when possible, otherwise textually."""
    try:
        parsed = json.loads(text)
    except ValueError:
        return redact_text(
            text, include_serial=include_serial, requested_serial=requested_serial
        )
    redacted = _redact_value(parsed, include_serial, requested_serial)
    return json.dumps(redacted, ensure_ascii=False, indent=2) + "\n"


def _first_object(value: object) -> dict[str, object] | None:
    if isinstance(value, dict):
        return value
    if isinstance(value, list) and value and isinstance(value[0], dict):
        return value[0]
    return None


def extract_device_info(stdout: str) -> dict[str, str]:
    """Extract model/OS/ABI from a pico-cli device info JSON envelope."""
    try:
        payload = json.loads(stdout)
    except ValueError as error:
        raise ValueError(f"device info is not valid JSON: {error}") from error
    root: object = payload
    if isinstance(payload, dict):
        for key in ("data", "result"):
            if isinstance(payload.get(key), (dict, list)):
                root = payload[key]
                break
    info = _first_object(root)
    if info is None:
        raise ValueError("device info JSON has no object payload")

    def pick(source: dict[str, object], *keys: str) -> str:
        for key in keys:
            value = source.get(key)
            if isinstance(value, (str, int, float)) and str(value).strip():
                return str(value).strip()
        return ""

    nested: list[dict[str, object]] = [info]
    for container in ("device", "android", "androidInfo", "picoOs", "pico_os", "os", "system"):
        item = info.get(container)
        if isinstance(item, dict):
            nested.append(item)

    def pick_all(*keys: str) -> str:
        for source in nested:
            value = pick(source, *keys)
            if value:
                return value
        return ""

    result = {
        "model": pick_all("model", "deviceModel", "device_model", "productModel"),
        "os": pick_all(
            "androidVersion", "android_version", "osVersion", "os_version", "release"
        ),
        "abi": pick_all("abi", "supportedAbi", "supported_abi", "primaryAbi"),
        "serial": pick_all(
            "id", "serial", "serialNumber", "serial_number", "deviceSerial",
            "deviceId", "device_id", "adbSerial",
        ),
    }
    pico_version = pick(info, "picoOs", "pico_os", "picoOsVersion", "pico_os_version")
    if not pico_version:
        pico_os = info.get("picoOs")
        if isinstance(pico_os, dict):
            pico_version = str(pico_os.get("version", pico_os.get("release", ""))).strip()
    if pico_version:
        result["pico_os"] = pico_version
    sdk = pick_all("sdk", "androidApi", "android_api", "apiLevel")
    if sdk:
        result["android_api"] = sdk
    return result


def _parse_json_object(text: str) -> dict[str, object] | None:
    try:
        parsed = json.loads(text)
    except ValueError:
        return None
    return parsed if isinstance(parsed, dict) else None


def _envelope_problem(payload: dict[str, object] | None) -> str:
    if payload is None:
        return ""
    failure_statuses = {
        "FAILED", "FAIL", "FAILURE", "ERROR", "PARTIAL", "BLOCKED",
        "UNAVAILABLE", "TIMEOUT", "UNSUPPORTED", "CANCELLED", "CANCELED",
    }
    for key in ("tool_status", "toolStatus"):
        tool_status = payload.get(key)
        if isinstance(tool_status, str) and tool_status.strip():
            normalized = tool_status.strip().upper()
            if normalized != "SUCCESS":
                return f"pico-cli reported {key}={normalized}"
    status = payload.get("status")
    if isinstance(status, str) and status.strip():
        normalized_status = status.strip().upper()
        if normalized_status in failure_statuses:
            return f"pico-cli reported status={normalized_status}"
    if payload.get("success") is False:
        return "pico-cli reported success=false"
    errors = payload.get("errors")
    if errors:
        return "pico-cli reported errors"
    return ""


def _has_meaningful_value(value: object) -> bool:
    if value is None:
        return False
    if isinstance(value, (dict, list, str, bytes)):
        return len(value) > 0
    if isinstance(value, bool):
        return value
    return True


def _empty_json_problem(payload: dict[str, object]) -> str:
    if "data" in payload:
        if not _has_meaningful_value(payload["data"]):
            return "pico-cli returned empty data"
        return ""
    meaningful_keys = [
        key
        for key, value in payload.items()
        if key not in ENVELOPE_META_KEYS and _has_meaningful_value(value)
    ]
    if not meaningful_keys:
        return "pico-cli returned an empty JSON object"
    return ""


def _detect_blocked(position: tuple[str, ...], stdout: str, stderr: str) -> str:
    lowered = f"{stdout}\n{stderr}".lower()
    payload = _parse_json_object(stdout)
    if payload is not None and position != ("device", "list"):
        candidates: list[dict[str, object]] = [payload]
        data = payload.get("data")
        if isinstance(data, dict):
            candidates.append(data)
            for nested in ("device", "devices", "status"):
                item = data.get(nested)
                if isinstance(item, dict):
                    candidates.append(item)
                elif isinstance(item, list):
                    candidates.extend(x for x in item if isinstance(x, dict))
        for root in candidates:
            state = str(root.get("state", root.get("status", ""))).strip().lower()
            wakefulness = str(root.get("wakefulness", "")).strip().lower()
            if state in {"asleep", "off", "dozing", "screen_off", "screen-off"}:
                return f"device state is {state}"
            if state in {"offline", "unauthorized", "disconnected"}:
                return f"device state is {state}"
            if wakefulness in {"asleep", "dozing"}:
                return f"device wakefulness is {wakefulness}"
            if root.get("connected") is False or root.get("screenOn") is False or root.get(
                "screen_on"
            ) is False:
                return "device disconnected or screen is off"
            if str(root.get("screenState", "")).strip().lower() in {
                "off", "asleep", "black", "blank", "screen_off",
            }:
                return "device screen is off or black"
    if re.search(
        r"\b(?:device\s+)?state\b\s*[:=]\s*['\"]?(?:offline|unauthorized|asleep|off|disconnected)\b",
        lowered,
    ):
        return "device is offline, unauthorized, asleep or disconnected"
    if any(
        phrase in lowered
        for phrase in (
            "device not found", "no adb devices", "no devices found",
            "device is not connected", "device not connected", "not connected",
            "device offline", "device is offline", "is not an online device",
            "no online device", "no online devices",
        )
    ):
        return "device is not connected"
    if "unauthorized" in lowered:
        return "device is unauthorized"
    if (
        "asleep" in lowered
        or "screen is off" in lowered
        or "screen_off" in lowered
        or "screen off" in lowered
    ):
        return "device is asleep or screen is off"
    if position == ("capture", "screenshot"):
        if any(
            phrase in lowered
            for phrase in (
                "screenshot failed", "failed to capture", "black screen",
                "blank screen", "screen is black", "capture failed",
                "device command failed", "command failed",
            )
        ):
            return "screenshot capture failed or produced a black screen"
        if "state" in lowered and any(
            word in lowered for word in ("asleep", "screen_off", "screen off", "black")
        ):
            return "device is asleep or the captured screen is black"
    return ""


def _device_list_problem(stdout: str, device: str) -> tuple[str, str]:
    payload = _parse_json_object(stdout)
    if payload is None:
        return "failed", "device list is not valid JSON"
    data = payload.get("data")
    if data is not None and isinstance(data, dict):
        if data.get("connected") is False:
            return "blocked", "device list reports connected=false"
        if data.get("ready") is False:
            return "blocked", "device list reports ready=false"
    devices: list[dict[str, object]] = []
    if isinstance(data, dict) and isinstance(data.get("devices"), list):
        devices = [item for item in data["devices"] if isinstance(item, dict)]
    elif isinstance(data, list):
        devices = [item for item in data if isinstance(item, dict)]
    elif isinstance(data, dict) and isinstance(data.get("device"), dict):
        devices = [data["device"]]
    elif isinstance(data, dict) and any(
        key in data for key in ("state", "wakefulness", "screenOn", "screen_on")
    ):
        failure_reason = _detect_blocked(("device", "status"), stdout, "")
        return "blocked", failure_reason or "device list did not return a devices array"
    if not devices:
        return "blocked", "device list is empty"
    selected = None
    identifiers_set = (
        "id", "serial", "serialNumber", "serial_number", "deviceId",
        "deviceSerial", "name",
    )
    for item in devices:
        identifiers = {
            str(item.get(key, "")).strip()
            for key in identifiers_set
            if item.get(key) is not None
        }
        if device in identifiers:
            selected = item
            break
    if selected is None and len(devices) == 1 and not any(
        str(item.get(key, "")).strip()
        for item in devices
        for key in identifiers_set
    ):
        selected = devices[0]
    if selected is None:
        return "blocked", "requested device is absent from device list"
    state = str(selected.get("state", selected.get("status", ""))).strip().lower()
    if selected.get("connected") is False:
        return "blocked", "requested device reports connected=false"
    if selected.get("ready") is False:
        return "blocked", "requested device is not ready"
    if state in {
        "offline", "unauthorized", "asleep", "off", "disconnected",
        "dozing", "screen_off", "screen-off", "black", "blank",
    }:
        return "blocked", f"requested device state is {state}"
    wakefulness = str(selected.get("wakefulness", "")).strip().lower()
    if wakefulness in {"asleep", "dozing"}:
        return "blocked", f"requested device wakefulness is {wakefulness}"
    if selected.get("screenOn") is False or selected.get("screen_on") is False:
        return "blocked", "requested device screen is off"
    if str(selected.get("screenState", "")).strip().lower() in {
        "off", "asleep", "black", "blank", "screen_off",
    }:
        return "blocked", "requested device screen is off or black"
    if state not in {"device", "online", "connected", "ready", "authorized"}:
        return "blocked", f"requested device is not ready (state={state or 'unknown'})"
    return "", ""


def _command_status(
    command: ParsedCommand,
    exit_code: int,
    stdout: str,
    stderr: str,
    *,
    device: str,
) -> tuple[str, str]:
    blocked_reason = (
        ""
        if command.position == ("device", "list") and exit_code == 0
        else _detect_blocked(command.position, stdout, stderr)
    )
    if exit_code != 0:
        detail = redact_text(
            stderr.strip() or stdout.strip(),
            include_serial=False,
            requested_serial=device,
        )[:240]
        if blocked_reason:
            return "blocked", f"exit code {exit_code}: {blocked_reason}"
        return "failed", f"exit code {exit_code}" + (f": {detail}" if detail else "")
    if not stdout.strip():
        if command.position == ("capture", "screenshot") and stderr.strip():
            return "failed", "screenshot command returned no stdout evidence"
        return "failed", "empty output"
    payload = _parse_json_object(stdout)
    if _json_requested(command):
        if payload is None:
            return "failed", "invalid JSON output"
        problem = _envelope_problem(payload)
        if problem:
            return "failed", problem
        empty_problem = _empty_json_problem(payload)
        if empty_problem:
            return "failed", empty_problem
        if command.position == ("device", "list"):
            list_status, list_reason = _device_list_problem(stdout, device)
            return (list_status, list_reason) if list_status else ("passed", "")
        if blocked_reason:
            return "blocked", blocked_reason
        if command.position == ("device", "info"):
            if not isinstance(payload.get("data"), (dict, list)):
                return "failed", "device info has no data"
        if command.position == ("capture", "screenshot"):
            if isinstance(payload.get("data"), dict):
                data = payload["data"]
                if data.get("success") is False or data.get("captured") is False:
                    return "failed", "screenshot command reported failure"
    elif command.position == ("capture", "screenshot"):
        if blocked_reason:
            return "blocked", blocked_reason
        if re.search(r"\b(?:error|fail(?:ed|ure)?)\b", f"{stdout}\n{stderr}", re.IGNORECASE):
            return "failed", "screenshot output reported a failure"
    elif blocked_reason:
        return "blocked", blocked_reason
    if payload is not None:
        problem = _envelope_problem(payload)
        if problem:
            return "failed", problem
    return "passed", ""


def _png_problem(data: bytes) -> str:
    """Reject missing/invalid PNGs and clearly black or blank captures."""
    problem, _ = _decode_png_checked(data)
    return problem


def _decode_png_checked(data: bytes) -> tuple[str, list[bytes] | None]:
    if not data:
        return "screenshot is empty", None
    if not data.startswith(PNG_SIGNATURE):
        return "screenshot is not a PNG", None
    position = len(PNG_SIGNATURE)
    width = height = bit_depth = color_type = 0
    saw_header = False
    saw_data = False
    saw_end = False
    compressed = bytearray()
    raw_row = 0
    expected_length = 0
    while position < len(data):
        if position + 12 > len(data):
            return "screenshot PNG is truncated", None
        length = struct.unpack(">I", data[position : position + 4])[0]
        kind = data[position + 4 : position + 8]
        end = position + 12 + length
        if end > len(data):
            return "screenshot PNG is truncated", None
        chunk_data = data[position + 8 : position + 8 + length]
        expected_crc = struct.unpack(">I", data[position + 8 + length : end])[0]
        if zlib.crc32(kind + chunk_data) & 0xFFFFFFFF != expected_crc:
            return "screenshot PNG has an invalid chunk checksum", None
        if not saw_header:
            if kind != b"IHDR" or length != 13:
                return "screenshot PNG has no valid IHDR", None
            (
                width,
                height,
                bit_depth,
                color_type,
                compression,
                filtering,
                interlace,
            ) = struct.unpack(">IIBBBBB", chunk_data)
            if width == 0 or height == 0:
                return "screenshot PNG has zero dimensions", None
            if width > MAX_PNG_DIMENSION or height > MAX_PNG_DIMENSION:
                return "screenshot PNG dimensions are too large", None
            channels = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}.get(color_type)
            valid_depths = {
                0: {1, 2, 4, 8, 16},
                2: {8, 16},
                3: {1, 2, 4, 8},
                4: {8, 16},
                6: {8, 16},
            }
            if (
                channels is None
                or bit_depth not in valid_depths[color_type]
                or compression != 0
                or filtering != 0
                or interlace != 0
            ):
                return "screenshot PNG uses unsupported encoding", None
            raw_row = (width * channels * bit_depth + 7) // 8
            expected_length = (raw_row + 1) * height
            if expected_length > MAX_PNG_RAW_BYTES:
                return "screenshot PNG has an invalid image payload length", None
            saw_header = True
        elif kind == b"IHDR":
            return "screenshot PNG has duplicate IHDR", None
        elif kind == b"IDAT":
            saw_data = True
            compressed.extend(chunk_data)
        elif kind == b"IEND":
            if length != 0:
                return "screenshot PNG has invalid IEND", None
            saw_end = True
            position = end
            break
        elif kind and 65 <= kind[0] <= 90:
            return f"screenshot PNG contains unsupported critical chunk {kind!r}", None
        position = end
    if not saw_end:
        return "screenshot PNG is missing IEND", None
    if position != len(data):
        return "screenshot PNG has trailing data", None
    if not saw_data:
        return "screenshot PNG has no image data", None
    try:
        decompressor = zlib.decompressobj()
        payload = decompressor.decompress(bytes(compressed), expected_length + 1)
    except zlib.error:
        return "screenshot PNG has invalid image data", None
    if len(payload) > expected_length or decompressor.unconsumed_tail:
        return "screenshot PNG has an invalid image payload length", None
    if not decompressor.eof or decompressor.unused_data:
        return "screenshot PNG has invalid image data", None
    if len(payload) != expected_length:
        return "screenshot PNG has an invalid image payload length", None
    bytes_per_pixel = max(1, (channels * bit_depth + 7) // 8)
    previous = bytearray(raw_row)
    rows: list[bytes] = []
    offset = 0
    for _ in range(height):
        filter_type = payload[offset]
        offset += 1
        scan = bytearray(payload[offset : offset + raw_row])
        offset += raw_row
        for index in range(raw_row):
            left = scan[index - bytes_per_pixel] if index >= bytes_per_pixel else 0
            up = previous[index]
            upper_left = (
                previous[index - bytes_per_pixel] if index >= bytes_per_pixel else 0
            )
            if filter_type == 1:
                scan[index] = (scan[index] + left) & 0xFF
            elif filter_type == 2:
                scan[index] = (scan[index] + up) & 0xFF
            elif filter_type == 3:
                scan[index] = (scan[index] + ((left + up) >> 1)) & 0xFF
            elif filter_type == 4:
                estimate = left + up - upper_left
                pa = abs(estimate - left)
                pb = abs(estimate - up)
                pc = abs(estimate - upper_left)
                predictor = (
                    left
                    if pa <= pb and pa <= pc
                    else (up if pb <= pc else upper_left)
                )
                scan[index] = (scan[index] + predictor) & 0xFF
            elif filter_type != 0:
                return f"screenshot PNG uses invalid filter {filter_type}", None
        rows.append(bytes(scan))
        previous = scan
    return "", rows


def _decode_png(data: bytes) -> list[bytes] | None:
    _, rows = _decode_png_checked(data)
    return rows


def _screenshot_pixel_problem(data: bytes) -> str:
    """Detect an all-black/blank screenshot even when it is a valid PNG."""
    problem, rows = _decode_png_checked(data)
    if problem or rows is None:
        return problem
    width, height, bit_depth, color_type = struct.unpack(">IIBB", data[16:26])
    if all(byte == 0 for row in rows for byte in row):
        return "screenshot is entirely black"
    if all(byte == 255 for row in rows for byte in row):
        return "screenshot is entirely white"
    if bit_depth == 8 and color_type in (0, 2, 4, 6):
        channels = {0: 1, 2: 3, 4: 2, 6: 4}[color_type]
        colors: set[bytes] = set()
        pixel_size = channels
        ys = range(height) if height <= 16 else range(0, height, max(1, height // 16))
        xs = range(width) if width <= 16 else range(0, width, max(1, width // 16))
        for y in ys:
            row = rows[y]
            for x in xs:
                start = x * pixel_size
                if start + pixel_size <= len(row):
                    colors.add(row[start : start + pixel_size])
        if len(colors) <= 1:
            return "screenshot appears blank (single dominant color)"
    if bit_depth == 8 and color_type in (2, 6):
        luminance: set[int] = set()
        for row in rows[:: max(1, height // 16)]:
            for x in range(0, width, max(1, width // 16)):
                pos = x * (3 if color_type == 2 else 4)
                if pos + 2 < len(row):
                    luminance.add((row[pos] + row[pos + 1] + row[pos + 2]) // 3)
        if len(luminance) <= 1:
            return "screenshot appears blank (uniform luminance)"
    return ""


def _write_artifact(output_dir: Path, relative: str, data: bytes) -> dict[str, object]:
    _write_bytes_safely(output_dir, relative, data)
    return {
        "path": relative.replace(os.sep, "/"),
        "size_bytes": len(data),
        "sha256": sha256_bytes(data),
    }


def _artifact_from_existing(
    output_dir: Path, target: Path, *, kind: str
) -> dict[str, object]:
    resolved, data = _read_existing_artifact(output_dir, target)
    if not data:
        raise ValueError("artifact is empty")
    if kind == "screenshot":
        problem = _png_problem(data)
        if problem:
            raise ValueError(problem)
        pixel_problem = _screenshot_pixel_problem(data)
        if pixel_problem:
            raise ValueError(pixel_problem)
    return {
        "kind": kind,
        "path": resolved.relative_to(output_dir).as_posix(),
        "size_bytes": len(data),
        "sha256": sha256_bytes(data),
    }


def _redacted_device_info(
    device_info: dict[str, str], device: str, include_serial: bool
) -> dict[str, object]:
    result: dict[str, object] = {}
    for key, value in device_info.items():
        if key == "serial":
            continue
        result[key] = redact_text(
            value,
            include_serial=include_serial,
            requested_serial=device,
        )
    result["serial"] = device if include_serial else "[REDACTED]"
    return result


def collect(
    *,
    device: str,
    output_dir: Path,
    commands: Sequence[tuple[str, Sequence[str]]],
    include_serial: bool = False,
    pico_cli: str = "pico-cli",
    timeout: float = 30.0,
    runner: RUNNER = default_runner,
    cwd: Path | None = None,
    started_at: str | None = None,
) -> tuple[dict[str, object], int]:
    """Run read-only commands and write redacted artifacts and receipt.json."""
    if not isinstance(device, str) or not device.strip():
        raise CollectorError("--device must be a non-empty serial")
    device = device.strip()
    if not commands:
        raise CollectorError("no commands configured")
    parsed_commands = [validate_command(name, argv) for name, argv in commands]
    normalized_names: set[str] = set()
    safe_commands: list[ParsedCommand] = []
    for index, command in enumerate(parsed_commands):
        base_name = _safe_name(command.name, f"command-{index + 1}")
        safe_name = base_name
        suffix = 2
        while safe_name in normalized_names:
            safe_name = f"{base_name}-{suffix}"
            suffix += 1
        normalized_names.add(safe_name)
        safe_commands.append(
            ParsedCommand(name=safe_name, argv=command.argv, position=command.position)
        )
    parsed_commands = safe_commands
    validated_output = validate_output_dir(output_dir, cwd)

    # Validate all invocations and screenshot destinations before creating anything.
    invocations: dict[str, tuple[list[str], Path | None]] = {}
    screenshot_counter = 0
    screenshot_targets: dict[str, str] = {}
    for command in parsed_commands:
        invocation_argv, screenshot_path = _build_invocation(
            command, device, validated_output, screenshot_counter
        )
        if screenshot_path is not None:
            screenshot_key = _path_collision_key(screenshot_path, validated_output)
            if screenshot_key in screenshot_targets:
                raise CollectorError(
                    "capture screenshot --out must be unique; "
                    f"command {command.name!r} conflicts with {screenshot_targets[screenshot_key]!r}"
                )
            screenshot_targets[screenshot_key] = command.name
        invocations[command.name] = (invocation_argv, screenshot_path)
        if screenshot_path is not None:
            screenshot_counter += 1

    try:
        validated_output.mkdir(parents=True, exist_ok=True)
    except OSError as error:
        raise CollectorError(f"cannot create output directory: {error}") from error
    # Fail before any external command if reserved output targets are links or
    # otherwise unsafe to replace.
    preflight_targets = {"receipt.json", "raw/version-error.txt"}
    for command in parsed_commands:
        preflight_targets.add(f"raw/{command.name}.stdout")
        preflight_targets.add(f"raw/{command.name}.stderr")
    for relative_target in sorted(preflight_targets):
        _safe_output_target(validated_output, relative_target)
    artifact_directories = {"raw"}
    for _, screenshot_path in invocations.values():
        if screenshot_path is None:
            continue
        if not _is_relative_to(screenshot_path, validated_output):
            raise CollectorError(
                "capture screenshot --out must stay inside the external output directory"
            )
        relative_parent = screenshot_path.parent.relative_to(validated_output)
        artifact_directories.add(
            relative_parent.as_posix() if relative_parent.parts else ""
        )
    for relative_directory in sorted(artifact_directories):
        if relative_directory:
            _ensure_safe_directory(validated_output, validated_output / relative_directory)
    for _, screenshot_path in invocations.values():
        if screenshot_path is None:
            continue
        _cleanup_partial_path(screenshot_path)
    started = started_at or utc_now()
    version_error = ""
    try:
        version_proc = runner([pico_cli, "--version"], timeout)
        version_ok = int(version_proc.returncode) == 0 and bool(
            (version_proc.stdout or "").strip()
        )
    except Exception as error:
        version_ok = False
        version_proc = None
        version_error = f"{type(error).__name__}: {error}"
    tool_version = (
        version_proc.stdout.strip().splitlines()[0] if version_ok and version_proc else "unknown"
    )
    redacted_version_error = redact_text(
        version_error,
        include_serial=include_serial,
        requested_serial=device,
    )
    redacted_tool_version = redact_text(
        tool_version,
        include_serial=include_serial,
        requested_serial=device,
    )
    if tool_version != "unknown" and not redacted_tool_version.strip():
        redacted_tool_version = "unknown"

    artifacts: list[dict[str, object]] = []
    command_records: list[dict[str, object]] = []
    device_info: dict[str, str] = {}
    failed = not version_ok
    blocked = False
    if not version_ok:
        artifacts.append(
            _write_artifact(
                validated_output,
                "raw/version-error.txt",
                (
                    f"pico-cli --version failed with exit code "
                    f"{getattr(version_proc, 'returncode', 'unavailable')}\n"
                    + (f"{redacted_version_error}\n" if redacted_version_error else "")
                ).encode("utf-8"),
            )
        )

    for command in parsed_commands:
        argv, screenshot_path = invocations[command.name]
        full_argv = [pico_cli, *argv]
        command_started = utc_now()
        try:
            proc = runner(full_argv, timeout)
            exit_code = int(proc.returncode)
            stdout_raw = proc.stdout or ""
            stderr_raw = proc.stderr or ""
        except (OSError, subprocess.SubprocessError, ValueError, TypeError) as error:
            exit_code = 1
            stdout_raw = ""
            stderr_raw = f"{type(error).__name__}: {error}"
        except Exception as error:
            exit_code = 1
            stdout_raw = ""
            stderr_raw = f"runner failure: {type(error).__name__}: {error}"
        command_finished = utc_now()

        status, reason = _command_status(
            command, exit_code, stdout_raw, stderr_raw, device=device
        )

        redacted_stdout = redact_json_output(
            stdout_raw, include_serial=include_serial, requested_serial=device
        )
        redacted_stderr = redact_text(
            stderr_raw, include_serial=include_serial, requested_serial=device
        )
        stdout_path = f"raw/{command.name}.stdout"
        stderr_path = f"raw/{command.name}.stderr"
        stdout_artifact = _write_artifact(
            validated_output, stdout_path, redacted_stdout.encode("utf-8")
        )
        stderr_artifact = _write_artifact(
            validated_output, stderr_path, redacted_stderr.encode("utf-8")
        )
        artifacts.extend(
            [
                {"kind": "stdout", **stdout_artifact},
                {"kind": "stderr", **stderr_artifact},
            ]
        )

        if command.position == ("device", "info") and status == "passed":
            try:
                extracted = extract_device_info(stdout_raw)
            except ValueError as error:
                status, reason = "failed", f"device info parse failure: {error}"
            else:
                if not all(extracted.get(key) for key in ("model", "os", "abi")):
                    status, reason = "failed", "device info missing model/OS/ABI"
                elif extracted.get("serial") and extracted["serial"] != device:
                    status, reason = "failed", "device info serial does not match --device"
                else:
                    device_info = extracted

        if screenshot_path is not None and status == "passed":
            try:
                artifacts.append(
                    _artifact_from_existing(validated_output, screenshot_path, kind="screenshot")
                )
            except (OSError, ValueError) as error:
                status, reason = "failed", f"screenshot artifact unavailable: {error}"
        if screenshot_path is not None:
            # Failed or blocked captures still leave verifiable raw evidence
            # when the file exists, but never count toward a passed receipt.
            existing_paths = {item.get("path") for item in artifacts}
            relative_path = (
                screenshot_path.relative_to(validated_output).as_posix()
                if _is_relative_to(screenshot_path, validated_output)
                else ""
            )
            if relative_path and relative_path not in existing_paths:
                try:
                    _, screenshot_bytes = _read_existing_artifact(
                        validated_output, screenshot_path
                    )
                except (OSError, ValueError) as error:
                    if os.path.lexists(screenshot_path):
                        status, reason = "failed", f"screenshot artifact unsafe or unreadable: {error}"
                else:
                    artifacts.append(
                        {
                            "kind": "screenshot",
                            "path": relative_path,
                            "size_bytes": len(screenshot_bytes),
                            "sha256": sha256_bytes(screenshot_bytes),
                        }
                    )

        if status == "failed":
            failed = True
        elif status == "blocked":
            blocked = True

        record: dict[str, object] = {
            "name": command.name,
            "position": list(command.position),
            "argv": [
                redact_text(part, include_serial=include_serial, requested_serial=device)
                for part in full_argv
            ],
            "exit_code": exit_code,
            "started_at": command_started,
            "finished_at": command_finished,
            "stdout_path": stdout_path,
            "stderr_path": stderr_path,
            "stdout_sha256": stdout_artifact["sha256"],
            "stderr_sha256": stderr_artifact["sha256"],
            "status": status,
            "reason": reason,
        }
        if command.position == ("capture", "screenshot") and screenshot_path is not None:
            record["screenshot_path"] = (
                screenshot_path.relative_to(validated_output).as_posix()
                if _is_relative_to(screenshot_path, validated_output)
                else ""
            )
        command_records.append(record)

    if failed:
        final_status, exit_code = "failed", 1
    elif blocked:
        final_status, exit_code = "blocked", 2
    elif not all(device_info.get(key) for key in ("model", "os", "abi")):
        final_status, exit_code = "unverified", 2
    else:
        final_status, exit_code = "passed", 0

    receipt: dict[str, object] = {
        "schema_version": RECEIPT_SCHEMA_VERSION,
        "script_version": SCRIPT_VERSION,
        "artifact_hash_scope": ARTIFACT_HASH_SCOPE,
        "tool_version": redacted_tool_version,
        "started_at": started,
        "finished_at": utc_now(),
        "status": final_status,
        "exit_code": exit_code,
        "include_serial": include_serial,
        "device": _redacted_device_info(device_info, device, include_serial),
        "commands": command_records,
        "artifacts": artifacts,
        "screenshot_captured": any(
            item.get("status") == "passed"
            and item.get("position") == ["capture", "screenshot"]
            for item in command_records
        ),
        "counts": {
            "total": len(command_records),
            "passed": sum(1 for item in command_records if item["status"] == "passed"),
            "failed": sum(1 for item in command_records if item["status"] == "failed"),
            "blocked": sum(1 for item in command_records if item["status"] == "blocked"),
            "unverified": sum(1 for item in command_records if item["status"] == "unverified"),
        },
    }
    receipt_bytes = (json.dumps(receipt, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    _write_bytes_safely(validated_output, "receipt.json", receipt_bytes)
    receipt_sha256 = sha256_bytes(receipt_bytes)
    receipt["receipt_sha256"] = receipt_sha256
    receipt_bytes = (json.dumps(receipt, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    _write_bytes_safely(validated_output, "receipt.json", receipt_bytes)
    return receipt, exit_code


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Collect read-only PICO device evidence into an external output directory."
    )
    parser.add_argument("--device", required=True, help="Explicit ADB/PICO device serial")
    parser.add_argument("--output-dir", required=True, type=Path, help="Directory outside Git")
    parser.add_argument(
        "--commands",
        help="Optional JSON list of argv arrays or {name, argv} objects; defaults to passive queries",
    )
    parser.add_argument("--include-serial", action="store_true", help="Include device serial in receipt")
    parser.add_argument("--pico-cli", default="pico-cli", help="pico-cli executable path/name")
    parser.add_argument(
        "--timeout",
        type=float,
        default=30.0,
        help="Per-command timeout in seconds",
    )
    parser.add_argument("--json", action="store_true", dest="json_summary", help="Print JSON summary")
    return parser


def main(
    argv: Sequence[str] | None = None,
    *,
    runner: RUNNER = default_runner,
    cwd: Path | None = None,
) -> int:
    parser = build_parser()
    args = None
    try:
        args = parser.parse_args(argv)
        if not math.isfinite(args.timeout) or args.timeout <= 0:
            raise CollectorError("--timeout must be positive")
        commands = (
            parse_command_manifest(args.commands) if args.commands else list(DEFAULT_COMMANDS)
        )
        receipt, exit_code = collect(
            device=args.device,
            output_dir=args.output_dir,
            commands=commands,
            include_serial=args.include_serial,
            pico_cli=args.pico_cli,
            timeout=args.timeout,
            runner=runner,
            cwd=cwd,
        )
    except CollectorError as error:
        if args is not None and args.json_summary:
            print(json.dumps({"status": "failed", "errors": [error.message]}, ensure_ascii=False))
        else:
            print(f"ERROR: {error.message}", file=sys.stderr)
        return error.exit_code
    if args.json_summary:
        print(
            json.dumps(
                {
                    "status": receipt["status"],
                    "exit_code": receipt["exit_code"],
                    "receipt_path": str((args.output_dir / "receipt.json").resolve()),
                    "counts": receipt["counts"],
                    "errors": [
                        item["reason"] for item in receipt["commands"] if item["reason"]
                    ],
                },
                ensure_ascii=False,
            )
        )
    else:
        print(f"{receipt['status'].upper()}: {receipt['counts']} -> {args.output_dir / 'receipt.json'}")
    return exit_code


if __name__ == "__main__":
    sys.exit(main())
