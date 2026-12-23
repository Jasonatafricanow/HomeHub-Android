package com.jason.homehub

import com.jason.homehub.data.ArchitectureSnapshot
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.HubSnapshot
import com.jason.homehub.data.nextProxyMode
import com.jason.homehub.data.proxyModeZh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HubModelsTest {
    @Test
    fun parseBossHubSnapshotWithBriefsAndTriage() {
        val raw = """
            {
              "ok": true,
              "now": "2026-12-16T01:00:00Z",
              "counts": {
                "doing": 2,
                "needs_me": 1,
                "active_next": 3,
                "pending_deliverables": 1,
                "pending_human_actions": 1,
                "unknown_outcomes": 0
              },
              "pending_deliverables": [
                {
                  "id": "dlv-1",
                  "task_id": "task-1",
                  "task_title": "中枢 App 上线",
                  "title": "中枢 v1.0",
                  "revision": 1,
                  "review_verdict": "approved",
                  "artifact_url": "https://example.com/apk",
                  "boss_why": "告别飞牛多入口",
                  "boss_what": "合体四大核心与三款桌面小组件",
                  "boss_blocker": "",
                  "boss_verify": "安装 APK 后点开四大模块均免密加载"
                }
              ],
              "pending_human_actions": [
                {
                  "id": "hum-1",
                  "task_id": "task-1",
                  "summary": "确认端口",
                  "question": "是否停掉 3457？"
                }
              ],
              "triage": {
                "id": "trg-1",
                "status": "open",
                "summary": "建议归档 1 条",
                "recommendations": [
                  {
                    "deliverable_id": "dlv-1",
                    "action": "supersede",
                    "reason": "已被新版覆盖"
                  }
                ]
              }
            }
        """.trimIndent()

        val snap = HubSnapshot.fromJson(raw)
        assertNotNull(snap)
        snap!!
        assertEquals(1, snap.counts.pendingDeliverables)
        assertEquals(2, snap.counts.totalBossPending)
        assertEquals(1, snap.pendingDeliverables.size)
        val dlv = snap.pendingDeliverables.first()
        assertTrue(dlv.hasBrief)
        assertEquals("告别飞牛多入口", dlv.bossWhy)
        assertEquals("安装 APK 后点开四大模块均免密加载", dlv.bossVerify)
        assertEquals("审核通过", dlv.verdictBadge)
        assertEquals("hum-1", snap.pendingHumanActions.first().id)
        assertEquals("trg-1", snap.triage?.id)
        assertEquals("归档（已覆盖）", snap.triage?.recommendations?.first()?.actionLabel)
    }

    @Test
    fun proxyModeCycleAndUrlNormalization() {
        assertEquals("global", nextProxyMode("rule"))
        assertEquals("direct", nextProxyMode("global"))
        assertEquals("rule", nextProxyMode("direct"))
        assertEquals("规则", proxyModeZh("rule"))
        assertEquals("http://192.0.2.10:8780", HubPrefs.normalizeUrl("192.0.2.10:8780/"))
        assertEquals("", HubPrefs.normalizeOptionalUrl(""))
        assertEquals("", HubPrefs.normalizeOptionalUrl("   "))
        assertEquals("http://127.0.0.1:17800", HubPrefs.normalizeOptionalUrl("127.0.0.1:17800"))
        assertEquals("http://127.0.0.1:17800/", HubPrefs.normalizeOptionalUrl("  HTTP://127.0.0.1:17800/ "))
        assertEquals(
            "https://hub.example.ts.net/fluxdown/",
            HubPrefs.normalizeOptionalUrl("HTTPS://hub.example.ts.net/fluxdown/"),
        )
        assertEquals("", HubPrefs.normalizeOptionalUrl("javascript:alert(1)"))
        assertEquals("", HubPrefs.normalizeOptionalUrl("file:///etc/passwd"))
        assertEquals("", HubPrefs.normalizeOptionalUrl("ftp://example.com"))
    }

    @Test
    fun parseArchitectureAndSystemSnapshot() {
        val archRaw = """
            {
              "ok": true,
              "devices": [
                {
                  "name": "Laptop-A",
                  "online_count": 2,
                  "total_count": 2,
                  "agents": [
                    {"principal_id": "agy", "display_name": "Antigravity", "online": true, "active_task_id": "t1", "active_task_title": "中枢升级"}
                  ]
                }
              ],
              "loop_stages": [
                {"id": "intake", "title": "1. 下单与排期", "owner": "管理员/主代理", "count": 2, "status": "ok", "detail": "待开始 2 项"}
              ],
              "blockers": [
                {"kind": "failed", "where": "自动执行", "task_id": "t1", "title": "测试单", "reason": "订阅过期已自动切流", "at": "2026-12-16T01:00:00Z"}
              ],
              "reviewer": {"online": true, "pending_queue": 0, "passed_7d": 5, "conditional_7d": 2, "rejected_7d": 0}
            }
        """.trimIndent()
        val sysRaw = """{"ok": true, "services": [{"id": "workbench", "label": "工作台核心", "port": 8791, "online": true, "latency_ms": 2}]}"""
        val specRaw = """
            {
              "errand": {
                "online": true,
                "model": "google-ai-ultra/gemini-3.5-flash-lite",
                "thinkingLevel": "minimal",
                "tenants": [
                  {"scope": "personal", "label": "个人（主代理）", "desktopConfigured": true, "desktopReady": true, "browserInitialized": true, "browserReady": true, "active": false, "viewerPath": "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale", "viewerAvailable": true}
                ]
              },
              "vault": {"initialized": true, "unlocked": false, "count": 2},
              "companions": [
                {"id": "primary", "name": "Primary Agent", "live": true, "running": false, "queued": 0, "model": "gemini-4", "line": "空闲"},
                {"id": "assistant", "name": "Assistant", "live": true, "running": true, "queued": 1, "model": "gpt-5", "line": "执行中"}
              ]
            }
        """.trimIndent()
        val snap = ArchitectureSnapshot.fromJson(archRaw, sysRaw, specRaw)
        assertEquals(1, snap.devices.size)
        assertEquals("Laptop-A", snap.devices.first().name)
        assertEquals(1, snap.loopStages.size)
        assertEquals(1, snap.blockers.size)
        assertNotNull(snap.specialists)
        assertTrue(snap.specialists!!.errand.online)
        assertEquals("google-ai-ultra/gemini-3.5-flash-lite", snap.specialists!!.errand.model)
        assertEquals(1, snap.specialists!!.errand.tenants.size)
        assertTrue(snap.specialists!!.errand.tenants.first().desktopReady)
        assertEquals(
            "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale",
            snap.specialists!!.errand.tenants.first().viewerPath,
        )
        assertEquals(2, snap.specialists!!.vault.count)
        assertEquals(2, snap.specialists!!.companions.size)
        assertEquals("assistant", snap.specialists!!.companions[1].id)
        assertTrue(snap.specialists!!.companions[1].running)
        assertTrue(snap.reviewer.online)
        assertEquals(5, snap.reviewer.passed7d)
        assertEquals(1, snap.nasServices.size)
    }

    @Test
    fun agentManageTabs_includesNetworkAndAudit() {
        val ids = com.jason.homehub.data.AGENT_MANAGE_TABS.map { it.id }
        assertTrue(ids.contains("network"))
        assertTrue(ids.contains("audit"))
        assertTrue(ids.contains("diagnostics"))
        assertTrue(ids.contains("vault"))
    }
}
