package com.jason.homehub.ui

import com.jason.homehub.data.ChatCard
import com.jason.homehub.data.HubCounts
import com.jason.homehub.data.HubSnapshot
import com.jason.homehub.data.PendingApproval
import com.jason.homehub.data.PendingDeliverable
import com.jason.homehub.data.PendingHumanAction
import com.jason.homehub.notify.UrgentDecisionEngine
import com.jason.homehub.notify.UrgentDecisionKind
import com.jason.homehub.notify.UrgentDecisionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class WaveBDecisionsAndVncTest {

    @Test
    fun `collectPendingDecisions aggregates workbench and non-expired agent cards in priority order`() {
        val nowMs = Instant.parse("2026-12-23T10:00:00Z").toEpochMilli()
        val futureIso = "2026-12-23T10:05:00Z"
        val pastIso = "2026-12-23T09:55:00Z"

        val hub = HubSnapshot(
            pendingDeliverables = listOf(
                PendingDeliverable(
                    id = "dlv-1", taskId = "task-1", taskTitle = "完成页面", title = "交付",
                    revision = 1, status = "submitted", reviewStatus = "passed", reviewVerdict = "approved",
                    artifactUrl = "", bossWhy = "", bossWhat = "", bossBlocker = "", bossVerify = "打开页面核对",
                ),
            ),
            pendingApprovals = listOf(
                PendingApproval("apr-1", "task-2", "部署任务", "agy", "run_command", "执行部署审批", "细节"),
            ),
            pendingHumanActions = listOf(
                PendingHumanAction("hum-1", "task-3", "方案确认", "question", "urgent", "选方案A还是B", "请拍板"),
            ),
            counts = HubCounts(pendingDeliverables = 1, pendingApprovals = 1, pendingHumanActions = 1),
        )

        val cards = listOf(
            ChatCard.Approval(
                cardId = "approval:a1", approvalId = "a1", approvalKind = "pay",
                status = "pending", host = "shop.example.com", tail = "1234", label = "付款确认",
                owner = null, receipt = null, resolvedBy = null, expiresAt = futureIso,
            ),
            ChatCard.Takeover(
                cardId = "takeover:t1", takeoverId = "t1", tool = "agent_desktop",
                status = "pending", reason = "需要扫码登录", primaryViewerUrl = "/app/desktop/vnc.html",
                expiresAt = futureIso,
            ),
            ChatCard.SecretAsk(
                cardId = "secret:s1", requestId = "s1", secretKind = "login",
                label = "账号凭据", reason = "需要登录", host = "portal.example.com",
                status = "pending", tail = null, expiresAt = pastIso, // expired -> must be excluded
            ),
            ChatCard.WorkBenchConfirm(
                cardId = "wb_confirm:c1", confirmId = "c1", action = "dispatch",
                actionLabel = "正式派单", summary = "派单到工作站", targetLabel = "task-9",
                executorLabel = "agy", executorOnline = true, reason = "继续执行", warning = null,
                taskId = "task-9", status = "pending", resolvedBy = null, resultText = null,
                expiresAt = futureIso,
            ),
            ChatCard.Errand(
                cardId = "errand:e1", errandId = "e1", task = "查资料", model = null,
                status = "running", summary = null, detail = null, reports = emptyList(),
                usage = null, costLine = null,
            ),
        )

        val items = UrgentDecisionEngine.collectPendingDecisions(hub, cards, nowMs)
        assertEquals(6, items.size)
        // Expired secret ask excluded
        assertFalse(items.any { it.kind == UrgentDecisionKind.XY_SECRET_ASK })
        // Priority order: XY_APPROVAL, XY_TAKEOVER, XY_WB_CONFIRM, WB_APPROVAL, WB_HUMAN_ACTION, WB_DELIVERABLE
        assertEquals(
            listOf(
                UrgentDecisionKind.XY_APPROVAL,
                UrgentDecisionKind.XY_TAKEOVER,
                UrgentDecisionKind.XY_WB_CONFIRM,
                UrgentDecisionKind.WB_APPROVAL,
                UrgentDecisionKind.WB_HUMAN_ACTION,
                UrgentDecisionKind.WB_DELIVERABLE,
            ),
            items.map { it.kind },
        )
        assertEquals("zhongshu://agent/primary/chat", items[0].deepLink)
        assertEquals("zhongshu://task/task-2", items[3].deepLink)
        assertEquals("zhongshu://task/task-3", items[4].deepLink)
        assertEquals(UrgentDecisionSource.AGENT, items[0].source)
        assertEquals(UrgentDecisionSource.WORKBENCH, items[3].source)
    }

    @Test
    fun `computeNotificationDiff deduplicates by ID and cancels resolved items`() {
        val nowMs = Instant.parse("2026-12-23T10:00:00Z").toEpochMilli()
        val hub = HubSnapshot(
            pendingDeliverables = listOf(
                PendingDeliverable(
                    id = "dlv-99", taskId = "task-99", taskTitle = "常规交付", title = "交付",
                    revision = 1, status = "submitted", reviewStatus = "passed", reviewVerdict = "approved",
                    artifactUrl = "", bossWhy = "", bossWhat = "", bossBlocker = "", bossVerify = "",
                ),
            ),
            pendingApprovals = listOf(
                PendingApproval("apr-1", "task-1", "任务1", "agy", "tool", "审批1", ""),
                PendingApproval("apr-2", "task-2", "任务2", "agy", "tool", "审批2", ""),
            ),
        )
        val all = UrgentDecisionEngine.collectPendingDecisions(hub, emptyList(), nowMs)
        val diff = UrgentDecisionEngine.computeNotificationDiff(
            allDecisions = all,
            previouslyNotifiedIds = setOf("wb:apr:apr-1", "xy:tak:old-done"),
        )

        // Only apr-2 is new; dlv-99 is not urgent push; apr-1 already notified; old-done must cancel
        assertEquals(listOf("wb:apr:apr-2"), diff.toPost.map { it.id })
        assertEquals(setOf("xy:tak:old-done"), diff.toCancelIds)
        assertEquals(setOf("wb:apr:apr-1", "wb:apr:apr-2"), diff.activeUrgentIds)

        // Deterministic positive notification IDs in expected range
        val id1 = UrgentDecisionEngine.notificationIdFor("wb:apr:apr-1")
        val id2 = UrgentDecisionEngine.notificationIdFor("wb:apr:apr-2")
        assertTrue(id1 in 20_000..919_999)
        assertNotEquals(id1, id2)
    }

    @Test
    fun `countAgentLiveBadge deduplicates errand job and excludes expired cards`() {
        val nowMs = Instant.parse("2026-12-23T10:00:00Z").toEpochMilli()
        val cards = listOf(
            ChatCard.Errand(
                cardId = "errand:job-7", errandId = "job-7", task = "跑腿", model = null,
                status = "running", summary = null, detail = null, reports = emptyList(),
                usage = null, costLine = null,
            ),
            ChatCard.Takeover(
                cardId = "takeover:t1", takeoverId = "t1", tool = "agent_desktop",
                status = "pending", reason = "接管", primaryViewerUrl = null,
                expiresAt = "2026-12-23T10:10:00Z",
            ),
            ChatCard.SecretAsk(
                cardId = "secret:s-old", requestId = "s-old", secretKind = "login",
                label = "旧请求", reason = "", host = null, status = "pending", tail = null,
                expiresAt = "2026-12-23T09:50:00Z",
            ),
        )
        val counts = UrgentDecisionEngine.countAgentLiveBadge(
            agentCards = cards,
            activeErrandJobId = "job-7",
            errandActiveFlag = true,
            nowMs = nowMs,
        )
        assertEquals(1, counts.pendingCards)
        assertEquals(1, counts.runningErrands)
        assertEquals(2, counts.total)
    }

    @Test
    fun `VncKeyScriptBuilder and takeover target preserve takeover context`() {
        val js = VncKeyScriptBuilder.dispatchKeyJs("Escape", "Escape", 27, ctrl = true, alt = false)
        assertTrue(js.contains("KeyboardEvent"))
        assertTrue(js.contains("\"Escape\""))
        assertTrue(js.contains("ControlLeft"))

        val ctx = TakeoverOverlayContext(cardId = "takeover:42", toolName = "家里浏览器", reason = "需要扫码", expiresAt = null)
        val target = resolveTakeoverViewerTarget("agent_desktop", "http://192.0.2.10:6080/vnc.html?password=abc", "家里浏览器", ctx)
        assertTrue(target is LivePanelTarget.GatewayDesktop)
        assertEquals(ctx, target.takeoverContext())
        assertTrue((target as LivePanelTarget.GatewayDesktop).path.startsWith("/app/desktop/vnc.html"))
    }
}
