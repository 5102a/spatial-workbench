package com.spatialworkbench.agentworkbench.workspace

import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import java.util.Locale

const val SPACE_LAYOUT_SCHEMA = "space-layout/v1"
const val SPACE_SNAPSHOT_SCHEMA = "space-snapshot/v1"

/**
 * KR1.5 SPACE-01/03/04 pure state contract: window/business-object binding, clamped layout
 * geometry, primary/secondary assignment, wing association, close/restore history, persistence
 * codecs, leave snapshots, tri-state re-entry, and scene/tab state preservation.
 *
 * This file is platform-agnostic and deterministic so it can be exercised by JVM unit tests
 * without PICO Spatial SDK containers. Compose/OS wiring consumes these models; it does not
 * replace them.
 */
enum class SpatialObjectKind {
    AGENT_SESSION,
    MEDIA_ASSET,
    DASHBOARD,
    DOCUMENT,
    STREAM_TARGET,
    TOOL_SURFACE,
}

/**
 * Stable business-object identity. Identity intentionally excludes display titles and list
 * positions: the same title under two sources or ids is never conflated, and reordering a
 * backing list cannot remap a window to a different object.
 */
data class SpatialObjectId(
    val kind: SpatialObjectKind,
    val source: String,
    val id: String,
) {
    val isValid: Boolean
        get() = source.isNotBlank() && id.isNotBlank()

    val stableKey: String
        get() = "${kind.name}|${encodeSpaceField(source)}|${encodeSpaceField(id)}"
}

data class SpaceLayoutBounds(
    val width: Int = 1920,
    val height: Int = 1080,
    val minWindowWidth: Int = 320,
    val minWindowHeight: Int = 240,
) {
    val isValid: Boolean
        get() = width > 0 && height > 0 &&
            minWindowWidth > 0 && minWindowHeight > 0 &&
            minWindowWidth <= width && minWindowHeight <= height

    companion object {
        fun safe(bounds: SpaceLayoutBounds?): SpaceLayoutBounds =
            if (bounds != null && bounds.isValid) bounds else SpaceLayoutBounds()
    }
}

data class WindowRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    fun clamped(bounds: SpaceLayoutBounds): WindowRect {
        val safe = SpaceLayoutBounds.safe(bounds)
        val minWidth = safe.minWindowWidth.coerceAtMost(safe.width)
        val minHeight = safe.minWindowHeight.coerceAtMost(safe.height)
        val clampedWidth = width.coerceIn(minWidth, safe.width)
        val clampedHeight = height.coerceIn(minHeight, safe.height)
        val maxX = (safe.width - clampedWidth).coerceAtLeast(0)
        val maxY = (safe.height - clampedHeight).coerceAtLeast(0)
        return WindowRect(
            x = x.coerceIn(0, maxX),
            y = y.coerceIn(0, maxY),
            width = clampedWidth,
            height = clampedHeight,
        )
    }
}

data class BoundWindow(
    val containerId: String,
    val objectId: SpatialObjectId,
    val rect: WindowRect,
) {
    val isValid: Boolean
        get() = containerId.isNotBlank() && objectId.isValid
}

data class WingPanelState(
    val side: WingSlotSide,
    val module: WingSlotModule,
    val objectId: SpatialObjectId? = null,
    val open: Boolean = true,
) {
    val isValid: Boolean
        get() = objectId == null || objectId.isValid
}

data class ClosedWindowRecord(
    val containerId: String,
    val objectId: SpatialObjectId,
    val rect: WindowRect,
    val wasSecondary: Boolean,
) {
    val isValid: Boolean
        get() = containerId.isNotBlank() && objectId.isValid
}

enum class SpaceWindowRole {
    PRIMARY,
    SECONDARY,
    AUXILIARY,
}

enum class SpaceLayoutRejection {
    INVALID_BOUNDS,
    INVALID_CONTAINER,
    INVALID_OBJECT,
    UNKNOWN_WINDOW,
    OBJECT_ALREADY_BOUND,
    TARGET_IS_PRIMARY,
    PRIMARY_NOT_CLOSABLE,
    WINDOW_ALREADY_CLOSED,
    NO_CLOSED_WINDOW,
    NO_SECONDARY_WINDOW,
}

sealed interface SpaceLayoutMutation {
    val layout: SpaceLayout

    data class Applied(
        override val layout: SpaceLayout,
        val restoredContainerId: String? = null,
    ) : SpaceLayoutMutation

    data class Rejected(
        val reason: SpaceLayoutRejection,
        override val layout: SpaceLayout,
    ) : SpaceLayoutMutation
}

data class SpaceLayout(
    val bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
    val windows: List<BoundWindow> = emptyList(),
    val primaryContainerId: String? = null,
    val secondaryContainerId: String? = null,
    val wings: List<WingPanelState> = defaultWings(),
    val closedWindows: List<ClosedWindowRecord> = emptyList(),
) {
    fun window(containerId: String): BoundWindow? = windows.firstOrNull { it.containerId == containerId }

    fun wing(side: WingSlotSide): WingPanelState =
        wings.firstOrNull { it.side == side } ?: defaultWing(side)

    fun roleOf(containerId: String): SpaceWindowRole? = when {
        containerId == primaryContainerId -> SpaceWindowRole.PRIMARY
        containerId == secondaryContainerId -> SpaceWindowRole.SECONDARY
        windows.any { it.containerId == containerId } -> SpaceWindowRole.AUXILIARY
        else -> null
    }

    val isValidStructure: Boolean
        get() {
            if (!bounds.isValid) return false
            if (windows.any { !it.isValid }) return false
            if (windows.map { it.containerId }.toSet().size != windows.size) return false
            if (windows.map { it.objectId.stableKey }.toSet().size != windows.size) return false
            if (wings.size != WingSlotSide.entries.size) return false
            if (wings.map { it.side }.toSet() != WingSlotSide.entries.toSet()) return false
            if (wings.any { !it.isValid }) return false
            if (closedWindows.any { !it.isValid }) return false
            if (closedWindows.map { it.containerId }.toSet().size != closedWindows.size) return false
            val openIds = windows.map { it.containerId }.toSet()
            val openObjectKeys = windows.map { it.objectId.stableKey }.toSet()
            if (closedWindows.any { it.containerId in openIds }) return false
            if (closedWindows.any { it.objectId.stableKey in openObjectKeys }) return false
            if (windows.isEmpty()) {
                if (primaryContainerId != null || secondaryContainerId != null) return false
            } else {
                if (primaryContainerId == null || primaryContainerId !in openIds) return false
            }
            if (secondaryContainerId != null && secondaryContainerId !in openIds) return false
            if (primaryContainerId != null && primaryContainerId == secondaryContainerId) return false
            return true
        }

    companion object {
        fun safeDefault(bounds: SpaceLayoutBounds = SpaceLayoutBounds()): SpaceLayout =
            SpaceLayout(bounds = SpaceLayoutBounds.safe(bounds))

        fun initial(
            primaryObjectId: SpatialObjectId,
            bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
            containerId: String = WorkspaceContainerId.MAIN_PLANAR,
        ): SpaceLayout {
            require(primaryObjectId.isValid) { "primaryObjectId must have non-blank source and id" }
            require(containerId.isNotBlank()) { "containerId must not be blank" }
            val safeBounds = SpaceLayoutBounds.safe(bounds)
            val rect = WindowRect(48, 48, safeBounds.width - 96, safeBounds.height - 96).clamped(safeBounds)
            return SpaceLayout(
                bounds = safeBounds,
                windows = listOf(BoundWindow(containerId, primaryObjectId, rect)),
                primaryContainerId = containerId,
                secondaryContainerId = null,
                wings = defaultWings(),
                closedWindows = emptyList(),
            )
        }
    }
}

