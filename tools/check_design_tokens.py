"""Fail-closed design-token parity and hardcoded UI color gate (KR1.1 WP-08).

Exit codes:
  0  PASSED: the upstream snapshot lock and WP-01 token parity are exact and no
     unwaived or expired hardcoded UI color violations remain.
  1  FAILED: any token mismatch, missing/unparseable input, upstream lock
     violation, invalid whitelist/base state, or hardcoded color violation.
  2  CLI usage error (invalid arguments).

With --json one deterministic JSON object is printed on stdout containing
ok, verdict, exitCode, upstreamLock, tokenParity, hardcodedColors and failures.
The checker is read-only: it never writes files or contacts the network.
"""

import argparse
import hashlib
import json
import re
import sys
from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation
from pathlib import Path, PurePosixPath

EXIT_PASSED = 0
EXIT_FAILED = 1
EXIT_USAGE = 2

UPSTREAM_SOURCE_COMMIT = "6627c9e80a33c16e87f80db86dc187a289414219"
UPSTREAM_LOCK = {
    "design-tokens.json": "E064AC5FD228626EAA00893B815EAF2F2666779B67F9A30517B9753D88F0027E",
    "tokens.css": "72B585609036506750D84D2BD88D608B23A236F1C73E452E1F0F31404DFFCE7F",
    "icons.rs": "699D07F2E3FD3ACB834B605ABFE360B0875940EAFFA32AA2AAA6BCA3AA600AAF",
    "tokens-index.ts": "B5F23D35C09353D65836B07197FABD9C0E90462A04E6723A0BD1EE1248B36BE8",
    "contracts-config.ts": "7280A13FB525A9EA22A4051619A5B3F2BB93D1A5100A5BFD6E15E15F46547B76",
}
UPSTREAM_PIN_CONSTANTS = {
    "design-tokens.json": "UPSTREAM_TOKENS_JSON_SHA256",
    "tokens.css": "UPSTREAM_TOKENS_CSS_SHA256",
    "icons.rs": "UPSTREAM_ICONS_RS_SHA256",
    "tokens-index.ts": "UPSTREAM_TOKENS_INDEX_TS_SHA256",
    "contracts-config.ts": "UPSTREAM_CONTRACTS_CONFIG_TS_SHA256",
}
DESIGN_TOKENS_RELATIVE = (
    "packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/"
    "spatialkit/SpatialDesignTokensV2.kt"
)
UPSTREAM_RELATIVE_DIR = "packages/spatial-core/src/test/resources/design-system-upstream"
WHITELIST_RELATIVE = "tools/design_token_color_whitelist.json"
APPS_RELATIVE = "apps"

COLOR_KEYS = (
    "bg", "surface", "surfaceWarm", "fg", "fg2", "muted", "meta",
    "border", "borderSoft", "accent", "accentCyan", "aiAccent",
    "success", "warn", "danger",
)
TYPOGRAPHY_ROLES = (
    "pageTitle", "sectionTitle", "cardTitle", "body", "control", "caption", "telemetryMono",
)
CONTROL_SIZES = ("xs", "sm", "md", "lg")
CONTROL_UPSTREAM_TO_LOCAL = (
    ("height", "heightDp"),
    ("mobileHeight", "mobileHeightDp"),
    ("fontSize", "fontSizeSp"),
    ("icon", "iconSizePx"),
    ("padX", "horizontalPaddingDp"),
    ("radius", "cornerRadiusDp"),
)
SPACING_KEYS = (
    ("inlineIconText", "inlineIconTextDp"),
    ("siblingControls", "siblingControlsDp"),
    ("bentoGridGap", "bentoGridGapDp"),
    ("bentoGridGapMobile", "bentoGridGapMobileDp"),
    ("cardPadSm", "cardPadSmDp"),
    ("cardPadLg", "cardPadLgDp"),
    ("sectionGap", "sectionGapDp"),
)
RADII_KEYS = (("sm", "cardSmDp"), ("md", "cardMdDp"), ("lg", "cardLgDp"), ("pill", "cardPillDp"))
CONTROL_RADII_KEYS = (("xs", "controlXsDp"), ("sm", "controlSmDp"), ("md", "controlMdDp"), ("lg", "controlLgDp"))
WEIGHT_KEYS = ("regular", "medium", "semibold")
MOTION_SPRING_KEYS = ("damping", "stiffness", "mass")

FROZEN_ALWAYS_DARK_COLOR_SCHEME = "only dark"
FROZEN_HUD_OVERLAY_RADIUS_DP = 14
FROZEN_PICO_GAZE_LATENCY_MS = 16

HASH_COLOR_RE = re.compile(r"^#[0-9A-F]{6}$")
RGBA_COLOR_RE = re.compile(
    r"^rgba\((\d{1,3}), (\d{1,3}), (\d{1,3}), (0(?:\.\d+)?|1(?:\.0+)?)\)$"
)
LETTER_SPACING_RE = re.compile(r"^(-?\d+(?:\.\d+)?)em$")
INT_LITERAL_RE = re.compile(r"^[+-]?\d+$")
FLOAT_LITERAL_RE = re.compile(r"^[+-]?\d+(?:\.\d+)?[fF]?$")
ISO_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
PLACEHOLDER_RE = re.compile(r"\b(?:TBD|TODO|FIXME|XXX|PLACEHOLDER)\b", re.IGNORECASE)

SCAN_EXTENSIONS = (".kt", ".java", ".xml", ".html", ".htm", ".css", ".js", ".ts", ".tsx", ".jsx")
SCAN_SKIP_DIR_NAMES = frozenset({"build", ".gradle", "node_modules", ".git"})
COLOR_PATTERNS = (
    ("color_int", re.compile(r"\bColor\(\s*0x([0-9A-Fa-f]{1,8})\s*\)")),
    (
        "rgba_literal",
        re.compile(
            r"\brgba?\(\s*\d{1,3}\s*,\s*\d{1,3}\s*,\s*\d{1,3}"
            r"(?:\s*,\s*(?:0|1|0?\.\d+))?\s*\)"
        ),
    ),
    ("hex_literal", re.compile(r"(?<![0-9A-Za-z_&])#(?:[0-9A-Fa-f]{8}|[0-9A-Fa-f]{6})\b")),
    (
        "named_color",
        re.compile(r"\bColor\s*\.\s*(?:Companion\s*\.\s*)?(?!Companion\b)([A-Z][A-Za-z0-9_]*)\b"),
    ),
)
IMPORT_RE = re.compile(
    r"\bimport[ \t]+[A-Za-z_`][A-Za-z0-9_.`*]*(?:[ \t]+as[ \t]+[A-Za-z_][A-Za-z0-9_]*)?"
)
WHITELIST_ENTRY_KEYS = frozenset({"file", "owner", "expiresOn", "ticket", "reason", "literals"})
WHITELIST_TOP_KEYS = frozenset({"schemaVersion", "description", "entries"})

MISSING = object()


class TokenParseError(ValueError):
    """Raised when an input cannot be parsed fail-closed."""


def json_safe(value):
    if isinstance(value, Decimal):
        return str(value)
    if isinstance(value, (list, tuple)):
        return [json_safe(item) for item in value]
    if isinstance(value, dict):
        return {str(key): json_safe(item) for key, item in value.items()}
    return value


def failure(code, category, path, expected=None, actual=None, message="", **extra):
    record = {
        "code": code,
        "category": category,
        "path": path,
        "expected": json_safe(expected),
        "actual": json_safe(actual),
        "message": message or code,
    }
    record.update(extra)
    return record


def snapshot_sha256(path):
    """Hash vendored snapshot bytes as checked into git (LF-normalized)."""
    raw = path.read_bytes().replace(b"\r\n", b"\n")
    return hashlib.sha256(raw).hexdigest().upper()


def reject_json_constant(value):
    raise TokenParseError(f"invalid JSON constant {value!r}")


