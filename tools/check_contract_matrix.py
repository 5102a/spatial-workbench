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
AETHER_SDK_VERSION = "0.8.4"
# Explicitly bumped from spatial-acp/1.0 to spatial-acp/1.1 with caller-scoped
# visible filtering per PR #38 (882ac39, source commit a91048e) and
# hitl_design.md:439-441,462. spatial-acp/1.0 remains only as a wire-downgrade
# parameter and never lowers server-side security gates.
ACP_PROTOCOL = "spatial-acp/1.1"
ACP_HITL_CAPABILITY = "urn:spatial-workbench:hitl:v1"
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
        if token.value in {"(", "[", "{"}:
            depth += 1
        elif token.value in {")", "]", "}"}:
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


def _function_overload_tokens(tokens, name):
    """Return ``(parameter_tokens, body)`` pairs for every `fun <name>` overload.

    Both block bodies and expression bodies are included. An expression body keeps
    its trailing lambda (for example `= jsonObject { ... }`) so callers can inspect
    the calls inside it, while a default argument's `{}` never leaks into another
    overload's range.
    """
    overloads = []
    index = 0
    while index < len(tokens) - 1:
        if (
            tokens[index].kind != "symbol"
            or tokens[index].value != "fun"
            or tokens[index + 1].kind != "symbol"
            or tokens[index + 1].value != name
        ):
            index += 1
            continue
        scan = index + 2
        parameters = []
        if scan < len(tokens) and tokens[scan].value == "(":
            close = closing_delimiter(tokens, scan)
            if close is None:
                break
            parameters = tokens[scan + 1 : close]
            scan = close + 1
        opener = None
        while scan < len(tokens):
            value = tokens[scan].value
            if value == "{":
                opener = scan
                break
            if value == "=":
                end = _expression_end(tokens, scan + 1)
                overloads.append((parameters, tokens[scan + 1 : end + 1]))
                index = max(end + 1, scan + 1)
                break
            if value in _DECLARATION_BOUNDARIES:
                index = scan
                break
            scan += 1
        else:
            break
        if opener is None:
            continue
        body = function_body_like(tokens, opener)
        if body is not None:
            overloads.append((parameters, body))
            index = opener + len(body)
        else:
            index = opener + 1
    return overloads


def function_overloads(tokens, name):
    """Return ``(parameter_values, body)`` pairs for every `fun <name>` overload."""
    return [
        ([token.value for token in parameters], body)
        for parameters, body in _function_overload_tokens(tokens, name)
    ]


def function_bodies(tokens, name):
    """Return the body token slices of every `fun <name>` overload in ``tokens``."""
    return [body for _, body in function_overloads(tokens, name)]


def _has_ctx_parameter(parameters, type_name=None):
    """Return True when a top-level parameter declares `ctx` with the given type."""
    values = list(parameters)
    depth = 0
    for index, value in enumerate(values):
        if value in {"(", "[", "{", "<"}:
            depth += 1
            continue
        if value in {")", "]", "}"}:
            depth = max(0, depth - 1)
            continue
        if value == ">" and (index == 0 or values[index - 1] != "-"):
            depth = max(0, depth - 1)
            continue
        if (
            depth != 0
            or value != "ctx"
            or index + 1 >= len(values)
            or values[index + 1] != ":"
        ):
            continue
        if index > 0 and values[index - 1] != ",":
            continue
        if type_name is None:
            return True
        position = index + 2
        type_depth = 0
        while position < len(values):
            token = values[position]
            if token in {"(", "[", "{", "<"}:
                type_depth += 1
            elif token in {")", "]", "}"}:
                type_depth = max(0, type_depth - 1)
            elif token == ">" and values[position - 1] != "-":
                type_depth = max(0, type_depth - 1)
            elif type_depth == 0 and token in {",", "="}:
                break
            elif type_depth == 0 and token == type_name:
                return True
            position += 1
    return False


def function_body(tokens, name):
    """Return a block body when present, otherwise the first expression body.

    A block overload declaring `ctx: ExecutionContext` wins over any other
    overload so an earlier decoy overload cannot shadow the real handler.
    """
    overloads = function_overloads(tokens, name)
    for parameters, body in overloads:
        if (
            body
            and body[0].value == "{"
            and _has_ctx_parameter(parameters, "ExecutionContext")
        ):
            return body
    for _, body in overloads:
        if body and body[0].value == "{":
            return body
    return overloads[0][1] if overloads else []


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
            if token.value in {"(", "[", "{"}:
                depth += 1
            elif token.value in {")", "]", "}"}:
                if depth == 0:
                    break
                depth -= 1
            if depth == 0 and body and token.line > body_line and token.value not in {".", "?.", ":"}:
                break
            body.append(token)
        return body
    return []


_MODIFIER_SYMBOLS = {
    "abstract",
    "actual",
    "annotation",
    "companion",
    "const",
    "crossinline",
    "data",
    "enum",
    "expect",
    "external",
    "final",
    "infix",
    "inline",
    "inner",
    "internal",
    "lateinit",
    "noinline",
    "open",
    "operator",
    "override",
    "private",
    "protected",
    "public",
    "sealed",
    "suspend",
    "tailrec",
    "value",
    "vararg",
}


def _preceding_modifiers(tokens, index):
    """Return the modifier keywords written immediately before the token at ``index``."""
    modifiers = set()
    scan = index - 1
    while scan >= 0:
        token = tokens[scan]
        if token.kind != "symbol" or token.value not in _MODIFIER_SYMBOLS:
            break
        modifiers.add(token.value)
        scan -= 1
    return modifiers


def _expression_end(tokens, start):
    """Return the last token index of an expression body that starts at ``start``."""
    if start >= len(tokens):
        return start
    depth = 0
    end = start
    body_line = tokens[start].line
    continuation = {".", "?", ":", "+", "-", "*", "/", "%", "&&", "||", "=", "->"}
    for index in range(start, len(tokens)):
        token = tokens[index]
        if token.value in {"(", "[", "{"}:
            depth += 1
        elif token.value in {")", "]", "}"}:
            if depth == 0:
                return end
            depth -= 1
        elif depth == 0 and index > start and token.line > body_line:
            previous = tokens[index - 1].value
            if (
                token.value not in continuation
                and previous not in continuation
                and previous != ","
            ):
                return index - 1
            body_line = token.line
        end = index
    return end


_DECLARATION_BOUNDARIES = {
    "@",
    "abstract",
    "annotation",
    "class",
    "companion",
    "const",
    "constructor",
    "data",
    "enum",
    "fun",
    "import",
    "init",
    "interface",
    "internal",
    "object",
    "open",
    "override",
    "package",
    "private",
    "protected",
    "public",
    "sealed",
    "suspend",
    "val",
    "var",
    "}",
    ";",
}


def _function_ranges(tokens):
    """Return the declaration span of every `fun` declaration with a body in ``tokens``.

    A declaration without a body (for example an interface or abstract method)
    ends at the next declaration boundary or enclosing brace, so it never yields
    a range that swallows the declarations that follow it.
    """
    functions = []
    for index in range(len(tokens) - 1):
        if tokens[index].kind != "symbol" or tokens[index].value != "fun":
            continue
        name_index = index + 1
        while (
            name_index + 2 < len(tokens)
            and tokens[name_index].kind == "symbol"
            and tokens[name_index + 1].value == "."
            and tokens[name_index + 2].kind == "symbol"
        ):
            name_index += 2
        if tokens[name_index].kind != "symbol":
            continue
        name = tokens[name_index].value
        scan = name_index + 1
        if scan < len(tokens) and tokens[scan].value == "(":
            close = _matching_delimiter(tokens, scan)
            scan = close + 1 if close is not None else len(tokens)
        while scan < len(tokens) and tokens[scan].value not in {"{", "="}:
            if tokens[scan].value in _DECLARATION_BOUNDARIES:
                scan = len(tokens)
                break
            scan += 1
        if scan >= len(tokens):
            continue
        if tokens[scan].value == "{":
            end = _matching_delimiter(tokens, scan, "{", "}")
            if end is None:
                continue
        else:
            end = _expression_end(tokens, scan + 1)
        functions.append(
            {
                "name": name,
                "name_index": name_index,
                "start": index,
                "end": end,
                "private": "private" in _preceding_modifiers(tokens, index),
            }
        )
    return functions


