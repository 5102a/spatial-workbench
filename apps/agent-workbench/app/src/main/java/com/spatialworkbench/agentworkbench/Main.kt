package com.spatialworkbench.agentworkbench

import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.spatialworkbench.agentworkbench.content.AgentSpaceStage
import com.spatialworkbench.agentworkbench.content.HomePage
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // Default Shared Space entry: Planar AI Agent Workbench.
        DefaultWindowContainer {
            PicoTheme {
                HomePage()
            }
        }

        // Dynamic stateful 3D AI Agent space (Mixed MR or Full VR backdrop),
        // coexisting alongside the primary Planar workbench window.
        Stage(
            id = WorkspaceContainerId.IMMERSIVE_STAGE,
            upperLimbRenderMode = UpperLimbRenderMode.Visible,
        ) {
            PicoTheme {
                AgentSpaceStage()
            }
        }
    }
