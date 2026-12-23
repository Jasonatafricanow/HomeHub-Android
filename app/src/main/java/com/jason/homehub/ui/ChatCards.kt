package com.jason.homehub.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.jason.homehub.data.ChatAgent
import com.jason.homehub.data.ChatCard
import com.jason.homehub.data.ChatClient
import com.jason.homehub.data.ChatOutgoingImage
import com.jason.homehub.data.ChatSentFile
import com.jason.homehub.data.formatChatTimeHhmm
import com.jason.homehub.data.parseIsoInstantOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.WeakHashMap

internal val ChatCanvasBg: Color @Composable get() = LocalHubColors.current.chatCanvas
internal val ChatMeBubble: Color @Composable get() = LocalHubColors.current.chatMeBubble
internal val ChatMeBorder: Color @Composable get() = LocalHubColors.current.chatMeBorder
internal val ChatCodeBg = Color(0xFF1B212C)
internal val ChatCodeFg = Color(0xFFE5E9F0)

internal data class SecretAskDraft(
    val formOpen: Boolean = false,
    val cardNumber: String = "",
    val cardExp: String = "",
    val cardCvv: String = "",
    val cardHolder: String = "",
    val loginUrl: String = "",
    val loginUser: String = "",
    val loginPass: String = "",
    val labelInput: String = "",
    val ownerInput: String = "self",
    val saveToVault: Boolean = false,
)

internal data class CardExpiryState(
    val hasExpiry: Boolean,
    val expired: Boolean,
    val label: String,
)

internal fun computeCardExpiryRemainingMs(
    expiresAt: String?,
    nowMs: Long = System.currentTimeMillis(),
): Long? {
    val instant = parseIsoInstantOrNull(expiresAt) ?: return null
    return instant.toEpochMilli() - nowMs
}

internal fun formatCardExpiryLabel(remainingMs: Long?): String {
    if (remainingMs == null) return ""
    if (remainingMs <= 0L) return "已过期"
    val totalSec = (remainingMs + 999L) / 1000L
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return when {
        hours > 0L -> String.format(Locale.US, "剩余 %dh%02dm", hours, mins)
        else -> String.format(Locale.US, "剩余 %d:%02d", mins, secs)
    }
}

