package com.spatialworkbench.agentworkbench.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRuntimePrefsDefaultsTest {
    @Test
    fun runtimeSettingsDefaultsFailClosed() {
        val settings = AgentRuntimeSettings()
        assertFalse("A2A host must default off", settings.a2aHostEnabled)
        assertFalse("remote control must default off", settings.allowRemoteControl)
    }

    @Test
    fun explicitSettingsReenablePathsRemainExplicit() {
        val partial = AgentRuntimeSettings().copy(allowRemoteControl = true)
        assertTrue(partial.allowRemoteControl)
        assertFalse(partial.a2aHostEnabled)

        val full = AgentRuntimeSettings().copy(
            a2aHostEnabled = true,
            allowRemoteControl = true,
        )
        assertTrue(full.a2aHostEnabled)
        assertTrue(full.allowRemoteControl)
    }

    @Test
    fun legacyUpgradeForcesFailClosedAndQueuesOneTimeNotice() {
        val resolution = resolveSecurityPrefsForLoad(
            storedA2aHostEnabled = true,
            storedAllowRemoteControl = true,
            storedSchemaVersion = 0,
            hasExistingPreferences = true,
        )
        assertFalse(resolution.a2aHostEnabled)
        assertFalse(resolution.allowRemoteControl)
        assertTrue(resolution.needsMigration)
        assertTrue(resolution.upgradeNoticePending)
    }

    @Test
    fun freshInstallStartsFailClosedWithoutUpgradeNotice() {
        val resolution = resolveSecurityPrefsForLoad(
            storedA2aHostEnabled = false,
            storedAllowRemoteControl = false,
            storedSchemaVersion = 0,
            hasExistingPreferences = false,
        )
        assertFalse(resolution.a2aHostEnabled)
        assertFalse(resolution.allowRemoteControl)
        assertTrue(resolution.needsMigration)
        assertFalse(resolution.upgradeNoticePending)
    }

    @Test
    fun explicitReenableAfterMigrationIsPreservedOnReload() {
        val resolution = resolveSecurityPrefsForLoad(
            storedA2aHostEnabled = true,
            storedAllowRemoteControl = true,
            storedSchemaVersion = AGENT_SECURITY_SCHEMA_VERSION,
            hasExistingPreferences = true,
        )
        assertTrue(resolution.a2aHostEnabled)
        assertTrue(resolution.allowRemoteControl)
        assertFalse(resolution.needsMigration)
        assertFalse(resolution.upgradeNoticePending)
    }

    @Test
    fun migratedDefaultsStayClosedOnReload() {
        val resolution = resolveSecurityPrefsForLoad(
            storedA2aHostEnabled = false,
            storedAllowRemoteControl = false,
            storedSchemaVersion = AGENT_SECURITY_SCHEMA_VERSION,
            hasExistingPreferences = true,
        )
        assertFalse(resolution.a2aHostEnabled)
        assertFalse(resolution.allowRemoteControl)
        assertFalse(resolution.needsMigration)
        assertEquals(false, resolution.upgradeNoticePending)
    }

    @Test
    fun autoPairMissingSecurityFieldsFailClosedEvenWhenBaseEnabled() {
        val base = AgentRuntimeSettings(a2aHostEnabled = true, allowRemoteControl = true)
        val imported = applyAutoPairSecurityPrefs(
            base = base,
            explicitA2aHostEnabled = null,
            explicitAllowRemoteControl = null,
        )
        assertFalse("Missing a2aHostEnabled must fail closed", imported.a2aHostEnabled)
        assertFalse("Missing allowRemoteControl must fail closed", imported.allowRemoteControl)
        assertEquals(AgentRuntimeSettings.DEFAULT_AGENT_ID, imported.a2aAgentId)
        assertEquals(AgentRuntimeSettings.DEFAULT_AGENT_NAME, imported.a2aAgentName)
    }

    @Test
    fun autoPairExplicitSecurityFieldsAreHonored() {
        val base = AgentRuntimeSettings(a2aHostEnabled = false, allowRemoteControl = false)
        val imported = applyAutoPairSecurityPrefs(
            base = base,
            explicitA2aHostEnabled = true,
            explicitAllowRemoteControl = false,
        )
        assertTrue(imported.a2aHostEnabled)
        assertFalse(imported.allowRemoteControl)

        val partial = applyAutoPairSecurityPrefs(
            base = AgentRuntimeSettings(a2aHostEnabled = true, allowRemoteControl = true),
            explicitA2aHostEnabled = false,
            explicitAllowRemoteControl = null,
        )
        assertFalse(partial.a2aHostEnabled)
        assertFalse(partial.allowRemoteControl)
    }
}