def no_duplicate_pairs(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise TokenParseError(f"duplicate JSON key {key!r}")
        result[key] = value
    return result


def load_json_file(path, label, failures, category):
    try:
        raw = path.read_text(encoding="utf-8")
    except OSError as error:
        failures.append(failure(f"{label}_missing", category, path.as_posix(), message=f"cannot read: {error}"))
        return None
    except UnicodeDecodeError as error:
        failures.append(failure(f"{label}_invalid_utf8", category, path.as_posix(), message=str(error)))
        return None
    try:
        return json.loads(
            raw, object_pairs_hook=no_duplicate_pairs, parse_constant=reject_json_constant
        )
    except (ValueError, TypeError) as error:
        failures.append(failure(f"{label}_invalid_json", category, path.as_posix(), message=str(error)))
        return None


def parse_json_decimal(value, path, recorder, category):
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        recorder.add_issue(category, "parity_unparseable", path, "number", repr(value))
        return None
    try:
        result = Decimal(str(value))
    except InvalidOperation:
        recorder.add_issue(category, "parity_unparseable", path, "number", repr(value))
        return None
    if not result.is_finite():
        recorder.add_issue(category, "parity_unparseable", path, "finite number", repr(value))
        return None
    return result


def validate_color_canonical(value):
    if not isinstance(value, str):
        raise TokenParseError(f"color must be a string, got {type(value).__name__}")
    if HASH_COLOR_RE.fullmatch(value):
        return
    match = RGBA_COLOR_RE.fullmatch(value)
    if match:
        red, green, blue = int(match.group(1)), int(match.group(2)), int(match.group(3))
        alpha = Decimal(match.group(4))
        if red <= 255 and green <= 255 and blue <= 255 and Decimal(0) <= alpha <= Decimal(1):
            return
    raise TokenParseError(f"invalid canonical color token {value!r}")


def parse_font_stack(raw):
    if not isinstance(raw, str) or not raw.strip():
        raise TokenParseError("font stack must be a non-empty string")
    families = []
    buffer = []
    in_quotes = False
    index = 0
    while index < len(raw):
        char = raw[index]
        if char == "\\" and in_quotes:
            if index + 1 >= len(raw):
                raise TokenParseError("dangling escape in font stack")
            buffer.append(raw[index + 1])
            index += 2
            continue
        if char == '"':
            in_quotes = not in_quotes
            index += 1
            continue
        if char == "," and not in_quotes:
            families.append("".join(buffer).strip())
            buffer = []
            index += 1
            continue
        buffer.append(char)
        index += 1
    if in_quotes:
        raise TokenParseError("unterminated quote in font stack")
    families.append("".join(buffer).strip())
    if any(not family for family in families):
        raise TokenParseError("empty font family in stack")
    return families


def strip_kotlin_comments(text):
    out = list(text)
    index = 0
    length = len(text)
    while index < length:
        char = text[index]
        if char == '"':
            if text.startswith('"""', index):
                end = text.find('"""', index + 3)
                if end < 0:
                    raise TokenParseError("unterminated triple-quoted string")
                index = end + 3
                continue
            cursor = index + 1
            while cursor < length:
                if text[cursor] == "\\":
                    cursor += 2
                    continue
                if text[cursor] == '"':
                    cursor += 1
                    break
                cursor += 1
            else:
                raise TokenParseError("unterminated string literal")
            index = cursor
            continue
        if char == "'":
            cursor = index + 1
            while cursor < length:
                if text[cursor] == "\\":
                    cursor += 2
                    continue
                if text[cursor] == "'":
                    cursor += 1
                    break
                cursor += 1
            else:
                raise TokenParseError("unterminated character literal")
            index = cursor
            continue
        if text.startswith("//", index):
            end = text.find("\n", index)
            if end < 0:
                end = length
            for position in range(index, end):
                out[position] = " "
            index = end
            continue
        if text.startswith("/*", index):
            depth = 1
            cursor = index + 2
            while cursor < length and depth:
                if text.startswith("/*", cursor):
                    depth += 1
                    cursor += 2
                elif text.startswith("*/", cursor):
                    depth -= 1
                    cursor += 2
                else:
                    cursor += 1
            if depth:
                raise TokenParseError("unterminated block comment")
            for position in range(index, cursor):
                if out[position] != "\n":
                    out[position] = " "
            index = cursor
            continue
        index += 1
    return "".join(out)


def find_matching(text, open_index, open_char, close_char):
    depth = 0
    index = open_index
    length = len(text)
    while index < length:
        char = text[index]
        if char == '"':
            if text.startswith('"""', index):
                end = text.find('"""', index + 3)
                if end < 0:
                    raise TokenParseError("unterminated triple-quoted string")
                index = end + 3
                continue
            cursor = index + 1
            while cursor < length:
                if text[cursor] == "\\":
                    cursor += 2
                    continue
                if text[cursor] == '"':
                    cursor += 1
                    break
                cursor += 1
            else:
                raise TokenParseError("unterminated string literal")
            index = cursor
            continue
        if char == open_char:
            depth += 1
        elif char == close_char:
            depth -= 1
            if depth == 0:
                return index
        index += 1
    raise TokenParseError(f"unbalanced {open_char}{close_char} block")


def split_top_level(text, delimiter=","):
    parts = []
    start = 0
    depth = 0
    index = 0
    length = len(text)
    while index < length:
        char = text[index]
        if char == '"':
            if text.startswith('"""', index):
                end = text.find('"""', index + 3)
                if end < 0:
                    raise TokenParseError("unterminated triple-quoted string")
                index = end + 3
                continue
            cursor = index + 1
            while cursor < length:
                if text[cursor] == "\\":
                    cursor += 2
                    continue
                if text[cursor] == '"':
                    cursor += 1
                    break
                cursor += 1
            else:
                raise TokenParseError("unterminated string literal")
            index = cursor
            continue
        if char in "([{":
            depth += 1
        elif char in ")]}":
            depth -= 1
            if depth < 0:
                raise TokenParseError("unbalanced closing delimiter")
        elif char == delimiter and depth == 0:
            parts.append(text[start:index].strip())
            start = index + 1
        index += 1
    if depth != 0:
        raise TokenParseError("unbalanced delimiter in literal")
    parts.append(text[start:].strip())
    return [part for part in parts if part]


def parse_named_args(args_text):
    result = {}
    for part in split_top_level(args_text):
        match = re.match(r"^([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.+)$", part, re.S)
        if not match:
            raise TokenParseError(f"expected named argument, got {part[:80]!r}")
        name, expression = match.group(1), match.group(2).strip()
        if name in result:
            raise TokenParseError(f"duplicate named argument {name}")
        result[name] = expression
    if not result:
        raise TokenParseError("empty argument list")
    return result


def parse_kotlin_string(expression):
    expression = expression.strip()
    if (
        len(expression) < 2
        or not expression.startswith('"')
        or not expression.endswith('"')
        or expression.startswith('"""')
    ):
        raise TokenParseError(f"expected string literal, got {expression[:60]!r}")
    body = expression[1:-1]
    out = []
    index = 0
    while index < len(body):
        char = body[index]
        if char == "\\":
            if index + 1 >= len(body):
                raise TokenParseError("dangling escape in string")
            nxt = body[index + 1]
            escapes = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "\\": "\\", "$": "$", "'": "'"}
            if nxt in escapes:
                out.append(escapes[nxt])
                index += 2
                continue
            if nxt == "u":
                digits = body[index + 2:index + 6]
                if len(digits) != 4 or any(digit not in "0123456789abcdefABCDEF" for digit in digits):
                    raise TokenParseError("invalid unicode escape")
                out.append(chr(int(digits, 16)))
                index += 6
                continue
            raise TokenParseError(f"unsupported escape \\{nxt}")
        if char == '"':
            raise TokenParseError("unescaped quote in string literal")
        if char == "$":
            raise TokenParseError("string templates are not accepted in token literals")
        out.append(char)
        index += 1
    return "".join(out)


def parse_int(expression, label):
    expression = expression.strip()
    if not INT_LITERAL_RE.fullmatch(expression):
        raise TokenParseError(f"{label}: expected integer literal, got {expression[:60]!r}")
    return int(expression)


def parse_decimal(expression, label):
    expression = expression.strip()
    if not FLOAT_LITERAL_RE.fullmatch(expression):
        raise TokenParseError(f"{label}: expected numeric literal, got {expression[:60]!r}")
    numeric = expression[:-1] if expression[-1] in "fF" else expression
    try:
        value = Decimal(numeric)
    except InvalidOperation as error:
        raise TokenParseError(f"{label}: invalid number {expression!r}") from error
    if not value.is_finite():
        raise TokenParseError(f"{label}: non-finite number {expression!r}")
    return value


def parse_bool(expression, label):
    expression = expression.strip()
    if expression == "true":
        return True
    if expression == "false":
        return False
    raise TokenParseError(f"{label}: expected boolean literal, got {expression[:60]!r}")


def parse_list_literal(expression, item_parser, label):
    expression = expression.strip()
    match = re.match(r"^listOf\s*\(", expression)
    if not match:
        raise TokenParseError(f"{label}: expected listOf(...), got {expression[:60]!r}")
    open_index = match.end() - 1
    close_index = find_matching(expression, open_index, "(", ")")
    if expression[close_index + 1:].strip():
        raise TokenParseError(f"{label}: unexpected trailing tokens after listOf")
    parts = split_top_level(expression[open_index + 1:close_index])
    return [item_parser(part, f"{label}[{index}]") for index, part in enumerate(parts)]


def mask_comments(text, style):
    out = list(text)
    index = 0
    length = len(text)
    line_comment = style in ("slash", "js")
    slash_block = style in ("slash", "js", "css")
    xml_block = style == "xml"
    quote_style = style in ("slash", "js")
    while index < length:
        char = text[index]
        if quote_style and (char in ('"', "'", "`")):
            if style == "slash" and char == '"' and text.startswith('"""', index):
                end = text.find('"""', index + 3)
                index = length if end < 0 else end + 3
                continue
            cursor = index + 1
            while cursor < length:
                if text[cursor] == "\\":
                    cursor += 2
                    continue
                if text[cursor] == char:
                    cursor += 1
                    break
                cursor += 1
            index = cursor
            continue
        if line_comment and text.startswith("//", index):
            end = text.find("\n", index)
            if end < 0:
                end = length
            for position in range(index, end):
                out[position] = " "
            index = end
            continue
        if slash_block and text.startswith("/*", index):
            end = text.find("*/", index + 2)
            stop = length if end < 0 else end + 2
            for position in range(index, stop):
                if out[position] != "\n":
                    out[position] = " "
            index = stop
            continue
        if xml_block and text.startswith("<!--", index):
            end = text.find("-->", index + 4)
            stop = length if end < 0 else end + 3
            for position in range(index, stop):
                if out[position] != "\n":
                    out[position] = " "
            index = stop
            continue
        index += 1
    return "".join(out)


def mask_for_extension(text, suffix):
    if suffix in (".xml", ".html", ".htm"):
        return mask_comments(text, "xml")
    if suffix == ".css":
        return mask_comments(text, "css")
    if suffix in (".js", ".ts", ".tsx", ".jsx"):
        return mask_comments(text, "js")
    return mask_comments(text, "slash")


def mask_kotlin_comments_and_literals(text):
    """Mask Kotlin comments, literals and import lines while preserving offsets.

    Block comments are tracked with nesting. Quoted segments inside string
    templates follow the Q9/Q11 masking boundary pinned in test_check_conventions.
    """
    out = list(text)
    index = 0
    length = len(text)

    def blank(start, stop):
        for position in range(start, min(stop, length)):
            if out[position] != "\n":
                out[position] = " "

    while index < length:
        char = text[index]
        if text.startswith("//", index):
            end = text.find("\n", index)
            if end < 0:
                end = length
            blank(index, end)
            index = end
            continue
        if text.startswith("/*", index):
            depth = 1
            cursor = index + 2
            while cursor < length and depth:
                if text.startswith("/*", cursor):
                    depth += 1
                    cursor += 2
                elif text.startswith("*/", cursor):
                    depth -= 1
                    cursor += 2
                else:
                    cursor += 1
            blank(index, cursor)
            index = cursor
            continue
        if text.startswith('"""', index):
            end = text.find('"""', index + 3)
            stop = length if end < 0 else end + 3
            blank(index, stop)
            index = stop
            continue
        if char in ('"', "'"):
            cursor = index + 1
            while cursor < length:
                current = text[cursor]
                if current == "\\":
                    cursor += 2
                    continue
                if current == char:
                    cursor += 1
                    break
                if current == "\n":
                    break
                cursor += 1
            stop = min(cursor, length)
            blank(index, stop)
            index = stop
            continue
        if char == "`":
            cursor = index + 1
            while cursor < length and text[cursor] not in ("`", "\n"):
                cursor += 1
            if cursor < length and text[cursor] == "`":
                cursor += 1
            blank(index, cursor)
            index = cursor
            continue
        index += 1
    masked = "".join(out)
    return IMPORT_RE.sub(
        lambda match: "".join("\n" if item == "\n" else " " for item in match.group(0)),
        masked,
    )


class ParityRecorder:
    def __init__(self):
        self.issues = []
        self.checked = 0
        self.categories = set()

    def add_issue(self, category, code, path, expected=None, actual=None, message=""):
        self.issues.append(failure(code, category, path, expected, actual, message))

    def check_value(self, category, path, expected, actual):
        self.checked += 1
        self.categories.add(category)
        if expected != actual:
            self.add_issue(
                category,
                "parity_mismatch",
                path,
                expected,
                actual,
                f"{path}: expected {expected!r}, actual {actual!r}",
            )