@Composable
internal fun rememberCardExpiryState(expiresAt: String?): CardExpiryState {
    val targetMs = remember(expiresAt) { parseIsoInstantOrNull(expiresAt)?.toEpochMilli() }
    var nowMs by remember(expiresAt) { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(targetMs) {
        if (targetMs == null) return@LaunchedEffect
        while (true) {
            val cur = System.currentTimeMillis()
            nowMs = cur
            if (cur >= targetMs) break
            delay(1_000L)
        }
    }

    if (targetMs == null) {
        return CardExpiryState(hasExpiry = false, expired = false, label = "")
    }
    val remaining = targetMs - nowMs
    return CardExpiryState(
        hasExpiry = true,
        expired = remaining <= 0L,
        label = formatCardExpiryLabel(remaining),
    )
}

@Composable
internal fun CardExpiryCountdown(
    state: CardExpiryState,
    fallbackText: String = "",
    modifier: Modifier = Modifier,
) {
    val text = if (state.hasExpiry) state.label else fallbackText
    if (text.isBlank()) return
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (state.expired) VermilionSoft else SoftPanelBg,
        modifier = modifier,
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = if (state.expired) FontWeight.Bold else FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            color = if (state.expired) VermilionMark else MutedColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private object SecureWindowGuard {
    private val refCounts = WeakHashMap<Activity, Int>()

    fun acquire(activity: Activity) {
        synchronized(this) {
            val prev = refCounts[activity] ?: 0
            refCounts[activity] = prev + 1
            if (prev == 0) {
                runCatching { activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            }
        }
    }

    fun release(activity: Activity) {
        synchronized(this) {
            val prev = refCounts[activity] ?: 0
            val next = (prev - 1).coerceAtLeast(0)
            if (next == 0) {
                refCounts.remove(activity)
                runCatching { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            } else {
                refCounts[activity] = next
            }
        }
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

/**
 * Compact top-left single-name swipeable agent switcher pill (displays ONLY the active name).
 * Supports horizontal/vertical swipe to step between companions, and tap to open companion selector menu.
 */
@Composable
fun SwipeableAgentPill(
    agentName: String,
    isLive: Boolean,
    canSwitch: Boolean,
    onStep: (Int) -> Unit,
    companions: List<ChatAgent> = emptyList(),
    activeAgentId: String = "",
    onSelectAgent: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var accX by remember { mutableFloatStateOf(0f) }
    var accY by remember { mutableFloatStateOf(0f) }
    var switchedInGesture by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    val showMenuOnClick = companions.isNotEmpty() && onSelectAgent != null

    Box(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = CardBg,
            border = BorderStroke(1.dp, LineColor),
            modifier = Modifier
                .height(34.dp)
                .clip(RoundedCornerShape(999.dp))
                .clickable(enabled = canSwitch || showMenuOnClick) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (showMenuOnClick) {
                        menuExpanded = true
                    } else if (canSwitch) {
                        onStep(1)
                    }
                }
                .pointerInput(canSwitch) {
                    if (!canSwitch) return@pointerInput
                    val threshold = 24.dp.toPx()
                    detectDragGestures(
                        onDragStart = { accX = 0f; accY = 0f; switchedInGesture = false },
                        onDrag = { _, dragAmount ->
                            if (switchedInGesture) return@detectDragGestures
                            accX += dragAmount.x
                            accY += dragAmount.y
                            when {
                                accX < -threshold || accY < -threshold -> {
                                    switchedInGesture = true
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onStep(1)
                                }
                                accX > threshold || accY > threshold -> {
                                    switchedInGesture = true
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onStep(-1)
                                }
                            }
                        },
                    )
                },
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = if (canSwitch || showMenuOnClick) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isLive) OkGreen else MutedColor),
                )
                AnimatedContent(
                    targetState = agentName,
                    transitionSpec = {
                        (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut())
                    },
                    label = "agent_name_roll",
                ) { name ->
                    Text(
                        text = name,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (canSwitch || showMenuOnClick) {
                    Icon(
                        imageVector = Icons.Default.UnfoldMore,
                        contentDescription = "选择或滑动切换伴侣",
                        tint = MutedColor,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }

        if (showMenuOnClick) {
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = CardBg,
            ) {
                companions.forEach { c ->
                    val selected = c.id == activeAgentId
                    val runLabel = when {
                        c.running && c.queued > 0 -> "生成中 · 排队 ${c.queued}"
                        c.running -> "生成中"
                        c.queued > 0 -> "排队 ${c.queued}"
                        c.live -> "待命"
                        else -> "只读"
                    }
                    val modelShort = c.model.substringAfterLast('/').takeIf { it.isNotBlank() }
                    val subtitle = buildList {
                        add(if (c.live) "在线" else "离线")
                        add(runLabel)
                        if (modelShort != null) add(modelShort)
                    }.joinToString(" · ")
                    DropdownMenuItem(
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.widthIn(min = 180.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (c.live) OkGreen else MutedColor),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = c.name,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) NavyAccent else InkColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = subtitle,
                                        fontSize = 11.sp,
                                        color = if (c.running) NavyAccent else MutedColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "当前选中",
                                        tint = NavyAccent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            if (!selected) onSelectAgent?.invoke(c.id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChatStructuredCard(
    card: ChatCard,
    chatClient: ChatClient,
    isLive: Boolean,
    busyCardId: String?,
    secretDrafts: MutableMap<String, SecretAskDraft>,
    onCardAction: (String, String) -> Unit,
    onSecretFulfilled: (cardId: String, label: String, tail: String?, saved: Boolean) -> Unit,
    onOpenTakeoverViewer: (tool: String, url: String?, title: String, takeover: TakeoverOverlayContext?) -> Unit,
    onOpenVault: (requestId: String?) -> Unit,
) {
    when (card) {
        is ChatCard.Errand -> ErrandReceiptCard(card, isLive, busyCardId == card.cardId, onCardAction)
        is ChatCard.Approval -> ApprovalReceiptCard(card, chatClient, isLive, busyCardId == card.cardId, onCardAction)
        is ChatCard.SecretAsk -> SecretAskReceiptCard(card, chatClient, isLive, busyCardId == card.cardId, secretDrafts, onCardAction, onSecretFulfilled, onOpenVault)
        is ChatCard.Takeover -> TakeoverReceiptCard(card, chatClient, isLive, busyCardId == card.cardId, onCardAction, onOpenTakeoverViewer)
        is ChatCard.WorkBenchConfirm -> WorkBenchConfirmCard(card, isLive, busyCardId == card.cardId, onCardAction)
    }
}

@Composable
private fun CardScreenshotPreview(
    screenshotPath: String,
    client: ChatClient,
    contentDescription: String,
) {
    var bmp by remember(screenshotPath) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(screenshotPath) { mutableStateOf(false) }
    var fullscreen by remember(screenshotPath) { mutableStateOf(false) }

    LaunchedEffect(screenshotPath) {
        client.downloadMediaImage(screenshotPath)
            .onSuccess { local ->
                val decoded = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(local.absolutePath) }
                if (decoded != null) bmp = decoded else failed = true
            }
            .onFailure { failed = true }
    }

    val loaded = bmp
    when {
        loaded != null -> {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = SoftPanelBg,
                border = BorderStroke(1.dp, LineColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { fullscreen = true },
            ) {
                Box {
                    Image(
                        bitmap = loaded.asImageBitmap(),
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 170.dp),
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = InkColor.copy(alpha = 0.72f),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                    ) {
                        Text("点图放大", fontSize = 10.sp, color = Color.White, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
            }
        }
        !failed -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(vertical = 4.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.8.dp, color = NavyAccent)
                Text("正在加载遮罩截图…", fontSize = 11.5.sp, color = MutedColor)
            }
        }
    }

    if (fullscreen && loaded != null) {
        FullscreenImageViewerDialog(
            bitmap = loaded,
            title = contentDescription,
            onDismiss = { fullscreen = false },
        )
    }
}

private suspend fun saveBitmapToGallery(context: Context, bitmap: Bitmap, titleHint: String): Result<String> =
    withContext(Dispatchers.IO) {
        runCatching {
            val safeBase = titleHint.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
                .trim('_')
                .take(36)
                .ifBlank { "homehub_img" }
            val filename = "${safeBase}_${System.currentTimeMillis()}.jpg"
            val resolver = context.contentResolver
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/HomeHub")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("无法写入系统相册")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                            error("图片编码失败")
                        }
                    } ?: error("相册输出流不可用")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
            } else {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.cacheDir
                val outFile = File(dir, filename)
                FileOutputStream(outFile).use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) error("图片编码失败")
                }
            }
            "已保存到相册（Pictures/HomeHub）"
        }
    }

private suspend fun shareBitmapViaSystem(context: Context, bitmap: Bitmap, titleHint: String): Result<Unit> =
    withContext(Dispatchers.IO) {
        runCatching {
            val shareDir = File(context.cacheDir, "chat_media").apply { mkdirs() }
            val safeBase = titleHint.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
                .trim('_')
                .take(32)
                .ifBlank { "share_img" }
            val outFile = File(shareDir, "${safeBase}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) error("图片编码失败")
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            withContext(Dispatchers.Main) {
                context.startActivity(Intent.createChooser(intent, "分享图片").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

@Composable
internal fun FullscreenImageViewerDialog(
    bitmap: Bitmap,
    title: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var saving by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
                .onSizeChanged { boxSize = it }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.05f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                        scale = nextScale
                        if (nextScale <= 1.01f) {
                            offset = Offset.Zero
                        } else {
                            val maxX = (boxSize.width * (nextScale - 1f)) / 2f
                            val maxY = (boxSize.height * (nextScale - 1f)) / 2f
                            offset = Offset(
                                x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                            )
                        }
                    }
                },
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = title,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
            )

            // Top bar: title + zoom reset + close (all >=44dp touch targets)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title.ifBlank { "图片预览" },
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                if (scale > 1.05f) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White.copy(alpha = 0.16f),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 44.dp, minHeight = 40.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                scale = 1f
                                offset = Offset.Zero
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                            Text("1×", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "关闭预览", tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }

            // Bottom action bar: Save to Gallery + System Share (>=44dp touch targets)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.White.copy(alpha = 0.14f),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 112.dp, minHeight = 44.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = !saving) {
                            saving = true
                            scope.launch {
                                val res = saveBitmapToGallery(context, bitmap, title)
                                saving = false
                                Toast.makeText(
                                    context,
                                    res.getOrElse { it.message ?: "保存失败" },
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text(
                            text = if (saving) "保存中…" else "保存相册",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.White.copy(alpha = 0.14f),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 112.dp, minHeight = 44.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            scope.launch {
                                shareBitmapViaSystem(context, bitmap, title).onFailure { err ->
                                    Toast.makeText(context, err.message ?: "分享失败", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text(
                            text = "系统分享",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrandReceiptCard(
    card: ChatCard.Errand,
    isLive: Boolean,
    busy: Boolean,
    onCardAction: (String, String) -> Unit,
) {
    var expanded by remember(card.cardId) { mutableStateOf(false) }
    var confirmStop by remember(card.cardId) { mutableStateOf(false) }
    val (statusLabel, dotColor) = when (card.status) {
        "starting" -> "启动中" to OkGreen
        "running" -> "进行中" to OkGreen
        "waiting" -> "等批准" to VermilionMark
        "question" -> "等回复" to VermilionMark
        "blocked" -> "卡住了" to VermilionMark
        "done" -> "已完成" to OkGreen
        "cancelled" -> "已取消" to MutedColor
        "interrupted" -> "已中断" to MutedColor
        "failed" -> "已失败" to VermilionMark
        "stalled" -> "已超时" to VermilionMark
        "limit" -> "已超限" to VermilionMark
        "error" -> "出错" to VermilionMark
        else -> card.status to MutedColor
    }
    val previewLine = (card.summary ?: card.detail ?: if (card.isActive) "正在执行中…" else "").lineSequence().firstOrNull()?.trim().orEmpty()
    val usageText = card.costLine ?: card.usage?.let {
        "${it.calls} 次调用 · ${it.tools} 步 · \$${String.format(Locale.US, "%.3f", it.cost)}"
    }.orEmpty()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CardBg,
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier.fillMaxWidth(0.95f),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                Text(
                    text = "差事 #${card.errandId.ifBlank { "—" }}",
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MutedColor,
                )
                Text(
                    text = statusLabel,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (dotColor == MutedColor) MutedColor else dotColor,
                )
                Spacer(Modifier.weight(1f))
                if (card.isActive && isLive) {
                    OutlinedButton(
                        onClick = { confirmStop = true },
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.5f)),
                        modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 40.dp),
                    ) {
                        Text(if (busy) "停止中" else "停止", fontSize = 11.5.sp, color = VermilionMark)
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MutedColor,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = card.task,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkColor,
                maxLines = if (expanded) 4 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!expanded && previewLine.isNotBlank()) {
                Text(
                    text = previewLine,
                    fontSize = 12.sp,
                    color = MutedColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (expanded) {
                HorizontalDivider(color = LineColor)
                if (!card.detail.isNullOrBlank()) {
                    Text(card.detail, fontSize = 12.5.sp, color = InkColor, lineHeight = 18.sp)
                }
                card.reports.takeLast(6).forEach { r ->
                    val rTime = formatChatTimeHhmm(r.at)
                    val prefix = if (rTime.isNotBlank()) "$rTime [${r.kind}]" else "[${r.kind}]"
                    Text(
                        text = "$prefix ${r.text}",
                        fontSize = 11.5.sp,
                        color = MutedColor,
                        lineHeight = 16.sp,
                    )
                }
                val meta = buildList {
                    if (!card.model.isNullOrBlank()) add(card.model)
                    if (usageText.isNotBlank()) add(usageText)
                }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MutedColor)
                }
            }
        }
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            containerColor = CardBg,
            title = { Text("确认停止差事？", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkColor) },
            text = {
                Text(
                    text = "将中止差事 #${card.errandId.ifBlank { "—" }}（${card.task}），未完成的步骤不会继续执行。",
                    fontSize = 13.sp,
                    color = MutedColor,
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) { Text("继续执行", color = MutedColor) }
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmStop = false
                        onCardAction(card.cardId, "stop")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VermilionMark),
                ) { Text("确认停止", color = OnAccentColor) }
            },
        )
    }
}

@Composable
private fun ApprovalReceiptCard(
    card: ChatCard.Approval,
    chatClient: ChatClient,
    isLive: Boolean,
    busy: Boolean,
    onCardAction: (String, String) -> Unit,
) {
    if (card.status != "pending") {
        val label = when (card.status) {
            "approved" -> "已批准"
            "denied" -> "已拒绝"
            else -> "已过期"
        }
        val tone = when (card.status) {
            "approved" -> OkGreen
            "denied" -> VermilionMark
            else -> MutedColor
        }
        val who = when (card.resolvedBy) {
            "telegram" -> "经 Telegram"
            "web" -> "经控制台"
            else -> ""
        }
        val subj = if (card.approvalKind == "card") {
            "用卡 ${card.label?.let { "「$it」" }.orEmpty()}${card.tail?.let { "••••$it" }.orEmpty()}"
        } else {
            val btn = card.receipt?.button?.takeIf { it.isNotBlank() }?.let { "「$it」" }.orEmpty()
            "付款 $btn ${card.receipt?.total ?: card.receipt?.amount.orEmpty()}".trim()
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = CardBg,
            border = BorderStroke(1.dp, LineColor),
            modifier = Modifier.fillMaxWidth(0.95f),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = tone)
                Text(
                    "${card.host} · $subj",
                    fontSize = 12.sp,
                    color = InkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (who.isNotBlank()) Text(who, fontSize = 11.sp, color = MutedColor)
            }
        }
        return
    }

    val expiry = rememberCardExpiryState(card.expiresAt)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CardBg,
        border = BorderStroke(1.dp, if (expiry.expired) LineColor else VermilionMark.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(0.95f),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.ReceiptLong, contentDescription = null, tint = if (expiry.expired) MutedColor else VermilionMark, modifier = Modifier.size(16.dp))
                Text(
                    text = "${if (card.approvalKind == "card") "用卡批准" else "付款批准"} · ${card.host}",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (expiry.expired) MutedColor else VermilionMark,
                    modifier = Modifier.weight(1f),
                )
                CardExpiryCountdown(state = expiry, fallbackText = "10 分钟内有效")
            }
            if (!card.tail.isNullOrBlank() || !card.label.isNullOrBlank()) {
                val cardMeta = buildList {
                    if (!card.label.isNullOrBlank()) add("「${card.label}」")
                    if (!card.tail.isNullOrBlank()) add("••••${card.tail}")
                    add("归属 ${if (card.owner.isNullOrBlank() || card.owner == "self") "我" else card.owner}")
                }.joinToString(" · ")
                Text(
                    text = cardMeta,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MutedColor,
                )
            }
            val receipt = card.receipt
            if (card.approvalKind == "card") {
                Text(
                    text = "批准后 10 分钟内可在 ${card.host} 填写卡信息；最终付款前仍会再次确认。",
                    fontSize = 12.5.sp,
                    color = MutedColor,
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = PaperBg,
                    border = BorderStroke(1.dp, LineColor),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (receipt != null && receipt.items.isNotEmpty()) {
                            receipt.items.forEach { item ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        item.name,
                                        fontSize = 12.5.sp,
                                        color = InkColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    )
                                    Text(item.amount, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, color = InkColor)
                                }
                            }
                            if (receipt.moreCount > 0) {
                                Text("… 另有 ${receipt.moreCount} 项", fontSize = 11.sp, color = MutedColor)
                            }
                            HorizontalDivider(color = LineColor)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "按钮：${receipt?.button?.ifBlank { "确认" } ?: "确认"}",
                                fontSize = 12.sp,
                                color = MutedColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            Text(
                                text = receipt?.amount ?: receipt?.total ?: "金额未识别，请看截图",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = InkColor,
                            )
                        }
                        if (!receipt?.total.isNullOrBlank() && receipt?.total != receipt?.amount) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("页面总价", fontSize = 11.5.sp, color = MutedColor)
                                Text(receipt!!.total!!, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = MutedColor)
                            }
                        }
                        Text(
                            text = card.disclaimer ?: "按钮文案与明细从页面读取，未经模型核验",
                            fontSize = 11.sp,
                            color = MutedColor,
                        )
                    }
                }
            }
            if (!card.screenshotPath.isNullOrBlank()) {
                CardScreenshotPreview(
                    screenshotPath = card.screenshotPath,
                    client = chatClient,
                    contentDescription = "付款页面遮罩截图",
                )
            }
            if (isLive) {
                if (expiry.expired) {
                    Text("该批准请求已过期，操作按钮已锁定。", fontSize = 12.sp, color = VermilionMark)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onCardAction(card.cardId, "deny") },
                        enabled = !busy && !expiry.expired,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp),
                        border = BorderStroke(1.dp, LineColor),
                    ) {
                        Text("拒绝", color = if (expiry.expired) MutedColor else VermilionMark, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                    Button(
                        onClick = { onCardAction(card.cardId, "approve") },
                        enabled = !busy && !expiry.expired,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent, contentColor = OnAccentColor),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text(if (expiry.expired) "已过期" else if (busy) "提交中…" else "批准", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SecretAskReceiptCard(
    card: ChatCard.SecretAsk,
    chatClient: ChatClient,
    isLive: Boolean,
    busy: Boolean,
    secretDrafts: MutableMap<String, SecretAskDraft>,
    onCardAction: (String, String) -> Unit,
    onSecretFulfilled: (cardId: String, label: String, tail: String?, saved: Boolean) -> Unit,
    onOpenVault: (requestId: String?) -> Unit,
) {
    if (card.status == "fulfilled") {
        val tailPart = card.tail?.takeIf { it.isNotBlank() }?.let { "（••••$it）" }.orEmpty()
        val savePart = if (card.saved == true) "已存进保险柜" else "只这次用（30 分钟）"
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = CardBg,
            border = BorderStroke(1.dp, LineColor),
            modifier = Modifier.fillMaxWidth(0.95f),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("✓ 已交给当前代理", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = OkGreen)
                Text(
                    text = "${card.label}$tailPart · $savePart",
                    fontSize = 12.sp,
                    color = InkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        return
    }
    if (card.status == "cancelled" || card.status == "expired") {
        val label = if (card.status == "cancelled") "已取消安全输入" else "安全输入申请已过期"
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = CardBg,
            border = BorderStroke(1.dp, LineColor),
            modifier = Modifier.fillMaxWidth(0.95f),
        ) {
            Text(
                text = "$label · ${card.label}",
                fontSize = 12.sp,
                color = MutedColor,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val expiry = rememberCardExpiryState(card.expiresAt)
    val initialDraft = secretDrafts[card.cardId] ?: SecretAskDraft(
        loginUrl = card.host.orEmpty(),
        labelInput = card.label,
        ownerInput = card.owner ?: "self",
        saveToVault = card.canSave,
    )
    var draftState by remember(card.cardId) { mutableStateOf(initialDraft) }
    fun updateDraft(transform: (SecretAskDraft) -> SecretAskDraft) {
        val next = transform(draftState)
        draftState = next
        secretDrafts[card.cardId] = next
    }

    var canSave by remember(card.cardId, card.canSave) { mutableStateOf(card.canSave) }
    var submitting by remember(card.cardId) { mutableStateOf(false) }
    var formError by remember(card.cardId) { mutableStateOf<String?>(null) }
    var showCardNumber by remember(card.cardId) { mutableStateOf(false) }
    var showCardCvv by remember(card.cardId) { mutableStateOf(false) }
    var showLoginPass by remember(card.cardId) { mutableStateOf(false) }

    val formOpen = draftState.formOpen && !expiry.expired

    // Prevent screenshots / recents preview while sensitive SecretAsk form is open
    DisposableEffect(formOpen, isLive) {
        val act = if (formOpen && isLive) context.findHostActivity() else null
        if (act != null) SecureWindowGuard.acquire(act)
        onDispose {
            if (act != null) SecureWindowGuard.release(act)
        }
    }

    LaunchedEffect(formOpen, card.requestId) {
        if (formOpen && card.requestId.isNotBlank()) {
            chatClient.fetchVaultRequestCanSave(card.requestId).onSuccess { freshCanSave ->
                canSave = freshCanSave
                if (!freshCanSave && draftState.saveToVault) {
                    updateDraft { it.copy(saveToVault = false) }
                }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CardBg,
        border = BorderStroke(1.dp, if (expiry.expired) LineColor else NavyAccent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(0.95f),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = if (expiry.expired) MutedColor else NavyAccent, modifier = Modifier.size(16.dp))
                Text(
                    text = "安全输入：${if (card.secretKind == "card") "一张卡" else "一个登录"}「${card.label}」",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (expiry.expired) MutedColor else InkColor,
                    modifier = Modifier.weight(1f),
                )
                CardExpiryCountdown(state = expiry)
                if (isLive && !expiry.expired) {
                    TextButton(
                        onClick = { updateDraft { it.copy(formOpen = !it.formOpen) } },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                    ) {
                        Text(if (formOpen) "收起" else "卡片内填写", fontSize = 12.sp, color = NavyAccent)
                    }
                }
            }
            if (!card.host.isNullOrBlank()) {
                Text("目标站点：${card.host}", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = MutedColor)
            }
            if (card.reason.isNotBlank()) {
                Text("用途：${card.reason}", fontSize = 12.5.sp, color = MutedColor)
            }
            Text(
                text = if (expiry.expired) "该安全输入申请已过期，操作按钮已锁定。" else "明文直传网关，不进入聊天记录与模型。",
                fontSize = 11.5.sp,
                color = if (expiry.expired) VermilionMark else MutedColor,
            )

            if (formOpen && isLive) {
                HorizontalDivider(color = LineColor)
                if (card.secretKind == "card") {
                    OutlinedTextField(
                        value = draftState.cardNumber,
                        onValueChange = { v -> updateDraft { it.copy(cardNumber = v) } },
                        label = { Text("卡号", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
                        visualTransformation = if (showCardNumber) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showCardNumber = !showCardNumber }) {
                                Icon(
                                    imageVector = if (showCardNumber) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showCardNumber) "隐藏卡号" else "显示卡号",
                                    tint = MutedColor,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = draftState.cardExp,
                            onValueChange = { v -> updateDraft { it.copy(cardExp = v) } },
                            label = { Text("有效期 MM/YY", fontSize = 12.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = draftState.cardCvv,
                            onValueChange = { v -> updateDraft { it.copy(cardCvv = v) } },
                            label = { Text("安全码 CVV", fontSize = 12.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false),
                            visualTransformation = if (showCardCvv) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showCardCvv = !showCardCvv }) {
                                    Icon(
                                        imageVector = if (showCardCvv) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showCardCvv) "隐藏安全码" else "显示安全码",
                                        tint = MutedColor,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = draftState.cardHolder,
                        onValueChange = { v -> updateDraft { it.copy(cardHolder = v) } },
                        label = { Text("持卡人（选填）", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = draftState.loginUrl,
                        onValueChange = { v -> updateDraft { it.copy(loginUrl = v) } },
                        label = { Text("登录网址", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftState.loginUser,
                        onValueChange = { v -> updateDraft { it.copy(loginUser = v) } },
                        label = { Text("账号", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftState.loginPass,
                        onValueChange = { v -> updateDraft { it.copy(loginPass = v) } },
                        label = { Text("密码", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        visualTransformation = if (showLoginPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showLoginPass = !showLoginPass }) {
                                Icon(
                                    imageVector = if (showLoginPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showLoginPass) "隐藏密码" else "显示密码",
                                    tint = MutedColor,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = draftState.labelInput,
                        onValueChange = { v -> updateDraft { it.copy(labelInput = v) } },
                        label = { Text("名称", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = draftState.ownerInput,
                        onValueChange = { v -> updateDraft { it.copy(ownerInput = v) } },
                        label = { Text("归属", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        modifier = Modifier.weight(0.8f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = draftState.saveToVault && canSave,
                        onCheckedChange = { checked -> if (canSave) updateDraft { it.copy(saveToVault = checked) } },
                        enabled = canSave,
                    )
                    Text(
                        text = if (canSave) "存进保险柜" else "保险柜未解锁（本次仅临时用 30 分钟）",
                        fontSize = 12.sp,
                        color = if (canSave) InkColor else MutedColor,
                    )
                }
                if (!formError.isNullOrBlank()) {
                    Text(formError!!, fontSize = 12.sp, color = VermilionMark)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            val fields = if (card.secretKind == "card") {
                                if (draftState.cardNumber.isBlank() || draftState.cardExp.isBlank()) {
                                    formError = "请填写卡号和有效期"
                                    return@Button
                                }
                                mapOf(
                                    "number" to draftState.cardNumber.trim(),
                                    "exp" to draftState.cardExp.trim(),
                                    "cvv" to draftState.cardCvv.trim(),
                                    "holder" to draftState.cardHolder.trim(),
                                )
                            } else {
                                if (draftState.loginUser.isBlank() || draftState.loginPass.isBlank()) {
                                    formError = "请填写账号和密码"
                                    return@Button
                                }
                                mapOf(
                                    "url" to draftState.loginUrl.trim(),
                                    "username" to draftState.loginUser.trim(),
                                    "password" to draftState.loginPass,
                                )
                            }
                            submitting = true
                            formError = null
                            scope.launch {
                                chatClient.fulfillVaultRequest(
                                    requestId = card.requestId,
                                    fields = fields,
                                    save = draftState.saveToVault && canSave,
                                    label = draftState.labelInput.trim().ifBlank { card.label },
                                    owner = draftState.ownerInput.trim().ifBlank { "self" },
                                ).onSuccess { res ->
                                    secretDrafts.remove(card.cardId)
                                    draftState = SecretAskDraft()
                                    submitting = false
                                    onSecretFulfilled(card.cardId, res.label, res.tail, res.saved)
                                }.onFailure { err ->
                                    submitting = false
                                    formError = err.message ?: "提交失败"
                                }
                            }
                        },
                        enabled = !submitting && !busy && !expiry.expired,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent, contentColor = OnAccentColor),
                        modifier = Modifier.weight(1.2f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text(if (submitting) "提交中…" else "加密交给代理", fontSize = 12.5.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            secretDrafts.remove(card.cardId)
                            onCardAction(card.cardId, "cancel")
                        },
                        enabled = !submitting && !busy && !expiry.expired,
                        modifier = Modifier.weight(0.8f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text("取消", fontSize = 12.5.sp, color = MutedColor)
                    }
                }
            } else if (isLive) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 2.dp)) {
                    Button(
                        onClick = { updateDraft { it.copy(formOpen = true) } },
                        enabled = !expiry.expired && !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent, contentColor = OnAccentColor),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1.1f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text(if (expiry.expired) "已过期" else "立即填写", fontSize = 12.5.sp)
                    }
                    OutlinedButton(
                        onClick = { onOpenVault(card.requestId.takeIf { it.isNotBlank() }) },
                        enabled = !expiry.expired,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text("管理台保险柜", fontSize = 12.sp, color = if (expiry.expired) MutedColor else NavyAccent, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            secretDrafts.remove(card.cardId)
                            onCardAction(card.cardId, "cancel")
                        },
                        enabled = !busy && !expiry.expired,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(0.7f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text("取消", fontSize = 12.sp, color = MutedColor)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TakeoverReceiptCard(
    card: ChatCard.Takeover,
    chatClient: ChatClient,
    isLive: Boolean,
    busy: Boolean,
    onCardAction: (String, String) -> Unit,
    onOpenTakeoverViewer: (tool: String, url: String?, title: String, takeover: TakeoverOverlayContext?) -> Unit,
) {
    val toolName = when (card.tool) {
        "agent_desktop" -> "家里浏览器"
        "agent_computer" -> "云电脑"
        else -> card.tool
    }
    if (card.status != "pending") {
        val label = when (card.status) {
            "skipped" -> "已跳过人工接管"
            "expired" -> "人工接管已过期"
            "cancelled" -> "人工接管已取消"
            else -> "已完成人工接管"
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = CardBg,
            border = BorderStroke(1.dp, LineColor),
            modifier = Modifier.fillMaxWidth(0.95f),
        ) {
            Text("$label · $toolName", fontSize = 12.sp, color = MutedColor, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        }
        return
    }
    val expiry = rememberCardExpiryState(card.expiresAt)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CardBg,
        border = BorderStroke(1.dp, if (expiry.expired) LineColor else VermilionMark.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(0.95f),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.DesktopWindows, contentDescription = null, tint = if (expiry.expired) MutedColor else VermilionMark, modifier = Modifier.size(16.dp))
                Text(
                    text = "需要你接管 · $toolName",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (expiry.expired) MutedColor else VermilionMark,
                    modifier = Modifier.weight(1f),
                )
                CardExpiryCountdown(state = expiry)
            }
            if (!card.reason.isNullOrBlank()) {
                Text(card.reason, fontSize = 13.sp, color = InkColor, lineHeight = 19.sp)
            }
            if (!card.screenshotPath.isNullOrBlank()) {
                CardScreenshotPreview(
                    screenshotPath = card.screenshotPath,
                    client = chatClient,
                    contentDescription = "待接管页面截图",
                )
            }
            if (isLive) {
                if (expiry.expired) {
                    Text("该接管请求已过期，操作按钮已锁定。", fontSize = 12.sp, color = VermilionMark)
                }
                val takeoverCtx = TakeoverOverlayContext(
                    cardId = card.cardId,
                    toolName = toolName,
                    reason = card.reason,
                    expiresAt = card.expiresAt,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    val primaryLabel = card.viewerUrls.firstOrNull()?.label?.takeIf { it.isNotBlank() && it.length <= 10 } ?: "打开画面"
                    Button(
                        onClick = { onOpenTakeoverViewer(card.tool, card.primaryViewerUrl, toolName, takeoverCtx) },
                        enabled = !expiry.expired,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent, contentColor = OnAccentColor),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1.2f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text(if (expiry.expired) "已过期" else primaryLabel, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { onCardAction(card.cardId, "done") },
                        enabled = !busy && !expiry.expired,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text("已完成", fontSize = 12.5.sp, color = if (expiry.expired) MutedColor else OkGreen, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onCardAction(card.cardId, "skip") },
                        enabled = !busy && !expiry.expired,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(0.8f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text("跳过", fontSize = 12.5.sp, color = MutedColor, maxLines = 1)
                    }
                }
                if (card.viewerUrls.size > 1) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        card.viewerUrls.drop(1).forEach { viewer ->
                            OutlinedButton(
                                onClick = { onOpenTakeoverViewer(card.tool, viewer.url, viewer.label.ifBlank { toolName }, takeoverCtx) },
                                enabled = !expiry.expired,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                            ) {
                                Text(viewer.label, fontSize = 11.5.sp, color = if (expiry.expired) MutedColor else NavyAccent, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkBenchConfirmCard(
    card: ChatCard.WorkBenchConfirm,
    isLive: Boolean,
    busy: Boolean,
    onCardAction: (String, String) -> Unit,
) {
    if (card.status != "pending") {
        val (label, tone) = when (card.status) {
            "confirmed", "approved", "done" -> "已执行" to OkGreen
            "cancelled", "denied" -> "已取消" to MutedColor
            "failed", "error" -> "执行失败" to VermilionMark
            else -> "已过期" to MutedColor
        }
        val who = when (card.resolvedBy) {
            "telegram" -> "经 Telegram"
            "web", "app" -> "经中枢"
            else -> ""
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = CardBg,
            border = BorderStroke(1.dp, if (card.status == "failed") VermilionMark.copy(alpha = 0.4f) else LineColor),
            modifier = Modifier.fillMaxWidth(0.95f),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = tone)
                    Text(
                        text = "WorkBench ${card.actionLabel} · ${card.summary}",
                        fontSize = 12.sp,
                        color = InkColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (who.isNotBlank()) Text(who, fontSize = 11.sp, color = MutedColor)
                }
                if (!card.resultText.isNullOrBlank()) {
                    Text(
                        text = card.resultText,
                        fontSize = 11.5.sp,
                        color = if (card.status == "failed") VermilionMark else MutedColor,
                        lineHeight = 16.sp,
                    )
                }
            }
        }
        return
    }

    val expiry = rememberCardExpiryState(card.expiresAt)
    val isDestructive = card.action == "kill" || card.action == "complete"
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CardBg,
        border = BorderStroke(
            1.dp,
            when {
                expiry.expired -> LineColor
                isDestructive -> VermilionMark.copy(alpha = 0.45f)
                else -> NavyAccent.copy(alpha = 0.38f)
            },
        ),
        modifier = Modifier.fillMaxWidth(0.95f),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (expiry.expired) MutedColor else if (isDestructive) VermilionMark else NavyAccent),
                )
                Text(
                    text = "需管理员确认 · WorkBench ${card.actionLabel}",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (expiry.expired) MutedColor else if (isDestructive) VermilionMark else NavyAccent,
                    modifier = Modifier.weight(1f),
                )
                CardExpiryCountdown(state = expiry, fallbackText = "待确认")
            }
            Text(
                text = "动作：${card.summary}",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = InkColor,
                lineHeight = 19.sp,
            )
            if (!card.targetLabel.isNullOrBlank()) {
                Text("目标：${card.targetLabel}", fontSize = 12.5.sp, color = InkColor, lineHeight = 18.sp)
            }
            if (!card.executorLabel.isNullOrBlank()) {
                val onlineSuffix = if (card.executorOnline == false) "（离线）" else ""
                Text(
                    text = "执行器：${card.executorLabel}$onlineSuffix",
                    fontSize = 12.5.sp,
                    color = if (card.executorOnline == false) VermilionMark else InkColor,
                    lineHeight = 18.sp,
                )
            }
            if (!card.reason.isNullOrBlank()) {
                Text("说明：${card.reason}", fontSize = 12.sp, color = MutedColor, lineHeight = 17.sp)
            }
            if (!card.warning.isNullOrBlank()) {
                Text("提示：${card.warning}", fontSize = 12.sp, color = VermilionMark, lineHeight = 17.sp)
            }
            HorizontalDivider(color = LineColor)
            Text(
                text = if (expiry.expired) "该确认请求已过期，操作按钮已锁定。" else "点击下方「确认执行」后才会真正写入 WorkBench（15 分钟内有效）。",
                fontSize = 11.5.sp,
                color = if (expiry.expired) VermilionMark else MutedColor,
                lineHeight = 16.sp,
            )
            if (isLive) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onCardAction(card.cardId, "cancel") },
                        enabled = !busy && !expiry.expired,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp),
                        border = BorderStroke(1.dp, LineColor),
                    ) {
                        Text("取消", color = MutedColor, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                    Button(
                        onClick = { onCardAction(card.cardId, "confirm") },
                        enabled = !busy && !expiry.expired,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isDestructive) VermilionMark else NavyAccent,
                            contentColor = OnAccentColor,
                        ),
                        modifier = Modifier.weight(1.3f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text(if (expiry.expired) "已过期" else if (busy) "提交中…" else "确认执行", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PendingImageThumb(
    image: ChatOutgoingImage,
    onRemove: () -> Unit,
) {
    var thumb by remember(image.data.hashCode(), image.sizeBytes) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(image.data.hashCode(), image.sizeBytes) {
        thumb = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = android.util.Base64.decode(image.data, android.util.Base64.DEFAULT)
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }.getOrNull()
        }
    }
    Box(modifier = Modifier.size(64.dp)) {
        val loaded = thumb
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = SoftPanelBg,
            border = BorderStroke(1.dp, LineColor),
            modifier = Modifier.size(50.dp).align(Alignment.BottomStart),
        ) {
            if (loaded != null) {
                Image(
                    bitmap = loaded.asImageBitmap(),
                    contentDescription = image.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)),
                )
            } else {
                Box(contentAlignment = Alignment.Center) {
                    Text("图", fontSize = 11.sp, color = MutedColor)
                }
            }
        }
        Box(
            contentAlignment = Alignment.TopEnd,
            modifier = Modifier
                .size(40.dp)
                .align(Alignment.TopEnd)
                .clickable(onClick = onRemove),
        ) {
            Surface(
                shape = CircleShape,
                color = InkColor.copy(alpha = 0.82f),
                modifier = Modifier.size(22.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Close, contentDescription = "移除图片", tint = CardBg, modifier = Modifier.size(13.dp))
                }
            }
        }
    }
}

/**
 * Voice bubble with MediaPlayer playback + "转文字" (speech-to-text) button.
 */
@Composable
internal fun VoiceMessageBubble(
    file: ChatSentFile,
    timeLabel: String,
    client: ChatClient,
    transcript: String?,
    transcribing: Boolean,
    transcriptError: String?,
    onTranscribe: () -> Unit,
    onCopy: (String) -> Unit,
) {
    var playing by remember(file.path) { mutableStateOf(false) }
    var loadingAudio by remember(file.path) { mutableStateOf(false) }
    var audioErr by remember(file.path) { mutableStateOf<String?>(null) }
    val playerRef = remember { mutableStateOf<MediaPlayer?>(null) }
    var triggerPlay by remember { mutableStateOf(0) }

    DisposableEffect(file.path) {
        onDispose {
            runCatching { playerRef.value?.release() }
            playerRef.value = null
        }
    }

    LaunchedEffect(triggerPlay) {
        if (triggerPlay == 0) return@LaunchedEffect
        loadingAudio = true
        audioErr = null
        client.downloadChatFile(file.path)
            .onSuccess { local ->
                runCatching {
                    playerRef.value?.release()
                    val mp = MediaPlayer().apply {
                        setDataSource(local.absolutePath)
                        setOnCompletionListener { playing = false }
                        prepare()
                        start()
                    }
                    playerRef.value = mp
                    playing = true
                }.onFailure { audioErr = "播放失败" }
            }
            .onFailure { audioErr = it.message ?: "音频加载失败" }
        loadingAudio = false
    }

    val bars = remember { listOf(6, 12, 18, 9, 15, 20, 11, 7, 16, 13, 18, 8, 14, 17, 10, 8, 15, 11) }

    Surface(
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 5.dp),
        color = CardBg,
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier.fillMaxWidth(0.84f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = CircleShape,
                    color = NavyAccent,
                    modifier = Modifier.size(42.dp).clip(CircleShape).clickable(enabled = !loadingAudio) {
                        val mp = playerRef.value
                        if (playing && mp != null) {
                            runCatching { mp.pause() }
                            playing = false
                        } else if (mp != null) {
                            runCatching { mp.start(); playing = true }
                        } else {
                            triggerPlay += 1
                        }
                    },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (loadingAudio) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = OnAccentColor)
                        } else {
                            Icon(
                                imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (playing) "暂停" else "播放",
                                tint = OnAccentColor,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                ) {
                    bars.forEachIndexed { idx, h ->
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(h.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(NavyAccent.copy(alpha = if (playing || idx < 5) 0.9f else 0.32f)),
                        )
                    }
                }

                // Voice-to-text button
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (transcript != null) NavySoft else SoftPanelBg,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = !transcribing && transcript == null) {
                            onTranscribe()
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (transcribing) {
                            CircularProgressIndicator(modifier = Modifier.size(11.dp), strokeWidth = 1.5.dp, color = NavyAccent)
                            Text("转写中", fontSize = 11.sp, color = NavyAccent)
                        } else {
                            Icon(Icons.Default.Subtitles, contentDescription = "转文字", tint = NavyAccent, modifier = Modifier.size(12.dp))
                            Text(if (transcript != null) "已转文字" else "转文字", fontSize = 11.sp, color = NavyAccent, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            if (!audioErr.isNullOrBlank()) {
                Text(audioErr!!, fontSize = 11.5.sp, color = VermilionMark)
            }
            if (!transcriptError.isNullOrBlank()) {
                Text(transcriptError, fontSize = 11.5.sp, color = VermilionMark)
            }
            if (!transcript.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SoftPanelBg,
                    modifier = Modifier.fillMaxWidth().clickable { onCopy(transcript) },
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(transcript, fontSize = 13.sp, color = InkColor, lineHeight = 19.sp)
                        Text("轻点复制转写内容", fontSize = 10.5.sp, color = MutedColor)
                    }
                }
            }
            if (!file.caption.isNullOrBlank()) {
                Text(file.caption, fontSize = 13.sp, color = InkColor)
            }
            if (timeLabel.isNotBlank()) {
                Text(timeLabel, fontSize = 10.5.sp, color = MutedColor, modifier = Modifier.align(Alignment.End))
            }
        }
    }
}

@Composable
internal fun ImageMessageBubble(file: ChatSentFile, timeLabel: String, client: ChatClient) {
    var bmp by remember(file.path) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(file.path) { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(file.path) {
        client.downloadChatFile(file.path)
            .onSuccess { local ->
                val decoded = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(local.absolutePath) }
                if (decoded != null) bmp = decoded else failed = true
            }
            .onFailure { failed = true }
    }

    Surface(
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 5.dp),
        color = CardBg,
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier.fillMaxWidth(0.76f),
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val loaded = bmp
            when {
                loaded != null -> {
                    Image(
                        bitmap = loaded.asImageBitmap(),
                        contentDescription = file.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { fullscreen = true },
                    )
                }
                failed -> Text("图片加载失败：${file.name}", fontSize = 12.sp, color = MutedColor, modifier = Modifier.padding(8.dp))
                else -> Box(modifier = Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = NavyAccent)
                }
            }
            if (!file.caption.isNullOrBlank()) Text(file.caption, fontSize = 13.sp, color = InkColor)
            if (timeLabel.isNotBlank()) Text(timeLabel, fontSize = 10.5.sp, color = MutedColor, modifier = Modifier.align(Alignment.End))
        }
    }

    if (fullscreen && bmp != null) {
        FullscreenImageViewerDialog(
            bitmap = bmp!!,
            title = file.name,
            onDismiss = { fullscreen = false },
        )
    }
}

@Composable
internal fun DocumentMessageBubble(
    file: ChatSentFile,
    timeLabel: String,
    client: ChatClient,
    onNotify: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember(file.path) { mutableStateOf(false) }
    val isApk = remember(file.name, file.path) {
        file.name.endsWith(".apk", ignoreCase = true) || file.path.endsWith(".apk", ignoreCase = true)
    }

    Surface(
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 5.dp),
        color = CardBg,
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier
            .fillMaxWidth(0.78f)
            .clickable(enabled = !downloading) {
                downloading = true
                onNotify("正在下载：${file.name}")
                scope.launch {
                    client.downloadChatFile(file.path, file.name)
                        .onSuccess { local ->
                            downloading = false
                            com.jason.homehub.data.FileOpenHelper.openOrInstallLocalFile(context, local, file.name)
                                .onFailure { err -> onNotify(err.message ?: "无法打开文件") }
                        }
                        .onFailure { err ->
                            downloading = false
                            onNotify(err.message ?: "下载失败")
                        }
                }
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (downloading) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NavyAccent)
            } else {
                Icon(Icons.Default.AttachFile, contentDescription = null, tint = NavyAccent, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(file.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = InkColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when {
                    downloading -> "正在下载…"
                    !file.caption.isNullOrBlank() -> file.caption
                    isApk -> "点击下载并安装"
                    else -> "点击下载并打开"
                }
                Text(sub, fontSize = 11.5.sp, color = MutedColor, maxLines = 2)
            }
            if (timeLabel.isNotBlank()) Text(timeLabel, fontSize = 10.5.sp, color = MutedColor)
        }
    }
}

private fun decodeSampledBitmapFile(path: String, maxDim: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return BitmapFactory.decodeFile(path)
    }
    var sample = 1
    var w = bounds.outWidth
    var h = bounds.outHeight
    while (w / 2 >= maxDim || h / 2 >= maxDim) {
        sample *= 2
        w /= 2
        h /= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(path, opts)
}

@Composable
internal fun SessionImageThumb(
    agentId: String,
    sessionId: String,
    entryId: String,
    index: Int,
    client: ChatClient,
    thumbSize: Dp = 112.dp,
    contentDescription: String = "聊天图片",
) {
    var localFile by remember(agentId, sessionId, entryId, index) { mutableStateOf<java.io.File?>(null) }
    var thumbBmp by remember(agentId, sessionId, entryId, index) { mutableStateOf<Bitmap?>(null) }
    var fullBmp by remember(agentId, sessionId, entryId, index) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(agentId, sessionId, entryId, index) { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(agentId, sessionId, entryId, index) {
        failed = false
        client.downloadSessionImage(agentId, sessionId, entryId, index)
            .onSuccess { file ->
                localFile = file
                val decoded = withContext(Dispatchers.IO) { decodeSampledBitmapFile(file.absolutePath, 640) }
                if (decoded != null) thumbBmp = decoded else failed = true
            }
            .onFailure { failed = true }
    }

    LaunchedEffect(fullscreen, localFile) {
        if (fullscreen && fullBmp == null) {
            val f = localFile ?: return@LaunchedEffect
            fullBmp = withContext(Dispatchers.IO) { decodeSampledBitmapFile(f.absolutePath, 2048) } ?: thumbBmp
        }
    }

    val loaded = thumbBmp
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = SoftPanelBg,
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier
            .size(thumbSize)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = loaded != null) { fullscreen = true },
    ) {
        when {
            loaded != null -> Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(thumbSize),
            )
            failed -> Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                Text("图片不可用", fontSize = 11.sp, color = MutedColor)
            }
            else -> Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NavyAccent)
            }
        }
    }

    if (fullscreen) {
        val show = fullBmp ?: thumbBmp
        if (show != null) {
            FullscreenImageViewerDialog(
                bitmap = show,
                title = contentDescription,
                onDismiss = { fullscreen = false },
            )
        }
    }
}

@Composable
internal fun MediaPathImageThumb(
    remotePath: String,
    client: ChatClient,
    thumbSize: Dp = 112.dp,
    hideOnError: Boolean = true,
) {
    var localFile by remember(remotePath) { mutableStateOf<java.io.File?>(null) }
    var thumbBmp by remember(remotePath) { mutableStateOf<Bitmap?>(null) }
    var fullBmp by remember(remotePath) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(remotePath) { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(remotePath) {
        failed = false
        client.downloadMediaImage(remotePath)
            .onSuccess { file ->
                localFile = file
                val decoded = withContext(Dispatchers.IO) { decodeSampledBitmapFile(file.absolutePath, 640) }
                if (decoded != null) thumbBmp = decoded else failed = true
            }
            .onFailure { failed = true }
    }

    LaunchedEffect(fullscreen, localFile) {
        if (fullscreen && fullBmp == null) {
            val f = localFile ?: return@LaunchedEffect
            fullBmp = withContext(Dispatchers.IO) { decodeSampledBitmapFile(f.absolutePath, 2048) } ?: thumbBmp
        }
    }

    if (failed && hideOnError) return

    val loaded = thumbBmp
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = SoftPanelBg,
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier
            .size(thumbSize)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = loaded != null) { fullscreen = true },
    ) {
        when {
            loaded != null -> Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = remotePath.substringAfterLast('/'),
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(thumbSize),
            )
            failed -> Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                Text("截图不可用", fontSize = 11.sp, color = MutedColor)
            }
            else -> Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NavyAccent)
            }
        }
    }

    if (fullscreen) {
        val show = fullBmp ?: thumbBmp
        if (show != null) {
            FullscreenImageViewerDialog(
                bitmap = show,
                title = remotePath.substringAfterLast('/'),
                onDismiss = { fullscreen = false },
            )
        }
    }
}

internal sealed class MdBlock {
    data class CodeFence(val lang: String, val code: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class BulletItem(val indent: Int, val text: String) : MdBlock()
    data class OrderedItem(val indent: Int, val number: String, val text: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    data object Divider : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
}

internal sealed class MdInlineSpan {
    data class Plain(val text: String) : MdInlineSpan()
    data class Bold(val text: String) : MdInlineSpan()
    data class Italic(val text: String) : MdInlineSpan()
    data class Code(val text: String) : MdInlineSpan()
    data class Link(val label: String, val url: String) : MdInlineSpan()
}

private val MD_HEADING_RE = Regex("""^(#{1,6})\s+(.+?)\s*#*\s*$""")
private val MD_BULLET_RE = Regex("""^(\s*)[-*+]\s+(.+)$""")
private val MD_ORDERED_RE = Regex("""^(\s*)(\d+)[.)]\s+(.+)$""")
private val MD_DIVIDER_RE = Regex("""^\s*(?:---+|\*\*\*+|___+)\s*$""")
private val MD_TABLE_SEP_RE = Regex("""^\s*\|?(?:\s*:?-{3,}:?\s*\|)+\s*:?-{3,}:?\s*\|?\s*$""")

private fun splitTableRow(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.substring(1)
    if (s.endsWith("|")) s = s.dropLast(1)
    return s.split("|").map { it.trim() }
}

internal fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    if (raw.isEmpty()) return emptyList()
    val lines = raw.replace("\r\n", "\n").split('\n')
    val out = mutableListOf<MdBlock>()
    val paraBuf = mutableListOf<String>()

    fun flushPara() {
        if (paraBuf.isNotEmpty()) {
            val joined = paraBuf.joinToString("\n").trimEnd()
            if (joined.isNotBlank()) out.add(MdBlock.Paragraph(joined))
            paraBuf.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        // Fenced code block (including unclosed while streaming)
        if (trimmed.startsWith("```")) {
            flushPara()
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i += 1
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i += 1
            }
            if (i < lines.size && lines[i].trim().startsWith("```")) i += 1
            out.add(MdBlock.CodeFence(lang, codeLines.joinToString("\n")))
            continue
        }

        if (trimmed.isEmpty()) {
            flushPara()
            i += 1
            continue
        }

        // GFM table: header row + separator row
        if (line.contains("|") && i + 1 < lines.size && MD_TABLE_SEP_RE.matches(lines[i + 1])) {
            val headers = splitTableRow(line)
            if (headers.size >= 2) {
                flushPara()
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size) {
                    val rowLine = lines[i]
                    if (rowLine.isBlank() || !rowLine.contains("|")) break
                    val cells = splitTableRow(rowLine)
                    val normalized = List(headers.size) { idx -> cells.getOrElse(idx) { "" } }
                    rows.add(normalized)
                    i += 1
                }
                out.add(MdBlock.Table(headers, rows))
                continue
            }
        }

        if (MD_DIVIDER_RE.matches(line)) {
            flushPara()
            out.add(MdBlock.Divider)
            i += 1
            continue
        }

        val hMatch = MD_HEADING_RE.matchEntire(trimmed)
        if (hMatch != null) {
            flushPara()
            out.add(MdBlock.Heading(hMatch.groupValues[1].length, hMatch.groupValues[2].trim()))
            i += 1
            continue
        }

        val bMatch = MD_BULLET_RE.matchEntire(line)
        if (bMatch != null) {
            flushPara()
            val indent = (bMatch.groupValues[1].length / 2).coerceIn(0, 3)
            out.add(MdBlock.BulletItem(indent, bMatch.groupValues[2].trim()))
            i += 1
            continue
        }

        val oMatch = MD_ORDERED_RE.matchEntire(line)
        if (oMatch != null) {
            flushPara()
            val indent = (oMatch.groupValues[1].length / 2).coerceIn(0, 3)
            out.add(MdBlock.OrderedItem(indent, oMatch.groupValues[2], oMatch.groupValues[3].trim()))
            i += 1
            continue
        }

        if (trimmed.startsWith("> ")) {
            flushPara()
            val qLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                qLines.add(lines[i].trim().removePrefix(">").trimStart())
                i += 1
            }
            out.add(MdBlock.Quote(qLines.joinToString("\n")))
            continue
        }

        paraBuf.add(line)
        i += 1
    }
    flushPara()
    return out
}

private val MD_INLINE_RE = Regex(
    """`([^`\n]+)`|\[([^\]\n]+)\]\(((?:https?|zhongshu|homehub)://[^\s)]+|/[^\s)]+)\)|\*\*([^*\n]+?)\*\*|__([^_\n]+?)__|\*([^*\s](?:[^*\n]*?[^*\s])?)\*|(?<![A-Za-z0-9_])_([^_\s](?:[^_\n]*?[^_\s])?)_(?![A-Za-z0-9_])|((?:https?|zhongshu|homehub)://[A-Za-z0-9._~:/?#\[\]@!$&'*+,;=%-]+)""",
    RegexOption.IGNORE_CASE,
)

private fun trimTrailingUrlPunct(rawUrl: String): Pair<String, String> {
    var end = rawUrl.length
    while (end > 0) {
        val ch = rawUrl[end - 1]
        if (ch in ".,;:!?。，；：！？、）)」】》\"'") {
            end -= 1
        } else {
            break
        }
    }
    return rawUrl.substring(0, end) to rawUrl.substring(end)
}

internal fun parseMarkdownInline(raw: String): List<MdInlineSpan> {
    if (raw.isEmpty()) return emptyList()
    val out = mutableListOf<MdInlineSpan>()
    var cursor = 0
    for (m in MD_INLINE_RE.findAll(raw)) {
        if (m.range.first > cursor) {
            out.add(MdInlineSpan.Plain(raw.substring(cursor, m.range.first)))
        }
        val code = m.groups[1]?.value
        val linkLabel = m.groups[2]?.value
        val linkUrl = m.groups[3]?.value
        val boldStar = m.groups[4]?.value
        val boldUnder = m.groups[5]?.value
        val italicStar = m.groups[6]?.value
        val italicUnder = m.groups[7]?.value
        val bareUrl = m.groups[8]?.value
        when {
            code != null -> out.add(MdInlineSpan.Code(code))
            linkLabel != null && linkUrl != null -> out.add(MdInlineSpan.Link(linkLabel, linkUrl))
            boldStar != null -> out.add(MdInlineSpan.Bold(boldStar))
            boldUnder != null -> out.add(MdInlineSpan.Bold(boldUnder))
            italicStar != null -> out.add(MdInlineSpan.Italic(italicStar))
            italicUnder != null -> out.add(MdInlineSpan.Italic(italicUnder))
            bareUrl != null -> {
                val (cleanUrl, trailing) = trimTrailingUrlPunct(bareUrl)
                if (cleanUrl.isNotEmpty()) out.add(MdInlineSpan.Link(cleanUrl, cleanUrl))
                if (trailing.isNotEmpty()) out.add(MdInlineSpan.Plain(trailing))
            }
        }
        cursor = m.range.last + 1
    }
    if (cursor < raw.length) {
        out.add(MdInlineSpan.Plain(raw.substring(cursor)))
    }
    return out
}

internal fun computeTableColumnWidthsDp(
    headers: List<String>,
    rows: List<List<String>>,
    minDp: Int = 72,
    maxDp: Int = 220,
): List<Int> {
    if (headers.isEmpty()) return emptyList()
    fun visualWeight(text: String): Int {
        var score = 0
        for (ch in text) {
            score += if (ch.code > 0x7F) 14 else 8
        }
        return score + 20
    }
    return List(headers.size) { col ->
        var best = visualWeight(headers[col])
        for (row in rows) {
            val cell = row.getOrElse(col) { "" }
            val w = visualWeight(cell)
            if (w > best) best = w
        }
        best.coerceIn(minDp, maxDp)
    }
}

@Composable
private fun buildMarkdownAnnotated(
    raw: String,
    onOpenLink: (String) -> Unit,
): androidx.compose.ui.text.AnnotatedString {
    val accentColor = NavyAccent
    return remember(raw, onOpenLink, accentColor) {
        val spans = parseMarkdownInline(raw)
        val linkStyles = TextLinkStyles(
            style = SpanStyle(
                color = accentColor,
                textDecoration = TextDecoration.Underline,
                fontWeight = FontWeight.Medium,
            ),
        )
        buildAnnotatedString {
            spans.forEach { sp ->
                when (sp) {
                    is MdInlineSpan.Plain -> append(sp.text)
                    is MdInlineSpan.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(sp.text) }
                    is MdInlineSpan.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(sp.text) }
                    is MdInlineSpan.Code -> withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = accentColor.copy(alpha = 0.12f),
                            fontSize = 12.5.sp,
                        ),
                    ) { append(sp.text) }
                    is MdInlineSpan.Link -> {
                        pushLink(
                            LinkAnnotation.Clickable(
                                tag = sp.url,
                                styles = linkStyles,
                                linkInteractionListener = { onOpenLink(sp.url) },
                            ),
                        )
                        append(sp.label)
                        pop()
                    }
                }
            }
        }
    }
}

