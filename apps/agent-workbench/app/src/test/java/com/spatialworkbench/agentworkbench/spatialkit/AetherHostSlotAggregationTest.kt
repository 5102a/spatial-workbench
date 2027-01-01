package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Host connectivity aggregate over multiple stream slots: one disconnecting or connecting
 * window must not flip the workbench offline while another slot is still connected, and a
 * disposed slot must stop contributing to the aggregate.
 */
class AetherHostSlotAggregationTest {
    @Test
    fun slotAggregationKeepsWorkbenchOnlineWhileAnySlotConnected() = withCleanStore {
        SpatialWorkspaceStore.updateAetherHost {
            it.copy(hostId = "host-paired", hostName = "Paired PC", directAddr = "10.0.0.2")
        }
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connected)
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connecting)
        assertEquals("host-paired", SpatialWorkspaceStore.aetherHost.value.hostId)

        SpatialWorkspaceStore.updateAetherHostSlot("stream_slot_1") {
            it.copy(hostId = "host-paired", hostName = "Paired PC", connected = true)
        }
        assertTrue(SpatialWorkspaceStore.aetherHost.value.connected)
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connecting)

        // Second slot is still connecting: aggregate stays connected, identity stays on the live slot.
        SpatialWorkspaceStore.updateAetherHostSlot("cockpit_pc_left_wing") {
            it.copy(hostId = "host-left", hostName = "Left PC", connected = false, connecting = true)
        }
        assertTrue(SpatialWorkspaceStore.aetherHost.value.connected)
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connecting)
        assertEquals("Paired PC", SpatialWorkspaceStore.aetherHost.value.hostName)

        // First slot drops while second is still connecting: offline-but-connecting, not connected.
        SpatialWorkspaceStore.updateAetherHostSlot("stream_slot_1") {
            it.copy(connected = false, connecting = false)
        }
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connected)
        assertTrue(SpatialWorkspaceStore.aetherHost.value.connecting)
        assertEquals("Left PC", SpatialWorkspaceStore.aetherHost.value.hostName)

        // Second slot connects: online again.
        SpatialWorkspaceStore.updateAetherHostSlot("cockpit_pc_left_wing") {
            it.copy(connected = true, connecting = false)
        }
        assertTrue(SpatialWorkspaceStore.aetherHost.value.connected)
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connecting)
    }

    @Test
    fun clearingAndResetRemoveSlotContributions() = withCleanStore {
        SpatialWorkspaceStore.updateAetherHost { it.copy(hostId = "host-paired", hostName = "Paired PC") }
        SpatialWorkspaceStore.updateAetherHostSlot("stream_slot_1") {
            it.copy(hostId = "host-paired", hostName = "Paired PC", connected = true)
        }
        SpatialWorkspaceStore.updateAetherHostSlot("stream_slot_2") {
            it.copy(hostId = "host-paired", hostName = "Paired PC", connected = true)
        }
        assertTrue(SpatialWorkspaceStore.aetherHost.value.connected)

        SpatialWorkspaceStore.clearAetherHostSlot("stream_slot_1")
        assertTrue("remaining connected slot keeps aggregate online", SpatialWorkspaceStore.aetherHost.value.connected)

        SpatialWorkspaceStore.clearAetherHostSlot("stream_slot_2")
        assertFalse("no connected slot left", SpatialWorkspaceStore.aetherHost.value.connected)
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connecting)
        assertEquals("host-paired", SpatialWorkspaceStore.aetherHost.value.hostId)

        // Clearing an unknown slot is a no-op.
        SpatialWorkspaceStore.clearAetherHostSlot("missing_slot")
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connected)

        SpatialWorkspaceStore.updateAetherHostSlot("stream_slot_1") { it.copy(connected = true) }
        assertTrue(SpatialWorkspaceStore.aetherHost.value.connected)
        SpatialWorkspaceStore.reset()
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connected)
        assertEquals("", SpatialWorkspaceStore.aetherHost.value.hostId)
    }

    @Test
    fun basePairingEntryStillConnectsWithoutSlots() = withCleanStore {
        SpatialWorkspaceStore.updateAetherHost { it.copy(hostId = "host-paired", connected = true) }
        assertTrue(SpatialWorkspaceStore.aetherHost.value.connected)
        SpatialWorkspaceStore.updateAetherHostSlot("stream_slot_1") {
            it.copy(hostId = "host-paired", connected = false, connecting = true)
        }
        assertTrue(SpatialWorkspaceStore.aetherHost.value.connected)
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connecting)
        SpatialWorkspaceStore.updateAetherHost { it.copy(connected = false) }
        assertFalse(SpatialWorkspaceStore.aetherHost.value.connected)
        assertTrue(SpatialWorkspaceStore.aetherHost.value.connecting)
    }

    private fun withCleanStore(block: () -> Unit) {
        SpatialWorkspaceStore.reset(WorkspaceState.initial())
        try {
            block()
        } finally {
            SpatialWorkspaceStore.reset(WorkspaceState.initial())
        }
    }
}
