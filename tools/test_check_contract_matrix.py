"""Offline tests for the contract matrix checker."""

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from check_contract_matrix import (
    A2A_BASELINE,
    A2A_METHODS,
    ACP_COMMAND_COUNT,
    ACP_COMMANDS,
    ACP_PROTOCOL,
    AETHER_SDK_VERSION,
    GATEWAY_ADDRESS,
    MCP_METHODS,
    MCP_PROTOCOL_VERSION,
    TUNNEL_ALPN,
    build_report,
)

VERSION_CATALOG_TEXT = f"""\
[versions]
agp = "8.13.2"
kotlin = "2.1.20"
aetherClientSdk = "{AETHER_SDK_VERSION}"

[libraries]
aether-client-sdk = {{ group = "com.aetherdesk", name = "aether-client-sdk", version.ref = "aetherClientSdk" }}
"""


def acp_source(commands, protocol=ACP_PROTOCOL):
    registrations = "\n".join(
        f'        register(name = "{name}", effect = AcpEffectClass.READ, '
        f'description = "test", schema = emptySchema()) {{ }}'
        for name in commands
    )
    return f"""\
package com.spatialworkbench.acp

class SpatialAcpRegistry {{
    fun catalogJson(): JsonObject = jsonObject {{
        put("protocol", "{protocol}")
        put("count", commands.size)
        putArray("tools", commands.values.map {{ cmd ->
            jsonObject {{
                put("name", cmd.spec.name)
            }}
        }})
    }}

    private fun register(
        name: String,
        effect: AcpEffectClass,
        description: String,
        schema: JsonObject,
    ) {{ }}

    private fun registerAll() {{
{registrations}
    }}
}}
"""


def a2a_source(methods=A2A_METHODS, baseline=A2A_BASELINE):
    branches = "\n".join(
        f'            "{method}" -> {{ return jsonRpcOk(reqId, method) }}'
        for method in methods
    )
    baseline_line = (
        f'    const val A2A_BASELINE = "{baseline}"\n' if baseline is not None else ""
    )
    return f"""\
package com.spatialworkbench.agentcore.loop

class PiAgentRuntime {{
{baseline_line}    fun handleA2aJsonRpc(
        rawJsonRpc: String,
        onEvent: (String) -> Unit = {{}},
    ): String {{
        val method = ""
        return when (method) {{
{branches}
            else -> "unsupported"
        }}
    }}

    private fun extractDirectAcpCall(parts: List<JsonValue>): Pair<String, JsonObject>? {{
        val acpCall = data.obj("acpCall") ?: return null
        val tool = acpCall.str("tool")
        val args = acpCall.obj("args") ?: JsonObject()
        return tool to args
    }}

    private fun jsonRpcOk(id: JsonValue, result: JsonValue): String = jsonObject {{
        put("jsonrpc", "2.0")
        put("id", id)
    }}.stringify()
}}
"""


def mcp_source(methods=MCP_METHODS, protocol=MCP_PROTOCOL_VERSION):
    method_calls = "\n".join(
        f'        put("method", "{method}")' for method in methods
    )
    return f"""\
package com.spatialworkbench.agentworkbench.platform

object SpatialMcpClient {{
    fun inspectServer() {{
        jsonObject {{
            put("jsonrpc", "2.0")
{method_calls}
            put("protocolVersion", "{protocol}")
        }}
        conn.setRequestProperty("Accept", "application/json, text/event-stream")
        conn.setRequestProperty("Mcp-Session-Id", sessionId)
    }}
}}
"""