private fun defaultWing(side: WingSlotSide): WingPanelState = when (side) {
    WingSlotSide.LEFT -> WingPanelState(WingSlotSide.LEFT, WingSlotModule.AGENT_QUEUE, null, open = true)
    WingSlotSide.RIGHT -> WingPanelState(WingSlotSide.RIGHT, WingSlotModule.ENVIRONMENT_CONTROLS, null, open = true)
}

private fun defaultWings(): List<WingPanelState> =
    WingSlotSide.entries.map { defaultWing(it) }

private fun defaultWindowRect(bounds: SpaceLayoutBounds): WindowRect =
    WindowRect(64, 64, (bounds.width * 3) / 5, (bounds.height * 3) / 5).clamped(bounds)

object SpaceLayoutOps {
    fun moveWindow(layout: SpaceLayout, containerId: String, x: Int, y: Int): SpaceLayoutMutation {
        val existing = layout.window(containerId)
            ?: return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        val clamped = existing.rect.copy(x = x, y = y).clamped(layout.bounds)
        return SpaceLayoutMutation.Applied(
            layout.copy(
                windows = layout.windows.map {
                    if (it.containerId == containerId) it.copy(rect = clamped) else it
                },
            ),
        )
    }

    fun resizeWindow(layout: SpaceLayout, containerId: String, width: Int, height: Int): SpaceLayoutMutation {
        val existing = layout.window(containerId)
            ?: return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        val clamped = existing.rect.copy(width = width, height = height).clamped(layout.bounds)
        return SpaceLayoutMutation.Applied(
            layout.copy(
                windows = layout.windows.map {
                    if (it.containerId == containerId) it.copy(rect = clamped) else it
                },
            ),
        )
    }

    fun bindWindow(
        layout: SpaceLayout,
        containerId: String,
        objectId: SpatialObjectId,
        rect: WindowRect? = null,
    ): SpaceLayoutMutation {
        if (!layout.bounds.isValid) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_BOUNDS, layout)
        }
        if (containerId.isBlank()) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_CONTAINER, layout)
        }
        if (!objectId.isValid) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_OBJECT, layout)
        }
        val existing = layout.window(containerId)
        val objectBoundElsewhere = layout.windows.any {
            it.containerId != containerId && it.objectId.stableKey == objectId.stableKey
        }
        if (objectBoundElsewhere) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.OBJECT_ALREADY_BOUND, layout)
        }
        val clampedRect = (rect ?: existing?.rect ?: defaultWindowRect(layout.bounds)).clamped(layout.bounds)
        val updatedWindow = BoundWindow(containerId, objectId, clampedRect)
        val updatedWindows = if (existing == null) {
            layout.windows + updatedWindow
        } else {
            layout.windows.map { if (it.containerId == containerId) updatedWindow else it }
        }
        val primary = layout.primaryContainerId ?: containerId
        return SpaceLayoutMutation.Applied(
            layout.copy(
                windows = updatedWindows,
                primaryContainerId = primary,
                closedWindows = layout.closedWindows.filterNot { it.containerId == containerId },
            ),
        )
    }

    fun assignPrimary(layout: SpaceLayout, containerId: String): SpaceLayoutMutation {
        if (layout.window(containerId) == null) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        }
        if (layout.primaryContainerId == containerId) {
            return SpaceLayoutMutation.Applied(layout)
        }
        val previousPrimary = layout.primaryContainerId
        val nextSecondary = when {
            previousPrimary != null && previousPrimary != containerId -> previousPrimary
            layout.secondaryContainerId != containerId -> layout.secondaryContainerId
            else -> null
        }
        return SpaceLayoutMutation.Applied(
            layout.copy(
                primaryContainerId = containerId,
                secondaryContainerId = nextSecondary,
            ),
        )
    }

    fun assignSecondary(layout: SpaceLayout, containerId: String): SpaceLayoutMutation {
        if (layout.window(containerId) == null) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        }
        if (layout.primaryContainerId == containerId) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.TARGET_IS_PRIMARY, layout)
        }
        if (layout.secondaryContainerId == containerId) {
            return SpaceLayoutMutation.Applied(layout)
        }
        return SpaceLayoutMutation.Applied(layout.copy(secondaryContainerId = containerId))
    }

    fun swapPrimarySecondary(layout: SpaceLayout): SpaceLayoutMutation {
        val primary = layout.primaryContainerId
        val secondary = layout.secondaryContainerId
        if (primary == null || secondary == null || primary == secondary) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.NO_SECONDARY_WINDOW, layout)
        }
        if (layout.window(primary) == null || layout.window(secondary) == null) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        }
        return SpaceLayoutMutation.Applied(
            layout.copy(
                primaryContainerId = secondary,
                secondaryContainerId = primary,
            ),
        )
    }

    fun configureWing(
        layout: SpaceLayout,
        side: WingSlotSide,
        module: WingSlotModule,
        objectId: SpatialObjectId? = null,
    ): SpaceLayoutMutation {
        if (objectId != null && !objectId.isValid) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_OBJECT, layout)
        }
        val existing = layout.wing(side)
        val updated = existing.copy(module = module, objectId = objectId)
        val nextWings = WingSlotSide.entries.map { currentSide ->
            if (currentSide == side) updated else layout.wing(currentSide)
        }
        return SpaceLayoutMutation.Applied(layout.copy(wings = nextWings))
    }

    fun setWingOpen(layout: SpaceLayout, side: WingSlotSide, open: Boolean): SpaceLayoutMutation {
        val existing = layout.wing(side)
        val nextWings = WingSlotSide.entries.map { currentSide ->
            if (currentSide == side) existing.copy(open = open) else layout.wing(currentSide)
        }
        return SpaceLayoutMutation.Applied(layout.copy(wings = nextWings))
    }

    fun closeWindow(layout: SpaceLayout, containerId: String): SpaceLayoutMutation {
        val existing = layout.window(containerId)
            ?: return if (layout.closedWindows.any { it.containerId == containerId }) {
                SpaceLayoutMutation.Rejected(SpaceLayoutRejection.WINDOW_ALREADY_CLOSED, layout)
            } else {
                SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
            }
        if (containerId == layout.primaryContainerId) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.PRIMARY_NOT_CLOSABLE, layout)
        }
        val wasSecondary = layout.secondaryContainerId == containerId
        val record = ClosedWindowRecord(containerId, existing.objectId, existing.rect, wasSecondary)
        return SpaceLayoutMutation.Applied(
            layout.copy(
                windows = layout.windows.filterNot { it.containerId == containerId },
                secondaryContainerId = if (wasSecondary) null else layout.secondaryContainerId,
                closedWindows = layout.closedWindows.filterNot { it.containerId == containerId } + record,
            ),
        )
    }

    /**
     * Restores the most recent closed window whose business object is still available and not
     * already bound to another open window. Stale records (deleted object, container/object
     * already open) are discarded instead of being rebound to a same-title neighbour.
     */
    fun restoreLastClosedWindow(
        layout: SpaceLayout,
        availableObjects: Set<SpatialObjectId>,
    ): SpaceLayoutMutation {
        if (layout.closedWindows.isEmpty()) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.NO_CLOSED_WINDOW, layout)
        }
        val availableKeys = availableObjects.map { it.stableKey }.toSet()
        val openContainerIds = layout.windows.map { it.containerId }.toSet()
        val openObjectKeys = layout.windows.map { it.objectId.stableKey }.toSet()
        val candidates = layout.closedWindows.filter { record ->
            record.isValid &&
                record.objectId.stableKey in availableKeys &&
                record.containerId !in openContainerIds &&
                record.objectId.stableKey !in openObjectKeys
        }
        val chosen = candidates.lastOrNull()
        if (chosen == null) {
            return SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.NO_CLOSED_WINDOW,
                layout.copy(closedWindows = emptyList()),
            )
        }
        val remaining = candidates.dropLast(1)
        val restoredWindow = BoundWindow(
            containerId = chosen.containerId,
            objectId = chosen.objectId,
            rect = chosen.rect.clamped(layout.bounds),
        )
        val primary = layout.primaryContainerId ?: chosen.containerId
        val secondary = if (chosen.wasSecondary && layout.secondaryContainerId == null) {
            chosen.containerId
        } else {
            layout.secondaryContainerId
        }
        val updated = layout.copy(
            windows = layout.windows + restoredWindow,
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            closedWindows = remaining,
        )
        return if (updated.isValidStructure) {
            SpaceLayoutMutation.Applied(updated, restoredContainerId = chosen.containerId)
        } else {
            SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        }
    }

    /**
     * Drops windows/wing references whose business object is no longer available. Remaining
     * geometry is clamped to the stored bounds; no window is rebound by title or index.
     */
    fun sanitizeForObjects(
        layout: SpaceLayout,
        availableObjects: Set<SpatialObjectId>,
    ): SpaceLayout {
        val bounds = SpaceLayoutBounds.safe(layout.bounds)
        val availableKeys = availableObjects.map { it.stableKey }.toSet()
        val seenContainers = mutableSetOf<String>()
        val seenObjectKeys = mutableSetOf<String>()
        val keptWindows = mutableListOf<BoundWindow>()
        for (window in layout.windows) {
            if (!window.isValid) continue
            val objectKey = window.objectId.stableKey
            if (objectKey !in availableKeys) continue
            if (!seenContainers.add(window.containerId)) continue
            if (!seenObjectKeys.add(objectKey)) continue
            keptWindows += window.copy(rect = window.rect.clamped(bounds))
        }
        val openIds = keptWindows.map { it.containerId }.toSet()
        val primary = layout.primaryContainerId?.takeIf { it in openIds }
            ?: keptWindows.firstOrNull()?.containerId
        val secondary = layout.secondaryContainerId?.takeIf { it in openIds && it != primary }
        val wings = WingSlotSide.entries.map { side ->
            val existing = layout.wings.firstOrNull { it.side == side } ?: defaultWing(side)
            val objectId = existing.objectId?.takeIf { it.isValid && it.stableKey in availableKeys }
            WingPanelState(
                side = side,
                module = existing.module,
                objectId = objectId,
                open = existing.open,
            )
        }
        val keptClosed = layout.closedWindows.filter { record ->
            record.isValid &&
                record.objectId.stableKey in availableKeys &&
                record.containerId !in openIds &&
                record.objectId.stableKey !in seenObjectKeys
        }.distinctBy { it.containerId }.map { it.copy(rect = it.rect.clamped(bounds)) }
        return SpaceLayout(
            bounds = bounds,
            windows = keptWindows,
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            wings = wings,
            closedWindows = keptClosed,
        )
    }
}

