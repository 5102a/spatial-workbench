"""Validate a KR3.1 P0 acceptance receipt without network access or writes.

Ed25519 verification proves that the receipt's public key, fingerprint, signature,
and canonical review payload are internally consistent. It does not establish that
the reviewer identity is trusted: a caller that needs identity assurance must
provide an external trusted-public-key allowlist or reviewer manifest.
"""

import argparse
import base64
import binascii
from datetime import datetime
import hashlib
import ipaddress
import json
from pathlib import Path, PurePosixPath
import re
import sys
import unicodedata

SCHEMA_VERSION = "kr31-receipt/v1"
SHA40 = re.compile(r"^[0-9a-f]{40}$")
SHA256 = re.compile(r"^[0-9a-f]{64}$")
HEX64 = re.compile(r"^[0-9a-f]{64}$")
REPO = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
BRANCH = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._/-]*$")
IDENTIFIER = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
SIGNATURE_ALGORITHMS = {
    "ed25519", "ed25519-sha256", "ecdsa", "ecdsa-sha256",
    "rsa", "rsa-sha256", "sigstore", "cosign", "gpg",
}
ED25519_ALGORITHMS = {"ed25519", "ed25519-sha256"}
ED25519_Q = 2**255 - 19
ED25519_L = 2**252 + 27742317777372353535851937790883648493
ED25519_D = (-121665 * pow(121666, ED25519_Q - 2, ED25519_Q)) % ED25519_Q
ED25519_I = pow(2, (ED25519_Q - 1) // 4, ED25519_Q)
ED25519_IDENTITY = (0, 1)
ED25519_BASE = (
    15112221349535400772501151409588531511454012693041857206046113283949847762202,
    46316835694926478169428394003475163141307993866256225615783033603165251855960,
)
ED25519_SIGNING_FIELDS = (
    "reviewer",
    "role",
    "reviewed_head_sha",
    "reviewed_base_sha",
    "reviewed_tree_sha",
    "decision",
    "complete",
    "report_path",
    "report_sha256",
    "public_key",
    "public_key_fingerprint",
    "signed_at",
)
MAX_JSON_DEPTH = 64
WINDOWS_RESERVED_NAMES = {
    "CON", "PRN", "AUX", "NUL",
    *(f"COM{index}" for index in range(1, 10)),
    *(f"LPT{index}" for index in range(1, 10)),
}
WINDOWS_ILLEGAL_CHARS = re.compile(r'[<>:"|?*\x00-\x1f]')
ALLOWED_RUNNERS = {"github-hosted", "local-isolated"}
ALLOWED_RESULTS = {"passed", "failed", "blocked", "not_run"}
ALLOWED_DECISIONS = {"CLEAN", "FINDINGS", "INCOMPLETE"}
ALLOWED_CONCLUSIONS = {"accepted", "rejected", "blocked", "unverified"}
ALLOWED_PROVENANCE = {"automated-capture", "reviewer-generated"}
ALLOWED_DEVICE_KEYS = {
    "model", "os", "android_api", "api", "pico_os", "abi", "alias", "device_alias",
}
MAX_COMMAND_NODES = 256
MAX_ARGV_DEPTH = 64
SENSITIVE_KEY_EXACT = {
    "token", "access_token", "refresh_token", "auth_token", "id_token",
    "api_key", "apikey", "secret", "client_secret", "password", "passwd", "pwd",
    "cookie", "cookies", "set_cookie", "authorization", "proxy_authorization",
    "private_key", "credential", "credentials", "serial", "serial_number",
    "device_serial", "hardware_serial", "imei", "meid", "sn", "mac",
    "mac_address", "ip", "ip_address", "public_ip", "email", "phone",
    "device_sn", "device_sns", "device_mac", "device_mac_address",
    "wifi_mac_address", "mac_addresses", "device_ip", "device_ip_address",
    "device_imei", "device_meid", "passphrase", "passcode", "pin", "pincode",
    "pin_code", "device_serial_number", "ip_addresses",
    "privkey", "priv_key", "private_key_hex", "signing_key", "session_key",
    "ipv4", "ipv6", "ip_addr", "client_ip", "host_ip", "local_ip", "wifi_ip",
    "mac_addr", "bt_mac", "eth_mac", "ssh_key", "auth_key",
    "login_pass", "auth_pass", "db_pass", "user_pass", "admin_pass",
    "wifi_pass", "ssh_pass", "root_pass", "access_code", "auth_code",
    "otp", "mfa", "mfa_code", "totp",
    "wifimac", "btmac", "ethmac", "clientip", "hostip", "publicip", "privateip",
    "hwaddr", "bssid", "wpa_psk", "device_pw", "jwt", "bearer", "session_id",
    "sessionid", "hmac_key", "passw0rd", "puk", "android_id", "androidid", "udid",
    "imsi", "oaid", "vaid", "aaid", "ssid", "geo", "latitude", "longitude",
}
SENSITIVE_KEY_SEGMENTS = {
    "token", "cookie", "cookies", "password", "passwd", "pwd", "authorization",
    "secret", "serial", "imei", "meid", "credential", "credentials", "email",
    "phone", "apikey", "sn", "sns", "mac", "macs", "ip", "ipv4", "ipv6",
    "ipaddr", "macaddr", "passphrase", "passphrases",
    "passcode", "passcodes", "pin", "pins", "pincode", "pincodes", "privkey",
    "privatekey", "signingkey", "sessionkey", "otp", "mfa", "totp",
    "jwt", "bearer", "bssid", "hwaddr", "udid", "puk", "psk",
    "imsi", "oaid", "vaid", "aaid", "ssid", "geo", "latitude", "longitude",
}
SENSITIVE_KEY_PHRASES = (
    "private_key", "priv_key", "api_key", "access_key", "secret_key", "signing_key",
    "encryption_key", "client_secret", "auth_header", "authorization_header",
    "ssh_key", "auth_key", "passphrase", "passcode", "pin_code", "pincode",
    "pass_phrase", "pass_code", "device_serial", "hardware_serial",
    "serial_number", "device_sn", "device_mac", "device_ip", "mac_address",
    "ip_address", "mac_addr", "ip_addr", "login_pass", "access_code",
    "auth_code", "mfa_code", "session_key", "license_key", "recovery_key",
    "backup_key", "wpa_psk", "hmac_key", "session_id", "android_id", "device_pw",
    "wifi_mac", "bt_mac", "eth_mac", "client_ip", "host_ip", "public_ip",
    "private_ip", "passw0rd", "geo_location", "geo_lat", "geo_lng",
)
SENSITIVE_FIELD_FRAGMENTS = (
    "token", "password", "passwd", "secret", "apikey", "privatekey", "privkey",
    "authorization", "credential", "cookie", "serial", "imei", "meid",
    "passphrase", "passcode", "pincode", "macaddress", "ipaddress",
    "macaddr", "ipaddr", "devicesn", "devicemac", "deviceip", "manualpass",
    "signingkey", "accesskey", "secretkey", "sessionkey", "loginpass",
    "accesscode", "authcode", "mfacode",
    "wifimac", "btmac", "ethmac", "clientip", "hostip", "publicip", "privateip",
    "hwaddr", "bssid", "wpapsk", "devicepw", "hmackey", "sessionid", "androidid",
    "udid", "puk", "passw0rd", "bearer", "jwt",
    "imsi", "oaid", "vaid", "aaid", "ssid", "geo", "latitude", "longitude",
)
# Two-letter identifiers would match unrelated words as substrings ("sn" inside
# "snmp_enabled" or "snapshot"), so these match only the whole compacted key
# after case/separator folding (e.g. "sn", "s_n", "sN" all fold to "sn") or two
# adjacent folded fragments ("s" + "n" in "s_n_id" / "s_n_hash" / "s_n_value").
SENSITIVE_COMPACT_KEYS = {"sn"}
# A field that records a derived/descriptive form (digest, count, scheme, ...)
# of an identifier instead of the raw value stays auditable under the runbook's
# redaction rule. Only these identifier stems with a derived suffix are exempt;
# the raw field names and every other sensitive key stay rejected.
DERIVED_KEY_STEMS = (
    "hwaddr", "bssid", "jwt", "bearer", "sessionid", "hmac", "puk",
    "androidid", "udid", "devicepw", "passw0rd",
)
DERIVED_KEY_SUFFIXES = (
    "hash", "digest", "fingerprint", "count", "algorithm", "scheme",
    "policy", "reference", "keyid",
)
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
    "manualpass", "manual_passed", "manual_pass_marker", "handfilled",
)
PLACEHOLDER_SIGNATURES = {
    "unsigned", "none", "null", "n/a", "na", "todo", "tbd", "placeholder",
    "manual", "self", "unsigned-review", "not-signed", "ed25519:base64...",
    "ed25519:base64", "signature", "sig",
}
SHELLS = {
    "sh", "bash", "zsh", "dash", "ksh", "fish", "ash", "csh", "tcsh",
    "cmd", "powershell", "pwsh",
}
POSIX_SHELLS = {"sh", "bash", "zsh", "dash", "ksh", "fish", "ash", "csh", "tcsh"}
POWERSHELL_SHELLS = {"powershell", "pwsh"}
# powershell.exe and pwsh resolve parameters by unique prefix, so every prefix of
# a parameter name is a valid spelling. "value" parameters consume one operand.
POWERSHELL_PARAMETERS = {
    "command": "value",
    "encodedcommand": "value",
    "file": "value",
    "executionpolicy": "value",
    "inputformat": "value",
    "outputformat": "value",
    "windowstyle": "value",
    "workingdirectory": "value",
    "help": "switch",
    "mta": "switch",
    "noexit": "switch",
    "nologo": "switch",
    "noninteractive": "switch",
    "noprofile": "switch",
    "sta": "switch",
    "version": "switch",
}
SUPPRESSION = re.compile(
    r"@(?:Ignore|Disabled|Suppress(?:Warnings)?|unittest\.skip\w*)\b"
    r"|@[A-Za-z_][\w.]*\s*\([^)]*\benabled\s*=\s*false\b"
    r"|\b(?:pytest\.mark\.(?:skip(?:if)?|xfail)|pytest\.skip|unittest\.skip\w*"
    r"|self\.skipTest|xfail)\b"
    r"|\b(?:it|test|describe|suite|context)\s*\.\s*skip\b"
    r"|\bassume(?:True\s*\(\s*false\s*\)|False\s*\(\s*true\s*\))"
    r"|\|\|\s*(?:true\b|:(?:\s|$)|\bexit\s+0\b)|continue-on-error\s*:\s*true\b"
    r"|(?:^|\s)--skip(?:-tests)?\b|\b(?:skipTests|skip_tests|ignoreFailures|ignore_failures)\b"
    r"|\bmaven\.test\.skip(?:Tests)?\b|(?:^|\s)-[A-Za-z]*skip[A-Za-z]*(?:=|\b)"
    r"|(?:^|\s)-[A-Za-z]*ignore[A-Za-z]*failures[A-Za-z]*(?:=|\b)"
    r"|(?:^|\s)-x\s+test\b",
    re.IGNORECASE,
)
SUPPRESSION_FLAGS = (
    "--skip-tests",
    "--skip-tests=true",
    "--no-tests",
    "--ignore-failures",
    "--xfail",
)
TEST_GATING_ENV = {
    "PYTEST_ADDOPTS",
    "PYTEST_PLUGINS",
    "PYTEST_DISABLE_PLUGIN_AUTOLOAD",
}
LAUNCHER_UNPARSED = "--unparsed-wrapper-option"
UV_VALUE_OPTIONS = {
    "-p", "-C", "--python", "--cache-dir", "--directory", "--project",
    "--config-file", "--color", "--index-url", "--extra-index-url",
    "--find-links", "--default-index", "--index", "--resolution",
    "--prerelease", "--python-preference", "--keyring-provider",
    "--link-mode", "--exclude-newer", "--fork-strategy", "--index-strategy",
    "--refresh-package", "--constraint", "-c", "--override", "--group",
    "--extra", "--with", "--with-editable", "--with-requirements",
    "--env-file", "--from", "--package", "--script", "--gui-script",
    "--python-platform", "--python-version", "--torch-backend",
    "--build-constraint", "--no-binary", "--only-binary",
    "--upgrade-package", "-P", "--allow-insecure-host",
}
UV_SWITCHES = {
    "-q", "--quiet", "-v", "--verbose", "-vv", "-V", "--version",
    "--ansi", "--no-ansi", "--native-tls", "--no-native-tls",
    "--no-cache", "--offline", "--no-progress",
    "--no-config", "--isolated", "--system", "--managed-python",
    "--no-managed-python", "--no-python-downloads", "--preview",
    "--no-build-isolation", "--no-sync", "--all-extras", "--no-dev",
    "--no-default-groups", "--all-groups", "--frozen", "--locked",
    "--no-package", "--reinstall", "--no-editable", "--exact",
    "--no-project", "--dry-run", "--show-resolution", "--module", "-m",
    "--active", "--no-active", "--with-pip", "--compile-bytecode",
    "--no-compile-bytecode", "--no-deps", "--no-build",
    "--no-install-project", "--no-install-workspace", "--upgrade", "-U",
}
POETRY_GLOBAL_SWITCHES = {
    "-q", "--quiet", "-v", "--verbose", "-vv", "-vvv", "-V", "--version",
    "-n", "--no-interaction", "--no-ansi", "--ansi", "--no-plugins", "--no-cache",
}
POETRY_GLOBAL_VALUE_OPTIONS = {
    "-C", "--directory", "--project", "--config-file",
}
POETRY_RUN_SWITCHES = {
    "-q", "--quiet", "-v", "--verbose", "-vv", "-vvv", "-n", "--no-interaction",
    "--no-ansi", "--ansi", "--no-plugins", "--no-cache", "--all-extras",
    "--all-groups", "--no-dev", "--only-dev", "--with-dev", "--no-root",
    "--no-directory", "--skip-install", "-s", "--sync", "--compile",
    "--no-compile", "--install", "--no-install", "--frozen", "--locked",
}
POETRY_RUN_VALUE_OPTIONS = {
    "--with", "--without", "--only", "--extra", "--group", "--python", "-p",
    "--directory", "-C", "--project", "--config-file",
}
NPM_STYLE_GLOBAL_VALUE_OPTIONS = {
    "-p", "--package", "--cache", "--prefix", "--userconfig", "--globalconfig",
    "--registry", "--node-options", "--workspace", "-w", "--dir", "-C",
    "--cwd", "--filter", "-F", "--workspace-dir", "--config", "--cache-dir",
    "--shell", "--loglevel", "--include", "--omit", "--call",
}
NPM_STYLE_GLOBAL_SWITCHES = {
    "-y", "--yes", "-q", "--quiet", "-s", "--silent", "-v", "--verbose",
    "--no-install", "--ignore-existing", "--prefer-offline", "--prefer-online",
    "--offline", "--no-audit", "--no-fund", "--save-dev", "-D",
    "--recursive", "-r", "--workspace-root", "--bun", "--force",
    "--frozen-lockfile", "--ignore-engines", "--cli",
}
APP_RUNNER_VALUE_OPTIONS = {
    "--spec", "--python", "--pip-args", "--index-url", "--extra-index-url",
    "--path", "--editable", "--cache-dir",
}
APP_RUNNER_SWITCHES = {
    "-q", "--quiet", "-v", "--verbose", "--force", "--include-deps",
    "--no-cache", "--install", "--system-site-packages", "--three", "--two",
    "--site-packages", "--ignore-pipfile", "--deploy",
}
GRADLE_EXECUTABLES = {"gradle", "gradlew", "gradlew.sh"}
PYTEST_EXECUTABLES = {"pytest", "py.test"}
PYTEST_VERSIONED = re.compile(r"^pytest-\d+(?:\.\d+)*$")
PYTHON_EXECUTABLE = re.compile(r"^(?:py|pypy3?|pythonw?)(?:\d+(?:\.\d+)*)?t?$")
PYTHON_INLINE_RISK = re.compile(
    r"(?i)\b(?:pytest|unittest|gradle|gradlew|subprocess|os\.(?:system|popen|exec\w*)"
    r"|importlib|__import__|runpy|pty|getattr\s*\(|globals\s*\(\s*\)|compile\s*\("
    r"|__builtins__|exec\s*\(|eval\s*\()"
)
UNITTEST_FILTER_FLAGS = {
    "-k", "-p", "--pattern", "-s", "--start-directory",
    "-t", "--top-level-directory",
}
UNITTEST_FILTER_PREFIXES = (
    "-k", "-p", "-s", "-t", "--pattern=", "--start-directory=",
    "--top-level-directory=",
)
GRADLE_TEST_PROPERTY = re.compile(r"(?i)^-(?:d|p)test[a-z0-9_.-]*")
TEST_LAUNCHERS = {"pdm", "hatch", "conda", "tox", "nox"}
UNINSPECTABLE_FILTER_TOKENS = {
    "-k", "--ignore", "--ignore-glob", "--deselect", "--lf", "--last-failed",
    "--ff", "--failed-first", "--sw", "--stepwise", "--xfail", "--runxfail",
    "--suppress-no-test-exit-code", "--collect-only", "--co", "-x",
    "--override-ini", "--plugin", "--config-file", "--pyargs", "--confcutdir",
    "--rootdir", "--basetemp", "--import-mode", "--continue-on-collection-errors",
    "--pattern", "--start-directory", "--top-level-directory",
    "--tests", "--test", "--exclude-task", "--exclude-tests", "--exclude-task-from",
}
UNINSPECTABLE_FILTER_PREFIXES = (
    "-k", "--ignore=", "--ignore-glob=", "--deselect=", "--override-ini=",
    "--plugin=", "--config-file=", "--pyargs", "--confcutdir=", "--rootdir=",
    "--basetemp=", "--import-mode=", "--collect-only=",
    "--tests=", "--test=", "--exclude-task=", "--exclude-tests=",
    "--exclude-task-from=", "--pattern=", "--start-directory=",
    "--top-level-directory=",
)
UNINSPECTABLE_FILTER_EMBEDDED = re.compile(
    r"(?i)(?:^|[\s=])(?:-k|--ignore|--deselect|--tests|--exclude-task"
    r"|--exclude-tests|--collect-only|-x)(?:$|[\s=])"
)
SCRIPT_RUNNER_NAME = re.compile(r"(?i)(?:pytest|py\.test|gradlew?|unittest)")
SCRIPT_UNINSPECTABLE = "--uninspectable-script"
WRAPPED_LAUNCHERS = {
    "uv", "uvx", "poetry", "pipx", "pipenv", "pnpm", "npm", "yarn", "npx", "bunx",
    "find", "xargs", "command", "exec", "env",
}
TEST_LAUNCHER_SWITCHES = {
    "pdm": {
        "-q", "--quiet", "-v", "--verbose", "-h", "--help", "-V", "--version",
        "--no-cache", "--no-lock", "--frozen-lockfile", "--use-env", "--no-self",
        "--no-isolation", "--clean", "--no-editable",
    },
    "hatch": {
        "-q", "--quiet", "-v", "--verbose", "-h", "--help", "-V", "--version",
        "--no-color", "--color", "--no-cache", "--no-envs", "--force", "--clean",
    },
    "conda": {
        "-V", "--version", "-h", "--help", "--json", "-q", "--quiet", "-v",
        "--verbose", "-y", "--yes", "--no-plugins", "--no-default-pkgs",
        "--override-channels", "--show-channel-urls", "--offline",
    },
    "tox": {
        "-v", "--verbose", "-q", "--quiet", "-h", "--help", "--version",
        "--no-provision", "--skip-pkg-install", "--develop", "--recreate", "-r",
        "--list-dependencies", "--parallel-no-spinner", "--no-spinner",
    },
    "nox": {
        "-v", "--verbose", "-q", "--quiet", "-h", "--help", "--version",
        "-r", "--reuse-existing-virtualenvs", "--no-install", "--install-only",
        "--list", "--list-sessions", "--stop-on-first-error",
        "--no-error-on-missing-interpreters", "-R", "--no-venv",
    },
}
TEST_LAUNCHER_VALUE_OPTIONS = {
    "pdm": {"-p", "--project", "--config", "--python", "--lockfile", "--cache-dir"},
    "hatch": {"--config", "--project", "--cache-dir", "--data-dir", "--dir", "--env"},
    "conda": {
        "-n", "--name", "-p", "--prefix", "--config-file", "--cwd", "--envs-path",
        "--solver", "-c", "--channel",
    },
    "tox": {
        "-e", "--envlist", "-c", "--conf", "--result-json", "-p", "--parallel",
        "-x", "--override", "--root", "--workdir", "--devenv", "--package",
    },
    "nox": {
        "-s", "--session", "-f", "--force-python", "--noxfile", "-p", "--python",
        "--default-venv-backend", "--venv-backend", "--envdir",
    },
}
TEST_LAUNCHER_RUN_SWITCHES = {
    "pdm": {
        "-s", "--site-packages", "--no-lock", "--frozen-lockfile", "--clean",
        "-v", "--verbose", "-q", "--quiet", "--no-self", "--no-isolation",
    },
    "hatch": {"--force", "--clean", "--no-cache", "-v", "--verbose", "-q", "--quiet"},
    "conda": {
        "--no-capture-output", "--live-stream", "--no-rc",
        "--debug-wrapper-scripts", "--dev",
    },
}
TEST_LAUNCHER_RUN_VALUE_OPTIONS = {
    "pdm": {"--venv", "-p", "--project", "--config", "--python"},
    "hatch": {"--env", "-e", "--project", "--config", "--python", "--path"},
    "conda": {"-n", "--name", "-p", "--prefix", "--cwd", "--executable", "--envs-path"},
}
ENV_ASSIGNMENT = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")
PYTEST_FILTER_FLAGS = {
    "-k", "-m", "--ignore", "--ignore-glob", "--deselect", "--lf",
    "--last-failed", "--ff", "--failed-first", "--sw", "--stepwise",
    "--xfail", "--runxfail", "--suppress-no-test-exit-code",
    "--collect-only", "--co", "-o", "--override-ini", "-p", "--plugin",
    "-c", "--config-file", "--pyargs", "--confcutdir", "--rootdir",
    "--basetemp", "--import-mode", "--continue-on-collection-errors",
}
PYTEST_FILTER_PREFIXES = (
    "--ignore=", "--ignore-glob=", "--deselect=", "-k", "-m",
    "-o", "--override-ini", "-p", "--plugin", "-c", "--config-file",
    "--pyargs", "--confcutdir", "--rootdir", "--basetemp", "--import-mode",
    "--lf", "--last-failed", "--ff", "--failed-first", "--sw", "--stepwise", "--xfail",
    "--runxfail", "--suppress-no-test-exit-code", "--collect-only=",
    "--continue-on-collection-errors",
)
POSIX_OPTION_VALUE_FLAGS = {"-o", "+o", "-O", "+O"}
POSIX_LONG_VALUE_OPTIONS = {"--rcfile", "--init-file"}
POSIX_LONG_SWITCHES = {
    "--login", "--noprofile", "--norc", "--posix", "--verbose",
    "--restricted", "--debugger", "--noediting", "--noglob", "--nohup",
    "--help", "--version", "--interactive", "--noexec", "--no-rcs",
    "--emacs", "--vi", "--dump-strings", "--dump-po-strings",
    "--dump-functions", "--pretty-print",
}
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
JWT = re.compile(
    r"(?<![A-Za-z0-9_-])eyJ[A-Za-z0-9_=-]{2,}\.[A-Za-z0-9_=-]{2,}\.[A-Za-z0-9_=-]{2,}(?![A-Za-z0-9_-])"
)
# A bare three-segment token without an eyJ header cannot be proven safe.
OPAQUE_TOKEN = re.compile(
    r"(?<![A-Za-z0-9_.-])[A-Za-z0-9_=-]{16,}\.[A-Za-z0-9_=-]{16,}\.[A-Za-z0-9_=-]{16,}(?![A-Za-z0-9_.-])"
)
AUTH_HEADER = re.compile(
    r"(?i)\b(?:authorization|proxy-authorization|cookie|set-cookie)\s*:\s*\S+"
)
BEARER = re.compile(r"(?i)\b(?:bearer|basic)\s+[A-Za-z0-9._~+/=-]{12,}")
ASSIGNMENT = re.compile(
    r"(?i)(?<![a-z0-9])(?:[a-z0-9_-]*(?:passwords?|passwd|pwd|tokens?|secrets?|cookies?)"
    r"|api[_-]?keys?|authorization|credentials?"
    r"|passphrases?|passcodes?|pins?|jwt|bearer|session[_-]?id|hmac[_-]?key"
    r"|wpa[_-]?psk|device[_-]?pw|bssid|hwaddr|udid|android[_-]?id|device[_-]?sn"
    r"|(?:wifi|bt|eth)[_-]?mac|mac[_-]?addr(?:ess)?"
    r"|(?:client|host|public|private)[_-]?ip|ip[_-]?addr(?:ess)?)"
    r"\s*[:=]\s*[\"']?[^\s\"',;&]{4,}"
)
URL_CREDENTIALS = re.compile(r"(?i)\b[a-z][a-z0-9+.-]*://[^/\s:@]+:[^/\s@]+@")
PERSONAL_PATH = re.compile(
    r"(?i)(?:[A-Za-z]:[\\/]Users[\\/][^\\/\s]+|/(?:Users|home)/[^/\s]+)"
)
SERIAL_ASSIGNMENT = re.compile(
    r"(?i)\b(?:serial(?:[_-]?number)?|device[_-]?serial|device[_-]?sn|sn|imei|meid)"
    r"\s*[:=]\s*[\"']?[A-Za-z0-9-]{4,}"
)
SERIAL_LABEL = re.compile(r"(?i)\b(?:s/n|sn)\s*[:#]?\s*[A-Z0-9-]{8,}\b")
IMEI_NUMBER = re.compile(r"(?<!\d)\d{14,15}(?!\d)")
MAC_ADDRESS = re.compile(r"(?i)\b(?:[0-9a-f]{2}:){5}[0-9a-f]{2}\b")
MAC_ADDRESS_HYPHEN = re.compile(
    r"(?i)(?<![0-9a-f:-])(?:[0-9a-f]{2}-){5}[0-9a-f]{2}(?![0-9a-f:-])"
)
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
    if set(value) == {"0"}:
        add_error(errors, field, "placeholder all-zero SHA is not allowed")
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
    if WINDOWS_ILLEGAL_CHARS.search(value):
        add_error(errors, field, "contains Windows-illegal path characters")
        return False
    raw_parts = value.split("/")
    if any(part == "" for part in raw_parts):
        add_error(errors, field, "path contains an empty segment")
        return False
    if any(part == "." for part in raw_parts) and not (allow_dot and value == "."):
        add_error(errors, field, "path contains a dot segment")
        return False
    path = PurePosixPath(value)
    if path.is_absolute() or any(part == ".." for part in path.parts):
        add_error(errors, field, "path must stay within the evidence root")
        return False
    for part in path.parts:
        if part.endswith((" ", ".")):
            add_error(errors, field, "path segment must not end with a space or dot")
            return False
        if part.split(".", 1)[0].upper() in WINDOWS_RESERVED_NAMES:
            add_error(errors, field, "path uses a Windows reserved device name")
            return False
    if not allow_dot and (value in {".", "./"} or not path.parts):
        add_error(errors, field, "expected a file path, not the root directory")
        return False
    return True