def _property_end(tokens, start):
    """Return the last token index of a property declaration starting at ``start``."""
    depth = 0
    end = start
    for index in range(start, len(tokens)):
        token = tokens[index]
        value = token.value
        if value in {"(", "[", "{"}:
            depth += 1
        elif value in {")", "]", "}"}:
            if depth == 0:
                return end
            depth -= 1
        elif depth == 0 and index > start:
            if value in {";", "@"}:
                return end
            if token.line > tokens[end].line and value in _DECLARATION_BOUNDARIES:
                return end
        end = index
    return end


def _property_ranges(tokens):
    """Return the declaration span of every `private val`/`private var` property."""
    properties = []
    for index in range(len(tokens) - 1):
        token = tokens[index]
        if token.kind != "symbol" or token.value not in {"val", "var"}:
            continue
        if "private" not in _preceding_modifiers(tokens, index):
            continue
        name_index = index + 1
        if tokens[name_index].kind != "symbol":
            continue
        properties.append(
            {
                "name": tokens[name_index].value,
                "name_index": name_index,
                "start": index,
                "end": _property_end(tokens, index),
                "private": True,
            }
        )
    return properties


def _dead_declaration_spans(tokens):
    """Return declaration spans of private functions/properties nothing can reach.

    A declaration is a root when it is not `private` (other files may use it) or
    when its name appears outside every tracked declaration.  Reachability then
    spreads through the symbols each declaration mentions, so a `private` helper
    or property that is only referenced by other unreachable `private`
    declarations stays dead.
    """
    declarations = _function_ranges(tokens) + _property_ranges(tokens)
    if not declarations:
        return []
    declaration_indices = {declaration["name_index"] for declaration in declarations}
    outside = set()
    inside = [[] for _ in declarations]
    for index, token in enumerate(tokens):
        if token.kind != "symbol" or index in declaration_indices:
            continue
        enclosing = [
            position
            for position, declaration in enumerate(declarations)
            if declaration["start"] <= index <= declaration["end"]
        ]
        if not enclosing:
            outside.add(token.value)
            continue
        for position in enclosing:
            inside[position].append(token.value)
    roots = {
        position
        for position, declaration in enumerate(declarations)
        if not declaration["private"] or declaration["name"] in outside
    }
    by_name = {}
    for position, declaration in enumerate(declarations):
        by_name.setdefault(declaration["name"], []).append(position)
    reachable = set(roots)
    queue = list(roots)
    while queue:
        position = queue.pop()
        for name in inside[position]:
            for target in by_name.get(name, ()):
                if target not in reachable:
                    reachable.add(target)
                    queue.append(target)
    return [
        (declaration["start"], declaration["end"])
        for position, declaration in enumerate(declarations)
        if position not in reachable
    ]


def _is_const_referenced(tokens, name):
    """Return True when ``name`` is referenced from reachable production code."""
    active = strip_dead_branches(strip_imports(tokens))
    dead = _dead_declaration_spans(active)
    for index, token in enumerate(active):
        if token.kind != "symbol" or token.value != name:
            continue
        if (
            index >= 2
            and active[index - 2].kind == "symbol"
            and active[index - 2].value == "const"
            and active[index - 1].kind == "symbol"
            and active[index - 1].value == "val"
        ):
            continue
        if any(start <= index <= end for start, end in dead):
            continue
        return True
    return False


