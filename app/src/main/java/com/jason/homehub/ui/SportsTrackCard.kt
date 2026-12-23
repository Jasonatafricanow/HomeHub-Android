package com.jason.homehub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.band.SportsTrackSyncSnapshot

@Composable
fun SportsTrackSyncCard(
    snapshot: SportsTrackSyncSnapshot,
    hasCredentials: Boolean,
    onPickFiles: () -> Unit,
    onBindFolder: () -> Unit,
    onSyncFolderNow: () -> Unit,
) {
    val dotColor = when {
        snapshot.syncing -> NavyAccent
        snapshot.lastError.isNotBlank() -> VermilionMark
        snapshot.folderBound || snapshot.uploadedTotal > 0 -> OkGreen
        else -> MutedColor
    }
    val folderSummary = if (snapshot.folderBound) {
        "自动目录：${snapshot.folderLabel.ifBlank { "已绑定" }}"
    } else {
        "未绑定自动目录（支持 Gadgetbridge / 佳明导出文件夹）"
    }
    val metaParts = buildList {
        if (snapshot.lastSyncLabel.isNotBlank()) add("上次 ${snapshot.lastSyncLabel}")
        if (snapshot.uploadedTotal > 0) add("累计合拢 ${snapshot.uploadedTotal} 份")
    }
    val detailLine = when {
        snapshot.lastError.isNotBlank() -> snapshot.lastError
        snapshot.lastStatus.isNotBlank() && metaParts.isNotEmpty() ->
            "${snapshot.lastStatus} · ${metaParts.joinToString(" · ")}"
        snapshot.lastStatus.isNotBlank() -> snapshot.lastStatus
        metaParts.isNotEmpty() -> metaParts.joinToString(" · ")
        else -> "佳明 .FIT/.GPX 与小米手环 11 自动去重合并：一路入 NAS 主库，一路推 Google Health Connect"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (snapshot.folderBound || snapshot.uploadedTotal > 0) NavySoft else SoftPanelBg,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.DirectionsRun,
                            contentDescription = null,
                            tint = if (snapshot.folderBound || snapshot.uploadedTotal > 0) NavyAccent else MutedColor,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                        Text(
                            "进阶运动合拢（.FIT / .GPX）",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = InkColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        folderSummary,
                        fontSize = 11.5.sp,
                        color = if (snapshot.folderBound) OkGreen else MutedColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        detailLine,
                        fontSize = 11.5.sp,
                        color = if (snapshot.lastError.isNotBlank()) VermilionMark else MutedColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (snapshot.folderBound) {
                    Button(
                        onClick = onSyncFolderNow,
                        enabled = hasCredentials && !snapshot.syncing,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        if (snapshot.syncing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = OnAccentColor)
                        } else {
                            Text("合拢并同步", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                    OutlinedButton(
                        onClick = onPickFiles,
                        enabled = hasCredentials && !snapshot.syncing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("导入文件", fontSize = 12.sp, color = NavyAccent, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onBindFolder,
                        enabled = !snapshot.syncing,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("换目录", fontSize = 12.sp, color = MutedColor, maxLines = 1, softWrap = false)
                    }
                } else {
                    Button(
                        onClick = onPickFiles,
                        enabled = hasCredentials && !snapshot.syncing,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        if (snapshot.syncing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = OnAccentColor)
                        } else {
                            Text("导入 .FIT/.GPX", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                    OutlinedButton(
                        onClick = onBindFolder,
                        enabled = !snapshot.syncing,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("绑定自动目录", fontSize = 12.sp, color = NavyAccent, maxLines = 1, softWrap = false)
                    }
                }
            }

            Text(
                "也支持在文件管理器或 Gadgetbridge 里选中 .FIT/.GPX 直接「分享 → 中枢」自动合拢。",
                fontSize = 10.5.sp,
                color = MutedColor,
            )
        }
    }
}