def normalize_key(key):
    key = unicodedata.normalize("NFKC", key)
    separated = re.sub(
        r"(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])",
        "_",
        key,
    )
    return re.sub(r"[^a-z0-9]+", "_", separated.lower()).strip("_")


def is_derived_field_key(normalized):
    compact = normalized.replace("_", "")
    for suffix in DERIVED_KEY_SUFFIXES:
        if compact.endswith(suffix) and len(compact) > len(suffix):
            if compact[: -len(suffix)] in DERIVED_KEY_STEMS:
                return True
    return False


def is_sensitive_key(normalized):
    if is_derived_field_key(normalized):
        return False
    variants = {normalized}
    for candidate in list(variants):
        if candidate.endswith("ies") and len(candidate) > 3:
            variants.add(candidate[:-3] + "y")
        if candidate.endswith("es") and len(candidate) > 2:
            variants.add(candidate[:-2])
        if candidate.endswith("s") and len(candidate) > 1:
            variants.add(candidate[:-1])
    if any(variant in SENSITIVE_KEY_EXACT for variant in variants):
        return True
    if any(phrase in variant for variant in variants for phrase in SENSITIVE_KEY_PHRASES):
        return True
    compact_variants = {variant.replace("_", "") for variant in variants}
    if any(compact in SENSITIVE_COMPACT_KEYS for compact in compact_variants):
        return True
    if any(
        fragment in variant
        for variant in compact_variants
        for fragment in SENSITIVE_FIELD_FRAGMENTS
    ):
        return True
    for variant in variants:
        parts = variant.split("_")
        for part in parts:
            if part in SENSITIVE_KEY_SEGMENTS:
                return True
            candidates = {part}
            if part.endswith("ies") and len(part) > 3:
                candidates.add(part[:-3] + "y")
            if part.endswith("s"):
                candidates.add(part[:-1])
            if part.endswith("es"):
                candidates.add(part[:-2])
            if any(candidate in SENSITIVE_KEY_SEGMENTS for candidate in candidates):
                return True
        for left, right in zip(parts, parts[1:]):
            combined = left + right
            if combined in SENSITIVE_COMPACT_KEYS:
                return True
            if combined.endswith("s") and combined[:-1] in SENSITIVE_COMPACT_KEYS:
                return True
    return False


