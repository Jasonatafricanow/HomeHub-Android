package com.jason.homehub.ui

import com.jason.homehub.data.ChatCard
import com.jason.homehub.data.HubSnapshot
import com.jason.homehub.data.PendingApproval
import com.jason.homehub.notify.UrgentDecisionEngine
import com.jason.homehub.widget.HubSyncWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class WaveDHardeningTest {

    @Test
    fun `P0-3 encodeWebPathSegments preserves SPA hash fragments and query while encoding path segments`() {
        assertEquals("/app/proxypanel/#/proxies", encodeWebPathSegments("/app/proxypanel/#/proxies"))
        assertEquals("/app/proxypanel/?foo=1#/proxies?bar=2", encodeWebPathSegments("/app/proxypanel/?foo=1#/proxies?bar=2"))
        assertEquals("/app/workbench/task/my%20task/#/detail", encodeWebPathSegments("/app/workbench/task/my task/#/detail"))
        assertEquals("/app/piweb/chat?embed=1", encodeWebPathSegments("app/piweb/chat?embed=1"))
        // Dot-dot traversal segments still stripped cleanly while preserving #fragment
        assertEquals("/app/proxypanel/#/rules", encodeWebPathSegments("/app/../proxypanel/#/rules"))
    }

    @Test
    fun `P0-4 & P2-5 VncKeyScriptBuilder prioritizes RFB API, canvas target, PointerEvent right-click, and text input`() {
        val escJs = VncKeyScriptBuilder.dispatchKeyJs("Escape", "Escape", 27, ctrl = true, alt = false)
        assertTrue("should check window.UI.rfb.sendKey", escJs.contains("rfb.sendKey"))
        assertTrue("should include X11 Escape keysym", escJs.contains("65307") || escJs.contains("0xFF1B"))
        assertTrue(
            "canvas target should precede #noVNC_keyboardinput fallback",
            escJs.indexOf("#noVNC_screen canvas") in 1 until escJs.indexOf("getElementById('noVNC_keyboardinput')"),
        )

        val rcJs = VncKeyScriptBuilder.rightClickJs()
        assertTrue(rcJs.contains("PointerEvent"))
        assertTrue(rcJs.contains("pointerType: 'mouse'"))
        assertTrue(rcJs.contains("pointerdown"))
        assertTrue(rcJs.contains("contextmenu"))
        assertTrue(rcJs.contains("MouseEvent('mousedown'"))

        val kbJs = VncKeyScriptBuilder.focusKeyboardJs()
        assertTrue(kbJs.contains("noVNC_keyboard_button"))

        val textJs = VncKeyScriptBuilder.sendTextJs("hello world")
        assertTrue(textJs.contains("clipboardPasteFrom"))
        assertTrue(textJs.contains("\"hello world\""))
    }

    @Test
    fun `P0-4 shouldBlockExpiredCardAction blocks expired cards and permits active or stop actions`() {
        val nowMs = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
        val pastIso = "2026-12-23T11:59:00Z"
        val futureIso = "2026-12-23T12:05:00Z"

        assertTrue(shouldBlockExpiredCardAction(pastIso, "done", nowMs))
        assertTrue(shouldBlockExpiredCardAction(pastIso, "approve", nowMs))
        assertFalse(shouldBlockExpiredCardAction(pastIso, "stop", nowMs))
        assertFalse(shouldBlockExpiredCardAction(pastIso, "exit", nowMs))
        assertFalse(shouldBlockExpiredCardAction(futureIso, "done", nowMs))
        assertFalse(shouldBlockExpiredCardAction(null, "done", nowMs))

        val takeover = ChatCard.Takeover(
            cardId = "takeover:1", takeoverId = "1", tool = "agent_desktop",
            status = "pending", reason = "test", primaryViewerUrl = null, expiresAt = pastIso,
        )
        assertEquals(pastIso, cardExpiresAtOrNull(takeover))
    }

    @Test
    fun `P1-3 notification diff preserves existing alerts on transient fetch failure and covers secondary companion`() {
        val nowMs = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
        val futureIso = "2026-12-23T12:10:00Z"

        val secondaryCard = ChatCard.Takeover(
            cardId = "takeover:k1", takeoverId = "k1", tool = "agent_desktop",
            status = "pending", reason = "Assistant 需要人工确认", primaryViewerUrl = null, expiresAt = futureIso,
        )
        val hub = HubSnapshot(
            pendingApprovals = listOf(PendingApproval("apr-1", "task-1", "部署", "agy", "run", "审批", "")),
        )

        // Multi-companion aggregation includes assistant with distinct deep link
        val combined = UrgentDecisionEngine.collectPendingDecisionsByAgent(
            hub = hub,
            companionCards = mapOf("primary" to emptyList(), "assistant" to listOf(secondaryCard)),
            nowMs = nowMs,
        )
        assertTrue(combined.any { it.id == "ag:assistant:tak:k1" && it.deepLink == "zhongshu://agent/assistant/chat" })
        assertTrue(combined.any { it.id == "wb:apr:apr-1" })

        // Transient primary fetch failure must NOT cancel existing primary notification, while resolved assistant DOES cancel
        val prev = setOf("wb:apr:apr-1", "ag:apr:x1", "ag:assistant:tak:old")
        val partialFailDiff = UrgentDecisionEngine.computeNotificationDiff(
            allDecisions = combined,
            previouslyNotifiedIds = prev,
            hubAvailable = true,
            companionAvailable = true,
            failedCompanionIds = setOf("primary"),
        )
        assertFalse("primary alert must be preserved when primary fetch failed", "ag:apr:x1" in partialFailDiff.toCancelIds)
        assertTrue("primary alert remains in activeUrgentIds for dedup", "ag:apr:x1" in partialFailDiff.activeUrgentIds)
        assertTrue("resolved assistant alert cancels cleanly", "ag:assistant:tak:old" in partialFailDiff.toCancelIds)
        assertEquals(listOf("ag:assistant:tak:k1"), partialFailDiff.toPost.map { it.id })

        // Transient hub fetch failure must NOT cancel existing wb:* notification
        val hubFailDiff = UrgentDecisionEngine.computeNotificationDiff(
            allDecisions = emptyList(),
            previouslyNotifiedIds = setOf("wb:apr:apr-1", "ag:apr:x1"),
            hubAvailable = false,
            companionAvailable = true,
        )
        assertFalse("wb alert must be preserved when hub fetch failed", "wb:apr:apr-1" in hubFailDiff.toCancelIds)
        assertTrue("wb alert remains tracked", "wb:apr:apr-1" in hubFailDiff.activeUrgentIds)
        assertTrue("primary empty list cancels resolved primary alert", "ag:apr:x1" in hubFailDiff.toCancelIds)

        // HubSyncWorker interval upgraded to 15 minutes
        assertEquals(15L, HubSyncWorker.SYNC_INTERVAL_MINUTES)
    }
}
