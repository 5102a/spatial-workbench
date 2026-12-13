package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-scoped reactive store shared across Spatial containers (Planar WindowContainer,
 * Volumetric WindowContainer, and Stage) so UI panels and 3D entities stay bidirectionally synced.
 */
object SpatialWorkspaceStore {
    private val mutableState = MutableStateFlow(WorkspaceState.initial())
    val state: StateFlow<WorkspaceState> = mutableState.asStateFlow()

    fun dispatch(action: WorkspaceAction): WorkspaceState {
        var nextState = mutableState.value
        mutableState.update { current ->
            WorkspaceReducer.reduce(current, action).also { nextState = it }
        }
        return nextState
    }

    fun reset(initialState: WorkspaceState = WorkspaceState.initial()) {
        mutableState.value = initialState
    }
}
