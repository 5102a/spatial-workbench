"""Offline tests for the contract matrix checker."""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

try:
    from .check_contract_matrix import (
        A2A_BASELINE,
        A2A_METHODS,
        ACP_COMMAND_COUNT,
        ACP_COMMANDS,
        ACP_HITL_CAPABILITY,
        ACP_PROTOCOL,
        AETHER_SDK_VERSION,
        GATEWAY_ADDRESS,
        MCP_METHODS,
        MCP_PROTOCOL_VERSION,
        TUNNEL_ALPN,
        build_report,
    )
except ImportError:
    from check_contract_matrix import (
        A2A_BASELINE,
        A2A_METHODS,
        ACP_COMMAND_COUNT,
        ACP_COMMANDS,
        ACP_HITL_CAPABILITY,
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


def acp_source(
    commands,
    protocol=ACP_PROTOCOL,
    capability=ACP_HITL_CAPABILITY,
    bridge=True,
    bridge_style="real",
):
    registrations = []
    for name in commands:
        lambda_body = " { }"
        if name == "a2a.discover_agents":
            if bridge and bridge_style == "real":
                lambda_body = " { args -> val agents = host.discoverRemoteAgents(args.str(\"skillFilter\")) }"
            elif bridge and bridge_style == "comment":
                lambda_body = " { // host.discoverRemoteAgents(args)\n }"
            elif bridge and bridge_style == "string":
                lambda_body = " { val decoy = \"host.discoverRemoteAgents(args)\" }"
        elif name == "a2a.send_task":
            if bridge and bridge_style == "real":
                lambda_body = " { args -> val res = host.sendRemoteA2aTask(agentId, prompt, peerRef) }"
            elif bridge and bridge_style == "comment":
                lambda_body = " { /* host.sendRemoteA2aTask(...) */ }"
        elif name == "a2a.get_or_cancel_task":
            if bridge and bridge_style == "real":
                lambda_body = " { args -> val res = host.queryOrCancelRemoteA2aTask(taskId, agentId, cancel, peerRef) }"
        registrations.append(
            f'        register(name = "{name}", effect = AcpEffectClass.READ, '
            f'description = "test", schema = emptySchema()){lambda_body}'
        )
    return f"""\
package com.spatialworkbench.acp

class SpatialAcpRegistry {{
    fun catalogJson(
        ctx: ExecutionContext,
        protocolVersion: String = "{protocol}",
    ): JsonObject {{
        val visible = commands.values.filter {{ policyEngine.isVisibleTo(ctx, it.spec.name) }}
        return jsonObject {{
            put("protocol", protocolVersion)
            put("count", visible.size)
            putStringArray("capabilities", listOf("{capability}"))
            putArray("tools", visible.map {{ cmd ->
                jsonObject {{
                    put("name", cmd.spec.name)
                }}
            }})
        }}
    }}

    fun catalogJson(): JsonObject = catalogJson(ExecutionContext.unverifiedRemotePeer())

    private fun register(
        name: String,
        effect: AcpEffectClass,
        description: String,
        schema: JsonObject,
        handler: (JsonObject) -> Any? = {{ null }},
    ) {{ }}

    private fun registerAll() {{
{chr(10).join(registrations)}
    }}
}}
"""


def a2a_source(methods=A2A_METHODS, baseline=A2A_BASELINE, direct_acp=True):
    branches = []
    for method in methods:
        branches.append(
            f'            "{method}" -> {{ return jsonRpcOk(reqId, method) }}'
        )
    baseline_line = (
        f'const val A2A_BASELINE = "{baseline}"\n'
        "val advertisedBaseline = A2A_BASELINE\n\n"
        if baseline is not None
        else ""
    )
    direct_body = (
        '        val acpCall = data.obj("acpCall") ?: return null\n'
        '        val tool = acpCall.str("tool")\n'
        '        val args = acpCall.obj("args") ?: JsonObject()\n'
        "        return tool to args\n"
        if direct_acp
        else "        return null\n"
    )
    return f"""\
package com.spatialworkbench.agentcore.loop

{baseline_line}class PiAgentRuntime {{
    fun handleA2aJsonRpc(
        rawJsonRpc: String,
        onEvent: (String) -> Unit = {{}},
    ): String {{
        val method = ""
        return when (method) {{
{chr(10).join(branches)}
            else -> "unsupported"
        }}
    }}

    private fun extractDirectAcpCall(parts: List<JsonValue>): Pair<String, JsonObject>? {{
{direct_body}    }}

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


def agent_hub_source(
    alpn=TUNNEL_ALPN,
    gateway=GATEWAY_ADDRESS,
    bridge=True,
    bridge_style="real",
    override_style="real",
):
    constants = []
    if alpn is not None:
        constants.append(f'    const val TUNNEL_ALPN = "{alpn}"')
        constants.append("    val advertisedAlpn = TUNNEL_ALPN")
    if gateway is not None:
        constants.append(f'    const val GATEWAY_ADDRESS = "{gateway}"')
        constants.append("    val advertisedGateway = GATEWAY_ADDRESS")
    constants_text = "\n".join(constants)

    if bridge and bridge_style == "real":
        discover_body = """\
        val ctx = appContext ?: return emptyList()
        val client = AetherStreamBridge.client(ctx) ?: return emptyList()
        val target = AetherConnectTarget(hostId = paired.hostId)
        return runBlocking {
            AetherAgentHubClient(client.core).discoverRemoteAgents(target, skillFilter)
        }
"""
        send_body = """\
        val ctx = appContext ?: return AcpA2aTaskResult(ok = false)
        val client = AetherStreamBridge.client(ctx) ?: return AcpA2aTaskResult(ok = false)
        val target = AetherConnectTarget(hostId = targetHostId)
        val body = jsonObject { put("method", "message/send") }.stringify()
        return runBlocking {
            AetherAgentHubClient(client.core).callRemoteAgentRpc(target, agentId, body)
        }
"""
        query_body = """\
        val ctx = appContext ?: return AcpA2aTaskResult(ok = false)
        val client = AetherStreamBridge.client(ctx) ?: return AcpA2aTaskResult(ok = false)
        val target = AetherConnectTarget(hostId = targetHostId)
        val body = jsonObject { put("method", if (cancel) "tasks/cancel" else "tasks/get") }.stringify()
        return runBlocking {
            AetherAgentHubClient(client.core).callRemoteAgentRpc(target, agentId, body)
        }
"""
    elif bridge and bridge_style == "comment":
        discover_body = "        // AetherStreamBridge.client(ctx) AetherConnectTarget(...) discoverRemoteAgents(...)\n"
        send_body = "        /* callRemoteAgentRpc(...) put(\"method\", \"message/send\") */\n"
        query_body = "        // put(\"method\", if (cancel) \"tasks/cancel\" else \"tasks/get\")\n"
    elif bridge and bridge_style == "string":
        discover_body = '        val decoy = "AetherStreamBridge.client(ctx) AetherConnectTarget() discoverRemoteAgents()"\n'
        send_body = '        val decoy = "callRemoteAgentRpc() message/send"\n'
        query_body = '        val decoy = "put(method, tasks/cancel, tasks/get)"\n'
    elif bridge and bridge_style == "dead":
        discover_body = """\
        if (false) {
            val ctx = appContext ?: return emptyList()
            val client = AetherStreamBridge.client(ctx) ?: return emptyList()
            val target = AetherConnectTarget(hostId = paired.hostId)
            return runBlocking {
                AetherAgentHubClient(client.core).discoverRemoteAgents(target, skillFilter)
            }
        }
        return emptyList()
"""
        send_body = """\
        if (false) {
            val ctx = appContext ?: return AcpA2aTaskResult(ok = false)
            val client = AetherStreamBridge.client(ctx) ?: return AcpA2aTaskResult(ok = false)
            val target = AetherConnectTarget(hostId = targetHostId)
            val body = jsonObject { put("method", "message/send") }.stringify()
            return runBlocking {
                AetherAgentHubClient(client.core).callRemoteAgentRpc(target, agentId, body)
            }
        }
        return AcpA2aTaskResult(ok = false)
"""
        query_body = """\
        if (false) {
            val ctx = appContext ?: return AcpA2aTaskResult(ok = false)
            val client = AetherStreamBridge.client(ctx) ?: return AcpA2aTaskResult(ok = false)
            val target = AetherConnectTarget(hostId = targetHostId)
            val body = jsonObject { put("method", if (cancel) "tasks/cancel" else "tasks/get") }.stringify()
            return runBlocking {
                AetherAgentHubClient(client.core).callRemoteAgentRpc(target, agentId, body)
            }
        }
        return AcpA2aTaskResult(ok = false)
"""
    else:
        discover_body = "        return emptyList()\n"
        send_body = "        return AcpA2aTaskResult(ok = false)\n"
        query_body = "        return AcpA2aTaskResult(ok = false)\n"

    if override_style == "real":
        overrides = """\
        override fun discoverRemoteAgents(skillFilter: String?): List<AcpRemoteAgentSummary> =
            discoverRemoteAgentsBlocking(skillFilter)

        override fun sendRemoteA2aTask(agentId: String, prompt: String, peerRef: String?): AcpA2aTaskResult =
            sendRemoteA2aTaskBlocking(agentId, prompt, peerRef)

        override fun queryOrCancelRemoteA2aTask(
            taskId: String,
            agentId: String,
            cancel: Boolean,
            peerRef: String?,
        ): AcpA2aTaskResult = queryOrCancelRemoteTaskBlocking(taskId, agentId, cancel, peerRef)
"""
    elif override_style == "comment":
        overrides = """\
        // override fun discoverRemoteAgents(skillFilter: String?) = discoverRemoteAgentsBlocking(skillFilter)
        // override fun sendRemoteA2aTask(agentId: String, prompt: String, peerRef: String?) = sendRemoteA2aTaskBlocking(agentId, prompt, peerRef)
        // override fun queryOrCancelRemoteA2aTask(taskId: String, agentId: String, cancel: Boolean, peerRef: String?) = queryOrCancelRemoteTaskBlocking(taskId, agentId, cancel, peerRef)
"""
    else:
        overrides = ""

    return f"""\
package com.spatialworkbench.agentworkbench.platform

import com.aetherdesk.ffi.MobileAgentHostSession
import com.aetherdesk.ffi.MobileTunnelSession
import com.aetherdesk.sdk.AetherAgentHubClient
import com.aetherdesk.sdk.AetherConnectTarget
import com.aetherdesk.sdk.AetherConnectionState
import com.aetherdesk.sdk.AetherMouseButton

interface SpatialUiBridge {{
    fun dispatchAction(action: WorkspaceAction)
    fun openOrCloseWindow(windowKey: String, open: Boolean): AcpActionOutcome
}}

object SpatialAgentCoordinator {{
{constants_text}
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

{overrides}
    private fun discoverRemoteAgentsBlocking(skillFilter: String?): List<AcpRemoteAgentSummary> {{
{discover_body}    }}

    private fun sendRemoteA2aTaskBlocking(
        agentId: String,
        prompt: String,
        peerRef: String?,
    ): AcpA2aTaskResult {{
{send_body}    }}

    private fun queryOrCancelRemoteTaskBlocking(
        taskId: String,
        agentId: String,
        cancel: Boolean,
        peerRef: String?,
    ): AcpA2aTaskResult {{
{query_body}    }}
}}
"""


def workflow_source():
    return """\
name: Android CI

on:
  push:
    branches: [main]
  pull_request:
    branches: [main]
    types: [opened, synchronize, reopened, ready_for_review]
  schedule:
    - cron: "0 1 * * *"
  workflow_dispatch:

env:
  HEAD_SHA: ${{ github.event.pull_request.head.sha || github.sha }}
  MERGE_SHA: ${{ github.sha }}
  BASE_SHA: ${{ github.event.pull_request.base.sha || github.event.before || 'none' }}

permissions:
  contents: read

jobs:
  contract-matrix:
    name: Contract matrix
    runs-on: ubuntu-24.04
    steps:
      - uses: actions/checkout@d23441a48e516b6c34aea4fa41551a30e30af803 # v6.1.0
        with:
          fetch-depth: 0
      - name: Check contract matrix
        run: |
          set +e
          python3 -I -B tools/check_contract_matrix.py --json > contract-matrix.json
          code=$?
          set -e
          echo "exit_code=$code" >> "$GITHUB_OUTPUT"
          cat contract-matrix.json
          exit "$code"
      - name: Write summary
        if: always()
        run: |
          echo "- Head SHA: \\`$HEAD_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "- Merge SHA: \\`$MERGE_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "- Base SHA: \\`$BASE_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "head_sha=$HEAD_SHA merge_sha=$MERGE_SHA base_sha=$BASE_SHA exit_code=$code" > artifacts/contract-summary.txt
      - name: Assert contract matrix report is non-empty
        if: always()
        run: |
          set -euo pipefail
          test -s artifacts/contract-matrix.json
      - name: Upload contract report
        if: always()
        uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2
        with:
          name: contract-matrix-${{ env.HEAD_SHA }}-${{ env.MERGE_SHA }}-${{ env.BASE_SHA }}-${{ github.run_id }}
          path: artifacts/contract-matrix.json
          if-no-files-found: error

  android:
    name: Android unit tests, lint and debug APK
    runs-on: ubuntu-24.04
    steps:
      - uses: actions/checkout@d23441a48e516b6c34aea4fa41551a30e30af803 # v6.1.0
        with:
          fetch-depth: 0
      - name: Set up JDK 21
        uses: actions/setup-java@b6effb05e454b25005698d916606bdc6ffcbf961 # v5.7.0
        with:
          distribution: temurin
          java-version: "21"
      - name: Set up Android SDK
        uses: android-actions/setup-android@9fc6c4e9069bf8d3d10b2204b1fb8f6ef7065407 # v3.2.2
        with:
          packages: "platforms;android-35 build-tools;35.0.0 platform-tools"
      - name: Preflight mavenLocal Aether SDK dependency
        run: |
          set -euo pipefail
          sdk_dir="$HOME/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4"
          if [[ ! -d "$sdk_dir" ]]; then
            echo "::error::com.aetherdesk:aether-client-sdk:0.8.4 is not available in mavenLocal."
            exit 1
          fi
          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then
            echo "::error::Missing POM aether-client-sdk-0.8.4.pom."
            exit 1
          fi
          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.aar" && ! -f "$sdk_dir/aether-client-sdk-0.8.4.jar" ]]; then
            echo "::error::Missing AAR/JAR aether-client-sdk-0.8.4.aar or .jar."
            exit 1
          fi
      - name: Run Gradle unit tests, lint and assembleDebug
        id: gradle
        working-directory: apps/agent-workbench
        run: |
          set +e
          bash ./gradlew :spatial-core:test :spatial-agent-core:test :spatial-acp:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon --console=plain
          code=$?
          set -e
          echo "exit_code=$code" >> "$GITHUB_OUTPUT"
          exit "$code"
      - name: Assert expected APK and verification reports
        run: |
          set -euo pipefail
          test -s apps/agent-workbench/app/build/outputs/apk/debug/app-debug.apk
          test -s apps/agent-workbench/app/build/reports/tests/testDebugUnitTest/index.html
          test -s apps/agent-workbench/app/build/reports/lint-results-debug.html
          test -s apps/agent-workbench/app/build/reports/lint-results-debug.txt
          test -s apps/agent-workbench/app/build/reports/lint-results-debug.xml
          test -s packages/spatial-core/build/reports/tests/test/index.html
          test -s packages/spatial-agent-core/build/reports/tests/test/index.html
          test -s packages/spatial-acp/build/reports/tests/test/index.html
      - name: Write Android CI summary
        if: always()
        run: |
          echo "- Head SHA: \\`$HEAD_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "- Merge SHA: \\`$MERGE_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "- Base SHA: \\`$BASE_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          sha256sum app-debug.apk >> "$GITHUB_STEP_SUMMARY"
          echo "head_sha=$HEAD_SHA merge_sha=$MERGE_SHA base_sha=$BASE_SHA exit_code=$code" > artifacts/build-summary.txt
      - name: Upload debug APK
        if: always()
        uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2
        with:
          name: android-apk-${{ env.HEAD_SHA }}-${{ env.MERGE_SHA }}-${{ env.BASE_SHA }}-${{ github.run_id }}
          path: apps/agent-workbench/app/build/outputs/apk/debug/app-debug.apk
          if-no-files-found: error
      - name: Upload Android test and lint reports
        if: always()
        uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2
        with:
          name: android-reports-${{ env.HEAD_SHA }}-${{ env.MERGE_SHA }}-${{ env.BASE_SHA }}-${{ github.run_id }}
          path: apps/agent-workbench/app/build/reports/lint-results-debug.html
          if-no-files-found: error
      - name: Upload Android build summary
        if: always()
        uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2
        with:
          name: android-summary-${{ env.HEAD_SHA }}-${{ env.MERGE_SHA }}-${{ env.BASE_SHA }}-${{ github.run_id }}
          path: artifacts/build-summary.txt
          if-no-files-found: error
"""


def gated_workflow_source():
    return """\
name: Android CI

on:
  push:
    branches: [main]
  pull_request:
    branches: [main]
    types: [opened, synchronize, reopened, ready_for_review]
  schedule:
    - cron: "0 1 * * *"
  workflow_dispatch:

env:
  HEAD_SHA: ${{ github.event.pull_request.head.sha || github.sha }}
  MERGE_SHA: ${{ github.sha }}
  BASE_SHA: ${{ github.event.pull_request.base.sha || github.event.before || 'none' }}

permissions:
  contents: read

jobs:
  contract-matrix:
    name: Contract matrix
    runs-on: ubuntu-24.04
    steps:
      - uses: actions/checkout@d23441a48e516b6c34aea4fa41551a30e30af803 # v6.1.0
        with:
          fetch-depth: 0
          persist-credentials: false
      - name: Check contract matrix with external blocker gate
        id: contracts
        run: |
          set +e
          python3 -I -B tools/check_contract_gate.py --allowlist .github/scripts/contract-external-blockers.json --base-allowlist "$RUNNER_TEMP/gate/base-allowlist.json" --base-state "$RUNNER_TEMP/gate/base-state.txt" --gate-mode ci-allow-documented-blockers --matrix-out artifacts/contract-matrix.json --gate-out artifacts/contract-gate-result.json
          code=$?
          set -e
          echo "exit_code=$code" >> "$GITHUB_OUTPUT"
          exit "$code"
      - name: Write summary
        if: always()
        run: |
          echo "- Head SHA: \\`$HEAD_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "- Merge SHA: \\`$MERGE_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "- Base SHA: \\`$BASE_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "head_sha=$HEAD_SHA merge_sha=$MERGE_SHA base_sha=$BASE_SHA exit_code=$code" > artifacts/contract-summary.txt
      - name: Assert contract matrix reports are non-empty
        if: always()
        run: |
          set -euo pipefail
          test -s artifacts/contract-matrix.json
          test -s artifacts/contract-gate-result.json
          test -s artifacts/contract-summary.txt
      - name: Upload contract report
        if: always()
        uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2
        with:
          name: contract-matrix-${{ env.HEAD_SHA }}-${{ env.MERGE_SHA }}-${{ env.BASE_SHA }}-${{ github.run_id }}
          path: |
            artifacts/contract-matrix.json
            artifacts/contract-gate-result.json
            artifacts/contract-summary.txt
          if-no-files-found: error

  android:
    name: Android unit tests, lint and debug APK
    runs-on: ubuntu-24.04
    steps:
      - uses: actions/checkout@d23441a48e516b6c34aea4fa41551a30e30af803 # v6.1.0
        with:
          fetch-depth: 0
          persist-credentials: false
      - name: Set up JDK 21
        uses: actions/setup-java@b6effb05e454b25005698d916606bdc6ffcbf961 # v5.7.0
        with:
          distribution: temurin
          java-version: "21"
      - name: Set up Android SDK
        uses: android-actions/setup-android@9fc6c4e9069bf8d3d10b2204b1fb8f6ef7065407 # v3.2.2
        with:
          packages: "platforms;android-35 build-tools;35.0.0 platform-tools"
      - name: Preflight mavenLocal Aether SDK dependency
        id: preflight
        run: |
          set +e
          python3 -I -B tools/check_h1_preflight.py --sdk-dir "$HOME/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4" --allowlist .github/scripts/contract-external-blockers.json --base-allowlist "$RUNNER_TEMP/gate/base-allowlist.json" --base-state "$RUNNER_TEMP/gate/base-state.txt" --status-out artifacts/h1-preflight-status.json --github-output "$GITHUB_OUTPUT"
          code=$?
          set -e
          echo "exit_code=$code" >> "$GITHUB_OUTPUT"
          exit "$code"
      - name: Run Gradle unit tests, lint and assembleDebug
        id: gradle
        working-directory: apps/agent-workbench
        run: |
          set +e
          bash ./gradlew :spatial-core:test :spatial-agent-core:test :spatial-acp:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon --console=plain
          code=$?
          set -e
          echo "exit_code=$code" >> "$GITHUB_OUTPUT"
          exit "$code"
      - name: Assert expected APK and verification reports
        run: |
          set -euo pipefail
          test -s apps/agent-workbench/app/build/outputs/apk/debug/app-debug.apk
          test -s apps/agent-workbench/app/build/reports/tests/testDebugUnitTest/index.html
          test -s apps/agent-workbench/app/build/reports/lint-results-debug.html
          test -s apps/agent-workbench/app/build/reports/lint-results-debug.txt
          test -s apps/agent-workbench/app/build/reports/lint-results-debug.xml
          test -s packages/spatial-core/build/reports/tests/test/index.html
          test -s packages/spatial-agent-core/build/reports/tests/test/index.html
          test -s packages/spatial-acp/build/reports/tests/test/index.html
      - name: Write Android CI summary
        if: always()
        run: |
          echo "- Head SHA: \\`$HEAD_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "- Merge SHA: \\`$MERGE_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          echo "- Base SHA: \\`$BASE_SHA\\`" >> "$GITHUB_STEP_SUMMARY"
          sha256sum app-debug.apk >> "$GITHUB_STEP_SUMMARY"
          echo "head_sha=$HEAD_SHA merge_sha=$MERGE_SHA base_sha=$BASE_SHA exit_code=$code" > artifacts/build-summary.txt
      - name: Upload debug APK
        if: always() && steps.preflight.outputs.preflight_status == 'ready'
        uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2
        with:
          name: android-apk-${{ env.HEAD_SHA }}-${{ env.MERGE_SHA }}-${{ env.BASE_SHA }}-${{ github.run_id }}
          path: apps/agent-workbench/app/build/outputs/apk/debug/app-debug.apk
          if-no-files-found: error
      - name: Assert H1 preflight and build summary are non-empty
        if: always()
        run: |
          set -euo pipefail
          test -s artifacts/h1-preflight-status.json
          test -s artifacts/build-summary.txt
      - name: Upload Android build summary and H1 preflight status
        if: always()
        uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7.0.2
        with:
          name: android-summary-${{ env.HEAD_SHA }}-${{ env.MERGE_SHA }}-${{ env.BASE_SHA }}-${{ github.run_id }}
          path: |
            artifacts/build-summary.txt
            artifacts/h1-preflight-status.json
          if-no-files-found: error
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

    def write(self, relative, text):
        path = self.root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    def status(self, report, item_id):
        return next(item for item in report.items if item["id"] == item_id)

    def test_all_baselines_pass_and_report_17_checks(self):
        report = build_report(self.root)
        self.assertTrue(report.ok, report.errors())
        self.assertEqual(len(report.items), 17)
        self.assertEqual(
            self.status(report, "contract.acp.commands")["count"], ACP_COMMAND_COUNT
        )
        self.assertEqual(
            self.status(report, "contract.gradle.aetherSdk")["version"],
            AETHER_SDK_VERSION,
        )
        for item_id in (
            "contract.a2a.baselineVersion",
            "contract.tunnel.alpn",
            "contract.gateway.loopback",
        ):
            self.assertEqual(self.status(report, item_id)["status"], "ok")

    def test_version_and_contract_drift_are_reported(self):
        self.write(
            "apps/agent-workbench/gradle/libs.versions.toml",
            VERSION_CATALOG_TEXT.replace(AETHER_SDK_VERSION, "0.6.2"),
        )
        self.write(
            "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
            acp_source(
                [name for name in ACP_COMMANDS if name != "a2a.send_task"],
                protocol="spatial-acp/2.0",
            ),
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(
                [method for method in A2A_METHODS if method != "tasks/cancel"],
                direct_acp=False,
            ),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialMcpClient.kt",
            mcp_source([method for method in MCP_METHODS if method != "tools/call"], "2025-03-26"),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source(bridge=False),
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id, expected in (
            ("contract.gradle.aetherSdk", "drift"),
            ("contract.acp.protocol", "drift"),
            ("contract.acp.commands", "drift"),
            ("contract.a2a.jsonRpcMethods", "drift"),
            ("contract.a2a.directAcp", "missing"),
            ("contract.mcp.methods", "missing"),
            ("contract.mcp.protocolVersion", "drift"),
            ("contract.agentHub.acpBridge", "missing"),
        ):
            with self.subTest(item=item_id):
                self.assertEqual(self.status(report, item_id)["status"], expected)

    def test_missing_baseline_constants_are_not_reported_as_passed(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source(alpn=None, gateway=None),
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id in (
            "contract.a2a.baselineVersion",
            "contract.tunnel.alpn",
            "contract.gateway.loopback",
        ):
            with self.subTest(item=item_id):
                self.assertEqual(self.status(report, item_id)["status"], "missing")
        self.assertIn("0.3.0", "\n".join(report.errors()))
        self.assertIn(TUNNEL_ALPN, "\n".join(report.errors()))
        self.assertIn(GATEWAY_ADDRESS, "\n".join(report.errors()))

    def test_constant_drift_with_unused_file_injection_still_fails(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline="0.2.9"),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source(alpn="aether-tunnel/0", gateway="127.0.0.1:17861"),
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/UnusedDecoy.kt",
            f'const val A2A_BASELINE = "{A2A_BASELINE}"\n'
            f'const val TUNNEL_ALPN = "{TUNNEL_ALPN}"\n'
            f'const val GATEWAY_ADDRESS = "{GATEWAY_ADDRESS}"\n',
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/UnusedDecoy.kt",
            f'const val TUNNEL_ALPN = "{TUNNEL_ALPN}"\n'
            f'const val GATEWAY_ADDRESS = "{GATEWAY_ADDRESS}"\n',
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id, actual in (
            ("contract.a2a.baselineVersion", "0.2.9"),
            ("contract.tunnel.alpn", "aether-tunnel/0"),
            ("contract.gateway.loopback", "127.0.0.1:17861"),
        ):
            with self.subTest(item=item_id):
                item = self.status(report, item_id)
                self.assertEqual(item["status"], "drift")
                self.assertEqual(item["actual"], actual)

    def test_comment_and_string_decoys_do_not_satisfy_contracts(self):
        self.write(
            "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
            '// register(name = "decoy")\n'
            '/* put("protocol", "decoy") */\n'
            + acp_source(ACP_COMMANDS, bridge_style="comment"),
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            '// tasks/cancel message/send\n'
            '// const val A2A_BASELINE = "0.3.0"\n'
            + a2a_source([], baseline=None),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            '// const val TUNNEL_ALPN = "aether-tunnel/1"\n'
            + agent_hub_source(alpn=None, gateway=None, bridge_style="comment"),
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        self.assertEqual(self.status(report, "contract.acp.commands")["status"], "ok")
        self.assertEqual(self.status(report, "contract.a2a.jsonRpcMethods")["status"], "missing")
        self.assertEqual(self.status(report, "contract.agentHub.acpBridge")["status"], "missing")
        self.assertEqual(self.status(report, "contract.tunnel.alpn")["status"], "missing")
        self.assertEqual(self.status(report, "contract.gateway.loopback")["status"], "missing")
        self.assertEqual(self.status(report, "contract.a2a.baselineVersion")["status"], "missing")

    def test_string_decoys_do_not_satisfy_bridge_or_constants(self):
        self.write(
            "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
            acp_source(ACP_COMMANDS, bridge_style="string"),
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            'val decoy = "const val TUNNEL_ALPN = \\"aether-tunnel/1\\""\n'
            + agent_hub_source(alpn=None, gateway=None, bridge_style="string"),
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        self.assertEqual(self.status(report, "contract.agentHub.acpBridge")["status"], "missing")
        self.assertEqual(self.status(report, "contract.tunnel.alpn")["status"], "missing")
        self.assertEqual(self.status(report, "contract.gateway.loopback")["status"], "missing")

    def test_same_file_class_and_function_decoys_do_not_satisfy_constants(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None)
            + '\nclass UnusedDecoy {\n    const val A2A_BASELINE = "0.3.0"\n}\n'
            + '\nfun unusedDecoy() {\n    const val A2A_BASELINE = "0.3.0"\n}\n',
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source(alpn=None, gateway=None)
            + '\nclass UnusedDecoy {\n'
            '    const val TUNNEL_ALPN = "aether-tunnel/1"\n'
            '    const val GATEWAY_ADDRESS = "127.0.0.1:17860"\n'
            '}\n'
            + '\nfun unusedDecoy() {\n'
            '    const val TUNNEL_ALPN = "aether-tunnel/1"\n'
            '    const val GATEWAY_ADDRESS = "127.0.0.1:17860"\n'
            '}\n',
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id in (
            "contract.a2a.baselineVersion",
            "contract.tunnel.alpn",
            "contract.gateway.loopback",
        ):
            with self.subTest(item=item_id):
                self.assertEqual(self.status(report, item_id)["status"], "missing")

    def test_anonymous_object_and_unrelated_companion_decoys_are_rejected(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None)
            + '\nval anonymous = object { const val A2A_BASELINE = "0.3.0" }\n'
            + '\nclass UnusedDecoy { companion object { const val A2A_BASELINE = "0.3.0" } }\n',
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source(alpn=None, gateway=None)
            + '\nval anonymous = object {\n'
            '    const val TUNNEL_ALPN = "aether-tunnel/1"\n'
            '    const val GATEWAY_ADDRESS = "127.0.0.1:17860"\n'
            '}\n'
            + '\nclass UnusedDecoy { companion object {\n'
            '    const val TUNNEL_ALPN = "aether-tunnel/1"\n'
            '    const val GATEWAY_ADDRESS = "127.0.0.1:17860"\n'
            '} }\n',
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id in (
            "contract.a2a.baselineVersion",
            "contract.tunnel.alpn",
            "contract.gateway.loopback",
        ):
            with self.subTest(item=item_id):
                self.assertEqual(self.status(report, item_id)["status"], "missing")

    def test_dead_imports_and_missing_public_overrides_are_rejected(self):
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
        report = build_report(self.root)
        self.assertEqual(
            self.status(report, "contract.agentHub.sdkDeclarations")["status"], "missing"
        )
        self.assertEqual(self.status(report, "contract.agentHub.acpBridge")["status"], "missing")

        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source(override_style="comment"),
        )
        report = build_report(self.root)
        self.assertEqual(self.status(report, "contract.agentHub.acpBridge")["status"], "missing")
        self.assertIn(
            "discoverRemoteAgents->discoverRemoteAgentsBlocking()",
            self.status(report, "contract.agentHub.acpBridge")["missing"],
        )

    def test_workflow_action_pins_and_error_swallowing_are_rejected(self):
        variants = {
            "unpinned_main": workflow_source().replace(
                "actions/checkout@d23441a48e516b6c34aea4fa41551a30e30af803 # v6.1.0",
                "actions/checkout@main",
                1,
            ),
            "unpinned_tag": workflow_source().replace(
                "actions/setup-java@b6effb05e454b25005698d916606bdc6ffcbf961 # v5.7.0",
                "actions/setup-java@v5",
                1,
            ),
            "or_colon": workflow_source().replace(
                "exit \"$code\"",
                "exit \"$code\" || :",
                1,
            ),
            "or_true": workflow_source().replace(
                "bash ./gradlew :spatial-core:test",
                "bash ./gradlew :spatial-core:test || true",
                1,
            ),
            "semicolon_true": workflow_source().replace(
                "python3 -I -B tools/check_contract_matrix.py --json > contract-matrix.json",
                "python3 -I -B tools/check_contract_matrix.py --json > contract-matrix.json; true",
                1,
            ),
            "semicolon_colon": workflow_source().replace(
                "python3 -I -B tools/check_contract_matrix.py --json > contract-matrix.json",
                "python3 -I -B tools/check_contract_matrix.py --json > contract-matrix.json; :",
                1,
            ),
            "or_exit_zero": workflow_source().replace(
                "exit \"$code\"",
                "exit \"$code\" || exit 0",
                1,
            ),
            "semicolon_exit_zero": workflow_source().replace(
                "exit \"$code\"",
                "exit \"$code\"; exit 0",
                1,
            ),
            "capture_after_other_command": workflow_source().replace(
                "          python3 -I -B tools/check_contract_matrix.py --json > contract-matrix.json\n"
                "          code=$?",
                "          python3 -I -B tools/check_contract_matrix.py --json > contract-matrix.json\n"
                "          echo injected\n"
                "          code=$?",
                1,
            ),
            "missing_set_e_restore": workflow_source().replace(
                "          code=$?\n"
                "          set -e",
                "          code=$?",
                1,
            ),
            "status_reassigned_before_exit": workflow_source().replace(
                '          echo "exit_code=$code" >> "$GITHUB_OUTPUT"',
                '          echo "exit_code=$code" >> "$GITHUB_OUTPUT"\n'
                "          code=0",
                1,
            ),
            "extra_command_before_exit": workflow_source().replace(
                '          echo "exit_code=$code" >> "$GITHUB_OUTPUT"',
                '          echo "exit_code=$code" >> "$GITHUB_OUTPUT"\n'
                "          true",
                1,
            ),
            "extra_job_unpinned": workflow_source().replace(
                "\n  android:\n",
                "\n  extra:\n    runs-on: ubuntu-24.04\n    steps:\n"
                "      - uses: actions/checkout@main\n\n  android:\n",
                1,
            ),
            "extra_job_continue_on_error": workflow_source().replace(
                "\n  android:\n",
                "\n  extra:\n    runs-on: ubuntu-24.04\n"
                "    continue-on-error: true\n    steps: []\n\n  android:\n",
                1,
            ),
            "missing_contract_json_assertion": workflow_source().replace(
                "      - name: Assert contract matrix report is non-empty\n"
                "        if: always()\n"
                "        run: |\n"
                "          set -euo pipefail\n"
                "          test -s artifacts/contract-matrix.json\n",
                "",
                1,
            ),
            "contract_upload_omits_json": workflow_source().replace(
                "          path: artifacts/contract-matrix.json\n",
                "          path: artifacts/contract-summary.txt\n",
                1,
            ),
            "step_continue_on_error": workflow_source().replace(
                "      - name: Run Gradle unit tests, lint and assembleDebug",
                "      - name: Run Gradle unit tests, lint and assembleDebug\n"
                "        continue-on-error: true",
                1,
            ),
            "job_continue_on_error": workflow_source().replace(
                "  android:\n    name:",
                "  android:\n    continue-on-error: true\n    name:",
                1,
            ),
            "direct_gradlew": workflow_source().replace(
                "bash ./gradlew",
                "./gradlew",
                1,
            ),
            "echo_gradlew": workflow_source().replace(
                "bash ./gradlew :spatial-core:test",
                "echo bash ./gradlew :spatial-core:test",
                1,
            ),
            "artifact_warn": workflow_source().replace(
                "          if-no-files-found: error",
                "          if-no-files-found: warn",
                1,
            ),
            "missing_apk_assertion": workflow_source().replace(
                "          test -s apps/agent-workbench/app/build/outputs/apk/debug/app-debug.apk\n",
                "",
                1,
            ),
            "missing_jdk21": workflow_source().replace(
                'java-version: "21"',
                'java-version: "17"',
                1,
            ),
            "missing_preflight": workflow_source().replace(
                "      - name: Preflight mavenLocal Aether SDK dependency\n"
                "        run: |\n"
                "          set -euo pipefail\n"
                '          sdk_dir="$HOME/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4"\n'
                '          if [[ ! -d "$sdk_dir" ]]; then\n'
                '            echo "::error::com.aetherdesk:aether-client-sdk:0.8.4 is not available in mavenLocal."\n'
                "            exit 1\n"
                "          fi\n"
                '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
                '            echo "::error::Missing POM aether-client-sdk-0.8.4.pom."\n'
                "            exit 1\n"
                "          fi\n"
                '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.aar" && ! -f "$sdk_dir/aether-client-sdk-0.8.4.jar" ]]; then\n'
                '            echo "::error::Missing AAR/JAR aether-client-sdk-0.8.4.aar or .jar."\n'
                "            exit 1\n"
                "          fi\n",
                "",
                1,
            ),
        }
        for name, text in variants.items():
            with self.subTest(case=name):
                self.assertNotEqual(text, workflow_source())
                self.write(".github/workflows/android.yml", text)
                report = build_report(self.root)
                self.assertFalse(report.ok, name)
                self.assertEqual(
                    self.status(report, "contract.android.workflow")["status"],
                    "drift",
                    name,
                )

    def test_workflow_bypass_variants_are_rejected_with_specific_errors(self):
        gradle_line = (
            "          bash ./gradlew :spatial-core:test :spatial-agent-core:test "
            ":spatial-acp:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug "
            "--no-daemon --console=plain\n"
        )
        preflight_body = (
            "          set -euo pipefail\n"
            '          sdk_dir="$HOME/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4"\n'
            '          if [[ ! -d "$sdk_dir" ]]; then\n'
            '            echo "::error::com.aetherdesk:aether-client-sdk:0.8.4 is not available in mavenLocal."\n'
            "            exit 1\n"
            "          fi\n"
            '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
            '            echo "::error::Missing POM aether-client-sdk-0.8.4.pom."\n'
            "            exit 1\n"
            "          fi\n"
            '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.aar" && ! -f "$sdk_dir/aether-client-sdk-0.8.4.jar" ]]; then\n'
            '            echo "::error::Missing AAR/JAR aether-client-sdk-0.8.4.aar or .jar."\n'
            "            exit 1\n"
            "          fi\n"
        )
        variants = (
            (
                "gradle_or_echo",
                workflow_source().replace(
                    gradle_line,
                    gradle_line.rstrip("\n") + " || echo ignored\n",
                    1,
                ),
                "failure swallowing is forbidden: || echo/printf",
            ),
            (
                "gradle_or_bin_true",
                workflow_source().replace(
                    gradle_line,
                    gradle_line.rstrip("\n") + " || /bin/true\n",
                    1,
                ),
                "failure swallowing is forbidden: || true",
            ),
            (
                "contract_or_subshell_exit",
                workflow_source().replace(
                    "          python3 -I -B tools/check_contract_matrix.py --json > contract-matrix.json\n",
                    "          python3 -I -B tools/check_contract_matrix.py --json > contract-matrix.json || (exit 0)\n",
                    1,
                ),
                "failure swallowing is forbidden: || exit 0",
            ),
            (
                "assertion_or_echo",
                workflow_source().replace(
                    "          test -s apps/agent-workbench/app/build/outputs/apk/debug/app-debug.apk\n",
                    "          test -s apps/agent-workbench/app/build/outputs/apk/debug/app-debug.apk || echo missing\n",
                    1,
                ),
                "failure swallowing is forbidden: || echo/printf",
            ),
            (
                "command_before_set_plus_e",
                workflow_source().replace(
                    "          set +e\n          bash ./gradlew",
                    "          true; set +e\n          bash ./gradlew",
                    1,
                ),
                "disallowed errexit disable",
            ),
            (
                "set_plus_euo_pipefail",
                workflow_source().replace(
                    "          set +e\n          bash ./gradlew",
                    "          set +euo pipefail\n          bash ./gradlew",
                    1,
                ),
                "disallowed errexit disable",
            ),
            (
                "gradle_step_if_false",
                workflow_source().replace(
                    "      - name: Run Gradle unit tests, lint and assembleDebug\n        id: gradle\n",
                    "      - name: Run Gradle unit tests, lint and assembleDebug\n"
                    "        if: false\n        id: gradle\n",
                    1,
                ),
                "must not be disabled with if",
            ),
            (
                "commented_contract_assertion",
                workflow_source().replace(
                    "          test -s artifacts/contract-matrix.json\n",
                    "          # test -s artifacts/contract-matrix.json\n",
                    1,
                ),
                "contract matrix report must be asserted non-empty before upload",
            ),
            (
                "gradle_tasks_only_in_comment",
                workflow_source().replace(
                    gradle_line,
                    "          bash ./gradlew help # :spatial-core:test :spatial-agent-core:test "
                    ":spatial-acp:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug "
                    "--no-daemon --console=plain\n",
                    1,
                ),
                "missing Gradle task/flag: :spatial-core:test",
            ),
            (
                "dead_preflight_branch",
                workflow_source().replace(
                    preflight_body,
                    "          if false; then exit 1; fi "
                    "# .m2/repository/com/aetherdesk/aether-client-sdk/0.8.4\n",
                    1,
                ),
                "dead shell branch is forbidden",
            ),
            (
                "extra_job_swallows_failure",
                workflow_source().replace(
                    "\n  android:\n",
                    "\n  extra:\n    runs-on: ubuntu-24.04\n    steps:\n"
                    "      - name: Extra\n        run: |\n          false || true\n\n  android:\n",
                    1,
                ),
                "failure swallowing is forbidden: || true",
            ),
        )
        for name, text, expected in variants:
            with self.subTest(case=name):
                self.assertNotEqual(text, workflow_source(), name)
                self.write(".github/workflows/android.yml", text)
                report = build_report(self.root)
                item = self.status(report, "contract.android.workflow")
                self.assertEqual(item["status"], "drift", name)
                self.assertTrue(
                    any(expected in problem for problem in item["problems"]),
                    f"{name}: expected {expected!r} in {item['problems']!r}",
                )
                self.assertFalse(report.ok, name)

    def test_unreferenced_private_constants_are_rejected(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None) + f'\nprivate const val A2A_BASELINE = "{A2A_BASELINE}"\n',
        )
        hub = agent_hub_source(alpn=None, gateway=None).replace(
            "object SpatialAgentCoordinator {\n",
            "object SpatialAgentCoordinator {\n"
            f'    private const val TUNNEL_ALPN = "{TUNNEL_ALPN}"\n'
            f'    private const val GATEWAY_ADDRESS = "{GATEWAY_ADDRESS}"\n',
            1,
        )
        self.assertIn("private const val TUNNEL_ALPN", hub)
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            hub,
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id in (
            "contract.a2a.baselineVersion",
            "contract.tunnel.alpn",
            "contract.gateway.loopback",
        ):
            with self.subTest(item=item_id):
                self.assertEqual(self.status(report, item_id)["status"], "missing")

    def test_companion_object_and_qualified_type_constants_are_accepted(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None)
            + "\nclass PiAgentConfig {\n"
            "    companion object {\n"
            f'        const val A2A_BASELINE: kotlin.String = "{A2A_BASELINE}"\n'
            "        val advertisedBaseline = A2A_BASELINE\n"
            "    }\n"
            "}\n",
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source(alpn=None, gateway=None).replace(
                "object SpatialAgentCoordinator {\n",
                "object SpatialAgentCoordinator {\n"
                f'    private const val TUNNEL_ALPN: kotlin.String = "{TUNNEL_ALPN}"\n'
                f'    private const val GATEWAY_ADDRESS = "{GATEWAY_ADDRESS}"\n'
                "    val advertisedAlpn = TUNNEL_ALPN\n"
                "    val advertisedGateway = GATEWAY_ADDRESS\n",
                1,
            ),
        )
        report = build_report(self.root)
        for item_id, expected in (
            ("contract.a2a.baselineVersion", A2A_BASELINE),
            ("contract.tunnel.alpn", TUNNEL_ALPN),
            ("contract.gateway.loopback", GATEWAY_ADDRESS),
        ):
            with self.subTest(item=item_id):
                item = self.status(report, item_id)
                self.assertEqual(item["status"], "ok", item["detail"])
                self.assertEqual(item["value"], expected)
        self.assertTrue(report.ok, report.errors())

    def test_dead_branch_bridge_evidence_is_rejected(self):
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            agent_hub_source(bridge_style="dead"),
        )
        report = build_report(self.root)
        item = self.status(report, "contract.agentHub.acpBridge")
        self.assertEqual(item["status"], "missing")
        self.assertIn(
            "discoverRemoteAgentsBlocking:AetherStreamBridge.client(",
            item["missing"],
        )
        self.assertIn(
            "sendRemoteA2aTaskBlocking:callRemoteAgentRpc(",
            item["missing"],
        )
        self.assertIn(
            "queryOrCancelRemoteTaskBlocking:put(method, tasks/get/tasks/cancel)",
            item["missing"],
        )
        self.assertFalse(report.ok)

    def test_compound_constant_false_conditions_are_rejected(self):
        source = agent_hub_source(bridge_style="dead")
        conditions = {
            "false_and_true": "if (false && true) {",
            "false_or_false": "if (false || false) {",
            "not_true_and_true": "if (!true && true) {",
            "parenthesised_false": "if ((false)) {",
            "literal_comparison": "if (1 == 2) {",
            "string_comparison": 'if ("a" != "a") {',
            "bool_equality": "if (true == false) {",
            "bool_equality_reversed": "if (false == true) {",
            "bool_inequality": "if (true != true) {",
            "negated_bool_equality": "if (!(true == true)) {",
            "parenthesised_bool_equality": "if ((true) == false) {",
            "parenthesised_both_sides": "if ((true) == (false)) {",
            "right_parenthesised": "if (true == (false)) {",
            "chained_equality": "if (true == true == false) {",
            "parenthesised_chained_equality": "if ((true == true) == false) {",
            "parenthesised_conjunction": "if ((true && true) == false) {",
            "infix_and": "if (true and false) {",
            "infix_or_eq_false": "if (true or false == false) {",
            "eq_infix_or_false": "if (false == true or true) {",
            "infix_xor": "if (true xor true) {",
            "equals_call": "if (true.equals(false)) {",
            "not_call": "if (true.not()) {",
            "parenthesised_equals_call": "if ((true).equals(false)) {",
            "nested_parenthesised_negation": "if (!((true == true))) {",
            "negated_or": "if (!(true || false)) {",
        }
        for name, condition in conditions.items():
            with self.subTest(case=name):
                text = source.replace("if (false) {", condition)
                self.assertNotEqual(text, source, name)
                self.write(
                    "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
                    "platform/SpatialAgentCoordinator.kt",
                    text,
                )
                report = build_report(self.root)
                item = self.status(report, "contract.agentHub.acpBridge")
                self.assertEqual(item["status"], "missing", name)
                self.assertIn(
                    "discoverRemoteAgentsBlocking:AetherStreamBridge.client(",
                    item["missing"],
                )
                self.assertIn(
                    "sendRemoteA2aTaskBlocking:callRemoteAgentRpc(",
                    item["missing"],
                )
                self.assertIn(
                    "queryOrCancelRemoteTaskBlocking:put(method, tasks/get/tasks/cancel)",
                    item["missing"],
                )
                self.assertFalse(report.ok, name)

    def test_constant_true_conditions_keep_bridge_evidence(self):
        for condition in (
            "if (true) {",
            "if (true && true) {",
            "if (true == true) {",
            "if (false != true) {",
            "if (!(false == true)) {",
            "if ((true) == true) {",
            "if ((true == true) == true) {",
            "if ((true && true) == true) {",
            "if (true and true) {",
            "if (true xor false) {",
            "if (true or false) {",
            "if (true.equals(true)) {",
            "if (false.not()) {",
            "if (!(false || false)) {",
        ):
            with self.subTest(condition=condition):
                self.write(
                    "apps/agent-workbench/app/src/main/java/com/spatialworkbench/"
                    "agentworkbench/platform/SpatialAgentCoordinator.kt",
                    agent_hub_source(bridge_style="dead").replace(
                        "if (false) {", condition
                    ),
                )
                report = build_report(self.root)
                self.assertEqual(
                    self.status(report, "contract.agentHub.acpBridge")["status"], "ok"
                )

    def test_unused_non_private_constants_are_rejected(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None)
            + f'\nconst val A2A_BASELINE = "{A2A_BASELINE}"\n',
        )
        hub = agent_hub_source(alpn=None, gateway=None).replace(
            "object SpatialAgentCoordinator {\n",
            "object SpatialAgentCoordinator {\n"
            f'    const val TUNNEL_ALPN = "{TUNNEL_ALPN}"\n'
            f'    internal const val GATEWAY_ADDRESS = "{GATEWAY_ADDRESS}"\n',
            1,
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            hub,
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id in (
            "contract.a2a.baselineVersion",
            "contract.tunnel.alpn",
            "contract.gateway.loopback",
        ):
            with self.subTest(item=item_id):
                self.assertEqual(self.status(report, item_id)["status"], "missing")

    def test_decoy_function_references_do_not_satisfy_constants(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None)
            + f'\nprivate const val A2A_BASELINE = "{A2A_BASELINE}"\n'
            + "\nprivate fun decoyBaselineUse(): String = A2A_BASELINE\n",
        )
        hub = agent_hub_source(alpn=None, gateway=None).replace(
            "object SpatialAgentCoordinator {\n",
            "object SpatialAgentCoordinator {\n"
            f'    private const val TUNNEL_ALPN = "{TUNNEL_ALPN}"\n'
            f'    private const val GATEWAY_ADDRESS = "{GATEWAY_ADDRESS}"\n'
            "    private fun decoyAlpnUse(): String = TUNNEL_ALPN\n"
            "    private fun decoyGatewayUse(): String = GATEWAY_ADDRESS\n",
            1,
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            hub,
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id in (
            "contract.a2a.baselineVersion",
            "contract.tunnel.alpn",
            "contract.gateway.loopback",
        ):
            with self.subTest(item=item_id):
                self.assertEqual(self.status(report, item_id)["status"], "missing")

    def test_reachable_private_references_satisfy_constants(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None)
            + f'\nprivate const val A2A_BASELINE = "{A2A_BASELINE}"\n'
            + "\nprivate fun baselineHeader(): String = A2A_BASELINE\n"
            + "\nfun advertisedBaseline(): String = baselineHeader()\n",
        )
        hub = agent_hub_source(alpn=None, gateway=None).replace(
            "object SpatialAgentCoordinator {\n",
            "object SpatialAgentCoordinator {\n"
            f'    private const val TUNNEL_ALPN = "{TUNNEL_ALPN}"\n'
            f'    private const val GATEWAY_ADDRESS = "{GATEWAY_ADDRESS}"\n'
            "    private fun advertisedAlpn(): String = TUNNEL_ALPN\n"
            "    private fun advertisedGateway(): String = GATEWAY_ADDRESS\n"
            "    fun advertise(): String = advertisedAlpn() + advertisedGateway()\n",
            1,
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            hub,
        )
        report = build_report(self.root)
        for item_id in (
            "contract.a2a.baselineVersion",
            "contract.tunnel.alpn",
            "contract.gateway.loopback",
        ):
            with self.subTest(item=item_id):
                item = self.status(report, item_id)
                self.assertEqual(item["status"], "ok", item["detail"])
        self.assertTrue(report.ok, report.errors())

    def test_preflight_without_dependency_test_is_rejected(self):
        preflight_body = (
            "          set -euo pipefail\n"
            '          sdk_dir="$HOME/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4"\n'
            '          if [[ ! -d "$sdk_dir" ]]; then\n'
            '            echo "::error::com.aetherdesk:aether-client-sdk:0.8.4 is not available in mavenLocal."\n'
            "            exit 1\n"
            "          fi\n"
            '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
            '            echo "::error::Missing POM aether-client-sdk-0.8.4.pom."\n'
            "            exit 1\n"
            "          fi\n"
            '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.aar" && ! -f "$sdk_dir/aether-client-sdk-0.8.4.jar" ]]; then\n'
            '            echo "::error::Missing AAR/JAR aether-client-sdk-0.8.4.aar or .jar."\n'
            "            exit 1\n"
            "          fi\n"
        )
        variants = (
            (
                "never_triggering",
                "          set -euo pipefail\n"
                '          echo "looking at .m2/repository/com/aetherdesk/aether-client-sdk/0.8.4"\n'
                '          if [ "${RUNNER_OS:-Linux}" = "Windows" ]; then\n'
                "            exit 1\n"
                "          fi\n",
            ),
            (
                "unconditional_exit",
                "          set -euo pipefail\n"
                '          echo "checking .m2/repository/com/aetherdesk/aether-client-sdk/0.8.4"\n'
                "          exit 1\n",
            ),
            (
                "success_branch_exit",
                "          set -euo pipefail\n"
                '          sdk_dir="$HOME/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4"\n'
                '          if [[ -d "$sdk_dir" ]]; then\n'
                "            exit 1\n"
                "          fi\n",
            ),
        )
        for name, body in variants:
            with self.subTest(case=name):
                text = workflow_source().replace(preflight_body, body, 1)
                self.assertNotEqual(text, workflow_source(), name)
                self.write(".github/workflows/android.yml", text)
                report = build_report(self.root)
                item = self.status(report, "contract.android.workflow")
                self.assertEqual(item["status"], "drift", name)
                self.assertTrue(
                    any(
                        "must exit 1 on a failed dependency existence test" in problem
                        for problem in item["problems"]
                    ),
                    f"{name}: expected preflight structure problem in {item['problems']!r}",
                )
                self.assertFalse(report.ok, name)

    def test_step_shell_override_is_rejected(self):
        text = workflow_source().replace(
            "      - name: Assert expected APK and verification reports\n        run: |\n",
            "      - name: Assert expected APK and verification reports\n"
            "        shell: bash -c\n"
            "        run: |\n",
            1,
        )
        self.assertNotEqual(text, workflow_source())
        self.write(".github/workflows/android.yml", text)
        report = build_report(self.root)
        item = self.status(report, "contract.android.workflow")
        self.assertEqual(item["status"], "drift")
        self.assertTrue(
            any("shell override must keep errexit" in problem for problem in item["problems"]),
            item["problems"],
        )
        self.assertFalse(report.ok)

    def test_predefined_bash_shell_override_is_accepted(self):
        text = workflow_source().replace(
            "      - name: Assert expected APK and verification reports\n        run: |\n",
            "      - name: Assert expected APK and verification reports\n"
            "        shell: bash\n"
            "        run: |\n",
            1,
        )
        self.assertNotEqual(text, workflow_source())
        self.write(".github/workflows/android.yml", text)
        report = build_report(self.root)
        self.assertEqual(
            self.status(report, "contract.android.workflow")["status"], "ok"
        )

    def test_multihop_private_decoy_references_are_rejected(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None)
            + f'\nprivate const val A2A_BASELINE = "{A2A_BASELINE}"\n'
            + "\nprivate fun decoyBaselineA(): String = decoyBaselineB()\n"
            + "\nprivate fun decoyBaselineB(): String = A2A_BASELINE\n",
        )
        hub = agent_hub_source(alpn=None, gateway=None).replace(
            "object SpatialAgentCoordinator {\n",
            "object SpatialAgentCoordinator {\n"
            f'    private const val TUNNEL_ALPN = "{TUNNEL_ALPN}"\n'
            f'    private const val GATEWAY_ADDRESS = "{GATEWAY_ADDRESS}"\n'
            "    private fun decoyAlpnA(): String = decoyAlpnB()\n"
            "    private fun decoyAlpnB(): String = TUNNEL_ALPN + GATEWAY_ADDRESS\n",
            1,
        )
        self.assertIn("interface SpatialUiBridge {", hub)
        self.assertIn(
            "fun openOrCloseWindow(windowKey: String, open: Boolean): AcpActionOutcome",
            hub,
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            hub,
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id, symbol in (
            ("contract.a2a.baselineVersion", "A2A_BASELINE"),
            ("contract.tunnel.alpn", "TUNNEL_ALPN"),
            ("contract.gateway.loopback", "GATEWAY_ADDRESS"),
        ):
            with self.subTest(item=item_id):
                item = self.status(report, item_id)
                self.assertEqual(item["status"], "missing")
                self.assertIn(symbol, item["detail"])

    def test_unused_private_property_references_do_not_satisfy_constants(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None)
            + f'\nprivate const val A2A_BASELINE = "{A2A_BASELINE}"\n'
            + "\nprivate val advertisedBaseline = A2A_BASELINE\n",
        )
        hub = agent_hub_source(alpn=None, gateway=None).replace(
            "object SpatialAgentCoordinator {\n",
            "object SpatialAgentCoordinator {\n"
            f'    private const val TUNNEL_ALPN = "{TUNNEL_ALPN}"\n'
            f'    private const val GATEWAY_ADDRESS = "{GATEWAY_ADDRESS}"\n'
            "    private val advertisedAlpn = TUNNEL_ALPN\n"
            "    private val advertisedGateway = GATEWAY_ADDRESS\n",
            1,
        )
        self.write(
            "apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/"
            "platform/SpatialAgentCoordinator.kt",
            hub,
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        for item_id, symbol in (
            ("contract.a2a.baselineVersion", "A2A_BASELINE"),
            ("contract.tunnel.alpn", "TUNNEL_ALPN"),
            ("contract.gateway.loopback", "GATEWAY_ADDRESS"),
        ):
            with self.subTest(item=item_id):
                item = self.status(report, item_id)
                self.assertEqual(item["status"], "missing")
                self.assertIn(symbol, item["detail"])

    def test_defaults_run_shell_override_is_rejected(self):
        cases = (
            (
                "workflow_sh",
                workflow_source().replace(
                    "permissions:\n  contents: read\n",
                    "permissions:\n  contents: read\n"
                    "defaults:\n  run:\n    shell: sh\n",
                    1,
                ),
            ),
            (
                "workflow_pwsh",
                workflow_source().replace(
                    "permissions:\n  contents: read\n",
                    "permissions:\n  contents: read\n"
                    "defaults:\n  run:\n    shell: pwsh\n",
                    1,
                ),
            ),
            (
                "job_sh",
                workflow_source().replace(
                    "  android:\n    name: Android unit tests, lint and debug APK\n"
                    "    runs-on: ubuntu-24.04\n",
                    "  android:\n    name: Android unit tests, lint and debug APK\n"
                    "    runs-on: ubuntu-24.04\n"
                    "    defaults:\n      run:\n        shell: sh\n",
                    1,
                ),
            ),
            (
                "job_pwsh",
                workflow_source().replace(
                    "  android:\n    name: Android unit tests, lint and debug APK\n"
                    "    runs-on: ubuntu-24.04\n",
                    "  android:\n    name: Android unit tests, lint and debug APK\n"
                    "    runs-on: ubuntu-24.04\n"
                    "    defaults:\n      run:\n        shell: pwsh\n",
                    1,
                ),
            ),
            (
                "workflow_padded_bash",
                workflow_source().replace(
                    "permissions:\n  contents: read\n",
                    "permissions:\n  contents: read\n"
                    "defaults:\n  run:\n    shell: \" bash \"\n",
                    1,
                ),
            ),
            (
                "job_padded_bash",
                workflow_source().replace(
                    "  android:\n    name: Android unit tests, lint and debug APK\n"
                    "    runs-on: ubuntu-24.04\n",
                    "  android:\n    name: Android unit tests, lint and debug APK\n"
                    "    runs-on: ubuntu-24.04\n"
                    "    defaults:\n      run:\n        shell: \" bash \"\n",
                    1,
                ),
            ),
        )
        for name, text in cases:
            with self.subTest(case=name):
                self.assertNotEqual(text, workflow_source(), name)
                self.write(".github/workflows/android.yml", text)
                report = build_report(self.root)
                item = self.status(report, "contract.android.workflow")
                self.assertEqual(item["status"], "drift", name)
                self.assertTrue(
                    any(
                        "defaults.run.shell must keep errexit" in problem
                        for problem in item["problems"]
                    ),
                    item["problems"],
                )
                self.assertFalse(report.ok, name)

    def test_predefined_bash_defaults_shell_is_accepted(self):
        text = workflow_source().replace(
            "permissions:\n  contents: read\n",
            "permissions:\n  contents: read\n"
            "defaults:\n  run:\n    shell: bash\n",
            1,
        ).replace(
            "  android:\n    name: Android unit tests, lint and debug APK\n"
            "    runs-on: ubuntu-24.04\n",
            "  android:\n    name: Android unit tests, lint and debug APK\n"
            "    runs-on: ubuntu-24.04\n"
            "    defaults:\n      run:\n        shell: bash\n",
            1,
        )
        self.assertNotEqual(text, workflow_source())
        self.write(".github/workflows/android.yml", text)
        report = build_report(self.root)
        self.assertEqual(
            self.status(report, "contract.android.workflow")["status"], "ok"
        )

    def test_preflight_must_check_exact_pinned_artifact_files(self):
        pom_line = '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
        archive_line = (
            '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.aar"'
            ' && ! -f "$sdk_dir/aether-client-sdk-0.8.4.jar" ]]; then\n'
        )
        cases = (
            (
                "wildcard_pom",
                pom_line,
                '          if ! compgen -G "$sdk_dir/*.pom" > /dev/null; then\n',
                "aether-client-sdk-0.8.4.pom",
            ),
            (
                "wildcard_archives",
                archive_line,
                '          if ! compgen -G "$sdk_dir/*.aar" > /dev/null'
                ' && ! compgen -G "$sdk_dir/*.jar" > /dev/null; then\n',
                "aether-client-sdk-0.8.4.aar",
            ),
            (
                "exact_name_only_in_echo",
                pom_line,
                '          echo "expected $sdk_dir/aether-client-sdk-0.8.4.pom"\n'
                '          if ! compgen -G "$sdk_dir/*.pom" > /dev/null; then\n',
                "aether-client-sdk-0.8.4.pom",
            ),
        )
        for name, old, new, expected in cases:
            with self.subTest(case=name):
                text = workflow_source().replace(old, new, 1)
                self.assertNotEqual(text, workflow_source(), name)
                self.write(".github/workflows/android.yml", text)
                report = build_report(self.root)
                item = self.status(report, "contract.android.workflow")
                self.assertEqual(item["status"], "drift", name)
                self.assertTrue(
                    any(
                        "must check exact pinned artifact files" in problem
                        and expected in problem
                        for problem in item["problems"]
                    ),
                    item["problems"],
                )
                self.assertFalse(report.ok, name)

    def test_preflight_pinned_artifact_checks_require_f_and_failure_exit(self):
        pom_line = '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
        pom_block = (
            '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
            '            echo "::error::Missing POM aether-client-sdk-0.8.4.pom."\n'
            "            exit 1\n"
            "          fi\n"
        )
        archive_line = (
            '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.aar"'
            ' && ! -f "$sdk_dir/aether-client-sdk-0.8.4.jar" ]]; then\n'
        )
        archive_block = (
            archive_line
            + '            echo "::error::Missing AAR/JAR aether-client-sdk-0.8.4.aar or .jar."\n'
            "            exit 1\n"
            "          fi\n"
        )
        self.assertIn(pom_block, workflow_source())
        self.assertIn(archive_block, workflow_source())
        cases = (
            (
                "directory_pom",
                pom_line,
                '          if [[ ! -d "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n',
            ),
            (
                "directory_archives",
                archive_line,
                '          if [[ ! -d "$sdk_dir/aether-client-sdk-0.8.4.aar"'
                ' && ! -d "$sdk_dir/aether-client-sdk-0.8.4.jar" ]]; then\n',
            ),
            (
                "echo_only_pom",
                pom_block,
                '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
                '            echo "::error::Missing POM aether-client-sdk-0.8.4.pom."\n'
                "          fi\n",
            ),
            (
                "exit_after_fi_pom",
                pom_block,
                '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
                '            echo "::error::Missing POM aether-client-sdk-0.8.4.pom."\n'
                "          fi\n"
                "          exit 1\n",
            ),
            (
                "reversed_else_pom",
                pom_block,
                '          if [[ ! -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
                '            echo "::error::Missing POM aether-client-sdk-0.8.4.pom."\n'
                "          else\n"
                "            exit 1\n"
                "          fi\n",
            ),
        )
        for name, old, new in cases:
            with self.subTest(case=name):
                text = workflow_source().replace(old, new, 1)
                self.assertNotEqual(text, workflow_source(), name)
                self.write(".github/workflows/android.yml", text)
                report = build_report(self.root)
                item = self.status(report, "contract.android.workflow")
                self.assertEqual(item["status"], "drift", name)
                self.assertTrue(
                    any(
                        "must check exact pinned artifact files" in problem
                        for problem in item["problems"]
                    ),
                    f"{name}: {item['problems']!r}",
                )
                self.assertFalse(report.ok, name)
        legal = workflow_source().replace(
            pom_block,
            '          if [[ -f "$sdk_dir/aether-client-sdk-0.8.4.pom" ]]; then\n'
            '            echo "Found POM aether-client-sdk-0.8.4.pom."\n'
            "          else\n"
            '            echo "::error::Missing POM aether-client-sdk-0.8.4.pom."\n'
            "            exit 1\n"
            "          fi\n",
            1,
        )
        self.assertNotEqual(legal, workflow_source())
        self.write(".github/workflows/android.yml", legal)
        report = build_report(self.root)
        self.assertEqual(
            self.status(report, "contract.android.workflow")["status"], "ok"
        )

    def test_padded_bash_shell_override_is_rejected(self):
        text = workflow_source().replace(
            "      - name: Assert expected APK and verification reports\n        run: |\n",
            "      - name: Assert expected APK and verification reports\n"
            '        shell: " bash "\n'
            "        run: |\n",
            1,
        )
        self.assertNotEqual(text, workflow_source())
        self.write(".github/workflows/android.yml", text)
        report = build_report(self.root)
        item = self.status(report, "contract.android.workflow")
        self.assertEqual(item["status"], "drift")
        self.assertTrue(
            any(
                "step shell override must keep errexit" in problem
                for problem in item["problems"]
            ),
            item["problems"],
        )

    def test_a2a_decoy_block_overload_does_not_hide_missing_method(self):
        decoy = """\
    fun handleA2aJsonRpc(
        decoy: String,
    ): String {
        val method = decoy
        return when (method) {
            "message/send" -> "a"
            "message/stream" -> "b"
            "tasks/get" -> "c"
            "tasks/cancel" -> "d"
            else -> "x"
        }
    }

"""
        for name, prefix in (
            ("decoy_overload", decoy),
            ("dead_decoy_overload", "    if (false) {\n" + decoy + "    }\n"),
        ):
            with self.subTest(case=name):
                source = a2a_source(
                    [m for m in A2A_METHODS if m != "tasks/cancel"]
                ).replace(
                    "    fun handleA2aJsonRpc(\n",
                    prefix + "    fun handleA2aJsonRpc(\n",
                    1,
                )
                self.write(
                    "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
                    "agentcore/loop/PiAgentLoop.kt",
                    source,
                )
                report = build_report(self.root)
                self.assertFalse(report.ok, name)
                item = self.status(report, "contract.a2a.jsonRpcMethods")
                self.assertEqual(item["status"], "drift", name)
                self.assertEqual(item["missing"], ["tasks/cancel"], name)

    def test_a2a_typed_ctx_overload_is_preferred_over_decoy(self):
        decoy = """\
    fun handleA2aJsonRpc(
        decoy: String,
    ): String {
        val method = decoy
        return when (method) {
            "message/send" -> "a"
            "message/stream" -> "b"
            "tasks/get" -> "c"
            "tasks/cancel" -> "d"
            else -> "x"
        }
    }

"""
        source = a2a_source(
            [m for m in A2A_METHODS if m != "tasks/cancel"]
        ).replace(
            "        rawJsonRpc: String,\n        onEvent: (String) -> Unit = {},\n    ): String {\n",
            "        ctx: ExecutionContext,\n"
            "        rawJsonRpc: String,\n"
            "        onEvent: (String) -> Unit = {},\n"
            "    ): String {\n",
            1,
        ).replace(
            "    fun handleA2aJsonRpc(\n",
            decoy + "    fun handleA2aJsonRpc(\n",
            1,
        )
        self.assertIn("ctx: ExecutionContext,", source)
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            source,
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        item = self.status(report, "contract.a2a.jsonRpcMethods")
        self.assertEqual(item["status"], "drift")
        self.assertEqual(item["missing"], ["tasks/cancel"])

    def test_a2a_dead_branch_and_throw_do_not_satisfy_methods(self):
        base = a2a_source([m for m in A2A_METHODS if m != "tasks/cancel"])
        dead_braced = base.replace(
            '            else -> "unsupported"\n        }',
            '            else -> "unsupported"\n        }\n'
            "        if (false) {\n"
            "            when (method) {\n"
            '                "tasks/cancel" -> return "dead"\n'
            "            }\n"
            "        }\n",
            1,
        )
        dead_unbraced = base.replace(
            '            else -> "unsupported"\n        }',
            '            else -> "unsupported"\n        }\n'
            "        if (false)\n"
            "            when (method) {\n"
            '                "tasks/cancel" -> return "dead"\n'
            "            }\n",
            1,
        )
        throw_first = base.replace(
            '    ): String {\n        val method = ""',
            '    ): String {\n        throw IllegalStateException("dead")\n'
            '        val method = ""',
            1,
        )
        for name, source in (
            ("dead_braced_when", dead_braced),
            ("dead_unbraced_when", dead_unbraced),
            ("throw_before_when", throw_first),
        ):
            with self.subTest(case=name):
                self.assertNotEqual(source, base, name)
                self.write(
                    "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
                    "agentcore/loop/PiAgentLoop.kt",
                    source,
                )
                report = build_report(self.root)
                self.assertFalse(report.ok, name)
                item = self.status(report, "contract.a2a.jsonRpcMethods")
                if name == "throw_before_when":
                    self.assertEqual(item["status"], "missing", name)
                    self.assertEqual(set(item["missing"]), set(A2A_METHODS), name)
                else:
                    self.assertEqual(item["status"], "drift", name)
                    self.assertEqual(item["missing"], ["tasks/cancel"], name)

    def test_a2a_nested_ctx_param_and_multiline_if_throw_are_handled(self):
        nested_ctx_decoy = """\
    fun handleA2aJsonRpc(
        decoy: String,
        onEvent: (ctx: ExecutionContext) -> Unit = {},
    ): String {
        return when (decoy) {
            "message/send" -> "a"
            "message/stream" -> "b"
            "tasks/get" -> "c"
            "tasks/cancel" -> "d"
            else -> "x"
        }
    }

"""
        missing_source = a2a_source(
            [m for m in A2A_METHODS if m != "tasks/cancel"]
        ).replace(
            "    fun handleA2aJsonRpc(\n",
            nested_ctx_decoy + "    fun handleA2aJsonRpc(\n",
            1,
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            missing_source,
        )
        report = build_report(self.root)
        item = self.status(report, "contract.a2a.jsonRpcMethods")
        self.assertEqual(item["status"], "drift")
        self.assertEqual(item["missing"], ["tasks/cancel"])

        guarded_throw_ok = a2a_source(A2A_METHODS).replace(
            '    ): String {\n        val method = ""',
            '    ): String {\n        if (false == true)\n'
            '            throw IllegalStateException("unreachable")\n'
            '        if (rawJsonRpc.isEmpty())\n'
            '            throw IllegalArgumentException("empty")\n'
            '        val method = ""',
            1,
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            guarded_throw_ok,
        )
        report = build_report(self.root)
        self.assertEqual(
            self.status(report, "contract.a2a.jsonRpcMethods")["status"], "ok"
        )

        empty_string_expr_ok = a2a_source(A2A_METHODS).replace(
            "    fun handleA2aJsonRpc(\n",
            '    fun handleA2aJsonRpc(x: Int): String = handleA2aJsonRpc("")\n\n'
            "    fun handleA2aJsonRpc(\n",
            1,
        )
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            empty_string_expr_ok,
        )
        report = build_report(self.root)
        self.assertEqual(
            self.status(report, "contract.a2a.jsonRpcMethods")["status"], "ok"
        )

    def test_missing_files_and_android_workflow_are_reported(self):
        (self.root / "apps/agent-workbench/gradlew").unlink()
        (self.root / ".github/workflows/android.yml").unlink()
        report = build_report(self.root)
        self.assertEqual(
            self.status(report, "contract.android.buildEntrypoints")["status"], "missing"
        )
        self.assertIn(
            "gradlew",
            self.status(report, "contract.android.buildEntrypoints")["detail"],
        )
        self.assertFalse(report.ok)

    def test_cli_json_returns_zero_when_all_baselines_pass(self):
        env = dict(os.environ)
        env.pop("PYTHONPATH", None)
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
            env=env,
            check=False,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        payload = json.loads(result.stdout)
        self.assertTrue(payload["ok"])
        self.assertEqual(len(payload["checks"]), 17)

    def test_cli_json_returns_nonzero_when_baseline_is_missing(self):
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            a2a_source(baseline=None),
        )
        env = dict(os.environ)
        env.pop("PYTHONPATH", None)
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
            env=env,
            check=False,
        )
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        payload = json.loads(result.stdout)
        self.assertFalse(payload["ok"])
        self.assertEqual(len(payload["checks"]), 17)
        missing = [item for item in payload["checks"] if item["status"] != "ok"]
        self.assertEqual(
            [item["id"] for item in missing],
            ["contract.a2a.baselineVersion"],
        )

    def test_a2a_overloaded_expression_entrypoint_does_not_hide_block_body(self):
        legacy = """\
    fun handleA2aJsonRpc(
        rawJsonRpc: String,
        onEvent: (String) -> Unit = {},
    ): String = handleA2aJsonRpc(
        ctx = Any(),
        rawJsonRpc = rawJsonRpc,
        onEvent = onEvent,
    )

    fun handleA2aJsonRpc(
        ctx: Any,
"""
        source = a2a_source().replace("    fun handleA2aJsonRpc(\n", legacy, 1)
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            source,
        )
        report = build_report(self.root)
        self.assertTrue(report.ok)
        item = self.status(report, "contract.a2a.jsonRpcMethods")
        self.assertEqual(item["status"], "ok")
        self.assertEqual(item["methods"], list(A2A_METHODS))

    def test_a2a_overloaded_entrypoint_still_reports_missing_method(self):
        legacy = """\
    fun handleA2aJsonRpc(
        rawJsonRpc: String,
        onEvent: (String) -> Unit = {},
    ): String = handleA2aJsonRpc(
        ctx = Any(),
        rawJsonRpc = rawJsonRpc,
        onEvent = onEvent,
    )

    fun handleA2aJsonRpc(
        ctx: Any,
"""
        source = a2a_source(
            [method for method in A2A_METHODS if method != "tasks/cancel"]
        ).replace("    fun handleA2aJsonRpc(\n", legacy, 1)
        self.write(
            "packages/spatial-agent-core/src/main/kotlin/com/spatialworkbench/"
            "agentcore/loop/PiAgentLoop.kt",
            source,
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        item = self.status(report, "contract.a2a.jsonRpcMethods")
        self.assertEqual(item["status"], "drift")
        self.assertEqual(item["missing"], ["tasks/cancel"])

    def test_acp_protocol_accepts_qualified_string_explicit_lambda_and_extra_capabilities(self):
        source = acp_source(ACP_COMMANDS).replace(
            'protocolVersion: String = "spatial-acp/1.1"',
            'protocolVersion: kotlin.String = "spatial-acp/1.1"',
            1,
        ).replace(
            "{ policyEngine.isVisibleTo(ctx, it.spec.name) }",
            "{ cmd -> policyEngine.isVisibleTo(ctx, cmd.spec.name) }",
            1,
        ).replace(
            'listOf("urn:spatial-workbench:hitl:v1")',
            'listOf("urn:spatial-workbench:base:v1", "urn:spatial-workbench:hitl:v1")',
            1,
        ).replace(
            "return jsonObject {",
            'val decoy = jsonObject { put("protocol", "spatial-acp/1.0") }\n        return jsonObject {',
            1,
        )
        self.write(
            "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
            source,
        )
        report = build_report(self.root)
        self.assertTrue(report.ok, report.errors())
        self.assertEqual(self.status(report, "contract.acp.protocol")["status"], "ok")
        self.assertEqual(self.status(report, "contract.acp.selfDescription")["status"], "ok")
        self.assertEqual(self.status(report, "contract.acp.commands")["count"], ACP_COMMAND_COUNT)

    def test_acp_protocol_rejects_drifts_and_decoys(self):
        base = acp_source(ACP_COMMANDS)
        cases = {
            "downgraded_default_1_0": base.replace(
                'protocolVersion: String = "spatial-acp/1.1"',
                'protocolVersion: String = "spatial-acp/1.0"',
                1,
            ),
            "bumped_default_2_0": base.replace(
                'protocolVersion: String = "spatial-acp/1.1"',
                'protocolVersion: String = "spatial-acp/2.0"',
                1,
            ),
            "missing_default": base.replace(
                'protocolVersion: String = "spatial-acp/1.1"',
                "protocolVersion: String",
                1,
            ),
            "nullable_protocol_param": base.replace(
                'protocolVersion: String = "spatial-acp/1.1"',
                'protocolVersion: String? = "spatial-acp/1.1"',
                1,
            ),
            "missing_put_protocol": base.replace(
                '            put("protocol", protocolVersion)\n',
                "",
                1,
            ),
            "hardcoded_1_0_put": base.replace(
                'put("protocol", protocolVersion)',
                'put("protocol", "spatial-acp/1.0")',
                1,
            ),
            "hardcoded_1_1_put_bypasses_param": base.replace(
                'put("protocol", protocolVersion)',
                'put("protocol", "spatial-acp/1.1")',
                1,
            ),
            "comment_decoy_put_protocol": base.replace(
                'put("protocol", protocolVersion)',
                '// put("protocol", protocolVersion)',
                1,
            ),
            "string_decoy_put_protocol": base.replace(
                'put("protocol", protocolVersion)',
                'val decoy = "put(\\"protocol\\", protocolVersion)"',
                1,
            ),
            "dead_branch_put_protocol": base.replace(
                'put("protocol", protocolVersion)',
                'if (false) { put("protocol", protocolVersion) }',
                1,
            ),
            "nested_if_true_protocol_override": base.replace(
                'put("protocol", protocolVersion)',
                'put("protocol", protocolVersion)\n            if (true) { put("protocol", "spatial-acp/1.0") }',
                1,
            ),
            "missing_capability": base.replace(
                '            putStringArray("capabilities", listOf("urn:spatial-workbench:hitl:v1"))\n',
                "",
                1,
            ),
            "wrong_capability_version": base.replace(
                "urn:spatial-workbench:hitl:v1",
                "urn:spatial-workbench:hitl:v0",
                1,
            ),
            "comment_decoy_capability": base.replace(
                'putStringArray("capabilities", listOf("urn:spatial-workbench:hitl:v1"))',
                '// putStringArray("capabilities", listOf("urn:spatial-workbench:hitl:v1"))',
                1,
            ),
            "string_decoy_capability": base.replace(
                'putStringArray("capabilities", listOf("urn:spatial-workbench:hitl:v1"))',
                'val decoy = "urn:spatial-workbench:hitl:v1"',
                1,
            ),
            "decoy_ctx_overload_with_1_0": base.replace(
                "    fun catalogJson(",
                '    fun catalogJson(ctx: ExecutionContext, protocolVersion: String = "spatial-acp/1.0", legacy: Boolean): JsonObject {\n'
                '        return jsonObject { put("protocol", protocolVersion) }\n'
                '    }\n\n'
                '    fun catalogJson(',
                1,
            ),
            "missing_ctx_execution_context_param": base.replace(
                "ctx: ExecutionContext,",
                "ctx: Any,",
                1,
            ),
        }
        for label, source in cases.items():
            with self.subTest(case=label):
                self.assertNotEqual(source, base)
                self.write(
                    "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
                    source,
                )
                report = build_report(self.root)
                self.assertFalse(report.ok)
                self.assertEqual(self.status(report, "contract.acp.protocol")["status"], "drift")

    def test_acp_self_description_rejects_mismatch_unfiltered_and_decoys(self):
        base = acp_source(ACP_COMMANDS)
        cases = {
            "count_commands_size": base.replace(
                'put("count", visible.size)',
                'put("count", commands.size)',
                1,
            ),
            "count_literal_31": base.replace(
                'put("count", visible.size)',
                'put("count", 31)',
                1,
            ),
            "tools_commands_values_map": base.replace(
                'putArray("tools", visible.map',
                'putArray("tools", commands.values.map',
                1,
            ),
            "missing_is_visible_filter": base.replace(
                "val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }",
                "val visible = commands.values",
                1,
            ),
            "constant_true_filter": base.replace(
                "policyEngine.isVisibleTo(ctx, it.spec.name)",
                "true",
                1,
            ),
            "constant_not_false_filter": base.replace(
                "policyEngine.isVisibleTo(ctx, it.spec.name)",
                "!false",
                1,
            ),
            "or_true_bypass_filter": base.replace(
                "policyEngine.isVisibleTo(ctx, it.spec.name)",
                "policyEngine.isVisibleTo(ctx, it.spec.name) || true",
                1,
            ),
            "true_or_bypass_filter": base.replace(
                "policyEngine.isVisibleTo(ctx, it.spec.name)",
                "true || policyEngine.isVisibleTo(ctx, it.spec.name)",
                1,
            ),
            "comment_decoy_filter": base.replace(
                "policyEngine.isVisibleTo(ctx, it.spec.name)",
                "/* policyEngine.isVisibleTo(ctx, it.spec.name) */ true",
                1,
            ),
            "string_decoy_visible_decl": base.replace(
                "val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }",
                'val decoy = "val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }"\n'
                "        val visible = commands.values",
                1,
            ),
            "mutable_var_visible": base.replace(
                "val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }",
                "var visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }",
                1,
            ),
            "reassigned_visible": base.replace(
                "return jsonObject {",
                "visible = commands.values\n        return jsonObject {",
                1,
            ),
            "shadowed_visible_inside_json_object": base.replace(
                'put("count", visible.size)',
                'val visible = emptyList<Any>()\n            put("count", visible.size)',
                1,
            ),
            "dead_branch_visible_decl": base.replace(
                "val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }",
                "if (false) { val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) } }",
                1,
            ),
            "chained_visible_filter": base.replace(
                "val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }",
                "val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }.plus(commands.values)",
                1,
            ),
            "chained_tools_take_zero": base.replace(
                "            })\n        }\n    }",
                "            }.take(0))\n        }\n    }",
                1,
            ),
            "nested_if_true_count_override": base.replace(
                'put("count", visible.size)',
                'put("count", visible.size)\n            if (true) { put("count", commands.size) }',
                1,
            ),
            "shadowed_ctx": base.replace(
                "val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }",
                "val ctx = ExecutionContext.localAgent()\n        val visible = commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }",
                1,
            ),
            "chained_return_json_object": base.replace(
                "        }\n    }\n\n    fun catalogJson(): JsonObject",
                '        }.apply { put("count", commands.size) }\n    }\n\n    fun catalogJson(): JsonObject',
                1,
            ),
        }
        for label, source in cases.items():
            with self.subTest(case=label):
                self.assertNotEqual(source, base)
                self.write(
                    "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
                    source,
                )
                report = build_report(self.root)
                self.assertFalse(report.ok)
                self.assertEqual(
                    self.status(report, "contract.acp.selfDescription")["status"],
                    "drift",
                )

    def test_acp_absent_catalog_reports_missing(self):
        source = acp_source(ACP_COMMANDS)
        start = source.index("    fun catalogJson(")
        end = source.index("    private fun register(")
        self.write(
            "packages/spatial-acp/src/main/kotlin/com/spatialworkbench/acp/SpatialAcpRegistry.kt",
            source[:start] + source[end:],
        )
        report = build_report(self.root)
        self.assertFalse(report.ok)
        self.assertEqual(self.status(report, "contract.acp.catalog")["status"], "missing")
        self.assertEqual(self.status(report, "contract.acp.selfDescription")["status"], "missing")

    def test_gated_workflow_passes_and_rejects_bypass_variants(self):
        base = gated_workflow_source()
        self.write(".github/workflows/android.yml", base)
        report = build_report(self.root)
        self.assertTrue(report.ok, report.errors())
        self.assertEqual(self.status(report, "contract.android.workflow")["status"], "ok")

        variants = (
            (
                "stderr_dev_null",
                base.replace(
                    "          test -s artifacts/contract-summary.txt\n",
                    "          git show HEAD:x 2>/dev/null\n          test -s artifacts/contract-summary.txt\n",
                    1,
                ),
                "workflow bypass pattern is forbidden: 2>/dev/null",
            ),
            (
                "python_dash_c",
                base.replace(
                    "          test -s artifacts/contract-summary.txt\n",
                    "          python3 -c 'print(1)'\n          test -s artifacts/contract-summary.txt\n",
                    1,
                ),
                "workflow bypass pattern is forbidden: python -c",
            ),
            (
                "ld_preload_run",
                base.replace(
                    "          test -s artifacts/contract-summary.txt\n",
                    "          LD_PRELOAD=/tmp/fake.so test -s artifacts/contract-summary.txt\n",
                    1,
                ),
                "workflow bypass pattern is forbidden: LD_PRELOAD",
            ),
            (
                "ld_preload_env",
                base.replace(
                    "  BASE_SHA: ${{ github.event.pull_request.base.sha || github.event.before || 'none' }}\n",
                    "  BASE_SHA: ${{ github.event.pull_request.base.sha || github.event.before || 'none' }}\n"
                    "  LD_PRELOAD: /tmp/fake.so\n",
                    1,
                ),
                "workflow bypass pattern is forbidden: LD_PRELOAD",
            ),
            (
                "faketime",
                base.replace(
                    "          test -s artifacts/contract-summary.txt\n",
                    "          faketime '2026-12-20' test -s artifacts/contract-summary.txt\n",
                    1,
                ),
                "workflow bypass pattern is forbidden: faketime",
            ),
            (
                "missing_fetch_depth_contract",
                base.replace("          fetch-depth: 0\n", "", 1),
                "job contract-matrix actions/checkout must set fetch-depth: 0",
            ),
            (
                "missing_schedule",
                base.replace('  schedule:\n    - cron: "0 1 * * *"\n', "", 1),
                'schedule trigger with cron "0 1 * * *" is required',
            ),
            (
                "gate_missing_base_state",
                base.replace(' --base-state "$RUNNER_TEMP/gate/base-state.txt"', "", 1),
                "contract gate command missing required argument: --base-state",
            ),
            (
                "gate_missing_base_allowlist",
                base.replace(' --base-allowlist "$RUNNER_TEMP/gate/base-allowlist.json"', "", 1),
                "contract gate command missing required argument: --base-allowlist",
            ),
            (
                "gate_missing_report_assertion",
                base.replace("          test -s artifacts/contract-gate-result.json\n", "", 1),
                "contract gate result must be asserted non-empty before upload",
            ),
            (
                "h1_missing_sdk_dir",
                base.replace(
                    '--sdk-dir "$HOME/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4"',
                    '--sdk-dir "$HOME/other"',
                    1,
                ),
                "H1 preflight command must target pinned SDK path",
            ),
            (
                "h1_missing_status_assertion",
                base.replace("          test -s artifacts/h1-preflight-status.json\n", "", 1),
                "H1 preflight status must be asserted non-empty before upload",
            ),
        )
        for name, text, expected in variants:
            with self.subTest(case=name):
                self.assertNotEqual(text, base, name)
                self.write(".github/workflows/android.yml", text)
                bad_report = build_report(self.root)
                item = self.status(bad_report, "contract.android.workflow")
                self.assertEqual(item["status"], "drift", name)
                self.assertTrue(
                    any(expected in problem for problem in item["problems"]),
                    f"{name}: expected {expected!r} in {item['problems']!r}",
                )
                self.assertFalse(bad_report.ok, name)

    def test_repository_reports_exact_merged_status(self):
        repo = Path(__file__).resolve().parents[1]
        report = build_report(repo)
        statuses = {item["id"]: item["status"] for item in report.items}
        self.assertEqual(len(report.items), 17)
        self.assertTrue(report.ok)
        # Path B explicitly bumped the ACP contract baseline to spatial-acp/1.1
        # with caller-scoped visible filtering per PR #38 (882ac39, source
        # commit a91048e) and hitl_design.md:439-441,462. PR #45 (5a889b4)
        # aligned all three M1 frozen constants (0.3.0, aether-tunnel/1,
        # 127.0.0.1:17860), bringing the matrix to 17/17 ok.
        expected_ok = {
            "contract.a2a.baselineVersion",
            "contract.a2a.directAcp",
            "contract.a2a.jsonRpcMethods",
            "contract.a2a.jsonRpcVersion",
            "contract.acp.commands",
            "contract.acp.protocol",
            "contract.acp.selfDescription",
            "contract.agentHub.acpBridge",
            "contract.agentHub.sdkDeclarations",
            "contract.android.workflow",
            "contract.gateway.loopback",
            "contract.gradle.aetherSdk",
            "contract.mcp.jsonRpcVersion",
            "contract.mcp.methods",
            "contract.mcp.protocolVersion",
            "contract.mcp.sessionHeader",
            "contract.tunnel.alpn",
        }
        expected_non_ok = {}
        self.assertEqual(
            {item_id for item_id, status in statuses.items() if status == "ok"},
            expected_ok,
        )
        self.assertEqual(
            {item_id: status for item_id, status in statuses.items() if status != "ok"},
            expected_non_ok,
        )
        self.assertEqual(
            sum(status == "ok" for status in statuses.values()),
            len(expected_ok),
        )
        frozen_values = {
            item["id"]: item.get("value")
            for item in report.items
            if item["id"]
            in {
                "contract.a2a.baselineVersion",
                "contract.tunnel.alpn",
                "contract.gateway.loopback",
            }
        }
        self.assertEqual(
            frozen_values,
            {
                "contract.a2a.baselineVersion": A2A_BASELINE,
                "contract.tunnel.alpn": TUNNEL_ALPN,
                "contract.gateway.loopback": GATEWAY_ADDRESS,
            },
        )


if __name__ == "__main__":
    unittest.main()
