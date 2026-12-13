package com.spatialworkbench.agentworkbench

import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Placement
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
import com.spatialworkbench.agentworkbench.content.CinemaPlayerWindow
import com.spatialworkbench.agentworkbench.content.DetachedWingWindow
import com.spatialworkbench.agentworkbench.content.DevToolsWindow
import com.spatialworkbench.agentworkbench.content.HomePage
import com.spatialworkbench.agentworkbench.content.StreamSurfaceWindow
import com.spatialworkbench.agentworkbench.content.VisualDashboardWindow
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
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
            defaultSize = WindowContainerSize(width = 860.dp, height = 540.dp),
            resizeType = ContainerResizeType.ContentMinSize,
            defaultResizeRestriction = ContainerResizeRestriction.NonUniformResizable,
            enableMaterialBackground = true,
        ) {
            PicoTheme {
                StreamSurfaceWindow(bundle = this.bundle)
            }
        }

        // 3. Spatial Cinema entertainment window (hardware-decoded video + theater dimming).
        WindowContainer(
            id = WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 900.dp, height = 540.dp),
            resizeType = ContainerResizeType.ContentMinSize,
            defaultResizeRestriction = ContainerResizeRestriction.NonUniformResizable,
            enableMaterialBackground = true,
        ) {
            PicoTheme {
                CinemaPlayerWindow()
            }
        }

        // 4. Multi-instance Visual Application Dashboard & Spatial WebView window.
        WindowContainer(
            id = WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 860.dp, height = 580.dp),
            resizeType = ContainerResizeType.ContentMinSize,
            defaultResizeRestriction = ContainerResizeRestriction.NonUniformResizable,
            enableMaterialBackground = true,
        ) {
            PicoTheme {
                VisualDashboardWindow(bundle = this.bundle)
            }
        }

        // 5. Built-in low-level Spatial DevTools & MR Anchor Console.
        WindowContainer(
            id = WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 820.dp, height = 560.dp),
            resizeType = ContainerResizeType.ContentMinSize,
            defaultResizeRestriction = ContainerResizeRestriction.NonUniformResizable,
            enableMaterialBackground = true,
        ) {
            PicoTheme {
                DevToolsWindow()
            }
        }

        // 5b. Detached Left & Right Wing Windows (freely movable, resizable, closable OS windows matching 16:9 HomePage height).
        WindowContainer(
            id = WorkspaceContainerId.LEFT_WING_WINDOW,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 360.dp, height = 630.dp),
            resizeType = ContainerResizeType.ContentMinSize,
            defaultResizeRestriction = ContainerResizeRestriction.NonUniformResizable,
            enableMaterialBackground = true,
            placement = {
                val main = containers.firstOrNull { it.id == WorkspaceContainerId.MAIN_PLANAR }
                if (main != null) Placement.left(main, 12.dp) else Placement.none()
            },
        ) {
            PicoTheme {
                DetachedWingWindow(side = WingSlotSide.LEFT)
            }
        }

        WindowContainer(
            id = WorkspaceContainerId.RIGHT_WING_WINDOW,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 360.dp, height = 630.dp),
            resizeType = ContainerResizeType.ContentMinSize,
            defaultResizeRestriction = ContainerResizeRestriction.NonUniformResizable,
            enableMaterialBackground = true,
            placement = {
                val main = containers.firstOrNull { it.id == WorkspaceContainerId.MAIN_PLANAR }
                if (main != null) Placement.right(main, 12.dp) else Placement.none()
            },
        ) {
            PicoTheme {
                DetachedWingWindow(side = WingSlotSide.RIGHT)
            }
        }

        // 6. Independent 3D Volumetric container (freely movable & uniformly scalable 3D object,
        //    mixable alongside Planar streaming/cinema/dashboard windows and Stage).
        WindowContainer(
            id = WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC,
            form = Form.Volumetric,
            defaultSize = WindowContainerSize(width = 640.dp, height = 640.dp, depth = 640.dp),
            resizeType = ContainerResizeType.ContentMinSize,
            defaultResizeRestriction = ContainerResizeRestriction.UniformResizable,
            volumeAlignment = VolumeAlignment.Gravity,
            enableMaterialBackground = false,
        ) {
            PicoTheme {
                AssetVolumeWindow()
            }
        }

        // 7a. Full-VR 360° dynamic 3D Stage (stageStyle = Full).
        Stage(
            id = WorkspaceContainerId.IMMERSIVE_STAGE,
            upperLimbRenderMode = UpperLimbRenderMode.Visible,
        ) {
            PicoTheme {
                AgentSpaceStage()
            }
        }

        // 7b. Dedicated Mixed-Reality VST Passthrough Stage (stageStyle = Mixed).
        // Separate Stage ID ensures PICO OS 6 never reuses a cached Full-VR Stage container
        // when switching from 360° VR back into live real-world MR passthrough overlay.
        Stage(
            id = WorkspaceContainerId.MR_MIXED_STAGE,
            upperLimbRenderMode = UpperLimbRenderMode.Visible,
        ) {
            PicoTheme {
                AgentSpaceStage()
            }
        }
    }