def const_string(tokens, name, allowed_objects=(), allow_top_level=True):
    """Find `const val NAME [: String] = "..."` in a production scope.

    Top-level declarations are accepted only when ``allow_top_level`` is true.
    Object declarations are accepted only for the explicitly allowed named
    production objects; companion objects are accepted inside explicitly allowed
    named classes. Every declaration must be referenced from reachable production
    code regardless of its visibility: a constant that nothing references, or one
    referenced only from an unreachable ``private`` function, is rejected.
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
                kind, owner = scopes[0]
                valid_scope = kind == "object" and owner in allowed_objects
            elif len(scopes) == 2:
                outer_kind, outer_owner = scopes[0]
                inner_kind, _ = scopes[1]
                valid_scope = (
                    outer_kind == "class"
                    and outer_owner in allowed_objects
                    and inner_kind == "companion object"
                )
            if not valid_scope:
                continue
            if not _is_const_referenced(tokens, name):
                continue
            scan = index + 3
            if scan < len(tokens) and tokens[scan].value == ":":
                scan += 1
                type_parts = []
                while scan < len(tokens) and tokens[scan].value != "=":
                    if tokens[scan].kind == "symbol" or tokens[scan].value == ".":
                        type_parts.append(tokens[scan].value)
                        scan += 1
                    else:
                        break
                type_name = "".join(type_parts)
                if type_name not in {"String", "kotlin.String"}:
                    return ""
            if (
                scan + 1 < len(tokens)
                and tokens[scan].kind == "punct"
                and tokens[scan].value == "="
                and tokens[scan + 1].kind == "string"
            ):
                return tokens[scan + 1].value
            return ""
    return None


def strip_shell_comment(line):
    """Strip an unquoted shell comment from a single line."""
    quote = None
    escaped = False
    for index, char in enumerate(line):
        if quote == "'":
            if char == "'":
                quote = None
            continue
        if quote == '"':
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == '"':
                quote = None
            continue
        if escaped:
            escaped = False
            continue
        if char == "\\":
            escaped = True
            continue
        if char in {"'", '"'}:
            quote = char
            continue
        if char == "#" and (index == 0 or line[index - 1] in " \t;&|()"):
            return line[:index].rstrip()
    return line.rstrip()


def _unquoted_shell_text(line):
    """Return a comment-stripped line with quoted string contents blanked out."""
    stripped = strip_shell_comment(line)
    chars = []
    quote = None
    escaped = False
    for char in stripped:
        if quote == "'":
            if char == "'":
                quote = None
                chars.append(char)
            else:
                chars.append(" ")
            continue
        if quote == '"':
            if escaped:
                escaped = False
                chars.append(" ")
            elif char == "\\":
                escaped = True
                chars.append(" ")
            elif char == '"':
                quote = None
                chars.append(char)
            else:
                chars.append(" ")
            continue
        if escaped:
            escaped = False
            chars.append(" ")
            continue
        if char == "\\":
            escaped = True
            chars.append(" ")
            continue
        if char in {"'", '"'}:
            quote = char
            chars.append(char)
            continue
        chars.append(char)
    return "".join(chars)


SET_PLUS_E_PATTERN = re.compile(
    r"(?:^|[;&|()]\s*)set\s+(?:-[A-Za-z]*\s+)*(?:\+[A-Za-z]*e[A-Za-z]*|\+o\s+errexit)\b"
)
SHELL_CHAINING_PATTERN = re.compile(r"\|\||&&|;")
DIRECT_CONTRACT_COMMAND = re.compile(
    r"^python3?\s+(?:-[A-Za-z]+\s+)*tools/check_contract_(?:matrix|gate)\.py(?:\s|$)"
)
DIRECT_CONTRACT_GATE_COMMAND = re.compile(
    r"^python3?\s+(?:-[A-Za-z]+\s+)*tools/check_contract_gate\.py(?:\s|$)"
)
DIRECT_H1_PREFLIGHT_COMMAND = re.compile(
    r"^python3?\s+(?:-[A-Za-z]+\s+)*tools/check_h1_preflight\.py(?:\s|$)"
)
DIRECT_GRADLE_COMMAND = re.compile(r"^bash\s+\./gradlew(?:\s|$)")
WORKFLOW_BYPASS_PATTERNS = (
    ("2>/dev/null", re.compile(r"(?:^|[\s;|&(])2>\s*/dev/null\b")),
    ("python -c", re.compile(r"\bpython3?\s+(?:-[A-Za-z]+\s+)*-c\b")),
    ("LD_PRELOAD", re.compile(r"\bLD_PRELOAD\b")),
    ("faketime", re.compile(r"\bfaketime\b")),
)
CONTRACT_GATE_ALLOWLIST = ".github/scripts/contract-external-blockers.json"
FAILURE_SWALLOW_PATTERNS = (
    ("|| :", re.compile(r"\|\|\s*:(?:\s|$|;|\)|})")),
    (
        "|| true",
        re.compile(r"\|\|\s*(?:(?:command|builtin)\s+)?(?:/[A-Za-z0-9_./-]*/)?true\b"),
    ),
    (
        "; true",
        re.compile(r";\s*(?:(?:command|builtin)\s+)?(?:/[A-Za-z0-9_./-]*/)?true\b"),
    ),
    ("; :", re.compile(r";\s*:(?:\s|$|;|\)|})")),
    ("|| exit 0", re.compile(r"\|\|\s*\(?\s*exit\s+0\b")),
    ("; exit 0", re.compile(r";\s*\(?\s*exit\s+0\b")),
    ("|| echo/printf", re.compile(r"\|\|\s*(?:echo|printf)\b")),
    ("|| return 0", re.compile(r"\|\|\s*return\s+0\b")),
    ("|| { true/:/exit 0 }", re.compile(r"\|\|\s*\{\s*(?:true|:|exit\s+0)\b")),
)
SHELL_ASSERTION_PATTERN = re.compile(r"^(?:test\s+-s|\[\[\s+-s)\s+")
CRITICAL_CHAINING_PATTERN = re.compile(r"\|\||&&|;|\|")
DEAD_SHELL_BRANCH_PATTERN = re.compile(
    r"(?:^|[;&|({]\s*)(?:if|elif|while|until)\s+(?:!\s*)?"
    r"(?:false\b|\[\[\s*false\s*\]\]|\[\s*false\s*\]|\$\{\{\s*false\s*\}\})"
)
UNCONDITIONAL_EXIT_PATTERN = re.compile(r"^exit\s+0\s*$")
MAVEN_LOCAL_SDK_PATH = ".m2/repository/com/aetherdesk/aether-client-sdk/0.8.4"
PINNED_SDK_POM = f"{AETHER_SDK_ARTIFACT}-{AETHER_SDK_VERSION}.pom"
PINNED_SDK_ARCHIVES = (
    f"{AETHER_SDK_ARTIFACT}-{AETHER_SDK_VERSION}.aar",
    f"{AETHER_SDK_ARTIFACT}-{AETHER_SDK_VERSION}.jar",
)
REQUIRED_ARTIFACTS = (
    "app-debug.apk",
    "testDebugUnitTest/index.html",
    "lint-results-debug.html",
    "lint-results-debug.txt",
    "lint-results-debug.xml",
    "packages/spatial-core/build/reports/tests/test/index.html",
    "packages/spatial-agent-core/build/reports/tests/test/index.html",
    "packages/spatial-acp/build/reports/tests/test/index.html",
)


def _shell_lines(run):
    """Return (comment-stripped, unquoted) line pairs for a shell script."""
    lines = []
    for raw in run.splitlines():
        stripped = strip_shell_comment(raw).strip()
        if stripped:
            lines.append((stripped, _unquoted_shell_text(stripped)))
    return lines


def _is_disabled_condition(value):
    """Return True when a workflow `if:` expression can never be satisfied."""
    if not isinstance(value, str):
        return True
    normalized = value.strip()
    if normalized.startswith("${{") and normalized.endswith("}}"):
        normalized = normalized[3:-2].strip()
    normalized = re.sub(r"\s+", "", normalized)
    return normalized in {"false", "!true"}


def _step_condition_problem(step, label):
    """Return a problem when an evidence step may be skipped by its `if:`."""
    value = step.get("if")
    if value is None or str(value).strip() == "always()":
        return None
    return f"{label} step must not be conditional: if: {value!r}"


def _defaults_shell_problem(defaults, label):
    """Return a problem when `defaults.run.shell` does not keep bash errexit."""
    if defaults is None:
        return None
    if not isinstance(defaults, dict):
        return f"{label} defaults must be a mapping"
    run_defaults = defaults.get("run")
    if run_defaults is None:
        return None
    if not isinstance(run_defaults, dict):
        return f"{label} defaults.run must be a mapping"
    if "shell" not in run_defaults:
        return None
    shell = run_defaults.get("shell")
    if not isinstance(shell, str) or shell != "bash":
        return f"{label} defaults.run.shell must keep errexit: {shell!r}"
    return None


def _is_dependency_test(condition, sdk_variables):
    """Return True when a shell condition tests the pinned mavenLocal dependency."""
    references = MAVEN_LOCAL_SDK_PATH in condition or any(
        re.search(rf"\$\{{?{re.escape(name)}\b", condition) for name in sdk_variables
    )
    if not references:
        return False
    return bool(
        re.search(r"(?:^|\s)-(?:d|e|f|s)\b", condition)
        or re.search(r"\bcompgen\b", condition)
        or re.search(r"\btest\b", condition)
    )


def _preflight_guards_dependency(run):
    """Return True when `exit 1` fails inside a real dependency existence test.

    Structure is read from the unquoted text so a quoted decoy cannot pose as a
    branch, while the condition itself is read with quotes intact so the pinned
    coordinate and the variable holding it stay visible.
    """
    lines = _shell_lines(run)
    sdk_variables = set()
    for stripped, _ in lines:
        assignment = re.match(r"^([A-Za-z_][A-Za-z0-9_]*)=(.*)$", stripped)
        if assignment and MAVEN_LOCAL_SDK_PATH in assignment.group(2):
            sdk_variables.add(assignment.group(1))
    branch_pattern = r"^(if|elif|while|until)\s+(.+?)(?:;\s*)?then\s*$"
    frames = []
    guarded = False
    for stripped, unquoted in lines:
        structure = re.match(branch_pattern, unquoted)
        if structure:
            content = re.match(branch_pattern, stripped)
            condition = (content or structure).group(2)
            frame = {
                "dependency": _is_dependency_test(condition, sdk_variables),
                "negated": bool(re.search(r"(?:^|[\s\[\(])!\s", condition)),
                "branch": "then",
            }
            if structure.group(1) == "elif" and frames:
                frames[-1] = frame
            else:
                frames.append(frame)
            continue
        text = unquoted.strip()
        if text == "else" and frames:
            frames[-1]["branch"] = "else"
            continue
        if re.match(r"^fi\b", text):
            if frames:
                frames.pop()
            continue
        if re.match(r"^exit\s+1\b", text):
            for frame in frames:
                failure_branch = "then" if frame["negated"] else "else"
                if frame["dependency"] and frame["branch"] == failure_branch:
                    guarded = True
    return guarded


def _pinned_artifact_kinds(condition):
    """Return pinned artifact kinds checked by an exact `-f` condition."""
    if re.search(r"(?:^|\s)-(?:d|e|s)\b", condition):
        return set()
    if not re.search(r"(?:^|\s)-f\b", condition):
        return set()
    kinds = set()
    if PINNED_SDK_POM in condition:
        kinds.add("pom")
    if any(archive in condition for archive in PINNED_SDK_ARCHIVES):
        kinds.add("archive")
    return kinds


def _preflight_checks_pinned_artifacts(run):
    """Return True when exact pinned files are tested with `-f` and guarded by `exit 1`.

    Each exact artifact test must sit in a real branch whose failure path runs
    `exit 1`, so an `echo`-only or directory (`-d`) test cannot satisfy H1.
    """
    lines = _shell_lines(run)
    branch_pattern = r"^(if|elif|while|until)\s+(.+?)(?:;\s*)?then\s*$"
    frames = []
    guarded = set()
    for stripped, unquoted in lines:
        structure = re.match(branch_pattern, unquoted)
        if structure:
            content = re.match(branch_pattern, stripped)
            condition = (content or structure).group(2)
            frame = {
                "kinds": _pinned_artifact_kinds(condition),
                "negated": bool(re.search(r"(?:^|[\s\[\(])!\s", condition)),
                "branch": "then",
            }
            if structure.group(1) == "elif" and frames:
                frames[-1] = frame
            else:
                frames.append(frame)
            continue
        text = unquoted.strip()
        if text == "else" and frames:
            frames[-1]["branch"] = "else"
            continue
        if re.match(r"^fi\b", text):
            if frames:
                frames.pop()
            continue
        if re.match(r"^exit\s+1\b", text):
            for frame in frames:
                failure_branch = "then" if frame["negated"] else "else"
                if frame["branch"] == failure_branch:
                    guarded.update(frame["kinds"])
    return {"pom", "archive"} <= guarded


def exit_capture_problems(run):
    """Validate the explicit `set +e` -> `$?` capture -> `set -e` -> `exit` pattern."""
    problems = []
    lines = [
        stripped
        for raw in run.splitlines()
        if (stripped := strip_shell_comment(raw).strip())
    ]
    for index, line in enumerate(lines):
        unquoted = _unquoted_shell_text(line)
        if not SET_PLUS_E_PATTERN.search(unquoted):
            continue
        if not re.fullmatch(r"set\s+\+e", line):
            problems.append(f"disallowed errexit disable: {line}")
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
        if not re.fullmatch(r"set\s+-e", lines[index + 3]):
            problems.append("set +e must restore set -e immediately after capturing $?")
            continue
        command_unquoted = _unquoted_shell_text(command)
        if SHELL_CHAINING_PATTERN.search(command_unquoted):
            problems.append(
                f"command under set +e must not chain or swallow errors: {command}"
            )
            continue
        if (
            not DIRECT_CONTRACT_COMMAND.match(command)
            and not DIRECT_H1_PREFLIGHT_COMMAND.match(command)
            and not DIRECT_GRADLE_COMMAND.match(command)
        ):
            problems.append(
                "set +e must wrap the contract checker, H1 preflight gate, "
                "or the direct bash ./gradlew command"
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
        if value in {")", "]"}:
            depth += 1
        elif value in {"(", "["}:
            if depth == 0:
                break
            depth -= 1
        elif depth == 0 and value in {"{", "}", ";", "="}:
            break
        scan -= 1
    head = tokens[scan + 1:opening]
    symbols = [item.value for item in head if item.kind == "symbol"]
    if "class" in symbols:
        class_position = next(
            position for position, item in enumerate(head) if item.value == "class"
        )
        class_name = None
        if class_position + 1 < len(head) and head[class_position + 1].kind == "symbol":
            class_name = head[class_position + 1].value
        return ("class", class_name)
    if "interface" in symbols:
        return ("interface", None)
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


def _matching_delimiter(tokens, opening, open_value="(", close_value=")"):
    """Return the index of the delimiter closing the one at ``opening``."""
    depth = 0
    for index in range(opening, len(tokens)):
        value = tokens[index].value
        if value == open_value:
            depth += 1
        elif value == close_value:
            depth -= 1
            if depth == 0:
                return index
    return None


_PAIR_OPERATORS = {"&&", "||", "==", "!=", "<=", ">="}
_COMPARISON_OPERATORS = {"==", "!=", "<", ">", "<=", ">="}
_LITERAL_KINDS = {"number", "string", "char"}
_UNKNOWN = object()


def _number_literal(tokens, index):
    """Return (text, next_index) for a numeric literal starting at ``index``."""
    position = index
    sign = ""
    if (
        position < len(tokens)
        and tokens[position].kind == "other"
        and tokens[position].value in {"-", "+"}
        and position + 1 < len(tokens)
        and tokens[position + 1].kind == "other"
        and tokens[position + 1].value.isdigit()
    ):
        sign = tokens[position].value
        position += 1
    digits = ""
    seen_dot = False
    while position < len(tokens):
        token = tokens[position]
        if token.kind == "other" and token.value.isdigit():
            digits += token.value
            position += 1
            continue
        if (
            token.kind in {"other", "punct"}
            and token.value == "."
            and not seen_dot
            and position + 1 < len(tokens)
            and tokens[position + 1].kind == "other"
            and tokens[position + 1].value.isdigit()
        ):
            seen_dot = True
            digits += "."
            position += 1
            continue
        break
    if not digits.strip("."):
        return None, index
    return sign + digits, position


def _condition_atoms(tokens):
    """Flatten condition tokens, merging two-character operators and numeric literals."""
    atoms = []
    index = 0
    while index < len(tokens):
        token = tokens[index]
        following = tokens[index + 1] if index + 1 < len(tokens) else None
        if (
            token.kind in {"punct", "other"}
            and following is not None
            and following.kind in {"punct", "other"}
            and token.value + following.value in _PAIR_OPERATORS
        ):
            atoms.append(("op", token.value + following.value))
            index += 2
            continue
        number, next_index = _number_literal(tokens, index)
        if number is not None:
            atoms.append(("number", number))
            index = next_index
            continue
        if token.kind in {"string", "char", "symbol"}:
            atoms.append((token.kind, token.value))
        else:
            atoms.append(("op", token.value))
        index += 1
    return atoms


def _literal_value(kind, value):
    if kind == "number":
        try:
            return float(value) if "." in value else int(value)
        except ValueError:
            return _UNKNOWN
    if kind in {"string", "char"}:
        return value
    return _UNKNOWN


def _compare_literals(left, right, operator):
    """Compare two folded literals; return None when the comparison is unknown."""
    if left is _UNKNOWN or right is _UNKNOWN:
        return None
    if isinstance(left, bool) != isinstance(right, bool):
        return None
    if isinstance(left, str) != isinstance(right, str):
        return None
    if isinstance(left, bool) and operator not in {"==", "!="}:
        return None
    if operator == "==":
        return left == right
    if operator == "!=":
        return left != right
    if not isinstance(left, str):
        if operator == "<":
            return left < right
        if operator == ">":
            return left > right
        if operator == "<=":
            return left <= right
        if operator == ">=":
            return left >= right
    return None


def _literal_atom(atoms, index):
    """Return (folded value, next_index) for a literal atom, or (_UNKNOWN, index)."""
    if index >= len(atoms):
        return _UNKNOWN, index
    kind, value = atoms[index]
    if kind == "symbol" and value in {"true", "false"}:
        return value == "true", index + 1
    if kind in _LITERAL_KINDS:
        return _literal_value(kind, value), index + 1
    return _UNKNOWN, index


def _equals_literals(left, right):
    """Fold `left.equals(right)` for known literals; return None when unknown."""
    if left is None or right is None:
        return None
    if left is _UNKNOWN or right is _UNKNOWN:
        return None
    if isinstance(left, bool) != isinstance(right, bool):
        return None
    if isinstance(left, str) != isinstance(right, str):
        return None
    if isinstance(left, (bool, str, int, float)):
        return left == right
    return None


def _parse_primary(atoms, index):
    if index >= len(atoms):
        return None, index
    kind, value = atoms[index]
    if kind == "op" and value == "(":
        inner, index = _parse_or(atoms, index + 1)
        if index >= len(atoms) or atoms[index] != ("op", ")"):
            return None, index
        result = inner
        index += 1
    else:
        result, index = _literal_atom(atoms, index)
        if result is _UNKNOWN:
            return None, index + 1
    # Postfix `.equals(...)` and `.not()` chains fold literal boolean logic.
    while index + 2 < len(atoms) and atoms[index] == ("op", "."):
        if (
            atoms[index + 1] == ("symbol", "equals")
            and atoms[index + 2] == ("op", "(")
        ):
            argument, after = _parse_or(atoms, index + 3)
            if after >= len(atoms) or atoms[after] != ("op", ")"):
                return None, after
            result = _equals_literals(result, argument)
            index = after + 1
            continue
        if (
            atoms[index + 1] == ("symbol", "not")
            and atoms[index + 2] == ("op", "(")
            and index + 3 < len(atoms)
            and atoms[index + 3] == ("op", ")")
        ):
            result = not result if (result is True or result is False) else None
            index += 4
            continue
        break
    return result, index


def _parse_unary(atoms, index):
    if index < len(atoms) and atoms[index] == ("op", "!"):
        value, index = _parse_unary(atoms, index + 1)
        if value is True or value is False:
            return not value, index
        return None, index
    return _parse_primary(atoms, index)


def _parse_infix(atoms, index):
    """Fold Kotlin infix `and`/`or`/`xor`, which bind tighter than `==` and `&&`."""
    value, index = _parse_unary(atoms, index)
    while index < len(atoms) and atoms[index] in {
        ("symbol", "and"),
        ("symbol", "or"),
        ("symbol", "xor"),
    }:
        operator = atoms[index][1]
        right, index = _parse_unary(atoms, index + 1)
        if operator == "xor":
            if (value is True or value is False) and (
                right is True or right is False
            ):
                value = value != right
            else:
                value = None
        elif operator == "or":
            if value is True or right is True:
                value = True
            elif value is False and right is False:
                value = False
            else:
                value = None
        elif value is False or right is False:
            value = False
        elif value is True and right is True:
            value = True
        else:
            value = None
    return value, index


def _parse_comparison(atoms, index):
    value, index = _parse_infix(atoms, index)
    while (
        index + 1 < len(atoms)
        and atoms[index][0] == "op"
        and atoms[index][1] in _COMPARISON_OPERATORS
    ):
        operator = atoms[index][1]
        right, after = _parse_infix(atoms, index + 1)
        index = after
        if value is None or right is None:
            value = None
        else:
            value = _compare_literals(value, right, operator)
    return value, index


def _parse_and(atoms, index):
    value, index = _parse_comparison(atoms, index)
    while index < len(atoms) and atoms[index] == ("op", "&&"):
        right, index = _parse_comparison(atoms, index + 1)
        if value is False or right is False:
            value = False
        elif value is True and right is True:
            value = True
        else:
            value = None
    return value, index


def _parse_or(atoms, index):
    value, index = _parse_and(atoms, index)
    while index < len(atoms) and atoms[index] == ("op", "||"):
        right, index = _parse_and(atoms, index + 1)
        if value is True or right is True:
            value = True
        elif value is False and right is False:
            value = False
        else:
            value = None
    return value, index


def _fold_condition(tokens):
    """Constant-fold a condition; return True, False or None when it is unknown."""
    atoms = _condition_atoms(tokens)
    if not atoms:
        return None
    value, index = _parse_or(atoms, 0)
    if index != len(atoms) or not (value is True or value is False):
        return None
    return value


def _constant_false_condition(tokens, open_index):
    """Return True when the parenthesised condition at ``open_index`` is always false."""
    close = _matching_delimiter(tokens, open_index)
    if close is None:
        return False
    return _fold_condition(tokens[open_index + 1:close]) is False


def _skip_unbraced_statement(tokens, start):
    """Return the index just past a single unbraced statement starting at ``start``."""
    if start >= len(tokens):
        return start
    index = start
    depth = 0
    start_line = tokens[start].line
    while index < len(tokens):
        token = tokens[index]
        value = token.value
        closing = False
        if value in {"(", "[", "{"}:
            depth += 1
        elif value in {")", "]", "}"}:
            if depth == 0:
                return index
            depth -= 1
            closing = True
        elif depth == 0 and value == ";":
            return index + 1
        if (
            depth == 0
            and index > start
            and token.line > start_line
            and not closing
        ):
            previous = tokens[index - 1].value
            if previous not in {
                ".",
                "?.",
                ":",
                "+",
                "-",
                "*",
                "/",
                "%",
                "&&",
                "||",
                "=",
                "->",
                ",",
            }:
                return index
        index += 1
    return index


def strip_dead_branches(tokens):
    """Drop `if (false) { ... }` / `while (false) { ... }` branches from a token list.

    Constant-false branches never execute, so evidence placed inside them must
    not satisfy a contract.  An unbraced dead branch drops its whole statement.
    """
    result = []
    index = 0
    while index < len(tokens):
        token = tokens[index]
        if (
            token.kind == "symbol"
            and token.value in {"if", "while"}
            and index + 1 < len(tokens)
            and tokens[index + 1].value == "("
        ):
            close = _matching_delimiter(tokens, index + 1)
            if close is not None and _constant_false_condition(tokens, index + 1):
                body = close + 1
                if body < len(tokens) and tokens[body].value == "{":
                    end = _matching_delimiter(tokens, body, "{", "}")
                    if end is None:
                        return result
                    index = end + 1
                    continue
                index = _skip_unbraced_statement(tokens, body)
                continue
        result.append(token)
        index += 1
    return result


_THROW_CONTINUATION = {
    ".",
    "?.",
    ":",
    "+",
    "-",
    "*",
    "/",
    "%",
    "&&",
    "||",
    "=",
    "->",
    ",",
    "(",
    "[",
    "{",
    "?",
    "==",
    "!=",
    "<",
    ">",
    "<=",
    ">=",
    "!",
    "else",
}


def _is_statement_start(tokens, index):
    if index == 0:
        return True
    previous = tokens[index - 1]
    if previous.value in {"{", "}", ";"}:
        return True
    if tokens[index].line <= previous.line or previous.value in _THROW_CONTINUATION:
        return False
    if previous.value == ")":
        depth = 0
        for scan in range(index - 1, -1, -1):
            value = tokens[scan].value
            if value == ")":
                depth += 1
            elif value == "(":
                depth -= 1
                if depth == 0:
                    if (
                        scan > 0
                        and tokens[scan - 1].kind == "symbol"
                        and tokens[scan - 1].value in {"if", "while", "for"}
                    ):
                        return False
                    break
    return True


def strip_unreachable_after_throw(tokens):
    """Drop statements after a statement-level `throw` up to its block's end."""
    result = []
    index = 0
    while index < len(tokens):
        token = tokens[index]
        if (
            token.kind == "symbol"
            and token.value == "throw"
            and _is_statement_start(tokens, index)
        ):
            depth = 0
            scan = index + 1
            while scan < len(tokens):
                value = tokens[scan].value
                if value in {"(", "[", "{"}:
                    depth += 1
                elif value in {")", "]", "}"}:
                    if depth == 0:
                        break
                    depth -= 1
                scan += 1
            index = scan
            continue
        result.append(token)
        index += 1
    return result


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
            unquoted_key = _unquote_yaml(key)
            if unquoted_key in result:
                raise ValueError(f"duplicate YAML key {unquoted_key!r}")
            result[unquoted_key] = _parse_yaml_scalar(entry)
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
        if indicator.endswith("+"):
            trimmed = stripped_lines
        else:
            trimmed = list(stripped_lines)
            while trimmed and trimmed[-1] == "":
                trimmed.pop()
        if indicator.startswith(">"):
            parts = []
            for line in trimmed:
                if line:
                    parts.append(line + " ")
                else:
                    parts.append("\n")
            value = "".join(parts).rstrip()
        else:
            value = "\n".join(trimmed)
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
            key = _unquote_yaml(key)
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
                for tail_key, tail_value in tail.items():
                    if tail_key in item:
                        raise ValueError(
                            f"duplicate YAML key {tail_key!r} at line {tail_index + 1}"
                        )
                    item[tail_key] = tail_value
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
            if key in result:
                raise ValueError(f"duplicate YAML key {key!r} at line {index + 1}")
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
        if tokens[index].value in {"(", "[", "{"}:
            depth += 1
        elif tokens[index].value in {")", "]", "}"}:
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


