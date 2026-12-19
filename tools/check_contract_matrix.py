"""Check repository contract baselines without network access or Gradle execution."""

import argparse
import json
from pathlib import Path
import re
import sys
import tomllib

VERSION_CATALOG = "apps/agent-workbench/gradle/libs.versions.toml"
ACP_REGISTRY = "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt"
A2A_RUNTIME = (
    "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/agentcore/loop/PiAgentLoop.kt"
)
MCP_CLIENT = (
    "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/platform/"
    "SpatialMcpClient.kt"
)
AGENT_HUB = (
    "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/platform/"
    "SpatialAgentCoordinator.kt"
)

AETHER_SDK_GROUP = "com.aetherdesk"
AETHER_SDK_ARTIFACT = "aether-client-sdk"
AETHER_SDK_VERSION = "0.6.1"
ACP_PROTOCOL = "spatial-acp/1.0"
ACP_COMMAND_COUNT = 31
A2A_BASELINE = "0.3.0"
MCP_PROTOCOL_VERSION = "2024-11-05"
TUNNEL_ALPN = "aether-tunnel/1"
GATEWAY_ADDRESS = "127.0.0.1:17860"
ANDROID_WORKFLOW = ".github/workflows/android.yml"
FROZEN_CONSTANTS = (
    (
        "contract.a2a.baselineVersion",
        A2A_RUNTIME,
        "A2A_BASELINE",
        A2A_BASELINE,
        "A2A baseline version",
        True,
        ("PiAgentConfig", "PiAgentRuntime"),
    ),
    (
        "contract.tunnel.alpn",
        AGENT_HUB,
        "TUNNEL_ALPN",
        TUNNEL_ALPN,
        "tunnel ALPN",
        False,
        ("SpatialAgentCoordinator",),
    ),
    (
        "contract.gateway.loopback",
        AGENT_HUB,
        "GATEWAY_ADDRESS",
        GATEWAY_ADDRESS,
        "loopback gateway address",
        False,
        ("SpatialAgentCoordinator",),
    ),
)

ACP_COMMANDS = (
    "acp.catalog",
    "workspace.get_state",
    "workspace.list_capabilities",
    "workspace.undo",
    "layout.apply_topology",
    "layout.set_center_deck",
    "layout.configure_wing",
    "layout.toggle_overhead_deck",
    "layout.toggle_hybrid_overlay",
    "window.set_open",
    "theme.set_ui_skin",
    "environment.switch",
    "app.set_language",
    "input.configure",
    "cinema.control",
    "stream.control",
    "stream.send_input",
    "a2a.discover_agents",
    "a2a.send_task",
    "a2a.get_or_cancel_task",
    "web.search",
    "agent.spawn_subagent",
    "mcp.list_servers",
    "mcp.call_tool",
    "skills.list",
    "skills.load",
    "web.fetch",
    "workspace.list_files",
    "workspace.read_file",
    "workspace.write_file",
    "workspace.delete_file",
)

A2A_METHODS = ("message/send", "message/stream", "tasks/get", "tasks/cancel")
MCP_METHODS = ("initialize", "tools/list", "tools/call")
MCP_HEADERS = ("Mcp-Session-Id",)
AGENT_HUB_DECLARATIONS = (
    "AetherAgentHubClient",
    "MobileAgentHostSession",
    "MobileTunnelSession",
    "AetherConnectTarget",
    "AetherConnectionState",
    "AetherMouseButton",
)
AGENT_HUB_COMMANDS = (
    "a2a.discover_agents",
    "a2a.send_task",
    "a2a.get_or_cancel_task",
)

TOKEN = re.compile(
    r"(?P<space>\s+)"
    r"|(?P<line_comment>//[^\n]*)"
    r"|(?P<block_comment>/\*[\s\S]*?\*/)"
    r'|(?P<triple_string>"""(?:\\.|(?!""").)*""")'
    r'|(?P<string>"(?:\\.|[^"\\\n])*")'
    r"|(?P<char>'(?:\\.|[^'\\\n])')"
    r"|(?P<symbol>[A-Za-z_][A-Za-z0-9_]*)"
    r"|(?P<punct>[(){}\[\],=.]|->)"
    r"|(?P<other>.)",
    re.DOTALL,
)
KOTLIN_ESCAPE = re.compile(r'\\(?:u[0-9a-fA-F]{4}|[nrt"\'\\$])')


class Token:
    def __init__(self, kind, value, line):
        self.kind = kind
        self.value = value
        self.line = line


def kotlin_tokens(text):
    """Lex comments and strings so contract parsing ignores commented-out prose."""
    tokens = []
    line = 1
    for match in TOKEN.finditer(text):
        kind = match.lastgroup
        value = match.group()
        if kind in {"space", "line_comment", "block_comment"}:
            line += value.count("\n")
            continue
        if kind == "triple_string":
            tokens.append(Token("string", value[3:-3], line))
        elif kind == "string":
            tokens.append(Token("string", decode_kotlin_string(value[1:-1]), line))
        elif kind == "char":
            tokens.append(Token("char", decode_kotlin_string(value[1:-1]), line))
        elif kind == "symbol":
            tokens.append(Token("symbol", value, line))
        elif kind == "punct":
            tokens.append(Token("punct", value, line))
        else:
            tokens.append(Token("other", value, line))
        line += value.count("\n")
    return tokens


def decode_kotlin_string(value):
    def unescape(match):
        escape = match.group()[1:]
        return {
            "n": "\n",
            "r": "\r",
            "t": "\t",
            '"': '"',
            "'": "'",
            "\\": "\\",
            "$": "$",
        }.get(escape, chr(int(escape[1:], 16)) if escape.startswith("u") else escape)

    return KOTLIN_ESCAPE.sub(unescape, value)


def call_arguments(tokens, open_index):
    """Split top-level comma-separated arguments of a call at its opening parenthesis."""
    if open_index >= len(tokens) or tokens[open_index].value != "(":
        return None
    arguments = []
    current = []
    depth = 0
    for token in tokens[open_index + 1:]:
        if token.value in "([{":
            depth += 1
        elif token.value in ")]}":
            if depth == 0:
                if token.value != ")":
                    return None
                arguments.append(current)
                return arguments
            depth -= 1
        if token.value == "," and depth == 0:
            arguments.append(current)
            current = []
        else:
            current.append(token)
    return None


def named_argument(tokens, open_index, name):
    """Return a literal string from a top-level `name = "..."` call argument."""
    for argument in call_arguments(tokens, open_index) or []:
        if (
            len(argument) == 3
            and argument[0].kind == "symbol"
            and argument[0].value == name
            and argument[1].value == "="
            and argument[2].kind == "string"
        ):
            return argument[2].value
    return None


def calls_named(tokens, name, allow_member=False):
    results = []
    for index in range(len(tokens) - 1):
        token = tokens[index]
        if (
            token.kind == "symbol"
            and token.value == name
            and tokens[index + 1].value == "("
        ):
            previous = tokens[index - 1].value if index else ""
            blocked = {":", "fun", "@"} if allow_member else {".", ":", "fun", "@"}
            if previous not in blocked:
                results.append(index + 1)
    return results


