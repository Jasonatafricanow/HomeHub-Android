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
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.data.ArchitectureSnapshot
import com.jason.homehub.data.DeviceAgentStatus
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.LoopBlocker
import com.jason.homehub.data.LoopStage
import com.jason.homehub.data.AgentOverview

internal data class LiveWorkerItem(
    val id: String,
    val label: String,
    val detail: String,
    val targetKind: String, // "task" | "desktop" | "companion"
    val targetValue: String,
)

internal fun collectLiveWorkers(arch: ArchitectureSnapshot): List<LiveWorkerItem> = buildList {
    arch.devices.forEach { dev ->
        dev.agents.filter { it.online && it.activeTaskId.isNotBlank() }.forEach { ag ->
            add(
                LiveWorkerItem(
                    id = "exec:${dev.name}:${ag.displayName}:${ag.activeTaskId}",
                    label = "${dev.name} · ${ag.displayName}",
                    detail = ag.activeTaskTitle.ifBlank { "执行任务中" },
                    targetKind = "task",
                    targetValue = ag.activeTaskId,
                ),
            )
        }
    }
    val errJob = arch.specialists?.errand?.activeJob
    if (errJob != null) {
        val viewer = arch.specialists.errand.tenants.firstOrNull { it.scope == "personal" }?.viewerPath
            ?: DEFAULT_GATEWAY_DESKTOP_PATH
        add(
            LiveWorkerItem(
                id = "errand:${errJob.id}",
                label = "差事专员",
                detail = errJob.task.ifBlank { errJob.status },
                targetKind = "desktop",
                targetValue = viewer,
            ),
        )
    }
    arch.specialists?.companions?.filter { it.running }?.forEach { comp ->
        add(
            LiveWorkerItem(
                id = "comp:${comp.id}",
                label = comp.name,
                detail = if (comp.queued > 0) "回复中 · 排队 ${comp.queued}" else "回复中",
                targetKind = "companion",
                targetValue = comp.id,
            ),
        )
    }
}

internal enum class LoopStageNavTarget {
    WORKBENCH,
    DEVICES,
    REVIEW,
    AGENT_AUDIT,
    DIAGNOSTICS,
}

internal fun resolveLoopStageTarget(stage: LoopStage, index: Int): LoopStageNavTarget {
    val text = "${stage.id} ${stage.title} ${stage.owner}".lowercase()
    return when {
        text.contains("review") || text.contains("质检") || text.contains("复核") || text.contains("验收") -> LoopStageNavTarget.REVIEW
        text.contains("device") || text.contains("dispatch") || text.contains("route") || text.contains("调度") || text.contains("派单") || text.contains("算力") -> LoopStageNavTarget.DEVICES
        text.contains("diag") || text.contains("报错") || text.contains("异常") -> LoopStageNavTarget.DIAGNOSTICS
        text.contains("audit") || text.contains("sleep") || text.contains("沉淀") || text.contains("记忆") || text.contains("agent") -> LoopStageNavTarget.AGENT_AUDIT
        index == 1 || index == 2 -> LoopStageNavTarget.DEVICES
        index == 3 -> LoopStageNavTarget.REVIEW
        index == 4 -> LoopStageNavTarget.AGENT_AUDIT
        else -> LoopStageNavTarget.WORKBENCH
    }
}

private enum class ArchSubTab(val label: String) {
    OVERVIEW("闭环全景"),
    DEVICES_WEB("设备配对与配置"),
}

