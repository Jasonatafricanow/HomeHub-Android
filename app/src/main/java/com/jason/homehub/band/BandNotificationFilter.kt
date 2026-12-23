package com.jason.homehub.band

/**
 * Pure-JVM notification filter & short-window deduplicator for Mi Band 11 wrist forwarding.
 *
 * Defaults to high-signal communication apps (WeChat, Telegram, SMS, Calls, Feishu, WeCom,
 * DingTalk, QQ, Alipay, Calendar) while optionally supporting all user apps, and strictly blocks
 * self-echo, ongoing foreground banners (except incoming calls), and Android group summaries.
 */
data class WristNotificationPayload(
    val packageName: String,
    val appName: String,
    val title: String,
    val body: String,
)

enum class NotificationDropReason {
    NONE,
    IGNORED,
    SCREEN_ON,
    DEDUP,
    COOLDOWN,
}

data class NotificationFilterDecision(
    val payload: WristNotificationPayload?,
    val dropReason: NotificationDropReason,
)

object BandNotificationFilter {
    private const val DEDUP_WINDOW_MS = 5_000L
    const val DEFAULT_CONVERSATION_COOLDOWN_MS = 30_000L

    private val TITLE_COUNT_SUFFIX_REGEX = Regex("""\s*(?:[\[(（]\s*\d+\s*条?\s*[\])）])\s*$""")

    const val SELF_PACKAGE = "com.jason.homehub"
    const val URGENT_DECISION_CHANNEL_ID = "zhongshu_urgent_decisions"

    private val HARD_BLOCKED_PACKAGES = setOf(
        "nodomain.freeyourgadget.gadgetbridge",
        "com.android.systemui",
        "android",
        "com.vivo.daemonService",
        "com.vivo.abe",
        "com.android.providers.downloads",
    )

    val CORE_COMM_PACKAGES: Set<String> = setOf(
        // WeChat & messaging
        "com.tencent.mm",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "com.tencent.mobileqq",
        "com.tencent.wework",
        "com.ss.android.lark",
        "com.alibaba.android.rimet",
        "com.eg.android.AlipayGphone",
        "com.whatsapp",
        // SMS & Phone / Calls (AOSP + OriginOS/vivo)
        "com.android.mms",
        "com.android.mms.service",
        "com.vivo.mms",
        "com.google.android.apps.messaging",
        "com.android.incallui",
        "com.android.server.telecom",
        "com.android.dialer",
        "com.vivo.dialer",
        "com.os.callservice",
        "com.android.contacts",
        // Calendar / reminders
        "com.android.calendar",
        "com.bbk.calendar",
        "com.google.android.calendar",
    )

    private val FRIENDLY_LABELS: Map<String, String> = mapOf(
        SELF_PACKAGE to "中枢",
        "com.tencent.mm" to "微信",
        "org.telegram.messenger" to "Telegram",
        "org.telegram.messenger.web" to "Telegram",
        "org.thunderdog.challegram" to "Telegram",
        "com.tencent.mobileqq" to "QQ",
        "com.tencent.wework" to "企业微信",
        "com.ss.android.lark" to "飞书",
        "com.alibaba.android.rimet" to "钉钉",
        "com.eg.android.AlipayGphone" to "支付宝",
        "com.whatsapp" to "WhatsApp",
        "com.android.mms" to "短信",
        "com.android.mms.service" to "短信",
        "com.vivo.mms" to "短信",
        "com.google.android.apps.messaging" to "短信",
        "com.android.incallui" to "来电",
        "com.android.server.telecom" to "来电",
        "com.android.dialer" to "来电",
        "com.vivo.dialer" to "来电",
        "com.os.callservice" to "来电",
        "com.android.contacts" to "电话",
        "com.android.calendar" to "日历",
        "com.bbk.calendar" to "日历",
        "com.google.android.calendar" to "日历",
    )

    private val recentFingerprints = LinkedHashMap<String, Long>()
    private val recentConversations = LinkedHashMap<String, Long>()

    fun friendlyAppName(packageName: String, fallbackLabel: String = ""): String =
        FRIENDLY_LABELS[packageName] ?: fallbackLabel.trim().ifBlank { packageName.substringAfterLast('.') }

    internal fun normalizeConversationKey(packageName: String, title: String): String {
        val stripped = title.trim().replace(TITLE_COUNT_SUFFIX_REGEX, "").trim().lowercase()
        return "$packageName|$stripped"
    }