enum class SpaceDecodeFailure {
    EMPTY,
    MALFORMED,
    UNSUPPORTED_VERSION,
    INVALID_STRUCTURE,
}

sealed interface SpaceLayoutDecodeResult {
    val layout: SpaceLayout

    data class Decoded(override val layout: SpaceLayout) : SpaceLayoutDecodeResult

    data class Degraded(
        override val layout: SpaceLayout,
        val reason: SpaceDecodeFailure,
    ) : SpaceLayoutDecodeResult
}

object SpaceLayoutCodec {
    fun encode(layout: SpaceLayout): String {
        val safe = if (layout.bounds.isValid) layout.bounds else SpaceLayoutBounds()
        val lines = mutableListOf(SPACE_LAYOUT_SCHEMA)
        lines += "bounds|${safe.width}|${safe.height}|${safe.minWindowWidth}|${safe.minWindowHeight}"
        layout.primaryContainerId?.let { lines += "primary|${encodeSpaceField(it)}" }
        layout.secondaryContainerId?.let { lines += "secondary|${encodeSpaceField(it)}" }
        layout.windows.forEach { window ->
            lines += listOf(
                "window",
                encodeSpaceField(window.containerId),
                window.objectId.kind.name,
                encodeSpaceField(window.objectId.source),
                encodeSpaceField(window.objectId.id),
                window.rect.x.toString(),
                window.rect.y.toString(),
                window.rect.width.toString(),
                window.rect.height.toString(),
            ).joinToString("|")
        }
        WingSlotSide.entries.forEach { side ->
            val wing = layout.wing(side)
            val objectFields = wing.objectId?.let {
                listOf("obj", it.kind.name, encodeSpaceField(it.source), encodeSpaceField(it.id))
            } ?: listOf("none", "-", "-", "-")
            lines += (listOf(
                "wing",
                wing.side.name,
                wing.module.name,
                wing.open.toString(),
            ) + objectFields).joinToString("|")
        }
        layout.closedWindows.forEach { record ->
            lines += listOf(
                "closed",
                encodeSpaceField(record.containerId),
                record.objectId.kind.name,
                encodeSpaceField(record.objectId.source),
                encodeSpaceField(record.objectId.id),
                record.rect.x.toString(),
                record.rect.y.toString(),
                record.rect.width.toString(),
                record.rect.height.toString(),
                record.wasSecondary.toString(),
            ).joinToString("|")
        }
        return lines.joinToString("\n")
    }

