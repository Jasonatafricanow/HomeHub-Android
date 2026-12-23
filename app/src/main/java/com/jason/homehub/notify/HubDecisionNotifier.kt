package com.jason.homehub.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jason.homehub.MainActivity
import com.jason.homehub.R
import com.jason.homehub.data.ChatCard
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.HubSnapshot
import com.jason.homehub.data.parseIsoInstantOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest

enum class UrgentDecisionSource {
    WORKBENCH,
    AGENT,
}

enum class UrgentDecisionKind(
    val tagLabel: String,
    val notifyPrefix: String,
    val actionLabel: String,
    val shouldPushNotification: Boolean,
    val sortRank: Int,
) {
    XY_APPROVAL("支付/凭据审批", "待审批", "去审批", true, 1),
    XY_TAKEOVER("桌面接管", "需接管", "去接管", true, 2),
    XY_SECRET_ASK("安全直填", "需直填", "去填写", true, 3),
    XY_WB_CONFIRM("高敏确认", "待确认", "去确认", true, 4),
    WB_APPROVAL("工作台审批", "待审批", "去审批", true, 5),
    WB_HUMAN_ACTION("待我答复", "待答复", "去答复", true, 6),
    WB_DELIVERABLE("待验收", "待验收", "去验收", false, 7),
}

data class UrgentDecisionItem(
    val id: String,
    val source: UrgentDecisionSource,
    val kind: UrgentDecisionKind,
    val title: String,
    val subtitle: String,
    val deepLink: String,
    val expiresAt: String? = null,
    val taskId: String? = null,
    val chatCard: ChatCard? = null,
) {
    val shouldPushNotification: Boolean get() = kind.shouldPushNotification
}

data class UrgentDecisionDiff(
    val toPost: List<UrgentDecisionItem>,
    val toCancelIds: Set<String>,
    val activeUrgentIds: Set<String>,
)

data class AgentBadgeCounts(
    val pendingCards: Int,
    val runningErrands: Int,
) {
    val total: Int get() = pendingCards + runningErrands
}

data class AgentLiveCardsSnapshot(
    val agentId: String = "primary",
    val cards: List<ChatCard> = emptyList(),
    val running: Boolean = false,
    val queued: Int = 0,
    val errandActive: Boolean = false,
    val fetchedAtMs: Long = 0L,
)

/**
 * In-process reactive bus so live SSE updates inside NativeChatScreen immediately synchronize
 * the bottom-bar badge, WorkbenchNativePane urgent strip, and system notification reconciliation.
 */
object AgentLiveStateBus {
    private val _state = MutableStateFlow(AgentLiveCardsSnapshot())
    val state: StateFlow<AgentLiveCardsSnapshot> = _state.asStateFlow()

    fun publish(snapshot: AgentLiveCardsSnapshot) {
        _state.value = snapshot
    }
}

/**
 * Pure JVM decision aggregation, expiry filtering, badge counting, and notification dedup engine.
 */
object UrgentDecisionEngine {
    private const val NOTIF_ID_BASE = 20_000
    private const val NOTIF_ID_SPAN = 900_000

    fun isExpired(expiresAt: String?, nowMs: Long): Boolean {
        val inst = parseIsoInstantOrNull(expiresAt) ?: return false
        return inst.toEpochMilli() <= nowMs
    }

    fun isPendingInteractiveCard(card: ChatCard, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (card.status != "pending") return false
        return when (card) {
            is ChatCard.Approval -> !isExpired(card.expiresAt, nowMs)
            is ChatCard.Takeover -> !isExpired(card.expiresAt, nowMs)
            is ChatCard.SecretAsk -> !isExpired(card.expiresAt, nowMs)
            is ChatCard.WorkBenchConfirm -> !isExpired(card.expiresAt, nowMs)
            is ChatCard.Errand -> false
        }
    }