    fun evaluate(
        packageName: String,
        title: String,
        body: String,
        isOngoing: Boolean,
        isGroupSummary: Boolean,
        isCallCategory: Boolean,
        forwardAllApps: Boolean,
        fallbackAppLabel: String = "",
        isPhoneScreenOn: Boolean = false,
        conversationCooldownMs: Long = DEFAULT_CONVERSATION_COOLDOWN_MS,
        nowMs: Long = System.currentTimeMillis(),
        channelId: String = "",
    ): WristNotificationPayload? = evaluateWithDecision(
        packageName = packageName,
        title = title,
        body = body,
        isOngoing = isOngoing,
        isGroupSummary = isGroupSummary,
        isCallCategory = isCallCategory,
        forwardAllApps = forwardAllApps,
        fallbackAppLabel = fallbackAppLabel,
        isPhoneScreenOn = isPhoneScreenOn,
        conversationCooldownMs = conversationCooldownMs,
        nowMs = nowMs,
        channelId = channelId,
    ).payload

    fun evaluateWithDecision(
        packageName: String,
        title: String,
        body: String,
        isOngoing: Boolean,
        isGroupSummary: Boolean,
        isCallCategory: Boolean,
        forwardAllApps: Boolean,
        fallbackAppLabel: String = "",
        isPhoneScreenOn: Boolean = false,
        conversationCooldownMs: Long = DEFAULT_CONVERSATION_COOLDOWN_MS,
        nowMs: Long = System.currentTimeMillis(),
        channelId: String = "",
    ): NotificationFilterDecision {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || pkg in HARD_BLOCKED_PACKAGES) {
            return NotificationFilterDecision(null, NotificationDropReason.IGNORED)
        }
        val isSelfUrgentDecision = pkg == SELF_PACKAGE && !isOngoing && channelId == URGENT_DECISION_CHANNEL_ID
        if (pkg == SELF_PACKAGE && !isSelfUrgentDecision) {
            return NotificationFilterDecision(null, NotificationDropReason.IGNORED)
        }
        if (isGroupSummary) return NotificationFilterDecision(null, NotificationDropReason.IGNORED)
        if (isOngoing && !isCallCategory) return NotificationFilterDecision(null, NotificationDropReason.IGNORED)
        if (!forwardAllApps && !isCallCategory && !isSelfUrgentDecision && pkg !in CORE_COMM_PACKAGES) {
            return NotificationFilterDecision(null, NotificationDropReason.IGNORED)
        }

        val cleanTitle = title.trim().replace(Regex("\\s+"), " ")
        val cleanBody = body.trim().replace(Regex("\\s+"), " ")
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) {
            return NotificationFilterDecision(null, NotificationDropReason.IGNORED)
        }

        // Suppress wrist vibrations while user is actively looking at the phone screen (calls always bypass)
        if (isPhoneScreenOn && !isCallCategory) {
            return NotificationFilterDecision(null, NotificationDropReason.SCREEN_ON)
        }

        val appName = friendlyAppName(pkg, fallbackAppLabel).take(20)
        val finalTitle = (cleanTitle.ifBlank { appName }).take(32)
        val finalBody = (cleanBody.ifBlank { finalTitle }).take(240)

        val fp = "$pkg|$finalTitle|$finalBody"
        val convKey = normalizeConversationKey(pkg, finalTitle)
        synchronized(recentFingerprints) {
            val prev = recentFingerprints[fp]
            if (!isCallCategory && prev != null && (nowMs - prev) in 0 until DEDUP_WINDOW_MS) {
                return NotificationFilterDecision(null, NotificationDropReason.DEDUP)
            }
            if (!isCallCategory && conversationCooldownMs > 0L) {
                val prevConv = recentConversations[convKey]
                if (prevConv != null && (nowMs - prevConv) in 0 until conversationCooldownMs) {
                    return NotificationFilterDecision(null, NotificationDropReason.COOLDOWN)
                }
            }
            recentFingerprints[fp] = nowMs
            if (!isCallCategory && conversationCooldownMs > 0L) {
                recentConversations[convKey] = nowMs
            }
            if (recentFingerprints.size > 64) {
                val cutoff = nowMs - DEDUP_WINDOW_MS * 2
                val it = recentFingerprints.entries.iterator()
                while (it.hasNext() && recentFingerprints.size > 32) {
                    if (it.next().value < cutoff) it.remove()
                }
            }
            if (recentConversations.size > 96) {
                val cutoff = nowMs - maxOf(conversationCooldownMs, DEFAULT_CONVERSATION_COOLDOWN_MS) * 2
                val it = recentConversations.entries.iterator()
                while (it.hasNext() && recentConversations.size > 48) {
                    if (it.next().value < cutoff) it.remove()
                }
            }
        }

        return NotificationFilterDecision(
            payload = WristNotificationPayload(
                packageName = pkg,
                appName = appName,
                title = finalTitle,
                body = finalBody,
            ),
            dropReason = NotificationDropReason.NONE,
        )
    }

    internal fun clearDedupForTest() {
        synchronized(recentFingerprints) {
            recentFingerprints.clear()
            recentConversations.clear()
        }
    }
}
