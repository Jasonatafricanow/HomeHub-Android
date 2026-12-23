package com.jason.homehub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.band.BandBridgeSnapshot
import com.jason.homehub.data.BandMacFormat
import com.jason.homehub.data.HubPrefs
import dev.miband11.bridge.MiWearCrypto
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BandBluetoothBridgeCard(
    snapshot: BandBridgeSnapshot,
    bridgeEnabled: Boolean,
    notifForwardEnabled: Boolean,
    bandMac: String,
    hasAuthKey: Boolean,
    hasCredentials: Boolean,
    onToggleBridge: (Boolean) -> Unit,
    onRunProbe: () -> Unit,
    onSyncBandNow: () -> Unit,
    onOpenConfig: () -> Unit,
) {
    val dotColor = when {
        snapshot.connected -> OkGreen
        snapshot.lastError.isNotBlank() -> VermilionMark
        snapshot.serviceRunning || snapshot.probing -> NavyAccent
        else -> MutedColor
    }

    val summaryLine = buildList {
        add(snapshot.phase.ifBlank { if (bridgeEnabled) "运行中" else "未开启" })
        snapshot.batteryLevel?.takeIf { it in 0..100 }?.let { add("电量 $it%") }
        if (snapshot.drivingActive) add("驾车中")
        if (snapshot.workoutGpsActive) add("GPS协同中") else if (snapshot.workoutPaused) add("运动暂停(GPS已关)")
        if (snapshot.homeStatusLabel.isNotBlank()) add(snapshot.homeStatusLabel)
        if (snapshot.cdmAssociated) add("CDM保活")
        if (notifForwardEnabled && snapshot.notifListenerAuthorized) add("通知转发")
    }.joinToString(" · ")

    val detailLine = buildList {
        if (bandMac.isNotBlank()) add(bandMac)
        if (snapshot.rpkForwardedCount > 0) add("RPK ${snapshot.rpkForwardedCount}")
        if (snapshot.rawBinUploadedCount > 0) add("已传 ${snapshot.rawBinUploadedCount}")
        if (snapshot.localVaultCount > 0) add("本地留存 ${snapshot.localVaultCount}")
        if (snapshot.localPendingBinCount > 0) add("待补传 ${snapshot.localPendingBinCount}")
        if (snapshot.workoutGpsFixes > 0) add("GPS ${snapshot.workoutGpsFixes}点")
        if (snapshot.notifForwardedCount > 0) add("通知 ${snapshot.notifForwardedCount}")
        if (snapshot.pendingOfflineCount > 0) add("离线指令 ${snapshot.pendingOfflineCount}")
        if (snapshot.lastHeartbeatAtMs > 0L) {
            val hhmm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(snapshot.lastHeartbeatAtMs))
            add("心跳 $hhmm")
        }
    }.joinToString(" · ").ifBlank {
        if (hasAuthKey) {
            "支持 SPPv2 探针测试、connectedDevice 前台保活与 rpk/raw-bin/heartbeat/通知透传"
        } else {
            "先点「参数与保活」填入 MAC 与现有 16 字节 AuthKey（无需重置手环）"
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (snapshot.connected || bridgeEnabled) NavySoft else SoftPanelBg,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (snapshot.connected) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                            contentDescription = null,
                            tint = if (snapshot.connected) OkGreen else if (bridgeEnabled) NavyAccent else MutedColor,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                        Text(
                            "小米手环 11 蓝牙桥",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = InkColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        summaryLine,
                        fontSize = 11.5.sp,
                        color = if (snapshot.connected) OkGreen else MutedColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        detailLine,
                        fontSize = 11.5.sp,
                        color = MutedColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = bridgeEnabled,
                    onCheckedChange = onToggleBridge,
                    enabled = !snapshot.probing,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = OnAccentColor,
                        checkedTrackColor = NavyAccent,
                    ),
                )
            }

            if (snapshot.lastError.isNotBlank()) {
                Text(
                    snapshot.lastError,
                    fontSize = 11.5.sp,
                    color = VermilionMark,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (snapshot.lastSyncFeedback.isNotBlank()) {
                Text(
                    snapshot.lastSyncFeedback,
                    fontSize = 11.5.sp,
                    color = OkGreen,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (snapshot.probeLog.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SoftPanelBg,
                    border = BorderStroke(1.dp, LineColor),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = snapshot.probeLog.lines().takeLast(5).joinToString("\n"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        color = InkColor,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (snapshot.connected) {
                    Button(
                        onClick = onSyncBandNow,
                        enabled = hasCredentials && !snapshot.rawBinSyncing,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        if (snapshot.rawBinSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = OnAccentColor,
                            )
                        } else {
                            Text("同步原始数据", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                } else {
                    Button(
                        onClick = onRunProbe,
                        enabled = !snapshot.probing && !bridgeEnabled,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        if (snapshot.probing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = OnAccentColor,
                            )
                        } else {
                            Text("蓝牙探针测试", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
                OutlinedButton(
                    onClick = onOpenConfig,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text(
                        if (hasAuthKey && bandMac.isNotBlank()) "参数与保活" else "配置手环",
                        fontSize = 12.sp,
                        color = NavyAccent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (!hasCredentials && bridgeEnabled) {
                    Text("缺网关令牌", fontSize = 11.sp, color = VermilionMark)
                }
            }
        }
    }
}

@Composable
fun BandBridgeConfigDialog(
    prefs: HubPrefs,
    bondedDevices: List<Pair<String, String>>,
    cdmAssociated: Boolean,
    notifListenerAuthorized: Boolean,
    locationAuthorized: Boolean,
    connected: Boolean,
    onRequestCdmAssociate: (String) -> Unit,
    onRequestLocationPermission: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onSendTestNotification: () -> Unit,
    onDismiss: () -> Unit,
    onSaved: (String, String, Boolean) -> Unit,
) {
    var mac by remember { mutableStateOf(prefs.bandMac) }
    var authKey by remember { mutableStateOf(prefs.bandAuthKeyHex) }
    var notifEnabled by remember { mutableStateOf(prefs.bandNotifForwardEnabled) }
    var notifAllApps by remember { mutableStateOf(prefs.bandNotifForwardAllApps) }
    var carBtMac by remember { mutableStateOf(prefs.carBtMac) }
    var carBtName by remember { mutableStateOf(prefs.carBtName) }
    var errMsg by remember { mutableStateOf<String?>(null) }

    val parsedKeyPreview = remember(authKey) {
        runCatching { MiWearCrypto.redactAuthKey(MiWearCrypto.parseAuthKey(authKey)) }.getOrNull()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("小米手环 11 蓝牙桥参数", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SoftPanelBg,
                    border = BorderStroke(1.dp, LineColor),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "安全提示：测试前请先停掉 NAS miband-ble-daemon.service，避免双主站抢占 RFCOMM 通道 5；无需重置或解绑手环，直接填入现有 16 字节 AuthKey。",
                        fontSize = 11.5.sp,
                        color = InkColor,
                        modifier = Modifier.padding(9.dp),
                    )
                }

                if (bondedDevices.isNotEmpty()) {
                    Text("从已配对蓝牙设备快捷选择：", fontSize = 11.5.sp, color = MutedColor)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        bondedDevices.take(6).forEach { (name, addr) ->
                            FilterChip(
                                selected = BandMacFormat.normalize(mac) == addr,
                                onClick = {
                                    mac = addr
                                    errMsg = null
                                },
                                label = {
                                    Text(
                                        "$name (${addr.takeLast(5)})",
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = mac,
                    onValueChange = {
                        mac = it
                        errMsg = null
                    },
                    label = { Text("手环蓝牙 MAC（XX:XX:XX:XX:XX:XX）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = authKey,
                    onValueChange = {
                        authKey = it
                        errMsg = null
                    },
                    label = { Text("16 字节 AuthKey（32 位十六进制，支持 0x 前缀）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (parsedKeyPreview != null) {
                    Text("AuthKey 格式校验通过：$parsedKeyPreview", fontSize = 11.5.sp, color = OkGreen)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (cdmAssociated) "CDM 伴侣设备：已绑定" else "CDM 伴侣设备：未绑定",
                        fontSize = 12.sp,
                        color = if (cdmAssociated) OkGreen else MutedColor,
                    )
                    OutlinedButton(
                        onClick = {
                            val clean = BandMacFormat.normalize(mac)
                            if (clean.isEmpty()) {
                                errMsg = "绑定 CDM 前请先填好有效 MAC 地址"
                            } else {
                                prefs.bandMac = clean
                                onRequestCdmAssociate(clean)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text(
                            if (cdmAssociated) "检查 CDM 保活" else "绑定 CDM 保活",
                            fontSize = 11.5.sp,
                            color = NavyAccent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (locationAuthorized) "运动协同 GPS：已授权" else "运动协同 GPS：未授权",
                            fontSize = 12.sp,
                            color = if (locationAuthorized) OkGreen else MutedColor,
                        )
                        Text(
                            "平时零耗电，仅手环开启户外运动时临时回传手机 GPS",
                            fontSize = 10.5.sp,
                            color = MutedColor,
                        )
                    }
                    if (!locationAuthorized) {
                        OutlinedButton(
                            onClick = onRequestLocationPermission,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text("授权定位", fontSize = 11.5.sp, color = NavyAccent, maxLines = 1, softWrap = false)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("手机通知转发至手环", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = InkColor)
                        Text(
                            if (notifListenerAuthorized) "通知读取权：已开启" else "需授予系统「通知使用权」",
                            fontSize = 11.sp,
                            color = if (notifListenerAuthorized) OkGreen else VermilionMark,
                        )
                    }
                    Switch(
                        checked = notifEnabled,
                        onCheckedChange = {
                            notifEnabled = it
                            prefs.bandNotifForwardEnabled = it
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = OnAccentColor,
                            checkedTrackColor = NavyAccent,
                        ),
                    )
                }

                if (notifEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = !notifAllApps,
                            onClick = {
                                notifAllApps = false
                                prefs.bandNotifForwardAllApps = false
                            },
                            label = { Text("微信/来电/短信/TG", fontSize = 11.sp) },
                        )
                        FilterChip(
                            selected = notifAllApps,
                            onClick = {
                                notifAllApps = true
                                prefs.bandNotifForwardAllApps = true
                            },
                            label = { Text("全部应用", fontSize = 11.sp) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!notifListenerAuthorized) {
                            OutlinedButton(
                                onClick = onOpenNotificationAccess,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("去开启通知使用权", fontSize = 11.5.sp, color = NavyAccent)
                            }
                        }
                        if (connected) {
                            OutlinedButton(
                                onClick = onSendTestNotification,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("发一条测试通知", fontSize = 11.5.sp, color = NavyAccent)
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val carStatus = if (carBtMac.isNotBlank()) {
                        "车载蓝牙：${carBtName.ifBlank { carBtMac.takeLast(5) }}（上车自动记驾驶段，下车记停车点）"
                    } else {
                        "车载蓝牙：未绑定（可选，从下方已配对蓝牙点选爱车）"
                    }
                    Text(
                        carStatus,
                        fontSize = 11.5.sp,
                        color = if (carBtMac.isNotBlank()) OkGreen else MutedColor,
                    )
                    if (bondedDevices.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterChip(
                                selected = carBtMac.isBlank(),
                                onClick = {
                                    carBtMac = ""
                                    carBtName = ""
                                },
                                label = { Text("不绑定车机", fontSize = 10.5.sp) },
                            )
                            bondedDevices.filter { (_, addr) -> addr != BandMacFormat.normalize(mac) }.take(8).forEach { (name, addr) ->
                                FilterChip(
                                    selected = carBtMac == addr,
                                    onClick = {
                                        carBtMac = addr
                                        carBtName = name
                                    },
                                    label = {
                                        Text(
                                            "$name (${addr.takeLast(5)})",
                                            fontSize = 10.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                Text(
                    "OriginOS 5 保活建议：系统设置允许后台高耗电 + 开启自启动 + 最近任务下拉加锁。",
                    fontSize = 11.sp,
                    color = MutedColor,
                )

                if (!errMsg.isNullOrBlank()) {
                    Text(errMsg!!, fontSize = 12.sp, color = VermilionMark)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanMac = BandMacFormat.normalize(mac)
                    if (cleanMac.isEmpty()) {
                        errMsg = "请输入正确的 12 位蓝牙 MAC 地址"
                        return@Button
                    }
                    val parsed = runCatching { MiWearCrypto.parseAuthKey(authKey) }.getOrNull()
                    if (parsed == null) {
                        errMsg = "请输入有效的 32 位十六进制 AuthKey（16 字节）"
                        return@Button
                    }
                    val cleanHex = MiWearCrypto.bytesToHex(parsed)
                    prefs.bandMac = cleanMac
                    prefs.bandAuthKeyHex = cleanHex
                    prefs.bandNotifForwardEnabled = notifEnabled
                    prefs.bandNotifForwardAllApps = notifAllApps
                    prefs.carBtMac = carBtMac
                    prefs.carBtName = carBtName
                    onSaved(cleanMac, cleanHex, notifEnabled)
                },
                colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