def literal_call(tokens, function_name, key, value):
    """Find `function_name("key", "value" or token sequence)` calls."""
    expected = [value] if isinstance(value, str) else value
    for open_index in calls_named(tokens, function_name):
        arguments = call_arguments(tokens, open_index)
        if not arguments or len(arguments) < 2 or len(arguments[0]) != 1:
            continue
        key_token = arguments[0][0]
        if key_token.kind != "string" or key_token.value != key:
            continue
        actual = [token.value for token in arguments[1]]
        if actual == expected:
            return True
    return False


def put_method_branch(tokens, get_method, cancel_method):
    """Match `put("method", if (...) "cancel" else "get")` in either branch order."""
    for open_index in calls_named(tokens, "put"):
        arguments = call_arguments(tokens, open_index)
        if not arguments or len(arguments) < 2 or len(arguments[0]) != 1:
            continue
        key_token = arguments[0][0]
        if key_token.kind != "string" or key_token.value != "method":
            continue
        branch_strings = [
            token.value for token in arguments[1] if token.kind == "string"
        ]
        if {get_method, cancel_method} <= set(branch_strings):
            return True
    return False


def function_body(tokens, name):
    for index in range(len(tokens) - 1):
        if (
            tokens[index].kind != "symbol"
            or tokens[index].value != "fun"
            or tokens[index + 1].kind != "symbol"
            or tokens[index + 1].value != name
        ):
            continue
        scan = index + 2
        if scan < len(tokens) and tokens[scan].value == "(":
            depth = 0
            while scan < len(tokens):
                if tokens[scan].value == "(":
                    depth += 1
                elif tokens[scan].value == ")":
                    depth -= 1
                    if depth == 0:
                        scan += 1
                        break
                scan += 1
        brace = next(
            (
                position
                for position in range(scan, len(tokens))
                if tokens[position].value == "{"
            ),
            None,
        )
        if brace is None:
            return []
        depth = 0
        body = []
        for token in tokens[brace:]:
            body.append(token)
            if token.value == "{":
                depth += 1
            elif token.value == "}":
                depth -= 1
                if depth == 0:
                    return body
    return []


def function_tokens(tokens, name):
    """Return a block or expression-bodied function's token slice."""
    for index in range(len(tokens) - 1):
        if (
            tokens[index].kind != "symbol"
            or tokens[index].value != "fun"
            or tokens[index + 1].kind != "symbol"
            or tokens[index + 1].value != name
        ):
            continue
        scan = index + 2
        if scan < len(tokens) and tokens[scan].value == "(":
            depth = 0
            while scan < len(tokens):
                if tokens[scan].value == "(":
                    depth += 1
                elif tokens[scan].value == ")":
                    depth -= 1
                    if depth == 0:
                        scan += 1
                        break
                scan += 1
        while scan < len(tokens) and tokens[scan].value not in {"{", "="}:
            scan += 1
        if scan >= len(tokens):
            return []
        if tokens[scan].value == "{":
            return function_body_like(tokens, scan) or []
        body = []
        depth = 0
        body_line = tokens[scan].line
        for token in tokens[scan + 1:]:
            if not body and token.line > body_line:
                body_line = token.line
            if token.value in "([{":
                depth += 1
            elif token.value in ")]}":
                if depth == 0:
                    break
                depth -= 1
            if depth == 0 and body and token.line > body_line and token.value not in {".", "?.", ":"}:
                break
            body.append(token)
        return body
    return []


def const_string(tokens, name, allowed_objects=(), allow_top_level=True):
    """Find `const val NAME [: String] = "..."` in a production scope.

    Top-level declarations are accepted only when ``allow_top_level`` is true.
    Object declarations are accepted only for the explicitly allowed named
    production objects; anonymous objects, classes, functions and companion
    objects inside unrelated classes are rejected.
    """
    scopes = []
    for index in range(len(tokens) - 3):
        token = tokens[index]
        if token.value == "{":
            scopes.append(_brace_scope(tokens, index))
            continue
        if token.value == "}":
            if scopes:
                scopes.pop()
            continue
        if (
            token.kind == "symbol"
            and token.value == "const"
            and tokens[index + 1].kind == "symbol"
            and tokens[index + 1].value == "val"
            and tokens[index + 2].kind == "symbol"
            and tokens[index + 2].value == name
        ):
            valid_scope = False
            if not scopes:
                valid_scope = allow_top_level
            elif len(scopes) == 1:
                scope = scopes[0]
                kind, owner = scope
                valid_scope = kind == "object" and owner in allowed_objects
            if not valid_scope:
                continue
            scan = index + 3
            if scan < len(tokens) and tokens[scan].value == ":":
                scan += 2
            if (
                scan + 1 < len(tokens)
                and tokens[scan].kind == "punct"
                and tokens[scan].value == "="
                and tokens[scan + 1].kind == "string"
            ):
                return tokens[scan + 1].value
            return ""
    return None


def exit_capture_problems(run):
    """Validate the explicit `set +e` -> `$?` capture -> `set -e` -> `exit` pattern."""
    problems = []
    lines = [
        line.strip()
        for line in run.splitlines()
        if line.strip() and not line.strip().startswith("#")
    ]
    for index, line in enumerate(lines):
        if not re.match(r"^set\s+\+e(?:\s|$)", line):
            continue
        if index + 3 >= len(lines):
            problems.append("set +e must be followed by a command, $? capture, and set -e")
            continue
        command = lines[index + 1]
        capture = re.match(
            r'^([A-Za-z_][A-Za-z0-9_]*)=["\']?\$\?["\']?$', lines[index + 2]
        )
        if not capture:
            problems.append("set +e must capture the immediately preceding command's $?")
            continue
        if not re.match(r"^set\s+-e(?:\s|$)", lines[index + 3]):
            problems.append("set +e must restore set -e immediately after capturing $?")
            continue
        if (
            "check_contract_matrix.py" not in command
            and not re.match(r"^bash\s+\./gradlew(?:\s|$)", command)
        ):
            problems.append(
                "set +e must wrap the contract checker or the direct bash ./gradlew command"
            )
        variable = capture.group(1)
        exit_pattern = re.compile(
            rf'^exit\s+["\']?\$\{{?{re.escape(variable)}\}}?["\']?$'
        )
        exit_index = next(
            (
                position
                for position in range(index + 4, len(lines))
                if exit_pattern.match(lines[position])
            ),
            None,
        )
        if exit_index is None:
            problems.append(f"set +e must exit with captured ${variable}")
            continue
        if exit_index != len(lines) - 1:
            problems.append("exit with the captured status must be the final command")
        for intervening in lines[index + 4:exit_index]:
            if re.match(rf"^(?:export\s+)?{re.escape(variable)}=", intervening):
                problems.append(f"captured status {variable} must not be reassigned")
            elif "$?" in intervening:
                problems.append("captured status must not be overwritten by another $? read")
            elif not re.match(r"^(?:echo|printf|cat)\b", intervening):
                problems.append(
                    f"unexpected command between set -e and exit: {intervening}"
                )
    return problems


