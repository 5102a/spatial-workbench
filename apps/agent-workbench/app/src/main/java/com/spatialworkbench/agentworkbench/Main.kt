package com.spatialworkbench.agentworkbench

import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.pico.spatial.ui.foundation.dsl.VolumeAlignment
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.resize.ContainerResizeRestriction
import com.pico.spatial.ui.platform.resize.ContainerResizeType
import com.spatialworkbench.agentworkbench.content.AgentSpaceStage
import com.spatialworkbench.agentworkbench.content.AssetVolumeWindow
import com.spatialworkbench.agentworkbench.content.HomePage
import com.spatialworkbench.agentworkbench.content.StreamSurfaceWindow
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // 1. Primary Planar workbench (Shared Space default, freely movable & resizable).
        DefaultWindowContainer {
            PicoTheme {
                HomePage()
            }
        }

        // 2. Multi-instance Planar streaming windows (freely movable & non-uniformly resizable,
        //    with linked mouse, gesture drag, and keyboard forwarding).
        WindowContainer(
            id = WorkspaceContainerId.AUX_LOG_PLANAR,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 960.dp, height = 640.dp),
            resizeType = ContainerResizeType.ContentMinSize,
            defaultResizeRestriction = ContainerResizeRestriction.NonUniformResizable,
            enableMaterialBackground = true,
        ) {
            PicoTheme {
                StreamSurfaceWindow(bundle = this.bundle)
            }
        }

        // 3. Independent 3D Volumetric container (freely movable & uniformly scalable 3D object,
        //    mixable alongside Planar streaming windows and Stage).
        WindowContainer(
            id = WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC,
            form = Form.Volumetric,
            defaultSize = WindowContainerSize(width = 760.dp, height = 760.dp, depth = 760.dp),
            resizeType = ContainerResizeType.ContentMinSize,
            defaultResizeRestriction = ContainerResizeRestriction.UniformResizable,
            volumeAlignment = VolumeAlignment.Gravity,
            enableMaterialBackground = false,
        ) {
            PicoTheme {
                AssetVolumeWindow()
            }
        }

        // 4. Multi-theme dynamic 3D Stage (MR Mixed or VR Full) with app-stateful props & panels.
        Stage(
            id = WorkspaceContainerId.IMMERSIVE_STAGE,
            upperLimbRenderMode = UpperLimbRenderMode.Visible,
        ) {
            PicoTheme {
                AgentSpaceStage()
            }
        }
    }
