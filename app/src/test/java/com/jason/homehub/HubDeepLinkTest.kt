package com.jason.homehub

import com.jason.homehub.data.DeepLinkTarget
import com.jason.homehub.data.HubDeepLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HubDeepLinkTest {
    @Test
    fun parseCustomSchemeHealthAndAliases() {
        assertEquals(DeepLinkTarget(tab = "health"), HubDeepLink.parse("zhongshu://health"))
        assertEquals(DeepLinkTarget(tab = "health"), HubDeepLink.parse("zhongshu://health/pantry"))
        assertEquals(DeepLinkTarget(tab = "health"), HubDeepLink.parse("zhongshu://nutrition/"))
        assertEquals(DeepLinkTarget(tab = "health"), HubDeepLink.parse("zhongshu://pantry"))
        assertEquals(DeepLinkTarget(tab = "health"), HubDeepLink.parse("homehub://open/health"))
        assertEquals(DeepLinkTarget(tab = "health"), HubDeepLink.parse("ZHONGSHU://Health?from=tg"))
    }

    @Test
    fun parseCustomSchemeOtherModules() {
        assertEquals(DeepLinkTarget(tab = "workbench"), HubDeepLink.parse("zhongshu://workbench"))
        assertEquals(
            DeepLinkTarget(tab = "workbench", sub = "calendar"),
            HubDeepLink.parse("zhongshu://workbench/calendar"),
        )
        assertEquals(
            DeepLinkTarget(tab = "workbench", taskId = "task-abc123"),
            HubDeepLink.parse("zhongshu://workbench/task/task-abc123"),
        )
        assertEquals(
            DeepLinkTarget(tab = "workbench", taskId = "task-xyz"),
            HubDeepLink.parse("zhongshu://task/task-xyz"),
        )
        assertEquals(
            DeepLinkTarget(tab = "agent", sub = "chat", agent = "primary"),
            HubDeepLink.parse("zhongshu://agent/chat"),
        )
        assertEquals(
            DeepLinkTarget(tab = "agent", sub = "diagnostics", agent = "assistant"),
            HubDeepLink.parse("zhongshu://assistant/diagnostics"),
        )
        assertEquals(DeepLinkTarget(tab = "proxy"), HubDeepLink.parse("zhongshu://proxy"))
        assertEquals(DeepLinkTarget(tab = "arch"), HubDeepLink.parse("zhongshu://arch"))
        assertEquals(DeepLinkTarget(tab = "atlas"), HubDeepLink.parse("zhongshu://atlas"))
        assertEquals(DeepLinkTarget(tab = "ow"), HubDeepLink.parse("zhongshu://ow"))
        assertEquals(DeepLinkTarget(tab = "ow"), HubDeepLink.parse("homehub://open/ow"))
        assertEquals(DeepLinkTarget(tab = "fluxdown"), HubDeepLink.parse("zhongshu://fluxdown"))
        assertEquals(DeepLinkTarget(tab = "fluxdown"), HubDeepLink.parse("zhongshu://downloads"))
        assertEquals(DeepLinkTarget(tab = "fluxdown"), HubDeepLink.parse("homehub://download"))
        assertEquals(DeepLinkTarget(tab = "desktop"), HubDeepLink.parse("zhongshu://desktop"))
        assertEquals(
            DeepLinkTarget(tab = "agent", sub = "chat", agent = "workbot"),
            HubDeepLink.parse("zhongshu://agent/workbot/chat"),
        )
        assertEquals(
            DeepLinkTarget(tab = "agent", sub = "chat", agent = "member_bot"),
            HubDeepLink.parse("http://hub.local:8780/app/piweb/chat?agent=member_bot"),
        )
        assertEquals(
            DeepLinkTarget(tab = "desktop"),
            HubDeepLink.parse("http://hub.local:8780/app/desktop/vnc.html"),
        )
        assertEquals(DeepLinkTarget(tab = "admin"), HubDeepLink.parse("zhongshu://admin"))
    }

    @Test
    fun parseBridgeAndGatewayWebUrls() {
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("https://hub.example.ts.net:8443/open/health"),
        )
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("https://hub.example.ts.net:8443/app/health/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("https://hub.example.ts.net:8443/app/nutrition/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("http://198.51.100.10:8780/_hub/open/health"),
        )
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("http://198.51.100.10:8780/app/health/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("http://hub.local:8780/app/health/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("http://hub.local:8780/app/nutrition/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "fluxdown"),
            HubDeepLink.parse("http://hub.local:8780/app/fluxdown/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "fluxdown"),
            HubDeepLink.parse("https://hub.example.ts.net:8443/open/fluxdown"),
        )
        assertEquals(
            DeepLinkTarget(tab = "ow"),
            HubDeepLink.parse("http://hub.local:8780/ow/agent/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "ow"),
            HubDeepLink.parse("http://hub.local:8780/app/ow/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "ow"),
            HubDeepLink.parse("https://hub.example.ts.net:8443/open/ow"),
        )
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("https://198.51.100.10:8001/app/health/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("https://hub.local:8001/app/health/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "health"),
            HubDeepLink.parse("https://198.51.100.10:8001/app/nutrition/"),
        )
        assertEquals(
            DeepLinkTarget(tab = "workbench", taskId = "task-42"),
            HubDeepLink.parse("https://hub.example.ts.net:8443/open/task/task-42"),
        )
    }

    @Test
    fun rejectsUnknownAndInvalidInputs() {
        assertNull(HubDeepLink.parse(null))
        assertNull(HubDeepLink.parse(""))
        assertNull(HubDeepLink.parse("   "))
        assertNull(HubDeepLink.parse("javascript:alert(1)"))
        assertNull(HubDeepLink.parse("zhongshu://nonexistent"))
        assertNull(HubDeepLink.parse("https://hub.example.ts.net:8443/unknown"))
    }

    @Test
    fun parseAuditAndNetworkAgentManageSubs() {
        assertEquals(
            DeepLinkTarget(tab = "agent", sub = "audit", agent = "primary"),
            HubDeepLink.parse("zhongshu://agent/audit"),
        )
        assertEquals(
            DeepLinkTarget(tab = "agent", sub = "audit", agent = "primary"),
            HubDeepLink.parse("zhongshu://agent/sleep"),
        )
        assertEquals(
            DeepLinkTarget(tab = "agent", sub = "network", agent = "primary"),
            HubDeepLink.parse("zhongshu://agent/network"),
        )
        assertEquals(
            DeepLinkTarget(tab = "agent", sub = "audit", agent = "primary"),
            HubDeepLink.parse("http://hub.local:8780/app/piweb/manage?tab=audit&agent=primary"),
        )
        assertEquals(
            DeepLinkTarget(tab = "agent", sub = "network", agent = "primary"),
            HubDeepLink.parse("http://hub.local:8780/app/piweb/manage?tab=network"),
        )
    }

    @Test
    fun classifyUrl_routesSameOriginToInAppWebViewAndExternalToBrowser() {
        val bases = listOf("http://hub.local:8780", "http://198.51.100.10:8780")
        assertEquals(
            com.jason.homehub.data.HubUrlAction.InAppGatewayPath("/app/piweb/api/manage/artifacts/file?key=abc"),
            HubDeepLink.classifyUrl("http://hub.local:8780/app/piweb/api/manage/artifacts/file?key=abc", bases, preferDeepLink = false),
        )
        assertEquals(
            com.jason.homehub.data.HubUrlAction.InAppGatewayPath("/app/health/report?day=2026-12-22"),
            HubDeepLink.classifyUrl("https://hub.example.ts.net:8443/app/health/report?day=2026-12-22", bases, preferDeepLink = false),
        )
        assertEquals(
            com.jason.homehub.data.HubUrlAction.InAppGatewayPath("/app/workbench/artifacts/1"),
            HubDeepLink.classifyUrl("/app/workbench/artifacts/1", bases, preferDeepLink = false),
        )
        assertEquals(
            com.jason.homehub.data.HubUrlAction.DeepLink(DeepLinkTarget(tab = "workbench", taskId = "task-9")),
            HubDeepLink.classifyUrl("zhongshu://task/task-9", bases, preferDeepLink = true),
        )
        assertEquals(
            com.jason.homehub.data.HubUrlAction.DeepLink(DeepLinkTarget(tab = "workbench", taskId = "task-9")),
            HubDeepLink.classifyUrl("http://hub.local:8780/app/workbench/task/task-9", bases, preferDeepLink = true),
        )
        assertEquals(
            com.jason.homehub.data.HubUrlAction.ExternalBrowser("https://github.com/Jasonatafricanow/HomeHub-Android"),
            HubDeepLink.classifyUrl("https://github.com/Jasonatafricanow/HomeHub-Android", bases, preferDeepLink = false),
        )
        assertEquals(
            com.jason.homehub.data.HubUrlAction.Invalid,
            HubDeepLink.classifyUrl("javascript:alert(1)", bases, preferDeepLink = true),
        )
    }

    @Test
    fun rejectsTaskIdPathTraversalAndInvalidCharacters() {
        assertNull(HubDeepLink.parse("zhongshu://task/../../etc/passwd"))
        assertNull(HubDeepLink.parse("zhongshu://task/..%2F..%2Fadmin"))
        assertNull(HubDeepLink.parse("zhongshu://workbench/task/..%2Fapi"))
        assertNull(HubDeepLink.parse("zhongshu://workbench/task/valid-id/extra"))
        assertNull(HubDeepLink.parse("zhongshu://workbench?task_id=../secret"))
        assertNull(HubDeepLink.parse("https://hub.example.ts.net:8443/open/task/bad%20id"))
        assertNull(HubDeepLink.parse("zhongshu://task/${"a".repeat(81)}"))
        assertEquals("a".repeat(80), HubDeepLink.sanitizeTaskId("a".repeat(80)))
        assertNull(HubDeepLink.sanitizeTaskId("../x"))
        assertNull(HubDeepLink.sanitizeTaskId("a/b"))
        assertNull(HubDeepLink.sanitizeTaskId("a?b=1"))
    }
}