def _brace_scope(tokens, opening):
    """Return (kind, name) for a brace body, or None for anonymous/block bodies."""
    # Find the declaration head before the brace.  Function bodies, lambdas and
    # initializers are deliberately not accepted as constant scopes.
    scan = opening - 1
    depth = 0
    while scan >= 0:
        value = tokens[scan].value
        if value in ")]":
            depth += 1
        elif value in "([":
            if depth == 0:
                break
            depth -= 1
        elif depth == 0 and value in {"{", "}", ";", "="}:
            break
        scan -= 1
    head = tokens[scan + 1:opening]
    symbols = [item.value for item in head if item.kind == "symbol"]
    if "class" in symbols or "interface" in symbols:
        return ("class", None)
    if "fun" in symbols:
        return ("function", None)
    if "companion" in symbols and "object" in symbols:
        return ("companion object", None)
    if "object" in symbols:
        object_position = next(
            position for position, item in enumerate(head) if item.value == "object"
        )
        if object_position + 1 < len(head):
            candidate = head[object_position + 1]
            if candidate.kind == "symbol" and candidate.value not in {
                "where",
                "by",
                "constructor",
            }:
                return ("object", candidate.value)
        return ("anonymous object", None)
    # Lambdas, initializers, control-flow blocks and local blocks are not
    # valid const declaration scopes.
    return ("block", None)


class Report:
    def __init__(self):
        self.items = []

    def add(self, item_id, status, detail, **extra):
        item = {"id": item_id, "status": status, "detail": detail}
        item.update(extra)
        self.items.append(item)

    @property
    def ok(self):
        return all(item["status"] == "ok" for item in self.items)

    def as_dict(self):
        return {"ok": self.ok, "checks": self.items}

    def errors(self):
        return [
            f"{item['id']}: {item['status']}: {item['detail']}"
            for item in self.items
            if item["status"] != "ok"
        ]


def read_text(report, root, relative):
    path = root / relative
    if not path.is_file():
        report.add(relative, "missing", "required contract source is absent")
        return None
    try:
        return path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError) as error:
        report.add(relative, "unreadable", str(error))
        return None


def strip_imports(tokens):
    """Exclude Kotlin import statements so dead imports cannot satisfy declarations."""
    filtered = []
    index = 0
    while index < len(tokens):
        if tokens[index].kind == "symbol" and tokens[index].value == "import":
            import_line = tokens[index].line
            index += 1
            while index < len(tokens) and tokens[index].line == import_line:
                index += 1
            continue
        filtered.append(tokens[index])
        index += 1
    return filtered


def _strip_yaml_comment(text):
    """Strip a YAML comment while preserving quotes, flow collections and expressions."""
    quote = None
    escaped = False
    brace_depth = 0
    index = 0
    while index < len(text):
        char = text[index]
        if quote:
            if escaped:
                escaped = False
            elif char == "\\" and quote == '"':
                escaped = True
            elif char == quote:
                quote = None
            index += 1
            continue
        if char in {"'", '"'}:
            quote = char
            index += 1
            continue
        if text.startswith("${{", index):
            brace_depth += 1
            index += 3
            continue
        if brace_depth and text.startswith("}}", index):
            brace_depth -= 1
            index += 2
            continue
        if char == "#" and brace_depth == 0 and (index == 0 or text[index - 1].isspace()):
            return text[:index].rstrip()
        index += 1
    return text.rstrip()


def _split_yaml_key(text):
    """Split a mapping entry at the first unquoted colon followed by whitespace or EOL."""
    quote = None
    escaped = False
    depth = 0
    for index, char in enumerate(text):
        if quote:
            if escaped:
                escaped = False
            elif char == "\\" and quote == '"':
                escaped = True
            elif char == quote:
                quote = None
            continue
        if char in {"'", '"'}:
            quote = char
            continue
        if char in "[{":
            depth += 1
            continue
        if char in "]}":
            depth = max(0, depth - 1)
            continue
        if char == ":" and depth == 0 and (
            index + 1 == len(text) or text[index + 1].isspace()
        ):
            return text[:index].strip(), text[index + 1:].strip()
    return None


def _unquote_yaml(value):
    if len(value) >= 2 and value[0] == value[-1] and value[0] in {"'", '"'}:
        return value[1:-1].replace("''", "'") if value[0] == "'" else decode_kotlin_string(value[1:-1])
    return value


def _split_yaml_flow(value):
    items = []
    current = []
    quote = None
    escaped = False
    brace_depth = 0
    for char in value:
        if quote:
            current.append(char)
            if escaped:
                escaped = False
            elif char == "\\" and quote == '"':
                escaped = True
            elif char == quote:
                quote = None
            continue
        if char in {"'", '"'}:
            quote = char
            current.append(char)
        elif char in "[{":
            brace_depth += 1
            current.append(char)
        elif char in "]}":
            brace_depth -= 1
            current.append(char)
        elif char == "," and brace_depth == 0:
            items.append("".join(current).strip())
            current = []
        else:
            current.append(char)
    if current or value.strip():
        items.append("".join(current).strip())
    return [item for item in items if item]


def _parse_yaml_scalar(value):
    value = value.strip()
    if value.startswith("[") and value.endswith("]"):
        return [_parse_yaml_scalar(item) for item in _split_yaml_flow(value[1:-1])]
    if value.startswith("{") and value.endswith("}"):
        result = {}
        for item in _split_yaml_flow(value[1:-1]):
            pair = _split_yaml_key(item)
            if pair is None:
                return _unquote_yaml(value)
            key, entry = pair
            result[_unquote_yaml(key)] = _parse_yaml_scalar(entry)
        return result
    unquoted = _unquote_yaml(value)
    if unquoted != value:
        return unquoted
    lowered = value.lower()
    if lowered in {"true", "false"}:
        return lowered == "true"
    if lowered in {"null", "~"}:
        return None
    if re.fullmatch(r"-?[0-9]+", value):
        return int(value)
    return value


