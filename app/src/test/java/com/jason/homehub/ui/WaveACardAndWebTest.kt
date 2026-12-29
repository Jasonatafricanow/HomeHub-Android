package com.jason.homehub.ui

import com.jason.homehub.data.ChatAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveACardAndWebTest {
    @Test
    fun classifyWebViewScheme_allowsDeepLinksAndExternalIntentsAndBlocksUnsafe() {
        assertEquals(WebSchemeAction.HTTP_WEB, classifyWebViewScheme("http"))
        assertEquals(WebSchemeAction.HTTP_WEB, classifyWebViewScheme("HTTPS"))
        assertEquals(WebSchemeAction.APP_DEEP_LINK, classifyWebViewScheme("zhongshu"))
        assertEquals(WebSchemeAction.APP_DEEP_LINK, classifyWebViewScheme("homehub"))
        assertEquals(WebSchemeAction.EXTERNAL_INTENT, classifyWebViewScheme("mailto"))
        assertEquals(WebSchemeAction.EXTERNAL_INTENT, classifyWebViewScheme("tel"))
        assertEquals(WebSchemeAction.BLOCK, classifyWebViewScheme("javascript"))
        assertEquals(WebSchemeAction.BLOCK, classifyWebViewScheme("file"))
        assertEquals(WebSchemeAction.BLOCK, classifyWebViewScheme(null))
    }

    @Test
    fun cardExpiry_computesAndFormatsCountdownAndExpired() {
        assertNull(computeCardExpiryRemainingMs(null, nowMs = 1_000L))
        assertNull(computeCardExpiryRemainingMs("not-an-iso", nowMs = 1_000L))

        val targetIso = "2026-12-23T01:10:00Z"
        val targetMs = java.time.Instant.parse(targetIso).toEpochMilli()

        val rem95s = computeCardExpiryRemainingMs(targetIso, nowMs = targetMs - 95_000L)
        assertEquals(95_000L, rem95s)
        assertEquals("剩余 1:35", formatCardExpiryLabel(rem95s))

        val rem90m = computeCardExpiryRemainingMs(targetIso, nowMs = targetMs - 5_400_000L)
        assertEquals("剩余 1h30m", formatCardExpiryLabel(rem90m))

        val expired = computeCardExpiryRemainingMs(targetIso, nowMs = targetMs + 1_000L)
        assertTrue(expired != null && expired <= 0L)
        assertEquals("已过期", formatCardExpiryLabel(expired))
        assertEquals("", formatCardExpiryLabel(null))
    }

    @Test
    fun chatAgent_preservesMetadataDefaults() {
        val simple = ChatAgent("agent-a", "Agent A", true)
        assertEquals("", simple.model)
        assertEquals(false, simple.running)
        assertEquals(0, simple.queued)

        val rich = ChatAgent("agent-a", "Agent A", true, model = "provider/model-1", running = true, queued = 2)
        assertEquals("provider/model-1", rich.model)
        assertTrue(rich.running)
        assertEquals(2, rich.queued)
    }

    @Test
    fun webSoftRefreshAndJsDialogHelpers_behaveSafely() {
        assertTrue(SOFT_REFRESH_JS.contains("window.refreshAll"))
        assertFalse(shouldFallbackToFullReload("\"soft\""))
        assertFalse(shouldFallbackToFullReload("soft"))
        assertFalse(shouldFallbackToFullReload("'soft'"))
        assertTrue(shouldFallbackToFullReload("\"reload\""))
        assertTrue(shouldFallbackToFullReload("null"))
        assertTrue(shouldFallbackToFullReload(null))
        assertTrue(shouldFallbackToFullReload(""))

        assertTrue(isDestructiveJsConfirm("确定要删除这条饮食记录吗？"))
        assertTrue(isDestructiveJsConfirm("Delete this workout?"))
        assertTrue(isDestructiveJsConfirm("确认清空今日草稿？"))
        assertFalse(isDestructiveJsConfirm("是否切换到当前家庭成员？"))

        assertTrue(shouldUseNumericJsPromptKeyboard("请输入克重", "150"))
        assertTrue(shouldUseNumericJsPromptKeyboard("输入体重", "72.5"))
        assertTrue(shouldUseNumericJsPromptKeyboard("请输入饮水量(ml)", ""))
        assertFalse(shouldUseNumericJsPromptKeyboard("请输入日期 (YYYY-MM-DD)", "2026-12-29"))
        assertFalse(shouldUseNumericJsPromptKeyboard("修改食物名称", ""))
        assertFalse(shouldUseNumericJsPromptKeyboard("备注说明", "无糖"))
    }
}