def _split_parameter_tokens(parameter_tokens):
    """Split top-level Kotlin parameter token slices while respecting generics."""
    params = []
    current = []
    depth = 0
    for index, token in enumerate(parameter_tokens):
        value = token.value
        if value in {"(", "[", "{", "<"}:
            depth += 1
        elif value in {")", "]", "}"}:
            depth = max(0, depth - 1)
        elif value == ">" and (index == 0 or parameter_tokens[index - 1].value != "-"):
            depth = max(0, depth - 1)
        elif depth == 0 and value == ",":
            if current:
                params.append(current)
                current = []
            continue
        current.append(token)
    if current:
        params.append(current)
    return params


def _catalog_protocol_default(parameter_tokens):
    """Return the exact string default of `protocolVersion: String = "..."`, or None."""
    matches = []
    for param in _split_parameter_tokens(parameter_tokens):
        if (
            len(param) < 2
            or param[0].kind != "symbol"
            or param[0].value != "protocolVersion"
            or param[1].value != ":"
        ):
            continue
        equals_index = next(
            (i for i, token in enumerate(param[2:], 2) if token.value == "="),
            None,
        )
        if equals_index is None:
            return None
        type_spec = tuple((t.kind, t.value) for t in param[2:equals_index])
        if type_spec not in {
            (("symbol", "String"),),
            (("symbol", "kotlin"), ("punct", "."), ("symbol", "String")),
        }:
            return None
        default_tokens = param[equals_index + 1 :]
        if len(default_tokens) != 1 or default_tokens[0].kind != "string":
            return None
        matches.append(default_tokens[0].value)
    return matches[0] if len(matches) == 1 else None