def require_arg_keys(args, required, label):
    required_set = set(required)
    missing = sorted(required_set - set(args))
    unexpected = sorted(set(args) - required_set)
    if missing:
        raise TokenParseError(f"{label}: missing arguments {missing}")
    if unexpected:
        raise TokenParseError(f"{label}: unexpected arguments {unexpected}")


def extract_body(clean, header_regex, label):
    matches = list(re.finditer(header_regex, clean))
    if len(matches) != 1:
        raise TokenParseError(f"{label}: expected exactly one declaration, found {len(matches)}")
    open_index = clean.find("{", matches[0].end())
    if open_index < 0:
        raise TokenParseError(f"{label}: missing body brace")
    close_index = find_matching(clean, open_index, "{", "}")
    return clean[open_index + 1:close_index]


def extract_object_block(clean, name):
    return extract_body(clean, r"\bobject\s+" + re.escape(name) + r"\b", f"object {name}")


def extract_data_class_body(clean, name):
    return extract_body(clean, r"\bdata class\s+" + re.escape(name) + r"\b", f"data class {name}")


def extract_enum_body(clean, name):
    return extract_body(clean, r"\benum class\s+" + re.escape(name) + r"\b", f"enum class {name}")


def extract_companion(body, label):
    matches = list(re.finditer(r"\bcompanion\s+object\b", body))
    if len(matches) != 1:
        raise TokenParseError(f"{label}: expected one companion object, found {len(matches)}")
    open_index = body.find("{", matches[0].end())
    if open_index < 0:
        raise TokenParseError(f"{label}: missing companion body")
    close_index = find_matching(body, open_index, "{", "}")
    return body[open_index + 1:close_index]


def extract_val_call_args(scope, val_name, type_name, label):
    pattern = (
        r"\bval\s+" + re.escape(val_name)
        + r"\s*(?::\s*" + re.escape(type_name) + r"\s*)?=\s*"
        + re.escape(type_name) + r"\s*\("
    )
    matches = list(re.finditer(pattern, scope))
    if len(matches) != 1:
        raise TokenParseError(f"{label}: expected one constructor call for {val_name}, found {len(matches)}")
    open_index = matches[0].end() - 1
    close_index = find_matching(scope, open_index, "(", ")")
    return parse_named_args(scope[open_index + 1:close_index])


def parse_constructor_expression(expression, type_name, label):
    expression = expression.strip()
    match = re.match(r"^" + re.escape(type_name) + r"\s*\(", expression)
    if not match:
        raise TokenParseError(f"{label}: expected {type_name}(...), got {expression[:80]!r}")
    open_index = match.end() - 1
    close_index = find_matching(expression, open_index, "(", ")")
    if expression[close_index + 1:].strip():
        raise TokenParseError(f"{label}: unexpected trailing tokens after {type_name}")
    return parse_named_args(expression[open_index + 1:close_index])


def extract_const_string(block, name, label):
    matches = list(re.finditer(
        r"\bconst\s+val\s+" + re.escape(name) + r"\s*=\s*(\"(?:[^\"\\]|\\.)*\")",
        block,
    ))
    if len(matches) != 1:
        raise TokenParseError(f"{label}: expected one string const {name}, found {len(matches)}")
    return parse_kotlin_string(matches[0].group(1))


def extract_const_int(block, name, label):
    matches = list(re.finditer(
        r"\bconst\s+val\s+" + re.escape(name) + r"\s*=\s*([+-]?\d+)\b",
        block,
    ))
    if len(matches) != 1:
        raise TokenParseError(f"{label}: expected one integer const {name}, found {len(matches)}")
    return int(matches[0].group(1))


def extract_val_list_parts(scope, val_name, label):
    pattern = (
        r"\bval\s+" + re.escape(val_name)
        + r"\s*(?::\s*List<[^>]+>\s*)?=\s*listOf\s*\("
    )
    matches = list(re.finditer(pattern, scope))
    if len(matches) != 1:
        raise TokenParseError(f"{label}: expected one listOf for {val_name}, found {len(matches)}")
    open_index = matches[0].end() - 1
    close_index = find_matching(scope, open_index, "(", ")")
    return split_top_level(scope[open_index + 1:close_index])


def extract_val_expression(scope, val_name, type_name, label):
    pattern = (
        r"\bval\s+" + re.escape(val_name)
        + r"\s*(?::\s*" + re.escape(type_name) + r"\s*)?=\s*"
        + r"([^\n]+)"
    )
    matches = list(re.finditer(pattern, scope))
    if len(matches) != 1:
        raise TokenParseError(f"{label}: expected one value for {val_name}, found {len(matches)}")
    return matches[0].group(1).strip()


def parse_color_token_expression(expression, label):
    expression = expression.strip()
    match = re.fullmatch(r"colorToken\(\s*(\"(?:[^\"\\]|\\.)*\")\s*\)", expression)
    if not match:
        raise TokenParseError(f"{label}: expected colorToken(\"...\"), got {expression[:80]!r}")
    value = parse_kotlin_string(match.group(1))
    validate_color_canonical(value)
    return value


def parse_color_palette(clean, function_name):
    pattern = (
        r"\bprivate\s+fun\s+" + function_name
        + r"\s*\(\s*\)\s*:\s*SpatialColorTokensV2\s*=\s*SpatialColorTokensV2\s*\("
    )
    matches = list(re.finditer(pattern, clean))
    if len(matches) != 1:
        raise TokenParseError(f"{function_name}: expected exactly one palette function, found {len(matches)}")
    open_index = matches[0].end() - 1
    close_index = find_matching(clean, open_index, "(", ")")
    args = parse_named_args(clean[open_index + 1:close_index])
    require_arg_keys(args, COLOR_KEYS, function_name)
    return {
        key: parse_color_token_expression(args[key], f"{function_name}.{key}")
        for key in COLOR_KEYS
    }


def parse_schema_version(clean):
    block = extract_object_block(clean, "SpatialDesignTokensV2")
    return extract_const_string(block, "SCHEMA_VERSION", "SpatialDesignTokensV2.SCHEMA_VERSION")


def parse_always_dark(clean):
    block = extract_object_block(clean, "SpatialAlwaysDarkTokensV2")
    label = "SpatialAlwaysDarkTokensV2"
    symbols = {
        "CSS_COLOR_SCHEME": extract_const_string(block, "CSS_COLOR_SCHEME", f"{label}.CSS_COLOR_SCHEME"),
        "SAFETY_ORB_SIZE_PT": extract_const_int(block, "SAFETY_ORB_SIZE_PT", f"{label}.SAFETY_ORB_SIZE_PT"),
    }
    for name in ("REMOTE_CANVAS_BG", "TELEMETRY_BG", "SAFETY_ORB_BG"):
        symbols[name] = parse_color_token_expression(
            extract_val_expression(block, name, "SpatialColorTokenV2", f"{label}.{name}"),
            f"{label}.{name}",
        )
    args = extract_val_call_args(block, "SURFACES", "SpatialAlwaysDarkSurfacesV2", f"{label}.SURFACES")
    require_arg_keys(
        args,
        ("remoteCanvasBg", "telemetryBg", "safetyOrbBg", "safetyOrbSizePt", "colorScheme"),
        f"{label}.SURFACES",
    )

    def resolve_identifier(expression):
        expression = expression.strip()
        if expression.startswith("SpatialAlwaysDarkTokensV2."):
            expression = expression.split(".", 1)[1]
        return symbols.get(expression)

    result = {}
    for key in ("remoteCanvasBg", "telemetryBg", "safetyOrbBg"):
        expression = args[key].strip()
        value = resolve_identifier(expression)
        if value is None and expression.startswith("colorToken("):
            value = parse_color_token_expression(expression, f"{label}.SURFACES.{key}")
        if not isinstance(value, str):
            raise TokenParseError(f"{label}.SURFACES.{key}: unresolved color reference {expression!r}")
        validate_color_canonical(value)
        result[key] = value
    size_expression = args["safetyOrbSizePt"].strip()
    size_value = resolve_identifier(size_expression)
    if size_value is None:
        size_value = parse_int(size_expression, f"{label}.SURFACES.safetyOrbSizePt")
    if isinstance(size_value, bool) or not isinstance(size_value, int):
        raise TokenParseError(f"{label}.SURFACES.safetyOrbSizePt: expected integer")
    result["safetyOrbSizePt"] = size_value
    scheme_expression = args["colorScheme"].strip()
    scheme_value = resolve_identifier(scheme_expression)
    if scheme_value is None:
        scheme_value = parse_kotlin_string(scheme_expression)
    if not isinstance(scheme_value, str):
        raise TokenParseError(f"{label}.SURFACES.colorScheme: expected string")
    result["colorScheme"] = scheme_value
    return result


def parse_font_families(clean):
    body = extract_data_class_body(clean, "SpatialFontFamiliesV2")
    companion = extract_companion(body, "SpatialFontFamiliesV2")
    args = extract_val_call_args(companion, "REFERENCE", "SpatialFontFamiliesV2", "SpatialFontFamiliesV2.REFERENCE")
    require_arg_keys(args, ("sans", "display", "mono", "tabularNumsMono"), "SpatialFontFamiliesV2.REFERENCE")
    string_parser = lambda item, label: parse_kotlin_string(item)
    return {
        "sans": parse_list_literal(args["sans"], string_parser, "fontFamilies.sans"),
        "display": parse_list_literal(args["display"], string_parser, "fontFamilies.display"),
        "mono": parse_list_literal(args["mono"], string_parser, "fontFamilies.mono"),
        "tabularNumsMono": parse_bool(args["tabularNumsMono"], "fontFamilies.tabularNumsMono"),
    }


def parse_weight_enum(clean):
    body = extract_enum_body(clean, "SpatialFontWeightV2")
    entries_text = body.split(";", 1)[0]
    mapping = {}
    for part in split_top_level(entries_text):
        match = re.fullmatch(r"([A-Za-z_][A-Za-z0-9_]*)\s*\(\s*([+-]?\d+)\s*\)", part)
        if not match:
            raise TokenParseError(f"SpatialFontWeightV2: invalid entry {part[:60]!r}")
        mapping[match.group(1)] = int(match.group(2))
    if not mapping:
        raise TokenParseError("SpatialFontWeightV2: no enum entries")
    return mapping


def parse_weights(clean):
    block = extract_object_block(clean, "SpatialWeightsV2")
    return {
        key: extract_const_int(block, key.upper(), f"SpatialWeightsV2.{key.upper()}")
        for key in WEIGHT_KEYS
    }