def is_forbidden_marker_key(normalized):
    if normalized in FORBIDDEN_MARKER_KEYS:
        return True
    compact = normalized.replace("_", "")
    return any(fragment in compact for fragment in FORBIDDEN_MARKER_FRAGMENTS)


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
    normalized_value = unicodedata.normalize("NFKC", value)
    if SUPPRESSION.search(normalized_value):
        add_error(errors, field, "contains a test suppression marker")
    if MANUAL_MARKER.search(normalized_value):
        add_error(errors, field, "contains a manual-pass or fabricated marker")
    if (
        PRIVATE_KEY.search(normalized_value)
        or GITHUB_TOKEN.search(normalized_value)
        or OPENAI_KEY.search(normalized_value)
        or AWS_KEY.search(normalized_value)
        or SLACK_TOKEN.search(normalized_value)
        or JWT.search(normalized_value)
        or OPAQUE_TOKEN.search(normalized_value)
        or AUTH_HEADER.search(normalized_value)
        or BEARER.search(normalized_value)
        or ASSIGNMENT.search(normalized_value)
        or URL_CREDENTIALS.search(normalized_value)
    ):
        add_error(errors, field, "contains plaintext credentials or sensitive data")
    if PERSONAL_PATH.search(normalized_value):
        add_error(errors, field, "contains a sensitive personal filesystem path")
    if has_public_ip(normalized_value):
        add_error(errors, field, "contains a sensitive public IP address")
    if SERIAL_ASSIGNMENT.search(normalized_value):
        add_error(errors, field, "contains a sensitive device serial identifier")
    elif (
        SERIAL_LABEL.search(normalized_value)
        or IMEI_NUMBER.search(normalized_value)
        or MAC_ADDRESS.search(normalized_value)
        or MAC_ADDRESS_HYPHEN.search(normalized_value)
    ):
        add_error(errors, field, "contains a sensitive device serial or hardware identifier")


def scan_sensitive_and_markers(value, path, errors):
    stack = [(value, path, 0)]
    while stack:
        current, current_path, depth = stack.pop()
        if depth > MAX_JSON_DEPTH:
            add_error(
                errors,
                field_path(current_path),
                f"JSON nesting exceeds the maximum depth of {MAX_JSON_DEPTH}",
            )
            continue
        if isinstance(current, dict):
            for key, item in reversed(list(current.items())):
                child = current_path + [key]
                if isinstance(key, str):
                    unicode_normalized = unicodedata.normalize("NFKC", key)
                    if not unicode_normalized.isascii():
                        add_error(
                            errors,
                            field_path(child),
                            "non-ASCII field name is not allowed",
                        )
                    normalized = normalize_key(unicode_normalized)
                    if is_sensitive_key(normalized):
                        add_error(errors, field_path(child), "sensitive field name is not allowed")
                    if is_forbidden_marker_key(normalized):
                        add_error(errors, field_path(child), "manual or fabricated marker is not allowed")
                stack.append((item, child, depth + 1))
        elif isinstance(current, list):
            for index in range(len(current) - 1, -1, -1):
                stack.append((current[index], current_path + [index], depth + 1))
        elif isinstance(current, str):
            check_string_value(current, field_path(current_path), errors)


def has_surrogate(value):
    stack = [value]
    while stack:
        current = stack.pop()
        if isinstance(current, str):
            if any(0xD800 <= ord(char) <= 0xDFFF for char in current):
                return True
        elif isinstance(current, dict):
            for key, child in current.items():
                if has_surrogate(key):
                    return True
                stack.append(child)
        elif isinstance(current, list):
            stack.extend(current)
    return False


def validate_optional_size(command, key, path, errors):
    if key not in command:
        return None
    value = command[key]
    if not is_integer(value) or value < 0:
        add_error(errors, f"{path}.{key}", "expected a non-negative integer")
        return None
    return value


def validate_optional_sizes_input(data):
    """Reject malformed optional evidence-size fields as input errors."""
    if not isinstance(data, dict):
        return None
    commands = data.get("commands")
    if not isinstance(commands, list):
        return None
    for index, command in enumerate(commands):
        if not isinstance(command, dict):
            continue
        for key in ("raw_log_size_bytes", "stdout_size_bytes", "stderr_size_bytes"):
            if key not in command:
                continue
            value = command[key]
            if not is_integer(value) or value < 0:
                return f"commands[{index}].{key} must be a non-negative integer"
    return None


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


def executable_name(value):
    if not is_nonempty_string(value):
        return ""
    executable = value.strip().replace("\\", "/").rsplit("/", 1)[-1].lower()
    for suffix in (".exe", ".cmd", ".bat", ".com", ".ps1"):
        if executable.endswith(suffix):
            executable = executable[: -len(suffix)]
            break
    return executable


def is_env_assignment(value):
    return isinstance(value, str) and bool(ENV_ASSIGNMENT.match(value.strip()))


def is_python_executable(value):
    """Recognize CPython, pythonw, PyPy, free-threaded, and py launcher names."""
    return bool(PYTHON_EXECUTABLE.fullmatch(executable_name(value)))


def is_pytest_executable(name):
    return name in PYTEST_EXECUTABLES or bool(PYTEST_VERSIONED.fullmatch(name))


def pytest_module_name(value):
    """Return the canonical pytest runner name for a module operand, or None."""
    module = executable_name(value)
    if module.endswith(".__main__"):
        module = module[: -len(".__main__")]
    return module if is_pytest_executable(module) else None


def consume_variadic_value_options(items, start, option):
    """Consume a wrapper option that accepts zero or more following values."""
    index = start + 1
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str) or candidate.strip().startswith("-"):
            break
        index += 1
    return index


def consume_env_options(items, start):
    value_options = {"-u", "--unset", "-c", "--chdir", "-a", "--argv0", "--default-signal", "--ignore-signal", "--block-signal"}
    equals_prefixes = ("--unset=", "--chdir=", "--argv0=", "--default-signal=", "--ignore-signal=", "--block-signal=")
    switches = {"-i", "--ignore-environment", "-0", "--null", "-v", "--debug", "--list-signal-handling"}
    # Environment variables and GNU env options may be interleaved before the command.
    index = start
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return None
        lowered = candidate.strip().lower()
        if lowered == "--":
            return index + 1 if index + 1 < len(items) else None
        if is_env_assignment(candidate):
            index += 1
            continue
        if lowered in switches:
            index += 1
            continue
        if lowered in {"-s", "--split-string"} or lowered.startswith("--split-string=") or (
            lowered.startswith("-s") and not lowered.startswith("--")
        ):
            return "split-string"
        if lowered in value_options or lowered.startswith(equals_prefixes):
            if lowered in value_options:
                if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                    return None
                index += 2
            else:
                index += 1
            continue
        if lowered.startswith(("-u", "-c", "-a")) and not lowered.startswith("--") and len(lowered) > 2:
            index += 1
            continue
        if lowered == "-":
            return None
        if not lowered.startswith("-"):
            return index
        # An unknown env option could consume the next token or alter execution.
        return None
    return None


def consume_xargs_options(items, start):
    value_options = {
        "-a", "-d", "-E", "-I", "-L", "-n", "-P", "-s",
        "--arg-file", "--delimiter", "--eof", "--replace", "--max-lines",
        "--max-args", "--max-procs", "--max-chars",
    }
    equals_prefixes = tuple(
        option + "=" for option in value_options if option.startswith("--")
    )
    switches = {
        "-0", "--null", "-r", "--no-run-if-empty", "-t", "--verbose",
        "-x", "--exit", "-o", "--open-tty", "-p", "--interactive", "-e",
    }
    return consume_option_sequence(
        items,
        start,
        switches=switches,
        value_options=value_options,
        equals_prefixes=equals_prefixes,
        allow_unknown_switches=False,
        min_positionals=0,
    )


