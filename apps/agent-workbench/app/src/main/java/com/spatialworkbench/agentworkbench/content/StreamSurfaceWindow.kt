package com.spatialworkbench.agentworkbench.content

import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.KeyModifier
import com.spatialworkbench.agentworkbench.input.NormalizedPoint
import com.spatialworkbench.agentworkbench.input.PointerAction
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Independent, freely movable and resizable Planar WindowContainer dedicated to remote desktop /
 * agent screen streaming with linked mouse, gesture drag, and keyboard forwarding.
 */
@Composable
fun StreamSurfaceWindow(bundle: Bundle? = null) {
    val state by SpatialWorkspaceStore.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val summary = remember(state) { AppRuntimeSummary.from(state) }
    val surface = state.surfaceState
    val navigator = LocalSpatialNavigator.current
    val streamIndex = bundle?.getInt("STREAM_INDEX", 1) ?: 1
    val streamTitle = bundle?.getString("STREAM_TITLE") ?: strings.streamTitleWithIndex(streamIndex)
    var streamDraft by remember { mutableStateOf("") }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val cursorText = String.format(Locale.US, "(%.2f, %.2f)", surface.cursor.x, surface.cursor.y)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "$streamTitle · ${strings.healthLabel(summary.health)}",
                    color = PicoTheme.colorScheme.labelPrimary,
                    style = PicoTheme.typography.titleMedium,
                )
                Text(
                    text = strings.streamSubtitle(cursorText, surface.hitCount, surface.activeButton),
                    color = PicoTheme.colorScheme.labelSecondary,
                    style = PicoTheme.typography.labelSmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val next = if (surface.activeButton == PointerButton.PRIMARY) {
                            PointerButton.SECONDARY
                        } else {
                            PointerButton.PRIMARY
                        }
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetPointerButton(next))
                    },
                ) {
                    Text(if (surface.activeButton == PointerButton.PRIMARY) strings.leftClickLabel else strings.rightClickLabel)
                }
                Button(
                    onClick = {
                        val nextIndex = state.openWindowIds.size + 1
                        val tag = "stream-$nextIndex"
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.OpenAuxWindow(
                                containerId = "${WorkspaceContainerId.AUX_LOG_PLANAR}:$tag",
                                form = WorkspaceContainerForm.PLANAR,
                            ),
                        )
                        navigator.openWindowContainer(
                            WorkspaceContainerId.AUX_LOG_PLANAR,
                            tag,
                            Bundle().apply { putInt("STREAM_INDEX", nextIndex) },
                        )
                    },
                ) {
                    Text(strings.addStreamButton)
                }
                Button(
                    onClick = {
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.AUX_LOG_PLANAR),
                        )
                        navigator.closeWindowContainer()
                    },
                ) {
                    Text(strings.closeButton)
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF101520))
                .onSizeChanged { canvasSize = it }
                .pointerInput(surface.activeButton, canvasSize) {
                    detectTapGestures { offset ->
                        val point = NormalizedPoint.fromSurface(
                            rawX = offset.x,
                            rawY = offset.y,
                            width = canvasSize.width.toFloat(),
                            height = canvasSize.height.toFloat(),
                        )
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.DispatchSurfaceInput(
                                RemoteInputEvent.Pointer(
                                    point = point,
                                    action = PointerAction.CLICK,
                                    button = surface.activeButton,
                                    modality = InputSourceModality.GESTURE_PINCH,
                                ),
                            ),
                        )
                    }
                }
                .pointerInput(canvasSize) {
                    detectDragGestures { change, _ ->
                        val point = NormalizedPoint.fromSurface(
                            rawX = change.position.x,
                            rawY = change.position.y,
                            width = canvasSize.width.toFloat(),
                            height = canvasSize.height.toFloat(),
                        )
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.DispatchSurfaceInput(
                                RemoteInputEvent.Pointer(
                                    point = point,
                                    action = PointerAction.MOVE,
                                    modality = InputSourceModality.VIRTUAL_MOUSE,
                                ),
                            ),
                        )
                    }
                }
                .pointerInput(canvasSize) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            if (event.type == PointerEventType.Move || event.type == PointerEventType.Scroll) {
                                val point = NormalizedPoint.fromSurface(
                                    rawX = change.position.x,
                                    rawY = change.position.y,
                                    width = canvasSize.width.toFloat(),
                                    height = canvasSize.height.toFloat(),
                                )
                                val action = if (event.type == PointerEventType.Scroll) {
                                    PointerAction.SCROLL
                                } else {
                                    PointerAction.MOVE
                                }
                                SpatialWorkspaceStore.dispatch(
                                    WorkspaceAction.DispatchSurfaceInput(
                                        RemoteInputEvent.Pointer(
                                            point = point,
                                            action = action,
                                            scrollDeltaY = if (action == PointerAction.SCROLL) change.scrollDelta.y else 0f,
                                            modality = InputSourceModality.HARDWARE_MOUSE,
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    surface.targets.take(2).forEach { target ->
                        val focused = surface.focusedTargetId == target.id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (focused) Color(0xFF2B6CB0) else Color(0xFF222D3F))
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = strings.remoteTargetLabel(target.id, target.label),
                                color = Color.White,
                                style = PicoTheme.typography.titleSmall,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF182130))
                        .padding(14.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "stream-buf> ${surface.remoteBuffer}_",
                        color = Color(0xFF7FD1AE),
                        style = PicoTheme.typography.labelLarge,
                    )
                    surface.committedLines.forEach { line ->
                        Text(
                            text = line,
                            color = Color(0xFFD7E2F0),
                            style = PicoTheme.typography.labelMedium,
                        )
                    }
                }
            }

            if (canvasSize.width > 0 && canvasSize.height > 0) {
                val cursorX = (surface.cursor.x * canvasSize.width).roundToInt() - 8
                val cursorY = (surface.cursor.y * canvasSize.height).roundToInt() - 8
                Box(
                    modifier = Modifier
                        .offset { IntOffset(cursorX, cursorY) }
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF38BDF8)),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = streamDraft,
                onValueChange = { streamDraft = it },
                placeholder = { Text(strings.streamPromptPlaceholder) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        sendStreamText(streamDraft, InputSourceModality.VIRTUAL_KEYBOARD)
                        streamDraft = ""
                    },
                ),
                modifier = Modifier
                    .weight(1f)
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Enter) {
                            sendStreamText(streamDraft, InputSourceModality.HARDWARE_KEYBOARD)
                            streamDraft = ""
                            true
                        } else if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
                            streamDraft = ""
                            SpatialWorkspaceStore.dispatch(
                                WorkspaceAction.DispatchSurfaceInput(
                                    RemoteInputEvent.KeyPress(
                                        keyName = "ESC",
                                        modality = InputSourceModality.HARDWARE_KEYBOARD,
                                    ),
                                ),
                            )
                            true
                        } else {
                            false
                        }
                    },
            )
            Button(
                onClick = {
                    sendStreamText(streamDraft.ifBlank { "ping-stream" }, InputSourceModality.VIRTUAL_KEYBOARD)
                    streamDraft = ""
                },
            ) {
                Text(strings.sendKeyButton)
            }
            Button(
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.DispatchSurfaceInput(
                            RemoteInputEvent.KeyPress(
                                keyName = "C",
                                modifiers = setOf(KeyModifier.CTRL),
                                modality = InputSourceModality.VIRTUAL_KEYBOARD,
                            ),
                        ),
                    )
                },
            ) {
                Text("Ctrl+C")
            }
        }
    }
}

private fun sendStreamText(text: String, modality: InputSourceModality) {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return
    SpatialWorkspaceStore.dispatch(
        WorkspaceAction.DispatchSurfaceInput(
            RemoteInputEvent.TextCommit(text = trimmed, modality = modality),
        ),
    )
    SpatialWorkspaceStore.dispatch(
        WorkspaceAction.DispatchSurfaceInput(
            RemoteInputEvent.KeyPress(keyName = "ENTER", modality = modality),
        ),
    )
}
