package com.spatialworkbench.agentworkbench.input

import java.util.Locale
import kotlin.math.roundToInt

enum class InputSourceModality {
    GESTURE_PINCH,
    HAND_DIRECT,
    VIRTUAL_MOUSE,
    HARDWARE_MOUSE,
    VIRTUAL_KEYBOARD,
    HARDWARE_KEYBOARD,
}

enum class PointerButton {
    PRIMARY,
    SECONDARY,
    MIDDLE,
}

enum class PointerAction {
    MOVE,
    DOWN,
    UP,
    CLICK,
    SCROLL,
}

enum class KeyModifier {
    CTRL,
    ALT,
    SHIFT,
    META,
}

/**
 * Target endpoint controlled by the unified multi-endpoint Input Bridge.
 */
enum class InputTargetEndpoint {
    LOOPBACK,
    REMOTE_PC,
    AGENT_TERMINAL,
    WEB_PANEL,
    CINEMA_PLAYER,
}

data class InputRouteRecord(
    val endpoint: InputTargetEndpoint,
    val wireLine: String,
    val rttMs: Long? = null,
    val delivered: Boolean = true,
)

data class InputFocusRouterState(
    val activeEndpoint: InputTargetEndpoint = InputTargetEndpoint.LOOPBACK,
    val totalDispatched: Int = 0,
    val lastRttMs: Long? = null,
    val recentRoutes: List<InputRouteRecord> = emptyList(),
) {
    fun record(
        event: RemoteInputEvent,
        endpoint: InputTargetEndpoint = activeEndpoint,
        rttMs: Long? = null,
        delivered: Boolean = true,
    ): InputFocusRouterState {
        val wire = RemoteInputProtocol.formatWireLine(event)
        val next = (recentRoutes + InputRouteRecord(endpoint, wire, rttMs, delivered)).takeLast(16)
        return copy(
            activeEndpoint = endpoint,
            totalDispatched = totalDispatched + 1,
            lastRttMs = rttMs ?: lastRttMs,
            recentRoutes = next,
        )
    }
}

data class NormalizedPoint(
    val x: Float,
    val y: Float,
) {
    companion object {
        val CENTER = NormalizedPoint(0.5f, 0.5f)

        fun fromSurface(rawX: Float, rawY: Float, width: Float, height: Float): NormalizedPoint {
            if (width <= 0f || height <= 0f || rawX.isNaN() || rawY.isNaN()) {
                return NormalizedPoint(0f, 0f)
            }
            val nx = (rawX / width).coerceIn(0f, 1f)
            val ny = (rawY / height).coerceIn(0f, 1f)
            return NormalizedPoint(nx, ny)
        }
    }
}

sealed interface RemoteInputEvent {
    val modality: InputSourceModality

    data class Pointer(
        val point: NormalizedPoint,
        val action: PointerAction,
        val button: PointerButton = PointerButton.PRIMARY,
        val scrollDeltaY: Float = 0f,
        override val modality: InputSourceModality = InputSourceModality.VIRTUAL_MOUSE,
    ) : RemoteInputEvent

    data class TextCommit(
        val text: String,
        override val modality: InputSourceModality = InputSourceModality.VIRTUAL_KEYBOARD,
    ) : RemoteInputEvent

    data class KeyPress(
        val keyName: String,
        val modifiers: Set<KeyModifier> = emptySet(),
        override val modality: InputSourceModality = InputSourceModality.VIRTUAL_KEYBOARD,
    ) : RemoteInputEvent
}

data class RemoteSurfaceTarget(
    val id: String,
    val label: String,
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
) {
    fun contains(point: NormalizedPoint): Boolean {
        return point.x in minX..maxX && point.y in minY..maxY
    }
}