    fun decode(raw: String): SpaceLayoutDecodeResult {
        val safeDefault = SpaceLayout.safeDefault()
        fun degradedMalformed(): SpaceLayoutDecodeResult.Degraded =
            SpaceLayoutDecodeResult.Degraded(safeDefault, SpaceDecodeFailure.MALFORMED)
        if (raw.isBlank()) {
            return SpaceLayoutDecodeResult.Degraded(safeDefault, SpaceDecodeFailure.EMPTY)
        }
        val lines = raw.trim('\r', '\n').split('\n').map { it.trimEnd('\r') }
        val header = lines.firstOrNull().orEmpty()
        if (header != SPACE_LAYOUT_SCHEMA) {
            val reason = if (header.startsWith("space-layout/")) {
                SpaceDecodeFailure.UNSUPPORTED_VERSION
            } else {
                SpaceDecodeFailure.MALFORMED
            }
            return SpaceLayoutDecodeResult.Degraded(safeDefault, reason)
        }
        var bounds: SpaceLayoutBounds? = null
        var primary: String? = null
        var secondary: String? = null
        var primarySeen = false
        var secondarySeen = false
        val windows = mutableListOf<BoundWindow>()
        val wings = mutableMapOf<WingSlotSide, WingPanelState>()
        val closed = mutableListOf<ClosedWindowRecord>()
        for (line in lines.drop(1)) {
            if (line.isEmpty()) continue
            val parts = line.split("|")
            when (parts[0]) {
                "bounds" -> {
                    if (bounds != null || parts.size != 5) {
                        return SpaceLayoutDecodeResult.Degraded(safeDefault, SpaceDecodeFailure.MALFORMED)
                    }
                    val parsed = SpaceLayoutBounds(
                        width = parts[1].toIntOrNull() ?: return degradedMalformed(),
                        height = parts[2].toIntOrNull() ?: return degradedMalformed(),
                        minWindowWidth = parts[3].toIntOrNull() ?: return degradedMalformed(),
                        minWindowHeight = parts[4].toIntOrNull() ?: return degradedMalformed(),
                    )
                    if (!parsed.isValid) return degradedMalformed()
                    bounds = parsed
                }

                "primary", "secondary" -> {
                    if (parts.size != 2) return degradedMalformed()
                    val value = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    if (value.isBlank()) return degradedMalformed()
                    if (parts[0] == "primary") {
                        if (primarySeen) return degradedMalformed()
                        primarySeen = true
                        primary = value
                    } else {
                        if (secondarySeen) return degradedMalformed()
                        secondarySeen = true
                        secondary = value
                    }
                }

                "window" -> {
                    if (parts.size != 9) return degradedMalformed()
                    val containerId = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    val objectId = decodeObjectId(parts[2], parts[3], parts[4]) ?: return degradedMalformed()
                    val x = parts[5].toIntOrNull() ?: return degradedMalformed()
                    val y = parts[6].toIntOrNull() ?: return degradedMalformed()
                    val width = parts[7].toIntOrNull() ?: return degradedMalformed()
                    val height = parts[8].toIntOrNull() ?: return degradedMalformed()
                    if (containerId.isBlank()) return degradedMalformed()
                    windows += BoundWindow(containerId, objectId, WindowRect(x, y, width, height))
                }

                "wing" -> {
                    if (parts.size != 8) return degradedMalformed()
                    val side = WingSlotSide.entries.firstOrNull { it.name == parts[1] } ?: return degradedMalformed()
                    val module = WingSlotModule.entries.firstOrNull { it.name == parts[2] } ?: return degradedMalformed()
                    val open = parts[3].toBooleanStrictOrNull() ?: return degradedMalformed()
                    val objectId = when (parts[4]) {
                        "none" -> {
                            if (parts[5] != "-" || parts[6] != "-" || parts[7] != "-") return degradedMalformed()
                            null
                        }

                        "obj" -> decodeObjectId(parts[5], parts[6], parts[7]) ?: return degradedMalformed()
                        else -> return degradedMalformed()
                    }
                    if (wings.containsKey(side)) return degradedMalformed()
                    wings[side] = WingPanelState(side, module, objectId, open)
                }

                "closed" -> {
                    if (parts.size != 10) return degradedMalformed()
                    val containerId = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    val objectId = decodeObjectId(parts[2], parts[3], parts[4]) ?: return degradedMalformed()
                    val x = parts[5].toIntOrNull() ?: return degradedMalformed()
                    val y = parts[6].toIntOrNull() ?: return degradedMalformed()
                    val width = parts[7].toIntOrNull() ?: return degradedMalformed()
                    val height = parts[8].toIntOrNull() ?: return degradedMalformed()
                    val wasSecondary = parts[9].toBooleanStrictOrNull() ?: return degradedMalformed()
                    if (containerId.isBlank()) return degradedMalformed()
                    closed += ClosedWindowRecord(containerId, objectId, WindowRect(x, y, width, height), wasSecondary)
                }

                else -> return degradedMalformed()
            }
        }
        val parsedBounds = bounds ?: return degradedMalformed()
        if (wings.keys != WingSlotSide.entries.toSet()) return degradedMalformed()
        val layout = SpaceLayout(
            bounds = parsedBounds,
            windows = windows.map { it.copy(rect = it.rect.clamped(parsedBounds)) },
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            wings = WingSlotSide.entries.map { wings.getValue(it) },
            closedWindows = closed.map { it.copy(rect = it.rect.clamped(parsedBounds)) },
        )
        if (!layout.isValidStructure) {
            return SpaceLayoutDecodeResult.Degraded(safeDefault, SpaceDecodeFailure.INVALID_STRUCTURE)
        }
        return SpaceLayoutDecodeResult.Decoded(layout)
    }
}

data class PlaybackCheckpoint(
    val objectId: SpatialObjectId,
    val positionMs: Long,
    val durationMs: Long,
    val wasPlaying: Boolean,
) {
    val isValid: Boolean
        get() = objectId.isValid && durationMs > 0L && positionMs in 0L..durationMs

    companion object {
        /**
         * Builds a checkpoint only from real, range-valid playback telemetry. Missing media
         * identity, unloaded default telemetry (position 0 / default duration), zero/invalid
         * duration, or an out-of-range position yields `null` (unavailable) instead of
         * fabricating a zero position.
         */
        fun fromCinema(cinema: CinemaPlaybackState, mediaObjectId: SpatialObjectId?): PlaybackCheckpoint? {
            if (mediaObjectId == null || !mediaObjectId.isValid) return null
            if (isDefaultCinemaTelemetry(cinema)) return null
            if (cinema.durationMs <= 0L) return null
            if (cinema.positionMs < 0L || cinema.positionMs > cinema.durationMs) return null
            return PlaybackCheckpoint(
                objectId = mediaObjectId,
                positionMs = cinema.positionMs,
                durationMs = cinema.durationMs,
                wasPlaying = cinema.isPlaying,
            )
        }
    }
}

data class PendingDecision(
    val requestId: String,
    val payloadSha256: String,
) {
    val isValid: Boolean
        get() = requestId.isNotBlank() && payloadSha256.isNotBlank()
}

