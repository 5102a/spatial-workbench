package com.spatialworkbench.agentworkbench.content

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignSystemRegistry
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignThemeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDisplayScaleModeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEffectiveViewerConfigV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialHostViewerDefaultsV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPerHostViewerOverridesV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialQualityPresetV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialRoleDomainV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeAliasesV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.functionBody
import com.spatialworkbench.agentworkbench.spatialkit.locateAppFile
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP-03 Home/Cockpit design-system alignment (HomePage.kt + CockpitWingPanels.kt).
 *
 * Scope honesty: the module has no Robolectric and no compose-ui-test dependency, so the real
 * Compose runtime semantics tree (tab selection nodes, focus traversal, key dispatch) is NOT
 * verified here. These tests cover the pure control-center models plus source assertions on the
 * composables that wire them; the host/CI Android unit test job only proves the JVM-side contract.
 */
class HomeCockpitDesignSystemTest {
    @Test
    fun controlCenterRoleDomainsCoverFourDomainTabsAndEveryEntry() {
        val tabs = ControlCenterRoleDomains.tabs
        assertEquals(SpatialRoleDomainV2.entries.toList(), tabs.map { it.roleDomain })
        assertEquals(
            listOf(
                SpatialRoleDomainV2.VIEWER,
                SpatialRoleDomainV2.HOST,
                SpatialRoleDomainV2.APP,
                SpatialRoleDomainV2.DIAGNOSTICS,
            ),
            tabs.map { it.roleDomain },
        )
        tabs.forEach { tab ->
            assertEquals(tab, ControlCenterRoleDomains.tabFor(tab.roleDomain))
            assertTrue(tab.labelZh.isNotBlank())
            assertTrue(tab.labelEn.isNotBlank())
            assertTrue(tab.scopeZh.isNotBlank())
            assertTrue(tab.scopeEn.isNotBlank())
        }

        val viewerScope = ControlCenterRoleDomains.tabFor(SpatialRoleDomainV2.VIEWER).scopeEn
        assertTrue(viewerScope.contains("Controller-side only"))
        assertTrue(viewerScope.contains("never rewrites Host defaults"))
        val hostScope = ControlCenterRoleDomains.tabFor(SpatialRoleDomainV2.HOST).scopeEn
        assertTrue(hostScope.contains("read-only"))
        assertTrue(hostScope.contains("cannot override"))
        val diagnosticsScope = ControlCenterRoleDomains.tabFor(SpatialRoleDomainV2.DIAGNOSTICS).scopeEn
        assertTrue(diagnosticsScope.contains("changes no settings"))

        val byDomain = SpatialRoleDomainV2.entries.associateWith { ControlCenterRoleDomains.entriesFor(it) }
        byDomain.forEach { (domain, entries) ->
            assertTrue("$domain must expose at least one control-center entry", entries.isNotEmpty())
            entries.forEach { entry -> assertEquals(domain, entry.roleDomain) }
        }
        val flattened = byDomain.values.flatten()
        assertEquals(ControlCenterEntry.entries.size, flattened.size)
        assertEquals(ControlCenterEntry.entries.toSet(), flattened.toSet())
        ControlCenterEntry.entries.forEach { entry ->
            assertEquals(1, byDomain.values.count { entry in it })
            assertTrue(entry.id.isNotBlank())
            assertTrue(entry.labelZh.isNotBlank())
            assertTrue(entry.labelEn.isNotBlank())
        }
        val ids = ControlCenterEntry.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)

