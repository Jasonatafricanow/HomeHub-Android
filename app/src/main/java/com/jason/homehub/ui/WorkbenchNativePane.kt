package com.jason.homehub.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.data.ChatCard
import com.jason.homehub.data.HubSnapshot
import com.jason.homehub.data.MergeTarget
import com.jason.homehub.data.PendingApproval
import com.jason.homehub.data.PendingDeliverable
import com.jason.homehub.data.PendingHumanAction
import com.jason.homehub.data.TaskItem
import com.jason.homehub.data.TriageReport
import com.jason.homehub.notify.UrgentDecisionEngine
import com.jason.homehub.notify.UrgentDecisionItem
import com.jason.homehub.notify.UrgentDecisionKind
import com.jason.homehub.notify.UrgentDecisionSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkbenchNativePane(
    snapshot: HubSnapshot?,
    refreshing: Boolean,
    busyIds: Set<String>,
    errorMsg: String?,
    selectedTaskId: String?,
    onRefresh: () -> Unit,
    onRefreshQuiet: () -> Unit,
    onOpenTask: (String) -> Unit,
    onConfirmDeliverable: (PendingDeliverable) -> Unit,
    onRejectDeliverable: (PendingDeliverable, String) -> Unit,
    onSupersedeTask: (String, String) -> Unit,
    onMergeTask: (String, String, String) -> Unit,
    onBulkDeliverables: (List<String>, String) -> Unit,
    onRequestTriage: () -> Unit,
    onDismissTriage: (String) -> Unit,
    onApplyTriage: (String, List<String>) -> Unit,
    onDecideApproval: (PendingApproval, Boolean) -> Unit,
    onReplyHumanAction: (PendingHumanAction, String) -> Unit,
    onTaskAction: (String, String, String) -> Unit,
    onDismissUnknownBulk: () -> Unit,
    onOpenUrl: ((String) -> Unit)? = null,
    agentCards: List<ChatCard> = emptyList(),
    showNotifPromptBanner: Boolean = false,
    onRequestNotifPermission: () -> Unit = {},
    onDismissNotifBanner: () -> Unit = {},
    onOpenAgentCard: (ChatCard) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showDeferred by rememberSaveable { mutableStateOf(false) }
    var bulkModeOn by rememberSaveable { mutableStateOf(false) }
    val selectedDlvs = remember { mutableStateMapOf<String, Boolean>() }
    val triageSelected = remember { mutableStateMapOf<String, Boolean>() }
    // Hoisted human-action reply drafts so scrolling LazyColumn never loses user input
    val humanActionDrafts = remember { mutableStateMapOf<String, String>() }

    var rejectTarget by remember { mutableStateOf<PendingDeliverable?>(null) }
    var mergeOrSupersedeTarget by remember { mutableStateOf<PendingDeliverable?>(null) }
    var urgentExpanded by rememberSaveable { mutableStateOf(false) }

    // Live 1s clock while any pending decision carries an expiry timestamp
    var decisionNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val hasExpiringAgentCard = remember(agentCards) {
        agentCards.any { c ->
            c.status == "pending" && when (c) {
                is ChatCard.Approval -> !c.expiresAt.isNullOrBlank()
                is ChatCard.Takeover -> !c.expiresAt.isNullOrBlank()
                is ChatCard.SecretAsk -> !c.expiresAt.isNullOrBlank()
                is ChatCard.WorkBenchConfirm -> !c.expiresAt.isNullOrBlank()
                else -> false
            }
        }
    }
    LaunchedEffect(hasExpiringAgentCard, agentCards) {
        decisionNowMs = System.currentTimeMillis()
        if (!hasExpiringAgentCard) return@LaunchedEffect
        while (true) {
            delay(1_000L)
            decisionNowMs = System.currentTimeMillis()
        }
    }
    val urgentDecisions = remember(snapshot, agentCards, decisionNowMs) {
        UrgentDecisionEngine.collectPendingDecisions(snapshot, agentCards, decisionNowMs)
    }

    // Auto-poll every 5s while an AI triage report is pending
    val pendingTriageId = snapshot?.triage?.takeIf { it.status == "pending" }?.id
    LaunchedEffect(pendingTriageId) {
        if (pendingTriageId == null) return@LaunchedEffect
        while (true) {
            delay(5_000L)
            onRefreshQuiet()
        }
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!errorMsg.isNullOrBlank() && snapshot != null) {
            item {
                HubOfflineBanner(
                    message = errorMsg,
                    busy = refreshing,
                    onRetry = onRefresh,
                )
            }
        }

        if (showNotifPromptBanner) {
            item(key = "sec-notif-banner") {
                NotifPermissionGuidanceBanner(
                    onEnable = onRequestNotifPermission,
                    onDismiss = onDismissNotifBanner,
                )
            }
        }

        if (urgentDecisions.isNotEmpty()) {
            item(key = "sec-urgent-decisions") {
                val hasErr = if (!errorMsg.isNullOrBlank()) 1 else 0
                val hasNotif = if (showNotifPromptBanner) 1 else 0
                val statsIdx = hasErr + hasNotif + 1
                val humanIdx = statsIdx + 1
                val afterHuman = humanIdx + if ((snapshot?.pendingHumanActions?.size ?: 0) > 0) 1 + snapshot!!.pendingHumanActions.size else 0
                val approvalIdx = afterHuman
                val afterApproval = approvalIdx + if ((snapshot?.pendingApprovals?.size ?: 0) > 0) 1 + snapshot!!.pendingApprovals.size else 0
                val dlvIdx = afterApproval + if (snapshot?.triage != null) 1 else 0

                UrgentDecisionsStrip(
                    items = urgentDecisions,
                    expanded = urgentExpanded,
                    onToggleExpanded = { urgentExpanded = !urgentExpanded },
                    onSelectDecision = { item ->
                        when {
                            item.source == UrgentDecisionSource.AGENT && item.chatCard != null -> {
                                onOpenAgentCard(item.chatCard)
                            }
                            item.kind == UrgentDecisionKind.WB_HUMAN_ACTION -> {
                                scope.launch { listState.animateScrollToItem(humanIdx.coerceAtLeast(0)) }
                            }
                            item.kind == UrgentDecisionKind.WB_APPROVAL -> {
                                scope.launch { listState.animateScrollToItem(approvalIdx.coerceAtLeast(0)) }
                            }
                            !item.taskId.isNullOrBlank() -> onOpenTask(item.taskId)
                            else -> {
                                scope.launch { listState.animateScrollToItem(dlvIdx.coerceAtLeast(0)) }
                            }
                        }
                    },
                )
            }
        }

        if (snapshot == null) {
            item {
                HubEmptyOrErrorState(
                    title = if (refreshing) "正在同步工作台数据…" else "暂无工作台数据",
                    subtitle = "下拉或点击下方按钮同步今日焦点、待验收与待审批事项。",
                    isLoading = refreshing,
                    errorMsg = errorMsg,
                    retryLabel = "立即同步",
                    onRetry = onRefresh,
                )
            }
            return@LazyColumn
        }

        // 1. Top 4-stat bar (interactive jump-to-section)
        item(key = "sec-stats") {
            val hasErr = if (!errorMsg.isNullOrBlank()) 1 else 0
            val hasNotif = if (showNotifPromptBanner) 1 else 0
            val hasUrgent = if (urgentDecisions.isNotEmpty()) 1 else 0
            val statsIdx = hasErr + hasNotif + hasUrgent
            val humanIdx = statsIdx + 1
            val afterHuman = humanIdx + if (snapshot.pendingHumanActions.isNotEmpty()) 1 + snapshot.pendingHumanActions.size else 0
            val approvalIdx = afterHuman
            val afterApproval = approvalIdx + if (snapshot.pendingApprovals.isNotEmpty()) 1 + snapshot.pendingApprovals.size else 0
            val afterTriage = afterApproval + if (snapshot.triage != null) 1 else 0
            val dlvIdx = afterTriage
            val dlvBodyCount = (if (bulkModeOn && snapshot.pendingDeliverables.isNotEmpty()) 1 else 0) +
                if (snapshot.pendingDeliverables.isEmpty()) 1 else snapshot.pendingDeliverables.size
            val afterDlv = dlvIdx + 1 + dlvBodyCount
            val nowIdx = afterDlv + if (snapshot.counts.unknownOutcomes > 0) 1 else 0
            val nextIdx = nowIdx + 1

            fun scrollToIndex(target: Int) {
                scope.launch { listState.animateScrollToItem(target.coerceAtLeast(0)) }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniStatChip(
                    label = "待验收",
                    count = snapshot.counts.pendingDeliverables,
                    alert = snapshot.counts.pendingDeliverables > 0,
                    modifier = Modifier.weight(1f),
                    onClick = { scrollToIndex(dlvIdx) },
                )
                MiniStatChip(
                    label = "待答复",
                    count = snapshot.counts.needsMe,
                    alert = snapshot.counts.needsMe > 0,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        when {
                            snapshot.pendingHumanActions.isNotEmpty() -> scrollToIndex(humanIdx)
                            snapshot.pendingApprovals.isNotEmpty() -> scrollToIndex(approvalIdx)
                            else -> scrollToIndex(dlvIdx)
                        }
                    },
                )
                MiniStatChip(
                    label = "进行中",
                    count = snapshot.counts.doing,
                    alert = false,
                    modifier = Modifier.weight(1f),
                    onClick = { scrollToIndex(nowIdx) },
                )
                MiniStatChip(
                    label = "接下来",
                    count = snapshot.counts.activeNext,
                    alert = false,
                    modifier = Modifier.weight(1f),
                    onClick = { scrollToIndex(nextIdx) },
                )
            }
        }

        // 2. Pending Human Actions (提问卡 - inline reply)
        if (snapshot.pendingHumanActions.isNotEmpty()) {
            item {
                SectionLabel("待我答复 (${snapshot.pendingHumanActions.size})", VermilionMark)
            }
            items(snapshot.pendingHumanActions, key = { "hum-${it.id}" }) { hum ->
                HumanActionCard(
                    item = hum,
                    reply = humanActionDrafts[hum.id].orEmpty(),
                    onReplyChange = { humanActionDrafts[hum.id] = it },
                    busy = "hum:${hum.id}" in busyIds,
                    onSubmitReply = { text ->
                        onReplyHumanAction(hum, text)
                        humanActionDrafts.remove(hum.id)
                    },
                    onOpenTask = { if (hum.taskId.isNotBlank()) onOpenTask(hum.taskId) },
                )
            }
        }

        // 3. Pending Approvals
        if (snapshot.pendingApprovals.isNotEmpty()) {
            item {
                SectionLabel("待我审批 (${snapshot.pendingApprovals.size})", VermilionMark)
            }
            items(snapshot.pendingApprovals, key = { "apr-${it.id}" }) { apr ->
                ApprovalCard(
                    item = apr,
                    busy = "apr:${apr.id}" in busyIds,
                    onApprove = { onDecideApproval(apr, true) },
                    onDeny = { onDecideApproval(apr, false) },
                    onOpenTask = { if (apr.taskId.isNotBlank()) onOpenTask(apr.taskId) },
                )
            }
        }

        // 4. AI Triage Card (if pending or open)
        val triage = snapshot.triage
        if (triage != null) {
            item {
                TriageReportCard(
                    report = triage,
                    deliverables = snapshot.pendingDeliverables,
                    selectedMap = triageSelected,
                    busy = "triage" in busyIds,
                    onApply = {
                        val ids = triage.recommendations
                            .filter { it.action != "keep" && (triageSelected[it.deliverableId] ?: true) }
                            .map { it.deliverableId }
                        onApplyTriage(triage.id, ids)
                    },
                    onDismiss = { onDismissTriage(triage.id) },
                )
            }
        }

        // 5. Pending Deliverables (Boss 4-item briefs + Bulk + AI Triage trigger)
        item {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(
                    "待验收交付物 (${snapshot.pendingDeliverables.size})",
                    if (snapshot.pendingDeliverables.isNotEmpty()) NavyAccent else MutedColor,
                )
                if (snapshot.pendingDeliverables.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                bulkModeOn = !bulkModeOn
                                if (!bulkModeOn) selectedDlvs.clear()
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(36.dp),
                        ) {
                            Text(if (bulkModeOn) "退出批量" else "批量处理", fontSize = 12.sp, color = InkColor, maxLines = 1, softWrap = false)
                        }
                        if (triage == null) {
                            OutlinedButton(
                                onClick = onRequestTriage,
                                enabled = "triage" !in busyIds,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.weight(1f).height(36.dp),
                            ) {
                                Text("AI 体检过时单", fontSize = 12.sp, color = NavyAccent, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }

        if (bulkModeOn && snapshot.pendingDeliverables.isNotEmpty()) {
            item {
                val chosenIds = snapshot.pendingDeliverables.filter { selectedDlvs[it.id] == true }.map { it.id }
                val bulkBusy = "bulk" in busyIds
                Surface(
                    color = NavySoft,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, NavyAccent.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            onClick = {
                                val allOn = chosenIds.size == snapshot.pendingDeliverables.size
                                snapshot.pendingDeliverables.forEach { selectedDlvs[it.id] = !allOn }
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                if (chosenIds.size == snapshot.pendingDeliverables.size) "取消全选" else "全选 (${snapshot.pendingDeliverables.size})",
                                fontSize = 12.sp,
                                color = NavyAccent,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = {
                                    onBulkDeliverables(chosenIds, "accept_done")
                                    selectedDlvs.clear()
                                    bulkModeOn = false
                                },
                                enabled = !bulkBusy && chosenIds.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("签收 (${chosenIds.size})", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    onBulkDeliverables(chosenIds, "supersede")
                                    selectedDlvs.clear()
                                    bulkModeOn = false
                                },
                                enabled = !bulkBusy && chosenIds.isNotEmpty(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("归档已覆盖", fontSize = 12.sp, color = InkColor)
                            }
                        }
                    }
                }
            }
        }

        if (snapshot.pendingDeliverables.isEmpty()) {
            item {
                Surface(
                    color = OkGreenSoft,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "当前没有待验收交付物，所有交付已清零。",
                        color = OkGreen,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        } else {
            items(snapshot.pendingDeliverables, key = { "dlv-${it.id}" }) { dlv ->
                DeliverableBossCard(
                    item = dlv,
                    busy = "dlv:${dlv.id}" in busyIds || "task:${dlv.taskId}" in busyIds || "bulk" in busyIds,
                    bulkMode = bulkModeOn,
                    checked = selectedDlvs[dlv.id] == true,
                    selected = dlv.taskId == selectedTaskId,
                    onCheckedChange = { selectedDlvs[dlv.id] = it },
                    onAccept = { onConfirmDeliverable(dlv) },
                    onMergeOrSupersede = { mergeOrSupersedeTarget = dlv },
                    onReject = { rejectTarget = dlv },
                    onOpenDetail = { onOpenTask(dlv.taskId) },
                    onOpenUrl = { url ->
                        if (onOpenUrl != null) {
                            onOpenUrl(url)
                        } else {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        }
                    },
                )
            }
        }

        // 6. Unknown outcomes quick cleanup strip (only if > 0)
        if (snapshot.counts.unknownOutcomes > 0) {
            item {
                Surface(
                    color = CardBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, LineColor),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("历史运行待核对：${snapshot.counts.unknownOutcomes} 条", fontSize = 12.5.sp, color = MutedColor)
                        TextButton(onClick = onDismissUnknownBulk, enabled = "unknown_bulk" !in busyIds) {
                            Text("一键归档清理", fontSize = 12.sp, color = NavyAccent)
                        }
                    }
                }
            }
        }

        // 7. NOW focus card
        item {
            SectionLabel("今日焦点 · NOW", InkColor)
            Spacer(Modifier.height(4.dp))
            NowFocusCard(
                task = snapshot.nowSlot,
                busy = (snapshot.nowSlot != null && "task:${snapshot.nowSlot.id}" in busyIds) || "clear_now" in busyIds,
                selected = snapshot.nowSlot != null && snapshot.nowSlot.id == selectedTaskId,
                onOpen = { onOpenTask(it.id) },
                onDone = { onTaskAction("done", it.id, "已完成：${it.title}") },
                onClearNow = { onTaskAction("clear_now", "", "已移出 NOW") },
            )
        }

        // 8. Active Next items
        item {
            SectionLabel("接下来 (${snapshot.nextItems.size})", InkColor)
        }
        if (snapshot.nextItems.isEmpty()) {
            item {
                Text("接下来列表为空，点右下角 + 快速记入。", color = MutedColor, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
            }
        } else {
            items(snapshot.nextItems, key = { "next-${it.id}" }) { item ->
                NextTaskRow(
                    item = item,
                    busy = "task:${item.id}" in busyIds,
                    deferred = false,
                    selected = item.id == selectedTaskId,
                    onOpen = { onOpenTask(item.id) },
                    onSetNow = { onTaskAction("set_now", item.id, "已设为 NOW：${item.title}") },
                    onDeferOrRestore = { onTaskAction("defer_later", item.id, "已移入之后再做") },
                    onDone = { onTaskAction("done", item.id, "已完成：${item.title}") },
                )
            }
        }

        // 9. Collapsible deferred section
        if (snapshot.deferredItems.isNotEmpty()) {
            item {
                Surface(
                    color = CardBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, LineColor),
                    modifier = Modifier.fillMaxWidth().clickable { showDeferred = !showDeferred },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("之后再做 (${snapshot.deferredItems.size})", color = MutedColor, fontSize = 13.sp)
                        Icon(if (showDeferred) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, tint = MutedColor)
                    }
                }
            }
            if (showDeferred) {
                items(snapshot.deferredItems, key = { "def-${it.id}" }) { item ->
                    NextTaskRow(
                        item = item,
                        busy = "task:${item.id}" in busyIds,
                        deferred = true,
                        selected = item.id == selectedTaskId,
                        onOpen = { onOpenTask(item.id) },
                        onSetNow = { onTaskAction("set_now", item.id, "已设为 NOW：${item.title}") },
                        onDeferOrRestore = { onTaskAction("restore_later", item.id, "已恢复至接下来") },
                        onDone = { onTaskAction("done", item.id, "已完成：${item.title}") },
                    )
                }
            }
        }
    }
    }

    // Reject Dialog
    val rej = rejectTarget
    if (rej != null) {
        var reason by remember(rej.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { rejectTarget = null },
            title = { Text("打回返工", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(rej.displayTitle, fontSize = 13.sp, color = MutedColor)
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text("打回原因（将唤醒 Agent 返工）") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRejectDeliverable(rej, reason.trim())
                        rejectTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VermilionMark),
                ) { Text("确认打回") }
            },
            dismissButton = {
                TextButton(onClick = { rejectTarget = null }) { Text("取消") }
            },
        )
    }

    // Merge / Supersede Dialog (Zero-Wake Closeout)
    val ms = mergeOrSupersedeTarget
    if (ms != null) {
        MergeOrSupersedeDialog(
            deliverable = ms,
            targets = snapshot?.mergeTargets.orEmpty().filter { it.id != ms.taskId },
            onDismiss = { mergeOrSupersedeTarget = null },
            onSupersede = { why ->
                onSupersedeTask(ms.taskId, why)
                mergeOrSupersedeTarget = null
            },
            onMerge = { targetId, why ->
                onMergeTask(ms.taskId, targetId, why)
                mergeOrSupersedeTarget = null
            },
        )
    }
}