def _top_level_calls(tokens, name):
    """Return opening-paren indices for top-level calls named `name`."""
    results = []
    depth = 0
    for index in range(len(tokens) - 1):
        token = tokens[index]
        value = token.value
        if value in {"(", "[", "{"}:
            depth += 1
            continue
        if value in {")", "]", "}"}:
            depth = max(0, depth - 1)
            continue
        if (
            depth == 0
            and token.kind == "symbol"
            and token.value == name
            and tokens[index + 1].value == "("
        ):
            previous = tokens[index - 1].value if index else ""
            if previous not in {".", ":", "fun", "@"}:
                results.append(index + 1)
    return results


def _returned_json_object_body(block_tokens):
    """Return ``(pre_return, json_body)`` for the unique top-level `return jsonObject { ... }`."""
    if not block_tokens or block_tokens[0].value != "{" or block_tokens[-1].value != "}":
        return None
    inner = strip_unreachable_after_throw(strip_dead_branches(block_tokens[1:-1]))
    matches = []
    depth = 0
    for index in range(len(inner) - 2):
        value = inner[index].value
        if value in {"(", "[", "{"}:
            depth += 1
            continue
        if value in {")", "]", "}"}:
            depth = max(0, depth - 1)
            continue
        if (
            depth == 0
            and inner[index].kind == "symbol"
            and inner[index].value == "return"
            and inner[index + 1].kind == "symbol"
            and inner[index + 1].value == "jsonObject"
            and inner[index + 2].value == "{"
        ):
            close = _matching_delimiter(inner, index + 2, "{", "}")
            if close is None:
                return None
            if close + 1 < len(inner):
                nxt = inner[close + 1]
                if nxt.line == inner[close].line and nxt.value not in {";", "}"}:
                    return None
                if nxt.value in {".", "?."}:
                    return None
            matches.append((inner[:index], inner[index + 3 : close]))
    return matches[0] if len(matches) == 1 else None