def agent_hub_source():
    return """\
package com.spatialworkbench.agentworkbench.platform

import com.aetherdesk.ffi.MobileAgentHostSession
import com.aetherdesk.ffi.MobileTunnelSession
import com.aetherdesk.sdk.AetherAgentHubClient
import com.aetherdesk.sdk.AetherConnectTarget
import com.aetherdesk.sdk.AetherConnectionState
import com.aetherdesk.sdk.AetherMouseButton

class SpatialAgentCoordinator {{
    private val hub = AetherAgentHubClient(core)
    private val host = MobileAgentHostSession()
    private val tunnel = MobileTunnelSession()
    private val target = AetherConnectTarget()
    private val state = AetherConnectionState.CONNECTED
    private val button = AetherMouseButton.LEFT
    private val commands = listOf(
        "a2a.discover_agents",
        "a2a.send_task",
        "a2a.get_or_cancel_task",
    )
}}
"""


def workflow_source():
    return """\
name: Android CI
on: pull_request
jobs:
  android:
    steps:
      - uses: actions/checkout@d23441a48e516b6c34aea4fa41551a30e30af803
      - uses: actions/setup-java@b6effb05e454b25005698d916606bdc6ffcbf961
      - uses: android-actions/setup-android@9fc6c4e9069bf8d3d10b2204b1fb8f6ef7065407
      - run: ./gradlew :spatial-core:test :spatial-agent-core:test :spatial-acp:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon --console=plain
      - run: sha256sum app-debug.apk >> "$GITHUB_STEP_SUMMARY"
      - uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9
"""


class ContractMatrixTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.write("apps/agent-workbench/gradle/libs.versions.toml", VERSION_CATALOG_TEXT)
        self.write(
            "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
            acp_source(ACP_COMMANDS),
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialMcpClient.kt",
            mcp_source(),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source(),
        )
        self.write(".github/workflows/android.yml", workflow_source())
        for name in (
            "apps/agent-workbench/gradlew",
            "apps/agent-workbench/gradlew.bat",
            "apps/agent-workbench/gradle/wrapper/gradle-wrapper.properties",
            "apps/agent-workbench/gradle/wrapper/gradle-wrapper.jar",
            "apps/agent-workbench/app/build.gradle.kts",
        ):
            self.write(name, "")
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/TunnelContract.kt",
            f'const val ALPN = "{TUNNEL_ALPN}"\nconst val GATEWAY = "{GATEWAY_ADDRESS}"\n',
        )

    def write(self, relative, text):
        path = self.root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    def status(self, report, item_id):
        return next(item for item in report.items if item["id"] == item_id)

    def test_current_shape_passes_when_all_baselines_are_present(self):
        report = build_report(self.root)
        self.assertTrue(report.ok, report.errors())
        self.assertEqual(
            self.status(report, "contract.acp.commands")["count"], ACP_COMMAND_COUNT
        )
        self.assertEqual(
            self.status(report, "contract.gradle.aetherSdk")["version"], AETHER_SDK_VERSION
        )

    def test_version_and_contract_drift_are_reported(self):
        self.write(
            "apps/agent-workbench/gradle/libs.versions.toml",
            VERSION_CATALOG_TEXT.replace(AETHER_SDK_VERSION, "0.6.2"),
        )
        self.write(
            "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
            acp_source([name for name in ACP_COMMANDS if name != "a2a.send_task"], protocol="spatial-acp/2.0"),
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source([method for method in A2A_METHODS if method != "tasks/cancel"]),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialMcpClient.kt",
            mcp_source([method for method in MCP_METHODS if method != "tools/call"], "2025-03-26"),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source().replace("a2a.send_task", "a2a.send_removed"),
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id, expected in (
            ("contract.gradle.aetherSdk", "drift"),
            ("contract.acp.protocol", "drift"),
            ("contract.acp.commands", "drift"),
            ("contract.a2a.jsonRpcMethods", "drift"),
            ("contract.mcp.methods", "missing"),
            ("contract.mcp.protocolVersion", "drift"),
            ("contract.agentHub.acpBridge", "missing"),
        ):
            with self.subTest(item=item_id):
                self.assertEqual(self.status(report, item_id)["status"], expected)

    def test_missing_baseline_constants_are_not_reported_as_passed(self):
        (self.root / "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
         "agentcore/loop/TunnelContract.kt").unlink()
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None),
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id in (
            "contract.a2a.baselineVersion",
            "contract.tunnel.alpn",
            "contract.gateway.loopback",
        ):
            with self.subTest(item=item_id):
                item = self.status(report, item_id)
                self.assertEqual(item["status"], "missing")
        self.assertIn("0.3.0", "\n".join(report.errors()))
        self.assertIn(TUNNEL_ALPN, "\n".join(report.errors()))
        self.assertIn(GATEWAY_ADDRESS, "\n".join(report.errors()))

    def test_comment_and_string_decoys_do_not_satisfy_contracts(self):
        registry = (
            "// register(name = \"decoy\")\n"
            '/* put("protocol", "decoy") */\n'
            + acp_source(ACP_COMMANDS)
        )
        self.write(
            "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
            registry,
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            "// tasks/cancel message/send\n" + a2a_source([]),
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/TunnelContract.kt",
            '// "aether-tunnel/1" "127.0.0.1:17860"\n',
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        self.assertEqual(self.status(report, "contract.acp.commands")["status"], "ok")
        self.assertEqual(self.status(report, "contract.a2a.jsonRpcMethods")["status"], "missing")
        self.assertEqual(self.status(report, "contract.tunnel.alpn")["status"], "missing")
        self.assertEqual(self.status(report, "contract.gateway.loopback")["status"], "missing")

    def test_dead_imports_and_workflow_error_swallowing_are_rejected(self):
        dead_import_hub = """\
package com.spatialworkbench.agentworkbench.platform

import com.aetherdesk.ffi.MobileAgentHostSession
import com.aetherdesk.ffi.MobileTunnelSession
import com.aetherdesk.sdk.AetherAgentHubClient
import com.aetherdesk.sdk.AetherConnectTarget
import com.aetherdesk.sdk.AetherConnectionState
import com.aetherdesk.sdk.AetherMouseButton

class SpatialAgentCoordinator {}
"""
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            dead_import_hub,
        )
        self.write(
            ".github/workflows/android.yml",
            workflow_source() + "      - run: ./gradlew lintDebug || true\n",
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        self.assertEqual(
            self.status(report, "contract.agentHub.sdkDeclarations")["status"], "missing"
        )
        self.assertEqual(self.status(report, "contract.android.workflow")["status"], "drift")

    def test_missing_files_and_android_workflow_are_reported(self):
        (self.root / "apps/agent-workbench/gradlew").unlink()
        (self.root / ".github/workflows/android.yml").unlink()
        report = build_report(self.root)
        self.assertEqual(self.status(report, "contract.android.buildEntrypoints")["status"], "missing")
        self.assertIn("gradlew", self.status(report, "contract.android.buildEntrypoints")["detail"])
        self.assertFalse(report.ok)

    def test_cli_json_returns_zero_when_all_baselines_pass(self):
        os_env = dict(__import__("os").environ)
        os_env.pop("PYTHONPATH", None)
        result = subprocess.run(
            [
                sys.executable,
                "-I",
                "-B",
                str(Path(__file__).with_name("check_contract_matrix.py")),
                "--root",
                str(self.root),
                "--json",
            ],
            capture_output=True,
            text=True,
            env=os_env,
            check=False,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        payload = json.loads(result.stdout)
        self.assertTrue(payload["ok"])
        self.assertTrue(payload["checks"])

    def test_cli_json_returns_nonzero_when_baseline_is_missing(self):
        (self.root / "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
         "agentcore/loop/TunnelContract.kt").unlink()
        os_env = dict(__import__("os").environ)
        os_env.pop("PYTHONPATH", None)
        result = subprocess.run(
            [
                sys.executable,
                "-I",
                "-B",
                str(Path(__file__).with_name("check_contract_matrix.py")),
                "--root",
                str(self.root),
                "--json",
            ],
            capture_output=True,
            text=True,
            env=os_env,
            check=False,
        )
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        payload = json.loads(result.stdout)
        self.assertFalse(payload["ok"])
        self.assertTrue(payload["checks"])


if __name__ == "__main__":
    unittest.main()
