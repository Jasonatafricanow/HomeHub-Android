package com.jason.homehub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.data.GeminiAccountLedger
import com.jason.homehub.data.AGENT_MANAGE_TABS
import com.jason.homehub.data.AgentOverview
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AgentOverviewPane(
    activeAgentId: String,
    overview: AgentOverview?,
    geminiLedgers: List<GeminiAccountLedger> = emptyList(),
    loading: Boolean,
    error: String?,
    isWide: Boolean,
    onRefresh: () -> Unit = {},
    onOpenChat: () -> Unit,
    onOpenManageTab: (String) -> Unit,
    onOpenHealth: () -> Unit,
    onOpenArchitecture: () -> Unit,
) {
    var statebarExpanded by remember { mutableStateOf(false) }
    val activeInfo = overview?.activeAgent
    val agentName = activeInfo?.name ?: "Agent"
    val isPrimary = activeAgentId == (overview?.primaryAgent?.id ?: "primary")

    PullToRefreshBox(
        isRefreshing = loading,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!error.isNullOrBlank() && overview != null) {
            item {
                HubOfflineBanner(
                    message = error,
                    busy = loading,
                    onRetry = onRefresh,
                )
            }
        }

        if (overview == null) {
            item {
                HubEmptyOrErrorState(
                    title = if (loading) "正在同步${agentName}状态…" else "暂无${agentName}状态数据",
                    subtitle = "点击刷新拉取模型、用量、记忆与工具状态。",
                    isLoading = loading,
                    errorMsg = error,
                    retryLabel = "立即刷新",
                    onRetry = onRefresh,
                )
            }
            return@LazyColumn
        }

        if (overview != null) {
            // 1. Active Companion Live Status Card
            item {
                val live = activeInfo?.live == true
                val modelText = overview.observability?.activeModel.orEmpty().ifBlank { "运行中" }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CardBg),
                    border = BorderStroke(1.dp, LineColor),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (live) OkGreen else Color.Gray),
                                )
                                Text(
                                    "$agentName · ${if (live) "在线" else "只读"}",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = InkColor,
                                )
                            }
                            Text(
                                "当前模型：$modelText",
                                fontSize = 12.sp,
                                color = MutedColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = onOpenChat,
                            colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("进对话", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // 2. Observability Window (观测窗 — scoped cleanly to active companion!)
            val obs = overview.observability
            if (obs != null) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = CardBg),
                        border = BorderStroke(1.dp, LineColor),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${agentName}实时观测窗", fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = InkColor)
                                Text(
                                    "完整内核 ›",
                                    color = NavyAccent,
                                    fontSize = 12.sp,
                                    modifier = Modifier.clickable { onOpenManageTab("mounts") },
                                )
                            }

                            // Nutrition & Band quick snapshot (primary personal companion only)
                            val nu = if (isPrimary) obs.todayNutrition else null
                            if (nu != null) {
                                Surface(
                                    color = PaperBg,
                                    shape = RoundedCornerShape(9.dp),
                                    border = BorderStroke(1.dp, LineColor),
                                    modifier = Modifier.fillMaxWidth().clickable { onOpenHealth() },
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("生理与饮食 (${nu.date})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkColor)
                                            Text("打开健康 ›", fontSize = 11.5.sp, color = NavyAccent)
                                        }
                                        val kcalStr = if (nu.targetTdee > 0) "${nu.intakeKcal}/${nu.targetTdee} kcal" else "${nu.intakeKcal} kcal"
                                        val weightStr = if (nu.weightKg > 0) String.format(Locale.US, "体重 %.1fkg", nu.weightKg) else ""
                                        val sleepStr = if (nu.sleepHours > 0) String.format(Locale.US, "睡眠 %.1fh", nu.sleepHours) else ""
                                        val stepStr = if (nu.steps > 0) "步数 ${nu.steps}" else ""
                                        val parts = listOf("摄入 $kcalStr", weightStr, sleepStr, stepStr).filter { it.isNotBlank() }
                                        Text(parts.joinToString(" · "), fontSize = 12.sp, color = MutedColor)
                                    }
                                }
                            }

                            // Active StateBar states (primary only)
                            if (isPrimary && obs.activeStates.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Statebar 活跃状态（累计事件 ${obs.statebarTotalEvents}）", fontSize = 12.sp, color = MutedColor)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        obs.activeStates.forEach { st ->
                                            Surface(shape = RoundedCornerShape(7.dp), color = PaperBg, border = BorderStroke(1.dp, LineColor)) {
                                                Text(
                                                    "${st.key}: ${st.value}",
                                                    fontSize = 11.5.sp,
                                                    color = InkColor,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Memory & Mounts counters
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MiniObsBox("记忆条数", "${obs.memoryTotal}", Modifier.weight(1f))
                                MiniObsBox("启用工具", "${obs.toolsCount}", Modifier.weight(1f))
                                MiniObsBox("挂载技能", "${obs.skillsCount}", Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            // 3. KPI Grid (Usage / Cost / Errors / Loop Arch)
            item {
                val kpis = listOf(
                    Triple("今日调用", "${overview.todayUsage.calls}", "缓存命中 ${overview.todayUsage.cacheHitRate}%"),
                    Triple("本周费用", String.format(Locale.US, "$%.2f", overview.weekUsage.cost), "本周 ${overview.weekUsage.calls} 次"),
                    Triple("工具报错", "${overview.diagTotalCount}", "${overview.diagGroups.size} 类异常"),
                    Triple("全局闭环", "查看架构", "三机与专员态"),
                )
                if (isWide) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        kpis.forEachIndexed { idx, (k, v, s) ->
                            HubKpiCard(
                                title = k,
                                value = v,
                                sub = s,
                                alert = idx == 2 && overview.diagTotalCount > 0,
                                onClick = when (idx) {
                                    2 -> ({ onOpenManageTab("diagnostics") })
                                    3 -> onOpenArchitecture
                                    else -> ({ onOpenManageTab("usage") })
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HubKpiCard(kpis[0].first, kpis[0].second, kpis[0].third, false, { onOpenManageTab("usage") }, Modifier.weight(1f))
                            HubKpiCard(kpis[1].first, kpis[1].second, kpis[1].third, false, { onOpenManageTab("usage") }, Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HubKpiCard(kpis[2].first, kpis[2].second, kpis[2].third, overview.diagTotalCount > 0, { onOpenManageTab("diagnostics") }, Modifier.weight(1f))
                            HubKpiCard(kpis[3].first, kpis[3].second, kpis[3].third, false, onOpenArchitecture, Modifier.weight(1f))
                        }
                    }
                }
            }

            // 4. Token cache bar
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CardBg),
                    border = BorderStroke(1.dp, LineColor),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("今日 Token 与缓存", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = InkColor)
                            Text("详情", color = NavyAccent, fontSize = 12.sp, modifier = Modifier.clickable { onOpenManageTab("usage") })
                        }
                        Text(
                            "输入 ${fmtTokens(overview.todayUsage.inputTokens)} · 输出 ${fmtTokens(overview.todayUsage.outputTokens)} · 缓存 ${fmtTokens(overview.todayUsage.cacheReadTokens)}",
                            fontSize = 12.sp,
                            color = MutedColor,
                        )
                        LinearProgressIndicator(
                            progress = { overview.todayUsage.cacheHitRate / 100f },
                            color = NavyAccent,
                            trackColor = LineColor,
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        )
                    }
                }
            }

            // 5. High-frequency tool errors
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CardBg),
                    border = BorderStroke(1.dp, LineColor),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("高频工具报错", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = InkColor)
                            Text("去排查", color = NavyAccent, fontSize = 12.sp, modifier = Modifier.clickable { onOpenManageTab("diagnostics") })
                        }
                        if (overview.diagGroups.isEmpty()) {
                            Text("近期零工具报错", fontSize = 12.5.sp, color = OkGreen)
                        } else {
                            overview.diagGroups.take(3).forEach { g ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(shape = RoundedCornerShape(4.dp), color = VermilionSoft) {
                                        Text(
                                            "${g.tool} x${g.count}",
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            fontSize = 11.sp,
                                            color = VermilionMark,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                    Text(
                                        g.signature,
                                        fontSize = 12.sp,
                                        color = InkColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 6. Collapsible Statebar narrative snapshot
            if (overview.statebarText.isNotBlank()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = CardBg),
                        border = BorderStroke(1.dp, LineColor),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { statebarExpanded = !statebarExpanded },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Statebar 文本快照", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = InkColor)
                                Icon(
                                    if (statebarExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = "展开或收起",
                                    tint = MutedColor,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = overview.statebarText.trim(),
                                fontSize = 12.sp,
                                color = MutedColor,
                                maxLines = if (statebarExpanded) 40 else 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // 7. De-duplicated manage shortcuts (single-layer embed tabs)
            item {
                val tabs = AGENT_MANAGE_TABS.filter { isPrimary || it.id != "vault" }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CardBg),
                    border = BorderStroke(1.dp, LineColor),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${agentName}内核管理入口", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = InkColor)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            tabs.forEach { tab ->
                                AssistChip(
                                    onClick = { onOpenManageTab(tab.id) },
                                    label = { Text(tab.label, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                                )
                            }
                        }
                    }
                }
            }

            if (geminiLedgers.isNotEmpty()) {
                item(key = "gemini_ledger_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenManageTab("models") },
                        colors = CardDefaults.cardColors(containerColor = CardBg),
                        border = BorderStroke(1.dp, LineColor),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("AI Studio / Gemini 余额", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = InkColor)
                                Text("管理台账", fontSize = 11.5.sp, color = NavyAccent, fontWeight = FontWeight.Medium)
                            }
                            geminiLedgers.forEach { acc ->
                                val srcLabel = when {
                                    acc.source.contains("pubsub", ignoreCase = true) -> "Pub/Sub 校准"
                                    acc.source.isNotBlank() -> acc.source
                                    else -> "手抄"
                                }
                                Surface(color = PaperBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, LineColor), modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                            Text(acc.account, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = InkColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            val meta = buildList {
                                                add(srcLabel)
                                                if (acc.credit.isNotBlank()) add("额度 ${acc.credit}")
                                                if (acc.expires.isNotBlank()) add("到期 ${acc.expires}")
                                                if (acc.updatedAt.isNotBlank()) add(acc.updatedAt.take(10))
                                            }.joinToString(" · ")
                                            Text(meta, fontSize = 10.5.sp, color = MutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text(
                                            text = acc.balance.ifBlank { "—" },
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (acc.balance.trim() == "$0" || acc.balance.trim() == "0") VermilionMark else NavyAccent,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun MiniObsBox(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(color = PaperBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, LineColor), modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(label, fontSize = 10.5.sp, color = MutedColor, maxLines = 1, softWrap = false)
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkColor, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun HubKpiCard(
    title: String,
    value: String,
    sub: String,
    alert: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, if (alert) VermilionMark.copy(alpha = 0.5f) else LineColor),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 11.sp, color = MutedColor, maxLines = 1, softWrap = false)
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (alert) VermilionMark else InkColor,
                maxLines = 1,
                softWrap = false,
            )
            Text(sub, fontSize = 11.sp, color = MutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun fmtTokens(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(Locale.US, "%.1fK", n / 1_000.0)
    else -> n.toString()
}
