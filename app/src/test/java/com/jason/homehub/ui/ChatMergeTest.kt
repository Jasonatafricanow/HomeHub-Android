package com.jason.homehub.ui

import com.jason.homehub.data.ChatCard
import com.jason.homehub.data.ChatErrandReport
import com.jason.homehub.data.ChatPendingSend
import com.jason.homehub.data.ChatTurnItem
import com.jason.homehub.data.formatChatTimeHhmm
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.TimeZone

class ChatMergeTest {

    private fun errand(
        id: String,
        status: String,
        createdAt: String,
        updatedAt: String = createdAt,
        summary: String? = null,
        reports: List<ChatErrandReport> = emptyList(),
        costLine: String? = null,
    ) = ChatCard.Errand(
        cardId = "errand:$id",
        errandId = id,
        task = "Task $id",
        model = "gemini",
        status = status,
        summary = summary,
        detail = null,
        reports = reports,
        usage = null,
        costLine = costLine,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    @Test
    fun mergeTurnItems_insertsCardChronologically() {
        val base = listOf<ChatTurnItem>(
            ChatTurnItem.User("u1", "2026-12-17T08:00:00Z", "hi", 0, false),
            ChatTurnItem.User("u2", "2026-12-17T10:00:00Z", "later", 0, false),
        )
        val oldCard = errand("1", "done", createdAt = "2026-12-17T09:00:00Z")
        val extras = listOf<ChatTurnItem>(
            ChatTurnItem.CardMsg(oldCard.cardId, "2026-12-17T11:00:00Z", oldCard),
        )
        val merged = mergeTurnItems(base, extras)
        assertEquals(listOf("u1", "errand:1", "u2"), merged.map { it.id })
    }

    @Test
    fun mergeTurnItems_prefersNewerCardAndPreservesFields() {
        val stale = errand(
            "2",
            status = "running",
            createdAt = "2026-12-17T09:00:00Z",
            updatedAt = "2026-12-17T09:01:00Z",
            reports = listOf(ChatErrandReport("step", "started", "2026-12-17T09:01:00Z")),
        )
        val fresh = errand(
            "2",
            status = "done",
            createdAt = "2026-12-17T09:00:00Z",
            updatedAt = "2026-12-17T09:05:00Z",
            summary = "all good",
            reports = emptyList(),
        )
        val base = listOf<ChatTurnItem>(ChatTurnItem.CardMsg("lan:card:2", stale.createdAt, stale))
        val extras = listOf<ChatTurnItem>(ChatTurnItem.CardMsg("errand:2", fresh.createdAt, fresh))
        val merged = mergeTurnItems(base, extras)
        assertEquals(1, merged.size)
        val card = (merged[0] as ChatTurnItem.CardMsg).card as ChatCard.Errand
        assertEquals("done", card.status)
        assertEquals("all good", card.summary)
        assertEquals(1, card.reports.size)
        assertFalse(card.isActive)
    }

    @Test
    fun mergeTurnItems_skipsOldNonCardExtrasAndUpdatesNoticeRef() {
        val base = listOf<ChatTurnItem>(
            ChatTurnItem.Notice("lan:n1", "2026-12-17T09:00:00Z", "step 1", ref = "r1"),
            ChatTurnItem.User("u1", "2026-12-17T09:10:00Z", "ok", 0, false),
        )
        val extras = listOf<ChatTurnItem>(
            ChatTurnItem.Notice("progress-r1", "2026-12-17T09:02:00Z", "step 2", ref = "r1"),
            ChatTurnItem.Notice("old-n", "2026-12-17T08:50:00Z", "old", ref = null),
            ChatTurnItem.Notice("new-n", "2026-12-17T09:05:00Z", "new", ref = null),
        )
        val merged = mergeTurnItems(base, extras)
        assertEquals(listOf("lan:n1", "new-n", "u1"), merged.map { it.id })
        assertEquals("step 2", (merged[0] as ChatTurnItem.Notice).text)
    }

    @Test
    fun patchCardStatus_updatesAllErrandFields() {
        val initial = errand("3", "running", "2026-12-17T09:00:00Z")
        val items = listOf<ChatTurnItem>(ChatTurnItem.CardMsg("errand:3", initial.createdAt, initial))
        val patch = JSONObject()
            .put("status", "interrupted")
            .put("summary", "gateway restarted")
            .put("detail", "stopped cleanly")
            .put("costLine", "\$0.02")
            .put("updatedAt", "2026-12-17T09:10:00Z")
            .put(
                "reports",
                JSONArray().put(
                    JSONObject().put("kind", "warn").put("text", "restarting").put("at", "2026-12-17T09:09:59Z"),
                ),
            )
            .put("usage", JSONObject().put("calls", 3).put("tools", 5).put("cost", 0.02))
        val patched = patchCardStatus(items, "errand:3", patch)
        val card = (patched[0] as ChatTurnItem.CardMsg).card as ChatCard.Errand
        assertEquals("interrupted", card.status)
        assertEquals("gateway restarted", card.summary)
        assertEquals("stopped cleanly", card.detail)
        assertEquals("\$0.02", card.costLine)
        assertEquals("2026-12-17T09:10:00Z", card.updatedAt)
        assertEquals(1, card.reports.size)
        assertEquals(3, card.usage?.calls)
    }

    @Test
    fun formatChatTimeHhmm_usesSystemLocalTimezone() {
        val prev = TimeZone.getDefault()
        try {
            val zone = ZoneId.of("Etc/GMT-2") // fixed UTC+2 (IANA Etc sign convention)
            TimeZone.setDefault(TimeZone.getTimeZone("Etc/GMT-2"))
            val today = LocalDate.now(zone)
            val instToday = today.atTime(8, 15).atZone(ZoneId.of("UTC")).toInstant()
            val expectedToday = instToday.atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
            assertEquals(expectedToday, formatChatTimeHhmm(instToday.toString()))

            val otherDay = today.minusDays(2).atTime(23, 30).atZone(ZoneId.of("UTC")).toInstant()
            val formattedOther = formatChatTimeHhmm(otherDay.toString())
            assertTrue("Expected date prefix for non-today: $formattedOther", formattedOther.contains("/"))
            assertTrue("Expected 01:30 in UTC+2: $formattedOther", formattedOther.endsWith("01:30"))

            assertEquals("", formatChatTimeHhmm(""))
            assertEquals("", formatChatTimeHhmm("not-a-date"))
            assertEquals(Instant.parse("2026-12-17T08:00:00Z"), com.jason.homehub.data.parseIsoInstantOrNull("2026-12-17T10:00:00+02:00"))
        } finally {
            TimeZone.setDefault(prev)
        }
    }

    @Test
    fun workbenchConfirmCard_parsesMergesAndPatches() {
        val raw = JSONObject()
            .put("cardId", "wb_confirm:abc123")
            .put("kind", "workbench_confirm")
            .put("confirmId", "abc123")
            .put("action", "dispatch")
            .put("actionLabel", "正式派单")
            .put("summary", "新建任务并派单给 agy")
            .put("targetLabel", "中枢App四项修复")
            .put("executorLabel", "Antigravity (agy)")
            .put("executorOnline", true)
            .put("reason", "管理员指令")
            .put("taskId", "task-1")
            .put("status", "pending")
            .put("createdAt", "2026-12-17T18:00:00Z")
            .put("updatedAt", "2026-12-17T18:00:00Z")
            .put("expiresAt", "2026-12-17T18:15:00Z")
        val parsed = ChatCard.fromJson(raw) as ChatCard.WorkBenchConfirm
        assertEquals("wb_confirm:abc123", parsed.cardId)
        assertEquals("正式派单", parsed.actionLabel)
        assertEquals(true, parsed.executorOnline)
        assertEquals("pending", parsed.status)

        val patch = JSONObject()
            .put("status", "confirmed")
            .put("resolvedBy", "web")
            .put("resultText", "已确认并正式派单给 agy（task-1）")
            .put("updatedAt", "2026-12-17T18:01:00Z")
        val patched = patchCardStatus(listOf(ChatTurnItem.CardMsg(parsed.cardId, parsed.createdAt, parsed)), parsed.cardId, patch)
        val after = (patched[0] as ChatTurnItem.CardMsg).card as ChatCard.WorkBenchConfirm
        assertEquals("confirmed", after.status)
        assertEquals("web", after.resolvedBy)
        assertEquals("已确认并正式派单给 agy（task-1）", after.resultText)

        // Merging a stale copy must keep the newer confirmed state
        val merged = mergeChatCards(after, parsed) as ChatCard.WorkBenchConfirm
        assertEquals("confirmed", merged.status)
        assertEquals("已确认并正式派单给 agy（task-1）", merged.resultText)
    }

    @Test
    fun o52Cards_parsePatchAndResolveTakeoverViewer() {
        val approvalRaw = JSONObject()
            .put("cardId", "approval:ap1")
            .put("kind", "approval")
            .put("approvalId", "ap1")
            .put("approvalKind", "pay")
            .put("host", "shop.test")
            .put("status", "pending")
            .put("screenshotPath", "/data/agent/workspace/screenshots/pay-1.png")
            .put("disclaimer", "未经模型核验")
            .put("expiresAt", "2026-12-23T01:10:00Z")
            .put(
                "receipt",
                JSONObject()
                    .put("button", "Pay Now")
                    .put("moreCount", 3)
                    .put("amount", "$99.00")
                    .put("items", JSONArray().put(JSONObject().put("name", "Ticket").put("amount", "$99.00"))),
            )
        val ap = ChatCard.fromJson(approvalRaw) as ChatCard.Approval
        assertEquals("/data/agent/workspace/screenshots/pay-1.png", ap.screenshotPath)
        assertEquals("未经模型核验", ap.disclaimer)
        assertEquals("2026-12-23T01:10:00Z", ap.expiresAt)
        assertEquals("Pay Now", ap.receipt?.button)
        assertEquals(3, ap.receipt?.moreCount)

        val secretRaw = JSONObject()
            .put("cardId", "secret:r1")
            .put("kind", "secret_ask")
            .put("requestId", "r1")
            .put("secretKind", "card")
            .put("label", "招行卡")
            .put("reason", "结账")
            .put("owner", "self")
            .put("can_save", true)
            .put("status", "pending")
        val sec = ChatCard.fromJson(secretRaw) as ChatCard.SecretAsk
        assertTrue(sec.canSave)
        assertEquals("self", sec.owner)
        val patchedSec = patchCardStatus(
            listOf(ChatTurnItem.CardMsg(sec.cardId, "", sec)),
            sec.cardId,
            JSONObject().put("status", "fulfilled").put("tail", "4242").put("saved", true).put("label", "招行主卡"),
        )
        val doneSec = (patchedSec[0] as ChatTurnItem.CardMsg).card as ChatCard.SecretAsk
        assertEquals("fulfilled", doneSec.status)
        assertEquals("4242", doneSec.tail)
        assertEquals(true, doneSec.saved)
        assertEquals("招行主卡", doneSec.label)

        val takeoverRaw = JSONObject()
            .put("cardId", "takeover:tk1")
            .put("kind", "computer_takeover")
            .put("takeoverId", "tk1")
            .put("tool", "agent_desktop")
            .put("status", "pending")
            .put("screenshotPath", "/data/agent/workspace/screenshots/handoff-tk1.jpg")
            .put(
                "viewerUrls",
                JSONArray()
                    .put(JSONObject().put("label", "Tailscale").put("url", "http://198.51.100.10:8780/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale&password=abc"))
                    .put(JSONObject().put("label", "局域网").put("url", "http://192.0.2.10:8780/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale&password=abc")),
            )
        val tk = ChatCard.fromJson(takeoverRaw) as ChatCard.Takeover
        assertEquals(2, tk.viewerUrls.size)
        assertEquals("/data/agent/workspace/screenshots/handoff-tk1.jpg", tk.screenshotPath)

        val resolvedDesk = resolveTakeoverViewerTarget("agent_desktop", tk.primaryViewerUrl, "家里浏览器")
        assertTrue(resolvedDesk is LivePanelTarget.GatewayDesktop)
        assertEquals(
            "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale&password=abc",
            (resolvedDesk as LivePanelTarget.GatewayDesktop).path,
        )
        val resolvedLegacy = resolveTakeoverViewerTarget("agent_desktop", "http://192.0.2.10:6080/vnc.html?password=xyz", "家里浏览器")
        assertTrue(resolvedLegacy is LivePanelTarget.GatewayDesktop)
        assertTrue((resolvedLegacy as LivePanelTarget.GatewayDesktop).path.startsWith("/app/desktop/vnc.html?"))
        assertTrue(resolvedLegacy.path.contains("password=xyz"))
        val resolvedCloud = resolveTakeoverViewerTarget("agent_computer", "https://cloud.example/vnc", "云电脑")
        assertTrue(resolvedCloud is LivePanelTarget.ExternalViewer)
        assertEquals("https://cloud.example/vnc", (resolvedCloud as LivePanelTarget.ExternalViewer).url)
    }

    @Test
    fun reconcilePendingSends_preventsEatingDuplicatesAndPhotos() {
        val t0 = Instant.parse("2026-12-17T18:00:00Z").toEpochMilli()
        val oldUser = ChatTurnItem.User("u-old", "2026-12-17T17:59:00Z", "好", 0, false)
        val oldPhoto = ChatTurnItem.User("u-photo-old", "2026-12-17T17:59:30Z", "（发来图片）", 1, false)
        val notice = ChatTurnItem.Notice("lan:n1", "2026-12-17T18:00:02Z", "系统提醒", null)

        val pText1 = ChatPendingSend("c1", "好", "", "20:00", sentAtMs = t0, knownUserIds = setOf("u-old", "u-photo-old"), acked = true)
        val pText2 = ChatPendingSend("c2", "好", "", "20:00", sentAtMs = t0 + 1000, knownUserIds = setOf("u-old", "u-photo-old"), acked = true)
        val pPhoto = ChatPendingSend("c3", "", "图片 1 张", "20:00", sentAtMs = t0 + 2000, knownUserIds = setOf("u-old", "u-photo-old"), imageCount = 1, acked = true)
        val pFailed = ChatPendingSend("c4", "断网了", "", "20:00", sentAtMs = t0, knownUserIds = setOf("u-old"), failed = true, error = "timeout")

        // Before new messages land: nothing cleared even though notice arrived and old duplicates exist
        val stillPending = reconcilePendingSends(listOf(pText1, pText2, pPhoto, pFailed), listOf(oldUser, oldPhoto, notice), t0 + 3_000)
        assertEquals(listOf("c1", "c2", "c3", "c4"), stillPending.map { it.clientId })

        // First "好" lands + photo lands -> only c1 and c3 are cleared; c2 (second "好") and c4 (failed) stay
        val newText1 = ChatTurnItem.User("u-new-1", "2026-12-17T18:00:01Z", "好", 0, false)
        val newPhoto = ChatTurnItem.User("u-new-p", "2026-12-17T18:00:03Z", "请看看这张图片。\n\n[用户发来 1 张图片]", 1, false)
        val afterPartial = reconcilePendingSends(stillPending, listOf(oldUser, oldPhoto, notice, newText1, newPhoto), t0 + 5_000)
        assertEquals(listOf("c2", "c4"), afterPartial.map { it.clientId })

        // Stale unlanded ACK expires after 120s, failed stays
        val afterStale = reconcilePendingSends(afterPartial, listOf(oldUser, oldPhoto, notice, newText1, newPhoto), t0 + 130_000)
        assertEquals(listOf("c4"), afterStale.map { it.clientId })
    }

    @Test
    fun dedupeTurnItemIds_suffixesOnlyCollisions() {
        val items = listOf<ChatTurnItem>(
            ChatTurnItem.Notice("lan:1", "2026-12-17T18:00:00Z", "a", null),
            ChatTurnItem.Notice("lan:1", "2026-12-17T18:00:00Z", "b", null),
            ChatTurnItem.User("u1", "2026-12-17T18:00:01Z", "c", 0, false),
        )
        assertEquals(listOf("lan:1", "lan:1#1", "u1"), dedupeTurnItemIds(items).map { it.id })
    }

    @Test
    fun parseSessionSlashCommand_handlesControlCommandsAndIgnoresPlainText() {
        assertEquals(ParsedSlashCommand("compact", ""), parseSessionSlashCommand("/compact"))
        assertEquals(ParsedSlashCommand("compact", "保留待办与结论"), parseSessionSlashCommand("  /compact   保留待办与结论 "))
        assertEquals(ParsedSlashCommand("compact", "focus"), parseSessionSlashCommand("/COMPACT@agent_bot focus"))
        assertEquals(ParsedSlashCommand("new", ""), parseSessionSlashCommand("/new"))
        assertEquals(ParsedSlashCommand("new", "无痕"), parseSessionSlashCommand("/new 无痕"))
        assertEquals(ParsedSlashCommand("stop", ""), parseSessionSlashCommand("/stop"))
        assertEquals(ParsedSlashCommand("stop", ""), parseSessionSlashCommand("/abort"))
        assertEquals(ParsedSlashCommand("model", ""), parseSessionSlashCommand("/model"))
        assertEquals(ParsedSlashCommand("sessions", ""), parseSessionSlashCommand("/sessions"))
        assertEquals(ParsedSlashCommand("status", ""), parseSessionSlashCommand("/status"))
        assertEquals(ParsedSlashCommand("live", ""), parseSessionSlashCommand("/live"))
        assertEquals(ParsedSlashCommand("todo", ""), parseSessionSlashCommand("/todo"))

        // Non-empty args on no-arg UI/stop commands or unknown commands stay normal text
        assertNull(parseSessionSlashCommand("/model gemini"))
        assertNull(parseSessionSlashCommand("/stop now"))
        assertNull(parseSessionSlashCommand("/unknown"))
        assertNull(parseSessionSlashCommand("/"))
        assertNull(parseSessionSlashCommand(""))
        assertNull(parseSessionSlashCommand("帮我看看 /compact 怎么用"))

        assertTrue(isIncognitoSlashArg("无痕"))
        assertTrue(isIncognitoSlashArg("INCOGNITO"))
        assertTrue(isIncognitoSlashArg("private"))
        assertFalse(isIncognitoSlashArg(""))
        assertFalse(isIncognitoSlashArg("普通"))
    }

    @Test
    fun parseToolResult_parsesImagesAndEntryIdAndHelpers() {
        val raw = JSONObject()
            .put("kind", "assistant")
            .put("id", "asst-1")
            .put("at", "2026-12-22T20:00:00Z")
            .put(
                "parts",
                JSONArray().put(
                    JSONObject()
                        .put("kind", "tool")
                        .put("callId", "call-1")
                        .put("name", "agent_desktop")
                        .put("args", JSONObject().put("action", "screenshot"))
                        .put(
                            "result",
                            JSONObject()
                                .put("text", """{"content":[{"type":"text","text":"{\"file\":\"/data/agent/workspace/out.png\"}"}]}""")
                                .put("isError", false)
                                .put("durationMs", 420)
                                .put("images", 2)
                                .put("entryId", "ent-99"),
                        ),
                ),
            )
        val parsed = ChatTurnItem.fromJson(raw) as ChatTurnItem.Assistant
        val tool = parsed.parts.single() as com.jason.homehub.data.ChatStepPart.Tool
        assertEquals("ent-99", tool.result?.entryId)
        assertEquals(2, tool.result?.images)
        assertEquals(420L, tool.result?.durationMs)

        val pretty = com.jason.homehub.data.prettyToolResultText(tool.result!!.text)
        assertTrue(pretty.contains("/data/agent/workspace/out.png"))
        assertEquals(listOf("/data/agent/workspace/out.png"), com.jason.homehub.data.extractImagePathsInText(pretty))
        assertEquals(emptyList<String>(), com.jason.homehub.data.extractImagePathsInText("/safe/../secret.png"))

        assertEquals(
            "请帮我看下",
            com.jason.homehub.data.stripUserSavedImageNote("请帮我看下\n\n[用户发来 2 张图片，已保存：/tmp/a.jpg]", 2),
        )
        assertTrue(com.jason.homehub.data.isToolResultTruncated("前文\n…（共 12000 字）"))
        assertFalse(com.jason.homehub.data.isToolResultTruncated("普通输出"))
    }

    @Test
    fun visiblePartial_stripsHiddenClosedUnclosedAndTailFragments() {
        assertEquals(
            "你好，正在查",
            visiblePartial("你好，正在查<memory>secret fact</memory>"),
        )
        assertEquals(
            "先回答你",
            visiblePartial("先回答你\n<mr_mem_proposal>{\"op\":\"add\"}"),
        )
        assertEquals(
            "第一段\n\n第二段",
            visiblePartial("第一段<state>ok</state>\n\n第二段<mr_ir>internal"),
        )
        assertEquals(
            "正常内容",
            visiblePartial("正常内容<mr_mem_pro"),
        )
        assertEquals(
            "a < b 保持原样",
            visiblePartial("a < b 保持原样"),
        )
        assertEquals("", visiblePartial("<mr_mem_proposal>only hidden"))
    }

    @Test
    fun markdownParser_handlesHeadingsListsItalicLinksAndTables() {
        val md = """
            # 标题一
            - 第一项 *斜体* 与 **加粗** 和 `foo_bar`
            1. 链接 [工作台](zhongshu://workbench/task/t-1) 和 https://example.com/a?x=1。

            | 名称 | 状态 |
            | --- | --- |
            | 网关 | **在线** |
            | 桌面 | 正常 |

            ```kt
            val x = 1
            ```
        """.trimIndent()
        val blocks = parseMarkdownBlocks(md)
        assertEquals(MdBlock.Heading(1, "标题一"), blocks[0])
        assertEquals(MdBlock.BulletItem(0, "第一项 *斜体* 与 **加粗** 和 `foo_bar`"), blocks[1])
        assertEquals(MdBlock.OrderedItem(0, "1", "链接 [工作台](zhongshu://workbench/task/t-1) 和 https://example.com/a?x=1。"), blocks[2])
        val table = blocks[3] as MdBlock.Table
        assertEquals(listOf("名称", "状态"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("网关", "**在线**"), table.rows[0])
        val fence = blocks[4] as MdBlock.CodeFence
        assertEquals("kt", fence.lang)
        assertEquals("val x = 1", fence.code)

        val spans1 = parseMarkdownInline("见 *重点* 和 my_var_name 以及 _斜体_")
        assertTrue(spans1.contains(MdInlineSpan.Italic("重点")))
        assertTrue(spans1.contains(MdInlineSpan.Italic("斜体")))
        assertTrue(spans1.any { it is MdInlineSpan.Plain && it.text.contains("my_var_name") })

        val spans2 = parseMarkdownInline("打开 [任务](zhongshu://task/t-9) 或 https://admin.example.com/test，完成")
        assertTrue(spans2.contains(MdInlineSpan.Link("任务", "zhongshu://task/t-9")))
        assertTrue(spans2.contains(MdInlineSpan.Link("https://admin.example.com/test", "https://admin.example.com/test")))
    }
}