def _is_expected_visible_filter(tokens):
    """Match `commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }` exactly."""
    prefix = [
        ("symbol", "commands"),
        ("punct", "."),
        ("symbol", "values"),
        ("punct", "."),
        ("symbol", "filter"),
        ("punct", "{"),
    ]
    if len(tokens) < len(prefix) + 1:
        return False
    if [(t.kind, t.value) for t in tokens[: len(prefix)]] != prefix:
        return False
    if tokens[-1].value != "}":
        return False
    close = _matching_delimiter(tokens, len(prefix) - 1, "{", "}")
    if close != len(tokens) - 1:
        return False
    body = [(t.kind, t.value) for t in tokens[len(prefix) : -1]]
    implicit = [
        ("symbol", "policyEngine"),
        ("punct", "."),
        ("symbol", "isVisibleTo"),
        ("punct", "("),
        ("symbol", "ctx"),
        ("punct", ","),
        ("symbol", "it"),
        ("punct", "."),
        ("symbol", "spec"),
        ("punct", "."),
        ("symbol", "name"),
        ("punct", ")"),
    ]
    if body == implicit:
        return True
    if len(body) >= 3 and body[0][0] == "symbol" and body[1] == ("punct", "->"):
        param = body[0][1]
        explicit = [
            ("symbol", "policyEngine"),
            ("punct", "."),
            ("symbol", "isVisibleTo"),
            ("punct", "("),
            ("symbol", "ctx"),
            ("punct", ","),
            ("symbol", param),
            ("punct", "."),
            ("symbol", "spec"),
            ("punct", "."),
            ("symbol", "name"),
            ("punct", ")"),
        ]
        return body[2:] == explicit
    return False


def _has_valid_visible_decl(pre_return, json_body):
    """Verify a unique, immutable, unshadowed `val visible = commands.values.filter { isVisibleTo(...) }`."""
    combined = list(pre_return) + list(json_body)
    # Reject any duplicate val/var visible declaration or reassignment anywhere in the body.
    decls = []
    for index, token in enumerate(combined):
        if token.kind != "symbol" or token.value != "visible":
            continue
        prev = combined[index - 1] if index > 0 else None
        nxt = combined[index + 1] if index + 1 < len(combined) else None
        if prev is not None and prev.kind == "symbol" and prev.value in {"val", "var"}:
            decls.append((index, prev.value))
        elif nxt is not None and nxt.value == "=":
            return False
    if len(decls) != 1 or decls[0][1] != "val":
        return False

    # Must be declared at top level of pre_return (not nested or inside jsonObject).
    depth = 0
    found = False
    for index in range(len(pre_return) - 2):
        value = pre_return[index].value
        if value in {"(", "[", "{"}:
            depth += 1
            continue
        if value in {")", "]", "}"}:
            depth = max(0, depth - 1)
            continue
        if (
            depth == 0
            and pre_return[index].kind == "symbol"
            and pre_return[index].value == "val"
            and pre_return[index + 1].kind == "symbol"
            and pre_return[index + 1].value == "visible"
            and pre_return[index + 2].value == "="
        ):
            rhs_start = index + 3
            if rhs_start + 5 >= len(pre_return):
                return False
            brace_index = rhs_start + 5
            if pre_return[brace_index].value != "{":
                return False
            close = _matching_delimiter(pre_return, brace_index, "{", "}")
            if close is None:
                return False
            if close + 1 < len(pre_return):
                nxt = pre_return[close + 1]
                if nxt.value in {".", "?.", "+", "-", "plus", "minus"}:
                    return False
                if nxt.line == pre_return[close].line and nxt.value != ";":
                    return False
            if not _is_expected_visible_filter(pre_return[rhs_start : close + 1]):
                return False
            found = True
    return found


def _has_shadowing_or_assignment(tokens, name):
    """Return True when `name` is redeclared with val/var or assigned in `tokens`."""
    for index, token in enumerate(tokens):
        if token.kind != "symbol" or token.value != name:
            continue
        prev = tokens[index - 1] if index > 0 else None
        nxt = tokens[index + 1] if index + 1 < len(tokens) else None
        if prev is not None and prev.kind == "symbol" and prev.value in {"val", "var"}:
            return True
        if nxt is not None and nxt.value == "=":
            return True
    return False


def _matching_key_calls(tokens, function_name, key):
    """Return argument token lists for every call `function_name(key, ...)` in `tokens`."""
    matches = []
    for open_index in calls_named(tokens, function_name):
        arguments = call_arguments(tokens, open_index)
        if (
            arguments
            and len(arguments) == 2
            and len(arguments[0]) == 1
            and arguments[0][0].kind == "string"
            and arguments[0][0].value == key
        ):
            matches.append(arguments[1])
    return matches


def _has_capability_declaration(json_body, capability):
    """Require a unique top-level `putStringArray("capabilities", listOf(... capability ...))`."""
    if len(_matching_key_calls(json_body, "putStringArray", "capabilities")) != 1:
        return False
    cap_calls = []
    for open_index in _top_level_calls(json_body, "putStringArray"):
        arguments = call_arguments(json_body, open_index)
        if (
            arguments
            and len(arguments) == 2
            and len(arguments[0]) == 1
            and arguments[0][0].kind == "string"
            and arguments[0][0].value == "capabilities"
        ):
            cap_calls.append(arguments[1])
    if len(cap_calls) != 1:
        return False
    value_tokens = cap_calls[0]
    if (
        len(value_tokens) < 3
        or value_tokens[0].kind != "symbol"
        or value_tokens[0].value != "listOf"
        or value_tokens[1].value != "("
        or _matching_delimiter(value_tokens, 1, "(", ")") != len(value_tokens) - 1
    ):
        return False
    list_args = call_arguments(value_tokens, 1)
    if not list_args:
        return False
    return any(
        len(arg) == 1 and arg[0].kind == "string" and arg[0].value == capability
        for arg in list_args
    )


def _check_catalog_protocol_overload(parameter_tokens, body):
    default_proto = _catalog_protocol_default(parameter_tokens)
    if default_proto != ACP_PROTOCOL:
        return f'catalogJson(ctx) default protocolVersion must be "{ACP_PROTOCOL}", got {default_proto!r}'
    returned = _returned_json_object_body(body)
    if returned is None:
        return "catalogJson(ctx) must return a single jsonObject { ... } block"
    pre_return, json_body = returned
    if _has_shadowing_or_assignment(list(pre_return) + list(json_body), "protocolVersion"):
        return "catalogJson(ctx) must not shadow or reassign protocolVersion"
    if len(_matching_key_calls(json_body, "put", "protocol")) != 1:
        return 'catalogJson(ctx) must emit a single put("protocol", protocolVersion)'
    protocol_puts = []
    for open_index in _top_level_calls(json_body, "put"):
        arguments = call_arguments(json_body, open_index)
        if (
            arguments
            and len(arguments) == 2
            and len(arguments[0]) == 1
            and arguments[0][0].kind == "string"
            and arguments[0][0].value == "protocol"
        ):
            protocol_puts.append(arguments[1])
    if (
        len(protocol_puts) != 1
        or len(protocol_puts[0]) != 1
        or protocol_puts[0][0].kind != "symbol"
        or protocol_puts[0][0].value != "protocolVersion"
    ):
        return 'catalogJson(ctx) must emit a single put("protocol", protocolVersion)'
    if not _has_capability_declaration(json_body, ACP_HITL_CAPABILITY):
        return f'catalogJson(ctx) must declare capability "{ACP_HITL_CAPABILITY}"'
    return None


