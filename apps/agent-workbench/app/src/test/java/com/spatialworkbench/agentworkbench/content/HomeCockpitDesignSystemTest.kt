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
    fun scannerHandlesNestedCommentsAndTemplateStrings() {
        val dollar = "$"
        val synthetic = """
            /* outer /* inner Color(0xFF111111) */ Color(0xFF222222) */
            val msg = "prefix ${dollar}{if (true) "Color(0xFF333333)" else "ok"} suffix"
            val raw = ${"\"\"\""}${dollar}{listOf("Color(0xFF444444)").size}${"\"\"\""}
            val marker = '}'
            val real = Color(0xFF555555)
        """.trimIndent()
        assertEquals(listOf("Color(0xFF555555)"), findHardcodedColorLiterals(synthetic))
        val stripped = stripKotlinCommentsAndStrings(synthetic)
        assertEquals(synthetic.length, stripped.length)
        assertEquals(synthetic.count { it == '\n' }, stripped.count { it == '\n' })
        assertEquals(1, Regex("""Color\s*\(0x""").findAll(stripped).count())
        assertTrue(stripped.contains("Color(0xFF555555)"))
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
        val homeCode = stripKotlinCommentsAndStrings(rawHome)
        val dropdownRange = sourceFunctionRange(homeCode, "fun LowFrequencySettingsDropdown(")
        val dropdown = rawHome.substring(dropdownRange.first, dropdownRange.last + 1)
        val dropdownCode = homeCode.substring(dropdownRange.first, dropdownRange.last + 1)

        // Header row still wires the search field, the 4 role-domain tabs and the close button.
        assertTrue(dropdownCode.contains("TextField("))
        assertTrue(dropdownCode.contains("SpatialTabs("))
        assertTrue(dropdownCode.contains("SpatialGhostIconButton("))
        assertTrue(dropdown.contains("contentDesc = if (isZh) \"关闭控制中心\" else \"Close Control Center\""))

        // Domain body is a bounded vertical scroll region inside the card, so tall domains
        // (APP's 智能体 & A2A section, DIAGNOSTICS) can scroll to their last element instead of
        // being clipped by the 16:9 panel bottom.
        val (scrollArgs, scrollBody) = scrollColumnRegion(dropdownCode)
        val scrollModifierArgs = topLevelArguments(scrollArgs).filter { it.contains(".verticalScroll(") }
        assertEquals(
            "Control center domain body must keep exactly one verticalScroll modifier argument",
            1,
            scrollModifierArgs.size,
        )
        val scrollModifier = scrollModifierArgs.single()
        assertTrue(
            "Scroll region must be bounded via weight(1f, fill = false) on the same modifier chain",
            Regex("""\.\s*weight\s*\(\s*1f\s*,\s*fill\s*=\s*false\s*\)""").containsMatchIn(scrollModifier),
        )
        assertTrue(
            "Scroll region must fill the card width on the same modifier chain",
            Regex("""\.\s*fillMaxWidth\s*\(\s*\)""").containsMatchIn(scrollModifier),
        )
        assertTrue(
            "Scroll region must chain verticalScroll(rememberScrollState())",
            Regex("""\.\s*verticalScroll\s*\(\s*rememberScrollState\s*\(\s*\)\s*\)""").containsMatchIn(scrollModifier),
        )

        // Every role domain renders inside that scroll region, including diagnostics.
        assertTrue(
            "Scroll region body must dispatch the when over role domains",
            Regex("""\bwhen\s*\(\s*domain\.roleDomain\s*\)""").containsMatchIn(scrollBody),
        )
        listOf("ViewerDomainContent", "HostDomainContent", "AppDomainContent", "DiagnosticsDomainContent").forEach { name ->
            assertTrue(
                "$name must render inside the scroll region",
                Regex("""(?<![A-Za-z0-9_])$name\s*\(""").containsMatchIn(scrollBody),
            )
        }
        assertTrue(
            "Diagnostics domain must be wired inside the scroll region",
            Regex("""SpatialRoleDomainV2\s*\.\s*DIAGNOSTICS\s*->\s*DiagnosticsDomainContent\s*\(""")
                .containsMatchIn(scrollBody),
        )

        // The APP domain must not trap 智能体 & A2A in a nested 320dp scroll pane.
        val appRange = sourceFunctionRange(homeCode, "fun AppDomainContent(")
        val appBody = rawHome.substring(appRange.first, appRange.last + 1)
        val appCode = homeCode.substring(appRange.first, appRange.last + 1)
        assertTrue(appBody.contains("SpatialSectionHeader(title = if (isZh) \"智能体 & A2A\" else \"AGENT & A2A\")"))
        assertTrue(appCode.contains("AgentAndA2aSettingsSection(strings = strings, approvalSheetState = approvalSheetState)"))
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
 * Replaces Kotlin comments, string literals (including raw strings and `${...}` templates) and
 * char literals with spaces while preserving newlines and length, so identifier/literal scans never
 * match comment or string text.
 */
internal fun stripKotlinCommentsAndStrings(source: String): String {
    val out = StringBuilder(source.length)
    var i = 0
    val n = source.length
    while (i < n) {
        val c = source[i]
        val skipTo = when {
            c == '/' && i + 1 < n && source[i + 1] == '/' -> {
                var end = i + 2
                while (end < n && source[end] != '\n') end++
                end
            }
            c == '/' && i + 1 < n && source[i + 1] == '*' -> {
                var depth = 1
                var end = i + 2
                while (end < n && depth > 0) {
                    when {
                        source.startsWith("/*", end) -> {
                            depth++
                            end += 2
                        }
                        source.startsWith("*/", end) -> {
                            depth--
                            end += 2
                        }
                        else -> end++
                    }
                }
                end
            }
            c == '"' && source.startsWith("\"\"\"", i) -> skipKotlinStringLiteral(source, i, raw = true)
            c == '"' -> skipKotlinStringLiteral(source, i, raw = false)
            c == '\'' -> skipKotlinCharLiteral(source, i)
            else -> -1
        }
        if (skipTo > i) {
            for (index in i until skipTo) {
                out.append(if (source[index] == '\n') '\n' else ' ')
            }
            i = skipTo
        } else {
            out.append(c)
            i++
        }
    }
    return out.toString()
}

private fun skipKotlinStringLiteral(source: String, quoteIndex: Int, raw: Boolean): Int {
    var i = if (raw) quoteIndex + 3 else quoteIndex + 1
    while (i < source.length) {
        val c = source[i]
        if (raw) {
            if (source.startsWith("\"\"\"", i)) return i + 3
        } else {
            if (c == '\\' && i + 1 < source.length) {
                i += 2
                continue
            }
            if (c == '"') return i + 1
            if (c == '\n') return i
        }
        if (c == '$' && i + 1 < source.length && source[i + 1] == '{') {
            i = skipKotlinInterpolation(source, i + 2)
        } else {
            i++
        }
    }
    return source.length
}

private fun skipKotlinInterpolation(source: String, startAfterOpenBrace: Int): Int {
    var depth = 1
    var i = startAfterOpenBrace
    while (i < source.length) {
        val c = source[i]
        when {
            source.startsWith("//", i) -> {
                val newline = source.indexOf('\n', i + 2)
                i = if (newline < 0) source.length else newline + 1
            }
            source.startsWith("/*", i) -> {
                var commentDepth = 1
                i += 2
                while (i < source.length && commentDepth > 0) {
                    when {
                        source.startsWith("/*", i) -> {
                            commentDepth++
                            i += 2
                        }
                        source.startsWith("*/", i) -> {
                            commentDepth--
                            i += 2
                        }
                        else -> i++
                    }
                }
            }
            source.startsWith("\"\"\"", i) -> i = skipKotlinStringLiteral(source, i, raw = true)
            c == '"' -> i = skipKotlinStringLiteral(source, i, raw = false)
            c == '\'' -> i = skipKotlinCharLiteral(source, i)
            c == '{' -> {
                depth++
                i++
            }
            c == '}' -> {
                depth--
                i++
                if (depth == 0) return i
            }
            else -> i++
        }
    }
    return source.length
}

private fun skipKotlinCharLiteral(source: String, quoteIndex: Int): Int {
    var i = quoteIndex + 1
    while (i < source.length) {
        when (source[i]) {
            '\\' -> i += 2
            '\'' -> return i + 1
            '\n' -> return i
            else -> i++
        }
    }
    return source.length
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

private fun sourceFunctionRange(code: String, declaration: String): IntRange {
    val start = code.indexOf(declaration)
    assertTrue("Missing declaration $declaration", start >= 0)
    val bodyStart = if (declaration.endsWith("(")) {
        val openParen = start + declaration.length - 1
        var depth = 0
        var index = openParen
        while (index < code.length) {
            when (code[index]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) break
                }
            }
            index++
        }
        assertTrue("Unbalanced parameters for $declaration", index < code.length)
        index + 1
    } else {
        start + declaration.length
    }
    val openBrace = code.indexOf('{', bodyStart)
    assertTrue("Missing body for $declaration", openBrace >= bodyStart)
    var depth = 0
    for (index in openBrace until code.length) {
        when (code[index]) {
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) return start..index
            }
        }
    }
    error("Unbalanced body for $declaration")
}