data class SurfaceLoopbackState(
    val cursor: NormalizedPoint = NormalizedPoint.CENTER,
    val activeButton: PointerButton = PointerButton.PRIMARY,
    val stickyModifiers: Set<KeyModifier> = emptySet(),
    val targets: List<RemoteSurfaceTarget> = defaultTargets(),
    val focusedTargetId: String? = "remote_terminal",
    val remoteBuffer: String = "",
    val committedLines: List<String> = listOf("ready> loopback remote canvas online"),
    val eventLog: List<String> = listOf("READY loopback surface"),
    val hitCount: Int = 0,
) {
    companion object {
        fun defaultTargets(): List<RemoteSurfaceTarget> = listOf(
            RemoteSurfaceTarget(
                id = "btn_run_tests",
                label = "Run Tests",
                minX = 0.04f,
                minY = 0.08f,
                maxX = 0.34f,
                maxY = 0.36f,
            ),
            RemoteSurfaceTarget(
                id = "btn_inspect_ui",
                label = "Inspect UI",
                minX = 0.38f,
                minY = 0.08f,
                maxX = 0.68f,
                maxY = 0.36f,
            ),
            RemoteSurfaceTarget(
                id = "remote_terminal",
                label = "Remote Terminal Input",
                minX = 0.04f,
                minY = 0.44f,
                maxX = 0.96f,
                maxY = 0.92f,
            ),
        )

        fun initial(): SurfaceLoopbackState = SurfaceLoopbackState()
    }
}

object RemoteInputProtocol {
    fun formatWireLine(event: RemoteInputEvent): String {
        return when (event) {
            is RemoteInputEvent.Pointer -> {
                val xStr = String.format(Locale.US, "%.3f", event.point.x)
                val yStr = String.format(Locale.US, "%.3f", event.point.y)
                val scroll = if (event.action == PointerAction.SCROLL) {
                    " dy=${event.scrollDeltaY.roundToInt()}"
                } else {
                    ""
                }
                "PTR ${event.action.name} ${event.button.name} ($xStr,$yStr)$scroll [${event.modality.name}]"
            }

            is RemoteInputEvent.TextCommit ->
                "TXT \"${event.text}\" [${event.modality.name}]"

            is RemoteInputEvent.KeyPress -> {
                val modPrefix = if (event.modifiers.isEmpty()) {
                    ""
                } else {
                    event.modifiers.sortedBy { it.name }.joinToString("+") { it.name } + "+"
                }
                "KEY $modPrefix${event.keyName} [${event.modality.name}]"
            }
        }
    }

    /**
     * Deterministic JSON encoding for forwarding normalized input events over HTTP / WebSocket
     * to the Companion PC host or remote Agent sandbox without external JSON libraries.
     */
    fun toJson(
        event: RemoteInputEvent,
        endpoint: InputTargetEndpoint = InputTargetEndpoint.REMOTE_PC,
    ): String {
        val wire = escapeJson(formatWireLine(event))
        return when (event) {
            is RemoteInputEvent.Pointer -> {
                val xStr = String.format(Locale.US, "%.4f", event.point.x)
                val yStr = String.format(Locale.US, "%.4f", event.point.y)
                val dyStr = String.format(Locale.US, "%.2f", event.scrollDeltaY)
                """{"type":"pointer","endpoint":"${endpoint.name}","action":"${event.action.name}","button":"${event.button.name}","x":$xStr,"y":$yStr,"scrollDeltaY":$dyStr,"modality":"${event.modality.name}","wire":"$wire"}"""
            }

            is RemoteInputEvent.TextCommit -> {
                val escaped = escapeJson(event.text)
                """{"type":"text","endpoint":"${endpoint.name}","text":"$escaped","modality":"${event.modality.name}","wire":"$wire"}"""
            }

            is RemoteInputEvent.KeyPress -> {
                val mods = event.modifiers.sortedBy { it.name }.joinToString(",") { "\"${it.name}\"" }
                val escapedKey = escapeJson(event.keyName)
                """{"type":"key","endpoint":"${endpoint.name}","key":"$escapedKey","modifiers":[$mods],"modality":"${event.modality.name}","wire":"$wire"}"""
            }
        }
    }

    private fun escapeJson(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}

object SurfaceInputReducer {
    private const val MAX_LOG_ENTRIES = 12
    private const val MAX_LINES = 8