def consume_command_options(items, start):
    return consume_option_sequence(
        items,
        start,
        switches={"-p", "-v", "-V"},
        allow_unknown_switches=False,
        min_positionals=0,
    )


def consume_exec_options(items, start):
    return consume_option_sequence(
        items,
        start,
        value_options={"-a", "--argv0"},
        equals_prefixes=("--argv0=",),
        allow_unknown_switches=False,
        min_positionals=0,
    )


def consume_timeout_options(items, start):
    return consume_option_sequence(
        items,
        start,
        switches={"--foreground", "--preserve-status", "-v", "--verbose"},
        value_options={"-k", "--kill-after", "-s", "--signal"},
        equals_prefixes=("--kill-after=", "--signal="),
        allow_unknown_switches=False,
        min_positionals=1,
    )


def consume_nice_options(items, start):
    index = start
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return None
        lowered = candidate.strip().lower()
        if lowered == "--":
            return index + 1 if index + 1 < len(items) else None
        if re.fullmatch(r"[+-]\d+", lowered):
            index += 1
            continue
        if not lowered.startswith("-") or lowered == "-":
            return index
        if lowered in {"-n", "--adjustment"}:
            index += 2
            continue
        if lowered.startswith("--adjustment=") or (
            lowered.startswith("-n") and len(lowered) > 2
        ):
            index += 1
            continue
        return None
    return None


def consume_sudo_options(items, start):
    value_options = {
        "-u", "-g", "-C", "-h", "-p", "-r", "-t", "-T", "-U", "-D", "-R", "-c",
        "--user", "--group", "--close-from", "--host", "--prompt", "--role",
        "--type", "--command-timeout", "--other-user", "--chdir", "--chroot",
    }
    switches = {
        "-A", "-b", "-E", "-e", "-H", "-i", "-K", "-k", "-l", "-n", "-N", "-P",
        "-S", "-s", "-V", "--askpass", "--background", "--preserve-env",
        "--reset-timestamp", "--login", "--non-interactive", "--set-home",
        "--stdin", "--version", "--bell", "--preserve-groups",
    }
    return consume_option_sequence(
        items,
        start,
        switches=switches,
        value_options=value_options,
        equals_prefixes=tuple(
            option + "=" for option in (value_options | switches) if option.startswith("--")
        ),
        allow_unknown_switches=False,
        min_positionals=0,
    )


def consume_generic_options(items, start, switches=(), value_options=(), min_positionals=0):
    return consume_option_sequence(
        items,
        start,
        switches=switches,
        value_options=value_options,
        equals_prefixes=tuple(
            option + "=" for option in value_options if option.startswith("--")
        ),
        allow_unknown_switches=False,
        min_positionals=min_positionals,
    )


def consume_option_sequence(
    items,
    start,
    switches=(),
    value_options=(),
    equals_prefixes=(),
    allow_unknown_switches=False,
    min_positionals=0,
):
    """Consume wrapper options and required leading positionals, then return command index.

    Ordinary wrappers (env, xargs, command, exec, sudo, ...) have no leading
    positional before the command, so the first non-option is returned
    unconsumed. Launchers such as timeout pass ``min_positionals=1`` to skip
    their duration before the command. Unknown or incomplete options fail
    closed instead of guessing where the wrapped command begins.
    """
    switches = {option.lower() for option in switches}
    value_options = {option.lower() for option in value_options}
    equals_prefixes = tuple(option.lower() for option in equals_prefixes)
    index = start
    positionals = 0
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return None
        lowered = candidate.strip().lower()
        if lowered == "--":
            index += 1
            while index < len(items) and positionals < min_positionals:
                if not isinstance(items[index], str) or not items[index].strip():
                    return None
                positionals += 1
                index += 1
            return index if positionals >= min_positionals and index < len(items) else None
        if not lowered.startswith("-") or lowered == "-":
            if not lowered:
                return None
            if positionals < min_positionals:
                positionals += 1
                index += 1
                continue
            return index
        if lowered in value_options:
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None
            index += 2
            continue
        if any(lowered.startswith(prefix) for prefix in equals_prefixes):
            index += 1
            continue
        if lowered in switches:
            index += 1
            continue
        if (
            not lowered.startswith("--")
            and len(lowered) > 2
            and any(lowered.startswith(option) for option in value_options if len(option) == 2)
        ):
            index += 1
            continue
        if lowered.startswith("--") or not allow_unknown_switches:
            return None
        index += 1
    return None


def consume_gdb_options(items, start):
    """Parse gdb options and return the debuggee/argument command when explicit."""
    switches = {
        "-q", "-quiet", "--quiet", "-batch", "--batch", "--nx", "-nx",
    }
    value_options = {
        "-ex", "-iex", "-x", "-ix", "--command", "--eval-command",
        "--init-command", "--init-eval-command", "-cd", "--cd",
        "-directory", "-d", "-symbols", "-tty",
    }
    index = start
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return None
        lowered = candidate.strip().lower()
        if lowered in {"--", "--args"}:
            return _gdb_safe_command(items, index + 1)
        if not lowered.startswith("-") or lowered == "-":
            return _gdb_safe_command(items, index)
        if "=" in lowered:
            option = lowered.split("=", 1)[0]
            if option in value_options or option in switches:
                index += 1
                continue
            return None
        if lowered in value_options:
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None
            index += 2
            continue
        if lowered in switches:
            index += 1
            continue
        if not lowered.startswith("--") and len(lowered) > 2 and lowered[:2] in value_options:
            index += 1
            continue
        return None
    return None


def _gdb_safe_command(items, index):
    """Return gdb's debuggee argv when it cannot itself execute a shell string."""
    if index >= len(items) or not isinstance(items[index], str):
        return None
    command = items[index:]
    first = executable_name(command[0])
    if first in SHELLS or first == "gdb":
        return None
    return command


def consume_launcher_options(items, start, switches=(), value_options=()):
    """Consume a launcher's options, including attached short-option values.

    Returns None for unknown/incomplete options so execution fails closed
    instead of guessing the wrapped command boundary.
    """
    switches = {option.lower() for option in switches}
    value_options = {option.lower() for option in value_options}
    short_values = {option for option in value_options if len(option) == 2 and option.startswith("-")}
    index = start
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return None
        lowered = candidate.strip().lower()
        if lowered == "--":
            return index + 1 if index + 1 < len(items) else None
        if not lowered.startswith("-") or lowered == "-":
            if not lowered:
                return None
            return index
        if "=" in lowered:
            option = lowered.split("=", 1)[0]
            if option in value_options or option in switches:
                index += 1
                continue
            return None
        if lowered in value_options:
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None
            index += 2
            continue
        if lowered in switches:
            index += 1
            continue
        if not lowered.startswith("--") and len(lowered) > 2:
            short_prefix = lowered[:2]
            if short_prefix in short_values:
                index += 1
                continue
            if all(f"-{char}" in switches for char in lowered[1:]):
                index += 1
                continue
            prefix = lowered[1:]
            combined = False
            for position, character in enumerate(prefix):
                if f"-{character}" in short_values and position > 0:
                    if all(f"-{prior}" in switches for prior in prefix[:position]):
                        index += 1
                        combined = True
                        break
            if combined:
                continue
        return None
    return None


def consume_python_options(items):
    """Return (operand_index, unparsed_option) for a Python interpreter argv.

    Option handling is case-sensitive: only ``-X``, ``-W`` and the legacy
    ``-Q`` take a value, while ``-q``, ``-x`` and ``-w`` are plain switches, so
    ``python -q -m pytest`` keeps ``-m`` visible. Unknown options return
    ``unparsed_option`` so callers fail closed instead of silently skipping the
    interpreter's module or command operand.
    """
    value_flags = {"-W", "-X", "-Q"}
    switch_letters = set("bBdEhiIOPqRsSuvVxw?")
    switches = {
        "-b", "-B", "-d", "-E", "-h", "--help", "-i", "-I", "-O", "-OO",
        "-P", "-q", "-R", "-s", "-S", "-u", "-v", "-V", "--version",
        "-?", "-x", "-w",
    }
    is_py_launcher = executable_name(items[0]) == "py" if items else False
    index = 1
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return None, "<non-string argument>"
        token = candidate.strip()
        if token == "--":
            return (index + 1 if index + 1 < len(items) else None), None
        if token in {"-c", "-m", "--command"}:
            return index, None
        if token.startswith(("-m", "-c")) and len(token) > 2:
            return index, None
        if is_py_launcher and re.fullmatch(r"-(?:\d+(?:\.\d+)*(?:-\d+)?|v:\S+)", token):
            index += 1
            continue
        if token in value_flags or token == "--check-hash-based-pycs":
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None, token
            index += 2
            continue
        if token.startswith("--check-hash-based-pycs="):
            index += 1
            continue
        if token in switches:
            index += 1
            continue
        if token.startswith("--"):
            return None, token
        if re.fullmatch(r"-[A-Za-z0-9?]+", token) and len(token) > 2:
            letters = token[1:]
            position = 0
            while position < len(letters):
                ch = letters[position]
                if ch in {"m", "c"}:
                    return index, None
                if ch in {"X", "W", "Q"}:
                    # Attached value consumes the rest of this token or the next operand.
                    if position + 1 == len(letters):
                        if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                            return None, token
                        index += 1
                    break
                if ch not in switch_letters:
                    return None, token
                position += 1
            index += 1
            continue
        if token.startswith("-"):
            return None, token
        return index, None
    return None, None


def execute_launcher_command(items, index):
    """Return a launcher command suffix as a queue item, or None if ambiguous."""
    if index is None or index >= len(items) or not isinstance(items[index], str):
        return None
    return items[index:]


def launcher_command_from_options(items, label, switches, value_options):
    """Consume a modern tool launcher's options and return its subcommand argv."""
    index = consume_launcher_options(items, 1, switches=switches, value_options=value_options)
    if index is None or index >= len(items):
        return None
    command = items[index:]
    if label == "uv":
        if command and command[0].strip().lower() == "tool":
            if len(command) >= 2 and command[1].strip().lower() in {"run", "exec", "x"}:
                return launcher_command_from_options(
                    command[1:], "uv", UV_SWITCHES, UV_VALUE_OPTIONS
                )
            return None
    if label in {"uv", "uvx"} and command and command[0].strip().lower() in {"run", "exec", "x"}:
        return launcher_command_from_options(command, label, UV_SWITCHES, UV_VALUE_OPTIONS)
    return command


def consume_wrapper_trailing_command(items, label, switches, value_options):
    """Parse launchers whose first operand may be a subcommand or wrapped command."""
    command = launcher_command_from_options(items, label, switches, value_options)
    if command is None:
        return None
    if (
        label not in {"uv", "uvx"}
        and command[0].strip().lower() in {"run", "exec", "x"}
    ):
        nested_label = "uv" if label == "uvx" else label
        return launcher_command_from_options(
            command, nested_label, switches, value_options
        )
    return command


def _consume_chroot_options(items, start):
    """Consume chroot options and the NEWROOT positional operand."""
    switches = {"--skip-chdir"}
    value_options = {"--userspec", "--groups"}
    index = start
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return None
        lowered = candidate.strip().lower()
        if lowered == "--":
            index += 1
            break
        if lowered in value_options:
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None
            index += 2
            continue
        if lowered.startswith(tuple(option + "=" for option in value_options)):
            index += 1
            continue
        if lowered in switches:
            index += 1
            continue
        if lowered.startswith("-"):
            return None
        break
    if index + 1 >= len(items) or not isinstance(items[index + 1], str):
        return None
    return index + 1


def consume_taskset_options(items, start):
    """Parse taskset options, mask, and command without guessing."""
    index = start
    pid_mode = False
    cpu_list_mode = False
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return None
        lowered = candidate.strip().lower()
        if lowered == "--":
            index += 1
            break
        if lowered in {"-p", "--pid"}:
            pid_mode = True
            index += 1
            continue
        if lowered in {"-c", "--cpu-list"}:
            cpu_list_mode = True
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None
            index += 2
            continue
        if lowered.startswith(("--cpu-list=", "--pid=")):
            cpu_list_mode = lowered.startswith("--cpu-list=")
            index += 1
            continue
        if lowered.startswith("-"):
            if lowered in {"-a", "--all-tasks"}:
                index += 1
                continue
            return None
        break
    if pid_mode:
        return len(items)
    if index >= len(items):
        return None
    if not cpu_list_mode:
        # taskset MASK COMMAND: skip the mask before exposing COMMAND.
        if index + 1 >= len(items):
            return None
        index += 1
    return index