private fun matchingDelimiter(code: String, openIndex: Int, open: Char, close: Char): Int {
    var depth = 0
    for (index in openIndex until code.length) {
        when (code[index]) {
            open -> depth++
            close -> {
                depth--
                if (depth == 0) return index
            }
        }
    }
    error("Unbalanced $open...$close from offset $openIndex")
}

private fun scrollColumnRegion(code: String): Pair<String, String> {
    val scrollMarker = Regex("""\.\s*verticalScroll\s*\(\s*rememberScrollState\s*\(\s*\)\s*\)""").find(code)
    assertTrue("Control center domain body must be vertically scrollable", scrollMarker != null)
    val scrollStart = scrollMarker!!.range.first
    var depth = 0
    var cursor = scrollStart - 1
    while (cursor >= 0) {
        when (code[cursor]) {
            ')' -> depth++
            '(' -> if (depth == 0) break else depth--
        }
        cursor--
    }
    assertTrue("verticalScroll must be chained inside a Column modifier", cursor >= 0)
    val openParen = cursor
    var nameCursor = openParen - 1
    while (nameCursor >= 0 && code[nameCursor].isWhitespace()) nameCursor--
    val nameEnd = nameCursor + 1
    while (nameCursor >= 0 && (code[nameCursor].isLetterOrDigit() || code[nameCursor] == '_')) nameCursor--
    val callee = code.substring(nameCursor + 1, nameEnd)
    assertEquals("verticalScroll must be applied to a Column", "Column", callee)
    val closeParen = matchingDelimiter(code, openParen, '(', ')')
    val args = code.substring(openParen + 1, closeParen)
    var blockStart = closeParen + 1
    while (blockStart < code.length && code[blockStart].isWhitespace()) blockStart++
    assertTrue(
        "Scroll Column body must directly follow its modifier arguments",
        code.getOrNull(blockStart) == '{',
    )
    val blockEnd = matchingDelimiter(code, blockStart, '{', '}')
    return args to code.substring(blockStart + 1, blockEnd)
}

private fun topLevelArguments(args: String): List<String> {
    val result = mutableListOf<String>()
    var depth = 0
    var start = 0
    for (index in args.indices) {
        when (args[index]) {
            '(', '{', '[' -> depth++
            ')', '}', ']' -> depth--
            ',' -> if (depth == 0) {
                result += args.substring(start, index)
                start = index + 1
            }
        }
    }
    result += args.substring(start)
    return result.filter { it.isNotBlank() }
}