@Composable
fun ArchitectureScreen(
    arch: ArchitectureSnapshot?,
    agentOverview: AgentOverview?,
    prefs: HubPrefs,
    client: HubGatewayClient,
    reloadSignal: Int,
    diagAckAtMs: Long,
    busy: Boolean,
    errorMsg: String?,
    onRefresh: () -> Unit = {},
    onOpenTask: (String) -> Unit,
    onDismissBlocker: (LoopBlocker) -> Unit,
    onDismissAllBlockers: () -> Unit,
    onAckDiagAlerts: () -> Unit,
    onOpenAgentDiagnostics: () -> Unit,
    onOpenDesktopViewer: (title: String, pathOrUrl: String) -> Unit = { _, _ -> },
    onStopErrand: (errandId: String) -> Unit = {},
    onOpenVault: () -> Unit = {},
    onOpenCompanionChat: (agentId: String) -> Unit = {},
    onOpenReviewQueue: () -> Unit = {},
    onOpenAgentAudit: () -> Unit = {},
    onCrossAppNavigate: (String) -> Boolean,
) {
    var subName by rememberSaveable { mutableStateOf(ArchSubTab.OVERVIEW.name) }
    val sub = ArchSubTab.entries.firstOrNull { it.name == subName } ?: ArchSubTab.OVERVIEW

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PaperBg)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ArchSubTab.entries.forEach { tab ->
                FilterChip(
                    selected = sub == tab,
                    onClick = { subName = tab.name },
                    label = { Text(tab.label, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = LineColor)

        if (sub == ArchSubTab.DEVICES_WEB) {
            HubWebPane(
                path = "/app/workbench/devices",
                prefs = prefs,
                client = client,
                reloadSignal = reloadSignal,
                hideWorkbenchMast = true,
                onCrossAppNavigate = onCrossAppNavigate,
                modifier = Modifier.weight(1f),
            )
        } else {
            ArchitectureNativeBody(
                arch = arch,
                agentOverview = agentOverview,
                prefs = prefs,
                diagAckAtMs = diagAckAtMs,
                busy = busy,
                errorMsg = errorMsg,
                onRefresh = onRefresh,
                onOpenTask = onOpenTask,
                onDismissBlocker = onDismissBlocker,
                onDismissAllBlockers = onDismissAllBlockers,
                onAckDiagAlerts = onAckDiagAlerts,
                onOpenAgentDiagnostics = onOpenAgentDiagnostics,
                onOpenDesktopViewer = onOpenDesktopViewer,
                onStopErrand = onStopErrand,
                onOpenVault = onOpenVault,
                onOpenCompanionChat = onOpenCompanionChat,
                onOpenReviewQueue = onOpenReviewQueue,
                onOpenDevicesSub = { subName = ArchSubTab.DEVICES_WEB.name },
                onOpenAgentAudit = onOpenAgentAudit,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ArchitectureNativeBody(
    arch: ArchitectureSnapshot?,
    agentOverview: AgentOverview?,
    prefs: HubPrefs,
    diagAckAtMs: Long,
    busy: Boolean,
    errorMsg: String?,
    onRefresh: () -> Unit,
    onOpenTask: (String) -> Unit,
    onDismissBlocker: (LoopBlocker) -> Unit,
    onDismissAllBlockers: () -> Unit,
    onAckDiagAlerts: () -> Unit,
    onOpenAgentDiagnostics: () -> Unit,
    onOpenDesktopViewer: (title: String, pathOrUrl: String) -> Unit,
    onStopErrand: (errandId: String) -> Unit,
    onOpenVault: () -> Unit,
    onOpenCompanionChat: (agentId: String) -> Unit,
    onOpenReviewQueue: () -> Unit,
    onOpenDevicesSub: () -> Unit,
    onOpenAgentAudit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmStopErrandId by remember { mutableStateOf<String?>(null) }

    PullToRefreshBox(
        isRefreshing = busy,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!errorMsg.isNullOrBlank() && arch != null) {
            item {
                HubOfflineBanner(
                    message = errorMsg,
                    busy = busy,
                    onRetry = onRefresh,
                )
            }
        }

        if (arch == null) {
            item {
                HubEmptyOrErrorState(
                    title = if (busy) "正在采集三机节点与闭环状态…" else "暂无架构拓扑数据",
                    subtitle = "点击刷新即可同步局域网执行器与 NAS 服务状态。",
                    isLoading = busy,
                    errorMsg = errorMsg,
                    retryLabel = "立即刷新",
                    onRetry = onRefresh,
                )
            }
            return@LazyColumn
        }

        // 0. Live "Who is working right now" status strip
        item(key = "live-workers-strip") {
            val liveWorkers = remember(arch) { collectLiveWorkers(arch) }
            val totalOnlineExec = remember(arch) { arch.devices.sumOf { it.onlineCount } }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = if (liveWorkers.isNotEmpty()) NavySoft else CardBg),
                border = BorderStroke(1.dp, if (liveWorkers.isNotEmpty()) NavyAccent.copy(alpha = 0.4f) else LineColor),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (liveWorkers.isNotEmpty()) NavyAccent else OkGreen),
                            )
                            Text(
                                text = if (liveWorkers.isNotEmpty()) {
                                    "此刻谁在干活 · ${liveWorkers.size} 路进行中"
                                } else {
                                    "此刻谁在干活 · 全员待命"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                color = if (liveWorkers.isNotEmpty()) NavyAccent else InkColor,
                            )
                        }
                        Text(
                            text = "在线算力 $totalOnlineExec",
                            fontSize = 11.5.sp,
                            color = MutedColor,
                        )
                    }
                    if (liveWorkers.isEmpty()) {
                        Text(
                            text = "当前无执行中任务或后台差事；有新派单时会在此实时出现并支持一键直达。",
                            fontSize = 12.sp,
                            color = MutedColor,
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            liveWorkers.forEach { w ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = CardBg,
                                    border = BorderStroke(1.dp, NavyAccent.copy(alpha = 0.35f)),
                                    modifier = Modifier.clickable {
                                        when (w.targetKind) {
                                            "task" -> onOpenTask(w.targetValue)
                                            "desktop" -> onOpenDesktopViewer("家里桌面 (noVNC)", w.targetValue)
                                            "companion" -> onOpenCompanionChat(w.targetValue)
                                        }
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Text(
                                            text = "${w.label}：${w.detail}",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = InkColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = "查看",
                                            tint = NavyAccent,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1. Live Blocker Radar (only active unresolved blockers + repeated 24h tool errors, with 1-tap actions!)
        val diagGroups = agentOverview?.activeRecentDiagAlerts(diagAckAtMs).orEmpty()
        val offlineServices = arch.nasServices.filter { !it.online }
        val totalAlertCount = arch.blockers.size + diagGroups.size + offlineServices.size
        val hasBlockers = totalAlertCount > 0
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = if (hasBlockers) VermilionSoft.copy(alpha = 0.55f) else OkGreenSoft),
                border = BorderStroke(1.dp, if (hasBlockers) VermilionMark.copy(alpha = 0.4f) else OkGreen.copy(alpha = 0.3f)),
            ) {
                Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (hasBlockers) "卡点与报错雷达（$totalAlertCount 项）" else "闭环通畅 · 当前零卡点",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp,
                                color = if (hasBlockers) VermilionMark else OkGreen,
                            )
                            if (hasBlockers) {
                                Text("仅显示未结案异常、服务离线或近 24 小时重复报错", fontSize = 11.sp, color = MutedColor)
                            }
                        }
                        if (arch.blockers.isNotEmpty() || diagGroups.isNotEmpty()) {
                            OutlinedButton(
                                onClick = {
                                    if (arch.blockers.isNotEmpty()) onDismissAllBlockers()
                                    if (diagGroups.isNotEmpty()) onAckDiagAlerts()
                                },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("一键清空", fontSize = 11.5.sp, color = InkColor, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    if (!hasBlockers) {
                        Text("所有未结案任务、NAS 核心服务及近 24 小时工具链路均正常。", fontSize = 12.5.sp, color = OkGreen)
                    } else {
                        offlineServices.forEach { svc ->
                            Surface(
                                color = CardBg,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(shape = RoundedCornerShape(4.dp), color = VermilionSoft) {
                                        Text("NAS 离线", fontSize = 10.5.sp, color = VermilionMark, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                    }
                                    Text("${svc.label} (:${svc.port}) 探测未响应", fontSize = 12.5.sp, color = InkColor, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                        arch.blockers.forEach { b ->
                            Surface(
                                color = CardBg,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, LineColor),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Surface(shape = RoundedCornerShape(4.dp), color = VermilionSoft) {
                                            Text(
                                                b.where,
                                                fontSize = 10.5.sp,
                                                color = VermilionMark,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            if (b.taskId.isNotBlank()) {
                                                TextButton(
                                                    onClick = { onOpenTask(b.taskId) },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                    modifier = Modifier.height(26.dp),
                                                ) { Text("看详情", fontSize = 11.5.sp, color = NavyAccent, maxLines = 1, softWrap = false) }
                                            }
                                            TextButton(
                                                onClick = { onDismissBlocker(b) },
                                                enabled = !busy,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                modifier = Modifier.height(26.dp),
                                            ) { Text("忽略处理", fontSize = 11.5.sp, color = VermilionMark, maxLines = 1, softWrap = false) }
                                        }
                                    }
                                    Text(b.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(b.reason, fontSize = 12.sp, color = MutedColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        diagGroups.take(5).forEach { g ->
                            Surface(
                                color = CardBg,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, LineColor),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Surface(shape = RoundedCornerShape(4.dp), color = VermilionSoft) {
                                            Text(
                                                "代理工具 · ${g.tool} x${g.count}",
                                                fontSize = 10.5.sp,
                                                color = VermilionMark,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            TextButton(
                                                onClick = onOpenAgentDiagnostics,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                modifier = Modifier.height(26.dp),
                                            ) { Text("去排查", fontSize = 11.5.sp, color = NavyAccent, maxLines = 1, softWrap = false) }
                                            TextButton(
                                                onClick = onAckDiagAlerts,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                modifier = Modifier.height(26.dp),
                                            ) { Text("标为已阅", fontSize = 11.5.sp, color = MutedColor, maxLines = 1, softWrap = false) }
                                        }
                                    }
                                    Text(g.signature, fontSize = 12.sp, color = InkColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. 5-Stage Loop Pipeline (clickable to jump directly to the relevant stage view)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardBg),
                border = BorderStroke(1.dp, LineColor),
            ) {
                Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("任务 Loop 闭环流水线", fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = InkColor)
                        Text("轻点直达对应环节", fontSize = 11.sp, color = MutedColor)
                    }
                    Spacer(Modifier.height(2.dp))
                    arch.loopStages.forEachIndexed { idx, st ->
                        val dotColor = when (st.status) {
                            "error" -> VermilionMark
                            "warn" -> LocalHubColors.current.warn
                            "busy" -> NavyAccent
                            else -> OkGreen
                        }
                        val navTarget = resolveLoopStageTarget(st, idx)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    when (navTarget) {
                                        LoopStageNavTarget.WORKBENCH, LoopStageNavTarget.REVIEW -> onOpenReviewQueue()
                                        LoopStageNavTarget.DEVICES -> onOpenDevicesSub()
                                        LoopStageNavTarget.DIAGNOSTICS -> onOpenAgentDiagnostics()
                                        LoopStageNavTarget.AGENT_AUDIT -> onOpenAgentAudit()
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(16.dp)) {
                                Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(dotColor))
                                if (idx < arch.loopStages.lastIndex) {
                                    Box(modifier = Modifier.width(2.dp).height(26.dp).background(LineColor))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(st.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = InkColor)
                                    Text(st.owner, fontSize = 11.sp, color = MutedColor)
                                }
                                Text(st.detail, fontSize = 12.sp, color = MutedColor)
                            }
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = "跳转${st.title}",
                                tint = MutedColor,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        // 3. Boss Personal Devices + NAS Core Services
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardBg),
                border = BorderStroke(1.dp, LineColor),
            ) {
                Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("随身终端与 NAS 中枢节点", fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = InkColor)

                    val netRoute = if (prefs.activeBaseUrl.contains("100.")) "Tailscale 异地直连" else "家庭局域网直连"
                    val nuToday = agentOverview?.observability?.todayNutrition
                    val bandHint = if (nuToday != null && (nuToday.steps > 0 || nuToday.sleepHours > 0)) {
                        "小米手环 11 / 健康已同步（${nuToday.date} · 步数 ${nuToday.steps} · 睡眠 ${nuToday.sleepHours}h）"
                    } else {
                        "小米手环 11 经 miband-sync 自动回传本机 Statebar / 健康"
                    }
                    Surface(color = PaperBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, LineColor), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("老板随身手机（中枢）：$netRoute", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = InkColor)
                            Text(bandHint, fontSize = 12.sp, color = MutedColor)
                        }
                    }

                    if (arch.nasServices.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            arch.nasServices.forEach { svc ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (svc.online) OkGreenSoft else VermilionSoft,
                                    border = BorderStroke(1.dp, if (svc.online) OkGreen.copy(alpha = 0.25f) else VermilionMark.copy(alpha = 0.4f)),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(if (svc.online) OkGreen else VermilionMark))
                                        Text(
                                            svc.label,
                                            fontSize = 11.5.sp,
                                            color = InkColor,
                                            fontWeight = FontWeight.Medium,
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

        // 4. Multi-Machine Compute Nodes + Deskflow Direct Link
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardBg),
                border = BorderStroke(1.dp, LineColor),
            ) {
                Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("算力节点与执行专员", fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = InkColor)

                    val df = arch.deskflow
                    if (df != null && df.available) {
                        val dfBg = when (df.status) {
                            "ok" -> OkGreenSoft
                            "error" -> VermilionSoft
                            else -> SoftPanelBg
                        }
                        val dfDot = when (df.status) {
                            "ok" -> OkGreen
                            "error" -> VermilionMark
                            else -> Color(0xFFC97A16)
                        }
                        Surface(
                            color = dfBg,
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, dfDot.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dfDot))
                                        Text("Deskflow 双机直连管路", fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = InkColor)
                                    }
                                    Text(
                                        if (df.linked) "已连接" else if (df.status == "error") "异常" else "待连接",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = dfDot,
                                    )
                                }
                                if (df.summary.isNotBlank()) {
                                    Text(df.summary, fontSize = 11.5.sp, color = MutedColor)
                                }
                                if (df.nodes.isNotEmpty()) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        df.nodes.forEach { n ->
                                            val parts = buildList {
                                                add(if (n.coreUp) "Core 正常" else "Core 离线")
                                                if (n.daemonUp) add("Daemon")
                                                if (n.bridgeUp) add("Bridge")
                                                if (n.version.isNotBlank()) add(n.version)
                                            }
                                            Surface(shape = RoundedCornerShape(6.dp), color = CardBg, border = BorderStroke(1.dp, LineColor)) {
                                                Text(
                                                    "${n.device} · ${parts.joinToString(" / ")}",
                                                    fontSize = 11.sp,
                                                    color = InkColor,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (arch.devices.isEmpty()) {
                        Text("暂无已注册的执行器节点。", fontSize = 12.5.sp, color = MutedColor)
                    } else {
                        arch.devices.forEach { dev ->
                            Surface(
                                color = PaperBg,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, LineColor),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(dev.name, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = InkColor)
                                        Text(
                                            "在线 ${dev.onlineCount}/${dev.totalCount}",
                                            fontSize = 11.5.sp,
                                            color = if (dev.onlineCount > 0) OkGreen else VermilionMark,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    dev.agents.forEach { ag ->
                                        ExecutorRow(ag, onOpenTask)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Agent Errand Specialist, Boundary & Auto-Reviewer
        item {
            val rev = arch.reviewer
            val spec = arch.specialists
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardBg),
                border = BorderStroke(1.dp, LineColor),
            ) {
                Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("差事专员与专职质检", fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = InkColor)

                    // 5a. Errand Specialist (差事专员 — 3-tenant desktop/browser + vault)
                    val err = spec?.errand
                    val errOnline = err?.online == true
                    val errJob = err?.activeJob
                    val errStatusText = when {
                        !errOnline -> "离线"
                        errJob != null -> "执行中 · ${errJob.status}"
                        else -> "在线待命"
                    }
                    Surface(
                        color = PaperBg,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(1.dp, if (errJob != null) NavyAccent.copy(alpha = 0.45f) else LineColor),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("差事专员（后台操作/填表/下单）", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkColor)
                                Text(
                                    errStatusText,
                                    fontSize = 11.5.sp,
                                    color = if (errOnline) (if (errJob != null) NavyAccent else OkGreen) else MutedColor,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            val modelLine = buildString {
                                if (!err?.model.isNullOrBlank()) append("模型 ${err!!.model}")
                                if (!err?.thinkingLevel.isNullOrBlank()) append(" · 思考 ${err!!.thinkingLevel}")
                                val v = spec?.vault
                                if (v != null && v.initialized) {
                                    if (isNotEmpty()) append(" · ")
                                    append("保险柜")
                                    append(if (v.unlocked) "已解锁" else "已锁定")
                                    if (v.count > 0) append("(${v.count})")
                                }
                            }
                            if (modelLine.isNotBlank()) {
                                Text(modelLine, fontSize = 11.5.sp, color = MutedColor)
                            }
                            if (errJob != null) {
                                Text("当前差事：${errJob.task}", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = NavyAccent, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (err != null && err.tenants.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    err.tenants.forEach { t ->
                                        val ready = t.desktopReady || t.browserReady
                                        val viewer = t.viewerPath?.takeIf { it.isNotBlank() }
                                            ?: if (t.scope == "personal" && t.desktopReady) {
                                                "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale"
                                            } else null
                                        val detail = when {
                                            t.active -> "${t.label} · 办事中"
                                            t.desktopReady && t.browserReady -> "${t.label} · 桌面+浏览器就绪"
                                            t.browserReady -> "${t.label} · 仅浏览器"
                                            else -> "${t.label} · 未启用"
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(7.dp),
                                            color = if (t.desktopReady) OkGreenSoft else SoftPanelBg,
                                            border = BorderStroke(1.dp, if (t.desktopReady) OkGreen.copy(alpha = 0.28f) else LineColor),
                                            modifier = Modifier.clickable(enabled = viewer != null && t.desktopReady) {
                                                if (viewer != null) onOpenDesktopViewer("${t.label} 桌面", viewer)
                                            },
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(if (t.desktopReady) OkGreen else if (ready) Color(0xFFC97A16) else Color(0xFFB3ADA1)),
                                                )
                                                Text(detail, fontSize = 11.sp, color = InkColor, maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text("负责买票、下单、动态网页查询、填表及隔离桌面接管，支持多租户桌面隔离。", fontSize = 12.sp, color = MutedColor)
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                val defaultDesktop = err?.tenants?.firstOrNull { it.scope == "personal" }?.viewerPath
                                    ?: "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale"
                                OutlinedButton(
                                    onClick = { onOpenDesktopViewer("家里桌面 (noVNC)", defaultDesktop) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(30.dp),
                                ) {
                                    Text("看画面", fontSize = 11.5.sp, color = NavyAccent)
                                }
                                if (errJob != null) {
                                    OutlinedButton(
                                        onClick = { confirmStopErrandId = errJob.id },
                                        enabled = !busy,
                                        border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.45f)),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) {
                                        Text("停差事", fontSize = 11.5.sp, color = VermilionMark)
                                    }
                                }
                                OutlinedButton(
                                    onClick = onOpenVault,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(30.dp),
                                ) {
                                    Text("进保险柜", fontSize = 11.5.sp, color = InkColor)
                                }
                            }
                        }
                    }

                    // 5b. Agents & Companions (dynamically driven by SpecialistsSnapshot.companions[])
                    val companions = spec?.companions?.takeIf { it.isNotEmpty() }
                        ?: agentOverview?.agents?.map { ag ->
                            com.jason.homehub.data.CompanionStatus(
                                id = ag.id,
                                name = ag.name,
                                live = ag.live,
                                line = if (ag.live) "在线" else "离线",
                            )
                        }.orEmpty()
                    Surface(
                        color = PaperBg,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(1.dp, LineColor),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("代理与伙伴（对话与总控边界）", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkColor)
                                val liveCount = companions.count { it.live }
                                Text(
                                    text = if (companions.isNotEmpty()) "在线 $liveCount/${companions.size}" else "待刷新",
                                    fontSize = 11.5.sp,
                                    color = if (liveCount > 0) OkGreen else MutedColor,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Text(
                                "负责日常对话、情境感知与传达任务派单；轻点任意伙伴直达实时对话。",
                                fontSize = 12.sp,
                                color = MutedColor,
                            )
                            if (companions.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    companions.forEach { comp ->
                                        val statusDetail = buildList {
                                            add(comp.name)
                                            if (comp.running) add("执行中")
                                            else if (comp.line.isNotBlank()) add(comp.line)
                                            else add(if (comp.live) "在线" else "离线")
                                        }.joinToString(" · ")
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (comp.live) OkGreenSoft else SoftPanelBg,
                                            border = BorderStroke(1.dp, if (comp.live) OkGreen.copy(alpha = 0.3f) else LineColor),
                                            modifier = Modifier.clickable { onOpenCompanionChat(comp.id) },
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(if (comp.live) OkGreen else Color(0xFFB3ADA1)),
                                                )
                                                Text(statusDetail, fontSize = 11.5.sp, color = InkColor, fontWeight = FontWeight.Medium, maxLines = 1)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 5d. Auto-Reviewer
                    Surface(
                        color = PaperBg,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(1.dp, if (rev.pendingQueue > 0) NavyAccent.copy(alpha = 0.4f) else LineColor),
                        modifier = Modifier.fillMaxWidth().clickable { onOpenReviewQueue() },
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Auto-Reviewer（独立合规质检官）", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = InkColor)
                                Text(
                                    if (rev.online) "在线 · 排队 ${rev.pendingQueue}" else "离线",
                                    fontSize = 11.5.sp,
                                    color = if (rev.online) OkGreen else MutedColor,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Text(
                                "只读核验交付物并自动撰写 4 项大白话简报；近 7 日通过 ${rev.passed7d} · 有条件 ${rev.conditional7d} · 打回 ${rev.rejected7d}。",
                                fontSize = 12.sp,
                                color = MutedColor,
                            )
                            OutlinedButton(
                                onClick = onOpenReviewQueue,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(
                                    if (rev.pendingQueue > 0) "看待审队列 (${rev.pendingQueue})" else "打开工作台待验收",
                                    fontSize = 11.5.sp,
                                    color = NavyAccent,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    }

    val stopId = confirmStopErrandId
    if (stopId != null) {
        AlertDialog(
            onDismissRequest = { confirmStopErrandId = null },
            containerColor = CardBg,
            title = { Text("确认停止差事？", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkColor) },
            text = { Text("将中止后台正在执行的差事 #$stopId，未完成步骤不会继续。", fontSize = 13.sp, color = MutedColor) },
            dismissButton = {
                TextButton(onClick = { confirmStopErrandId = null }) { Text("继续执行", color = MutedColor) }
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmStopErrandId = null
                        onStopErrand(stopId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VermilionMark),
                ) { Text("确认停止", color = OnAccentColor) }
            },
        )
    }
}

@Composable
private fun ExecutorRow(ag: DeviceAgentStatus, onOpenTask: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = ag.activeTaskId.isNotBlank()) { onOpenTask(ag.activeTaskId) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (ag.online) OkGreen else Color(0xFFB3ADA1)),
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    ag.displayName,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = InkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (ag.online) (if (ag.activeTaskId.isNotBlank()) "执行中" else "待命") else "离线",
                    fontSize = 11.sp,
                    color = if (ag.online) (if (ag.activeTaskId.isNotBlank()) NavyAccent else OkGreen) else MutedColor,
                )
            }
            if (ag.activeTaskTitle.isNotBlank()) {
                Text("正在跑：${ag.activeTaskTitle}", fontSize = 11.5.sp, color = NavyAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else if (ag.lastNote.isNotBlank()) {
                Text(ag.lastNote, fontSize = 11.sp, color = MutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