def _check_catalog_self_description_overload(body):
    returned = _returned_json_object_body(body)
    if returned is None:
        return "catalogJson(ctx) must return a single jsonObject { ... } block"
    pre_return, json_body = returned
    if _has_shadowing_or_assignment(list(pre_return) + list(json_body), "ctx"):
        return "catalogJson(ctx) must not shadow or reassign ctx"
    if not _has_valid_visible_decl(pre_return, json_body):
        return (
            "catalogJson(ctx) must filter commands.values with "
            "policyEngine.isVisibleTo(ctx, it.spec.name) into immutable val visible"
        )
    if len(_matching_key_calls(json_body, "put", "count")) != 1:
        return 'catalogJson(ctx) must emit a single put("count", visible.size)'
    count_puts = []
    for open_index in _top_level_calls(json_body, "put"):
        arguments = call_arguments(json_body, open_index)
        if (
            arguments
            and len(arguments) == 2
            and len(arguments[0]) == 1
            and arguments[0][0].kind == "string"
            and arguments[0][0].value == "count"
        ):
            count_puts.append([(t.kind, t.value) for t in arguments[1]])
    expected_count = [("symbol", "visible"), ("punct", "."), ("symbol", "size")]
    if count_puts != [expected_count]:
        return 'catalogJson(ctx) must emit a single put("count", visible.size)'
    if len(_matching_key_calls(json_body, "putArray", "tools")) != 1:
        return 'catalogJson(ctx) must emit a single putArray("tools", visible.map { ... })'
    tools_puts = []
    for open_index in _top_level_calls(json_body, "putArray"):
        arguments = call_arguments(json_body, open_index)
        if (
            arguments
            and len(arguments) == 2
            and len(arguments[0]) == 1
            and arguments[0][0].kind == "string"
            and arguments[0][0].value == "tools"
        ):
            tools_puts.append(arguments[1])
    if len(tools_puts) != 1:
        return 'catalogJson(ctx) must emit a single putArray("tools", visible.map { ... })'
    tools_arg = tools_puts[0]
    expected_prefix = [("symbol", "visible"), ("punct", "."), ("symbol", "map")]
    if (
        len(tools_arg) < 5
        or [(t.kind, t.value) for t in tools_arg[:3]] != expected_prefix
        or tools_arg[3].value != "{"
        or _matching_delimiter(tools_arg, 3, "{", "}") != len(tools_arg) - 1
    ):
        return 'catalogJson(ctx) must pass visible.map { ... } directly to putArray("tools", ...)'
    return None