def parse_yaml(text):
    """Parse the YAML subset used by GitHub workflows without third-party packages."""
    raw_lines = text.splitlines()

    def indent_of(line):
        if "\t" in line[:len(line) - len(line.lstrip())]:
            raise ValueError("tabs are not valid indentation in workflow YAML")
        return len(line) - len(line.lstrip(" "))

    def next_significant(index):
        while index < len(raw_lines):
            stripped = raw_lines[index].strip()
            if stripped and not stripped.startswith("#"):
                return index
            index += 1
        return index

    def read_block_scalar(index, parent_indent, indicator):
        collected = []
        while index < len(raw_lines):
            line = raw_lines[index]
            if line.strip() and indent_of(line) <= parent_indent:
                break
            collected.append(line)
            index += 1
        nonblank = [line for line in collected if line.strip()]
        if not nonblank:
            return "", index
        base_indent = min(indent_of(line) for line in nonblank)
        stripped_lines = [
            line[base_indent:] if line.strip() else "" for line in collected
        ]
        if indicator.startswith(">"):
            parts = []
            for line in stripped_lines:
                if line:
                    parts.append(line + " ")
                else:
                    parts.append("\n")
            value = "".join(parts).rstrip()
        else:
            value = "\n".join(stripped_lines)
        if not indicator.endswith("-"):
            value += "\n"
        return value, index

    def parse_block(index, indent):
        index = next_significant(index)
        if index >= len(raw_lines):
            return None, index
        current_indent = indent_of(raw_lines[index])
        if current_indent != indent:
            raise ValueError(
                f"unexpected indentation at line {index + 1}: expected {indent}, got {current_indent}"
            )
        stripped = raw_lines[index].strip()
        if stripped == "-" or stripped.startswith("- "):
            return parse_sequence(index, indent)
        return parse_mapping(index, indent)

    def parse_sequence(index, indent):
        result = []
        while True:
            index = next_significant(index)
            if index >= len(raw_lines):
                break
            current_indent = indent_of(raw_lines[index])
            if current_indent < indent:
                break
            if current_indent != indent:
                raise ValueError(f"unexpected indentation in sequence at line {index + 1}")
            content = _strip_yaml_comment(raw_lines[index][indent:]).strip()
            if not (content == "-" or content.startswith("- ")):
                break
            rest = content[1:].strip()
            if not rest:
                child_index = next_significant(index + 1)
                if child_index < len(raw_lines) and indent_of(raw_lines[child_index]) > indent:
                    item, index = parse_block(child_index, indent_of(raw_lines[child_index]))
                    result.append(item)
                else:
                    result.append(None)
                    index += 1
                continue
            pair = _split_yaml_key(rest)
            if pair is None:
                result.append(_parse_yaml_scalar(rest))
                index += 1
                continue
            key, value = pair
            item = {}
            if value in {"|", "|-", "|+", ">", ">-", ">+"}:
                item[key], index = read_block_scalar(index + 1, indent + 2, value)
            elif value:
                item[key] = _parse_yaml_scalar(value)
                index += 1
            else:
                child_index = next_significant(index + 1)
                if child_index < len(raw_lines) and indent_of(raw_lines[child_index]) > indent + 2:
                    item[key], index = parse_block(
                        child_index, indent_of(raw_lines[child_index])
                    )
                else:
                    item[key] = None
                    index += 1
            tail_index = next_significant(index)
            if tail_index < len(raw_lines) and indent_of(raw_lines[tail_index]) == indent + 2:
                tail, index = parse_mapping(tail_index, indent + 2)
                item.update(tail)
            result.append(item)
        return result, index

    def parse_mapping(index, indent):
        result = {}
        while True:
            index = next_significant(index)
            if index >= len(raw_lines):
                break
            current_indent = indent_of(raw_lines[index])
            if current_indent < indent:
                break
            if current_indent != indent:
                raise ValueError(f"unexpected indentation in mapping at line {index + 1}")
            content = _strip_yaml_comment(raw_lines[index][indent:]).strip()
            pair = _split_yaml_key(content)
            if pair is None:
                raise ValueError(f"expected mapping entry at line {index + 1}")
            key, value = pair
            key = _unquote_yaml(key)
            if value in {"|", "|-", "|+", ">", ">-", ">+"}:
                result[key], index = read_block_scalar(index + 1, indent, value)
                continue
            if value:
                result[key] = _parse_yaml_scalar(value)
                index += 1
                continue
            child_index = next_significant(index + 1)
            if child_index < len(raw_lines) and indent_of(raw_lines[child_index]) > indent:
                result[key], index = parse_block(
                    child_index, indent_of(raw_lines[child_index])
                )
            else:
                result[key] = None
                index += 1
        return result, index

    first = next_significant(0)
    if first >= len(raw_lines):
        raise ValueError("empty workflow YAML")
    document, end = parse_block(first, indent_of(raw_lines[first]))
    if next_significant(end) < len(raw_lines):
        raise ValueError(f"unparsed YAML content at line {next_significant(end) + 1}")
    if not isinstance(document, dict):
        raise ValueError("workflow YAML root must be a mapping")
    return document


def first_string_arg_call(tokens, function_names, expected_first_arg):
    """Find `fn("expected_first_arg", ...)` calls for any name in function_names."""
    for name in function_names:
        for open_index in calls_named(tokens, name, allow_member=True):
            arguments = call_arguments(tokens, open_index)
            if not arguments or len(arguments[0]) != 1:
                continue
            first = arguments[0][0]
            if first.kind == "string" and first.value == expected_first_arg:
                return True
    return False


def registered_acp_commands(tokens):
    """Parse literal command names from `registerAll()` register(name = ...) calls."""
    register_all = function_body(tokens, "registerAll")
    if not register_all:
        return None, None
    commands = []
    for start in calls_named(register_all, "register"):
        name = named_argument(register_all, start, "name")
        if name is None:
            return commands, f"register() call at line {register_all[start].line} has no literal name"
        commands.append(name)
    return commands, None


def closing_delimiter(tokens, open_index):
    """Return the index matching an opening bracket/parenthesis/brace, if any."""
    depth = 0
    for index in range(open_index, len(tokens)):
        if tokens[index].value in "([{":
            depth += 1
        elif tokens[index].value in ")]}":
            depth -= 1
            if depth == 0:
                return index
    return None


def registered_acp_lambdas(tokens):
    """Map each literal `register(name = ...)` command to its trailing lambda body."""
    register_all = function_body(tokens, "registerAll")
    if not register_all:
        return {}
    blocks = {}
    for start in calls_named(register_all, "register"):
        name = named_argument(register_all, start, "name")
        close = closing_delimiter(register_all, start)
        if name is None or close is None:
            continue
        scan = close + 1
        if scan < len(register_all) and register_all[scan].value == "{":
            blocks[name] = function_body_like(register_all, scan) or []
    return blocks


def check_version_catalog(report, root):
    text = read_text(report, root, VERSION_CATALOG)
    if text is None:
        return
    try:
        data = tomllib.loads(text)
    except tomllib.TOMLDecodeError as error:
        report.add("contract.gradle.catalog", "drift", f"invalid TOML: {error}")
        return
    versions = data.get("versions", {})
    libraries = data.get("libraries", {})
    version = versions.get("aetherClientSdk")
    library = libraries.get("aether-client-sdk")
    expected = {
        "group": AETHER_SDK_GROUP,
        "name": AETHER_SDK_ARTIFACT,
        "version.ref": "aetherClientSdk",
    }
    actual_library = (
        {key: library.get("version", {}).get("ref") if key == "version.ref" else library.get(key)
         for key in ("group", "name", "version.ref")}
        if isinstance(library, dict)
        else {}
    )
    if version == AETHER_SDK_VERSION and actual_library == expected:
        report.add(
            "contract.gradle.aetherSdk",
            "ok",
            f"{AETHER_SDK_GROUP}:{AETHER_SDK_ARTIFACT}:{version} via version.ref",
            version=version,
            agp=versions.get("agp"),
            kotlin=versions.get("kotlin"),
            spatialBom=versions.get("spatialBom"),
        )
        return
    report.add(
        "contract.gradle.aetherSdk",
        "drift",
        f"expected {AETHER_SDK_VERSION} and {expected}, got {version!r} and {actual_library!r}",
        expected=AETHER_SDK_VERSION,
        actual=version,
    )