        // Legacy control-center entries must all still be reachable inside a role domain.
        val allEntries = ControlCenterEntry.entries.toSet()
        assertTrue(
            allEntries.containsAll(
                listOf(
                    ControlCenterEntry.VIEWER_EYE_RETICLE,
                    ControlCenterEntry.VIEWER_LONG_PINCH_RIGHT_CLICK,
                    ControlCenterEntry.VIEWER_SESSION_OVERRIDES,
                    ControlCenterEntry.VIEWER_PERSISTED_OVERRIDES,
                    ControlCenterEntry.HOST_DEFAULTS_READ_ONLY,
                    ControlCenterEntry.APP_ENVIRONMENT,
                    ControlCenterEntry.APP_THEME,
                    ControlCenterEntry.APP_COCKPIT_GEOMETRY,
                    ControlCenterEntry.APP_WINGS,
                    ControlCenterEntry.APP_FLOATING_WINDOWS,
                    ControlCenterEntry.APP_AGENT_A2A,
                    ControlCenterEntry.APP_LANGUAGE,
                    ControlCenterEntry.DIAGNOSTICS_CONSOLE,
                    ControlCenterEntry.DIAGNOSTICS_TELEMETRY,
                ),
            ),
        )
    }

    @Test
    fun viewerOverrideStateSeparatesSessionAndPersistedAndNeverWritesHostDefaults() {
        val hostDefaults = SpatialHostViewerDefaultsV2(
            qualityPreset = SpatialQualityPresetV2.BANDWIDTH_SAVER,
            targetFps = 45,
            displayScaleMode = SpatialDisplayScaleModeV2.FIT,
            enableAudio = true,
            enableClipboardSync = false,
            privacyScreen = false,
            viewOnly = true,
        )
        val hostSnapshot = hostDefaults.copy()

        val fresh = ViewerOverrideState()
        assertEquals(SpatialPerHostViewerOverridesV2.EMPTY, fresh.effectiveOverrides())
        ViewerOverrideField.entries.forEach { field ->
            assertEquals(ViewerOverrideInheritance.HOST_DEFAULT, fresh.inheritanceOf(field))
            assertNull(overrideValueLabel(fresh.effectiveOverrides(), field))
        }
        assertEquals(
            SpatialEffectiveViewerConfigV2(
                qualityPreset = hostSnapshot.qualityPreset,
                targetFps = hostSnapshot.targetFps,
                displayScaleMode = hostSnapshot.displayScaleMode,
                enableAudio = hostSnapshot.enableAudio,
                enableClipboardSync = hostSnapshot.enableClipboardSync,
                privacyScreen = hostSnapshot.privacyScreen,
                viewOnly = hostSnapshot.viewOnly,
            ),
            fresh.resolve(hostDefaults),
        )

        val persisted = SpatialPerHostViewerOverridesV2(
            targetFps = 90,
            displayScaleMode = SpatialDisplayScaleModeV2.ACTUAL,
            enableAudio = false,
        )
        val session = SpatialPerHostViewerOverridesV2(
            qualityPreset = SpatialQualityPresetV2.CODING_SHARP,
            targetFps = 120,
        )
        val state = ViewerOverrideState(session = session, persisted = persisted)

        val effective = state.effectiveOverrides()
        assertEquals(SpatialQualityPresetV2.CODING_SHARP, effective.qualityPreset)
        assertEquals(120, effective.targetFps)
        assertEquals(SpatialDisplayScaleModeV2.ACTUAL, effective.displayScaleMode)
        assertEquals(false, effective.enableAudio)
        assertNull(effective.enableClipboardSync)
        assertNull(effective.privacyScreen)
        assertNull(effective.viewOnly)
        assertEquals(ViewerOverrideInheritance.SESSION_OVERRIDE, state.inheritanceOf(ViewerOverrideField.QUALITY_PRESET))
        assertEquals(ViewerOverrideInheritance.SESSION_OVERRIDE, state.inheritanceOf(ViewerOverrideField.TARGET_FPS))
        assertEquals(ViewerOverrideInheritance.PERSISTED_OVERRIDE, state.inheritanceOf(ViewerOverrideField.ENABLE_AUDIO))
        assertEquals(ViewerOverrideInheritance.PERSISTED_OVERRIDE, state.inheritanceOf(ViewerOverrideField.DISPLAY_SCALE_MODE))
        assertEquals(ViewerOverrideInheritance.HOST_DEFAULT, state.inheritanceOf(ViewerOverrideField.ENABLE_CLIPBOARD_SYNC))
        assertEquals(ViewerOverrideInheritance.HOST_DEFAULT, state.inheritanceOf(ViewerOverrideField.PRIVACY_SCREEN))
        assertEquals(ViewerOverrideInheritance.HOST_DEFAULT, state.inheritanceOf(ViewerOverrideField.VIEW_ONLY))

        val resolved = state.resolve(hostDefaults)
        assertEquals(SpatialQualityPresetV2.CODING_SHARP, resolved.qualityPreset)
        assertEquals(120, resolved.targetFps)
        assertEquals(SpatialDisplayScaleModeV2.ACTUAL, resolved.displayScaleMode)
        assertEquals(false, resolved.enableAudio)
        assertEquals(hostSnapshot.enableClipboardSync, resolved.enableClipboardSync)
        assertEquals(hostSnapshot.privacyScreen, resolved.privacyScreen)
        assertEquals(hostSnapshot.viewOnly, resolved.viewOnly)
        assertEquals("Host defaults must stay untouched by resolve()", hostSnapshot, hostDefaults)

        // Only the remembered-on-this-device scope is serialized; session overrides never leave memory.
        val persistedJson = state.persistedWireJson()
        assertEquals(persisted, SpatialPerHostViewerOverridesV2.decodeWireJson(persistedJson))
        assertFalse(persistedJson.contains("quality_preset"))
        assertFalse(persistedJson.contains("120"))
        assertEquals("{}", ViewerOverrideState(session = session).persistedWireJson())

        val clearedSession = state.clearSession()
        assertEquals(SpatialPerHostViewerOverridesV2.EMPTY, clearedSession.session)
        assertEquals(persisted, clearedSession.persisted)
        assertEquals(90, clearedSession.effectiveOverrides().targetFps)
        assertEquals(ViewerOverrideInheritance.PERSISTED_OVERRIDE, clearedSession.inheritanceOf(ViewerOverrideField.TARGET_FPS))

        val clearedPersisted = state.clearPersisted()
        assertEquals(session, clearedPersisted.session)
        assertEquals(SpatialPerHostViewerOverridesV2.EMPTY, clearedPersisted.persisted)
        assertEquals(120, clearedPersisted.effectiveOverrides().targetFps)
        assertNull(clearedPersisted.effectiveOverrides().enableAudio)

        val swapped = state.withSession(SpatialPerHostViewerOverridesV2(targetFps = 30)).withPersisted(
            SpatialPerHostViewerOverridesV2(enableAudio = true),
        )
        assertEquals(30, swapped.session.targetFps)
        assertEquals(true, swapped.persisted.enableAudio)
        assertNull(swapped.effectiveOverrides().qualityPreset)
        assertEquals(30, swapped.effectiveOverrides().targetFps)
        assertEquals(true, swapped.effectiveOverrides().enableAudio)
    }

    @Test
    fun viewerOverrideContractMatchesWp01WireFieldsAndFpsBounds() {
        assertTrue(ViewerOverrideContract.UI_PREWIRING_ONLY)
        assertTrue(ViewerOverrideContract.BOUNDARY_NOTICE_ZH.contains("仅 UI 预接线"))
        assertTrue(ViewerOverrideContract.BOUNDARY_NOTICE_EN.contains("UI pre-wiring only"))
        assertTrue(ViewerOverrideContract.BOUNDARY_NOTICE_EN.contains("Host defaults are never written"))
        assertTrue(SpatialPerHostViewerOverridesV2.CONTROLLER_SIDE_ONLY)
        assertFalse(SpatialPerHostViewerOverridesV2.MUTATES_REMOTE_HOST_DEFAULTS)
        assertTrue(SpatialPerHostViewerOverridesV2.PERSISTS_ON_CONTROLLER_LOCAL_DEVICE)

        val fullyOverridden = SpatialPerHostViewerOverridesV2(
            qualityPreset = SpatialQualityPresetV2.SMOOTH,
            targetFps = 60,
            displayScaleMode = SpatialDisplayScaleModeV2.STRETCH,
            enableAudio = true,
            enableClipboardSync = true,
            privacyScreen = false,
            viewOnly = false,
        )
        assertEquals(ViewerOverrideField.entries.map { it.wireName }.toSet(), fullyOverridden.toWireMap().keys)
        ViewerOverrideField.entries.forEach { field ->
            assertNotNull("Field $field must produce a non-null label when overridden", overrideValueLabel(fullyOverridden, field))
        }

        val fpsOptions = ViewerOverrideContract.FPS_OPTIONS
        assertTrue(fpsOptions.isNotEmpty())
        assertEquals(fpsOptions.sorted(), fpsOptions)
        assertEquals(fpsOptions.size, fpsOptions.toSet().size)
        fpsOptions.forEach { fps ->
            assertTrue(fps in SpatialPerHostViewerOverridesV2.MIN_TARGET_FPS..SpatialPerHostViewerOverridesV2.MAX_TARGET_FPS)
            assertEquals(fps.toString(), overrideValueLabel(fullyOverridden.copy(targetFps = fps), ViewerOverrideField.TARGET_FPS))
        }
    }

    @Test
    fun controlCenterThemeModelResolvesDualModesOverLegacyAliases() {
        assertEquals(
            listOf(SpatialDesignThemeV2.SPATIAL_DARK, SpatialDesignThemeV2.PORCELAIN_LIGHT),
            ControlCenterThemeModel.dualModes,
        )
        assertEquals(SpatialThemeAliasesV2.dualModes, ControlCenterThemeModel.dualModes)

        SpatialUiThemeId.entries.forEach { themeId ->
            val mode = ControlCenterThemeModel.modeFor(themeId)
            assertEquals(SpatialDesignSystemRegistry.resolveV2Theme(themeId), mode)
            assertEquals(SpatialThemeAliasesV2.v2ThemeFor(themeId), mode)
            val index = ControlCenterThemeModel.modeIndex(themeId)
            assertTrue(index in ControlCenterThemeModel.dualModes.indices)
            assertEquals(mode, ControlCenterThemeModel.dualModes[index])

            // Re-selecting the already active mode keeps the persisted legacy alias id unchanged.
            assertEquals(themeId, ControlCenterThemeModel.legacyThemeFor(mode, themeId))

            ControlCenterThemeModel.dualModes.forEach { target ->
                val picked = ControlCenterThemeModel.legacyThemeFor(target, themeId)
                assertTrue(picked in SpatialThemeAliasesV2.aliasesFor(target))
                assertEquals(target, ControlCenterThemeModel.modeFor(picked))
                if (target == mode) {
                    assertEquals(themeId, picked)
                }
            }
        }

        val darkZh = ControlCenterThemeModel.modeLabel(SpatialDesignThemeV2.SPATIAL_DARK, isZh = true)
        val lightZh = ControlCenterThemeModel.modeLabel(SpatialDesignThemeV2.PORCELAIN_LIGHT, isZh = true)
        val darkEn = ControlCenterThemeModel.modeLabel(SpatialDesignThemeV2.SPATIAL_DARK, isZh = false)
        val lightEn = ControlCenterThemeModel.modeLabel(SpatialDesignThemeV2.PORCELAIN_LIGHT, isZh = false)
        assertTrue(darkZh.contains("Dark") && lightZh.contains("Light"))
        assertTrue(darkEn.contains("Dark") && lightEn.contains("Light"))
        assertNotEquals(darkZh, lightZh)
        assertNotEquals(darkEn, lightEn)
    }

    @Test
    fun controlCenterDismissesOnlyOnEscapeKeyDown() {
        assertTrue(controlCenterDismissesOnKey(Key.Escape, KeyEventType.KeyDown))
        assertFalse(controlCenterDismissesOnKey(Key.Escape, KeyEventType.KeyUp))
        assertFalse(controlCenterDismissesOnKey(Key.Enter, KeyEventType.KeyDown))
        assertFalse(controlCenterDismissesOnKey(Key.A, KeyEventType.KeyDown))
        assertFalse(controlCenterDismissesOnKey(Key.A, KeyEventType.KeyUp))
    }

    @Test
    fun statusAndHealthAccentsMapToV2SemanticTokensInBothThemes() {
        listOf(SpatialDesignTokensV2.dark.colors, SpatialDesignTokensV2.light.colors).forEach { colors ->
            AgentSessionStatus.entries.forEach { status ->
                val expected = when (status) {
                    AgentSessionStatus.RUNNING -> colors.success
                    AgentSessionStatus.AWAITING_APPROVAL -> colors.warn
                    AgentSessionStatus.COMPLETED -> colors.accentCyan
                    AgentSessionStatus.IDLE -> colors.muted
                }
                assertEquals(expected.toComposeColor(), agentStatusAccent(status, colors))
            }
            AppHealthState.entries.forEach { health ->
                val expected = when (health) {
                    AppHealthState.NOMINAL -> colors.accent
                    AppHealthState.ACTIVE_WORK -> colors.success
                    AppHealthState.ATTENTION_NEEDED -> colors.warn
                    AppHealthState.INTERRUPTED -> colors.danger
                }
                assertEquals(expected.toComposeColor(), appHealthAccent(health, colors))
            }
        }
    }

    @Test
    fun homeAndCockpitSourcesContainNoHardcodedColorLiterals() {
        listOf("HomePage.kt", "CockpitWingPanels.kt").forEach { fileName ->
            val source = locateAppFile(CONTENT_DIR + fileName).readText()
            val found = findHardcodedColorLiterals(source)
            assertEquals("$fileName must not contain hardcoded color literals", emptyList<String>(), found)
        }
    }

    @Test
    fun colorLiteralScannerDetectsRealLiteralsAndIgnoresCommentsAndStrings() {
        val synthetic = """
            // Color(0xFF23D19E)
            /* Color(0xFFF5A629) */
            /** rgba(1, 2, 3, 4) */
            val label = "Color(0xFF38BDF8) #123456 rgba(1, 2, 3, 4)"
            val raw = ${"\"\"\""}Color(0xFF60A5FA)${"\"\"\""}
            val marker = '#'
            val real = Color(0xFFEB4752)
            val alpha = Color(0x80EB4752)
        """.trimIndent()
        assertEquals(
            listOf("Color(0xFFEB4752)", "Color(0x80EB4752)"),
            findHardcodedColorLiterals(synthetic),
        )

        assertTrue(containsIdentifier("val x = LocalSpatialThemeTokens.current", "LocalSpatialThemeTokens"))
        assertFalse(containsIdentifier("val x = SpatialThemeTokens.current", "LocalSpatialThemeTokens"))
        assertFalse(containsIdentifier("val x = LocalSpatialThemeTokens2.current", "LocalSpatialThemeTokens"))
    }

    @Test
    fun homeWiresV2TabsDialogFocusSpacingAndTokens() {
        val homeCode = stripKotlinCommentsAndStrings(locateAppFile(CONTENT_DIR + "HomePage.kt").readText().replace("\r\n", "\n"))

        assertTrue(homeCode.contains("SpatialTabs("))
        assertTrue(homeCode.contains("ControlCenterRoleDomains.tabs"))
        assertTrue(homeCode.contains("SpatialControlSizeV2.SM"))
        assertTrue(homeCode.contains("selectedIndex"))
        assertTrue(homeCode.contains("onPreviewKeyEvent"))
        assertTrue(homeCode.contains("controlCenterDismissesOnKey(event.key, event.type)"))
        assertTrue(homeCode.contains("focusRequester.requestFocus()"))
        assertTrue(homeCode.contains("focusRequester(focusRequester)"))
        assertTrue(homeCode.contains("focusable()"))
        assertTrue(homeCode.contains("contentDescription = dialogTitle"))
        assertTrue(homeCode.contains("LocalSpatialV2Tokens.current"))
        assertTrue(homeCode.contains("SpatialDesignTokensV2.spacing"))
        assertTrue(homeCode.contains("appHealthAccent("))
        assertTrue(homeCode.contains("agentStatusAccent("))
        assertTrue(homeCode.contains("ViewerDomainContent("))
        assertTrue(homeCode.contains("HostDomainContent("))
        assertTrue(homeCode.contains("AppDomainContent("))
        assertTrue(homeCode.contains("DiagnosticsDomainContent("))
        assertTrue(homeCode.contains("ViewerOverrideContract.BOUNDARY_NOTICE_ZH"))
        assertTrue(homeCode.contains("SpatialPanelScaffold(bottomAugmentBar = null)"))
        assertFalse("HomePage must read v2 tokens only", containsIdentifier(homeCode, "LocalSpatialThemeTokens"))
        assertFalse("HomePage must not override v2 card radius", homeCode.contains("cornerRadiusDp ="))
        assertFalse("HomePage must not override v2 card padding", homeCode.contains("contentPaddingDp ="))
        assertTrue("PICO hinge geometry must stay intact", homeCode.contains("Rotation3D("))
        assertTrue(homeCode.contains("NormalizedPoint3D.Right"))
        assertTrue(homeCode.contains("NormalizedPoint3D.Left"))
        assertTrue(homeCode.contains("degree = wingCurveDeg"))
        assertTrue(homeCode.contains("degree = -wingCurveDeg"))
    }

    @Test
    fun controlCenterDomainBodyScrollsAndKeepsAllFourDomainsReachable() {
        val rawHome = locateAppFile(CONTENT_DIR + "HomePage.kt").readText().replace("\r\n", "\n")
        val dropdownBody = functionBody(rawHome, "fun LowFrequencySettingsDropdown(")

        // Header row still wires the search field, the 4 role-domain tabs and the close button.
        assertTrue(dropdownBody.contains("TextField("))
        assertTrue(dropdownBody.contains("SpatialTabs("))
        assertTrue(dropdownBody.contains("SpatialGhostIconButton("))
        assertTrue(dropdownBody.contains("contentDesc = if (isZh) \"关闭控制中心\" else \"Close Control Center\""))

        // Domain body is a bounded vertical scroll region inside the card, so tall domains
        // (APP's 智能体 & A2A section, DIAGNOSTICS) can scroll to their last element instead of
        // being clipped by the 16:9 panel bottom.
        val scrollIndex = dropdownBody.indexOf(".verticalScroll(rememberScrollState())")
        assertTrue("Control center domain body must be vertically scrollable", scrollIndex > 0)
        val scrollWindow = dropdownBody.substring(maxOf(0, scrollIndex - 400), scrollIndex)
        assertTrue("Scroll region must be bounded via weight(1f, fill = false)", scrollWindow.contains(".weight(1f, fill = false)"))
        assertTrue("Scroll region must fill the card width", scrollWindow.contains(".fillMaxWidth()"))

        // Every role domain renders inside that scroll region, including diagnostics.
        assertTrue(dropdownBody.contains("ViewerDomainContent("))
        assertTrue(dropdownBody.contains("HostDomainContent("))
        assertTrue(dropdownBody.contains("AppDomainContent("))
        assertTrue(dropdownBody.contains("DiagnosticsDomainContent("))
        val diagnosticsIndex = dropdownBody.indexOf("SpatialRoleDomainV2.DIAGNOSTICS -> DiagnosticsDomainContent(")
        assertTrue("Diagnostics domain must be wired inside the scroll region", diagnosticsIndex > scrollIndex)

        // The APP domain must not trap 智能体 & A2A in a nested 320dp scroll pane.
        val appBody = functionBody(rawHome, "fun AppDomainContent(")
        assertTrue(appBody.contains("SpatialSectionHeader(title = if (isZh) \"智能体 & A2A\" else \"AGENT & A2A\")"))
        assertTrue(appBody.contains("AgentAndA2aSettingsSection(strings = strings, approvalSheetState = approvalSheetState)"))
        assertFalse(
            "App domain must not wrap 智能体 & A2A in a nested heightIn(max = 320.dp) scroller",
            appBody.contains("heightIn(max = 320.dp)"),
        )
    }

    @Test
    fun cockpitWingPanelsUseV2TokensAndKeepPlatformWingGeometry() {
        val wingCode = stripKotlinCommentsAndStrings(
            locateAppFile(CONTENT_DIR + "CockpitWingPanels.kt").readText().replace("\r\n", "\n"),
        )
        assertTrue(wingCode.contains("LocalSpatialV2Tokens.current"))
        assertTrue(wingCode.contains("SpatialDesignTokensV2.spacing"))
        assertTrue(wingCode.contains("appHealthAccent(summary.health, colors)"))
        assertTrue(wingCode.contains("agentStatusAccent(agent.status, colors)"))
        assertTrue(wingCode.contains("coerceIn(280, 520)"))
        assertFalse(wingCode.contains("cornerRadiusDp ="))
        assertFalse(wingCode.contains("contentPaddingDp ="))
        // The outer PICO window container still relies on the platform surface tokens for corner/border.
        assertTrue(wingCode.contains("SpatialDesignTokensV2.radii.cardLgDp"))
        assertTrue(wingCode.contains("surfaceTokens.windowCornerRadiusDp"))
        assertTrue(wingCode.contains("surfaceTokens.panelBorderWidthDp"))
        assertFalse("Pill shape must use v2 radii instead of a raw 999.dp literal", wingCode.contains("RoundedCornerShape(999.dp)"))
    }
}