enum class SpaceLeaveTrigger {
    FOCUS_LOST,
    HOME,
    BACKGROUND,
    SCENE_SWITCH,
}

data class SpaceSnapshot(
    val snapshotId: String,
    val trigger: SpaceLeaveTrigger,
    val sceneId: String,
    val capturedAtMs: Long,
    val expiresAtMs: Long,
    val layout: SpaceLayout,
    val selectedObject: SpatialObjectId? = null,
    val playback: PlaybackCheckpoint? = null,
    val pendingDecision: PendingDecision? = null,
) {
    val isComplete: Boolean
        get() = snapshotId.isNotBlank() &&
            sceneId.isNotBlank() &&
            capturedAtMs >= 0L &&
            expiresAtMs >= capturedAtMs &&
            layout.isValidStructure &&
            (selectedObject == null || selectedObject.isValid) &&
            (playback == null || playback.isValid) &&
            (pendingDecision == null || pendingDecision.isValid)

    fun isExpired(nowMs: Long): Boolean = nowMs > expiresAtMs
}

object SpaceLeaveSnapshotFactory {
    const val DEFAULT_TTL_MS: Long = 30L * 60L * 1000L

    fun capture(
        snapshotId: String,
        trigger: SpaceLeaveTrigger,
        sceneId: String,
        nowMs: Long,
        ttlMs: Long = DEFAULT_TTL_MS,
        layout: SpaceLayout,
        selectedObject: SpatialObjectId? = null,
        playback: PlaybackCheckpoint? = null,
        pendingDecision: PendingDecision? = null,
    ): SpaceSnapshot {
        val safeLayout = if (layout.isValidStructure) layout else SpaceLayout.safeDefault()
        val safeNow = nowMs.coerceAtLeast(0L)
        val safeTtl = ttlMs.coerceAtLeast(0L)
        return SpaceSnapshot(
            snapshotId = snapshotId.trim(),
            trigger = trigger,
            sceneId = sceneId.trim(),
            capturedAtMs = safeNow,
            expiresAtMs = safeNow + safeTtl,
            layout = safeLayout,
            selectedObject = selectedObject?.takeIf { it.isValid },
            playback = playback?.takeIf { it.isValid },
            pendingDecision = pendingDecision?.takeIf { it.isValid },
        )
    }
}

sealed interface SpaceSnapshotDecodeResult {
    data class Decoded(val snapshot: SpaceSnapshot) : SpaceSnapshotDecodeResult

    data class Degraded(val reason: SpaceDecodeFailure) : SpaceSnapshotDecodeResult
}

object SpaceSnapshotCodec {
    fun encode(snapshot: SpaceSnapshot): String {
        val lines = mutableListOf(
            SPACE_SNAPSHOT_SCHEMA,
            "snapshot|${encodeSpaceField(snapshot.snapshotId)}",
            "trigger|${snapshot.trigger.name}",
            "scene|${encodeSpaceField(snapshot.sceneId)}",
            "captured|${snapshot.capturedAtMs}",
            "expires|${snapshot.expiresAtMs}",
            "selected|${encodeObjectRecord(snapshot.selectedObject)}",
            "playback|${encodePlaybackRecord(snapshot.playback)}",
            "pending|${encodePendingRecord(snapshot.pendingDecision)}",
            "layout|${encodeSpaceField(SpaceLayoutCodec.encode(snapshot.layout))}",
        )
        return lines.joinToString("\n")
    }

    fun decode(raw: String): SpaceSnapshotDecodeResult {
        fun degradedMalformed(): SpaceSnapshotDecodeResult.Degraded =
            SpaceSnapshotDecodeResult.Degraded(SpaceDecodeFailure.MALFORMED)
        if (raw.isBlank()) return SpaceSnapshotDecodeResult.Degraded(SpaceDecodeFailure.EMPTY)
        val lines = raw.trim('\r', '\n').split('\n').map { it.trimEnd('\r') }
        val header = lines.firstOrNull().orEmpty()
        if (header != SPACE_SNAPSHOT_SCHEMA) {
            val reason = if (header.startsWith("space-snapshot/")) {
                SpaceDecodeFailure.UNSUPPORTED_VERSION
            } else {
                SpaceDecodeFailure.MALFORMED
            }
            return SpaceSnapshotDecodeResult.Degraded(reason)
        }
        var snapshotId: String? = null
        var trigger: SpaceLeaveTrigger? = null
        var sceneId: String? = null
        var capturedAtMs: Long? = null
        var expiresAtMs: Long? = null
        var selected: SpatialObjectId? = null
        var selectedSeen = false
        var playback: PlaybackCheckpoint? = null
        var playbackSeen = false
        var pending: PendingDecision? = null
        var pendingSeen = false
        var layout: SpaceLayout? = null
        for (line in lines.drop(1)) {
            if (line.isEmpty()) continue
            val parts = line.split("|")
            when (parts[0]) {
                "snapshot" -> {
                    if (snapshotId != null || parts.size != 2) return degradedMalformed()
                    val value = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    if (value.isBlank()) return degradedMalformed()
                    snapshotId = value
                }

                "trigger" -> {
                    if (trigger != null || parts.size != 2) return degradedMalformed()
                    trigger = SpaceLeaveTrigger.entries.firstOrNull { it.name == parts[1] } ?: return degradedMalformed()
                }

                "scene" -> {
                    if (sceneId != null || parts.size != 2) return degradedMalformed()
                    val value = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    if (value.isBlank()) return degradedMalformed()
                    sceneId = value
                }

                "captured" -> {
                    if (capturedAtMs != null || parts.size != 2) return degradedMalformed()
                    capturedAtMs = parts[1].toLongOrNull() ?: return degradedMalformed()
                }

                "expires" -> {
                    if (expiresAtMs != null || parts.size != 2) return degradedMalformed()
                    expiresAtMs = parts[1].toLongOrNull() ?: return degradedMalformed()
                }

                "selected" -> {
                    if (selectedSeen) return degradedMalformed()
                    selectedSeen = true
                    if (parts.size == 2 && parts[1] == "none") {
                        selected = null
                    } else if (parts.size == 5 && parts[1] == "obj") {
                        selected = decodeObjectId(parts[2], parts[3], parts[4]) ?: return degradedMalformed()
                    } else {
                        return degradedMalformed()
                    }
                }

                "playback" -> {
                    if (playbackSeen) return degradedMalformed()
                    playbackSeen = true
                    if (parts.size == 2 && parts[1] == "none") {
                        playback = null
                    } else if (parts.size == 8 && parts[1] == "obj") {
                        val objectId = decodeObjectId(parts[2], parts[3], parts[4]) ?: return degradedMalformed()
                        val position = parts[5].toLongOrNull() ?: return degradedMalformed()
                        val duration = parts[6].toLongOrNull() ?: return degradedMalformed()
                        val wasPlaying = parts[7].toBooleanStrictOrNull() ?: return degradedMalformed()
                        val checkpoint = PlaybackCheckpoint(objectId, position, duration, wasPlaying)
                        if (!checkpoint.isValid) return degradedMalformed()
                        playback = checkpoint
                    } else {
                        return degradedMalformed()
                    }
                }

                "pending" -> {
                    if (pendingSeen) return degradedMalformed()
                    pendingSeen = true
                    if (parts.size == 2 && parts[1] == "none") {
                        pending = null
                    } else if (parts.size == 4 && parts[1] == "obj") {
                        val requestId = decodeSpaceField(parts[2]) ?: return degradedMalformed()
                        val payload = decodeSpaceField(parts[3]) ?: return degradedMalformed()
                        val decision = PendingDecision(requestId, payload)
                        if (!decision.isValid) return degradedMalformed()
                        pending = decision
                    } else {
                        return degradedMalformed()
                    }
                }

                "layout" -> {
                    if (layout != null || parts.size != 2) return degradedMalformed()
                    val encodedLayout = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    when (val decoded = SpaceLayoutCodec.decode(encodedLayout)) {
                        is SpaceLayoutDecodeResult.Decoded -> layout = decoded.layout
                        is SpaceLayoutDecodeResult.Degraded ->
                            return SpaceSnapshotDecodeResult.Degraded(decoded.reason)
                    }
                }

                else -> return degradedMalformed()
            }
        }
        if (!selectedSeen || !playbackSeen || !pendingSeen) return degradedMalformed()
        val snapshot = SpaceSnapshot(
            snapshotId = snapshotId ?: return degradedMalformed(),
            trigger = trigger ?: return degradedMalformed(),
            sceneId = sceneId ?: return degradedMalformed(),
            capturedAtMs = capturedAtMs ?: return degradedMalformed(),
            expiresAtMs = expiresAtMs ?: return degradedMalformed(),
            layout = layout ?: return degradedMalformed(),
            selectedObject = selected,
            playback = playback,
            pendingDecision = pending,
        )
        if (!snapshot.isComplete) {
            return SpaceSnapshotDecodeResult.Degraded(SpaceDecodeFailure.INVALID_STRUCTURE)
        }
        return SpaceSnapshotDecodeResult.Decoded(snapshot)
    }

