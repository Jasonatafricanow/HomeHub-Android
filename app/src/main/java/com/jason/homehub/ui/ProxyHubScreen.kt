package com.jason.homehub.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.ProxyGroupInfo
import com.jason.homehub.data.ProxyNetworkSnapshot
import com.jason.homehub.data.ProxyRecentConnection
import com.jason.homehub.data.ProxyRuleInfo
import com.jason.homehub.data.ProxySourceStat
import com.jason.homehub.data.XFoldExitOption
import com.jason.homehub.data.proxyModeZh
import com.jason.homehub.widget.HubWidgetCoordinator
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

private enum class ProxyNativeTab(val label: String) {
    DEVICES("出口与设备"),
    GROUPS("线路与测速"),
    TRAFFIC("连接与规则"),
}

private val ProxyAmberWarn: Color @Composable get() = LocalHubColors.current.warn
private val ProxyAmberSoft: Color @Composable get() = LocalHubColors.current.warnSoft
private val DrumTrackBg: Color @Composable get() = LocalHubColors.current.drumTrackBg
private val DrumTrackBorder: Color @Composable get() = LocalHubColors.current.drumTrackBorder
private val DrumNotchColor: Color @Composable get() = LocalHubColors.current.drumNotch

/**
 * 100% Native Jetpack Compose Proxy Management Console backed by NAS `/app/piweb/api/manage/network`.
 * Completely replaces the unusable nested MetaCubeXD / Next.js WebViews.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProxyHubScreen(
    prefs: HubPrefs,
    client: HubGatewayClient,
    currentMode: String,
    switchingMode: Boolean,
    reloadSignal: Int,
    onSelectMode: (String) -> Unit,
    onModeSynced: (String) -> Unit = {},
    onNotify: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var subTabName by rememberSaveable { mutableStateOf(ProxyNativeTab.DEVICES.name) }
    val subTab = ProxyNativeTab.entries.firstOrNull { it.name == subTabName } ?: ProxyNativeTab.DEVICES

    var snap by remember { mutableStateOf(prefs.loadCachedProxyNetwork()) }
    var refreshing by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var busyAction by remember { mutableStateOf<String?>(null) }
    var syncStamp by remember { mutableStateOf(prefs.cachedProxySyncHhmm) }
    val liveDelays = remember { mutableStateMapOf<String, Int>() }

    fun refreshNetwork(silent: Boolean = false) {
        if (!prefs.hasCredentials()) return
        scope.launch {
            if (!silent) refreshing = true
            errorMsg = null
            client.fetchProxyNetwork()
                .onSuccess { fresh ->
                    snap = fresh
                    syncStamp = prefs.cachedProxySyncHhmm
                    if (fresh.gateway.mode.isNotBlank()) {
                        onModeSynced(fresh.gateway.mode)
                    }
                    HubWidgetCoordinator.renderAllFromCache(context)
                }
                .onFailure {
                    errorMsg = it.message ?: "无法获取旁路代理状态"
                }
            refreshing = false
        }
    }

    LaunchedEffect(reloadSignal) {
        refreshNetwork(silent = snap != null)
    }

    var selectedDeviceName by rememberSaveable { mutableStateOf(prefs.cachedSelectedProxyDevice) }

    fun selectMember(group: String, member: String, toastText: String? = null, closeOldConnections: Boolean = false) {
        scope.launch {
            busyAction = "$group:$member"
            val beforeSnap = snap
            client.selectProxyGroup(group, member)
                .onSuccess {
                    // Optimistic update on local snapshot
                    snap = snap?.let { cur ->
                        cur.copy(
                            groups = cur.groups.map { g ->
                                if (g.name == group) g.copy(now = member) else g
                            },
                        )
                    }
                    HubWidgetCoordinator.renderAllFromCache(context)
                    val closed = if (closeOldConnections) {
                        client.closeProxyConnectionsForDevice(group, beforeSnap)
                    } else 0
                    val baseMsg = toastText ?: "${ProxyNetworkSnapshot.friendlyDeviceName(group)} 已切至 ${ProxyNetworkSnapshot.friendlyExitChip(member)}"
                    onNotify(if (closed > 0) "$baseMsg（已断 $closed 条旧连接）" else baseMsg)
                    client.fetchProxyNetwork().onSuccess { fresh ->
                        snap = fresh
                        syncStamp = prefs.cachedProxySyncHhmm
                        HubWidgetCoordinator.renderAllFromCache(context)
                    }
                }
                .onFailure {
                    onNotify(it.message ?: "切换失败")
                }
            busyAction = null
        }
    }

    fun testExitDelays() {
        scope.launch {
            busyAction = "delay_xfold"
            val groupsToProbe = listOf("区域A出口", "区域B出口", "区域C出口", "智能")
            runCatching {
                coroutineScope {
                    groupsToProbe.map { g ->
                        async { client.testProxyGroupDelay(g) }
                    }.awaitAll()
                }
            }.onSuccess { results ->
                var okCount = 0
                for (res in results) {
                    res.getOrNull()?.forEach { (node, ms) ->
                        liveDelays[node] = ms
                        okCount += 1
                    }
                }
                client.fetchProxyNetwork().onSuccess { fresh ->
                    snap = fresh
                    syncStamp = prefs.cachedProxySyncHhmm
                    HubWidgetCoordinator.renderAllFromCache(context)
                }
                onNotify(if (okCount > 0) "已完成 4 路出口测速（$okCount 个节点响应）" else "测速完成")
            }.onFailure {
                onNotify("测速失败：${it.message ?: "网络异常"}")
            }
            busyAction = null
        }
    }

    fun testGroupDelay(groupName: String) {
        scope.launch {
            busyAction = "delay:$groupName"
            client.testProxyGroupDelay(groupName)
                .onSuccess { map ->
                    map.forEach { (k, v) -> liveDelays[k] = v }
                    onNotify("$groupName 测速完成（${map.size} 个可用）")
                    client.fetchProxyNetwork().onSuccess { fresh ->
                        snap = fresh
                        syncStamp = prefs.cachedProxySyncHhmm
                        HubWidgetCoordinator.renderAllFromCache(context)
                    }
                }
                .onFailure {
                    onNotify("$groupName 测速失败：${it.message ?: "超时"}")
                }
            busyAction = null
        }
    }

    fun testNodeDelay(nodeName: String) {
        scope.launch {
            busyAction = "node:$nodeName"
            client.testProxyNodeDelay(nodeName)
                .onSuccess { ms ->
                    liveDelays[nodeName] = ms
                    onNotify("${ProxyNetworkSnapshot.shortNodeName(nodeName)}：${ms}ms")
                }
                .onFailure {
                    onNotify("${ProxyNetworkSnapshot.shortNodeName(nodeName)} 测速失败")
                }
            busyAction = null
        }
    }

    fun toggleFuse(currentlyFused: Boolean, defaultGroup: String) {
        scope.launch {
            busyAction = "fuse"
            val res = if (currentlyFused) {
                client.unfuseProxy()
            } else {
                client.fuseProxy(defaultGroup.ifBlank { "🚀 节点选择" }, "DIRECT")
            }
            res.onSuccess {
                onNotify(if (currentlyFused) "已解除熔断并恢复原线路" else "已启动直连熔断保护")
                client.fetchProxyNetwork().onSuccess { fresh ->
                    snap = fresh
                    syncStamp = prefs.cachedProxySyncHhmm
                    HubWidgetCoordinator.renderAllFromCache(context)
                }
            }.onFailure {
                onNotify(it.message ?: "熔断操作失败")
            }
            busyAction = null
        }
    }

    fun closeConnection(connId: String) {
        scope.launch {
            busyAction = "close:$connId"
            client.closeProxyConnection(connId)
                .onSuccess {
                    onNotify("已断开该连接")
                    refreshNetwork(silent = true)
                }
                .onFailure {
                    onNotify(it.message ?: "断开连接失败")
                }
            busyAction = null
        }
    }

    val effectiveMode = snap?.gateway?.mode?.takeIf { it.isNotBlank() } ?: currentMode

    Column(modifier = Modifier.fillMaxSize().background(PaperBg)) {
        // Header: Mode pills + live gateway status + 3 native tabs
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(PaperBg)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Compact header bar: live status ribbon + compact mode pill on right + refresh
            val gw = snap?.gateway
            val conn = snap?.connections
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    val online = gw != null && gw.error.isBlank()
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (online) OkGreen else if (errorMsg != null) VermilionMark else MutedColor),
                    )
                    val summary = when {
                        gw == null && refreshing -> "连接旁路网关…"
                        gw == null -> errorMsg ?: "等待同步"
                        gw.error.isNotBlank() -> "网关异常"
                        else -> buildList {
                            add(if (gw.tunEnabled) "TUN 在线" else "代理在线")
                            if (conn != null) add("${conn.total} 条")
                            if (syncStamp.isNotBlank()) add(syncStamp)
                        }.joinToString(" · ")
                    }
                    Text(
                        text = summary,
                        fontSize = 11.5.sp,
                        color = if (gw?.error?.isNotBlank() == true || errorMsg != null) VermilionMark else MutedColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Compact global mode segmented pill (top-right, reduces accidental full-house taps)
                Row(
                    modifier = Modifier
                        .background(SoftPanelBg, RoundedCornerShape(8.dp))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    listOf("rule" to "规则", "global" to "全局", "direct" to "直连").forEach { (mode, label) ->
                        val active = effectiveMode.equals(mode, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (active) CardBg else Color.Transparent,
                            shadowElevation = if (active) 1.dp else 0.dp,
                            modifier = Modifier
                                .height(30.dp)
                                .clickable(enabled = !switchingMode && !active) {
                                    onSelectMode(mode)
                                    snap = snap?.copy(gateway = snap!!.gateway.copy(mode = mode))
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 9.dp)) {
                                Text(
                                    text = label,
                                    color = if (active) InkColor else MutedColor,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            if (!errorMsg.isNullOrBlank() && snap != null) {
                HubOfflineBanner(
                    message = errorMsg!!,
                    busy = refreshing,
                    onRetry = { refreshNetwork(silent = false) },
                )
            }

            // Active fuse warning banner
            if (snap?.fuse?.active == true) {
                val f = snap!!.fuse
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = VermilionSoft,
                    border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = VermilionMark, modifier = Modifier.size(18.dp))
                        Text(
                            text = "熔断中：${f.fusedGroup} → ${f.target}（原 ${f.previous}）",
                            fontSize = 12.sp,
                            color = VermilionMark,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = VermilionMark,
                            modifier = Modifier.clickable(enabled = busyAction == null) {
                                toggleFuse(currentlyFused = true, defaultGroup = f.defaultGroup)
                            },
                        ) {
                            Text(
                                text = "解除",
                                color = OnAccentColor,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            // Segmented native sub-tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SoftPanelBg, RoundedCornerShape(9.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ProxyNativeTab.entries.forEach { tab ->
                    val active = subTab == tab
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = if (active) CardBg else SoftPanelBg,
                        border = if (active) BorderStroke(1.dp, LineColor) else null,
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clickable { subTabName = tab.name },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = tab.label,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) NavyAccent else MutedColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = LineColor)

        val currentSnap = snap
        if (currentSnap == null) {
            HubEmptyOrErrorState(
                title = if (refreshing) "正在加载旁路代理信息…" else "尚未同步代理数据",
                subtitle = "点击下方按钮立即拉取设备出口、延迟与连接状态。",
                isLoading = refreshing,
                errorMsg = errorMsg,
                retryLabel = "立即刷新",
                onRetry = { refreshNetwork(silent = false) },
                modifier = Modifier.weight(1f),
            )
        } else {
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { refreshNetwork(silent = false) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
            when (subTab) {
                ProxyNativeTab.DEVICES -> ProxyDevicesTab(
                    snap = currentSnap,
                    selectedDeviceName = selectedDeviceName,
                    liveDelays = liveDelays,
                    busyAction = busyAction,
                    onPickDevice = { name ->
                        selectedDeviceName = name
                        prefs.cachedSelectedProxyDevice = name
                        HubWidgetCoordinator.renderAllFromCache(context)
                    },
                    onSelectDeviceExit = { group, member ->
                        selectMember(
                            group = group,
                            member = member,
                            toastText = "${ProxyNetworkSnapshot.friendlyDeviceName(group)} 已切至 ${ProxyNetworkSnapshot.friendlyExitChip(member)}",
                            closeOldConnections = true,
                        )
                    },
                    onTestDelays = ::testExitDelays,
                    onToggleFuse = { toggleFuse(currentSnap.fuse.active, currentSnap.fuse.defaultGroup) },
                    modifier = Modifier.fillMaxSize(),
                )

                ProxyNativeTab.GROUPS -> ProxyGroupsTab(
                    snap = currentSnap,
                    liveDelays = liveDelays,
                    busyAction = busyAction,
                    onSelectMember = { group, member -> selectMember(group, member) },
                    onTestGroupDelay = ::testGroupDelay,
                    onTestNodeDelay = ::testNodeDelay,
                    modifier = Modifier.fillMaxSize(),
                )

                ProxyNativeTab.TRAFFIC -> ProxyTrafficTab(
                    snap = currentSnap,
                    busyAction = busyAction,
                    onCloseConnection = ::closeConnection,
                    onRefresh = { refreshNetwork(silent = false) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProxyDevicesTab(
    snap: ProxyNetworkSnapshot,
    selectedDeviceName: String,
    liveDelays: Map<String, Int>,
    busyAction: String?,
    onPickDevice: (String) -> Unit,
    onSelectDeviceExit: (String, String) -> Unit,
    onTestDelays: () -> Unit,
    onToggleFuse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var includeInfra by rememberSaveable { mutableStateOf(false) }
    val allDevices = remember(snap, includeInfra) { snap.allDeviceGroups(includeInfra = includeInfra) }
    val hasInfra = remember(snap) { snap.allDeviceGroups(includeInfra = true).size > snap.allDeviceGroups(includeInfra = false).size }
    val activeDevice = allDevices.firstOrNull { it.name == selectedDeviceName }
        ?: allDevices.firstOrNull { it.name == XFoldExitOption.XFOLD_GROUP_NAME }
        ?: allDevices.firstOrNull()

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (activeDevice != null) {
            item(key = "hero_control") {
                ProxyHeroControlCard(
                    snap = snap,
                    devices = allDevices,
                    activeDevice = activeDevice,
                    liveDelays = liveDelays,
                    busy = busyAction?.startsWith("${activeDevice.name}:") == true,
                    testing = busyAction == "delay_xfold",
                    onPickDevice = onPickDevice,
                    onSelectExit = { member -> onSelectDeviceExit(activeDevice.name, member) },
                    onTestDelays = onTestDelays,
                )
            }
        }

        if (allDevices.isNotEmpty()) {
            item(key = "device_chips_section") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "设备速览（${allDevices.size} 台）",
                            fontSize = 12.sp,
                            color = MutedColor,
                            fontWeight = FontWeight.Medium,
                        )
                        if (hasInfra) {
                            Text(
                                text = if (includeInfra) "隐藏中继/网关" else "显示中继/网关",
                                fontSize = 11.5.sp,
                                color = NavyAccent,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable { includeInfra = !includeInfra }.padding(vertical = 2.dp),
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        allDevices.forEach { dev ->
                            val isSelected = dev.name == activeDevice?.name
                            val matched = XFoldExitOption.fromMihomoTargetOrNull(dev.now)
                            val dotColor = if (matched != null) Color(matched.accentHex) else MutedColor
                            val shortExit = ProxyNetworkSnapshot.friendlyExitChip(dev.now)
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (isSelected) CardBg else SoftPanelBg,
                                border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) dotColor else LineColor),
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { onPickDevice(dev.name) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                                    Text(
                                        text = ProxyNetworkSnapshot.friendlyDeviceName(dev.name),
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) InkColor else MutedColor,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Text(
                                        text = "·$shortExit",
                                        fontSize = 11.sp,
                                        color = MutedColor,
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

        item(key = "fuse_card") {
            val f = snap.fuse
            Card(
                colors = CardDefaults.cardColors(containerColor = CardBg),
                border = BorderStroke(1.dp, if (f.active) VermilionMark.copy(alpha = 0.5f) else LineColor),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (f.active) VermilionSoft else SoftPanelBg,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = if (f.active) VermilionMark else NavyAccent,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (f.active) "直连熔断已生效" else "应急直连熔断",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.5.sp,
                            color = InkColor,
                        )
                        Text(
                            text = if (f.active) {
                                "当前 ${f.fusedGroup} → ${f.target}，点右侧立即恢复 ${f.previous}"
                            } else {
                                "遇到外网节点波动时，一键把主出口切为直连保底"
                            },
                            fontSize = 11.5.sp,
                            color = MutedColor,
                            maxLines = 2,
                        )
                    }
                    OutlinedButton(
                        onClick = onToggleFuse,
                        enabled = busyAction == null,
                        border = BorderStroke(1.dp, if (f.active) OkGreen else VermilionMark.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            text = if (f.active) "解除熔断" else "一键直连",
                            color = if (f.active) OkGreen else VermilionMark,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Scheme A (Paper Mechanical + Classic White Thumb):
 * - Compact 138dp vertical combination-lock tumbler to switch ANY deduplicated device.
 * - iOS-style draggable segmented exit slider (Region A / Region B / Region C / Smart, NO arrow icons).
 */