def check_acp(report, root):
    text = read_text(report, root, ACP_REGISTRY)
    if text is None:
        return None, None
    tokens = kotlin_tokens(text)
    catalog = function_body(tokens, "catalogJson")
    if not catalog:
        report.add("contract.acp.catalog", "missing", "catalogJson() declaration is absent")
    elif literal_call(catalog, "put", "protocol", ACP_PROTOCOL):
        report.add(
            "contract.acp.protocol",
            "ok",
            f'catalogJson() declares protocol "{ACP_PROTOCOL}"',
            protocol=ACP_PROTOCOL,
        )
    else:
        report.add(
            "contract.acp.protocol",
            "drift",
            f'catalogJson() does not declare protocol "{ACP_PROTOCOL}"',
        )

    if not catalog:
        report.add("contract.acp.selfDescription", "missing", "catalogJson() declaration is absent")
    else:
        has_count = literal_call(catalog, "put", "count", ["commands", ".", "size"])
        has_tools = any(
            len(arguments) == 2
            and len(arguments[0]) == 1
            and arguments[0][0].kind == "string"
            and arguments[0][0].value == "tools"
            and [token.value for token in arguments[1][:5]]
            == ["commands", ".", "values", ".", "map"]
            for open_index in calls_named(catalog, "putArray")
            for arguments in [call_arguments(catalog, open_index)]
            if arguments
        )
        if has_count and has_tools:
            report.add(
                "contract.acp.selfDescription",
                "ok",
                "catalogJson() exposes protocol, command count and tools",
            )
        else:
            report.add(
                "contract.acp.selfDescription",
                "drift",
                "catalogJson() must expose protocol, commands.size as count, and tools",
            )

    commands, parse_error = registered_acp_commands(tokens)
    if commands is None:
        report.add("contract.acp.commands", "missing", "registerAll() declaration is absent")
        return None, tokens
    if parse_error is not None:
        report.add("contract.acp.commands", "unreadable", parse_error)
        return commands, tokens
    seen = set()
    duplicate = sorted({name for name in commands if name in seen or seen.add(name)})
    if duplicate:
        report.add(
            "contract.acp.commands",
            "drift",
            f"duplicate ACP command registrations: {', '.join(duplicate)}",
            commands=commands,
        )
    elif tuple(commands) != ACP_COMMANDS:
        missing = [name for name in ACP_COMMANDS if name not in commands]
        extra = [name for name in commands if name not in ACP_COMMANDS]
        report.add(
            "contract.acp.commands",
            "drift",
            f"expected {ACP_COMMAND_COUNT} registered commands; missing={missing}; extra={extra}",
            count=len(commands),
            missing=missing,
            extra=extra,
        )
    else:
        report.add(
            "contract.acp.commands",
            "ok",
            f"{len(commands)} registered commands match the frozen {ACP_PROTOCOL} matrix",
            count=len(commands),
            commands=commands,
        )
    return commands, tokens


def check_a2a(report, root):
    text = read_text(report, root, A2A_RUNTIME)
    if text is None:
        return
    tokens = kotlin_tokens(text)
    handler = function_body(tokens, "handleA2aJsonRpc") or []
    methods = set()
    found_when = False
    for branch_index in range(len(handler) - 1):
        if handler[branch_index].value != "when" or handler[branch_index + 1].value != "(":
            continue
        found_when = True
        depth = 0
        body = None
        for position in range(branch_index + 1, len(handler)):
            if handler[position].value == "(":
                depth += 1
            elif handler[position].value == ")":
                depth -= 1
            elif depth == 0 and handler[position].value == "{":
                body = function_body_like(handler, position)
                break
        if body is None:
            continue
        for index, token in enumerate(body):
            if token.kind != "string" or token.value not in A2A_METHODS:
                continue
            next_index = index + 1
            branch_values = [token.value]
            while not (next_index < len(body) and body[next_index].value == "->"):
                if not (
                    next_index < len(body)
                    and (
                        body[next_index].kind == "string"
                        or body[next_index].value == ","
                    )
                ):
                    branch_values = []
                    break
                if body[next_index].kind == "string":
                    branch_values.append(body[next_index].value)
                next_index += 1
            if (
                branch_values
                and next_index < len(body)
                and body[next_index].value == "->"
            ):
                methods.update(branch_values)
    missing_methods = [method for method in A2A_METHODS if method not in methods]
    if missing_methods:
        report.add(
            "contract.a2a.jsonRpcMethods",
            "missing" if not found_when or not methods else "drift",
            f"missing A2A JSON-RPC methods: {', '.join(missing_methods)}",
            missing=missing_methods,
        )
    else:
        report.add(
            "contract.a2a.jsonRpcMethods",
            "ok",
            "A2A JSON-RPC methods present: " + ", ".join(A2A_METHODS),
            methods=list(A2A_METHODS),
        )
    jsonrpc = literal_call(tokens, "put", "jsonrpc", "2.0")
    if jsonrpc:
        report.add("contract.a2a.jsonRpcVersion", "ok", 'A2A responses use jsonrpc "2.0"')
    else:
        report.add("contract.a2a.jsonRpcVersion", "missing", 'jsonrpc "2.0" is absent')
    direct_acp = function_body(tokens, "extractDirectAcpCall")
    acp_call = (
        first_string_arg_call(direct_acp, ("obj",), "acpCall")
        and first_string_arg_call(direct_acp, ("str",), "tool")
        and first_string_arg_call(direct_acp, ("obj",), "args")
    )
    if acp_call:
        report.add("contract.a2a.directAcp", "ok", "A2A data parts expose acpCall.tool/args")
    else:
        report.add("contract.a2a.directAcp", "missing", "A2A direct acpCall data part is absent")


def check_mcp(report, root):
    text = read_text(report, root, MCP_CLIENT)
    if text is None:
        return
    tokens = kotlin_tokens(text)
    missing_methods = [
        method for method in MCP_METHODS if not literal_call(tokens, "put", "method", method)
    ]
    if missing_methods:
        report.add(
            "contract.mcp.methods",
            "missing",
            f"missing MCP JSON-RPC methods: {', '.join(missing_methods)}",
            missing=missing_methods,
        )
    else:
        report.add("contract.mcp.methods", "ok", "initialize, tools/list and tools/call present")
    if literal_call(tokens, "put", "protocolVersion", MCP_PROTOCOL_VERSION):
        report.add(
            "contract.mcp.protocolVersion",
            "ok",
            f'MCP protocolVersion "{MCP_PROTOCOL_VERSION}" is declared',
            version=MCP_PROTOCOL_VERSION,
        )
    else:
        report.add(
            "contract.mcp.protocolVersion",
            "drift",
            f'MCP protocolVersion "{MCP_PROTOCOL_VERSION}" is absent or changed',
        )
    missing_headers = [
        header
        for header in MCP_HEADERS
        if not first_string_arg_call(tokens, ("setRequestProperty", "getHeaderField"), header)
    ]
    if missing_headers:
        report.add(
            "contract.mcp.sessionHeader",
            "missing",
            f"missing MCP header declaration: {', '.join(missing_headers)}",
        )
    else:
        report.add("contract.mcp.sessionHeader", "ok", "Mcp-Session-Id header is declared")
    jsonrpc = literal_call(tokens, "put", "jsonrpc", "2.0")
    if jsonrpc:
        report.add("contract.mcp.jsonRpcVersion", "ok", 'MCP requests use jsonrpc "2.0"')
    else:
        report.add("contract.mcp.jsonRpcVersion", "missing", 'jsonrpc "2.0" is absent')