def check_acp(report, root):
    text = read_text(report, root, ACP_REGISTRY)
    if text is None:
        return None, None
    tokens = kotlin_tokens(text)
    overloads = _function_overload_tokens(tokens, "catalogJson")
    blocks = [
        (parameters, body)
        for parameters, body in overloads
        if body and body[0].value == "{"
    ]
    typed = [
        (parameters, body)
        for parameters, body in blocks
        if _has_ctx_parameter([token.value for token in parameters], "ExecutionContext")
    ]
    if not overloads:
        report.add("contract.acp.catalog", "missing", "catalogJson() declaration is absent")
        report.add("contract.acp.selfDescription", "missing", "catalogJson() declaration is absent")
    elif not typed:
        reason = "catalogJson(ctx: ExecutionContext, ...) block overload is absent"
        report.add("contract.acp.protocol", "drift", reason)
        report.add("contract.acp.selfDescription", "drift", reason)
    else:
        protocol_errors = [
            error
            for parameters, body in typed
            for error in [_check_catalog_protocol_overload(parameters, body)]
            if error is not None
        ]
        if not protocol_errors:
            report.add(
                "contract.acp.protocol",
                "ok",
                f'catalogJson(ctx) defaults protocolVersion to "{ACP_PROTOCOL}" with capability "{ACP_HITL_CAPABILITY}"',
                protocol=ACP_PROTOCOL,
                capability=ACP_HITL_CAPABILITY,
            )
        else:
            report.add(
                "contract.acp.protocol",
                "drift",
                protocol_errors[0],
            )

        self_desc_errors = [
            error
            for _, body in typed
            for error in [_check_catalog_self_description_overload(body)]
            if error is not None
        ]
        if not self_desc_errors:
            report.add(
                "contract.acp.selfDescription",
                "ok",
                "catalogJson(ctx) exposes protocol, visible.size count, capabilities and visible.map tools",
            )
        else:
            report.add(
                "contract.acp.selfDescription",
                "drift",
                self_desc_errors[0],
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


def _a2a_handler_bodies(tokens):
    """Return reachable block bodies for the real `handleA2aJsonRpc` overloads.

    Overloads taking `ctx: ExecutionContext` are the real handler; if none exist
    (small fixtures), overloads taking any `ctx` parameter, then every block
    overload are considered. Callers intersect the methods found in every
    considered body so an earlier decoy overload cannot mask a missing method.
    """
    overloads = function_overloads(tokens, "handleA2aJsonRpc")
    blocks = [
        (parameters, body)
        for parameters, body in overloads
        if body and body[0].value == "{"
    ]
    typed = [
        body
        for parameters, body in blocks
        if _has_ctx_parameter(parameters, "ExecutionContext")
    ]
    if typed:
        return typed
    ctx_any = [body for parameters, body in blocks if _has_ctx_parameter(parameters)]
    if ctx_any:
        return ctx_any
    return [body for _, body in blocks]


def check_a2a(report, root):
    text = read_text(report, root, A2A_RUNTIME)
    if text is None:
        return
    tokens = strip_unreachable_after_throw(
        strip_dead_branches(kotlin_tokens(text))
    )
    handlers = _a2a_handler_bodies(tokens)
    method_sets = []
    found_when = False
    for handler in handlers:
        handler = strip_unreachable_after_throw(handler)
        methods = set()
        for branch_index in range(len(handler) - 1):
            if (
                handler[branch_index].value != "when"
                or handler[branch_index + 1].value != "("
            ):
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
                while not (
                    next_index < len(body) and body[next_index].value == "->"
                ):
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
        method_sets.append(methods)
    methods = set.intersection(*method_sets) if method_sets else set()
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
    tokens = strip_dead_branches(strip_imports(kotlin_tokens(text)))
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
        acp_blocks = registered_acp_lambdas(strip_dead_branches(acp_tokens))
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
    schedule = triggers.get("schedule")
    if not isinstance(schedule, list) or not any(
        isinstance(entry, dict) and entry.get("cron") == "0 1 * * *"
        for entry in schedule
    ):
        problems.append('schedule trigger with cron "0 1 * * *" is required')

    workflow_env = document.get("env")
    if isinstance(workflow_env, dict) and "LD_PRELOAD" in workflow_env:
        problems.append("workflow bypass pattern is forbidden: LD_PRELOAD")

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

    problem = _defaults_shell_problem(document.get("defaults"), "workflow")
    if problem:
        problems.append(problem)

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
        if "if" in job and _is_disabled_condition(job.get("if")):
            problems.append(f"job {job_id} must not be disabled with if: {job.get('if')!r}")
        problem = _defaults_shell_problem(job.get("defaults"), f"job {job_id}")
        if problem:
            problems.append(problem)
        job_env = job.get("env")
        if isinstance(job_env, dict) and "LD_PRELOAD" in job_env:
            problems.append("workflow bypass pattern is forbidden: LD_PRELOAD")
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
            shell = step.get("shell")
            if shell is not None and (
                not isinstance(shell, str) or shell != "bash"
            ):
                problems.append(
                    f"job {job_id} step shell override must keep errexit: {shell!r}"
                )
            if "if" in step and _is_disabled_condition(step.get("if")):
                problems.append(
                    f"job {job_id} step must not be disabled with if: {step.get('if')!r}"
                )
            step_env = step.get("env")
            if isinstance(step_env, dict) and "LD_PRELOAD" in step_env:
                problems.append("workflow bypass pattern is forbidden: LD_PRELOAD")
            run = step.get("run")
            if not isinstance(run, str):
                continue
            # Every job is scanned: an extra job must not swallow failures either.
            for stripped, unquoted in _shell_lines(run):
                for label, pattern in FAILURE_SWALLOW_PATTERNS:
                    if pattern.search(unquoted):
                        problems.append(f"failure swallowing is forbidden: {label}")
                for label, pattern in WORKFLOW_BYPASS_PATTERNS:
                    if pattern.search(unquoted):
                        problems.append(f"workflow bypass pattern is forbidden: {label}")
                if DEAD_SHELL_BRANCH_PATTERN.search(unquoted):
                    problems.append(f"dead shell branch is forbidden: {stripped}")
                if UNCONDITIONAL_EXIT_PATTERN.match(unquoted):
                    problems.append(f"unconditional exit 0 is forbidden: {stripped}")
                if "gradlew" in stripped and not DIRECT_GRADLE_COMMAND.match(unquoted):
                    if not re.match(r"^(?:echo|printf|cat)\b", unquoted):
                        problems.append(
                            f"Gradle must be invoked directly as bash ./gradlew: {stripped}"
                        )
            if any(SET_PLUS_E_PATTERN.search(unquoted) for _, unquoted in _shell_lines(run)):
                problems.extend(exit_capture_problems(run))

    for job_id in expected_jobs:
        job = jobs.get(job_id)
        if not isinstance(job, dict) or not isinstance(job.get("steps"), list):
            continue
        checkout_steps = [
            step
            for step in job["steps"]
            if isinstance(step, dict)
            and str(step.get("uses", "")).startswith("actions/checkout@")
        ]
        if not checkout_steps or not all(
            isinstance(step.get("with"), dict)
            and type(step["with"].get("fetch-depth")) is int
            and step["with"].get("fetch-depth") == 0
            for step in checkout_steps
        ):
            problems.append(f"job {job_id} actions/checkout must set fetch-depth: 0")

    steps = []
    for job_id in expected_jobs:
        job = jobs.get(job_id)
        if isinstance(job, dict) and isinstance(job.get("steps"), list):
            steps.extend(job["steps"])

    all_runs = [
        (step, step["run"])
        for step in steps
        if isinstance(step, dict) and isinstance(step.get("run"), str)
    ]

    gradle_lines = []
    gradle_positions = []
    contract_positions = []
    contract_gate_used = False
    h1_script_positions = []
    contract_assertion_positions = []
    contract_gate_assertion_positions = []
    h1_assertion_positions = []
    assertion_positions = {}
    combined_lines = []

    for index, (step, run) in enumerate(all_runs):
        lines = _shell_lines(run)
        combined_lines.extend(stripped for stripped, _ in lines)
        for stripped, unquoted in lines:
            if DIRECT_GRADLE_COMMAND.match(unquoted):
                gradle_positions.append(index)
                gradle_lines.append(stripped)
                problem = _step_condition_problem(step, "Gradle")
                if problem:
                    problems.append(problem)
                if CRITICAL_CHAINING_PATTERN.search(unquoted):
                    problems.append(f"Gradle command must not chain or pipe: {stripped}")
                if step.get("working-directory") != "apps/agent-workbench":
                    problems.append("Gradle step must set working-directory: apps/agent-workbench")
            elif DIRECT_CONTRACT_COMMAND.match(unquoted):
                contract_positions.append(index)
                problem = _step_condition_problem(step, "contract matrix")
                if problem:
                    problems.append(problem)
                if CRITICAL_CHAINING_PATTERN.search(unquoted):
                    problems.append(f"contract checker command must not chain or pipe: {stripped}")
                if DIRECT_CONTRACT_GATE_COMMAND.match(unquoted):
                    contract_gate_used = True
                    for required_flag in (
                        f"--allowlist {CONTRACT_GATE_ALLOWLIST}",
                        "--base-allowlist",
                        "--base-state",
                        "--matrix-out artifacts/contract-matrix.json",
                        "--gate-out artifacts/contract-gate-result.json",
                    ):
                        if required_flag not in stripped:
                            problems.append(
                                f"contract gate command missing required argument: {required_flag}"
                            )
            elif DIRECT_H1_PREFLIGHT_COMMAND.match(unquoted):
                h1_script_positions.append(index)
                problem = _step_condition_problem(step, "H1 dependency preflight")
                if problem:
                    problems.append(problem)
                if CRITICAL_CHAINING_PATTERN.search(unquoted):
                    problems.append(f"H1 preflight command must not chain or pipe: {stripped}")
                if MAVEN_LOCAL_SDK_PATH not in stripped:
                    problems.append(
                        f"H1 preflight command must target pinned SDK path: {MAVEN_LOCAL_SDK_PATH}"
                    )
                for required_flag in (
                    "--sdk-dir",
                    f"--allowlist {CONTRACT_GATE_ALLOWLIST}",
                    "--base-allowlist",
                    "--base-state",
                    "--status-out artifacts/h1-preflight-status.json",
                ):
                    if required_flag not in stripped:
                        problems.append(
                            f"H1 preflight command missing required argument: {required_flag}"
                        )
            elif SHELL_ASSERTION_PATTERN.match(unquoted):
                problem = _step_condition_problem(step, "artifact assertion")
                if problem:
                    problems.append(problem)
                if CRITICAL_CHAINING_PATTERN.search(unquoted):
                    problems.append(f"artifact assertion must not chain or pipe: {stripped}")
                for artifact in REQUIRED_ARTIFACTS:
                    if artifact in stripped:
                        assertion_positions[artifact] = index
                if "artifacts/contract-matrix.json" in stripped:
                    contract_assertion_positions.append(index)
                if "artifacts/contract-gate-result.json" in stripped:
                    contract_gate_assertion_positions.append(index)
                if "artifacts/h1-preflight-status.json" in stripped:
                    h1_assertion_positions.append(index)

    if not gradle_positions:
        problems.append("missing Gradle execution step")
    gradle_text = "\n".join(gradle_lines)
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

    if not contract_positions:
        problems.append("missing contract matrix checker command")

    # Every expected artifact must be asserted by a real shell test after Gradle.
    gradle_position = max(gradle_positions) if gradle_positions else None
    for artifact in REQUIRED_ARTIFACTS:
        position = assertion_positions.get(artifact)
        if position is None:
            problems.append(f"missing test -s assertion for {artifact}")
        elif gradle_position is None or position <= gradle_position:
            problems.append(f"artifact assertion must run after Gradle: {artifact}")

    if h1_script_positions:
        if not gradle_positions or min(h1_script_positions) >= min(gradle_positions):
            problems.append("H1 dependency preflight must run before Gradle")
    else:
        preflight_index = next(
            (
                index
                for index, (step, run) in enumerate(all_runs)
                if any(MAVEN_LOCAL_SDK_PATH in stripped for stripped, _ in _shell_lines(run))
                and any(re.match(r"^exit\s+1\b", unquoted) for _, unquoted in _shell_lines(run))
            ),
            None,
        )
        if preflight_index is None:
            problems.append("missing H1 mavenLocal dependency preflight")
        else:
            problem = _step_condition_problem(all_runs[preflight_index][0], "H1 dependency preflight")
            if problem:
                problems.append(problem)
            if not gradle_positions or preflight_index >= min(gradle_positions):
                problems.append("H1 dependency preflight must run before Gradle")
            preflight_run = all_runs[preflight_index][1]
            if not _preflight_guards_dependency(preflight_run):
                problems.append(
                    "H1 dependency preflight must exit 1 on a failed dependency existence test"
                )
            if not _preflight_checks_pinned_artifacts(preflight_run):
                problems.append(
                    "H1 dependency preflight must check exact pinned artifact files: "
                    f"{PINNED_SDK_POM}, {' or '.join(PINNED_SDK_ARCHIVES)}"
                )

    combined_runs = "\n".join(combined_lines)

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
    if not contract_assertion_positions:
        problems.append("contract matrix report must be asserted non-empty before upload")
    if contract_gate_used:
        if not contract_gate_assertion_positions:
            problems.append("contract gate result must be asserted non-empty before upload")
        if not any(
            "artifacts/contract-gate-result.json" in str(step.get("with", {}).get("path", ""))
            for step in upload_steps
        ):
            problems.append(
                "contract matrix upload must include artifacts/contract-gate-result.json"
            )
    if h1_script_positions:
        if not h1_assertion_positions:
            problems.append("H1 preflight status must be asserted non-empty before upload")
        if not any(
            "artifacts/h1-preflight-status.json" in str(step.get("with", {}).get("path", ""))
            for step in upload_steps
        ):
            problems.append(
                "Android summary upload must include artifacts/h1-preflight-status.json"
            )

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
            tokens = strip_dead_branches(kotlin_tokens(path.read_text(encoding="utf-8")))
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