def parse_typography(clean):
    weight_enum = parse_weight_enum(clean)
    body = extract_data_class_body(clean, "SpatialTypographyScaleV2")
    companion = extract_companion(body, "SpatialTypographyScaleV2")
    args = extract_val_call_args(companion, "REFERENCE", "SpatialTypographyScaleV2", "SpatialTypographyScaleV2.REFERENCE")
    require_arg_keys(args, TYPOGRAPHY_ROLES, "SpatialTypographyScaleV2.REFERENCE")
    result = {}
    for role in TYPOGRAPHY_ROLES:
        label = f"typography.{role}"
        style_args = parse_constructor_expression(args[role], "SpatialTextStyleTokenV2", label)
        allowed = {"fontSizeSp", "weight", "lineHeightMultiplier", "letterSpacingEm", "usesMonospace", "tabularNums"}
        required = ("fontSizeSp", "weight", "lineHeightMultiplier", "letterSpacingEm")
        missing = sorted(set(required) - set(style_args))
        unexpected = sorted(set(style_args) - allowed)
        if missing or unexpected:
            raise TokenParseError(f"{label}: missing={missing} unexpected={unexpected}")
        weight_match = re.fullmatch(r"SpatialFontWeightV2\.([A-Za-z_][A-Za-z0-9_]*)", style_args["weight"].strip())
        if not weight_match or weight_match.group(1) not in weight_enum:
            raise TokenParseError(f"{label}: unresolved weight {style_args['weight']!r}")
        result[role] = {
            "size": parse_decimal(style_args["fontSizeSp"], f"{label}.fontSizeSp"),
            "weight": weight_enum[weight_match.group(1)],
            "lineHeight": parse_decimal(style_args["lineHeightMultiplier"], f"{label}.lineHeightMultiplier"),
            "letterSpacing": parse_decimal(style_args["letterSpacingEm"], f"{label}.letterSpacingEm"),
        }
    return result


def parse_spacing(clean):
    body = extract_data_class_body(clean, "SpatialSpacingTokensV2")
    companion = extract_companion(body, "SpatialSpacingTokensV2")
    args = extract_val_call_args(companion, "REFERENCE", "SpatialSpacingTokensV2", "SpatialSpacingTokensV2.REFERENCE")
    local_keys = tuple(local_key for _, local_key in SPACING_KEYS)
    require_arg_keys(args, local_keys + ("scaleDp",), "SpatialSpacingTokensV2.REFERENCE")
    result = {
        json_key: parse_int(args[local_key], f"spacing.{json_key}")
        for json_key, local_key in SPACING_KEYS
    }
    result["scaleDp"] = parse_list_literal(args["scaleDp"], parse_int, "spacing.scaleDp")
    return result


def parse_radii(clean):
    body = extract_data_class_body(clean, "SpatialRadiusTokensV2")
    companion = extract_companion(body, "SpatialRadiusTokensV2")
    args = extract_val_call_args(companion, "REFERENCE", "SpatialRadiusTokensV2", "SpatialRadiusTokensV2.REFERENCE")
    required = (
        "cardSmDp", "cardMdDp", "cardLgDp", "cardPillDp",
        "controlXsDp", "controlSmDp", "controlMdDp", "controlLgDp", "hudOverlayDp",
    )
    require_arg_keys(args, required, "SpatialRadiusTokensV2.REFERENCE")
    return {key: parse_int(args[key], f"radii.{key}") for key in required}


def parse_controls(clean):
    block = extract_object_block(clean, "SpatialControlScaleV2")
    result = {}
    for size in CONTROL_SIZES:
        upper = size.upper()
        label = f"SpatialControlScaleV2.{upper}"
        args = extract_val_call_args(block, upper, "SpatialControlTokensV2", label)
        required = (
            "size", "heightDp", "mobileHeightDp", "fontSizeSp",
            "iconSizePx", "horizontalPaddingDp", "cornerRadiusDp",
        )
        require_arg_keys(args, required, label)
        if args["size"].strip() != f"SpatialControlSizeV2.{upper}":
            raise TokenParseError(f"{label}: size must be SpatialControlSizeV2.{upper}")
        result[size] = {
            "heightDp": parse_int(args["heightDp"], f"{label}.heightDp"),
            "mobileHeightDp": parse_int(args["mobileHeightDp"], f"{label}.mobileHeightDp"),
            "fontSizeSp": parse_decimal(args["fontSizeSp"], f"{label}.fontSizeSp"),
            "iconSizePx": parse_int(args["iconSizePx"], f"{label}.iconSizePx"),
            "horizontalPaddingDp": parse_int(args["horizontalPaddingDp"], f"{label}.horizontalPaddingDp"),
            "cornerRadiusDp": parse_int(args["cornerRadiusDp"], f"{label}.cornerRadiusDp"),
        }
    return result


def parse_cubic_bezier(clean, expression, label):
    expression = expression.strip()
    if expression == "SpatialCubicBezierV2.STANDARD":
        body = extract_data_class_body(clean, "SpatialCubicBezierV2")
        companion = extract_companion(body, "SpatialCubicBezierV2")
        args = extract_val_call_args(companion, "STANDARD", "SpatialCubicBezierV2", f"{label}.STANDARD")
    else:
        args = parse_constructor_expression(expression, "SpatialCubicBezierV2", label)
    require_arg_keys(args, ("x1", "y1", "x2", "y2"), label)
    return [parse_decimal(args[key], f"{label}.{key}") for key in ("x1", "y1", "x2", "y2")]


def parse_spring(expression, label):
    args = parse_constructor_expression(expression, "SpatialSpringTokensV2", label)
    require_arg_keys(args, MOTION_SPRING_KEYS, label)
    return {key: parse_decimal(args[key], f"{label}.{key}") for key in MOTION_SPRING_KEYS}


def parse_motion(clean):
    body = extract_data_class_body(clean, "SpatialMotionTokensV2")
    companion = extract_companion(body, "SpatialMotionTokensV2")
    args = extract_val_call_args(companion, "REFERENCE", "SpatialMotionTokensV2", "SpatialMotionTokensV2.REFERENCE")
    required = (
        "fastMs", "baseMs", "easing", "springSnappy", "springGentle",
        "picoCompositorEyeGazeLatencyMs",
    )
    require_arg_keys(args, required, "SpatialMotionTokensV2.REFERENCE")
    return {
        "fastMs": parse_int(args["fastMs"], "motion.fastMs"),
        "baseMs": parse_int(args["baseMs"], "motion.baseMs"),
        "easing": parse_cubic_bezier(clean, args["easing"], "motion.easing"),
        "springSnappy": parse_spring(args["springSnappy"], "motion.springSnappy"),
        "springGentle": parse_spring(args["springGentle"], "motion.springGentle"),
        "picoCompositorEyeGazeLatencyMs": parse_int(
            args["picoCompositorEyeGazeLatencyMs"], "motion.picoCompositorEyeGazeLatencyMs"
        ),
    }


def parse_icon(clean):
    block = extract_object_block(clean, "SpatialIconTokensV2")
    label = "SpatialIconTokensV2"
    declared = [
        parse_int(part, f"{label}.JSON_DECLARED_DISPLAY_SIZES_PX")
        for part in extract_val_list_parts(block, "JSON_DECLARED_DISPLAY_SIZES_PX", label)
    ]
    allowed = [
        parse_int(part, f"{label}.ALLOWED_DISPLAY_SIZES_PX")
        for part in extract_val_list_parts(block, "ALLOWED_DISPLAY_SIZES_PX", label)
    ]
    forbidden = [
        parse_kotlin_string(part)
        for part in extract_val_list_parts(block, "FORBIDDEN_USAGES", label)
    ]
    return {
        "name": extract_const_string(block, "LIBRARY_NAME", f"{label}.LIBRARY_NAME"),
        "version": extract_const_string(block, "VERSION", f"{label}.VERSION"),
        "weight": extract_const_string(block, "WEIGHT", f"{label}.WEIGHT"),
        "viewBox": extract_const_string(block, "VIEW_BOX", f"{label}.VIEW_BOX"),
        "declaredSizesPx": declared,
        "allowedDisplaySizesPx": allowed,
        "forbiddenUsages": forbidden,
    }


def parse_role_domains(clean):
    body = extract_enum_body(clean, "SpatialRoleDomainV2")
    entries_text = body.split(";", 1)[0]
    result = []
    for part in split_top_level(entries_text):
        match = re.fullmatch(
            r"([A-Za-z_][A-Za-z0-9_]*)\s*\(\s*(\"(?:[^\"\\]|\\.)*\")\s*\)", part
        )
        if not match:
            raise TokenParseError(f"SpatialRoleDomainV2: invalid entry {part[:60]!r}")
        result.append(parse_kotlin_string(match.group(2)))
    if not result:
        raise TokenParseError("SpatialRoleDomainV2: no entries")
    return result


LOCAL_TOKEN_PARSERS = (
    ("schemaVersion", parse_schema_version),
    ("colors", lambda clean: {
        "dark": parse_color_palette(clean, "darkColorTokens"),
        "light": parse_color_palette(clean, "lightColorTokens"),
    }),
    ("alwaysDarkSurfaces", parse_always_dark),
    ("typography", lambda clean: {
        "families": parse_font_families(clean),
        "scale": parse_typography(clean),
    }),
    ("weights", parse_weights),
    ("spacing", parse_spacing),
    ("radii", parse_radii),
    ("controlScale", parse_controls),
    ("motion", parse_motion),
    ("iconLibrary", parse_icon),
    ("roleDomains", parse_role_domains),
)


