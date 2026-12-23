package com.jason.homehub

import com.jason.homehub.band.BandNotificationFilter
import com.jason.homehub.band.NotificationDropReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class BandNotificationFilterTest {

    @Before
    fun resetDedup() {
        BandNotificationFilter.clearDedupForTest()
    }

    @Test
    fun forwardsCoreCommAndMapsChineseLabels() {
        val wx = BandNotificationFilter.evaluate(
            packageName = "com.tencent.mm",
            title = "张三",
            body = "晚上七点踢球",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            nowMs = 10_000L,
        )
        assertNotNull(wx)
        assertEquals("微信", wx!!.appName)
        assertEquals("com.tencent.mm", wx.packageName)
        assertEquals("张三", wx.title)
        assertEquals("晚上七点踢球", wx.body)

        // Non-core app blocked when forwardAllApps=false, allowed when true
        val promoBlocked = BandNotificationFilter.evaluate(
            packageName = "com.taobao.taobao",
            title = "促销",
            body = "限时特惠",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            fallbackAppLabel = "淘宝",
            nowMs = 10_000L,
        )
        assertNull(promoBlocked)

        val promoAllowed = BandNotificationFilter.evaluate(
            packageName = "com.taobao.taobao",
            title = "物流通知",
            body = "快递已签收",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = true,
            fallbackAppLabel = "淘宝",
            nowMs = 10_000L,
        )
        assertNotNull(promoAllowed)
        assertEquals("淘宝", promoAllowed!!.appName)
    }

    @Test
    fun blocksSelfOngoingAndGroupSummaryButAllowsCalls() {
        assertNull(
            BandNotificationFilter.evaluate(
                packageName = "com.jason.homehub",
                title = "小米手环 11 · 已连接",
                body = "透传桥运行中",
                isOngoing = false,
                isGroupSummary = false,
                isCallCategory = false,
                forwardAllApps = true,
                nowMs = 20_000L,
            ),
        )
        assertNull(
            BandNotificationFilter.evaluate(
                packageName = "com.tencent.mm",
                title = "微信",
                body = "3条新消息",
                isOngoing = false,
                isGroupSummary = true,
                isCallCategory = false,
                forwardAllApps = true,
                nowMs = 20_000L,
            ),
        )
        assertNull(
            BandNotificationFilter.evaluate(
                packageName = "com.tencent.mm",
                title = "正在通话中",
                body = "点击返回",
                isOngoing = true,
                isGroupSummary = false,
                isCallCategory = false,
                forwardAllApps = true,
                nowMs = 20_000L,
            ),
        )
        val call = BandNotificationFilter.evaluate(
            packageName = "com.vivo.dialer",
            title = "来电",
            body = "家人",
            isOngoing = true,
            isGroupSummary = false,
            isCallCategory = true,
            forwardAllApps = false,
            nowMs = 20_000L,
        )
        assertNotNull(call)
        assertEquals("来电", call!!.appName)
    }

    @Test
    fun deduplicatesIdenticalNotificationWithinFiveSeconds() {
        val first = BandNotificationFilter.evaluate(
            packageName = "org.telegram.messenger",
            title = "Primary Agent",
            body = "任务已签收",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            conversationCooldownMs = 0L,
            nowMs = 100_000L,
        )
        assertNotNull(first)
        assertEquals("Telegram", first!!.appName)

        val dup = BandNotificationFilter.evaluate(
            packageName = "org.telegram.messenger",
            title = "Primary Agent",
            body = "任务已签收",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            conversationCooldownMs = 0L,
            nowMs = 102_000L,
        )
        assertNull(dup)

        val afterWindow = BandNotificationFilter.evaluate(
            packageName = "org.telegram.messenger",
            title = "Primary Agent",
            body = "任务已签收",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            conversationCooldownMs = 0L,
            nowMs = 106_000L,
        )
        assertNotNull(afterWindow)
    }

    @Test
    fun throttlesSameConversationBurstFor30SecondsButAllowsOtherChatsAndCalls() {
        val d1 = BandNotificationFilter.evaluateWithDecision(
            packageName = "com.tencent.mm",
            title = "家族群",
            body = "张三: 早上好",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            nowMs = 200_000L,
        )
        assertNotNull(d1.payload)
        assertEquals(NotificationDropReason.NONE, d1.dropReason)

        // Rapid follow-up in same group with unread count suffix "(4)" -> suppressed by 30s cooldown
        val d2 = BandNotificationFilter.evaluateWithDecision(
            packageName = "com.tencent.mm",
            title = "家族群(4)",
            body = "[4条] 李四: 中午吃啥",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            nowMs = 203_000L,
        )
        assertNull(d2.payload)
        assertEquals(NotificationDropReason.COOLDOWN, d2.dropReason)

        // Different chat in WeChat passes immediately without waiting 30s
        val otherChat = BandNotificationFilter.evaluateWithDecision(
            packageName = "com.tencent.mm",
            title = "妈妈",
            body = "记得带伞",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            nowMs = 204_000L,
        )
        assertNotNull(otherChat.payload)

        // Same group still suppressed at +29s, then allowed at +31s
        assertEquals(
            NotificationDropReason.COOLDOWN,
            BandNotificationFilter.evaluateWithDecision(
                packageName = "com.tencent.mm",
                title = "家族群[5条]",
                body = "王五: OK",
                isOngoing = false,
                isGroupSummary = false,
                isCallCategory = false,
                forwardAllApps = false,
                nowMs = 229_000L,
            ).dropReason,
        )
        assertNotNull(
            BandNotificationFilter.evaluate(
                packageName = "com.tencent.mm",
                title = "家族群",
                body = "王五: 出发了",
                isOngoing = false,
                isGroupSummary = false,
                isCallCategory = false,
                forwardAllApps = false,
                nowMs = 231_000L,
            ),
        )
    }

    @Test
    fun suppressesMessagesWhenPhoneScreenIsOnButNeverSuppressesCalls() {
        val msgSuppressed = BandNotificationFilter.evaluateWithDecision(
            packageName = "com.tencent.mm",
            title = "同事",
            body = "发你文件了",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            isPhoneScreenOn = true,
            nowMs = 300_000L,
        )
        assertNull(msgSuppressed.payload)
        assertEquals(NotificationDropReason.SCREEN_ON, msgSuppressed.dropReason)

        val callAllowed = BandNotificationFilter.evaluateWithDecision(
            packageName = "com.vivo.dialer",
            title = "来电",
            body = "快递",
            isOngoing = true,
            isGroupSummary = false,
            isCallCategory = true,
            forwardAllApps = false,
            isPhoneScreenOn = true,
            nowMs = 300_500L,
        )
        assertNotNull(callAllowed.payload)
        assertEquals(NotificationDropReason.NONE, callAllowed.dropReason)
    }

    @Test
    fun forwardsSelfUrgentDecisionsToBandWhileStillBlockingSelfOngoingAndOtherChannels() {
        // Urgent decision channel + non-ongoing -> allowed even when forwardAllApps=false
        val urgent = BandNotificationFilter.evaluateWithDecision(
            packageName = BandNotificationFilter.SELF_PACKAGE,
            title = "【待审批】付款确认",
            body = "代理等待你确认审批",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = false,
            channelId = BandNotificationFilter.URGENT_DECISION_CHANNEL_ID,
            nowMs = 400_000L,
        )
        assertNotNull(urgent.payload)
        assertEquals(NotificationDropReason.NONE, urgent.dropReason)
        assertEquals("中枢", urgent.payload!!.appName)
        assertEquals("【待审批】付款确认", urgent.payload!!.title)

        // Foreground service ongoing notification from self -> strictly blocked even on urgent channel
        val ongoingSelf = BandNotificationFilter.evaluateWithDecision(
            packageName = BandNotificationFilter.SELF_PACKAGE,
            title = "小米手环 11 · 已连接",
            body = "透传桥运行中",
            isOngoing = true,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = true,
            channelId = BandNotificationFilter.URGENT_DECISION_CHANNEL_ID,
            nowMs = 401_000L,
        )
        assertNull(ongoingSelf.payload)
        assertEquals(NotificationDropReason.IGNORED, ongoingSelf.dropReason)

        // Non-urgent channel from self -> strictly blocked
        val otherChannelSelf = BandNotificationFilter.evaluateWithDecision(
            packageName = BandNotificationFilter.SELF_PACKAGE,
            title = "同步完成",
            body = "健康数据已同步",
            isOngoing = false,
            isGroupSummary = false,
            isCallCategory = false,
            forwardAllApps = true,
            channelId = "band_bridge_status",
            nowMs = 402_000L,
        )
        assertNull(otherChannelSelf.payload)
        assertEquals(NotificationDropReason.IGNORED, otherChannelSelf.dropReason)
    }
}
