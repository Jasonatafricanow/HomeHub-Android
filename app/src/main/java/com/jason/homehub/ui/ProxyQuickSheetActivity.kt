package com.jason.homehub.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.MainActivity
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.ProxyNetworkSnapshot
import com.jason.homehub.data.XFoldExitOption
import com.jason.homehub.widget.HubWidgetCoordinator
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Lightweight transparent floating popup launched by tapping the center card of the 2x2 Proxy desktop widget.
 * Reuses [ProxyHeroControlCard] directly for true 3D vertical combination-lock scrolling and true iOS horizontal
 * spring-drag sliding without opening the full app. Auto-dismisses briefly after switching an exit.
 */
class ProxyQuickSheetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = HubPrefs(this)
        val client = HubGatewayClient(this, prefs)

        setContent {
            HomeHubTheme(themeMode = HubThemeMode.fromPref(prefs.themeMode), syncSystemBars = false) {
                ProxyQuickSheetContent(
                    prefs = prefs,
                    client = client,
                    onToast = { msg -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() },
                    onOpenFullProxy = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                putExtra(HubWidgetCoordinator.EXTRA_OPEN_TAB, "proxy")
                            },
                        )
                        finish()
                    },
                    onDismiss = { finish() },
                )
            }
        }
        window.setLayout(
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
        )
        window.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT),
        )
    }
}

@Composable
private fun ProxyQuickSheetContent(
    prefs: HubPrefs,
    client: HubGatewayClient,
    onToast: (String) -> Unit,
    onOpenFullProxy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var snap by remember { mutableStateOf(prefs.loadCachedProxyNetwork()) }
    var selectedDeviceName by remember { mutableStateOf(prefs.cachedSelectedProxyDevice) }
    var busy by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    val liveDelays = remember { mutableStateMapOf<String, Int>() }

    LaunchedEffect(Unit) {
        if (prefs.hasCredentials()) {
            client.fetchProxyNetwork().onSuccess { fresh ->
                snap = fresh
                HubWidgetCoordinator.renderAllFromCache(context)
            }
        }
    }

    val currentSnap = snap
    val devices = remember(currentSnap) { currentSnap?.allDeviceGroups(includeInfra = false).orEmpty() }
    val activeDevice = devices.firstOrNull { it.name == selectedDeviceName }
        ?: devices.firstOrNull { it.name == XFoldExitOption.XFOLD_GROUP_NAME }
        ?: devices.firstOrNull()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onDismiss,
            )
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {},
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (currentSnap != null && activeDevice != null) {
                ProxyHeroControlCard(
                    snap = currentSnap,
                    devices = devices,
                    activeDevice = activeDevice,
                    liveDelays = liveDelays,
                    busy = busy,
                    testing = testing,
                    onPickDevice = { name ->
                        selectedDeviceName = name
                        prefs.cachedSelectedProxyDevice = name
                        HubWidgetCoordinator.renderAllFromCache(context)
                    },
                    onSelectExit = { member ->
                        scope.launch {
                            busy = true
                            val beforeSnap = snap
                            client.selectProxyGroup(activeDevice.name, member)
                                .onSuccess {
                                    snap = snap?.let { cur ->
                                        cur.copy(groups = cur.groups.map { g -> if (g.name == activeDevice.name) g.copy(now = member) else g })
                                    }
                                    val closed = client.closeProxyConnectionsForDevice(activeDevice.name, beforeSnap)
                                    client.fetchProxyNetwork().onSuccess { fresh -> snap = fresh }
                                    HubWidgetCoordinator.renderAllFromCache(context)
                                    val devLabel = ProxyNetworkSnapshot.friendlyDeviceName(activeDevice.name)
                                    val exLabel = ProxyNetworkSnapshot.friendlyExitChip(member)
                                    onToast(if (closed > 0) "$devLabel → $exLabel（已断 $closed 条）" else "$devLabel → $exLabel")
                                    delay(360L)
                                    onDismiss()
                                }
                                .onFailure {
                                    onToast(it.message ?: "切换失败")
                                }
                            busy = false
                        }
                    },
                    onTestDelays = {
                        scope.launch {
                            testing = true
                            val groups = listOf("区域A出口", "区域B出口", "区域C出口", "智能")
                            runCatching {
                                coroutineScope { groups.map { g -> async { client.testProxyGroupDelay(g) } }.awaitAll() }
                            }.onSuccess { results ->
                                results.forEach { r -> r.getOrNull()?.forEach { (k, v) -> liveDelays[k] = v } }
                                client.fetchProxyNetwork().onSuccess { fresh -> snap = fresh }
                                HubWidgetCoordinator.renderAllFromCache(context)
                            }
                            testing = false
                        }
                    },
                )
            } else {
                androidx.compose.material3.Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    color = CardBg,
                    modifier = Modifier.fillMaxWidth().clickable { onOpenFullProxy() },
                ) {
                    Text(
                        text = if (prefs.hasCredentials()) "正在同步代理状态…" else "尚未配置中枢网关，点此打开",
                        color = MutedColor,
                        fontSize = 13.5.sp,
                        modifier = Modifier.padding(18.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "点空白处关闭",
                    fontSize = 11.5.sp,
                    color = Color.White.copy(alpha = 0.85f),
                )
                Text(
                    text = "打开完整代理页",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.clickable { onOpenFullProxy() }.padding(vertical = 4.dp),
                )
            }
        }
    }
}