@Composable
private fun SectionLabel(text: String, color: Color) {
    Text(text = text, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = color)
}

@Composable
private fun MiniStatChip(
    label: String,
    count: Int,
    alert: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    Surface(
        color = if (alert) VermilionSoft else CardBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (alert) VermilionMark.copy(alpha = 0.45f) else LineColor),
        modifier = modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label, fontSize = 11.sp, color = if (alert) VermilionMark else MutedColor, maxLines = 1, softWrap = false)
            Text(
                "$count",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = if (alert) VermilionMark else InkColor,
            )
        }
    }
}

@Composable
private fun HumanActionCard(
    item: PendingHumanAction,
    reply: String,
    onReplyChange: (String) -> Unit,
    busy: Boolean,
    onSubmitReply: (String) -> Unit,
    onOpenTask: () -> Unit,
) {
    Surface(
        color = CardBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.summary.ifBlank { item.taskTitle.ifBlank { "需要你的答复" } },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = InkColor,
                    modifier = Modifier.weight(1f),
                )
                if (item.taskId.isNotBlank()) {
                    Text("看详情", color = NavyAccent, fontSize = 12.sp, modifier = Modifier.clickable { onOpenTask() })
                }
            }
            if (item.question.isNotBlank() && item.question != item.summary) {
                Text(item.question, fontSize = 13.sp, color = InkColor)
            }
            OutlinedTextField(
                value = reply,
                onValueChange = onReplyChange,
                placeholder = { Text("输入你的批示或回复内容", fontSize = 12.5.sp) },
                singleLine = false,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = {
                        val txt = reply.trim()
                        if (txt.isNotEmpty()) {
                            onSubmitReply(txt)
                        }
                    },
                    enabled = !busy && reply.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                ) {
                    Text(if (busy) "提交中…" else "提交批示", fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
private fun ApprovalCard(
    item: PendingApproval,
    busy: Boolean,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    onOpenTask: () -> Unit,
) {
    val canOpen = item.taskId.isNotBlank()
    Surface(
        color = CardBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.summary.ifBlank { item.taskTitle.ifBlank { "待审批事项" } },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = InkColor,
                    modifier = Modifier
                        .weight(1f)
                        .then(if (canOpen) Modifier.clickable { onOpenTask() } else Modifier),
                )
                if (canOpen) {
                    Text(
                        text = "看详情",
                        color = NavyAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 8.dp).clickable { onOpenTask() },
                    )
                }
            }
            val meta = listOfNotNull(
                item.toolName.takeIf { it.isNotBlank() }?.let { "工具：$it" },
                item.requestedBy.takeIf { it.isNotBlank() }?.let { "发起：$it" },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, fontSize = 11.5.sp, color = MutedColor)
            }
            if (item.details.isNotBlank()) {
                Text(
                    text = item.details,
                    fontSize = 12.5.sp,
                    color = MutedColor,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (canOpen) Modifier.fillMaxWidth().clickable { onOpenTask() } else Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onApprove,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                ) { Text("批准执行", fontSize = 12.5.sp) }
                OutlinedButton(onClick = onDeny, enabled = !busy) { Text("驳回", fontSize = 12.5.sp, color = VermilionMark) }
            }
        }
    }
}