@Composable
internal fun ProxyHeroControlCard(
    snap: ProxyNetworkSnapshot,
    devices: List<ProxyGroupInfo>,
    activeDevice: ProxyGroupInfo,
    liveDelays: Map<String, Int>,
    busy: Boolean,
    testing: Boolean,
    onPickDevice: (String) -> Unit,
    onSelectExit: (String) -> Unit,
    onTestDelays: () -> Unit,
) {
    val currentTarget = activeDevice.now
    val matchedOpt = XFoldExitOption.fromMihomoTargetOrNull(currentTarget)
    val dotColor = if (matchedOpt != null) Color(matchedOpt.accentHex) else MutedColor
    val leaf = snap.resolveLeaf(currentTarget)
    val activeDelay = liveDelays[leaf.leafName] ?: leaf.delayMs
    val leafShort = ProxyNetworkSnapshot.shortNodeName(leaf.leafName)
    val subLine = buildList {
        if (leafShort.isNotBlank() && leafShort != currentTarget) add(leafShort)
        else if (matchedOpt != null) add(matchedOpt.tagline)
        if (activeDelay != null && activeDelay > 0) add("${activeDelay}ms")
    }.joinToString(" · ").ifBlank { "等待测速" }
    val ip = snap.deviceIpFor(activeDevice.name)

    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Compact top row: 138dp vertical device tumbler + status + speed test button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DeviceCombinationTumbler(
                    devices = devices,
                    activeDeviceName = activeDevice.name,
                    onPickDevice = onPickDevice,
                    modifier = Modifier.width(138.dp).height(64.dp),
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                        Text(
                            text = if (busy) "切换中…" else (matchedOpt?.mihomoTarget ?: ProxyNetworkSnapshot.friendlyExitChip(currentTarget).ifBlank { "未选" }),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = subLine,
                        fontSize = 12.sp,
                        color = MutedColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (ip.isNotBlank()) {
                        Text(
                            text = ip,
                            fontSize = 11.sp,
                            color = MutedColor.copy(alpha = 0.78f),
                            maxLines = 1,
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NavySoft,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = !testing) { onTestDelays() },
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = NavyAccent)
                        } else {
                            Text("测速", fontSize = 12.sp, color = NavyAccent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (matchedOpt == null && currentTarget.isNotBlank()) {
                Text(
                    text = "当前：${ProxyNetworkSnapshot.friendlyExitChip(currentTarget)} · 滑动下方滑块接管",
                    fontSize = 11.5.sp,
                    color = ProxyAmberWarn,
                )
            }

            // iOS-style draggable segmented exit slider (Classic White Thumb, no arrow icons)
            val supportedTargets = activeDevice.all.toSet()
            IosExitSegmentedSlider(
                snap = snap,
                activeOption = matchedOpt,
                supportedTargets = supportedTargets,
                liveDelays = liveDelays,
                enabled = !busy,
                onSelect = { opt -> onSelectExit(opt.mihomoTarget) },
            )
        }
    }
}

@Composable
private fun DeviceCombinationTumbler(
    devices: List<ProxyGroupInfo>,
    activeDeviceName: String,
    onPickDevice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (devices.isEmpty()) return
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val count = devices.size
    val activeIdx = devices.indexOfFirst { it.name == activeDeviceName }.coerceAtLeast(0)
    val latestActiveName by rememberUpdatedState(activeDeviceName)
    val latestOnPick by rememberUpdatedState(onPickDevice)

    val wheelCount = if (count > 1) 4000 else 1
    val baseCenter = if (count > 1) (wheelCount / 2) - ((wheelCount / 2) % count) else 0
    val pagerState = rememberPagerState(
        initialPage = baseCenter + activeIdx,
        pageCount = { wheelCount },
    )

    LaunchedEffect(activeIdx, count) {
        if (count <= 1) return@LaunchedEffect
        val curMod = Math.floorMod(pagerState.currentPage, count)
        if (curMod != activeIdx && !pagerState.isScrollInProgress) {
            var delta = activeIdx - curMod
            if (delta > count / 2) delta -= count
            if (delta < -count / 2) delta += count
            pagerState.animateScrollToPage((pagerState.currentPage + delta).coerceIn(0, wheelCount - 1))
        }
    }

    LaunchedEffect(pagerState, devices) {
        if (count <= 1) return@LaunchedEffect
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .drop(1)
            .collect { settled ->
                val picked = devices[Math.floorMod(settled, count)]
                if (picked.name != latestActiveName) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    latestOnPick(picked.name)
                }
            }
    }

    Surface(
        shape = RoundedCornerShape(13.dp),
        color = DrumTrackBg,
        border = BorderStroke(1.dp, DrumTrackBorder),
        modifier = modifier,
    ) {
        val notchColor = DrumNotchColor
        Box(modifier = Modifier.fillMaxSize()) {
            // Subtle knurl notches on left & right inner edges
            Canvas(modifier = Modifier.fillMaxSize()) {
                val step = 4.dp.toPx()
                val pad = 7.dp.toPx()
                val tickW = 2.5.dp.toPx()
                var y = pad
                while (y < size.height - pad) {
                    drawLine(notchColor, Offset(1.5.dp.toPx(), y), Offset(1.5.dp.toPx() + tickW, y), strokeWidth = 1.dp.toPx())
                    drawLine(notchColor, Offset(size.width - 1.5.dp.toPx() - tickW, y), Offset(size.width - 1.5.dp.toPx(), y), strokeWidth = 1.dp.toPx())
                    y += step
                }
            }

            // Center elevated white reading window
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = CardBg,
                border = BorderStroke(1.dp, LineColor),
                shadowElevation = 1.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .height(25.dp),
            ) {}

            // Vertical 3D pager
            VerticalPager(
                state = pagerState,
                contentPadding = PaddingValues(vertical = 20.dp),
                pageSpacing = 0.dp,
                beyondViewportPageCount = 2,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val dev = devices[Math.floorMod(page, count)]
                val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                val absOff = pageOffset.absoluteValue.coerceIn(0f, 1.5f)
                val rotX = (pageOffset * 38f).coerceIn(-62f, 62f)
                val scale = (1f - 0.16f * absOff).coerceAtLeast(0.76f)
                val alpha = (1f - 0.58f * absOff).coerceAtLeast(0.12f)
                val isCenter = absOff < 0.35f
                val opt = XFoldExitOption.fromMihomoTargetOrNull(dev.now)
                val dotColor = if (opt != null) Color(opt.accentHex) else MutedColor

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            rotationX = rotX
                            scaleX = scale
                            scaleY = scale
                            this.alpha = alpha
                            cameraDistance = 12f * density
                        }
                        .clickable(enabled = count > 1 && page != pagerState.currentPage) {
                            scope.launch { pagerState.animateScrollToPage(page) }
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Box(modifier = Modifier.size(5.5.dp).clip(CircleShape).background(dotColor))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = ProxyNetworkSnapshot.friendlyDeviceName(dev.name),
                        fontSize = 12.5.sp,
                        fontWeight = if (isCenter) FontWeight.Bold else FontWeight.Medium,
                        color = InkColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Top & bottom recessed fade overlays
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(18.dp)
                    .background(Brush.verticalGradient(listOf(DrumTrackBg.copy(alpha = 0.94f), Color.Transparent))),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(18.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, DrumTrackBg.copy(alpha = 0.94f)))),
            )
        }
    }
}