def member_call_exists(tokens, member, function_name=None):
    """Find a real member call `x.member(` optionally matching a receiver symbol."""
    for index in range(len(tokens) - 2):
        receiver = tokens[index]
        if receiver.kind not in {"symbol", "punct"}:
            continue
        if receiver.kind == "punct" and receiver.value not in {")", "]"}:
            continue
        if (
            tokens[index + 1].kind != "punct"
            or tokens[index + 1].value != "."
            or tokens[index + 2].kind != "symbol"
            or tokens[index + 2].value != member
        ):
            continue
        open_index = index + 3
        if (
            open_index < len(tokens)
            and tokens[open_index].kind == "punct"
            and tokens[open_index].value == "("
        ):
            if (
                function_name is None
                or (receiver.kind == "symbol" and receiver.value == function_name)
            ):
                return True
    return False


def member_call_arguments(tokens, member):
    """Return argument token lists for every member call `x.member(...)`."""
    found = []
    for index in range(len(tokens) - 2):
        receiver = tokens[index]
        if receiver.kind not in {"symbol", "punct"}:
            continue
        if receiver.kind == "punct" and receiver.value not in {")", "]"}:
            continue
        if (
            tokens[index + 1].kind != "punct"
            or tokens[index + 1].value != "."
            or tokens[index + 2].kind != "symbol"
            or tokens[index + 2].value != member
        ):
            continue
        open_index = index + 3
        if (
            open_index < len(tokens)
            and tokens[open_index].kind == "punct"
            and tokens[open_index].value == "("
        ):
            found.append(call_arguments(tokens, open_index) or [])
    return found


def member_call_string_argument(tokens, member, expected):
    for arguments in member_call_arguments(tokens, member):
        if arguments and len(arguments[0]) == 1 and arguments[0][0].kind == "string" and arguments[0][0].value == expected:
            return True
    return False


def check_agent_hub(report, root, acp_commands=None, acp_tokens=None):
    text = read_text(report, root, AGENT_HUB)
    if text is None:
        return
    tokens = strip_imports(kotlin_tokens(text))
    symbols = {token.value for token in tokens if token.kind == "symbol"}
    missing_decls = [name for name in AGENT_HUB_DECLARATIONS if name not in symbols]
    if missing_decls:
        report.add(
            "contract.agentHub.sdkDeclarations",
            "missing",
            f"missing Aether SDK declarations: {', '.join(missing_decls)}",
            missing=missing_decls,
        )
    else:
        report.add(
            "contract.agentHub.sdkDeclarations",
            "ok",
            "Aether Agent Hub and tunnel SDK declarations are present",
        )

    bridge_missing = []
    discover_body = function_tokens(tokens, "discoverRemoteAgentsBlocking")
    if not discover_body:
        bridge_missing.append("discoverRemoteAgentsBlocking()")
    else:
        if not member_call_exists(discover_body, "client", "AetherStreamBridge"):
            bridge_missing.append("discoverRemoteAgentsBlocking:AetherStreamBridge.client(")
        if not any(
            token.kind == "symbol" and token.value == "AetherConnectTarget"
            and index + 1 < len(discover_body)
            and discover_body[index + 1].value == "("
            for index, token in enumerate(discover_body)
        ):
            bridge_missing.append("discoverRemoteAgentsBlocking:AetherConnectTarget(")
        if not member_call_exists(discover_body, "discoverRemoteAgents"):
            bridge_missing.append("discoverRemoteAgentsBlocking:discoverRemoteAgents(")
    send_body = function_tokens(tokens, "sendRemoteA2aTaskBlocking")
    if not send_body:
        bridge_missing.append("sendRemoteA2aTaskBlocking()")
    else:
        if not member_call_exists(send_body, "client", "AetherStreamBridge"):
            bridge_missing.append("sendRemoteA2aTaskBlocking:AetherStreamBridge.client(")
        if not any(
            token.kind == "symbol" and token.value == "AetherConnectTarget"
            and index + 1 < len(send_body)
            and send_body[index + 1].value == "("
            for index, token in enumerate(send_body)
        ):
            bridge_missing.append("sendRemoteA2aTaskBlocking:AetherConnectTarget(")
        if not any(
            token.kind == "symbol" and token.value == "AetherAgentHubClient"
            and index + 1 < len(send_body)
            and send_body[index + 1].value == "("
            for index, token in enumerate(send_body)
        ):
            bridge_missing.append("sendRemoteA2aTaskBlocking:AetherAgentHubClient(")
        if not member_call_exists(send_body, "callRemoteAgentRpc"):
            bridge_missing.append("sendRemoteA2aTaskBlocking:callRemoteAgentRpc(")
        if not literal_call(send_body, "put", "method", "message/send"):
            bridge_missing.append("sendRemoteA2aTaskBlocking:put(method, message/send)")
    query_body = function_tokens(tokens, "queryOrCancelRemoteTaskBlocking")
    if not query_body:
        bridge_missing.append("queryOrCancelRemoteTaskBlocking()")
    else:
        if not member_call_exists(query_body, "client", "AetherStreamBridge"):
            bridge_missing.append("queryOrCancelRemoteTaskBlocking:AetherStreamBridge.client(")
        if not any(
            token.kind == "symbol" and token.value == "AetherConnectTarget"
            and index + 1 < len(query_body)
            and query_body[index + 1].value == "("
            for index, token in enumerate(query_body)
        ):
            bridge_missing.append("queryOrCancelRemoteTaskBlocking:AetherConnectTarget(")
        if not any(
            token.kind == "symbol" and token.value == "AetherAgentHubClient"
            and index + 1 < len(query_body)
            and query_body[index + 1].value == "("
            for index, token in enumerate(query_body)
        ):
            bridge_missing.append("queryOrCancelRemoteTaskBlocking:AetherAgentHubClient(")
        if not member_call_exists(query_body, "callRemoteAgentRpc"):
            bridge_missing.append("queryOrCancelRemoteTaskBlocking:callRemoteAgentRpc(")
        if not put_method_branch(query_body, "tasks/get", "tasks/cancel"):
            bridge_missing.append("queryOrCancelRemoteTaskBlocking:put(method, tasks/get/tasks/cancel)")

    for public_name, blocking_name in (
        ("discoverRemoteAgents", "discoverRemoteAgentsBlocking"),
        ("sendRemoteA2aTask", "sendRemoteA2aTaskBlocking"),
        ("queryOrCancelRemoteA2aTask", "queryOrCancelRemoteTaskBlocking"),
    ):
        public_body = function_tokens(tokens, public_name)
        if not public_body or not any(
            token.kind == "symbol" and token.value == blocking_name
            and index + 1 < len(public_body)
            and public_body[index + 1].value == "("
            for index, token in enumerate(public_body)
        ):
            bridge_missing.append(f"{public_name}->{blocking_name}()")

    acp_missing = []
    if acp_tokens:
        acp_blocks = registered_acp_lambdas(acp_tokens)
        for command, function_name in (
            ("a2a.discover_agents", "discoverRemoteAgents"),
            ("a2a.send_task", "sendRemoteA2aTask"),
            ("a2a.get_or_cancel_task", "queryOrCancelRemoteA2aTask"),
        ):
            block = acp_blocks.get(command)
            if not block or not member_call_exists(block, function_name, "host"):
                acp_missing.append(
                    f"SpatialAcpRegistry:{command}:host.{function_name}("
                )
        if not acp_missing:
            for command in AGENT_HUB_COMMANDS:
                if command not in set(acp_commands or ()):
                    acp_missing.append(command)
    else:
        for command in AGENT_HUB_COMMANDS:
            if command not in set(acp_commands or ()):
                acp_missing.append(command)

    # Merge both coordinator and ACP bridge evidence into one matrix item.
    if bridge_missing:
        report.add(
            "contract.agentHub.acpBridge",
            "missing",
            "missing coordinator A2A bridge calls: " + ", ".join(bridge_missing),
            missing=bridge_missing,
        )
    elif acp_missing:
        report.add(
            "contract.agentHub.acpBridge",
            "missing",
            "missing ACP A2A bridge wiring: " + ", ".join(acp_missing),
            missing=acp_missing,
        )
    else:
        report.add(
            "contract.agentHub.acpBridge",
            "ok",
            "ACP A2A commands, coordinator bridge calls and public overrides are wired",
        )