def check_upstream_lock(root, tokens_text):
    failures = []
    lock_result = {
        "ok": True,
        "sourceCommit": UPSTREAM_SOURCE_COMMIT,
        "files": [],
        "kotlinPins": {},
    }
    upstream_dir = root / UPSTREAM_RELATIVE_DIR
    for filename, expected in UPSTREAM_LOCK.items():
        path = upstream_dir / filename
        relative = path.relative_to(root).as_posix()
        entry = {"path": relative, "expectedSha256": expected, "actualSha256": None, "ok": False}
        try:
            digest = snapshot_sha256(path)
        except OSError as error:
            failures.append(failure(
                "upstream_file_missing", "upstreamLock", relative, expected, None,
                f"cannot read vendored upstream snapshot: {error}",
            ))
            lock_result["ok"] = False
            lock_result["files"].append(entry)
            continue
        entry["actualSha256"] = digest
        entry["ok"] = digest == expected
        if not entry["ok"]:
            failures.append(failure(
                "upstream_lock_mismatch", "upstreamLock", relative, expected, digest,
                "vendored upstream snapshot does not match pinned SHA-256",
            ))
            lock_result["ok"] = False
        lock_result["files"].append(entry)
    if tokens_text is None:
        lock_result["ok"] = False
        return lock_result, failures
    try:
        clean = strip_kotlin_comments(tokens_text)
        block = extract_object_block(clean, "SpatialDesignTokensV2")
        commit = extract_const_string(block, "UPSTREAM_SOURCE_COMMIT", "SpatialDesignTokensV2.UPSTREAM_SOURCE_COMMIT")
        lock_result["kotlinPins"]["sourceCommit"] = commit
        if commit != UPSTREAM_SOURCE_COMMIT:
            failures.append(failure(
                "upstream_lock_pin_mismatch", "upstreamLock",
                "tokens.SpatialDesignTokensV2.UPSTREAM_SOURCE_COMMIT",
                UPSTREAM_SOURCE_COMMIT, commit,
            ))
            lock_result["ok"] = False
        for filename, constant_name in UPSTREAM_PIN_CONSTANTS.items():
            pin = extract_const_string(block, constant_name, f"SpatialDesignTokensV2.{constant_name}")
            lock_result["kotlinPins"][filename] = pin
            if pin != UPSTREAM_LOCK[filename]:
                failures.append(failure(
                    "upstream_lock_pin_mismatch", "upstreamLock",
                    f"tokens.SpatialDesignTokensV2.{constant_name}",
                    UPSTREAM_LOCK[filename], pin,
                ))
                lock_result["ok"] = False
    except TokenParseError as error:
        failures.append(failure(
            "upstream_lock_pin_unparseable", "upstreamLock",
            "tokens.SpatialDesignTokensV2", "pinned upstream constants", str(error), str(error),
        ))
        lock_result["ok"] = False
    return lock_result, failures


def parse_local_token_model(tokens_text, recorder):
    model = {}
    if tokens_text is None:
        return None
    try:
        clean = strip_kotlin_comments(tokens_text)
    except TokenParseError as error:
        recorder.add_issue("tokenSource", "token_source_unparseable", "tokens", "parseable Kotlin source", str(error), str(error))
        return None
    for section, parser in LOCAL_TOKEN_PARSERS:
        try:
            model[section] = parser(clean)
        except TokenParseError as error:
            recorder.add_issue(
                section, "token_source_unparseable", f"tokens.{section}",
                "parseable WP-01 token definition", str(error), str(error),
            )
            model[section] = None
    return model


def get_json_path(container, keys, recorder, category):
    current = container
    walked = []
    for key in keys:
        walked.append(key)
        if not isinstance(current, dict):
            recorder.add_issue(category, "parity_unparseable", ".".join(walked[:-1]) or "json", "object", type(current).__name__)
            return MISSING
        if key not in current:
            recorder.add_issue(category, "parity_missing", ".".join(walked), "present", "missing")
            return MISSING
        current = current[key]
    return current


def require_exact_json_keys(mapping, keys, prefix, recorder, category):
    if not isinstance(mapping, dict):
        recorder.add_issue(category, "parity_unparseable", prefix, "object", type(mapping).__name__)
        return False
    missing = sorted(set(keys) - set(mapping))
    unexpected = sorted(set(mapping) - set(keys))
    for key in missing:
        recorder.add_issue(category, "parity_missing", f"{prefix}.{key}", "present", "missing")
    for key in unexpected:
        recorder.add_issue(category, "parity_unexpected", f"{prefix}.{key}", "absent", "present")
    return not missing and not unexpected


def read_json_int(value, path, recorder, category):
    if isinstance(value, bool) or not isinstance(value, int):
        recorder.add_issue(category, "parity_unparseable", path, "integer", repr(value))
        return None
    return value


def read_json_int_list(value, path, recorder, category):
    if not isinstance(value, list):
        recorder.add_issue(category, "parity_unparseable", path, "integer list", repr(value))
        return None
    result = []
    for index, item in enumerate(value):
        parsed = read_json_int(item, f"{path}[{index}]", recorder, category)
        if parsed is None:
            return None
        result.append(parsed)
    return result


def read_json_string_list(value, path, recorder, category):
    if not isinstance(value, list) or not all(isinstance(item, str) for item in value):
        recorder.add_issue(category, "parity_unparseable", path, "string list", repr(value))
        return None
    return list(value)


def compare_color_map(upstream, local_palette, prefix, recorder, category):
    if local_palette is None:
        return
    require_exact_json_keys(upstream, COLOR_KEYS, prefix, recorder, category)
    if not isinstance(upstream, dict):
        return
    for key in COLOR_KEYS:
        if key not in upstream:
            continue
        path = f"{prefix}.{key}"
        raw = upstream[key]
        if not isinstance(raw, str):
            recorder.add_issue(category, "parity_unparseable", path, "canonical color string", repr(raw))
            continue
        try:
            validate_color_canonical(raw)
        except TokenParseError as error:
            recorder.add_issue(category, "parity_unparseable", path, "canonical #RRGGBB or rgba(...)", raw, str(error))
            continue
        recorder.check_value(category, path, raw, local_palette[key])


def compare_colors(upstream_root, local, recorder):
    colors = get_json_path(upstream_root, ["meta", "colors"], recorder, "colors")
    if colors is MISSING:
        return
    category = "colors"
    if not isinstance(colors, dict):
        recorder.add_issue(category, "parity_unparseable", "meta.colors", "object", type(colors).__name__)
        return
    require_exact_json_keys(colors, ("dark", "light", "alwaysDarkSurfaces"), "meta.colors", recorder, category)
    local_colors = local.get("colors") or {}
    if "dark" in colors:
        compare_color_map(colors["dark"], local_colors.get("dark"), "meta.colors.dark", recorder, category)
    if "light" in colors:
        compare_color_map(colors["light"], local_colors.get("light"), "meta.colors.light", recorder, category)
    if "alwaysDarkSurfaces" in colors:
        compare_always_dark(colors["alwaysDarkSurfaces"], local.get("alwaysDarkSurfaces"), recorder)


def compare_always_dark(upstream, local, recorder):
    category = "alwaysDarkSurfaces"
    prefix = "meta.colors.alwaysDarkSurfaces"
    keys = ("remoteCanvasBg", "telemetryBg", "safetyOrbBg", "safetyOrbSizePt")
    if local is None:
        if isinstance(upstream, dict):
            require_exact_json_keys(upstream, keys, prefix, recorder, category)
        return
    require_exact_json_keys(upstream, keys, prefix, recorder, category)
    if not isinstance(upstream, dict):
        return
    for key in keys[:3]:
        if key not in upstream:
            continue
        path = f"{prefix}.{key}"
        raw = upstream[key]
        if not isinstance(raw, str):
            recorder.add_issue(category, "parity_unparseable", path, "canonical color string", repr(raw))
            continue
        try:
            validate_color_canonical(raw)
        except TokenParseError as error:
            recorder.add_issue(category, "parity_unparseable", path, "canonical color string", raw, str(error))
            continue
        recorder.check_value(category, path, raw, local[key])
    if "safetyOrbSizePt" in upstream:
        value = read_json_int(upstream["safetyOrbSizePt"], f"{prefix}.safetyOrbSizePt", recorder, category)
        if value is not None:
            recorder.check_value(category, f"{prefix}.safetyOrbSizePt", value, local["safetyOrbSizePt"])
    recorder.check_value(
        category, "tokens.alwaysDark.colorScheme",
        FROZEN_ALWAYS_DARK_COLOR_SCHEME, local["colorScheme"],
    )


def compare_typography(upstream_root, local, recorder):
    category = "typography"
    typography = get_json_path(upstream_root, ["meta", "typography"], recorder, category)
    if typography is MISSING:
        return
    require_exact_json_keys(
        typography, ("fontSans", "fontDisplay", "fontMono", "tabularNumsMono", "scale"),
        "meta.typography", recorder, category,
    )
    if not isinstance(typography, dict):
        return
    local_typography = local.get("typography") or {}
    local_families = local_typography.get("families")
    local_scale = local_typography.get("scale")
    if local_families is not None:
        for json_key, local_key in (("fontSans", "sans"), ("fontDisplay", "display"), ("fontMono", "mono")):
            if json_key not in typography:
                continue
            path = f"meta.typography.{json_key}"
            raw = typography[json_key]
            if not isinstance(raw, str):
                recorder.add_issue(category, "parity_unparseable", path, "font stack string", repr(raw))
                continue
            try:
                parsed = parse_font_stack(raw)
            except TokenParseError as error:
                recorder.add_issue(category, "parity_unparseable", path, "parseable font stack", raw, str(error))
                continue
            recorder.check_value(category, path, parsed, local_families[local_key])
        if "tabularNumsMono" in typography:
            raw = typography["tabularNumsMono"]
            if not isinstance(raw, bool):
                recorder.add_issue(category, "parity_unparseable", "meta.typography.tabularNumsMono", "boolean", repr(raw))
            else:
                recorder.check_value(category, "meta.typography.tabularNumsMono", raw, local_families["tabularNumsMono"])
    if "scale" not in typography:
        return
    scale = typography["scale"]
    if not isinstance(scale, dict):
        recorder.add_issue(category, "parity_unparseable", "meta.typography.scale", "object", type(scale).__name__)
        return
    require_exact_json_keys(scale, TYPOGRAPHY_ROLES, "meta.typography.scale", recorder, category)
    if local_scale is None:
        return
    for role in TYPOGRAPHY_ROLES:
        if role not in scale:
            continue
        raw_role = scale[role]
        base = f"meta.typography.scale.{role}"
        require_exact_json_keys(raw_role, ("size", "weight", "lineHeight", "letterSpacing"), base, recorder, category)
        if not isinstance(raw_role, dict):
            continue
        local_style = local_scale[role]
        for json_key, local_key, kind in (("size", "size", "decimal"), ("weight", "weight", "int"), ("lineHeight", "lineHeight", "decimal")):
            if json_key not in raw_role:
                continue
            path = f"{base}.{json_key}"
            if kind == "int":
                parsed = read_json_int(raw_role[json_key], path, recorder, category)
            else:
                parsed = parse_json_decimal(raw_role[json_key], path, recorder, category)
            if parsed is not None:
                recorder.check_value(category, path, parsed, local_style[local_key])
        if "letterSpacing" in raw_role:
            path = f"{base}.letterSpacing"
            raw_spacing = raw_role["letterSpacing"]
            if not isinstance(raw_spacing, str):
                recorder.add_issue(category, "parity_unparseable", path, "em string", repr(raw_spacing))
                continue
            match = LETTER_SPACING_RE.fullmatch(raw_spacing)
            if not match:
                recorder.add_issue(category, "parity_unparseable", path, "em string like 0.02em", raw_spacing)
                continue
            try:
                parsed_spacing = Decimal(match.group(1))
            except InvalidOperation:
                recorder.add_issue(category, "parity_unparseable", path, "em string like 0.02em", raw_spacing)
                continue
            recorder.check_value(category, path, parsed_spacing, local_style["letterSpacing"])


