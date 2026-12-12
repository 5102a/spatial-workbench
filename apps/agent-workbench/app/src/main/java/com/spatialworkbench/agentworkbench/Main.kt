package com.spatialworkbench.agentworkbench

import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.spatialworkbench.agentworkbench.content.HomePage

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // Phase 1 entry: Planar DefaultWindowContainer in Shared Space.
        // Phase 2+ extension hooks: declare non-default WindowContainer(Form.Volumetric)
        // and Stage(...) here without replacing the primary planar workbench.
        DefaultWindowContainer {
            PicoTheme {
                HomePage()
            }
        }
    }