    private fun encodeObjectRecord(objectId: SpatialObjectId?): String =
        if (objectId == null) {
            "none"
        } else {
            listOf(
                "obj",
                objectId.kind.name,
                encodeSpaceField(objectId.source),
                encodeSpaceField(objectId.id),
            ).joinToString("|")
        }

    private fun encodePlaybackRecord(checkpoint: PlaybackCheckpoint?): String =
        if (checkpoint == null) {
            "none"
        } else {
            listOf(
                "obj",
                checkpoint.objectId.kind.name,
                encodeSpaceField(checkpoint.objectId.source),
                encodeSpaceField(checkpoint.objectId.id),
                checkpoint.positionMs.toString(),
                checkpoint.durationMs.toString(),
                checkpoint.wasPlaying.toString(),
            ).joinToString("|")
        }

    private fun encodePendingRecord(decision: PendingDecision?): String =
        if (decision == null) {
            "none"
        } else {
            listOf(
                "obj",
                encodeSpaceField(decision.requestId),
                encodeSpaceField(decision.payloadSha256),
            ).joinToString("|")
        }
}

enum class ReentryAvailability {
    ONLINE,
    OFFLINE,
    PENDING_DECISION,
}

enum class ReentryStatus {
    RESTORED,
    OFFLINE_RETAINED,
    PENDING_DECISION_HELD,
    DEGRADED_SAFE_DEFAULT,
}

enum class ReentryDegradeReason {
    SNAPSHOT_INCOMPLETE,
    SNAPSHOT_EXPIRED,
    NO_VALID_LAYOUT_OBJECTS,
}

enum class SpaceReentryEffect {
    RESTORE_LAYOUT,
    RESTORE_SELECTION,
    RESTORE_PLAYBACK_POSITION,
    SURFACE_OFFLINE,
    RETAIN_SNAPSHOT,
    HOLD_PENDING_DECISION,
}

data class ReentryOutcome(
    val status: ReentryStatus,
    val online: Boolean,
    val layout: SpaceLayout,
    val selectedObject: SpatialObjectId?,
    val playback: PlaybackCheckpoint?,
    val pendingDecision: PendingDecision?,
    val decisionAutoApproved: Boolean,
    val autoPlay: Boolean,
    val retainedSnapshot: SpaceSnapshot?,
    val degradedReason: ReentryDegradeReason? = null,
    val droppedWindowCount: Int = 0,
    val effects: List<SpaceReentryEffect> = emptyList(),
    val alreadyApplied: Boolean = false,
)

data class SpaceReentryRequest(
    val snapshot: SpaceSnapshot,
    val availability: ReentryAvailability,
    val availableObjects: Set<SpatialObjectId>,
    val nowMs: Long,
)

data class SpaceReentryLedgerEntry(
    val snapshotId: String,
    val availability: ReentryAvailability,
    val status: ReentryStatus,
    val effects: List<SpaceReentryEffect>,
)

data class SpaceReentrySession(
    val appliedOutcomes: Map<String, ReentryOutcome> = emptyMap(),
    val ledger: List<SpaceReentryLedgerEntry> = emptyList(),
)

data class SpaceReentryResult(
    val session: SpaceReentrySession,
    val outcome: ReentryOutcome,
    val ledgerAppended: Boolean,
)

/**
 * Tri-state re-entry engine.
 *
 * - ONLINE restores the sanitized snapshot (layout, selection, playback checkpoint) with
 *   auto-play disabled.
 * - OFFLINE surfaces offline state and retains the snapshot without restoring or pretending
 *   the workspace is online.
 * - PENDING_DECISION restores presentation state, keeps the pending decision held, never
 *   auto-approves it and never replays old operations/writes/commands.
 * - Repeated re-entry for the same snapshot + availability is idempotent: no duplicate
 *   effects or ledger entries. The idempotency key is structurally encoded from the
 *   availability, escaped snapshot identity fields, validity/expiry state, and the
 *   available-object fingerprint, so a changed object set or crossing the expiry boundary
 *   recomputes instead of reusing a stale outcome.
 */
object SpaceReentryEngine {
    fun reenter(session: SpaceReentrySession, request: SpaceReentryRequest): SpaceReentryResult {
        val key = sessionKey(request)
        val cached = session.appliedOutcomes[key]
        if (cached != null) {
            val repeated = cached.copy(effects = emptyList(), alreadyApplied = true)
            return SpaceReentryResult(session = session, outcome = repeated, ledgerAppended = false)
        }
        val outcome = computeOutcome(request)
        val nextSession = SpaceReentrySession(
            appliedOutcomes = session.appliedOutcomes + (key to outcome),
            ledger = session.ledger + SpaceReentryLedgerEntry(
                snapshotId = request.snapshot.snapshotId,
                availability = request.availability,
                status = outcome.status,
                effects = outcome.effects,
            ),
        )
        return SpaceReentryResult(session = nextSession, outcome = outcome, ledgerAppended = true)
    }