def function_body_like(tokens, opening):
    depth = 0
    body = []
    for token in tokens[opening:]:
        body.append(token)
        if token.value == "{":
            depth += 1
        elif token.value == "}":
            depth -= 1
            if depth == 0:
                return body
    return None


def check_android_build(report, root):
    """Check the Android build entrypoints and workflow required by the baseline."""
    required = (
        "apps/agent-workbench/gradlew",
        "apps/agent-workbench/gradlew.bat",
        "apps/agent-workbench/gradle/wrapper/gradle-wrapper.properties",
        "apps/agent-workbench/gradle/wrapper/gradle-wrapper.jar",
        "apps/agent-workbench/app/build.gradle.kts",
    )
    missing = [name for name in required if not (root / name).is_file()]
    if missing:
        report.add(
            "contract.android.buildEntrypoints",
            "missing",
            "missing Android build files: " + ", ".join(missing),
            missing=missing,
        )
    workflow = root / ANDROID_WORKFLOW
    if not workflow.is_file():
        report.add(
            "contract.android.workflow",
            "missing",
            ".github/workflows/android.yml is absent",
        )
        return
    try:
        document = parse_yaml(workflow.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, ValueError) as error:
        report.add(
            "contract.android.workflow",
            "unreadable",
            f"cannot parse .github/workflows/android.yml: {error}",
        )
        return

    problems = []
    triggers = document.get("on")
    if not isinstance(triggers, dict):
        problems.append("on must be a mapping")
        triggers = {}
    push = triggers.get("push")
    pull_request = triggers.get("pull_request")
    if not isinstance(push, dict) or push.get("branches") != ["main"]:
        problems.append("push must target branches: [main]")
    if not isinstance(pull_request, dict) or pull_request.get("branches") != ["main"]:
        problems.append("pull_request must target branches: [main]")
    if "workflow_dispatch" not in triggers:
        problems.append("workflow_dispatch trigger is required")

    jobs = document.get("jobs")
    if not isinstance(jobs, dict):
        report.add(
            "contract.android.workflow",
            "drift",
            "workflow jobs must be a mapping",
        )
        return
    expected_jobs = {
        "contract-matrix": "Contract matrix",
        "android": "Android unit tests, lint and debug APK",
    }
    for job_id, job_name in expected_jobs.items():
        job = jobs.get(job_id)
        if not isinstance(job, dict):
            problems.append(f"missing job {job_id}")
        elif job.get("name") != job_name:
            problems.append(f"job {job_id} must be named {job_name!r}")

    sha_pin = re.compile(r"^[^@\s]+@[0-9a-f]{40}$")
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            problems.append(f"job {job_id} must be a mapping")
            continue
        uses = job.get("uses")
        if uses is not None and (not isinstance(uses, str) or not sha_pin.fullmatch(uses)):
            problems.append(f"job {job_id} action must be pinned to a 40-character SHA: {uses!r}")
        if "continue-on-error" in job and job.get("continue-on-error") is not False:
            problems.append(f"job {job_id} continue-on-error must be false or absent")
        job_steps = job.get("steps")
        if job_steps is None:
            continue
        if not isinstance(job_steps, list):
            problems.append(f"job {job_id} steps must be a sequence")
            continue
        for step in job_steps:
            if not isinstance(step, dict):
                problems.append(f"job {job_id} workflow step must be a mapping")
                continue
            step_uses = step.get("uses")
            if step_uses is not None:
                if not isinstance(step_uses, str) or not sha_pin.fullmatch(step_uses):
                    problems.append(
                        f"job {job_id} action must be pinned to a 40-character SHA: {step_uses!r}"
                    )
            if "continue-on-error" in step and step.get("continue-on-error") is not False:
                problems.append(f"job {job_id} continue-on-error must be false or absent")

    steps = []
    for job_id in expected_jobs:
        job = jobs.get(job_id)
        if isinstance(job, dict) and isinstance(job.get("steps"), list):
            steps.extend(job["steps"])

    for step in steps:
        if not isinstance(step, dict):
            continue
        run = step.get("run")
        if not isinstance(run, str):
            continue
        for label, pattern in (
            ("|| :", re.compile(r"\|\|\s*:(?:\s|$|;)")),
            ("|| true", re.compile(r"\|\|\s*true\b")),
            ("; true", re.compile(r";\s*true\b")),
            ("; :", re.compile(r";\s*:(?:\s|$|;)")),
            ("|| exit 0", re.compile(r"\|\|\s*exit\s+0\b")),
            ("; exit 0", re.compile(r";\s*exit\s+0\b")),
        ):
            if pattern.search(run):
                problems.append(f"failure swallowing is forbidden: {label}")
        if re.search(r"^\s*set\s+\+e(?:\s|$)", run, re.MULTILINE):
            problems.extend(exit_capture_problems(run))

    gradle_steps = []
    gradle_executed = False
    for step in steps:
        if not isinstance(step, dict):
            continue
        run = step.get("run")
        if isinstance(run, str) and re.search(r"(?:^|\s)(?:bash\s+)?\./gradlew(?:\s|$)", run):
            gradle_steps.append(step)
            for line in run.splitlines():
                stripped = line.strip()
                if stripped.startswith("#") or "gradlew" not in stripped:
                    continue
                if stripped.startswith(("echo ", "printf ")):
                    continue
                if re.match(r"^bash\s+\./gradlew(?:\s|$)", stripped):
                    gradle_executed = True
                    if step.get("working-directory") != "apps/agent-workbench":
                        problems.append("Gradle step must set working-directory: apps/agent-workbench")
                else:
                    problems.append(f"Gradle must be invoked directly as bash ./gradlew: {stripped}")
    if not gradle_steps:
        problems.append("missing Gradle execution step")
    elif not gradle_executed:
        problems.append("Gradle must be executed as bash ./gradlew, not echoed or embedded in another command")
    gradle_text = "\n".join(step.get("run", "") for step in gradle_steps)
    for task in (
        ":spatial-core:test",
        ":spatial-agent-core:test",
        ":spatial-acp:test",
        ":app:testDebugUnitTest",
        ":app:lintDebug",
        ":app:assembleDebug",
        "--no-daemon",
        "--console=plain",
    ):
        if task not in gradle_text:
            problems.append(f"missing Gradle task/flag: {task}")

    all_runs = [
        step.get("run")
        for step in steps
        if isinstance(step, dict) and isinstance(step.get("run"), str)
    ]
    combined_runs = "\n".join(all_runs)
    # Every expected artifact must be asserted by a shell test and after Gradle.
    gradle_position = next(
        (index for index, run in enumerate(all_runs) if "bash ./gradlew" in run),
        None,
    )
    assertion_positions = {}
    for index, run in enumerate(all_runs):
        for line in run.splitlines():
            stripped = line.strip()
            if re.match(r"^(?:test\s+-s|\[\[\s+-s)\s+", stripped):
                for artifact in (
                    "app-debug.apk",
                    "testDebugUnitTest/index.html",
                    "lint-results-debug.html",
                    "lint-results-debug.txt",
                    "lint-results-debug.xml",
                    "packages/spatial-core/build/reports/tests/test/index.html",
                    "packages/spatial-agent-core/build/reports/tests/test/index.html",
                    "packages/spatial-acp/build/reports/tests/test/index.html",
                ):
                    if artifact in stripped:
                        assertion_positions[artifact] = index
    for artifact in (
        "app-debug.apk",
        "testDebugUnitTest/index.html",
        "lint-results-debug.html",
        "lint-results-debug.txt",
        "lint-results-debug.xml",
        "packages/spatial-core/build/reports/tests/test/index.html",
        "packages/spatial-agent-core/build/reports/tests/test/index.html",
        "packages/spatial-acp/build/reports/tests/test/index.html",
    ):
        position = assertion_positions.get(artifact)
        if position is None:
            problems.append(f"missing test -s assertion for {artifact}")
        elif gradle_position is None or position <= gradle_position:
            problems.append(f"artifact assertion must run after Gradle: {artifact}")
    preflight_index = next(
        (
            index
            for index, run in enumerate(all_runs)
            if ".m2/repository/com/aetherdesk/aether-client-sdk/0.6.1" in run
            and "exit 1" in run
        ),
        None,
    )
    gradle_index = next(
        (index for index, run in enumerate(all_runs) if "bash ./gradlew" in run),
        None,
    )
    if preflight_index is None:
        problems.append("missing H1 mavenLocal dependency preflight")
    elif gradle_index is None or preflight_index >= gradle_index:
        problems.append("H1 dependency preflight must run before Gradle")

    if not any(
        isinstance(step, dict)
        and str(step.get("uses", "")).startswith("actions/setup-java@")
        and step.get("with", {}).get("distribution") == "temurin"
        and str(step.get("with", {}).get("java-version")) == "21"
        for step in steps
    ):
        problems.append("Android CI must use Temurin JDK 21")

    upload_steps = [
        step
        for step in steps
        if isinstance(step, dict)
        and str(step.get("uses", "")).startswith("actions/upload-artifact@")
    ]
    if not upload_steps:
        problems.append("missing artifact upload step")
    for step in upload_steps:
        with_options = step.get("with", {})
        if not isinstance(with_options, dict) or with_options.get("if-no-files-found") != "error":
            problems.append("every artifact upload must use if-no-files-found: error")
    if not any(
        "artifacts/contract-matrix.json" in str(step.get("with", {}).get("path", ""))
        for step in upload_steps
    ):
        problems.append("contract matrix upload must include artifacts/contract-matrix.json")
    if not any(
        "app-debug.apk" in str(step.get("with", {}).get("path", ""))
        for step in upload_steps
    ):
        problems.append("APK upload must include app-debug.apk")
    if "test -s artifacts/contract-matrix.json" not in combined_runs:
        problems.append("contract matrix report must be asserted non-empty before upload")

    for marker in ("HEAD_SHA", "MERGE_SHA", "BASE_SHA", "head_sha", "merge_sha", "base_sha"):
        if marker not in combined_runs:
            problems.append(f"summary must record {marker}")
    for marker in ("GITHUB_STEP_SUMMARY", "sha256sum", "exit_code="):
        if marker not in combined_runs:
            problems.append(f"Android CI is missing required evidence: {marker}")

    for step in upload_steps:
        with_options = step.get("with", {})
        if isinstance(with_options, dict):
            name = str(with_options.get("name", ""))
            for marker in ("env.HEAD_SHA", "env.MERGE_SHA", "env.BASE_SHA"):
                if marker not in name:
                    problems.append(f"artifact name must include {marker}: {name!r}")

    if problems:
        report.add(
            "contract.android.workflow",
            "drift",
            "; ".join(problems),
            problems=problems,
        )
    else:
        report.add(
            "contract.android.workflow",
            "ok",
            "Android CI parses as YAML, pins actions, runs JDK 21 Gradle checks and enforces artifacts",
        )


