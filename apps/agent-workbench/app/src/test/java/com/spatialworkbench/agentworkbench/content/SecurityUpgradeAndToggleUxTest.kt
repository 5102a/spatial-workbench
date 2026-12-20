package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.agentworkbench.platform.AgentRuntimeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for HITL P1-C Controls -> Nova & A2A security upgrade notice and toggle UX.
 */
class SecurityUpgradeAndToggleUxTest {
    @Test
    fun upgradeNoticeGatePresentsOnceAndConsumesPendingFlag() {
        var pending = true
        var consumeCalls = 0
        val gate = SecurityUpgradeNoticeGate(
            isPending = { pending },
            consume = {
                consumeCalls++
                pending = false
            },
        )

        assertTrue("Pending notice must be presented on load", gate.shouldPresentOnLoad())
        assertEquals(1, consumeCalls)
        assertFalse("Consuming the notice must clear pending", pending)
        assertFalse("Notice must never be presented twice", gate.shouldPresentOnLoad())
        assertEquals(1, consumeCalls)
    }

    @Test
    fun upgradeNoticeGateDoesNothingWhenNoNoticeIsPending() {
        var consumeCalls = 0
        val gate = SecurityUpgradeNoticeGate(
            isPending = { false },
            consume = { consumeCalls++ },
        )
        assertFalse(gate.shouldPresentOnLoad())
        assertFalse(gate.shouldPresentOnLoad())
        assertEquals(0, consumeCalls)
    }

    @Test
    fun securityTogglesDefaultOffAndEnablingRequiresExplicitConfirmation() {
        val defaults = AgentRuntimeSettings()
        assertFalse("a2aHostEnabled must default off", defaults.a2aHostEnabled)
        assertFalse("allowRemoteControl must default off", defaults.allowRemoteControl)

        // Single tap while off must only ask for confirmation, never change settings.
        val (pendingState, showEffect) = SecurityToggleSpec.reduce(
            SecurityToggleUiState(),
            SecurityToggleEvent.ToggleRequested(SecurityToggleKind.A2A_HOST, currentlyEnabled = false),
        )
        assertEquals(SecurityToggleKind.A2A_HOST, pendingState.pending)
        assertEquals(SecurityToggleEffect.ShowConfirmation(SecurityToggleKind.A2A_HOST), showEffect)
        assertEquals(defaults, SecurityToggleSpec.apply(defaults, showEffect!!))
        assertFalse(defaults.a2aHostEnabled)

        // Explicit second confirmation is what actually enables the toggle.
        val (confirmedState, enableEffect) = SecurityToggleSpec.reduce(
            pendingState,
            SecurityToggleEvent.ConfirmEnable,
        )
        assertNull(confirmedState.pending)
        assertEquals(SecurityToggleEffect.EnableNow(SecurityToggleKind.A2A_HOST), enableEffect)
        val enabledA2a = SecurityToggleSpec.apply(defaults, enableEffect!!)
        assertTrue(enabledA2a.a2aHostEnabled)
        assertFalse("Confirming one toggle must not enable the other", enabledA2a.allowRemoteControl)

        // Same flow for remote control.
        val (remotePending, remoteShowEffect) = SecurityToggleSpec.reduce(
            SecurityToggleUiState(),
            SecurityToggleEvent.ToggleRequested(SecurityToggleKind.ALLOW_REMOTE_CONTROL, currentlyEnabled = false),
        )
        assertEquals(SecurityToggleKind.ALLOW_REMOTE_CONTROL, remotePending.pending)
        assertEquals(SecurityToggleEffect.ShowConfirmation(SecurityToggleKind.ALLOW_REMOTE_CONTROL), remoteShowEffect)
        val (_, remoteEnableEffect) = SecurityToggleSpec.reduce(remotePending, SecurityToggleEvent.ConfirmEnable)
        assertEquals(SecurityToggleEffect.EnableNow(SecurityToggleKind.ALLOW_REMOTE_CONTROL), remoteEnableEffect)
        val enabledRemote = SecurityToggleSpec.apply(defaults, remoteEnableEffect!!)
        assertTrue(enabledRemote.allowRemoteControl)
        assertFalse(enabledRemote.a2aHostEnabled)
    }

    @Test
    fun disablingSecurityToggleTakesEffectImmediately() {
        val bothOn = AgentRuntimeSettings(a2aHostEnabled = true, allowRemoteControl = true)

        val (stateA, effectA) = SecurityToggleSpec.reduce(
            SecurityToggleUiState(pending = SecurityToggleKind.ALLOW_REMOTE_CONTROL),
            SecurityToggleEvent.ToggleRequested(SecurityToggleKind.A2A_HOST, currentlyEnabled = true),
        )
        assertNull("Disabling must clear any pending confirmation", stateA.pending)
        assertEquals(SecurityToggleEffect.DisableNow(SecurityToggleKind.A2A_HOST), effectA)
        val afterA2aOff = SecurityToggleSpec.apply(bothOn, effectA!!)
        assertFalse(afterA2aOff.a2aHostEnabled)
        assertTrue(afterA2aOff.allowRemoteControl)

        val (stateB, effectB) = SecurityToggleSpec.reduce(
            SecurityToggleUiState(),
            SecurityToggleEvent.ToggleRequested(SecurityToggleKind.ALLOW_REMOTE_CONTROL, currentlyEnabled = true),
        )
        assertNull(stateB.pending)
        assertEquals(SecurityToggleEffect.DisableNow(SecurityToggleKind.ALLOW_REMOTE_CONTROL), effectB)
        val afterRemoteOff = SecurityToggleSpec.apply(afterA2aOff, effectB!!)
        assertFalse(afterRemoteOff.a2aHostEnabled)
        assertFalse(afterRemoteOff.allowRemoteControl)
    }

    @Test
    fun cancelDismissesConfirmationWithoutChangingSettings() {
        val settings = AgentRuntimeSettings()
        val pending = SecurityToggleUiState(pending = SecurityToggleKind.A2A_HOST)
        val (cancelled, cancelEffect) = SecurityToggleSpec.reduce(pending, SecurityToggleEvent.Cancel)
        assertNull(cancelled.pending)
        assertEquals(SecurityToggleEffect.DismissConfirmation, cancelEffect)
        assertEquals(settings, SecurityToggleSpec.apply(settings, cancelEffect!!))

        val (noPendingState, noEffect) = SecurityToggleSpec.reduce(
            SecurityToggleUiState(),
            SecurityToggleEvent.ConfirmEnable,
        )
        assertNull(noPendingState.pending)
        assertNull(noEffect)
    }
}