    fun reduce(state: SurfaceLoopbackState, event: RemoteInputEvent): SurfaceLoopbackState {
        return when (event) {
            is RemoteInputEvent.Pointer -> reducePointer(state, event)
            is RemoteInputEvent.TextCommit -> reduceText(state, event)
            is RemoteInputEvent.KeyPress -> reduceKey(state, event)
        }
    }

    private fun reducePointer(
        state: SurfaceLoopbackState,
        event: RemoteInputEvent.Pointer,
    ): SurfaceLoopbackState {
        val wire = RemoteInputProtocol.formatWireLine(event)
        if (event.action == PointerAction.MOVE) {
            return state.copy(cursor = event.point)
        }
        val hit = if (event.action == PointerAction.CLICK || event.action == PointerAction.DOWN) {
            state.targets.firstOrNull { it.contains(event.point) }
        } else {
            null
        }
        val entry = if (hit != null) "$wire -> hit:${hit.id}" else wire
        val updatedLines = if (hit != null && event.action == PointerAction.CLICK) {
            appendCapped(
                state.committedLines,
                "click(${event.button.name.lowercase()}) -> ${hit.label}",
                MAX_LINES,
            )
        } else {
            state.committedLines
        }
        return state.copy(
            cursor = event.point,
            focusedTargetId = hit?.id ?: state.focusedTargetId,
            committedLines = updatedLines,
            eventLog = appendCapped(state.eventLog, entry, MAX_LOG_ENTRIES),
            hitCount = if (hit != null && event.action == PointerAction.CLICK) {
                state.hitCount + 1
            } else {
                state.hitCount
            },
        )
    }

    private fun reduceText(
        state: SurfaceLoopbackState,
        event: RemoteInputEvent.TextCommit,
    ): SurfaceLoopbackState {
        if (event.text.isEmpty()) {
            return state
        }
        val wire = RemoteInputProtocol.formatWireLine(event)
        return state.copy(
            remoteBuffer = state.remoteBuffer + event.text,
            eventLog = appendCapped(state.eventLog, wire, MAX_LOG_ENTRIES),
        )
    }

    private fun reduceKey(
        state: SurfaceLoopbackState,
        event: RemoteInputEvent.KeyPress,
    ): SurfaceLoopbackState {
        val effectiveModifiers = state.stickyModifiers + event.modifiers
        val normalizedEvent = event.copy(modifiers = effectiveModifiers)
        val wire = RemoteInputProtocol.formatWireLine(normalizedEvent)
        val key = event.keyName.uppercase(Locale.US)

        var nextBuffer = state.remoteBuffer
        var nextLines = state.committedLines
        when {
            key == "C" && KeyModifier.CTRL in effectiveModifiers -> {
                nextBuffer = ""
                nextLines = appendCapped(nextLines, "^C (interrupt)", MAX_LINES)
            }

            key == "BACKSPACE" -> {
                if (nextBuffer.isNotEmpty()) {
                    nextBuffer = nextBuffer.dropLast(1)
                }
            }

            key == "ENTER" -> {
                val cmd = nextBuffer.trim()
                if (cmd.isNotEmpty()) {
                    nextLines = appendCapped(nextLines, "$ $cmd", MAX_LINES)
                }
                nextBuffer = ""
            }

            key == "TAB" -> {
                nextBuffer += "  "
            }

            key == "ESC" -> {
                nextBuffer = ""
                nextLines = appendCapped(nextLines, "[ESC] cleared input", MAX_LINES)
            }
        }
        return state.copy(
            stickyModifiers = emptySet(),
            remoteBuffer = nextBuffer,
            committedLines = nextLines,
            eventLog = appendCapped(state.eventLog, wire, MAX_LOG_ENTRIES),
        )
    }

    private fun appendCapped(list: List<String>, item: String, maxSize: Int): List<String> {
        val next = list + item
        return if (next.size > maxSize) next.takeLast(maxSize) else next
    }
}
