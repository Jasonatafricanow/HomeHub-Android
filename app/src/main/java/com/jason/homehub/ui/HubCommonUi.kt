package com.jason.homehub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Lightweight top offline / sync-error banner shared across native tabs.
 */
@Composable
fun HubOfflineBanner(
    message: String,
    busy: Boolean = false,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = VermilionSoft,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.38f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = null,
                tint = VermilionMark,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = message,
                color = VermilionMark,
                fontSize = 12.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (onRetry != null) {
                OutlinedButton(
                    onClick = onRetry,
                    enabled = !busy,
                    border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 40.dp),
                ) {
                    Text(
                        text = if (busy) "重试中" else "重试",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VermilionMark,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * Unified native empty / loading / offline-retry state card.
 */
@Composable
fun HubEmptyOrErrorState(
    title: String,
    subtitle: String = "",
    isLoading: Boolean = false,
    errorMsg: String? = null,
    retryLabel: String = "立即重试",
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = CardBg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, if (!errorMsg.isNullOrBlank()) VermilionMark.copy(alpha = 0.35f) else LineColor),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = NavyAccent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(26.dp),
                    )
                } else if (!errorMsg.isNullOrBlank()) {
                    Icon(
                        imageVector = Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = VermilionMark,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Text(
                    text = if (!errorMsg.isNullOrBlank()) "暂时连不上中枢" else title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (!errorMsg.isNullOrBlank()) VermilionMark else InkColor,
                    textAlign = TextAlign.Center,
                )
                val body = errorMsg?.takeIf { it.isNotBlank() } ?: subtitle
                if (body.isNotBlank()) {
                    Text(
                        text = body,
                        fontSize = 12.5.sp,
                        color = MutedColor,
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp,
                    )
                }
                if (!isLoading && onRetry != null) {
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NavyAccent,
                            contentColor = OnAccentColor,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = " $retryLabel",
                            fontSize = 13.sp,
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