    fun collectPendingDecisions(
        hub: HubSnapshot?,
        agentCards: List<ChatCard>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<UrgentDecisionItem> = collectPendingDecisionsByAgent(
        hub = hub,
        companionCards = mapOf("primary" to agentCards),
        nowMs = nowMs,
    )

    fun collectPendingDecisionsByAgent(
        hub: HubSnapshot?,
        companionCards: Map<String, List<ChatCard>>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<UrgentDecisionItem> {
        val out = mutableListOf<UrgentDecisionItem>()
        val seenIds = HashSet<String>()

        for ((rawAgentId, cards) in companionCards) {
            val agentId = rawAgentId.trim().ifBlank { "primary" }
            val keyPrefix = if (agentId == "primary") "ag" else "ag:$agentId"
            val deepLink = "zhongshu://agent/$agentId/chat"
            val agentLabel = if (agentId == "primary") "Agent" else agentId.replaceFirstChar { it.uppercase() }

            for (card in cards) {
                if (!isPendingInteractiveCard(card, nowMs)) continue
                when (card) {
                    is ChatCard.Approval -> {
                        val key = "$keyPrefix:apr:${card.approvalId.ifBlank { card.cardId }}"
                        if (seenIds.add(key)) {
                            val kindLabel = if (card.approvalKind == "card") "用卡审批" else "付款审批"
                            val title = card.label?.takeIf { it.isNotBlank() }
                                ?: card.host.takeIf { it.isNotBlank() }?.let { "$kindLabel · $it" }
                                ?: kindLabel
                            val amount = card.receipt?.total ?: card.receipt?.amount
                            val sub = listOfNotNull(
                                card.host.takeIf { it.isNotBlank() },
                                amount?.takeIf { it.isNotBlank() },
                                card.tail?.takeIf { it.isNotBlank() }?.let { "尾号 $it" },
                            ).joinToString(" · ")
                            out.add(
                                UrgentDecisionItem(
                                    id = key,
                                    source = UrgentDecisionSource.AGENT,
                                    kind = UrgentDecisionKind.XY_APPROVAL,
                                    title = title,
                                    subtitle = sub.ifBlank { "$agentLabel 等待你确认审批" },
                                    deepLink = deepLink,
                                    expiresAt = card.expiresAt,
                                    chatCard = card,
                                ),
                            )
                        }
                    }
                    is ChatCard.Takeover -> {
                        val key = "$keyPrefix:tak:${card.takeoverId.ifBlank { card.cardId }}"
                        if (seenIds.add(key)) {
                            val toolName = when (card.tool) {
                                "agent_desktop" -> "家里浏览器"
                                "agent_computer" -> "云电脑"
                                else -> card.tool.ifBlank { "远程桌面" }
                            }
                            out.add(
                                UrgentDecisionItem(
                                    id = key,
                                    source = UrgentDecisionSource.AGENT,
                                    kind = UrgentDecisionKind.XY_TAKEOVER,
                                    title = "接管 · $toolName",
                                    subtitle = card.reason?.takeIf { it.isNotBlank() } ?: "需要你人工介入操作",
                                    deepLink = deepLink,
                                    expiresAt = card.expiresAt,
                                    chatCard = card,
                                ),
                            )
                        }
                    }
                    is ChatCard.SecretAsk -> {
                        val key = "$keyPrefix:sec:${card.requestId.ifBlank { card.cardId }}"
                        if (seenIds.add(key)) {
                            val sub = listOfNotNull(
                                card.host?.takeIf { it.isNotBlank() },
                                card.reason.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            out.add(
                                UrgentDecisionItem(
                                    id = key,
                                    source = UrgentDecisionSource.AGENT,
                                    kind = UrgentDecisionKind.XY_SECRET_ASK,
                                    title = card.label.ifBlank { "安全凭据直填" },
                                    subtitle = sub.ifBlank { "$agentLabel 请求安全填写凭据" },
                                    deepLink = deepLink,
                                    expiresAt = card.expiresAt,
                                    chatCard = card,
                                ),
                            )
                        }
                    }
                    is ChatCard.WorkBenchConfirm -> {
                        val key = "$keyPrefix:wbc:${card.confirmId.ifBlank { card.cardId }}"
                        if (seenIds.add(key)) {
                            val sub = listOfNotNull(
                                card.targetLabel?.takeIf { it.isNotBlank() },
                                card.reason?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            out.add(
                                UrgentDecisionItem(
                                    id = key,
                                    source = UrgentDecisionSource.AGENT,
                                    kind = UrgentDecisionKind.XY_WB_CONFIRM,
                                    title = card.summary.ifBlank { card.actionLabel },
                                    subtitle = sub.ifBlank { "需要你确认高敏工作台操作" },
                                    deepLink = deepLink,
                                    expiresAt = card.expiresAt,
                                    taskId = card.taskId,
                                    chatCard = card,
                                ),
                            )
                        }
                    }
                    is ChatCard.Errand -> Unit
                }
            }
        }

        if (hub != null) {
            for (apr in hub.pendingApprovals) {
                val key = "wb:apr:${apr.id}"
                if (seenIds.add(key)) {
                    val dl = if (apr.taskId.isNotBlank()) "zhongshu://task/${apr.taskId}" else "zhongshu://workbench"
                    val sub = listOfNotNull(
                        apr.toolName.takeIf { it.isNotBlank() }?.let { "工具：$it" },
                        apr.requestedBy.takeIf { it.isNotBlank() }?.let { "发起：$it" },
                        apr.details.takeIf { it.isNotBlank() }?.take(60),
                    ).joinToString(" · ")
                    out.add(
                        UrgentDecisionItem(
                            id = key,
                            source = UrgentDecisionSource.WORKBENCH,
                            kind = UrgentDecisionKind.WB_APPROVAL,
                            title = apr.summary.ifBlank { apr.taskTitle.ifBlank { "待审批事项" } },
                            subtitle = sub.ifBlank { "工作台请求你审批执行" },
                            deepLink = dl,
                            taskId = apr.taskId.takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
            for (hum in hub.pendingHumanActions) {
                val key = "wb:hum:${hum.id}"
                if (seenIds.add(key)) {
                    val dl = if (hum.taskId.isNotBlank()) "zhongshu://task/${hum.taskId}" else "zhongshu://workbench"
                    out.add(
                        UrgentDecisionItem(
                            id = key,
                            source = UrgentDecisionSource.WORKBENCH,
                            kind = UrgentDecisionKind.WB_HUMAN_ACTION,
                            title = hum.summary.ifBlank { hum.taskTitle.ifBlank { "需要你的答复" } },
                            subtitle = hum.question.takeIf { it.isNotBlank() } ?: "执行 Agent 正在等待你的批示",
                            deepLink = dl,
                            taskId = hum.taskId.takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
            for (dlv in hub.pendingDeliverables) {
                val key = "wb:dlv:${dlv.id}"
                if (seenIds.add(key)) {
                    val dl = if (dlv.taskId.isNotBlank()) "zhongshu://task/${dlv.taskId}" else "zhongshu://workbench"
                    val sub = dlv.bossVerify.ifBlank { dlv.bossWhat }.ifBlank { dlv.verdictBadge }
                    out.add(
                        UrgentDecisionItem(
                            id = key,
                            source = UrgentDecisionSource.WORKBENCH,
                            kind = UrgentDecisionKind.WB_DELIVERABLE,
                            title = dlv.displayTitle.ifBlank { "待验收交付物" },
                            subtitle = sub,
                            deepLink = dl,
                            taskId = dlv.taskId.takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        }

        return out.sortedBy { it.kind.sortRank }
    }

    private fun companionOwnerForDecisionId(decisionId: String): String? {
        if (!decisionId.startsWith("ag:") && !decisionId.startsWith("xy:")) return null
        val rest = decisionId.substringAfter(':')
        val firstSeg = rest.substringBefore(':')
        return if (firstSeg in setOf("apr", "tak", "sec", "wbc")) "primary" else firstSeg
    }

    fun computeNotificationDiff(
        allDecisions: List<UrgentDecisionItem>,
        previouslyNotifiedIds: Set<String>,
        hubAvailable: Boolean = true,
        companionAvailable: Boolean = true,
        failedCompanionIds: Set<String> = emptySet(),
    ): UrgentDecisionDiff {
        val urgentItems = allDecisions.filter { it.shouldPushNotification }
        val activeIds = urgentItems.mapTo(LinkedHashSet()) { it.id }
        val preservedIds = LinkedHashSet<String>(activeIds)
        val toPost = urgentItems.filter { it.id !in previouslyNotifiedIds }
        val toCancel = LinkedHashSet<String>()
        for (prev in previouslyNotifiedIds) {
            if (prev in activeIds) continue
            val isWb = prev.startsWith("wb:")
            val compOwner = companionOwnerForDecisionId(prev)
            val preserve = when {
                isWb && !hubAvailable -> true
                compOwner != null && (!companionAvailable || compOwner in failedCompanionIds) -> true
                else -> false
            }
            if (preserve) {
                preservedIds.add(prev)
            } else {
                toCancel.add(prev)
            }
        }
        return UrgentDecisionDiff(
            toPost = toPost,
            toCancelIds = toCancel,
            activeUrgentIds = preservedIds,
        )
    }

    fun countAgentLiveBadge(
        agentCards: List<ChatCard>,
        activeErrandJobId: String? = null,
        errandActiveFlag: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): AgentBadgeCounts {
        val pendingCards = agentCards.count { isPendingInteractiveCard(it, nowMs) }
        val activeErrandIds = agentCards
            .filterIsInstance<ChatCard.Errand>()
            .filter { it.isActive }
            .mapTo(LinkedHashSet()) { it.errandId.ifBlank { it.cardId } }
        val cleanJobId = activeErrandJobId?.trim().orEmpty()
        if (cleanJobId.isNotEmpty()) {
            activeErrandIds.add(cleanJobId)
        }
        val runningErrands = when {
            activeErrandIds.isNotEmpty() -> activeErrandIds.size
            errandActiveFlag -> 1
            else -> 0
        }
        return AgentBadgeCounts(
            pendingCards = pendingCards,
            runningErrands = runningErrands,
        )
    }

    fun notificationIdFor(decisionId: String): Int {
        val digest = MessageDigest.getInstance("SHA-256").digest(decisionId.toByteArray(Charsets.UTF_8))
        val raw = ((digest[0].toInt() and 0x7F) shl 24) or
            ((digest[1].toInt() and 0xFF) shl 16) or
            ((digest[2].toInt() and 0xFF) shl 8) or
            (digest[3].toInt() and 0xFF)
        return NOTIF_ID_BASE + (raw % NOTIF_ID_SPAN)
    }
}

object HubDecisionNotifier {
    const val CHANNEL_ID = "zhongshu_urgent_decisions"
    private const val CHANNEL_NAME = "紧急待拍板提醒"
    private const val CHANNEL_DESC = "WorkBench 紧急审批/提问，以及代理待确认审批/接管/直填卡的高优通知"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = CHANNEL_DESC
            enableVibration(true)
            enableLights(true)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(channel)
    }

    fun hasRuntimePermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun openNotificationSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openUrgentChannelSettings(context: Context) {
        ensureChannel(context)
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { openNotificationSettings(context) }
    }

    fun reconcile(
        context: Context,
        prefs: HubPrefs,
        hub: HubSnapshot?,
        agentCards: List<ChatCard>?,
        nowMs: Long = System.currentTimeMillis(),
    ): UrgentDecisionDiff = reconcileMultiCompanion(
        context = context,
        prefs = prefs,
        hub = hub,
        companionCards = mapOf("primary" to agentCards),
        nowMs = nowMs,
    )

    fun reconcileMultiCompanion(
        context: Context,
        prefs: HubPrefs,
        hub: HubSnapshot?,
        companionCards: Map<String, List<ChatCard>?>,
        nowMs: Long = System.currentTimeMillis(),
    ): UrgentDecisionDiff {
        val appCtx = context.applicationContext
        val succeededMap = LinkedHashMap<String, List<ChatCard>>()
        val failedAgents = LinkedHashSet<String>()
        for ((agentId, cards) in companionCards) {
            val clean = agentId.trim().ifBlank { "primary" }
            if (cards == null) failedAgents.add(clean)
            else succeededMap[clean] = cards
        }
        val decisions = UrgentDecisionEngine.collectPendingDecisionsByAgent(hub, succeededMap, nowMs)
        val prevIds = prefs.notifiedDecisionIds
        val diff = UrgentDecisionEngine.computeNotificationDiff(
            allDecisions = decisions,
            previouslyNotifiedIds = prevIds,
            hubAvailable = hub != null,
            companionAvailable = companionCards.isNotEmpty(),
            failedCompanionIds = failedAgents,
        )
        val nm = NotificationManagerCompat.from(appCtx)

        // Always cancel notifications for items that have been resolved or expired
        for (cancelId in diff.toCancelIds) {
            runCatching { nm.cancel(UrgentDecisionEngine.notificationIdFor(cancelId)) }
        }

        val canPost = prefs.urgentNotifEnabled && hasRuntimePermission(appCtx)
        if (!canPost) {
            // Keep only still-active IDs from previous notifications so newly granted permission can notify fresh ones
            val stillKnown = prevIds.intersect(diff.activeUrgentIds)
            prefs.notifiedDecisionIds = stillKnown
            return diff
        }

        ensureChannel(appCtx)
        val postedNow = LinkedHashSet(prevIds.intersect(diff.activeUrgentIds))
        for (item in diff.toPost) {
            val notifId = UrgentDecisionEngine.notificationIdFor(item.id)
            val deepIntent = Intent(Intent.ACTION_VIEW, Uri.parse(item.deepLink), appCtx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(
                appCtx,
                notifId,
                deepIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val publicVersion = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_review)
                .setContentTitle("中枢 · 有待拍板事项")
                .setContentText("解锁查看并处理紧急待拍板请求")
                .build()

            val notif = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_review)
                .setContentTitle("【${item.kind.notifyPrefix}】${item.title.take(48)}")
                .setContentText(item.subtitle.take(120))
                .setStyle(NotificationCompat.BigTextStyle().bigText(item.subtitle.take(280)))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()

            val ok = runCatching {
                nm.notify(notifId, notif)
                true
            }.getOrDefault(false)
            if (ok) postedNow.add(item.id)
        }

        prefs.notifiedDecisionIds = postedNow
        return diff
    }

    fun cancelAll(context: Context, prefs: HubPrefs) {
        val nm = NotificationManagerCompat.from(context.applicationContext)
        for (id in prefs.notifiedDecisionIds) {
            runCatching { nm.cancel(UrgentDecisionEngine.notificationIdFor(id)) }
        }
        prefs.notifiedDecisionIds = emptySet()
    }
}