private const val CONTENT_DIR = "src/main/java/com/spatialworkbench/agentworkbench/content/"

/**
 * Replaces Kotlin comments, string literals (including raw strings) and char literals with
 * spaces while preserving newlines, so identifier/literal scans never match comment or string text.
 */
internal fun stripKotlinCommentsAndStrings(source: String): String {
    val out = StringBuilder(source.length)
    var i = 0
    val n = source.length
    while (i < n) {
        val c = source[i]
        when {
            c == '/' && i + 1 < n && source[i + 1] == '/' -> {
                while (i < n && source[i] != '\n') {
                    out.append(' ')
                    i++
                }
            }
            c == '/' && i + 1 < n && source[i + 1] == '*' -> {
                var depth = 0
                while (i < n) {
                    if (i + 1 < n && source[i] == '/' && source[i + 1] == '*') {
                        depth++
                        out.append("  ")
                        i += 2
                    } else if (i + 1 < n && source[i] == '*' && source[i + 1] == '/') {
                        depth--
                        out.append("  ")
                        i += 2
                        if (depth == 0) break
                    } else {
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }
            }
            c == '"' && i + 2 < n && source.startsWith("\"\"\"", i) -> {
                out.append("   ")
                i += 3
                while (i < n && !source.startsWith("\"\"\"", i)) {
                    out.append(if (source[i] == '\n') '\n' else ' ')
                    i++
                }
                if (i < n) {
                    out.append("   ")
                    i += 3
                }
            }
            c == '"' -> {
                out.append(' ')
                i++
                while (i < n && source[i] != '"') {
                    if (source[i] == '\\' && i + 1 < n) {
                        out.append("  ")
                        i += 2
                    } else {
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }
                if (i < n) {
                    out.append(' ')
                    i++
                }
            }
            c == '\'' -> {
                out.append(' ')
                i++
                while (i < n && source[i] != '\'') {
                    if (source[i] == '\\' && i + 1 < n) {
                        out.append("  ")
                        i += 2
                    } else {
                        out.append(' ')
                        i++
                    }
                }
                if (i < n) {
                    out.append(' ')
                    i++
                }
            }
            else -> {
                out.append(c)
                i++
            }
        }
    }
    return out.toString()
}

internal fun findHardcodedColorLiterals(source: String): List<String> {
    val code = stripKotlinCommentsAndStrings(source.replace("\r\n", "\n"))
    val patterns = listOf(
        Regex("""Color\s*\(\s*0x[0-9A-Fa-f]+\s*\)"""),
        Regex("""#[0-9A-Fa-f]{6}\b"""),
        Regex("""rgba?\s*\("""),
    )
    return patterns.flatMap { pattern -> pattern.findAll(code).map { it.value }.toList() }
}

internal fun containsIdentifier(source: String, identifier: String): Boolean =
    Regex("(?<![A-Za-z0-9_])${Regex.escape(identifier)}(?![A-Za-z0-9_])").containsMatchIn(source)
