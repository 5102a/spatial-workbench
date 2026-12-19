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


def function_body(tokens, name):
    for index in range(len(tokens) - 1):
        if tokens[index].value != "fun" or tokens[index + 1].value != name:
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
        return None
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
        return None
    if parse_error is not None:
        report.add("contract.acp.commands", "unreadable", parse_error)
        return commands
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
    return commands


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
    direct_tokens = {token.value for token in direct_acp if token.kind == "string"}
    acp_call = {"acpCall", "tool", "args"} <= direct_tokens
    if acp_call:
        report.add("contract.a2a.directAcp", "ok", "A2A data parts expose acpCall.tool/args")
    else:
        report.add("contract.a2a.directAcp", "missing", "A2A direct acpCall data part is absent")
    baseline = any(
        token.kind == "string" and token.value == A2A_BASELINE
        for path, literals in runtime_texts(root)
        for token in literals
    )
    if baseline:
        report.add(
            "contract.a2a.baselineVersion",
            "ok",
            f'A2A baseline version "{A2A_BASELINE}" is declared',
            version=A2A_BASELINE,
        )
    else:
        report.add(
            "contract.a2a.baselineVersion",
            "missing",
            f'upstream frozen baseline A2A "{A2A_BASELINE}" is not declared in the repository',
            expected=A2A_BASELINE,
        )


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


def check_agent_hub(report, root, acp_commands=None):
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
    registered = set(acp_commands or ())
    missing_commands = [name for name in AGENT_HUB_COMMANDS if name not in registered]
    if missing_commands:
        report.add(
            "contract.agentHub.acpBridge",
            "missing",
            f"missing A2A ACP commands: {', '.join(missing_commands)}",
            missing=missing_commands,
        )
    else:
        report.add(
            "contract.agentHub.acpBridge",
            "ok",
            "a2a.discover_agents, a2a.send_task and a2a.get_or_cancel_task are present",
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
        return
    workflow = root / ".github/workflows/android.yml"
    if not workflow.is_file():
        report.add(
            "contract.android.workflow",
            "missing",
            ".github/workflows/android.yml is absent",
        )
        return
    workflow_text = workflow.read_text(encoding="utf-8")
    active_lines = [
        line.split("#", 1)[0]
        for line in workflow_text.splitlines()
        if not line.lstrip().startswith("#")
    ]
    active_text = "\n".join(active_lines)
    needed = (
        ":spatial-core:test",
        ":spatial-agent-core:test",
        ":spatial-acp:test",
        "testDebugUnitTest",
        "lintDebug",
        "assembleDebug",
        "actions/checkout@",
        "actions/setup-java@",
        "android-actions/setup-android@",
        "actions/upload-artifact@",
        "GITHUB_STEP_SUMMARY",
        "sha256sum",
    )
    missing_items = [item for item in needed if item not in active_text]
    swallowed = [
        label
        for label, pattern in (
            ("|| true", re.compile(r"\|\|\s*true\b")),
            ("continue-on-error: true", re.compile(r"continue-on-error\s*:\s*true\b")),
        )
        if pattern.search(active_text)
    ]
    if missing_items:
        report.add(
            "contract.android.workflow",
            "drift",
            "Android CI is missing required tooling: " + ", ".join(missing_items),
            missing=missing_items,
        )
    elif swallowed:
        report.add(
            "contract.android.workflow",
            "drift",
            "Android CI must not swallow failures: " + ", ".join(swallowed),
            swallowed=swallowed,
        )
    else:
        report.add(
            "contract.android.workflow",
            "ok",
            "Android CI runs JVM/Android tests, lint and assembleDebug and uploads evidence",
        )


def runtime_texts(root):
    """Yield production source literal tokens under apps/ and packages/, excluding tests."""
    for directory in ("apps", "packages"):
        base = root / directory
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*")):
            if not path.is_file():
                continue
            parts = {part.lower() for part in path.relative_to(root).parts}
            if parts & {"build", ".gradle", "__pycache__"} or any(
                name in parts for name in ("test", "androidtest", "tests")
            ):
                continue
            if path.suffix.lower() not in {".kt", ".kts", ".java"}:
                continue
            try:
                text = path.read_text(encoding="utf-8")
            except (OSError, UnicodeDecodeError):
                continue
            yield path, kotlin_tokens(text)


def check_frozen_constants(report, root):
    constant_map = {
        "contract.tunnel.alpn": (TUNNEL_ALPN, "ALPN aether-tunnel/1"),
        "contract.gateway.loopback": (GATEWAY_ADDRESS, "Gateway 127.0.0.1:17860"),
    }
    seen = {constant: [] for constant, _ in constant_map.values()}
    for path, tokens in runtime_texts(root):
        for token in tokens:
            if token.kind == "string" and token.value in seen:
                seen[token.value].append(path.relative_to(root).as_posix())
    for item_id, (constant, label) in constant_map.items():
        locations = sorted(set(seen[constant]))
        if locations:
            report.add(
                item_id,
                "ok",
                f"{label} is declared in {', '.join(locations[:5])}",
                value=constant,
                locations=locations,
            )
        else:
            report.add(
                item_id,
                "missing",
                f"{label} is absent from current repository sources",
                expected=constant,
            )


def build_report(root):
    report = Report()
    check_version_catalog(report, root)
    acp_commands = check_acp(report, root)
    check_a2a(report, root)
    check_mcp(report, root)
    check_agent_hub(report, root, acp_commands)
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