def consume_flock_options(items, start):
    """Parse flock options and lock-file operand; fail closed on shell mode."""
    index = start
    value_options = {"-w", "--timeout", "-E", "--conflict-exit-code"}
    switches = {
        "-n", "--nonblock", "-s", "--shared", "-u", "--unlock",
        "-o", "--close", "-F", "--no-fork",
    }
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return None
        lowered = candidate.strip().lower()
        if lowered == "--":
            index += 1
            break
        if lowered in {"-c", "--command"} or lowered.startswith(("--command=", "-c")):
            return None
        if lowered in value_options:
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None
            index += 2
            continue
        if lowered.startswith(("--timeout=", "--conflict-exit-code=")):
            index += 1
            continue
        if lowered in switches:
            index += 1
            continue
        if lowered.startswith("-"):
            if len(lowered) > 2 and any(lowered.startswith(option) for option in value_options if len(option) == 2):
                index += 1
                continue
            return None
        break
    if index >= len(items):
        return None
    # The first positional is the lock file; the command follows it.
    index += 1
    if index >= len(items):
        return None
    lowered = items[index].strip().lower() if isinstance(items[index], str) else ""
    if lowered in {"-c", "--command"} or lowered.startswith("--command="):
        return None
    return index


def unwrap_one(items):
    """Consume one recognized launcher; ambiguous options remain fail-closed."""
    while items and is_env_assignment(items[0]):
        items = items[1:]
    if not items:
        return False, "", [], []
    executable = executable_name(items[0])
    skipped = [items[0]]
    handlers = {
        "env": lambda values: consume_env_options(values, 1),
        "xargs": lambda values: consume_xargs_options(values, 1),
        "command": lambda values: consume_command_options(values, 1),
        "exec": lambda values: consume_exec_options(values, 1),
        "timeout": lambda values: consume_timeout_options(values, 1),
        "nice": lambda values: consume_nice_options(values, 1),
        "sudo": lambda values: consume_sudo_options(values, 1),
        "doas": lambda values: consume_option_sequence(
            values,
            1,
            switches={"-n", "--non-interactive"},
            value_options={"-u", "-C", "--user", "--config"},
            equals_prefixes=("--user=", "--config="),
            allow_unknown_switches=False,
            min_positionals=0,
        ),
        "time": lambda values: consume_generic_options(
            values,
            1,
            switches={"-a", "--append", "-p", "--portability", "-v", "--verbose", "-q", "--quiet"},
            value_options={"-f", "--format", "-o", "--output"},
        ),
        "nohup": lambda values: consume_generic_options(values, 1),
        "setsid": lambda values: consume_generic_options(values, 1),
        "stdbuf": lambda values: consume_launcher_options(
            values,
            1,
            switches={"--"},
            value_options={"-i", "-o", "-e", "--input", "--output", "--error"},
        ),
        "busybox": lambda values: consume_generic_options(values, 1),
        "wine": lambda values: consume_generic_options(values, 1),
        "wine64": lambda values: consume_generic_options(values, 1),
        "runuser": lambda values: None,
        "chroot": lambda values: _consume_chroot_options(values, 1),
        "ionice": lambda values: consume_launcher_options(
            values,
            1,
            switches={"-t", "--ignore"},
            value_options={"-c", "-n", "-p", "-P", "-u", "--class", "--classdata"},
        ),
        "taskset": lambda values: consume_taskset_options(values, 1),
        "flock": lambda values: consume_flock_options(values, 1),
        "watch": lambda values: None,
        "strace": lambda values: consume_launcher_options(
            values, 1, switches={"-f", "-ff", "-q", "-v"},
            value_options={"-e", "-o", "-p", "-s", "--trace", "--output"},
        ),
        "ltrace": lambda values: consume_launcher_options(
            values, 1, switches={"-f", "-S"},
            value_options={"-e", "-o", "-p", "-s", "--trace", "--output"},
        ),
        "gdb": lambda values: None,
        "valgrind": lambda values: None,
        "chrt": lambda values: None,
        "nsenter": lambda values: consume_launcher_options(
            values,
            1,
            switches={"-m", "-p", "-n", "-i", "-u", "-U", "-C", "-T"},
            value_options={"-t", "--target"},
        ),
        "unshare": lambda values: consume_generic_options(values, 1),
        "caffeinate": lambda values: consume_generic_options(values, 1),
        "systemd-run": lambda values: consume_generic_options(values, 1),
        "parallel": lambda values: None,
    }
    if executable in handlers:
        start = handlers[executable](items)
        if start is None:
            return True, executable, [LAUNCHER_UNPARSED] + items[1:], skipped
        if executable == "env" and start == "split-string":
            return True, "env", ["--split-string"] + items[1:], skipped
        if executable == "sudo" and start < len(items):
            if any(
                isinstance(token, str) and token.strip().lower() in {"-s", "--shell", "-i", "--login"}
                for token in items[1:start]
            ):
                return True, executable, [LAUNCHER_UNPARSED] + items[1:], skipped
        if start >= len(items):
            return True, executable, [], skipped
        return True, executable, items[start:], skipped
    return False, executable, items[1:], skipped


def command_invocations(argv):
    """Return (argv_slice, label, depth) for every reachable launcher/invocation."""
    invocations = []
    queue = [([item.strip() if isinstance(item, str) else item for item in argv], 0)]
    visited = set()
    while queue:
        items, depth = queue.pop(0)
        if len(invocations) >= MAX_COMMAND_NODES:
            invocations.append((items, "command wrapper recursion limit exceeded", depth))
            break
        if depth > MAX_ARGV_DEPTH:
            invocations.append((items, "command wrapper recursion limit exceeded", depth))
            continue
        if not items:
            continue
        key = tuple(str(item) for item in items)
        if key in visited:
            continue
        visited.add(key)
        changed, executable, remaining, _skipped = unwrap_one(items)
        if changed:
            if remaining and remaining[0] in {LAUNCHER_UNPARSED, "--split-string"}:
                invocations.append((remaining, remaining[0], depth))
                continue
            if remaining:
                queue.append((remaining, depth + 1))
            continue
        invocations.append((items, executable, depth))
        # Shells that execute a script path still expose the real wrapped argv.
        if executable in POSIX_SHELLS:
            script_index, unparsed = posix_shell_script_index(items)
            if unparsed is not None:
                invocations.append(([LAUNCHER_UNPARSED] + items[1:], LAUNCHER_UNPARSED, depth))
                continue
            if script_index is not None and script_index < len(items):
                script = items[script_index]
                if isinstance(script, str):
                    script_name = executable_name(script)
                    if script_name in GRADLE_EXECUTABLES or is_pytest_executable(script_name):
                        queue.append(([script_name] + items[script_index + 1:], depth + 1))
            continue
        if executable in POWERSHELL_SHELLS:
            script_index, unparsed = powershell_script_index(items)
            if unparsed is not None:
                invocations.append(([LAUNCHER_UNPARSED] + items[1:], LAUNCHER_UNPARSED, depth))
                continue
            if script_index is not None and script_index < len(items):
                script = items[script_index]
                script_name = executable_name(script) if isinstance(script, str) else ""
                if script_name in GRADLE_EXECUTABLES or is_pytest_executable(script_name):
                    queue.append(([script_name] + items[script_index + 1:], depth + 1))
                else:
                    # An arbitrary PowerShell script cannot be inspected.
                    invocations.append(([LAUNCHER_UNPARSED] + items[1:], LAUNCHER_UNPARSED, depth))
            continue
        if executable in TEST_LAUNCHERS:
            command = test_launcher_command(items, executable)
            if command is None:
                invocations.append(([LAUNCHER_UNPARSED] + items[1:], LAUNCHER_UNPARSED, depth))
            elif command:
                queue.append((command, depth + 1))
            continue
        if executable == "find":
            for command in find_exec_commands(items):
                queue.append((command, depth + 1))
            continue
        if executable in {"xargs", "command", "exec", "env"}:
            continue
        if executable in {"uv", "uvx"}:
            command = consume_wrapper_trailing_command(
                items,
                executable,
                UV_SWITCHES,
                UV_VALUE_OPTIONS,
            )
            if command is None:
                invocations.append(([LAUNCHER_UNPARSED] + items[1:], LAUNCHER_UNPARSED, depth))
                continue
            queue.append((command, depth + 1))
            continue
        if executable == "poetry":
            command = launcher_command_from_options(
                items, "poetry", POETRY_GLOBAL_SWITCHES, POETRY_GLOBAL_VALUE_OPTIONS
            )
            if command is None:
                invocations.append(([LAUNCHER_UNPARSED] + items[1:], LAUNCHER_UNPARSED, depth))
                continue
            if command[0].strip().lower() == "run":
                nested = launcher_command_from_options(
                    command, "run", POETRY_RUN_SWITCHES, POETRY_RUN_VALUE_OPTIONS
                )
                if nested is None:
                    invocations.append(([LAUNCHER_UNPARSED] + command[1:], LAUNCHER_UNPARSED, depth))
                    continue
                queue.append((nested, depth + 1))
            continue
        if executable in {"pipx", "pipenv", "pnpm", "npm", "yarn", "npx", "bunx"}:
            command = consume_wrapper_trailing_command(
                items,
                executable,
                NPM_STYLE_GLOBAL_SWITCHES | APP_RUNNER_SWITCHES,
                NPM_STYLE_GLOBAL_VALUE_OPTIONS | APP_RUNNER_VALUE_OPTIONS,
            )
            if command is None:
                invocations.append(([LAUNCHER_UNPARSED] + items[1:], LAUNCHER_UNPARSED, depth))
                continue
            if command[0].strip().lower() in {"run", "exec"}:
                nested = consume_wrapper_trailing_command(
                    command,
                    command[0],
                    APP_RUNNER_SWITCHES if executable in {"pipx", "pipenv"} else NPM_STYLE_GLOBAL_SWITCHES,
                    APP_RUNNER_VALUE_OPTIONS if executable in {"pipx", "pipenv"} else NPM_STYLE_GLOBAL_VALUE_OPTIONS,
                )
                if nested is None:
                    invocations.append(([LAUNCHER_UNPARSED] + command[1:], LAUNCHER_UNPARSED, depth))
                    continue
                queue.append((nested, depth + 1))
            else:
                queue.append((command, depth + 1))
            continue
        if is_python_executable(items[0]):
            index, unparsed = consume_python_options(items)
            if unparsed is not None:
                invocations.append(([LAUNCHER_UNPARSED] + items[1:], LAUNCHER_UNPARSED, depth))
                continue
            if index is None or index >= len(items):
                continue
            token = items[index].strip()
            lowered = token.lower()
            if lowered in {"-c", "--command"}:
                code = items[index + 1] if index + 1 < len(items) and isinstance(items[index + 1], str) else ""
                if PYTHON_INLINE_RISK.search(code):
                    invocations.append((items[index:], "python-inline-risk", depth))
                continue
            if re.fullmatch(r"-[A-Za-z0-9?]*c", token):
                code = items[index + 1] if index + 1 < len(items) and isinstance(items[index + 1], str) else ""
                if PYTHON_INLINE_RISK.search(code):
                    invocations.append((items[index:], "python-inline-risk", depth))
                continue
            if lowered.startswith("-c") and len(token) > 2:
                if PYTHON_INLINE_RISK.search(token[2:]):
                    invocations.append((items[index:], "python-inline-risk", depth))
                continue
            if lowered == "-m" or re.fullmatch(r"-[A-Za-z0-9?]*m", token):
                if index + 1 < len(items) and isinstance(items[index + 1], str):
                    module = executable_name(items[index + 1])
                    runner = pytest_module_name(module)
                    if runner is not None:
                        queue.append(([runner] + items[index + 2:], depth + 1))
                    elif module == "unittest":
                        queue.append(([module] + items[index + 2:], depth + 1))
                continue
            bundled_m = re.fullmatch(r"-[A-Za-z0-9?]*m(.+)", token)
            if bundled_m:
                module = executable_name(bundled_m.group(1))
                runner = pytest_module_name(module)
                if runner is not None:
                    queue.append(([runner] + items[index + 1:], depth + 1))
                elif module == "unittest":
                    queue.append(([module] + items[index + 1:], depth + 1))
                continue
            if python_script_uninspectable(items[index:]):
                invocations.append(
                    ([LAUNCHER_UNPARSED] + items[1:], SCRIPT_UNINSPECTABLE, depth)
                )
            continue
    return invocations


