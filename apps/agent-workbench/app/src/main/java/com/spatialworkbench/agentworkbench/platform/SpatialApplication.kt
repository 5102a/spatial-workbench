package com.spatialworkbench.agentworkbench.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.spatialworkbench.agentworkbench.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