@Composable
private fun TriageReportCard(
    report: TriageReport,
    deliverables: List<PendingDeliverable>,
    selectedMap: MutableMap<String, Boolean>,
    busy: Boolean,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dlvById = remember(deliverables) { deliverables.associateBy { it.id } }
    Surface(
        color = NavySoft,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, NavyAccent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (report.status == "pending") "AI 体检 Agent 排查中" else "AI 过时/可合流体检报告",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = NavyAccent,
                )
                TextButton(onClick = onDismiss, enabled = !busy) {
                    Text(if (report.status == "pending") "取消体检" else "忽略报告", fontSize = 12.sp, color = MutedColor)
                }
            }
            if (report.status == "pending") {
                Text("轻量体检 Agent 正在检查待验收单是否已被新版本覆盖，每 5 秒自动刷新状态，也可下拉手动刷新。", fontSize = 12.5.sp, color = InkColor)
            } else {
                if (report.summary.isNotBlank()) {
                    Text(report.summary, fontSize = 12.5.sp, color = InkColor)
                }
                val actionable = report.recommendations.filter { it.action != "keep" }
                actionable.forEach { rec ->
                    val checked = selectedMap[rec.deliverableId] ?: true
                    val title = dlvById[rec.deliverableId]?.displayTitle ?: rec.deliverableId
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { selectedMap[rec.deliverableId] = !checked },
                        verticalAlignment = Alignment.Top,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = { selectedMap[rec.deliverableId] = it })
                        Column(modifier = Modifier.weight(1f).padding(top = 6.dp)) {
                            Text("$title · ${rec.actionLabel}", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = InkColor)
                            if (rec.reason.isNotBlank()) {
                                Text(rec.reason, fontSize = 11.5.sp, color = MutedColor)
                            }
                        }
                    }
                }
                if (actionable.isNotEmpty()) {
                    Button(
                        onClick = onApply,
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                    ) { Text("执行勾选清理（不拉起 Agent）", fontSize = 12.5.sp) }
                } else {
                    Text("体检结论：当前待验收单均需保留人工核验，无需清理。", fontSize = 12.5.sp, color = OkGreen)
                }
            }
        }
    }
}

