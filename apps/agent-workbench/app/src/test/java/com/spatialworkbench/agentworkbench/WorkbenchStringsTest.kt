package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.i18n.AppLanguage
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.SceneDirectionPreset
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkbenchStringsTest {

    @Test
    fun systemLanguageResolvesChineseAndEnglishFallbacks() {
        assertEquals(ResolvedLanguage.ZH_CN, AppLanguage.SYSTEM.resolve("zh"))
        assertEquals(ResolvedLanguage.ZH_CN, AppLanguage.SYSTEM.resolve("zh-CN"))
        assertEquals(ResolvedLanguage.ZH_CN, AppLanguage.SYSTEM.resolve("ZH_HANS"))
        assertEquals(ResolvedLanguage.EN_US, AppLanguage.SYSTEM.resolve("en"))
        assertEquals(ResolvedLanguage.EN_US, AppLanguage.SYSTEM.resolve("ja"))
        assertEquals(ResolvedLanguage.ZH_CN, AppLanguage.ZH_CN.resolve("en"))
        assertEquals(ResolvedLanguage.EN_US, AppLanguage.EN_US.resolve("zh"))
    }

    @Test
    fun reducerTogglesAndSetsLanguageAcrossSharedStore() {
        val initial = WorkspaceState.initial()
        val toEnglish = WorkspaceReducer.reduce(initial, WorkspaceAction.CycleLanguage(systemLanguage = "zh"))
        assertEquals(AppLanguage.EN_US, toEnglish.language)
        assertEquals("Language: en-US", toEnglish.lastEvent)

        val toChinese = WorkspaceReducer.reduce(toEnglish, WorkspaceAction.CycleLanguage(systemLanguage = "en"))
        assertEquals(AppLanguage.ZH_CN, toChinese.language)
        assertEquals("Language: zh-CN", toChinese.lastEvent)

        val explicitSystem = WorkspaceReducer.reduce(toChinese, WorkspaceAction.SetLanguage(AppLanguage.SYSTEM))
        assertEquals(AppLanguage.SYSTEM, explicitSystem.language)
    }

    @Test
    fun chineseAndEnglishTablesProvideDistinctNonBlankCopyForAllEnums() {
        val zh = WorkbenchLocalizer.zhCn
        val en = WorkbenchLocalizer.enUs
        val state = WorkspaceState.initial()
        val summary = AppRuntimeSummary.from(state)

        assertNotEquals(zh.appTitle, en.appTitle)
        assertEquals("EN", zh.languageButtonLabel)
        assertEquals("中文", en.languageButtonLabel)

        SpatialBackdropTheme.entries.forEach { theme ->
            assertTrue(zh.themeName(theme).isNotBlank())
            assertTrue(en.themeName(theme).isNotBlank())
            assertNotEquals(zh.themeName(theme), en.themeName(theme))
        }

        AppHealthState.entries.forEach { health ->
            assertTrue(zh.healthLabel(health).isNotBlank())
            assertTrue(en.healthLabel(health).isNotBlank())
            assertNotEquals(zh.healthLabel(health), en.healthLabel(health))
        }

        AgentSessionStatus.entries.forEach { status ->
            assertTrue(zh.agentStatusLabel(status).isNotBlank())
            assertTrue(en.agentStatusLabel(status).isNotBlank())
            assertNotEquals(zh.agentStatusLabel(status), en.agentStatusLabel(status))
        }

        (listOf(null) + StageImmersionMode.entries).forEach { mode ->
            assertNotEquals(zh.spaceModeLabel(mode), en.spaceModeLabel(mode))
        }

        PointerButton.entries.forEach { button ->
            assertNotEquals(zh.pointerButtonLabel(button), en.pointerButtonLabel(button))
        }

        state.agents.forEach { agent ->
            assertNotEquals(zh.agentName(agent), en.agentName(agent))
            assertNotEquals(zh.agentSummary(agent), en.agentSummary(agent))
        }

        state.surfaceState.targets.forEach { target ->
            assertNotEquals(
                zh.remoteTargetLabel(target.id, target.label),
                en.remoteTargetLabel(target.id, target.label),
            )
        }

        assertNotEquals(zh.appStatusTitle(summary), en.appStatusTitle(summary))
        assertNotEquals(zh.appStatusMetrics(summary), en.appStatusMetrics(summary))
        assertNotEquals(
            zh.volumeHeader(summary, state.activeAgent),
            en.volumeHeader(summary, state.activeAgent),
        )
        assertNotEquals(
            zh.containerLabel("${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-2"),
            en.containerLabel("${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-2"),
        )
    }

    @Test
    fun languageChangeTranslatesOnlyThePromptHeaderAndKeepsInputIntact() {
        val prompt = "Coder | HARDWARE_KEYBOARD] 你好\n[Approve] Coder authorized to run."
        val draft = WorkspaceState.initial().copy(activeAgentId = "coder", promptDraft = prompt)
        val chinese = WorkspaceReducer.reduce(draft, WorkspaceAction.SetLanguage(AppLanguage.ZH_CN))
        assertEquals(prompt, chinese.promptDraft)
        val sent = WorkspaceReducer.reduce(chinese, WorkspaceAction.SubmitPrompt(InputSourceModality.HARDWARE_KEYBOARD))
        val entry = sent.conversationLog.last()
        assertEquals("[你 -> 开发助手 | 实体键盘] $prompt", WorkbenchLocalizer.zhCn.localizeLogEntry(entry))
        val english = WorkspaceReducer.reduce(sent, WorkspaceAction.CycleLanguage("zh"))
        assertEquals(sent.conversationLog, english.conversationLog)
        assertEquals("[You -> Coder | HARDWARE_KEYBOARD] $prompt", WorkbenchLocalizer.enUs.localizeLogEntry(entry))
    }

    @Test
    fun inputControlEventsUseLocalizedLabels() {
        val zh = WorkbenchLocalizer.zhCn
        val state = WorkspaceState.initial()
        val click = WorkspaceReducer.reduce(state, WorkspaceAction.SetPointerButton(PointerButton.SECONDARY))
        assertEquals("点击模式：右键", zh.localizeLastEvent(click.lastEvent))
        assertEquals("粘滞修饰键：无", zh.localizeLastEvent("Sticky modifiers: none"))
        assertEquals("粘滞修饰键：CTRL+ALT", zh.localizeLastEvent("Sticky modifiers: CTRL+ALT"))
        assertEquals("PTR CLICK PRIMARY", zh.localizeLastEvent("PTR CLICK PRIMARY"))
    }

    @Test
    fun chineseLocalizerTranslatesSystemLogsAndEvents() {
        val zh = WorkbenchLocalizer.zhCn
        val state = WorkspaceState.initial()
        val localizedInitLog = zh.localizeLogEntry(state.conversationLog.first())
        assertTrue(localizedInitLog.startsWith("[系统]"))

        val approved = WorkspaceReducer.reduce(
            WorkspaceReducer.reduce(state, WorkspaceAction.SelectAgent("coder")),
            WorkspaceAction.ApproveActiveAgent,
        )
        assertTrue(zh.localizeLastEvent(approved.lastEvent).contains("开发助手"))
        assertTrue(zh.localizeLogEntry(approved.conversationLog.last()).contains("开发助手"))
    }

    @Test
    fun sceneDirectionSkinsAndWingSlotsHaveDistinctBilingualLabels() {
        val zh = WorkbenchLocalizer.zhCn
        val en = WorkbenchLocalizer.enUs

        SceneDirectionPreset.entries.forEach { dir ->
            assertTrue(zh.sceneDirectionLabel(dir).isNotBlank())
            assertTrue(en.sceneDirectionLabel(dir).isNotBlank())
            assertNotEquals(zh.sceneDirectionLabel(dir), en.sceneDirectionLabel(dir))
        }
        SpatialUiThemeId.entries.forEach { skin ->
            assertNotEquals(zh.uiThemeLabel(skin), en.uiThemeLabel(skin))
        }
        WingSlotModule.entries.forEach { mod ->
            assertNotEquals(zh.wingModuleLabel(mod), en.wingModuleLabel(mod))
        }

        val switched = WorkspaceReducer.reduce(
            WorkspaceState.initial(),
            WorkspaceAction.ApplySceneDirection(SceneDirectionPreset.SCHEME_C_WARM_ATELIER),
        )
        assertTrue(zh.localizeLastEvent(switched.lastEvent).contains("暖调工坊"))

        val swapped = WorkspaceReducer.reduce(
            switched,
            WorkspaceAction.BindWingSlot(WingSlotSide.LEFT, WingSlotModule.TELEMETRY_SUMMARY),
        )
        assertTrue(zh.localizeLastEvent(swapped.lastEvent).contains("左翼"))
        assertTrue(zh.localizeLastEvent(swapped.lastEvent).contains("实时遥测"))
    }
}
