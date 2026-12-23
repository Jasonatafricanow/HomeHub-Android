package com.jason.homehub.ui

import com.jason.homehub.AgentSub
import com.jason.homehub.AGENT_DRAWER_SUBS
import com.jason.homehub.data.ArchitectureSnapshot
import com.jason.homehub.data.CompanionStatus
import com.jason.homehub.data.DeviceAgentStatus
import com.jason.homehub.data.DeviceGroup
import com.jason.homehub.data.ErrandActiveJob
import com.jason.homehub.data.ErrandSpecialistStatus
import com.jason.homehub.data.LoopStage
import com.jason.homehub.data.SpecialistsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveCThemeArchAndMarkdownTest {

    @Test
    fun themeMode_resolvesLightDarkAndSystemCorrectly() {
        assertEquals(HubThemeMode.SYSTEM, HubThemeMode.fromPref(null))
        assertEquals(HubThemeMode.SYSTEM, HubThemeMode.fromPref("unknown"))
        assertEquals(HubThemeMode.LIGHT, HubThemeMode.fromPref("light"))
        assertEquals(HubThemeMode.DARK, HubThemeMode.fromPref("DARK"))

        assertFalse(resolveIsDarkTheme(HubThemeMode.LIGHT, systemDark = true))
        assertTrue(resolveIsDarkTheme(HubThemeMode.DARK, systemDark = false))
        assertTrue(resolveIsDarkTheme(HubThemeMode.SYSTEM, systemDark = true))
        assertFalse(resolveIsDarkTheme(HubThemeMode.SYSTEM, systemDark = false))
    }

    @Test
    fun appendThemeQueryParam_preservesQueryAndHashAndReplacesExistingTheme() {
        assertEquals(
            "http://hub.local:8780/app/piweb/manage?theme=dark",
            appendThemeQueryParam("http://hub.local:8780/app/piweb/manage", isDark = true),
        )
        assertEquals(
            "http://hub.local:8780/app/piweb/manage?embed=1&tab=models&theme=light#top",
            appendThemeQueryParam("http://hub.local:8780/app/piweb/manage?embed=1&tab=models#top", isDark = false),
        )
        assertEquals(
            "http://hub.local:8780/app/piweb/manage?embed=1&theme=dark&tab=vault",
            appendThemeQueryParam("http://hub.local:8780/app/piweb/manage?embed=1&theme=light&tab=vault", isDark = true),
        )
    }

    @Test
    fun agentSub_removesNetworkAndPuts8ManageItemsInDrawer() {
        assertFalse(AgentSub.entries.any { it.manageTab == "network" })
        assertEquals(AgentSub.CHAT, AgentSub.entries.first())
        assertEquals(8, AGENT_DRAWER_SUBS.size)
        assertFalse(AGENT_DRAWER_SUBS.contains(AgentSub.CHAT))
        assertTrue(AGENT_DRAWER_SUBS.contains(AgentSub.OVERVIEW))
        assertTrue(AGENT_DRAWER_SUBS.contains(AgentSub.VAULT))
    }

    @Test
    fun architectureLiveWorkers_collectsExecutorsErrandAndCompanion() {
        val arch = ArchitectureSnapshot(
            devices = listOf(
                DeviceGroup(
                    name = "Laptop-A",
                    onlineCount = 1,
                    totalCount = 1,
                    agents = listOf(
                        DeviceAgentStatus(
                            principalId = "dev-agy",
                            displayName = "AGY",
                            client = "agy",
                            device = "Laptop-A",
                            online = true,
                            runnerStatus = "busy",
                            wakeEnabled = true,
                            lastSeenAt = "2026-12-23T02:00:00Z",
                            activeTaskId = "task-123",
                            activeTaskTitle = "Wave C 落地",
                            isReviewer = false,
                            lastNote = "",
                        ),
                    ),
                ),
            ),
            specialists = SpecialistsSnapshot(
                errand = ErrandSpecialistStatus(
                    online = true,
                    activeJob = ErrandActiveJob(id = "e-1", task = "订机票", status = "running", summary = "填表中"),
                ),
                companions = listOf(
                    CompanionStatus(id = "primary", name = "Primary Agent", live = true, running = true, queued = 1),
                ),
            ),
        )
        val workers = collectLiveWorkers(arch)
        assertEquals(3, workers.size)
        assertEquals("task", workers[0].targetKind)
        assertEquals("task-123", workers[0].targetValue)
        assertEquals("desktop", workers[1].targetKind)
        assertEquals("companion", workers[2].targetKind)
        assertEquals("primary", workers[2].targetValue)
    }

    @Test
    fun loopStageTarget_routesStagesToRelevantViews() {
        assertEquals(
            LoopStageNavTarget.WORKBENCH,
            resolveLoopStageTarget(LoopStage("intake", "需求收集", "管理员", 2, "ok", ""), 0),
        )
        assertEquals(
            LoopStageNavTarget.DEVICES,
            resolveLoopStageTarget(LoopStage("dispatch", "跨机调度", "算力", 1, "busy", ""), 1),
        )
        assertEquals(
            LoopStageNavTarget.REVIEW,
            resolveLoopStageTarget(LoopStage("review", "独立质检", "Auto-Reviewer", 1, "ok", ""), 3),
        )
        assertEquals(
            LoopStageNavTarget.AGENT_AUDIT,
            resolveLoopStageTarget(LoopStage("sleep", "夜间记忆沉淀", "主代理", 0, "ok", ""), 4),
        )
    }

    @Test
    fun tableColumnWidths_alignUniformlyAcrossHeaderAndRows() {
        val widths = computeTableColumnWidthsDp(
            headers = listOf("ID", "名称", "详细说明"),
            rows = listOf(
                listOf("1", "暖纸浅色", "这是一段较长的中文说明文字用于测试列宽上限与对齐行为"),
                listOf("200", "暖墨", "短"),
            ),
        )
        assertEquals(3, widths.size)
        assertEquals(72, widths[0]) // clamped to minDp
        assertTrue(widths[1] in 72..140)
        assertEquals(220, widths[2]) // clamped to maxDp
    }
}