    private fun sessionKey(request: SpaceReentryRequest): String {
        val snapshot = request.snapshot
        val availableFingerprint = request.availableObjects
            .map { encodeSpaceField(it.stableKey) }
            .sorted()
            .joinToString("|")
        return listOf(
            request.availability.name,
            encodeSpaceField(snapshot.snapshotId),
            encodeSpaceField(snapshot.sceneId),
            snapshot.capturedAtMs.toString(),
            snapshot.expiresAtMs.toString(),
            snapshot.isComplete.toString(),
            snapshot.isExpired(request.nowMs).toString(),
            availableFingerprint,
        ).joinToString("|")
    }

    private fun computeOutcome(request: SpaceReentryRequest): ReentryOutcome {
        val snapshot = request.snapshot
        val safeBounds = SpaceLayoutBounds.safe(snapshot.layout.bounds)
        val offline = request.availability == ReentryAvailability.OFFLINE
        if (!snapshot.isComplete) {
            return degradedOutcome(snapshot, safeBounds, ReentryDegradeReason.SNAPSHOT_INCOMPLETE, online = !offline)
        }
        if (snapshot.isExpired(request.nowMs)) {
            return degradedOutcome(snapshot, safeBounds, ReentryDegradeReason.SNAPSHOT_EXPIRED, online = !offline)
        }
        if (offline) {
            val pending = snapshot.pendingDecision?.takeIf { it.isValid }
            val effects = buildList {
                add(SpaceReentryEffect.SURFACE_OFFLINE)
                add(SpaceReentryEffect.RETAIN_SNAPSHOT)
                if (pending != null) add(SpaceReentryEffect.HOLD_PENDING_DECISION)
            }
            return ReentryOutcome(
                status = ReentryStatus.OFFLINE_RETAINED,
                online = false,
                layout = SpaceLayout.safeDefault(safeBounds),
                selectedObject = null,
                playback = null,
                pendingDecision = pending,
                decisionAutoApproved = false,
                autoPlay = false,
                retainedSnapshot = snapshot,
                effects = effects,
            )
        }
        val sanitized = SpaceLayoutOps.sanitizeForObjects(snapshot.layout, request.availableObjects)
        val droppedWindows = snapshot.layout.windows.size - sanitized.windows.size
        if (snapshot.layout.windows.isNotEmpty() && sanitized.windows.isEmpty()) {
            return degradedOutcome(snapshot, sanitized.bounds, ReentryDegradeReason.NO_VALID_LAYOUT_OBJECTS)
        }
        val availableKeys = request.availableObjects.map { it.stableKey }.toSet()
        val selected = snapshot.selectedObject?.takeIf { it.isValid && it.stableKey in availableKeys }
        val playback = snapshot.playback?.takeIf { it.isValid && it.objectId.stableKey in availableKeys }
        val pending = snapshot.pendingDecision?.takeIf { it.isValid }
        if (request.availability == ReentryAvailability.PENDING_DECISION && pending == null) {
            return degradedOutcome(snapshot, sanitized.bounds, ReentryDegradeReason.SNAPSHOT_INCOMPLETE)
        }
        val effects = buildList {
            add(SpaceReentryEffect.RESTORE_LAYOUT)
            if (selected != null) add(SpaceReentryEffect.RESTORE_SELECTION)
            if (playback != null) add(SpaceReentryEffect.RESTORE_PLAYBACK_POSITION)
            if (pending != null) add(SpaceReentryEffect.HOLD_PENDING_DECISION)
        }
        return ReentryOutcome(
            status = if (request.availability == ReentryAvailability.PENDING_DECISION) {
                ReentryStatus.PENDING_DECISION_HELD
            } else {
                ReentryStatus.RESTORED
            },
            online = true,
            layout = sanitized,
            selectedObject = selected,
            playback = playback,
            pendingDecision = pending,
            decisionAutoApproved = false,
            autoPlay = false,
            retainedSnapshot = snapshot,
            degradedReason = null,
            droppedWindowCount = droppedWindows,
            effects = effects,
        )
    }

    private fun degradedOutcome(
        snapshot: SpaceSnapshot,
        bounds: SpaceLayoutBounds,
        reason: ReentryDegradeReason,
        online: Boolean = true,
    ): ReentryOutcome = ReentryOutcome(
        status = ReentryStatus.DEGRADED_SAFE_DEFAULT,
        online = online,
        layout = SpaceLayout.safeDefault(bounds),
        selectedObject = null,
        playback = null,
        pendingDecision = null,
        decisionAutoApproved = false,
        autoPlay = false,
        retainedSnapshot = snapshot,
        degradedReason = reason,
        droppedWindowCount = snapshot.layout.windows.size,
        effects = emptyList(),
    )
}

data class PreservedSceneState(
    val sceneId: String,
    val layout: SpaceLayout,
    val selectedObject: SpatialObjectId?,
    val playback: PlaybackCheckpoint?,
    val pendingDecision: PendingDecision?,
)

data class SpaceSceneState(
    val activeSceneId: String,
    val layout: SpaceLayout,
    val selectedObject: SpatialObjectId? = null,
    val playback: PlaybackCheckpoint? = null,
    val pendingDecision: PendingDecision? = null,
    val preservedScenes: Map<String, PreservedSceneState> = emptyMap(),
)

/**
 * SPACE-03 local preservation: switching outer scenes or workbench tabs (scene ids such as
 * "scene:cave" or "tab:cinema") stashes the active layout/selection/playback checkpoint and
 * restores the target's preserved state without dropping playback position or auto-approving
 * pending decisions.
 */
object SpaceSceneSwitch {
    fun switchScene(
        state: SpaceSceneState,
        targetSceneId: String,
        availableObjects: Set<SpatialObjectId>,
    ): SpaceSceneState {
        val targetId = targetSceneId.trim()
        if (targetId.isEmpty() || targetId == state.activeSceneId) return state
        val current = PreservedSceneState(
            sceneId = state.activeSceneId,
            layout = state.layout,
            selectedObject = state.selectedObject,
            playback = state.playback,
            pendingDecision = state.pendingDecision,
        )
        val preserved = state.preservedScenes + (state.activeSceneId to current)
        val target = preserved[targetId]
            ?: return state.copy(
                activeSceneId = targetId,
                pendingDecision = null,
                preservedScenes = preserved,
            )
        val availableKeys = availableObjects.map { it.stableKey }.toSet()
        val sanitized = SpaceLayoutOps.sanitizeForObjects(target.layout, availableObjects)
        val layout = if (target.layout.windows.isNotEmpty() && sanitized.windows.isEmpty()) {
            SpaceLayout.safeDefault(sanitized.bounds)
        } else {
            sanitized
        }
        return SpaceSceneState(
            activeSceneId = targetId,
            layout = layout,
            selectedObject = target.selectedObject?.takeIf { it.isValid && it.stableKey in availableKeys },
            playback = target.playback?.takeIf { it.isValid && it.objectId.stableKey in availableKeys },
            pendingDecision = target.pendingDecision?.takeIf { it.isValid },
            preservedScenes = preserved,
        )
    }
}

