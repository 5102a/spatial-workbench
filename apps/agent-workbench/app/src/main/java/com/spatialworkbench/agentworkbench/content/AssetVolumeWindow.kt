package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEntityFactory
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialScenePalette
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVisualState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId

private const val VOLUME_CONTROL_BAR_ID = "volume_control_bar"

/**
 * Independent 3D Volumetric WindowContainer that can be freely moved, uniformly scaled,
 * and mixed alongside Planar stream windows and Stage immersive backdrops.
 */
@Composable
fun AssetVolumeWindow() {
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val state by SpatialWorkspaceStore.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val summary = remember(state) { AppRuntimeSummary.from(state) }
    var yawDegrees by remember { mutableFloatStateOf(24f) }

    val volumeHolder = remember { VolumeSceneResources() }
    DisposableEffect(Unit) {
        onDispose { volumeHolder.close() }
    }

    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectSpatialTapGesture(context = context, targetedToEntity = null) {
                    yawDegrees = (yawDegrees + 45f) % 360f
                }
            }
            .pointerInput(Unit) {
                detectSpatialDragGesture(context = context, targetedToEntity = null) { drag ->
                    yawDegrees = (yawDegrees + drag.dragAmount.x * 0.25f) % 360f
                }
            },
        initial = { content, attachments ->
            volumeHolder.ensureResources()

            // Primary USDZ 3D asset inside the volume.
            runCatching {
                Entity.loadSuspend(uriString = "asset://box.usdz")
            }.getOrNull()?.apply {
                setName("volume_usdz_asset")
                components[TransformComponent::class.java]?.apply {
                    setPosition(Vector3(0f, 0.04f, 0f))
                    setEulerAngles(EulerAngles(15f, yawDegrees, 0f))
                    scaleVector = Vector3(0.65f, 0.65f, 0.65f)
                }
                SpatialEntityFactory.attachInteractiveBox(this, Vector3(0.28f, 0.28f, 0.28f))
                volumeHolder.usdzEntity = this
                content.addEntity(this)
            }

            // Stateful app-health status beacon sitting under the 3D asset.
            val beacon = com.pico.spatial.core.ecs.ModelEntity(
                volumeHolder.plinthMesh!!,
                volumeHolder.materialFor(summary.visualState),
            ).apply {
                setName("volume_health_plinth")
                components[TransformComponent::class.java]?.setPosition(Vector3(0f, -0.18f, 0f))
            }
            volumeHolder.plinthEntity = beacon
            content.addEntity(beacon)

            attachments.entity(id = VOLUME_CONTROL_BAR_ID)?.apply {
                components[TransformComponent::class.java]?.setPosition(Vector3(0f, -0.28f, 0.22f))
                content.addEntity(this)
            }
        },
        update = { _, _ ->
            volumeHolder.usdzEntity?.components?.get(TransformComponent::class.java)?.setEulerAngles(
                EulerAngles(15f, yawDegrees, 0f),
            )
            volumeHolder.plinthEntity?.let { plinth ->
                SpatialEntityFactory.applyMaterial(
                    entity = plinth,
                    material = volumeHolder.materialFor(summary.visualState),
                    visible = true,
                )
            }
        },
        attachments = {
            AttachmentPanel(id = VOLUME_CONTROL_BAR_ID) {
                SpatialThemeProvider(
                    themeId = state.effectiveUiTheme,
                    eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
                ) {
                    val tokens = LocalSpatialThemeTokens.current
                    Column(
                        modifier = Modifier
                            .widthIn(max = 480.dp)
                            .fillMaxWidth()
                            .heightIn(min = 108.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .backgroundMaterial(true, Material.Regular)
                            .background(tokens.panelFill.toComposeColor(alphaScale = 0.72f))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = strings.volumeHeader(summary, state.activeAgent),
                            color = tokens.primaryText.toComposeColor(),
                            style = PicoTheme.typography.labelLarge,
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SpatialGlassButton(
                                text = strings.rotateButton,
                                variant = GlassButtonVariant.PRIMARY,
                                compact = true,
                                onClick = { yawDegrees = (yawDegrees + 45f) % 360f },
                            )
                            SpatialGlassButton(
                                text = strings.themeShortButton,
                                variant = GlassButtonVariant.SECONDARY,
                                compact = true,
                                onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleBackdropTheme) },
                            )
                            SpatialGlassButton(
                                text = strings.closeButton,
                                variant = GlassButtonVariant.SUBTLE,
                                compact = true,
                                onClick = {
                                    SpatialWorkspaceStore.dispatch(
                                        WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC),
                                    )
                                    navigator.closeWindowContainer()
                                },
                            )
                        }
                    }
                }
            }
        },
    )
}

private class VolumeSceneResources {
    var plinthMesh: MeshResource? = null
    private val materials = mutableMapOf<SpatialVisualState, UnlitMaterial>()
    var usdzEntity: Entity? = null
    var plinthEntity: Entity? = null

    fun ensureResources() {
        if (plinthMesh == null) {
            plinthMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.32f, 0.04f, 0.32f), "volume_plinth_mesh")
                .also { it.toGlobal() }
        }
        SpatialVisualState.entries.forEach { state ->
            if (state !in materials) {
                materials[state] = SpatialEntityFactory
                    .createUnlitMaterial(SpatialScenePalette.colorFor(state))
                    .also { it.toGlobal() }
            }
        }
    }

    fun materialFor(state: SpatialVisualState): UnlitMaterial = materials.getValue(state)

    fun close() {
        usdzEntity = null
        plinthEntity = null
        plinthMesh?.close()
        plinthMesh = null
        materials.values.forEach { it.close() }
        materials.clear()
    }
}