def check_frozen_constants(report, root):
    for item_id, relative, symbol, expected, label, allow_top_level, allowed_objects in FROZEN_CONSTANTS:
        path = root / relative
        if not path.is_file():
            report.add(
                item_id,
                "missing",
                f"{label} source is absent: {relative}",
                expected=expected,
            )
            continue
        try:
            tokens = kotlin_tokens(path.read_text(encoding="utf-8"))
        except (OSError, UnicodeDecodeError) as error:
            report.add(item_id, "unreadable", f"{relative}: {error}")
            continue
        actual = const_string(
            tokens,
            symbol,
            allowed_objects=allowed_objects,
            allow_top_level=allow_top_level,
        )
        if actual is None:
            report.add(
                item_id,
                "missing",
                f"{label} constant {symbol} is absent from {relative} (expected {expected})",
                expected=expected,
            )
        elif actual != expected:
            report.add(
                item_id,
                "drift",
                f"{label} drifted: {symbol}={actual!r} in {relative} (expected {expected!r})",
                expected=expected,
                actual=actual,
            )
        else:
            report.add(
                item_id,
                "ok",
                f"{label} is declared as {symbol} in {relative}",
                value=expected,
                location=relative,
            )


def build_report(root):
    report = Report()
    check_version_catalog(report, root)
    acp_commands, acp_tokens = check_acp(report, root)
    check_a2a(report, root)
    check_mcp(report, root)
    check_agent_hub(report, root, acp_commands, acp_tokens)
    check_android_build(report, root)
    check_frozen_constants(report, root)
    return report


def check(root):
    """Read-only check interface matching tools/check_docs.py."""
    return build_report(root).errors()


def print_summary(report):
    for item in report.items:
        print(f"[{item['status']}] {item['id']}: {item['detail']}")
    print(
        f"{'OK' if report.ok else 'FAIL'}: {sum(item['status'] == 'ok' for item in report.items)}"
        f"/{len(report.items)} contract matrix checks passed"
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", action="store_true", help="emit machine-readable JSON")
    parser.add_argument(
        "--root",
        type=Path,
        default=Path(__file__).resolve().parents[1],
        help="repository root (default: checkout containing tools/)",
    )
    args = parser.parse_args()
    report = build_report(args.root)
    if args.json:
        print(json.dumps(report.as_dict(), ensure_ascii=False, indent=2))
    else:
        print_summary(report)
    return 0 if report.ok else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, TypeError, tomllib.TOMLDecodeError) as error:
        sys.exit(str(error))