/**
 * State-layer bridge from the existing [WorkspaceState] reducer into the SPACE layout/restore
 * models. It maps currently open OS containers to stable business-object identities and reads
 * playback only when the cinema window is open and its telemetry is valid.
 */
object SpaceWorkspaceBridge {
    const val SOURCE_WORKSPACE = "workspace"

    fun agentObjectId(agentId: String): SpatialObjectId =
        SpatialObjectId(SpatialObjectKind.AGENT_SESSION, SOURCE_WORKSPACE, agentId)

    fun cinemaMediaObjectId(cinema: CinemaPlaybackState): SpatialObjectId? {
        val sourceUrl = cinema.sourceUrl.trim()
        if (sourceUrl.isEmpty()) return null
        if (sourceUrl.any { it.isWhitespace() || it.isISOControl() }) return null
        return SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", sourceUrl)
    }

    fun containerObjectId(state: WorkspaceState, containerId: String): SpatialObjectId? = when (containerId) {
        WorkspaceContainerId.MAIN_PLANAR ->
            state.agents.firstOrNull { it.id == state.activeAgentId }?.let { agentObjectId(it.id) }

        WorkspaceContainerId.AUX_LOG_PLANAR ->
            SpatialObjectId(SpatialObjectKind.STREAM_TARGET, SOURCE_WORKSPACE, "stream-main")

        WorkspaceContainerId.CINEMA_PLAYER_PLANAR -> cinemaMediaObjectId(state.cinemaState)

        WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR -> {
            val url = state.dashboardWebUrl.trim()
            if (url.isEmpty()) null else SpatialObjectId(SpatialObjectKind.DASHBOARD, "web-panel", url)
        }

        WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR ->
            SpatialObjectId(SpatialObjectKind.TOOL_SURFACE, "builtin", "devtools-console")

        WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC ->
            SpatialObjectId(SpatialObjectKind.TOOL_SURFACE, "builtin", "asset-preview")

        else -> SpatialObjectId(SpatialObjectKind.TOOL_SURFACE, SOURCE_WORKSPACE, containerId)
    }

    fun captureLayout(
        state: WorkspaceState,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
    ): SpaceLayout {
        val safeBounds = SpaceLayoutBounds.safe(bounds)
        val sortedContainerIds = state.openWindowIds.filter { it.isNotBlank() }.sorted()
        val windows = mutableListOf<BoundWindow>()
        val usedObjectKeys = mutableSetOf<String>()
        for (containerId in sortedContainerIds) {
            val objectId = containerObjectId(state, containerId) ?: continue
            if (!objectId.isValid) continue
            if (!usedObjectKeys.add(objectId.stableKey)) continue
            val rect = if (containerId == WorkspaceContainerId.MAIN_PLANAR) {
                WindowRect(48, 48, safeBounds.width - 96, safeBounds.height - 96)
            } else {
                val cascade = (windows.size % 6) * 32
                WindowRect(
                    96 + cascade,
                    72 + cascade,
                    (safeBounds.width * 2) / 5,
                    (safeBounds.height * 2) / 3,
                )
            }.clamped(safeBounds)
            windows += BoundWindow(containerId, objectId, rect)
        }
        val primary = windows.firstOrNull { it.containerId == WorkspaceContainerId.MAIN_PLANAR }?.containerId
            ?: windows.firstOrNull()?.containerId
        val secondary = windows.firstOrNull { it.containerId != primary }?.containerId
        val wings = listOf(
            WingPanelState(WingSlotSide.LEFT, state.leftWingModule, null, state.leftWingVisible),
            WingPanelState(WingSlotSide.RIGHT, state.rightWingModule, null, state.rightWingVisible),
        )
        return SpaceLayout(
            bounds = safeBounds,
            windows = windows,
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            wings = wings,
            closedWindows = emptyList(),
        )
    }

    fun captureSelection(state: WorkspaceState): SpatialObjectId? =
        state.agents.firstOrNull { it.id == state.activeAgentId }?.let { agentObjectId(it.id) }

    fun capturePlayback(state: WorkspaceState): PlaybackCheckpoint? {
        if (WorkspaceContainerId.CINEMA_PLAYER_PLANAR !in state.openWindowIds) return null
        val media = cinemaMediaObjectId(state.cinemaState) ?: return null
        return PlaybackCheckpoint.fromCinema(state.cinemaState, media)
    }

    fun captureSnapshot(
        state: WorkspaceState,
        snapshotId: String,
        trigger: SpaceLeaveTrigger,
        nowMs: Long,
        ttlMs: Long = SpaceLeaveSnapshotFactory.DEFAULT_TTL_MS,
        sceneId: String = state.activeEnvironmentPackId,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
        pendingDecision: PendingDecision? = null,
    ): SpaceSnapshot = SpaceLeaveSnapshotFactory.capture(
        snapshotId = snapshotId,
        trigger = trigger,
        sceneId = sceneId,
        nowMs = nowMs,
        ttlMs = ttlMs,
        layout = captureLayout(state, bounds),
        selectedObject = captureSelection(state),
        playback = capturePlayback(state),
        pendingDecision = pendingDecision,
    )
}

private fun isDefaultCinemaTelemetry(cinema: CinemaPlaybackState): Boolean {
    val defaults = CinemaPlaybackState()
    return cinema.positionMs == defaults.positionMs && cinema.durationMs == defaults.durationMs
}

private fun encodeSpaceField(value: String): String {
    if (value.none { it == '%' || it == '|' || it == '\n' || it == '\r' }) return value
    val builder = StringBuilder(value.length + 8)
    for (ch in value) {
        when (ch) {
            '%' -> builder.append("%25")
            '|' -> builder.append("%7C")
            '\n' -> builder.append("%0A")
            '\r' -> builder.append("%0D")
            else -> builder.append(ch)
        }
    }
    return builder.toString()
}

private fun decodeSpaceField(value: String): String? {
    if (!value.contains('%')) return value
    val builder = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        val ch = value[index]
        if (ch != '%') {
            builder.append(ch)
            index += 1
            continue
        }
        if (index + 2 >= value.length) return null
        val hex = value.substring(index + 1, index + 3).uppercase(Locale.US)
        when (hex) {
            "25" -> builder.append('%')
            "7C" -> builder.append('|')
            "0A" -> builder.append('\n')
            "0D" -> builder.append('\r')
            else -> return null
        }
        index += 3
    }
    return builder.toString()
}

private fun decodeObjectId(kindRaw: String, sourceRaw: String, idRaw: String): SpatialObjectId? {
    val kind = SpatialObjectKind.entries.firstOrNull { it.name == kindRaw } ?: return null
    val source = decodeSpaceField(sourceRaw) ?: return null
    val id = decodeSpaceField(idRaw) ?: return null
    val objectId = SpatialObjectId(kind, source, id)
    return objectId.takeIf { it.isValid }
}