/**
 * Rich lightweight Markdown renderer supporting horizontally-scrollable fenced code blocks
 * (with >=40dp 1-tap copy target), headings, ordered/unordered lists, quotes, aligned GFM tables,
 * partial text selection via SelectionContainer, **bold**, *italic*, `inline code`, and links.
 */
@Composable
internal fun ChatMarkdownText(
    text: String,
    textColor: Color = InkColor,
    onCopied: () -> Unit,
    onOpenLink: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val linkHandler: (String) -> Unit = remember(context, onOpenLink) {
        { url ->
            if (onOpenLink != null) {
                onOpenLink(url)
            } else {
                val parsed = runCatching { Uri.parse(url) }.getOrNull()
                val sch = parsed?.scheme?.lowercase(Locale.US).orEmpty()
                if (parsed != null && (sch == "http" || sch == "https")) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, parsed)) }
                }
            }
        }
    }
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    SelectionContainer {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.CodeFence -> {
                    Surface(shape = RoundedCornerShape(10.dp), color = ChatCodeBg, modifier = Modifier.fillMaxWidth()) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 44.dp),
                            ) {
                                if (block.lang.isNotBlank()) {
                                    Text(
                                        text = block.lang,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ChatCodeFg.copy(alpha = 0.62f),
                                    )
                                }
                                Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                    Text(
                                        text = block.code.trimEnd(),
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ChatCodeFg,
                                        lineHeight = 17.sp,
                                        softWrap = false,
                                    )
                                }
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        copyToClipboard(context, block.code.trimEnd())
                                        onCopied()
                                    },
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "复制代码",
                                    tint = ChatCodeFg.copy(alpha = 0.82f),
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }
                is MdBlock.Heading -> {
                    val sz = when (block.level) {
                        1 -> 17.sp
                        2 -> 15.5.sp
                        3 -> 14.5.sp
                        else -> 14.sp
                    }
                    val annotated = buildMarkdownAnnotated(block.text, linkHandler)
                    Text(
                        text = annotated,
                        fontSize = sz,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        lineHeight = (sz.value + 6f).sp,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                is MdBlock.BulletItem -> {
                    val annotated = buildMarkdownAnnotated(block.text, linkHandler)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indent * 12).dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text("•", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = NavyAccent, lineHeight = 20.sp)
                        Text(text = annotated, fontSize = 14.sp, color = textColor, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                    }
                }
                is MdBlock.OrderedItem -> {
                    val annotated = buildMarkdownAnnotated(block.text, linkHandler)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indent * 12).dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text("${block.number}.", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = NavyAccent, lineHeight = 20.sp)
                        Text(text = annotated, fontSize = 14.sp, color = textColor, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                    }
                }
                is MdBlock.Quote -> {
                    val annotated = buildMarkdownAnnotated(block.text, linkHandler)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SoftPanelBg, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .heightIn(min = 18.dp)
                                .background(NavyAccent.copy(alpha = 0.55f), RoundedCornerShape(2.dp)),
                        )
                        Text(text = annotated, fontSize = 13.5.sp, color = MutedColor, lineHeight = 19.sp, modifier = Modifier.weight(1f))
                    }
                }
                is MdBlock.Table -> {
                    val colWidths = remember(block.headers, block.rows) {
                        computeTableColumnWidthsDp(block.headers, block.rows)
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = PaperBg,
                        border = BorderStroke(1.dp, LineColor),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            Row(
                                modifier = Modifier
                                    .background(SoftPanelBg)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                block.headers.forEachIndexed { colIdx, cell ->
                                    val cellAnnotated = buildMarkdownAnnotated(cell, linkHandler)
                                    Text(
                                        text = cellAnnotated,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = InkColor,
                                        lineHeight = 17.sp,
                                        modifier = Modifier.width(colWidths.getOrElse(colIdx) { 100 }.dp),
                                    )
                                }
                            }
                            block.rows.forEach { row ->
                                HorizontalDivider(color = LineColor)
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    row.forEachIndexed { colIdx, cell ->
                                        val cellAnnotated = buildMarkdownAnnotated(cell, linkHandler)
                                        Text(
                                            text = cellAnnotated,
                                            fontSize = 12.sp,
                                            color = textColor,
                                            lineHeight = 17.sp,
                                            modifier = Modifier.width(colWidths.getOrElse(colIdx) { 100 }.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                MdBlock.Divider -> HorizontalDivider(color = LineColor, modifier = Modifier.padding(vertical = 2.dp))
                is MdBlock.Paragraph -> {
                    val annotated = buildMarkdownAnnotated(block.text, linkHandler)
                    Text(text = annotated, fontSize = 14.sp, color = textColor, lineHeight = 20.sp)
                }
            }
        }
    }
    }
}

internal fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("zhongshu_chat", text))
}