def compare_weights(upstream_root, local, recorder):
    category = "weights"
    weights = get_json_path(upstream_root, ["meta", "weights"], recorder, category)
    if weights is MISSING or local.get("weights") is None:
        return
    require_exact_json_keys(weights, WEIGHT_KEYS, "meta.weights", recorder, category)
    if not isinstance(weights, dict):
        return
    for key in WEIGHT_KEYS:
        if key not in weights:
            continue
        parsed = read_json_int(weights[key], f"meta.weights.{key}", recorder, category)
        if parsed is not None:
            recorder.check_value(category, f"meta.weights.{key}", parsed, local["weights"][key])


def compare_spacing(upstream_root, local, recorder):
    category = "spacing"
    spacing = get_json_path(upstream_root, ["meta", "spacing"], recorder, category)
    if spacing is MISSING or local.get("spacing") is None:
        return
    json_keys = tuple(json_key for json_key, _ in SPACING_KEYS)
    require_exact_json_keys(spacing, json_keys, "meta.spacing", recorder, category)
    if not isinstance(spacing, dict):
        return
    for json_key, _ in SPACING_KEYS:
        if json_key not in spacing:
            continue
        parsed = read_json_int(spacing[json_key], f"meta.spacing.{json_key}", recorder, category)
        if parsed is not None:
            recorder.check_value(category, f"meta.spacing.{json_key}", parsed, local["spacing"][json_key])


def compare_radii_and_controls(upstream_root, local, recorder):
    local_radii = local.get("radii")
    local_controls = local.get("controlScale")
    radii_json = get_json_path(upstream_root, ["meta", "radii"], recorder, "radii")
    if radii_json is not MISSING and local_radii is not None:
        require_exact_json_keys(radii_json, tuple(key for key, _ in RADII_KEYS), "meta.radii", recorder, "radii")
        if isinstance(radii_json, dict):
            for json_key, local_key in RADII_KEYS:
                if json_key not in radii_json:
                    continue
                parsed = read_json_int(radii_json[json_key], f"meta.radii.{json_key}", recorder, "radii")
                if parsed is not None:
                    recorder.check_value("radii", f"meta.radii.{json_key}", parsed, local_radii[local_key])
    if local_radii is not None:
        recorder.check_value(
            "radii", "tokens.radii.hudOverlayDp",
            FROZEN_HUD_OVERLAY_RADIUS_DP, local_radii["hudOverlayDp"],
        )
    controls_json = get_json_path(upstream_root, ["meta", "controlScale"], recorder, "controlScale")
    if controls_json is MISSING:
        return
    require_exact_json_keys(controls_json, CONTROL_SIZES, "meta.controlScale", recorder, "controlScale")
    if not isinstance(controls_json, dict):
        return
    control_radius_map = dict(CONTROL_RADII_KEYS)
    for size in CONTROL_SIZES:
        if size not in controls_json:
            continue
        raw_control = controls_json[size]
        base = f"meta.controlScale.{size}"
        require_exact_json_keys(
            raw_control, tuple(json_key for json_key, _ in CONTROL_UPSTREAM_TO_LOCAL),
            base, recorder, "controlScale",
        )
        if not isinstance(raw_control, dict):
            continue
        local_control = local_controls[size] if local_controls is not None else None
        for json_key, local_key in CONTROL_UPSTREAM_TO_LOCAL:
            if json_key not in raw_control:
                continue
            path = f"{base}.{json_key}"
            if local_key == "fontSizeSp":
                parsed = parse_json_decimal(raw_control[json_key], path, recorder, "controlScale")
            else:
                parsed = read_json_int(raw_control[json_key], path, recorder, "controlScale")
            if parsed is not None and local_control is not None:
                recorder.check_value("controlScale", path, parsed, local_control[local_key])
        if local_radii is not None and "radius" in raw_control:
            parsed_radius = read_json_int(raw_control["radius"], f"{base}.radius", recorder, "radii")
            if parsed_radius is not None:
                local_radius_key = control_radius_map[size]
                recorder.check_value(
                    "radii", f"tokens.radii.{local_radius_key}",
                    parsed_radius, local_radii[local_radius_key],
                )


def compare_motion(upstream_root, local, recorder):
    category = "motion"
    motion = get_json_path(upstream_root, ["meta", "motion"], recorder, category)
    local_motion = local.get("motion")
    if motion is MISSING or local_motion is None:
        return
    require_exact_json_keys(
        motion, ("fastMs", "baseMs", "easing", "springSnappy", "springGentle"),
        "meta.motion", recorder, category,
    )
    if not isinstance(motion, dict):
        return
    for key in ("fastMs", "baseMs"):
        if key not in motion:
            continue
        parsed = read_json_int(motion[key], f"meta.motion.{key}", recorder, category)
        if parsed is not None:
            recorder.check_value(category, f"meta.motion.{key}", parsed, local_motion[key])
    if "easing" in motion:
        raw_easing = motion["easing"]
        if not isinstance(raw_easing, list) or len(raw_easing) != 4:
            recorder.add_issue(category, "parity_unparseable", "meta.motion.easing", "4-number list", repr(raw_easing))
        else:
            for index, item in enumerate(raw_easing):
                parsed = parse_json_decimal(item, f"meta.motion.easing[{index}]", recorder, category)
                if parsed is not None:
                    recorder.check_value(category, f"meta.motion.easing[{index}]", parsed, local_motion["easing"][index])
    for spring_key in ("springSnappy", "springGentle"):
        if spring_key not in motion:
            continue
        raw_spring = motion[spring_key]
        base = f"meta.motion.{spring_key}"
        require_exact_json_keys(raw_spring, MOTION_SPRING_KEYS, base, recorder, category)
        if not isinstance(raw_spring, dict):
            continue
        for key in MOTION_SPRING_KEYS:
            if key not in raw_spring:
                continue
            parsed = parse_json_decimal(raw_spring[key], f"{base}.{key}", recorder, category)
            if parsed is not None:
                recorder.check_value(category, f"{base}.{key}", parsed, local_motion[spring_key][key])
    recorder.check_value(
        category, "tokens.motion.picoCompositorEyeGazeLatencyMs",
        FROZEN_PICO_GAZE_LATENCY_MS, local_motion["picoCompositorEyeGazeLatencyMs"],
    )


def compare_icon(upstream_root, local, recorder):
    category = "iconLibrary"
    icon = get_json_path(upstream_root, ["meta", "iconLibrary"], recorder, category)
    local_icon = local.get("iconLibrary")
    if icon is MISSING:
        return
    require_exact_json_keys(
        icon, ("name", "version", "weight", "viewBox", "sizesPx", "forbidden"),
        "meta.iconLibrary", recorder, category,
    )
    if not isinstance(icon, dict):
        return
    if local_icon is None:
        return
    for key, local_key in (("name", "name"), ("version", "version"), ("weight", "weight"), ("viewBox", "viewBox")):
        if key not in icon:
            continue
        raw = icon[key]
        if not isinstance(raw, str):
            recorder.add_issue(category, "parity_unparseable", f"meta.iconLibrary.{key}", "string", repr(raw))
            continue
        recorder.check_value(category, f"meta.iconLibrary.{key}", raw, local_icon[local_key])
    declared_sizes = None
    if "sizesPx" in icon:
        declared_sizes = read_json_int_list(icon["sizesPx"], "meta.iconLibrary.sizesPx", recorder, category)
        if declared_sizes is not None:
            recorder.check_value(category, "meta.iconLibrary.sizesPx", declared_sizes, local_icon["declaredSizesPx"])
    if "forbidden" in icon:
        forbidden = read_json_string_list(icon["forbidden"], "meta.iconLibrary.forbidden", recorder, category)
        if forbidden is not None:
            recorder.check_value(category, "meta.iconLibrary.forbidden", forbidden, local_icon["forbiddenUsages"])
    lg_icon = None
    control_scale = upstream_root.get("meta", {}).get("controlScale", {}) if isinstance(upstream_root, dict) else {}
    if isinstance(control_scale, dict) and isinstance(control_scale.get("lg"), dict):
        raw_lg_icon = control_scale["lg"].get("icon")
        if isinstance(raw_lg_icon, int) and not isinstance(raw_lg_icon, bool):
            lg_icon = raw_lg_icon
    if declared_sizes is not None and lg_icon is not None:
        expected_allowed = sorted(set(declared_sizes) | {lg_icon})
        recorder.check_value(
            category, "tokens.iconLibrary.allowedDisplaySizesPx",
            expected_allowed, local_icon["allowedDisplaySizesPx"],
        )


def compare_role_domains(upstream_root, local, recorder):
    category = "roleDomains"
    roles = get_json_path(upstream_root, ["meta", "roleDomains"], recorder, category)
    if roles is MISSING or local.get("roleDomains") is None:
        return
    parsed = read_json_string_list(roles, "meta.roleDomains", recorder, category)
    if parsed is not None:
        recorder.check_value(category, "meta.roleDomains", parsed, local["roleDomains"])


def check_token_parity(root, tokens_text, recorder):
    upstream_json_path = root / UPSTREAM_RELATIVE_DIR / "design-tokens.json"
    tokens_path = root / DESIGN_TOKENS_RELATIVE
    upstream_failures = []
    upstream_root = load_json_file(upstream_json_path, "upstream_design_tokens", upstream_failures, "tokenParity")
    for item in upstream_failures:
        recorder.issues.append(item)
    local = parse_local_token_model(tokens_text, recorder)
    if local is None:
        return {
            "ok": False,
            "checkedFields": recorder.checked,
            "categories": sorted(recorder.categories),
            "upstreamPath": UPSTREAM_RELATIVE_DIR + "/design-tokens.json",
            "tokensPath": DESIGN_TOKENS_RELATIVE,
            "issues": recorder.issues,
        }
    if upstream_root is not None:
        if not isinstance(upstream_root, dict):
            recorder.add_issue("tokenParity", "parity_unparseable", "json", "object", type(upstream_root).__name__)
        else:
            if local.get("schemaVersion") is not None:
                schema = upstream_root.get("schemaVersion", MISSING)
                if schema is MISSING:
                    recorder.add_issue("schemaVersion", "parity_missing", "schemaVersion", "present", "missing")
                elif not isinstance(schema, str):
                    recorder.add_issue("schemaVersion", "parity_unparseable", "schemaVersion", "string", repr(schema))
                else:
                    recorder.check_value("schemaVersion", "schemaVersion", schema, local["schemaVersion"])
            compare_colors(upstream_root, local, recorder)
            compare_typography(upstream_root, local, recorder)
            compare_weights(upstream_root, local, recorder)
            compare_spacing(upstream_root, local, recorder)
            compare_radii_and_controls(upstream_root, local, recorder)
            compare_motion(upstream_root, local, recorder)
            compare_icon(upstream_root, local, recorder)
            compare_role_domains(upstream_root, local, recorder)
    return {
        "ok": not recorder.issues,
        "checkedFields": recorder.checked,
        "categories": sorted(recorder.categories),
        "upstreamPath": UPSTREAM_RELATIVE_DIR + "/design-tokens.json",
        "tokensPath": DESIGN_TOKENS_RELATIVE,
        "issues": recorder.issues,
    }