@Composable
private fun IosExitSegmentedSlider(
    snap: ProxyNetworkSnapshot,
    activeOption: XFoldExitOption?,
    supportedTargets: Set<String>,
    liveDelays: Map<String, Int>,
    enabled: Boolean,
    onSelect: (XFoldExitOption) -> Unit,
) {
    val options = XFoldExitOption.entries
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val targetIdx = activeOption?.ordinal?.toFloat() ?: -1f

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(targetIdx.coerceAtLeast(0f)) }

    val animatedFraction by animateFloatAsState(
        targetValue = if (isDragging) dragFraction else targetIdx.coerceAtLeast(0f),
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "ios_exit_thumb",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isDragging) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 500f),
        label = "ios_exit_scale",
    )

    val padDp = 4.dp
    Surface(
        shape = RoundedCornerShape(15.dp),
        color = SoftPanelBg,
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padDp)
                .pointerInput(enabled, supportedTargets, activeOption) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        val segW = size.width / options.size.toFloat()
                        val idx = (offset.x / segW).toInt().coerceIn(0, options.lastIndex)
                        val picked = options[idx]
                        if (supportedTargets.isEmpty() || picked.mihomoTarget in supportedTargets) {
                            if (picked != activeOption) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(picked)
                            }
                        }
                    }
                }
                .pointerInput(enabled, supportedTargets, activeOption) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val segW = size.width / options.size.toFloat()
                            dragFraction = ((offset.x / segW) - 0.5f).coerceIn(0f, options.lastIndex.toFloat())
                            isDragging = true
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val segW = size.width / options.size.toFloat()
                            dragFraction = ((change.position.x / segW) - 0.5f).coerceIn(0f, options.lastIndex.toFloat())
                        },
                        onDragEnd = {
                            isDragging = false
                            val idx = kotlin.math.round(dragFraction).toInt().coerceIn(0, options.lastIndex)
                            val picked = options[idx]
                            if (supportedTargets.isEmpty() || picked.mihomoTarget in supportedTargets) {
                                if (picked != activeOption) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(picked)
                                }
                            }
                        },
                        onDragCancel = { isDragging = false },
                    )
                },
        ) {
            val segWidthDp = maxWidth / options.size
            val showThumb = isDragging || activeOption != null
            val nearestIdx = kotlin.math.round(animatedFraction).toInt().coerceIn(0, options.lastIndex)

            // Subtle dividers between inactive segments
            Row(modifier = Modifier.fillMaxSize()) {
                for (i in 0 until options.lastIndex) {
                    Spacer(Modifier.weight(1f))
                    val hide = showThumb && (nearestIdx == i || nearestIdx == i + 1)
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight(0.46f)
                            .align(Alignment.CenterVertically)
                            .background(if (hide) Color.Transparent else LineColor),
                    )
                }
                Spacer(Modifier.weight(1f))
            }

            // Classic white sliding thumb
            if (showThumb) {
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = CardBg,
                    shadowElevation = 2.5.dp,
                    modifier = Modifier
                        .width(segWidthDp)
                        .fillMaxHeight()
                        .offset(x = segWidthDp * animatedFraction)
                        .graphicsLayer {
                            scaleX = thumbScale
                            scaleY = thumbScale
                        },
                ) {}
            }

            // Segment labels (no left/right arrows)
            Row(modifier = Modifier.fillMaxSize()) {
                options.forEachIndexed { idx, opt ->
                    val available = supportedTargets.isEmpty() || opt.mihomoTarget in supportedTargets
                    val isNear = showThumb && nearestIdx == idx
                    val leaf = snap.resolveLeaf(opt.mihomoTarget)
                    val delay = liveDelays[leaf.leafName] ?: leaf.delayMs
                    val msText = when {
                        !available -> "不可用"
                        delay != null && delay > 0 -> "${delay}ms"
                        leaf.alive == false -> "离线"
                        else -> "—"
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .graphicsLayer { alpha = if (available) 1f else 0.35f },
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (isNear) 6.dp else 5.dp)
                                .clip(CircleShape)
                                .background(Color(opt.accentHex).copy(alpha = if (isNear) 1f else 0.42f)),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = opt.shortLabel,
                            fontSize = 12.sp,
                            fontWeight = if (isNear) FontWeight.Bold else FontWeight.Medium,
                            color = if (isNear) InkColor else MutedColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = msText,
                            fontSize = 10.sp,
                            color = MutedColor.copy(alpha = if (isNear) 0.85f else 0.6f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
    // Keep density referenced cleanly if future pixel math is added
    @Suppress("UNUSED_EXPRESSION")
    density
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceRoutingCard(
    group: ProxyGroupInfo,
    snap: ProxyNetworkSnapshot,
    liveDelays: Map<String, Int>,
    busyAction: String?,
    onSelectMember: (String) -> Unit,
) {
    val leaf = snap.resolveLeaf(group.now)
    val delay = liveDelays[leaf.leafName] ?: leaf.delayMs
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = ProxyNetworkSnapshot.friendlyDeviceName(group.name),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (delay != null && delay > 0) {
                        DelayPill(delayMs = delay)
                    }
                    Surface(shape = RoundedCornerShape(6.dp), color = NavySoft) {
                        Text(
                            text = ProxyNetworkSnapshot.friendlyExitChip(group.now),
                            fontSize = 11.sp,
                            color = NavyAccent,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                group.all.forEach { member ->
                    val selected = member == group.now
                    val isBusy = busyAction == "${group.name}:$member"
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) NavyAccent else SoftPanelBg,
                        border = BorderStroke(1.dp, if (selected) NavyAccent else LineColor),
                        modifier = Modifier.clickable(enabled = busyAction == null && !selected) {
                            onSelectMember(member)
                        },
                    ) {
                        Text(
                            text = if (isBusy) "切换中…" else ProxyNetworkSnapshot.friendlyExitChip(member),
                            color = if (selected) OnAccentColor else InkColor,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxyGroupsTab(
    snap: ProxyNetworkSnapshot,
    liveDelays: Map<String, Int>,
    busyAction: String?,
    onSelectMember: (String, String) -> Unit,
    onTestGroupDelay: (String) -> Unit,
    onTestNodeDelay: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primaryGroups = remember(snap) { snap.primaryRoutingGroups() }
    val advancedGroups = remember(snap) { snap.advancedRoutingGroups() }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(primaryGroups, key = { it.name }) { group ->
            val displayMembers = remember(snap, group) {
                if (group.isSelectable) group.all.distinct()
                else snap.resolveLeafMembers(group.name)
            }
            ProxyGroupCard(
                group = group,
                displayMembers = displayMembers,
                snap = snap,
                liveDelays = liveDelays,
                busyAction = busyAction,
                isOpen = expanded[group.name] ?: (group.name == "🚀 节点选择"),
                onToggleOpen = { expanded[group.name] = !(expanded[group.name] ?: (group.name == "🚀 节点选择")) },
                onSelectMember = onSelectMember,
                onTestGroupDelay = onTestGroupDelay,
                onTestNodeDelay = onTestNodeDelay,
            )
        }

        if (advancedGroups.isNotEmpty()) {
            item(key = "advanced_toggle") {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SoftPanelBg,
                    border = BorderStroke(1.dp, LineColor),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { showAdvanced = !showAdvanced },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "高级 / 内部策略组（${advancedGroups.size}）",
                            fontSize = 12.5.sp,
                            color = MutedColor,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(
                            imageVector = if (showAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MutedColor,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            if (showAdvanced) {
                items(advancedGroups, key = { "adv:${it.name}" }) { group ->
                    ProxyGroupCard(
                        group = group,
                        displayMembers = group.all.distinct(),
                        snap = snap,
                        liveDelays = liveDelays,
                        busyAction = busyAction,
                        isOpen = expanded[group.name] == true,
                        onToggleOpen = { expanded[group.name] = expanded[group.name] != true },
                        onSelectMember = onSelectMember,
                        onTestGroupDelay = onTestGroupDelay,
                        onTestNodeDelay = onTestNodeDelay,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProxyGroupCard(
    group: ProxyGroupInfo,
    displayMembers: List<String>,
    snap: ProxyNetworkSnapshot,
    liveDelays: Map<String, Int>,
    busyAction: String?,
    isOpen: Boolean,
    onToggleOpen: () -> Unit,
    onSelectMember: (String, String) -> Unit,
    onTestGroupDelay: (String) -> Unit,
    onTestNodeDelay: (String) -> Unit,
) {
    val leaf = snap.resolveLeaf(group.now)
    val groupDelay = liveDelays[leaf.leafName] ?: leaf.delayMs
    val testingThis = busyAction == "delay:${group.name}"

    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleOpen),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = group.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = InkColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(shape = RoundedCornerShape(5.dp), color = SoftPanelBg) {
                            Text(
                                text = when (group.type) {
                                    "Selector" -> "手动"
                                    "URLTest" -> "测速优选"
                                    "Fallback" -> "容灾"
                                    else -> group.type
                                },
                                fontSize = 10.sp,
                                color = MutedColor,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    val chainText = if (leaf.leafName.isNotBlank() && leaf.leafName != group.now) {
                        "${ProxyNetworkSnapshot.shortNodeName(leaf.leafName)}（${group.now}）"
                    } else {
                        group.now.ifBlank { "—" }
                    }
                    Text(
                        text = chainText,
                        fontSize = 11.5.sp,
                        color = MutedColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (groupDelay != null && groupDelay > 0) {
                    DelayPill(delayMs = groupDelay)
                }

                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = NavySoft,
                    modifier = Modifier.clickable(enabled = busyAction == null) { onTestGroupDelay(group.name) },
                ) {
                    Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                        if (testingThis) {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = NavyAccent)
                        } else {
                            Text("测速", fontSize = 11.sp, color = NavyAccent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Icon(
                    imageVector = if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MutedColor,
                    modifier = Modifier.size(18.dp),
                )
            }

            if (isOpen && displayMembers.isNotEmpty()) {
                HorizontalDivider(color = LineColor)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    displayMembers.forEach { member ->
                        val selected = member == group.now || (!group.isSelectable && member == leaf.leafName)
                        val memberLeaf = snap.resolveLeaf(member)
                        val memberDelay = liveDelays[member] ?: liveDelays[memberLeaf.leafName] ?: memberLeaf.delayMs
                        val isLeafNode = snap.nodeByName(member) != null
                        val isTestingNode = busyAction == "node:$member"
                        val canSelectDirect = group.isSelectable && member in group.all
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) NavySoft else PaperBg,
                            border = BorderStroke(1.dp, if (selected) NavyAccent.copy(alpha = 0.5f) else LineColor),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = busyAction == null && canSelectDirect && !selected) {
                                    onSelectMember(group.name, member)
                                },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    selected -> NavyAccent
                                                    memberLeaf.alive == false -> VermilionMark
                                                    else -> LineColor
                                                },
                                            ),
                                    )
                                    Text(
                                        text = member,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) NavyAccent else InkColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isTestingNode) {
                                    CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = NavyAccent)
                                } else if (memberDelay != null && memberDelay > 0) {
                                    DelayPill(
                                        delayMs = memberDelay,
                                        onClick = if (isLeafNode && busyAction == null) ({ onTestNodeDelay(member) }) else null,
                                    )
                                } else if (isLeafNode) {
                                    Text(
                                        text = "测速",
                                        fontSize = 11.sp,
                                        color = MutedColor,
                                        modifier = Modifier
                                            .clickable(enabled = busyAction == null) { onTestNodeDelay(member) }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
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

@Composable
private fun ProxyTrafficTab(
    snap: ProxyNetworkSnapshot,
    busyAction: String?,
    onCloseConnection: (String) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var ruleQuery by rememberSaveable { mutableStateOf("") }
    var showRules by rememberSaveable { mutableStateOf(false) }

    val filteredRules = remember(snap.rules, ruleQuery) {
        val q = ruleQuery.trim()
        if (q.isEmpty()) snap.rules.take(40)
        else snap.rules.filter {
            it.payload.contains(q, ignoreCase = true) ||
                it.proxy.contains(q, ignoreCase = true) ||
                it.type.contains(q, ignoreCase = true)
        }.take(60)
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 3 KPI summary cards
        item(key = "traffic_kpi") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TrafficKpiBox("活跃连接", "${snap.connections.total}", NavyAccent, Modifier.weight(1f))
                TrafficKpiBox("累计上传", ProxyNetworkSnapshot.formatBytes(snap.connections.uploadTotal), OkGreen, Modifier.weight(1f))
                TrafficKpiBox("累计下载", ProxyNetworkSnapshot.formatBytes(snap.connections.downloadTotal), InkColor, Modifier.weight(1f))
            }
        }

        // Gateway technical strip
        item(key = "gw_meta") {
            val gw = snap.gateway
            Card(
                colors = CardDefaults.cardColors(containerColor = CardBg),
                border = BorderStroke(1.dp, LineColor),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = buildList {
                            if (gw.version.isNotBlank()) add("Mihomo ${gw.version}")
                            if (gw.tunEnabled) add("TUN ${gw.tunDevice.ifBlank { "on" }}/${gw.tunStack.ifBlank { "mixed" }}")
                            if (gw.mixedPort > 0) add(":${gw.mixedPort}")
                        }.joinToString(" · ").ifBlank { "Mihomo 旁路网关" },
                        fontSize = 11.5.sp,
                        color = MutedColor,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "刷新",
                        fontSize = 11.5.sp,
                        color = NavyAccent,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onRefresh() }.padding(horizontal = 4.dp),
                    )
                }
            }
        }

        // Per-device sources
        if (snap.connections.sources.isNotEmpty()) {
            item(key = "sources_hdr") {
                Text("活跃设备流量（${snap.connections.sources.size}）", fontSize = 12.sp, color = MutedColor, fontWeight = FontWeight.Medium)
            }
            items(snap.connections.sources.take(10), key = { "src:${it.ip}" }) { src ->
                SourceStatRow(src)
            }
        }

        // Recent connections
        if (snap.connections.recent.isNotEmpty()) {
            item(key = "recent_hdr") {
                Text("最近连接（前 ${snap.connections.recent.take(25).size} 条）", fontSize = 12.sp, color = MutedColor, fontWeight = FontWeight.Medium)
            }
            items(snap.connections.recent.take(25), key = { "conn:${it.id}" }) { conn ->
                RecentConnRow(
                    conn = conn,
                    closing = busyAction == "close:${conn.id}",
                    onClose = { onCloseConnection(conn.id) },
                )
            }
        }

        // Collapsible rules section
        item(key = "rules_toggle") {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardBg),
                border = BorderStroke(1.dp, LineColor),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { showRules = !showRules },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("分流规则清单（共 ${snap.rules.size} 条）", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = InkColor)
                        Icon(
                            imageVector = if (showRules) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MutedColor,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (showRules) {
                        OutlinedTextField(
                            value = ruleQuery,
                            onValueChange = { ruleQuery = it },
                            placeholder = { Text("筛选规则（如 Phone / 192.0.2.11 / openai）", fontSize = 12.sp) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(17.dp)) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = NavyAccent,
                                unfocusedBorderColor = LineColor,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        filteredRules.forEach { rule ->
                            RuleCompactRow(rule)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrafficKpiBox(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 10.5.sp, color = MutedColor, maxLines = 1)
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun SourceStatRow(src: ProxySourceStat) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = ProxyNetworkSnapshot.friendlySourceLabel(src.ip),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkColor,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${src.count} 连 · ↑${ProxyNetworkSnapshot.formatBytes(src.up)} ↓${ProxyNetworkSnapshot.formatBytes(src.down)}",
                    fontSize = 11.sp,
                    color = MutedColor,
                    maxLines = 1,
                )
            }
            if (src.topChain.isNotBlank()) {
                Text(
                    text = src.topChain,
                    fontSize = 11.sp,
                    color = NavyAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun RecentConnRow(
    conn: ProxyRecentConnection,
    closing: Boolean,
    onClose: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (conn.port.isNotBlank()) "${conn.host}:${conn.port}" else conn.host.ifBlank { "—" },
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${ProxyNetworkSnapshot.friendlySourceLabel(conn.source)} · ${conn.chain}",
                    fontSize = 11.sp,
                    color = NavyAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${conn.rule} · ↑${ProxyNetworkSnapshot.formatBytes(conn.up)} ↓${ProxyNetworkSnapshot.formatBytes(conn.down)}",
                    fontSize = 10.5.sp,
                    color = MutedColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onClose,
                enabled = !closing && conn.id.isNotBlank(),
                modifier = Modifier.size(28.dp),
            ) {
                if (closing) {
                    CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = VermilionMark)
                } else {
                    Icon(Icons.Default.Close, contentDescription = "断开连接", tint = MutedColor, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun RuleCompactRow(rule: ProxyRuleInfo) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(PaperBg, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "${rule.type}${if (rule.payload.isNotBlank()) " · ${rule.payload}" else ""}",
            fontSize = 11.sp,
            color = InkColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Surface(shape = RoundedCornerShape(5.dp), color = NavySoft) {
            Text(
                text = ProxyNetworkSnapshot.friendlyExitChip(rule.proxy),
                fontSize = 10.5.sp,
                color = NavyAccent,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DelayPill(delayMs: Int, onClick: (() -> Unit)? = null) {
    val (bg, fg) = when {
        delayMs <= 260 -> OkGreenSoft to OkGreen
        delayMs <= 550 -> ProxyAmberSoft to ProxyAmberWarn
        else -> VermilionSoft to VermilionMark
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    ) {
        Text(
            text = "${delayMs}ms",
            fontSize = 10.5.sp,
            color = fg,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            maxLines = 1,
            softWrap = false,
        )
    }
}
