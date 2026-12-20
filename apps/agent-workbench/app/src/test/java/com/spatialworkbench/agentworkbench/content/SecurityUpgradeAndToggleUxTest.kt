package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.agentworkbench.platform.AGENT_SECURITY_SCHEMA_VERSION
import com.spatialworkbench.agentworkbench.platform.AgentRuntimeSettings
import com.spatialworkbench.agentworkbench.platform.resolveSecurityPrefsForLoad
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
    fun upgradeNoticeGatePresentsWithoutConsumingUntilAcknowledged() {
        var pending = true
        var consumeCalls = 0
        val gate = SecurityUpgradeNoticeGate(
            isPending = { pending },
            consume = {
                consumeCalls++
                pending = false
            },
        )

        assertTrue("Pending notice must be presented on load", gate.resolveVisible(savedVisible = false))
        assertTrue("Unconfirmed notice must keep the pending flag", pending)
        assertEquals("Presenting must not consume before user confirmation", 0, consumeCalls)
        assertFalse("Same gate must not present twice", gate.resolveVisible(savedVisible = false))

        // Configuration recreation restores visible state with a fresh gate instance.
        val recreatedGate = SecurityUpgradeNoticeGate(
            isPending = { pending },
            consume = {
                consumeCalls++
                pending = false
            },
        )
        assertTrue(
            "Recreated gate must keep a restored visible notice",
            recreatedGate.resolveVisible(savedVisible = true),
        )
        assertEquals("Recomposition/recreation must not consume pending flag", 0, consumeCalls)
        assertTrue(pending)

        // Leaving the section before confirmation keeps the pending flag for the next visit.
        assertTrue(gate.resolveVisible(savedVisible = true))
        assertEquals(0, consumeCalls)
        assertTrue(pending)

        // Explicit user confirmation is the only path that consumes the flag exactly once.
        assertTrue(recreatedGate.acknowledge())
        assertEquals(1, consumeCalls)
        assertFalse("Acknowledging must clear pending", pending)
        assertFalse("Acknowledged gate must not present again", recreatedGate.resolveVisible(savedVisible = false))
        assertFalse("Acknowledged gate must not re-show restored state", recreatedGate.resolveVisible(savedVisible = true))
        assertFalse("Acknowledge must be idempotent", recreatedGate.acknowledge())
        assertEquals(1, consumeCalls)
    }

    @Test
    fun upgradeNoticeGateDoesNothingWhenNoNoticeIsPending() {
        var consumeCalls = 0
        val gate = SecurityUpgradeNoticeGate(
            isPending = { false },
            consume = { consumeCalls++ },
        )
        assertFalse(gate.resolveVisible(savedVisible = false))
        assertFalse(gate.shouldPresentOnLoad())
        assertFalse("No pending notice means acknowledge must not consume", gate.acknowledge())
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

    @Test
    fun securityToggleDispatchWiresConfirmedEnableAndImmediateDisableIntoPersistedSettings() {
        var settings = AgentRuntimeSettings()
        var updateCalls = 0
        val updateSettings: ((AgentRuntimeSettings) -> AgentRuntimeSettings) -> Unit = { transform ->
            updateCalls++
            settings = transform(settings)
        }
        var uiState = SecurityToggleUiState()

        // Single tap while off only opens confirmation and never writes settings.
        val (pending, showEffect) = dispatchSecurityToggleEffect(
            state = uiState,
            event = SecurityToggleEvent.ToggleRequested(SecurityToggleKind.A2A_HOST, currentlyEnabled = false),
            updateSettings = updateSettings,
        )
        uiState = pending
        assertEquals(SecurityToggleKind.A2A_HOST, uiState.pending)
        assertEquals(SecurityToggleEffect.ShowConfirmation(SecurityToggleKind.A2A_HOST), showEffect)
        assertEquals(0, updateCalls)
        assertFalse(settings.a2aHostEnabled)

        // Explicit confirmation persists through updateSettings (AgentRuntimePrefsStore path).
        val (afterConfirm, enableEffect) = dispatchSecurityToggleEffect(
            state = uiState,
            event = SecurityToggleEvent.ConfirmEnable,
            updateSettings = updateSettings,
        )
        uiState = afterConfirm
        assertEquals(SecurityToggleEffect.EnableNow(SecurityToggleKind.A2A_HOST), enableEffect)
        assertEquals(1, updateCalls)
        assertTrue(settings.a2aHostEnabled)
        assertFalse(settings.allowRemoteControl)

        val reloadedEnabled = resolveSecurityPrefsForLoad(
            storedA2aHostEnabled = settings.a2aHostEnabled,
            storedAllowRemoteControl = settings.allowRemoteControl,
            storedSchemaVersion = AGENT_SECURITY_SCHEMA_VERSION,
            hasExistingPreferences = true,
        )
        assertTrue(reloadedEnabled.a2aHostEnabled)
        assertFalse(reloadedEnabled.allowRemoteControl)
        assertFalse(reloadedEnabled.needsMigration)
        assertFalse(reloadedEnabled.upgradeNoticePending)

        // Disabling an enabled toggle writes immediately without confirmation.
        val (afterDisable, disableEffect) = dispatchSecurityToggleEffect(
            state = uiState,
            event = SecurityToggleEvent.ToggleRequested(SecurityToggleKind.A2A_HOST, currentlyEnabled = true),
            updateSettings = updateSettings,
        )
        uiState = afterDisable
        assertEquals(SecurityToggleUiState(), uiState)
        assertEquals(SecurityToggleEffect.DisableNow(SecurityToggleKind.A2A_HOST), disableEffect)
        assertEquals(2, updateCalls)
        assertFalse(settings.a2aHostEnabled)

        val reloadedDisabled = resolveSecurityPrefsForLoad(
            storedA2aHostEnabled = settings.a2aHostEnabled,
            storedAllowRemoteControl = settings.allowRemoteControl,
            storedSchemaVersion = AGENT_SECURITY_SCHEMA_VERSION,
            hasExistingPreferences = true,
        )
        assertFalse(reloadedDisabled.a2aHostEnabled)

        // Cancelling confirmation never calls updateSettings.
        val (cancelled, cancelEffect) = dispatchSecurityToggleEffect(
            state = SecurityToggleUiState(pending = SecurityToggleKind.ALLOW_REMOTE_CONTROL),
            event = SecurityToggleEvent.Cancel,
            updateSettings = updateSettings,
        )
        assertEquals(SecurityToggleUiState(), cancelled)
        assertEquals(SecurityToggleEffect.DismissConfirmation, cancelEffect)
        assertEquals(2, updateCalls)
    }
}