def scan_hardcoded_colors(apps_dir, root, failures):
    empty = {"occurrences": [], "scannedFiles": 0, "byPattern": {name: 0 for name, _ in COLOR_PATTERNS}, "baselineCount": 0}
    if not apps_dir.is_dir():
        failures.append(failure("apps_missing", "hardcoded_color", APPS_RELATIVE, "apps directory", "missing"))
        return empty
    occurrences = []
    scanned_files = 0
    for path in sorted(apps_dir.rglob("*"), key=lambda item: item.as_posix()):
        if not path.is_file() or path.suffix.lower() not in SCAN_EXTENSIONS:
            continue
        relative = path.relative_to(root).as_posix()
        if set(relative.split("/")) & SCAN_SKIP_DIR_NAMES:
            continue
        if "/src/test/" in relative or "/src/androidTest/" in relative:
            continue
        try:
            text = path.read_text(encoding="utf-8")
        except (OSError, UnicodeDecodeError) as error:
            failures.append(failure("apps_unreadable", "hardcoded_color", relative, "UTF-8 text", str(error)))
            continue
        scanned_files += 1
        suffix = path.suffix.lower()
        masked = mask_for_extension(text, suffix)
        named_masked = mask_kotlin_comments_and_literals(text) if suffix == ".kt" else None
        for pattern_name, regex in COLOR_PATTERNS:
            if pattern_name == "named_color":
                if named_masked is None:
                    continue
                scan_text = named_masked
            else:
                scan_text = masked
            for match in regex.finditer(scan_text):
                if pattern_name == "color_int":
                    literal = f"Color(0x{match.group(1)})"
                elif pattern_name == "named_color":
                    literal = f"Color.{match.group(1)}"
                else:
                    literal = match.group(0)
                line = scan_text.count("\n", 0, match.start()) + 1
                column = match.start() - scan_text.rfind("\n", 0, match.start())
                occurrences.append({
                    "file": relative,
                    "line": line,
                    "column": column,
                    "literal": literal,
                    "pattern": pattern_name,
                })
    occurrences.sort(key=lambda item: (item["file"], item["line"], item["column"], item["literal"]))
    by_pattern = {name: 0 for name, _ in COLOR_PATTERNS}
    for item in occurrences:
        by_pattern[item["pattern"]] += 1
    return {
        "occurrences": occurrences,
        "scannedFiles": scanned_files,
        "byPattern": by_pattern,
        "baselineCount": len(occurrences),
    }


def is_valid_repo_app_file(value):
    if not isinstance(value, str) or not value.startswith("apps/") or "\\" in value:
        return False
    if value.endswith("/") or "//" in value:
        return False
    parts = PurePosixPath(value).parts
    return len(parts) >= 2 and parts[0] == "apps" and all(part not in (".", "..") for part in parts)


def is_valid_whitelist_literal(literal):
    if not isinstance(literal, str) or not literal:
        return False
    return any(re.fullmatch(pattern.pattern, literal) for _, pattern in COLOR_PATTERNS)


def is_valid_nonempty_text(value):
    return isinstance(value, str) and bool(value.strip()) and not PLACEHOLDER_RE.search(value)


def display_path(path, root):
    try:
        return path.resolve().relative_to(root.resolve()).as_posix()
    except ValueError:
        return path.as_posix()


def load_whitelist(path, root, failures):
    failures_before = len(failures)
    data = load_json_file(path, "whitelist", failures, "whitelist")
    if data is None:
        return None
    shown = display_path(path, root)
    if not isinstance(data, dict):
        failures.append(failure("whitelist_invalid", "whitelist", shown, "object", type(data).__name__))
        return None
    for key in sorted(set(data) - WHITELIST_TOP_KEYS):
        failures.append(failure("whitelist_invalid", "whitelist", f"{shown}:{key}", "known key", "unexpected"))
    schema_version = data.get("schemaVersion")
    if isinstance(schema_version, bool) or schema_version != 1:
        failures.append(failure("whitelist_invalid", "whitelist", f"{shown}:schemaVersion", 1, repr(schema_version)))
    if "description" in data and not isinstance(data["description"], str):
        failures.append(failure("whitelist_invalid", "whitelist", f"{shown}:description", "string", type(data["description"]).__name__))
    entries_raw = data.get("entries")
    if not isinstance(entries_raw, list):
        failures.append(failure("whitelist_invalid", "whitelist", f"{shown}:entries", "list", type(entries_raw).__name__))
        return None
    entries = {}
    seen_files = set()
    for index, entry in enumerate(entries_raw):
        base = f"entries[{index}]"
        issues = []
        if not isinstance(entry, dict):
            failures.append(failure("whitelist_invalid", "whitelist", base, "object", type(entry).__name__))
            continue
        for key in sorted(set(entry) - WHITELIST_ENTRY_KEYS):
            issues.append(failure("whitelist_invalid", "whitelist", f"{base}.{key}", "known key", "unexpected"))
        for required in ("file", "owner", "expiresOn", "ticket", "literals"):
            if required not in entry:
                issues.append(failure("whitelist_invalid", "whitelist", f"{base}.{required}", "present", "missing"))
        file_value = entry.get("file")
        if "file" in entry:
            if not is_valid_repo_app_file(file_value):
                issues.append(failure("whitelist_invalid", "whitelist", f"{base}.file", "repo-relative apps/ path", repr(file_value)))
            elif file_value in seen_files:
                issues.append(failure("whitelist_duplicate_file", "whitelist", f"{base}.file", "unique file entry", file_value))
            else:
                seen_files.add(file_value)
        if "owner" in entry and not is_valid_nonempty_text(entry.get("owner")):
            issues.append(failure("whitelist_invalid", "whitelist", f"{base}.owner", "non-placeholder owner", repr(entry.get("owner"))))
        expires_value = None
        if "expiresOn" in entry:
            raw_date = entry.get("expiresOn")
            if not isinstance(raw_date, str) or not ISO_DATE_RE.fullmatch(raw_date):
                issues.append(failure("whitelist_invalid", "whitelist", f"{base}.expiresOn", "YYYY-MM-DD", repr(raw_date)))
            else:
                try:
                    expires_value = date.fromisoformat(raw_date)
                except ValueError as error:
                    issues.append(failure("whitelist_invalid", "whitelist", f"{base}.expiresOn", "valid date", raw_date, str(error)))
        if "ticket" in entry and not is_valid_nonempty_text(entry.get("ticket")):
            issues.append(failure("whitelist_invalid", "whitelist", f"{base}.ticket", "non-placeholder ticket", repr(entry.get("ticket"))))
        if "reason" in entry and not is_valid_nonempty_text(entry.get("reason")):
            issues.append(failure("whitelist_invalid", "whitelist", f"{base}.reason", "non-placeholder reason", repr(entry.get("reason"))))
        literals_value = entry.get("literals")
        literals = {}
        if "literals" in entry:
            if not isinstance(literals_value, dict) or not literals_value:
                issues.append(failure("whitelist_invalid", "whitelist", f"{base}.literals", "non-empty object", repr(literals_value)))
            else:
                for literal, count in sorted(literals_value.items()):
                    if not is_valid_whitelist_literal(literal):
                        issues.append(failure("whitelist_invalid_literal", "whitelist", f"{base}.literals[{literal}]", "scanner literal", repr(literal)))
                        continue
                    if isinstance(count, bool) or not isinstance(count, int) or count < 1:
                        issues.append(failure("whitelist_invalid_count", "whitelist", f"{base}.literals[{literal}]", "positive integer", repr(count)))
                        continue
                    literals[literal] = count
        failures.extend(issues)
        if not issues:
            entries[file_value] = {
                "file": file_value,
                "owner": entry["owner"],
                "expiresOn": expires_value,
                "expiresOnText": entry["expiresOn"],
                "ticket": entry["ticket"],
                "reason": entry.get("reason"),
                "literals": literals,
            }
    if len(failures) > failures_before:
        return {"path": shown, "entries": entries, "valid": False}
    return {"path": shown, "entries": entries, "valid": True}


def load_base_state(path, root, failures):
    failures_before = len(failures)
    data = load_json_file(path, "base_state", failures, "baseState")
    if data is None:
        return None
    shown = display_path(path, root)
    if not isinstance(data, dict):
        failures.append(failure("base_state_invalid", "baseState", shown, "object", type(data).__name__))
        return None
    for key in sorted(set(data) - {"schemaVersion", "baseline"}):
        failures.append(failure("base_state_invalid", "baseState", f"{shown}:{key}", "known key", "unexpected"))
    schema_version = data.get("schemaVersion")
    if isinstance(schema_version, bool) or schema_version != 1:
        failures.append(failure("base_state_invalid", "baseState", f"{shown}:schemaVersion", 1, repr(schema_version)))
    baseline = data.get("baseline")
    if not isinstance(baseline, list):
        failures.append(failure("base_state_invalid", "baseState", f"{shown}:baseline", "list", type(baseline).__name__))
        return None
    counts = {}
    for index, item in enumerate(baseline):
        base = f"baseline[{index}]"
        if not isinstance(item, dict):
            failures.append(failure("base_state_invalid", "baseState", base, "object", type(item).__name__))
            continue
        for key in sorted(set(item) - {"file", "literal", "count"}):
            failures.append(failure("base_state_invalid", "baseState", f"{base}.{key}", "known key", "unexpected"))
        file_value = item.get("file")
        literal = item.get("literal")
        count = item.get("count")
        valid = True
        if not is_valid_repo_app_file(file_value):
            failures.append(failure("base_state_invalid", "baseState", f"{base}.file", "repo-relative apps/ path", repr(file_value)))
            valid = False
        if not is_valid_whitelist_literal(literal):
            failures.append(failure("base_state_invalid", "baseState", f"{base}.literal", "scanner literal", repr(literal)))
            valid = False
        if isinstance(count, bool) or not isinstance(count, int) or count < 1:
            failures.append(failure("base_state_invalid", "baseState", f"{base}.count", "positive integer", repr(count)))
            valid = False
        if not valid:
            continue
        key = (file_value, literal)
        if key in counts:
            failures.append(failure("base_state_duplicate", "baseState", base, "unique (file, literal) entry", f"{file_value} {literal}"))
            continue
        counts[key] = count
    if len(failures) > failures_before:
        return {"path": shown, "counts": counts, "valid": False}
    return {"path": shown, "counts": counts, "valid": True}