def posix_shell_script_index(items):
    """Return (script_operand_index, unparsed_option) for a POSIX shell argv.

    POSIX shells accept bundled switches such as ``-euo pipefail`` and option
    values via separate or attached operands (``-o pipefail``, ``-Oextglob``).
    ``script_operand_index`` is None when no script operand exists, that is for
    an interactive shell, a version query, or a ``-c`` command string. An
    unrecognized or incomplete option returns ``unparsed_option`` so callers
    fail closed instead of guessing where the wrapped command begins.
    """
    index = 1
    while index < len(items):
        token = items[index]
        if not isinstance(token, str):
            return None, "<non-string argument>"
        text = token.strip()
        lowered = text.lower()
        if lowered == "--":
            return (index + 1 if index + 1 < len(items) else None), None
        if lowered in POSIX_OPTION_VALUE_FLAGS:
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None, text
            index += 2
            continue
        if len(lowered) > 2 and lowered[:2] in POSIX_OPTION_VALUE_FLAGS:
            index += 1
            continue
        if lowered in {"--rcfile", "--init-file"}:
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None, text
            index += 2
            continue
        if lowered.startswith(("--rcfile=", "--init-file=")):
            index += 1
            continue
        if text.startswith("--"):
            if "=" in text:
                # An attached value cannot swallow the next operand.
                index += 1
                continue
            if lowered in POSIX_LONG_SWITCHES:
                index += 1
                continue
            return None, text
        if re.fullmatch(r"-[A-Za-z]+", text):
            option_letters = text[1:]
            lowered_letters = option_letters.lower()
            if "c" in lowered_letters:
                return None, None
            consumed = False
            for position, letter in enumerate(option_letters):
                if letter in ("o", "O"):
                    if position + 1 < len(option_letters):
                        # Attached option value in e.g. "-euopipefail".
                        index += 1
                    else:
                        if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                            return None, text
                        index += 2
                    consumed = True
                    break
            if consumed:
                continue
            index += 1
            continue
        if re.fullmatch(r"\+[A-Za-z]+", text):
            if "o" in lowered[1:] or "O" in text[1:]:
                if index + 1 < len(items) and isinstance(items[index + 1], str):
                    index += 2
                    continue
                return None, text
            index += 1
            continue
        if text.startswith("-") and text != "-":
            return None, text
        return index, None
    return None, None


def powershell_parameter(token):
    """Classify a powershell.exe/pwsh parameter by unique-prefix resolution.

    Returns ``(kind, token)`` where kind is ``"command"``, ``"file"``,
    ``"value"``, ``"switch"``, ``"unknown"``, or None for a non-parameter.
    """
    if not isinstance(token, str):
        return "unknown", "<non-string argument>"
    text = token.strip()
    if not text.startswith("-") or text.startswith("--") or len(text) < 2:
        return None, None
    name = text[1:].lower()
    if name == "?":
        return "switch", text
    if not re.fullmatch(r"[a-z]+", name):
        return "unknown", text
    matches = [parameter for parameter in POWERSHELL_PARAMETERS if parameter.startswith(name)]
    if not matches:
        return "unknown", text
    if len({POWERSHELL_PARAMETERS[parameter] for parameter in matches}) > 1:
        return "unknown", text
    if "command" in matches or "encodedcommand" in matches:
        return "command", text
    if "file" in matches:
        return "file", text
    return POWERSHELL_PARAMETERS[matches[0]], text


def powershell_script_index(items):
    """Return (script_operand_index, unparsed_option) for powershell.exe/pwsh."""
    index = 1
    while index < len(items):
        kind, token = powershell_parameter(items[index])
        if kind == "unknown":
            return None, token
        if kind is None:
            # A bare operand is not a powershell.exe parameter; fail closed.
            return None, items[index] if isinstance(items[index], str) else "<non-string argument>"
        if kind == "command":
            return None, None
        if kind == "file":
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None, f"{token} (missing script operand)"
            return index + 1, None
        if kind == "value":
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return None, f"{token} (missing value)"
            index += 2
            continue
        index += 1
    return None, None


def cmd_command_switch(token):
    """Return True when a cmd.exe operand selects command-string execution."""
    if not isinstance(token, str):
        return False
    text = token.strip().lower()
    if not text.startswith("/"):
        return False
    rest = text[1:]
    if rest.startswith("s"):
        # /s /c, /s/c and /sc all select a command string.
        rest = rest[1:].lstrip("/ ")
    return rest.startswith("c") or rest.startswith("k")


def tox_like_options_consumed(items, switches, value_options):
    """Return True when a tox/nox argv holds only recognized options."""
    index = 1
    while index < len(items):
        candidate = items[index]
        if not isinstance(candidate, str):
            return False
        lowered = candidate.strip().lower()
        if not lowered.startswith("-") or lowered == "-":
            # Environment/session selection cannot be mapped to a command.
            return False
        if lowered == "--":
            # Forwarded arguments reach an uninspectable test command.
            return False
        if lowered in value_options:
            if index + 1 >= len(items) or not isinstance(items[index + 1], str):
                return False
            index += 2
            continue
        if any(
            lowered.startswith(option + "=")
            for option in value_options
            if option.startswith("--")
        ):
            index += 1
            continue
        if lowered in switches:
            index += 1
            continue
        if (
            not lowered.startswith("--")
            and len(lowered) > 2
            and any(
                lowered.startswith(option)
                for option in value_options
                if len(option) == 2
            )
        ):
            index += 1
            continue
        return False
    return True


def test_launcher_command(items, executable):
    """Return a wrapped command, an empty list, or None when unparsed."""
    switches = TEST_LAUNCHER_SWITCHES[executable]
    value_options = TEST_LAUNCHER_VALUE_OPTIONS[executable]
    if executable in {"tox", "nox"}:
        consumed = tox_like_options_consumed(items, switches, value_options)
        return [] if consumed else None
    index = consume_option_sequence(
        items,
        1,
        switches=switches,
        value_options=value_options,
        equals_prefixes=tuple(
            option + "=" for option in value_options if option.startswith("--")
        ),
        allow_unknown_switches=False,
        min_positionals=0,
    )
    if index is None or index >= len(items):
        return None
    if items[index].strip().lower() not in {"run", "exec", "x"}:
        # A non-wrapping subcommand exposes no inspectable test command; fail
        # closed when it still carries operands that may forward a test runner.
        if index + 1 < len(items):
            return None
        return []
    run_switches = TEST_LAUNCHER_RUN_SWITCHES.get(executable, switches)
    run_value_options = TEST_LAUNCHER_RUN_VALUE_OPTIONS.get(executable, value_options)
    command_index = consume_option_sequence(
        items,
        index + 1,
        switches=run_switches,
        value_options=run_value_options,
        equals_prefixes=tuple(
            option + "=" for option in run_value_options if option.startswith("--")
        ),
        allow_unknown_switches=False,
        min_positionals=0,
    )
    if command_index is None or command_index >= len(items):
        return None
    command = items[command_index:]
    if executable == "hatch" and command and ":" in command[0]:
        # hatch resolves "env:command" operands to the trailing command.
        _environment, _, tail = command[0].rpartition(":")
        if not tail.strip():
            return None
        command = [tail.strip()] + command[1:]
    return command


def find_exec_command_index(items):
    """Locate a command launched by find -exec/-execdir/-ok/-okdir."""
    commands = find_exec_commands(items)
    return commands[0] if commands else None


def find_exec_commands(items):
    """Return every command argv launched by find -exec/-execdir/-ok/-okdir."""
    commands = []
    marker_terminators = {";", "+"}
    for index, token in enumerate(items):
        if not isinstance(token, str):
            continue
        if token.strip().lower() not in {"-exec", "-execdir", "-ok", "-okdir"}:
            continue
        start = index + 1
        end = start
        while end < len(items):
            candidate = items[end]
            if isinstance(candidate, str) and candidate.strip() in marker_terminators:
                break
            end += 1
        if start < end:
            commands.append(items[start:end])
    return commands


def env_test_gating_assignments(items, depth=0):
    """Return environment assignments that can alter test selection."""
    assignments = []
    if depth > MAX_ARGV_DEPTH or not items:
        return assignments
    for index, item in enumerate(items):
        if is_env_assignment(item):
            name = item.strip().split("=", 1)[0].upper()
            if name in TEST_GATING_ENV:
                assignments.append(name)
    if executable_name(items[0]) == "env":
        start = consume_env_options(items, 1)
        if isinstance(start, int) and 0 < start < len(items):
            assignments.extend(env_test_gating_assignments(items[start:], depth + 1))
        elif start == "split-string":
            assignments.append("PYTEST_ADDOPTS")
    return assignments


def has_uninspectable_filter_token(token):
    lowered = token.strip().lower()
    if lowered in UNINSPECTABLE_FILTER_TOKENS:
        return True
    if lowered.startswith(UNINSPECTABLE_FILTER_PREFIXES):
        return True
    return bool(UNINSPECTABLE_FILTER_EMBEDDED.search(token))


def is_test_runner_operand(token):
    name = executable_name(token)
    return (
        name in {"pytest", "py.test", "unittest"}
        or name in GRADLE_EXECUTABLES
        or is_pytest_executable(name)
    )


def python_script_uninspectable(items):
    """Fail closed when a Python script operand may hide test selection."""
    script = executable_name(items[0])
    if SCRIPT_RUNNER_NAME.search(script):
        return True
    return any(
        isinstance(item, str) and has_uninspectable_filter_token(item)
        for item in items[1:]
    )


def uninspectable_wrapper_errors(items, executable):
    """Fail closed on unknown wrappers that may forward a test filter or runner."""
    if executable in SHELLS or executable in GRADLE_EXECUTABLES or executable == "unittest":
        return False
    if executable in TEST_LAUNCHERS or executable in WRAPPED_LAUNCHERS:
        return False
    if is_pytest_executable(executable) or is_python_executable(executable):
        return False
    for token in items[1:]:
        if not isinstance(token, str):
            continue
        if has_uninspectable_filter_token(token):
            return True
        if is_test_runner_operand(token):
            return True
    return False


def shell_string_risk(executable, args):
    if executable not in SHELLS:
        return False
    if executable in POSIX_SHELLS:
        expects_value = False
        for item in args:
            if not isinstance(item, str):
                continue
            text = item.strip()
            lowered = text.lower()
            if expects_value:
                expects_value = False
                continue
            if lowered == "--":
                break
            if lowered in {"-o", "+o", "-O", "+O", "--rcfile", "--init-file"}:
                expects_value = True
                continue
            if lowered.startswith("--command="):
                return True
            if lowered == "--command":
                return True
            if re.fullmatch(r"-[A-Za-z]+", text) and "c" in lowered[1:]:
                c_position = lowered[1:].find("c")
                value_positions = [
                    lowered[1:].find(letter)
                    for letter in ("o", "O")
                    if letter in lowered[1:]
                ]
                if not value_positions or c_position < min(value_positions):
                    return True
    elif executable in POWERSHELL_SHELLS:
        for item in args:
            kind, _token = powershell_parameter(item)
            if kind == "command":
                return True
    elif executable == "cmd":
        for item in args:
            if cmd_command_switch(item):
                return True
    return False