@Composable
private fun DeliverableBossCard(
    item: PendingDeliverable,
    busy: Boolean,
    bulkMode: Boolean,
    checked: Boolean,
    selected: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onAccept: () -> Unit,
    onMergeOrSupersede: () -> Unit,
    onReject: () -> Unit,
    onOpenDetail: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    Surface(
        color = CardBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) NavyAccent else LineColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (bulkMode) {
                    Checkbox(checked = checked, onCheckedChange = onCheckedChange)
                }
                Text(
                    text = item.displayTitle,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp,
                    color = InkColor,
                    modifier = Modifier.weight(1f).clickable { onOpenDetail() },
                )
                Surface(shape = RoundedCornerShape(6.dp), color = SoftPanelBg) {
                    Text(
                        text = item.verdictBadge,
                        fontSize = 11.sp,
                        color = if (item.reviewVerdict == "approved") OkGreen else MutedColor,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            // 4-item plain Chinese boss brief box
            Surface(
                color = PaperBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, LineColor),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (item.hasBrief) {
                        if (item.bossWhy.isNotBlank()) BriefRow("为什么做", item.bossWhy)
                        if (item.bossWhat.isNotBlank()) BriefRow("做了什么", item.bossWhat)
                        if (item.bossBlocker.isNotBlank()) BriefRow("卡在什么点", item.bossBlocker, VermilionMark)
                        if (item.bossVerify.isNotBlank()) BriefRow("完成与验收", item.bossVerify, NavyAccent)
                    } else {
                        Text("尚无结构化简报，点下方「看详情」核对或直接拍板。", fontSize = 12.5.sp, color = MutedColor)
                    }
                    if (item.artifactUrl.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { onOpenUrl(item.artifactUrl) }.padding(top = 2.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = NavyAccent, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("打开线上链接", fontSize = 12.sp, color = NavyAccent, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            // Crisp 2-row balanced action layout (zero button squeeze or text wrap deformation)
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onAccept,
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1.3f).height(38.dp),
                    ) {
                        Text("拍板签收并结案", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onMergeOrSupersede,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(38.dp),
                    ) {
                        Text("合流 / 归档", fontSize = 12.sp, color = InkColor, maxLines = 1, softWrap = false)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onReject,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(36.dp),
                    ) {
                        Text("打回返工", fontSize = 12.sp, color = VermilionMark, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onOpenDetail,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(36.dp),
                    ) {
                        Text("查看详情", fontSize = 12.sp, color = MutedColor, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun BriefRow(label: String, body: String, labelColor: Color = MutedColor) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = labelColor, modifier = Modifier.width(64.dp))
        Text(body, fontSize = 12.5.sp, color = InkColor, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun MergeOrSupersedeDialog(
    deliverable: PendingDeliverable,
    targets: List<MergeTarget>,
    onDismiss: () -> Unit,
    onSupersede: (String) -> Unit,
    onMerge: (String, String) -> Unit,
) {
    var mode by remember { mutableStateOf("supersede") }
    var chosenTargetId by remember { mutableStateOf(targets.firstOrNull()?.id.orEmpty()) }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("合流或已覆盖归档（不拉起 Agent）", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(deliverable.displayTitle, fontSize = 12.5.sp, color = MutedColor)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { mode = "supersede" }) {
                    RadioButton(selected = mode == "supersede", onClick = { mode = "supersede" })
                    Text("已由后续处理 · 直接归档关闭", fontSize = 13.sp)
                }
                if (targets.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { mode = "merge" }) {
                        RadioButton(selected = mode == "merge", onClick = { mode = "merge" })
                        Text("合流到以下主线任务并关闭本单", fontSize = 13.sp)
                    }
                    if (mode == "merge") {
                        Column(
                            modifier = Modifier.fillMaxWidth().background(PaperBg, RoundedCornerShape(8.dp)).padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            targets.take(6).forEach { t ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable { chosenTargetId = t.id },
                                ) {
                                    RadioButton(selected = chosenTargetId == t.id, onClick = { chosenTargetId = t.id })
                                    Text(
                                        "${t.title} (${t.state})",
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("备注（选填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (mode == "merge" && chosenTargetId.isNotBlank()) {
                        onMerge(chosenTargetId, reason.trim())
                    } else {
                        onSupersede(reason.trim())
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
            ) { Text("确认关闭") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun NowFocusCard(
    task: TaskItem?,
    busy: Boolean,
    selected: Boolean,
    onOpen: (TaskItem) -> Unit,
    onDone: (TaskItem) -> Unit,
    onClearNow: () -> Unit,
) {
    Surface(
        color = CardBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) NavyAccent else LineColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (task == null) {
            Text("当前未锁定 NOW 焦点，可从下方「接下来」挑一件。", color = MutedColor, fontSize = 13.sp, modifier = Modifier.padding(14.dp))
        } else {
            Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    task.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = InkColor,
                    modifier = Modifier.clickable { onOpen(task) },
                )
                if (task.nextAction.isNotBlank()) {
                    Text(task.nextAction, fontSize = 12.5.sp, color = MutedColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onDone(task) },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                    ) { Text("完成", fontSize = 12.5.sp) }
                    OutlinedButton(
                        onClick = onClearNow,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) { Text("移出 NOW", fontSize = 12.sp, color = InkColor) }
                }
            }
        }
    }
}

@Composable
private fun NextTaskRow(
    item: TaskItem,
    busy: Boolean,
    deferred: Boolean,
    selected: Boolean,
    onOpen: () -> Unit,
    onSetNow: () -> Unit,
    onDeferOrRestore: () -> Unit,
    onDone: () -> Unit,
) {
    Surface(
        color = CardBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) NavyAccent else LineColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.title,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = InkColor,
                    modifier = Modifier.weight(1f).clickable { onOpen() },
                )
                if (item.dueLabel.isNotBlank()) {
                    Text(item.dueLabel, fontSize = 11.sp, color = VermilionMark)
                }
            }
            if (item.nextAction.isNotBlank()) {
                Text(item.nextAction, fontSize = 12.sp, color = MutedColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onSetNow, enabled = !busy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                    Text("设为 NOW", fontSize = 12.sp, color = NavyAccent)
                }
                TextButton(onClick = onDone, enabled = !busy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                    Text("完成", fontSize = 12.sp, color = OkGreen)
                }
                TextButton(onClick = onDeferOrRestore, enabled = !busy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                    Text(if (deferred) "恢复" else "之后做", fontSize = 12.sp, color = MutedColor)
                }
            }
        }
    }
}

@Composable
private fun NotifPermissionGuidanceBanner(
    onEnable: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        color = NavySoft,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, NavyAccent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Default.NotificationsActive,
                    contentDescription = null,
                    tint = NavyAccent,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "开启紧急待拍板系统通知",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    color = NavyAccent,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = "授权通知后，遇到紧急审批、桌面接管、凭据直填或 Agent 提问会立刻推送并支持点击直达，处理完自动消除。",
                fontSize = 12.sp,
                color = InkColor,
                lineHeight = 17.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onEnable,
                    colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Text("立即开启", fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Text("暂不提醒", fontSize = 12.sp, color = MutedColor, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun UrgentDecisionsStrip(
    items: List<UrgentDecisionItem>,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectDecision: (UrgentDecisionItem) -> Unit,
) {
    val agentCount = items.count { it.source == UrgentDecisionSource.AGENT }
    val wbCount = items.count { it.source == UrgentDecisionSource.WORKBENCH }
    val urgentAccent = items.any { it.shouldPushNotification }
    val visibleItems = if (expanded || items.size <= 3) items else items.take(3)

    Surface(
        color = if (urgentAccent) VermilionSoft else CardBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (urgentAccent) VermilionMark.copy(alpha = 0.45f) else NavyAccent.copy(alpha = 0.35f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "此刻待拍板 · ${items.size}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = if (urgentAccent) VermilionMark else NavyAccent,
                    )
                    val breakdown = buildList {
                        if (agentCount > 0) add("代理 $agentCount")
                        if (wbCount > 0) add("工作台 $wbCount")
                    }.joinToString(" · ")
                    if (breakdown.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = CardBg,
                            border = BorderStroke(1.dp, LineColor),
                        ) {
                            Text(
                                text = breakdown,
                                fontSize = 10.5.sp,
                                color = MutedColor,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (items.size > 3) {
                    TextButton(
                        onClick = onToggleExpanded,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(
                            text = if (expanded) "收起" else "展开全部",
                            fontSize = 11.5.sp,
                            color = NavyAccent,
                        )
                    }
                }
            }

            visibleItems.forEach { item ->
                val expiry = rememberCardExpiryState(item.expiresAt)
                val tagBg = when (item.source) {
                    UrgentDecisionSource.AGENT -> VermilionSoft
                    UrgentDecisionSource.WORKBENCH -> if (item.shouldPushNotification) VermilionSoft else NavySoft
                }
                val tagFg = when (item.source) {
                    UrgentDecisionSource.AGENT -> VermilionMark
                    UrgentDecisionSource.WORKBENCH -> if (item.shouldPushNotification) VermilionMark else NavyAccent
                }
                Surface(
                    color = CardBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, LineColor),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectDecision(item) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Surface(shape = RoundedCornerShape(6.dp), color = tagBg) {
                                    Text(
                                        text = item.kind.tagLabel,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tagFg,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                if (expiry.hasExpiry) {
                                    CardExpiryCountdown(state = expiry)
                                }
                            }
                            Text(
                                text = item.title,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = InkColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.subtitle.isNotBlank()) {
                                Text(
                                    text = item.subtitle,
                                    fontSize = 11.5.sp,
                                    color = MutedColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (item.shouldPushNotification) NavyAccent else NavySoft,
                        ) {
                            Text(
                                text = item.kind.actionLabel,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (item.shouldPushNotification) OnAccentColor else NavyAccent,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