def occurrence_violation(occurrence, code, waiver, message):
    return failure(
        code,
        "hardcoded_color",
        f"{occurrence['file']}:{occurrence['line']}:{occurrence['column']}",
        "no hardcoded UI color outside token definitions or active waiver",
        occurrence["literal"],
        message,
        file=occurrence["file"],
        line=occurrence["line"],
        column=occurrence["column"],
        literal=occurrence["literal"],
        pattern=occurrence["pattern"],
        waiver=waiver,
    )


def group_occurrences(occurrences):
    grouped = {}
    for occurrence in occurrences:
        grouped.setdefault((occurrence["file"], occurrence["literal"]), []).append(occurrence)
    return grouped


def evaluate_whitelist(occurrences, whitelist, today):
    entries = whitelist["entries"]
    grouped = group_occurrences(occurrences)
    violations = []
    expired_entries = []
    stale_entries = []
    waived_count = 0
    expired_files = set()
    for file_value, entry in sorted(entries.items()):
        if entry["expiresOn"] < today:
            expired_files.add(file_value)
            expired_entries.append({
                "file": file_value,
                "owner": entry["owner"],
                "ticket": entry["ticket"],
                "expiresOn": entry["expiresOnText"],
            })
            file_occurrences = [item for item in occurrences if item["file"] == file_value]
            if not file_occurrences:
                violations.append(failure(
                    "whitelist_expired", "whitelist", f"whitelist:{file_value}",
                    f"removed or renewed before expiry {entry['expiresOnText']}",
                    entry["expiresOnText"],
                    f"whitelist entry for {file_value} expired on {entry['expiresOnText']}",
                    file=file_value, owner=entry["owner"], ticket=entry["ticket"],
                ))
            for occurrence in file_occurrences:
                violations.append(occurrence_violation(
                    occurrence, "whitelist_expired", "whitelist-expired",
                    f"whitelist entry for {file_value} expired on {entry['expiresOnText']}",
                ))
        for literal, allowed in sorted(entry["literals"].items()):
            actual = len(grouped.get((file_value, literal), []))
            if actual < allowed:
                stale_entries.append({
                    "file": file_value,
                    "literal": literal,
                    "allowed": allowed,
                    "actual": actual,
                })
                violations.append(failure(
                    "stale_whitelist_entry", "whitelist",
                    f"whitelist:{file_value}:{literal}",
                    allowed, actual,
                    f"stale whitelist entry for {literal} in {file_value}: "
                    f"allows {allowed}, found {actual}; lower or remove it",
                    file=file_value, literal=literal, allowed=allowed, waiver="stale",
                ))
    for (file_value, literal), group in sorted(grouped.items()):
        entry = entries.get(file_value)
        if file_value in expired_files:
            continue
        allowed = entry["literals"].get(literal, 0) if entry is not None else 0
        if allowed == 0:
            for occurrence in group:
                violations.append(occurrence_violation(
                    occurrence, "hardcoded_color_unwaived", "none",
                    f"unwaived hardcoded color {literal} in {file_value}",
                ))
            continue
        waived = min(len(group), allowed)
        waived_count += waived
        for occurrence in group[allowed:]:
            violations.append(occurrence_violation(
                occurrence, "hardcoded_color_unwaived", "whitelist",
                f"exceeds whitelisted count {allowed} for {literal} in {file_value}",
            ))
    violations.sort(key=lambda item: (item.get("file", ""), item.get("line", 0), item.get("column", 0), item["path"], item["code"]))
    return {
        "waivedCount": waived_count,
        "violations": violations,
        "expiredWhitelistEntries": expired_entries,
        "staleWhitelistEntries": stale_entries,
        "staleBaseEntries": [],
    }


def evaluate_base_state(occurrences, base_state):
    counts = base_state["counts"]
    grouped = group_occurrences(occurrences)
    violations = []
    stale_entries = []
    waived_count = 0
    for (file_value, literal), allowed in sorted(counts.items()):
        actual = len(grouped.get((file_value, literal), []))
        if actual < allowed:
            stale_entries.append({
                "file": file_value,
                "literal": literal,
                "allowed": allowed,
                "actual": actual,
            })
    for (file_value, literal), group in sorted(grouped.items()):
        allowed = counts.get((file_value, literal), 0)
        waived = min(len(group), allowed)
        waived_count += waived
        for occurrence in group[allowed:]:
            exemption = "baseState" if allowed else "none"
            violations.append(occurrence_violation(
                occurrence, "hardcoded_color_unwaived", exemption,
                f"hardcoded color {literal} in {file_value} is beyond the base state (allowed {allowed})",
            ))
    violations.sort(key=lambda item: (item.get("file", ""), item.get("line", 0), item.get("column", 0), item["path"], item["code"]))
    return {
        "waivedCount": waived_count,
        "violations": violations,
        "expiredWhitelistEntries": [],
        "staleWhitelistEntries": [],
        "staleBaseEntries": stale_entries,
    }


def run_checks(root, whitelist_arg, base_state_arg, today):
    failures = []
    tokens_path = root / DESIGN_TOKENS_RELATIVE
    tokens_text = None
    try:
        tokens_text = tokens_path.read_text(encoding="utf-8")
    except OSError as error:
        failures.append(failure(
            "token_source_missing", "tokenSource", DESIGN_TOKENS_RELATIVE,
            "readable WP-01 token source", "missing", f"cannot read: {error}",
        ))
    except UnicodeDecodeError as error:
        failures.append(failure(
            "token_source_invalid_utf8", "tokenSource", DESIGN_TOKENS_RELATIVE,
            "UTF-8 source", "invalid", str(error),
        ))
    lock_result, lock_failures = check_upstream_lock(root, tokens_text)
    failures.extend(lock_failures)
    parity_recorder = ParityRecorder()
    token_parity = check_token_parity(root, tokens_text, parity_recorder)
    failures.extend(parity_recorder.issues)
    scan_failures = []
    scan = scan_hardcoded_colors(root / APPS_RELATIVE, root, scan_failures)
    whitelist_path = Path(whitelist_arg) if whitelist_arg else root / WHITELIST_RELATIVE
    base_state_path = Path(base_state_arg) if base_state_arg else None
    config_failures = list(scan_failures)
    if base_state_path is not None:
        mode = "baseState"
        base_state = load_base_state(base_state_path, root, config_failures)
        summary = evaluate_base_state(scan["occurrences"], base_state) if base_state is not None else {
            "waivedCount": 0, "violations": [], "expiredWhitelistEntries": [],
            "staleWhitelistEntries": [], "staleBaseEntries": [],
        }
    else:
        mode = "whitelist"
        whitelist = load_whitelist(whitelist_path, root, config_failures)
        summary = evaluate_whitelist(scan["occurrences"], whitelist, today) if whitelist is not None else {
            "waivedCount": 0, "violations": [], "expiredWhitelistEntries": [],
            "staleWhitelistEntries": [], "staleBaseEntries": [],
        }
    gate_failures = list(config_failures)
    gate_failures.extend(summary["violations"])
    failures.extend(gate_failures)
    color_ok = not gate_failures
    payload = {
        "ok": not failures,
        "verdict": "PASSED" if not failures else "FAILED",
        "exitCode": EXIT_PASSED if not failures else EXIT_FAILED,
        "schemaVersion": 1,
        "upstreamLock": lock_result,
        "tokenParity": token_parity,
        "hardcodedColors": {
            "ok": color_ok,
            "mode": mode,
            "configPath": display_path(whitelist_path if mode == "whitelist" else base_state_path, root),
            "baselineCount": scan["baselineCount"],
            "scannedFiles": scan["scannedFiles"],
            "byPattern": scan["byPattern"],
            "waivedCount": summary["waivedCount"],
            "configIssues": config_failures,
            "violations": summary["violations"],
            "expiredWhitelistEntries": summary["expiredWhitelistEntries"],
            "staleWhitelistEntries": summary["staleWhitelistEntries"],
            "staleBaseEntries": summary["staleBaseEntries"],
            "occurrences": scan["occurrences"],
        },
        "failures": failures,
    }
    return payload


def build_parser():
    parser = argparse.ArgumentParser(
        prog="check_design_tokens.py",
        description="KR1.1 WP-08 fail-closed design token parity and hardcoded UI color gate.",
        epilog=(
            "Exit codes: 0 PASSED; 1 FAILED (mismatch, missing/invalid input, expired/invalid "
            "whitelist or base state, unwaived hardcoded color); 2 CLI usage error. "
            "Read-only: never writes files."
        ),
    )
    parser.add_argument("--root", default=".", help="repository root to check (default: current directory)")
    parser.add_argument("--whitelist", default=None, help=f"whitelist JSON path (default: <root>/{WHITELIST_RELATIVE})")
    parser.add_argument("--base-state", default=None, help="baseline JSON from a prior --json run; only violations beyond it fail (whitelist is not loaded)")
    parser.add_argument("--today", type=parse_cli_date, default=None, help="override UTC today for expiry checks (YYYY-MM-DD)")
    parser.add_argument("--json", action="store_true", help="print one deterministic JSON report on stdout")
    return parser


def parse_cli_date(value):
    if not ISO_DATE_RE.fullmatch(value):
        raise argparse.ArgumentTypeError(f"expected YYYY-MM-DD, got {value!r}")
    try:
        return date.fromisoformat(value)
    except ValueError as error:
        raise argparse.ArgumentTypeError(str(error)) from error


def render_text(payload):
    if payload["ok"]:
        colors = payload["hardcodedColors"]
        return (
            f"PASSED: token parity ({payload['tokenParity']['checkedFields']} fields) and "
            f"hardcoded-color gate ({colors['baselineCount']} baseline, {colors['waivedCount']} waived, "
            f"mode={colors['mode']})"
        )
    lines = [f"FAILED: {len(payload['failures'])} design token check failure(s)"]
    for item in payload["failures"][:200]:
        lines.append(f"- [{item['code']}] {item['path']}: {item['message']}")
    if len(payload["failures"]) > 200:
        lines.append(f"- ... {len(payload['failures']) - 200} more failure(s)")
    return "\n".join(lines)


def main(argv=None):
    parser = build_parser()
    args = parser.parse_args(argv)
    today = args.today or datetime.now(timezone.utc).date()
    payload = run_checks(Path(args.root), args.whitelist, args.base_state, today)
    if args.json:
        print(json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True))
    else:
        print(render_text(payload))
    return payload["exitCode"]


if __name__ == "__main__":
    sys.exit(main())
