package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState

@Composable
fun HomePage() {
    var state by remember { mutableStateOf(WorkspaceState.initial()) }
    val dispatch: (WorkspaceAction) -> Unit = { action ->
        state = WorkspaceReducer.reduce(state, action)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Spatial Workbench · AI Agent",
                    color = PicoTheme.colorScheme.labelPrimary,
                    style = PicoTheme.typography.titleLarge,
                )
                Text(
                    text = state.spaceModeLabel,
                    color = PicoTheme.colorScheme.labelSecondary,
                    style = PicoTheme.typography.labelLarge,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val hasAuxLog = WorkspaceContainerId.AUX_LOG_PLANAR in state.openWindowIds
                Button(
                    onClick = {
                        dispatch(
                            if (hasAuxLog) {
                                WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.AUX_LOG_PLANAR)
                            } else {
                                WorkspaceAction.OpenAuxWindow(
                                    containerId = WorkspaceContainerId.AUX_LOG_PLANAR,
                                    form = WorkspaceContainerForm.PLANAR,
                                )
                            }
                        )
                    }
                ) {
                    Text(if (hasAuxLog) "Close Aux Panel" else "Planar Slot")
                }

                val hasVolume = WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC in state.openWindowIds
                Button(
                    onClick = {
                        dispatch(
                            if (hasVolume) {
                                WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC)
                            } else {
                                WorkspaceAction.OpenAuxWindow(
                                    containerId = WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC,
                                    form = WorkspaceContainerForm.VOLUMETRIC,
                                )
                            }
                        )
                    }
                ) {
                    Text(if (hasVolume) "Close 3D Volume" else "Volumetric Slot")
                }

                Button(
                    onClick = {
                        dispatch(
                            if (state.isInImmersiveSpace) {
                                WorkspaceAction.ExitStage
                            } else {
                                WorkspaceAction.EnterStage(StageImmersionMode.MIXED)
                            }
                        )
                    }
                ) {
                    Text(if (state.isInImmersiveSpace) "Exit Stage" else "Stage Slot")
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .width(280.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(PicoTheme.colorScheme.fillSecondary)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Agents",
                    color = PicoTheme.colorScheme.labelPrimary,
                    style = PicoTheme.typography.titleMedium,
                )

                state.agents.forEach { agent ->
                    val selected = agent.id == state.activeAgent.id
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (selected) PicoTheme.colorScheme.fillPrimary
                                else PicoTheme.colorScheme.fillTertiary
                            )
                            .padding(14.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "${agent.name} · ${agent.status.name}",
                                color = PicoTheme.colorScheme.labelPrimary,
                                style = PicoTheme.typography.titleSmall,
                            )
                            Text(
                                text = agent.role,
                                color = PicoTheme.colorScheme.labelSecondary,
                                style = PicoTheme.typography.labelMedium,
                            )
                            if (!selected) {
                                Button(onClick = { dispatch(WorkspaceAction.SelectAgent(agent.id)) }) {
                                    Text("Focus")
                                }
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(PicoTheme.colorScheme.fillSecondary)
                    .padding(22.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                val active = state.activeAgent
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = active.name,
                        color = PicoTheme.colorScheme.labelPrimary,
                        style = PicoTheme.typography.headlineSmall,
                    )
                    Text(
                        text = "${active.role} · ${active.status.name}",
                        color = PicoTheme.colorScheme.labelSecondary,
                        style = PicoTheme.typography.titleSmall,
                    )
                    Text(
                        text = active.summary,
                        color = PicoTheme.colorScheme.labelPrimary,
                        style = PicoTheme.typography.labelLarge,
                    )

                    if (active.status == AgentSessionStatus.AWAITING_APPROVAL) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(onClick = { dispatch(WorkspaceAction.ApproveActiveAgent) }) {
                            Text("Approve & Run")
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(PicoTheme.colorScheme.fillTertiary)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Active containers: ${state.openWindowIds.sorted().joinToString(", ")}",
                        color = PicoTheme.colorScheme.labelPrimary,
                        style = PicoTheme.typography.labelLarge,
                    )
                    Text(
                        text = "Last event: ${state.lastEvent}",
                        color = PicoTheme.colorScheme.labelSecondary,
                        style = PicoTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}