def command_suppression_errors(argv, field, errors):
    for items, node_executable, _depth in command_invocations(argv):
        if node_executable in {LAUNCHER_UNPARSED, "--split-string", SCRIPT_UNINSPECTABLE}:
            continue
        if uninspectable_wrapper_errors(items, node_executable):
            errors.append(f"{field}: uninspectable command wrapper is not allowed")
            continue
        if node_executable in GRADLE_EXECUTABLES:
            for index, item in enumerate(items[1:], start=1):
                if not isinstance(item, str):
                    continue
                lowered = item.strip().lower()
                if lowered.startswith("--"):
                    option, _, _value = lowered.partition("=")
                    if option in {"--exclude-task", "--exclude-tests", "--exclude-task-from"}:
                        errors.append(f"{field}[{index}]: Gradle task exclusion is not allowed")
                        continue
                    if option in {"--tests", "--test"}:
                        errors.append(f"{field}[{index}]: Gradle test filtering is not allowed")
                        continue
                if lowered == "-x" or (lowered.startswith("-x") and len(lowered) > 1):
                    errors.append(f"{field}[{index}]: Gradle task exclusion is not allowed")
                    continue
                if GRADLE_TEST_PROPERTY.match(lowered):
                    errors.append(f"{field}[{index}]: Gradle test filtering is not allowed")
        elif is_pytest_executable(node_executable):
            for index, item in enumerate(items[1:], start=1):
                if not isinstance(item, str):
                    continue
                lowered = item.strip().lower()
                if lowered in PYTEST_FILTER_FLAGS or any(
                    lowered.startswith(prefix) for prefix in PYTEST_FILTER_PREFIXES
                ):
                    errors.append(f"{field}: pytest test filtering or suppression is not allowed")
        elif node_executable == "unittest":
            for index, item in enumerate(items[1:], start=1):
                if not isinstance(item, str):
                    continue
                lowered = item.strip().lower()
                if lowered in UNITTEST_FILTER_FLAGS or any(
                    lowered.startswith(prefix) for prefix in UNITTEST_FILTER_PREFIXES
                ):
                    errors.append(f"{field}[{index}]: unittest test filtering is not allowed")
                    continue
                if not lowered.startswith("-") and lowered != "discover":
                    errors.append(f"{field}[{index}]: unittest test selection is not allowed")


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
    if any(not isinstance(item, str) for item in argv):
        return
    invocations = command_invocations(argv)
    if env_test_gating_assignments(argv):
        add_error(errors, field, "pytest environment overrides are not allowed")
    for items, node_executable, _depth in invocations:
        if node_executable == "command wrapper recursion limit exceeded":
            add_error(errors, field, node_executable)
            continue
        if node_executable == LAUNCHER_UNPARSED:
            add_error(errors, field, "unparsed command wrapper option is not allowed")
            continue
        if node_executable == "--split-string":
            add_error(errors, field, "env split-string execution is not allowed")
            continue
        if node_executable == "python-inline-risk":
            add_error(errors, field, "inline Python execution of test runners or shells is not allowed")
            continue
        if node_executable == SCRIPT_UNINSPECTABLE:
            add_error(errors, field, "uninspectable script argument is not allowed")
            continue
        if shell_string_risk(node_executable, items[1:] if len(items) > 1 else []):
            add_error(errors, field, "shell string concatenation is not allowed; pass argv directly")
    for index, item in enumerate(argv):
        if item.strip().lower() in SUPPRESSION_FLAGS:
            add_error(errors, f"{field}[{index}]", "contains a test suppression marker")
        check_string_value(item, f"{field}[{index}]", errors)
    command_suppression_errors(argv, field, errors)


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
    for key in ("raw_log_size_bytes", "stdout_size_bytes", "stderr_size_bytes"):
        validate_optional_size(command, key, path, errors)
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
    case_values = []
    for key in cases_keys:
        value = suite[key]
        if not is_integer(value) or value < 0:
            add_error(errors, f"{path}.{key}", "expected an integer > 0")
        elif value == 0:
            add_error(errors, f"{path}.{key}", "expected an integer > 0")
        else:
            case_values.append(value)
    if len(cases_keys) > 1:
        first_value = suite.get(cases_keys[0])
        if any(suite.get(key) != first_value for key in cases_keys[1:]):
            add_error(errors, f"{path}.cases", "case count fields must agree")
    if len(case_values) == len(cases_keys) and len(set(case_values)) > 1:
        add_error(errors, f"{path}.cases", "case count fields must agree")
    result = suite.get("result")
    if isinstance(result, str):
        if result.lower() in {"skipped", "ignored", "disabled", "suppressed"}:
            add_error(errors, f"{path}.result", "skipped or suppressed suites are not allowed")
        elif result not in ALLOWED_RESULTS:
            add_error(errors, f"{path}.result", "expected passed, failed, blocked or not_run")
        elif result != "passed":
            add_error(errors, f"{path}.result", "must be 'passed' for a passing receipt")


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
        if counts["total"] <= 0:
            add_error(errors, "tests.total", "must be greater than 0")
        if counts["passed"] != counts["total"]:
            add_error(errors, "tests.passed", "must equal tests.total for a passing receipt")
        if counts["flaky_first_attempt"] > counts["total"]:
            add_error(errors, "tests.flaky_first_attempt", "must not exceed tests.total")
    if counts.get("skipped", 0) not in (None, 0):
        add_error(errors, "tests.skipped", "must be 0 for a passing receipt")
    for key in ("failed", "errors"):
        if counts.get(key, 0) not in (None, 0):
            add_error(errors, f"tests.{key}", "must be 0 for a passing receipt")
    if counts.get("flaky_first_attempt", 0) not in (None, 0):
        add_error(
            errors,
            "tests.flaky_first_attempt",
            "must be 0; flaky first attempts must be separately recorded and fixed",
        )
    suites = require_list(tests, "suites", "tests", errors)
    if suites is not None:
        if not suites:
            add_error(errors, "tests.suites", "must contain at least one executed suite")
        for index, suite in enumerate(suites):
            validate_suite(suite, index, errors)
        suite_total = 0
        suite_counts_valid = True
        for index, suite in enumerate(suites):
            if not isinstance(suite, dict):
                suite_counts_valid = False
                continue
            suite_cases = None
            for key in ("cases", "count", "test_count"):
                if key in suite and is_integer(suite[key]):
                    if suite[key] <= 0:
                        suite_counts_valid = False
                    elif suite_cases is None:
                        suite_cases = suite[key]
                    elif suite_cases != suite[key]:
                        suite_counts_valid = False
            if suite_cases is None:
                suite_counts_valid = False
            else:
                suite_total += suite_cases
        if suites and suite_counts_valid and counts.get("total") is not None:
            if suite_total != counts["total"]:
                add_error(
                    errors,
                    "tests.suites",
                    f"suite case total {suite_total} must equal tests.total {counts['total']}",
                )
            if counts.get("passed") is not None and suite_total != counts["passed"]:
                add_error(
                    errors,
                    "tests.suites",
                    f"suite case total {suite_total} must equal tests.passed {counts['passed']}",
                )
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
                if not isinstance(item, str) or not SHA256.fullmatch(item) or set(item) == {"0"}:
                    add_error(
                        errors,
                        f"{path}.evidence_hashes[{item_index}]",
                        "expected a non-placeholder SHA-256 hash",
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
        configured_provider = configured.get("provider")
        reported_provider = runtime.get("reported_provider")
        if "provider" in configured and not is_nonempty_string(configured_provider):
            add_error(errors, "models.configured.provider", "expected a non-empty string")
        if "reported_provider" in runtime and not is_nonempty_string(reported_provider):
            add_error(errors, "models.runtime.reported_provider", "expected a non-empty string")
        if (
            is_nonempty_string(configured_provider)
            and is_nonempty_string(reported_provider)
            and configured_provider.strip() != reported_provider.strip()
        ):
            add_error(
                errors,
                "models.runtime.reported_provider",
                "must match models.configured.provider",
            )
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


def decode_strict_base64(value, allow_urlsafe=False):
    if not is_nonempty_string(value):
        return None
    text = value.strip()
    if allow_urlsafe:
        if not re.fullmatch(r"[A-Za-z0-9_-]+={0,2}", text):
            return None
        padded = text + "=" * (-len(text) % 4)
        try:
            return base64.urlsafe_b64decode(padded.encode("ascii"))
        except (binascii.Error, ValueError):
            return None
    if not re.fullmatch(r"[A-Za-z0-9+/]+={0,2}", text) or len(text) % 4 != 0:
        return None
    try:
        return base64.b64decode(text.encode("ascii"), validate=True)
    except (binascii.Error, ValueError):
        return None


def is_degenerate_bytes(data):
    return len(set(data)) <= 1


def ed25519_recover_x(y):
    yy = (y * y) % ED25519_Q
    numerator = (yy - 1) % ED25519_Q
    denominator = (ED25519_D * yy + 1) % ED25519_Q
    if denominator == 0:
        return None
    xx = (numerator * pow(denominator, ED25519_Q - 2, ED25519_Q)) % ED25519_Q
    x = pow(xx, (ED25519_Q + 3) // 8, ED25519_Q)
    if (x * x - xx) % ED25519_Q != 0:
        x = (x * ED25519_I) % ED25519_Q
    if (x * x - xx) % ED25519_Q != 0:
        return None
    return x


def ed25519_decode_point(encoded):
    if not isinstance(encoded, (bytes, bytearray)) or len(encoded) != 32:
        return None
    raw = bytes(encoded)
    y = int.from_bytes(raw, "little")
    sign = y >> 255
    y &= (1 << 255) - 1
    if y >= ED25519_Q:
        return None
    x = ed25519_recover_x(y)
    if x is None:
        return None
    if x == 0 and sign:
        return None
    if (x & 1) != sign:
        x = ED25519_Q - x
    return (x, y)


def ed25519_add_points(left, right):
    if left is None or right is None:
        return None
    x1, y1 = left
    x2, y2 = right
    product = (ED25519_D * x1 * x2 * y1 * y2) % ED25519_Q
    denominator1 = (1 + product) % ED25519_Q
    denominator2 = (1 - product) % ED25519_Q
    if denominator1 == 0 or denominator2 == 0:
        return None
    inverse1 = pow(denominator1, ED25519_Q - 2, ED25519_Q)
    inverse2 = pow(denominator2, ED25519_Q - 2, ED25519_Q)
    x3 = ((x1 * y2 + x2 * y1) * inverse1) % ED25519_Q
    y3 = ((y1 * y2 + x1 * x2) * inverse2) % ED25519_Q
    return (x3, y3)


def ed25519_multiply(point, scalar):
    result = ED25519_IDENTITY
    addend = point
    while scalar:
        if scalar & 1:
            result = ed25519_add_points(result, addend)
            if result is None:
                return None
        addend = ed25519_add_points(addend, addend)
        if addend is None and scalar > 1:
            return None
        scalar >>= 1
    return result


def ed25519_verify(public_key, message, signature):
    if (
        not isinstance(public_key, (bytes, bytearray))
        or len(public_key) != 32
        or not isinstance(signature, (bytes, bytearray))
        or len(signature) != 64
    ):
        return False
    public_point = ed25519_decode_point(public_key)
    if public_point is None or public_point == ED25519_IDENTITY:
        return False
    if ed25519_multiply(public_point, ED25519_L) != ED25519_IDENTITY:
        return False
    signature_bytes = bytes(signature)
    r_point = ed25519_decode_point(signature_bytes[:32])
    if r_point is None or r_point == ED25519_IDENTITY:
        return False
    if ed25519_multiply(r_point, ED25519_L) != ED25519_IDENTITY:
        return False
    scalar = int.from_bytes(signature_bytes[32:], "little")
    if scalar >= ED25519_L:
        return False
    challenge = int.from_bytes(
        hashlib.sha512(signature_bytes[:32] + bytes(public_key) + message).digest(),
        "little",
    ) % ED25519_L
    left = ed25519_multiply(ED25519_BASE, scalar)
    right = ed25519_add_points(r_point, ed25519_multiply(public_point, challenge))
    return left is not None and right is not None and left == right


def review_signing_payload(review):
    payload = {key: review.get(key) for key in ED25519_SIGNING_FIELDS}
    return (
        b"kr31-independent-review-v1\n"
        + json.dumps(
            payload,
            ensure_ascii=True,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
    )


def validate_fingerprint_value(value, field, errors):
    if not is_nonempty_string(value) or not re.fullmatch(r"sha256:[0-9a-f]{64}", value.strip()):
        add_error(errors, field, "expected sha256:<64 lowercase hex characters>")
        return False
    hex_value = value.strip().split(":", 1)[1]
    if len(set(hex_value)) <= 1:
        add_error(errors, field, "fingerprint is a placeholder")
        return False
    return True


def validate_public_key(container, path, errors):
    key_field = f"{path}.public_key"
    if "public_key" not in container:
        add_error(errors, key_field, "missing required Ed25519 32-byte public key")
        return
    value = container.get("public_key")
    if not is_nonempty_string(value):
        add_error(errors, key_field, "expected an Ed25519 32-byte public key")
        return
    raw_key = value.strip()
    decoded = None
    if HEX64.fullmatch(raw_key):
        try:
            decoded = bytes.fromhex(raw_key)
        except ValueError:
            decoded = None
    elif re.fullmatch(r"[A-Za-z0-9+/]+={0,2}", raw_key) and len(raw_key) % 4 == 0:
        decoded = decode_strict_base64(raw_key)
    if decoded is None or len(decoded) != 32 or is_degenerate_bytes(decoded):
        add_error(errors, key_field, "expected a non-placeholder Ed25519 32-byte public key")
        return
    point = ed25519_decode_point(decoded)
    if point is None or point == ED25519_IDENTITY or ed25519_multiply(point, ED25519_L) != ED25519_IDENTITY:
        add_error(errors, key_field, "public key is not a valid Ed25519 prime-order point")
        return
    return decoded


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
    parts = value.strip().split(":")
    if len(parts) not in {2, 4} or parts[0].lower() not in SIGNATURE_ALGORITHMS:
        add_error(
            errors,
            field,
            "expected '<algorithm>:<signature>' with a supported signature algorithm",
        )
        return
    algorithm = parts[0].lower()
    signature_text = parts[1]
    embedded_fingerprint = None
    if len(parts) == 4:
        if parts[2].lower() != "sha256":
            add_error(errors, field, "signature fingerprint must use sha256")
            return
        embedded_fingerprint = f"sha256:{parts[3]}"
        validate_fingerprint_value(embedded_fingerprint, field, errors)
    else:
        add_error(errors, field, "signature must embed a sha256 public key fingerprint")
    if algorithm not in ED25519_ALGORITHMS:
        add_error(
            errors,
            field,
            "signature algorithm is not supported for local verification; ed25519 is required",
        )
        return
    decoded = decode_strict_base64(signature_text)
    if decoded is None:
        decoded = decode_strict_base64(signature_text, allow_urlsafe=True)
    if decoded is None:
        add_error(errors, field, "signature payload must be valid base64")
        return
    if is_degenerate_bytes(decoded) or len(decoded) < 32:
        add_error(errors, field, "signature payload is a placeholder or too short")
        return
    if algorithm.startswith("ed25519") and len(decoded) != 64:
        add_error(errors, field, "Ed25519 signature must decode to exactly 64 bytes")
        return
    fingerprint = container.get("public_key_fingerprint")
    if (
        is_nonempty_string(fingerprint)
        and embedded_fingerprint is not None
        and fingerprint.strip() != embedded_fingerprint
    ):
        add_error(
            errors,
            f"{path}.public_key_fingerprint",
            "must match the fingerprint embedded in signature",
        )
    if fingerprint is None and embedded_fingerprint is None:
        add_error(errors, field, "must include a public key fingerprint")
    if fingerprint is None:
        add_error(errors, f"{path}.public_key_fingerprint", "missing required public key fingerprint")
    if fingerprint is not None:
        validate_fingerprint_value(fingerprint, f"{path}.public_key_fingerprint", errors)
    public_key = validate_public_key(container, path, errors)
    if public_key is not None:
        computed_fingerprint = "sha256:" + hashlib.sha256(public_key).hexdigest()
        if is_nonempty_string(fingerprint) and fingerprint.strip() != computed_fingerprint:
            add_error(
                errors,
                f"{path}.public_key_fingerprint",
                "must match sha256 of public_key",
            )
        if embedded_fingerprint is not None and embedded_fingerprint != computed_fingerprint:
            add_error(
                errors,
                field,
                "embedded fingerprint must match sha256 of public_key",
            )
        if fingerprint is None and embedded_fingerprint is not None and embedded_fingerprint != computed_fingerprint:
            add_error(errors, field, "embedded fingerprint must match sha256 of public_key")
        if len(decoded) == 64:
            try:
                message = review_signing_payload(container)
            except (TypeError, ValueError, UnicodeError) as error:
                add_error(errors, field, f"cannot build canonical review payload: {error}")
            else:
                if not ed25519_verify(public_key, message, decoded):
                    add_error(
                        errors,
                        field,
                        "Ed25519 signature verification failed against canonical review payload",
                    )
    return public_key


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
    required_reviewer = requirement.get("reviewer") if requirement else None
    if (
        is_nonempty_string(reviewer)
        and is_nonempty_string(required_reviewer)
        and reviewer.strip() != required_reviewer.strip()
    ):
        add_error(errors, "independent_review.reviewer", "must match requirement.reviewer")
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
                if not isinstance(value, str) or not SHA256.fullmatch(value) or set(value) == {"0"}:
                    add_error(
                        errors,
                        f"integrity.raw_inputs_sha256[{index}]",
                        "expected a non-placeholder SHA-256 hash",
                    )
    provenance = integrity.get("provenance")
    if "provenance" in integrity:
        if not isinstance(provenance, str):
            add_error(
                errors,
                "integrity.provenance",
                "expected a string: automated-capture or reviewer-generated",
            )
        elif provenance not in ALLOWED_PROVENANCE:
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
    try:
        root_path = Path(root).resolve()
        target = (root_path / relative_path).resolve()
        target.relative_to(root_path)
    except (OSError, RuntimeError, ValueError):
        add_error(errors, field, "resolved path escapes the evidence root")
        return
    try:
        current = root_path
        for part in PurePosixPath(relative_path).parts:
            current = current / part
            if current.is_symlink():
                add_error(errors, field, "symlink evidence paths are not allowed")
                return
    except OSError as error:
        add_error(errors, field, f"cannot inspect evidence path: {error}")
        return
    if not target.is_file():
        add_error(errors, field, "evidence file does not exist")
        return
    try:
        actual_size = target.stat().st_size
        if expected_size is not None and actual_size != expected_size:
            add_error(errors, field, "size_bytes does not match file size")
        if expected_sha is not None:
            digest = hashlib.sha256()
            with target.open("rb") as handle:
                for chunk in iter(lambda: handle.read(1024 * 1024), b""):
                    digest.update(chunk)
            if digest.hexdigest() != expected_sha:
                add_error(errors, field, "SHA-256 does not match file contents")
    except OSError as error:
        add_error(errors, field, f"cannot read evidence file: {error}")


def verify_evidence_files(data, root, errors):
    commands = data.get("commands")
    if isinstance(commands, list):
        for index, command in enumerate(commands):
            if not isinstance(command, dict):
                continue
            stdout_sha = command.get("stdout_sha256") if isinstance(command.get("stdout_sha256"), str) else None
            stdout_size = command.get("raw_log_size_bytes")
            if stdout_size is None and "stdout_size_bytes" in command:
                stdout_size = command.get("stdout_size_bytes")
            if not is_integer(stdout_size) or stdout_size < 0:
                stdout_size = None
            if is_nonempty_string(command.get("raw_log_path")):
                verify_file(
                    root,
                    command["raw_log_path"],
                    f"commands[{index}].raw_log_path",
                    errors,
                    expected_sha=stdout_sha,
                    expected_size=stdout_size,
                )
            stderr_path = command.get("stderr_log_path")
            if stderr_path is None:
                stderr_path = command.get("stderr_raw_log_path")
            if is_nonempty_string(stderr_path):
                stderr_sha = command.get("stderr_sha256") if isinstance(command.get("stderr_sha256"), str) else None
                stderr_size = command.get("stderr_size_bytes")
                if not is_integer(stderr_size) or stderr_size < 0:
                    stderr_size = None
                verify_file(
                    root,
                    stderr_path,
                    f"commands[{index}].stderr_log_path",
                    errors,
                    expected_sha=stderr_sha,
                    expected_size=stderr_size,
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
            if isinstance(paths, list) and isinstance(hashes, list) and len(paths) == len(hashes):
                for item_index, (path, expected_sha) in enumerate(zip(paths, hashes)):
                    verify_file(
                        root,
                        path,
                        f"device_runs[{index}].evidence_paths[{item_index}]",
                        errors,
                        expected_sha=expected_sha if isinstance(expected_sha, str) else None,
                    )
            elif isinstance(paths, list) and isinstance(hashes, list):
                add_error(
                    errors,
                    f"device_runs[{index}].evidence_hashes",
                    "must align one-to-one with evidence_paths",
                )
    tracing = data.get("tracing")
    if isinstance(tracing, dict):
        trace_path = tracing.get("aap_trace_path")
        if is_nonempty_string(trace_path):
            trace_sha = tracing.get("aap_trace_sha256")
            verify_file(
                root,
                trace_path,
                "tracing.aap_trace_path",
                errors,
                expected_sha=trace_sha if isinstance(trace_sha, str) else None,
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
    data = json.loads(text, object_pairs_hook=unique_object, parse_constant=reject_constant)
    if has_surrogate(data):
        raise ValueError("receipt contains an isolated Unicode surrogate")
    return data


def check_json_depth(value, max_depth=MAX_JSON_DEPTH):
    stack = [(value, 0)]
    while stack:
        current, depth = stack.pop()
        if depth > max_depth:
            raise ValueError(f"JSON nesting exceeds the maximum depth of {max_depth}")
        if isinstance(current, dict):
            stack.extend((item, depth + 1) for item in current.values())
        elif isinstance(current, list):
            stack.extend((item, depth + 1) for item in current)


class ArgumentError(Exception):
    pass


class JsonArgumentParser(argparse.ArgumentParser):
    def error(self, message):
        raise ArgumentError(message)


def emit_input_error(message, json_output):
    if json_output:
        print(json.dumps({"valid": False, "errors": [f"input: {message}"]}, ensure_ascii=True))
    else:
        print(f"ERROR: input: {message}", file=sys.stderr)


def main(argv=None):
    raw_argv = list(sys.argv[1:] if argv is None else argv)
    json_output = "--json" in raw_argv
    parser = JsonArgumentParser(description=__doc__, add_help=False)
    parser.add_argument("receipt_pos", nargs="?", type=Path, metavar="RECEIPT")
    parser.add_argument("--receipt", action="append", dest="receipt_opts", type=Path, metavar="FILE")
    parser.add_argument("--json", action="store_true", dest="json_output")
    parser.add_argument("--check-files", action="store_true")
    parser.add_argument("--root", type=Path, help="base directory for --check-files")
    parser.add_argument("-h", "--help", action="store_true", dest="show_help")
    try:
        args = parser.parse_args(argv)
    except ArgumentError as error:
        emit_input_error(str(error), json_output)
        return 2
    except (SystemExit, ValueError, TypeError) as error:
        emit_input_error(str(error), json_output)
        return 2
    if args.show_help:
        if args.json_output:
            print(json.dumps({"valid": False, "errors": ["input: help requested"]}, ensure_ascii=True))
            return 2
        parser.print_help()
        return 0
    receipt_options = args.receipt_opts or []
    supplied_paths = ([args.receipt_pos] if args.receipt_pos is not None else []) + receipt_options
    if len(supplied_paths) != 1:
        message = "provide exactly one receipt path (positional or --receipt)"
        emit_input_error(message, args.json_output)
        return 2
    path = supplied_paths[0]
    if args.check_files and args.root is not None and not args.root.is_dir():
        message = "evidence root does not exist or is not a directory"
        emit_input_error(message, args.json_output)
        return 2
    try:
        data = load_receipt(path)
        check_json_depth(data)
    except (OSError, UnicodeError, ValueError, TypeError, RecursionError) as error:
        message = f"cannot read receipt JSON: {error}"
        emit_input_error(message, args.json_output)
        return 2
    if isinstance(data, dict):
        optional_size_error = validate_optional_sizes_input(data)
        if optional_size_error is not None:
            emit_input_error(optional_size_error, args.json_output)
            return 2
        integrity = data.get("integrity")
        if (
            isinstance(integrity, dict)
            and "provenance" in integrity
            and not isinstance(integrity.get("provenance"), str)
        ):
            emit_input_error("integrity.provenance must be a string", args.json_output)
            return 2
    try:
        root = args.root if args.root is not None else path.resolve().parent
        errors = validate_receipt(data, check_files=args.check_files, root=root)
    except (OSError, UnicodeError, ValueError, TypeError, RecursionError) as error:
        message = f"cannot validate receipt: {error}"
        emit_input_error(message, args.json_output)
        return 2
    if args.json_output:
        print(json.dumps({"valid": not errors, "errors": errors}, ensure_ascii=True))
    elif errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
    else:
        requirement_data = data.get("requirement")
        candidate_data = data.get("candidate")
        requirement_id = requirement_data.get("id", "unknown") if isinstance(requirement_data, dict) else "unknown"
        head_sha = candidate_data.get("head_sha", "unknown") if isinstance(candidate_data, dict) else "unknown"
        print(f"OK: KR3.1 receipt {requirement_id} accepted ({head_sha})")
    return 0 if not errors else 1


if __name__ == "__main__":
    sys.exit(main())
