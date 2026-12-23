package com.jason.homehub.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.jason.homehub.data.ChatAgent
import com.jason.homehub.data.ChatCard
import com.jason.homehub.data.ChatClient
import com.jason.homehub.data.ChatErrandReport
import com.jason.homehub.data.ChatErrandUsage
import com.jason.homehub.data.ChatLinkState
import com.jason.homehub.data.ChatModelsState
import com.jason.homehub.data.ChatOutgoingFile
import com.jason.homehub.data.ChatOutgoingImage
import com.jason.homehub.data.ChatOutgoingVoice
import com.jason.homehub.data.ChatPendingSend
import com.jason.homehub.data.ChatSessionSummary
import com.jason.homehub.data.ChatSessionView
import com.jason.homehub.data.ChatStepPart
import com.jason.homehub.data.ChatTurnItem
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.extractImagePathsInText
import com.jason.homehub.data.formatChatTimeHhmm
import com.jason.homehub.data.formatTokensShort
import com.jason.homehub.data.isToolResultTruncated
import com.jason.homehub.data.parseIsoInstantOrNull
import com.jason.homehub.data.prettyToolResultText
import com.jason.homehub.data.stripUserSavedImageNote
import com.jason.homehub.notify.AgentLiveCardsSnapshot
import com.jason.homehub.notify.AgentLiveStateBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Direction 1 · 和纸信笺 × TG 紧凑节奏 (Native Jetpack Compose Chat Screen).
 *
 * - Shares Telegram's live session & queue via `/app/piweb/api/chat/` endpoints (SSE + history + file + card-action + transcribe).
 * - Solid paper palette (NO frosted glass).
 * - Top-left compact single-name swipeable agent switcher.
 * - Full IME avoidance via `imePadding()` + `navigationBarsPadding()` so the composer lifts above the keyboard.
 */
@Stable
private class ChatLiveState {
    var running by mutableStateOf(false)
    var queued by mutableIntStateOf(0)
    var partialText by mutableStateOf("")
    var partialError by mutableStateOf<String?>(null)
    var awaitingTranscriptClear by mutableStateOf(false)
    var transcriptGen: Long = 0L
    var liveTools by mutableStateOf<List<String>>(emptyList())
    var showAttachMenu by mutableStateOf(false)
    var processingAttachments by mutableIntStateOf(0)
    var sseReconnectTick by mutableIntStateOf(0)
    var scrollToBottomTick by mutableIntStateOf(0)
    var lastPausedAtMs: Long = 0L
}

@Composable
fun NativeChatScreen(
    activeAgentId: String,
    companions: List<ChatAgent>,
    prefs: HubPrefs,
    gateway: HubGatewayClient,
    isExpanded: Boolean,
    showBackButton: Boolean = true,
    applySystemBarPadding: Boolean = true,
    isVisible: Boolean = true,
    onSwitchAgent: (String) -> Unit,
    onBack: () -> Unit,
    onOpenManageDrawer: (() -> Unit)? = null,
    onOpenVault: (String?) -> Unit,
    onNotify: (String) -> Unit,
    onOpenManageTab: (String) -> Unit = {},
    onQuickAdd: () -> Unit = {},
    onOpenLink: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val chatClient = remember(context, prefs, gateway) { ChatClient(context, prefs, gateway) }

    var agents by remember(companions) { mutableStateOf(companions) }
    val activeAgent = agents.firstOrNull { it.id == activeAgentId }
        ?: ChatAgent(activeAgentId, "Agent", true)
    val isPrimaryAgent = agents.firstOrNull()?.id == activeAgent.id || activeAgent.id == "primary"

    var sessions by remember(activeAgentId) { mutableStateOf<List<ChatSessionSummary>>(emptyList()) }
    var sessionQuery by remember(activeAgentId) { mutableStateOf("") }
    var liveSessionId by remember(activeAgentId) { mutableStateOf<String?>(null) }
    var viewingSessionId by remember(activeAgentId) { mutableStateOf<String?>(null) }
    val currentSessionId = viewingSessionId ?: liveSessionId
    val isLiveSession = viewingSessionId == null || viewingSessionId == liveSessionId

    var sessionView by remember(activeAgentId, currentSessionId) { mutableStateOf<ChatSessionView?>(null) }
    var viewError by remember(activeAgentId, currentSessionId) { mutableStateOf<String?>(null) }
    var liveExtras by remember(activeAgentId) { mutableStateOf<List<ChatTurnItem>>(emptyList()) }
    var pendingSends by remember(activeAgentId) { mutableStateOf<List<ChatPendingSend>>(emptyList()) }

    var linkState by remember(activeAgentId) { mutableStateOf(ChatLinkState.CONNECTING) }
    var linkError by remember(activeAgentId) { mutableStateOf<String?>(null) }
    val live = remember(activeAgentId) { ChatLiveState() }
    var liveModelId by remember(activeAgentId) { mutableStateOf("") }
    var liveModelProvider by remember(activeAgentId) { mutableStateOf("") }
    var liveThinking by remember(activeAgentId) { mutableStateOf("") }
    var browserHint by remember(activeAgentId) { mutableStateOf(false) }
    var serverErrandActive by remember(activeAgentId) { mutableStateOf<Boolean?>(null) }
    var modelsState by remember(activeAgentId) { mutableStateOf<ChatModelsState?>(null) }

    var draft by remember(activeAgentId) { mutableStateOf(prefs.chatDraft(activeAgentId)) }
    var replyQuote by remember(activeAgentId) { mutableStateOf<Pair<String, String>?>(null) }
    var pendingImages by remember(activeAgentId) { mutableStateOf<List<ChatOutgoingImage>>(emptyList()) }
    var pendingFiles by remember(activeAgentId) { mutableStateOf<List<ChatOutgoingFile>>(emptyList()) }
    var busyCardId by remember { mutableStateOf<String?>(null) }
    var busyAction by remember { mutableStateOf(false) }

    var showModelDialog by remember { mutableStateOf(false) }
    var showStatusDialog by remember { mutableStateOf(false) }
    var showHistoryPanel by remember { mutableStateOf(false) }
    var livePanelTarget by remember(activeAgentId) { mutableStateOf<LivePanelTarget?>(null) }
    val showLivePanel = livePanelTarget != null
    var showSlashMenu by remember(activeAgentId) { mutableStateOf(false) }
    var menuTargetText by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingNewSessionIncognito by remember { mutableStateOf<Boolean?>(null) }
    var showDiscardRecordingDialog by remember { mutableStateOf(false) }

    // Hoisted in-memory drafts for SecretAsk cards so LazyColumn scrolling never loses input
    val secretDrafts = remember(activeAgentId) { mutableStateMapOf<String, SecretAskDraft>() }
    DisposableEffect(activeAgentId) {
        onDispose { secretDrafts.clear() }
    }

    // Voice-to-text transcripts keyed by file.path
    val transcripts = remember { mutableStateMapOf<String, String>() }
    val transcribingPaths = remember { mutableStateMapOf<String, Boolean>() }
    val transcriptErrors = remember { mutableStateMapOf<String, String>() }

    // Voice recorder state
    var recording by remember { mutableStateOf(false) }
    var recordSec by remember { mutableIntStateOf(0) }
    var recordFile by remember { mutableStateOf<File?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordStartMs by remember { mutableLongStateOf(0L) }

    fun stopAndReleaseRecorder(cancel: Boolean): Pair<File, Int>? {
        val r = recorder
        val f = recordFile
        val elapsed = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt().coerceAtLeast(1)
        recorder = null
        recordFile = null
        recording = false
        recordSec = 0
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        return if (cancel || f == null || !f.exists() || f.length() == 0L) {
            runCatching { f?.delete() }
            null
        } else {
            f to elapsed
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopAndReleaseRecorder(cancel = true) }
    }

    LaunchedEffect(recording) {
        while (recording) {
            recordSec = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt()
            delay(250L)
        }
    }

    fun startRecording() {
        runCatching {
            val out = File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            mr.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64_000)
                setAudioSamplingRate(24_000)
                setOutputFile(out.absolutePath)
                prepare()
                start()
            }
            recorder = mr
            recordFile = out
            recordStartMs = System.currentTimeMillis()
            recording = true
        }.onFailure {
            onNotify("无法启动录音：${it.message ?: "请检查麦克风权限"}")
            stopAndReleaseRecorder(cancel = true)
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else onNotify("需要麦克风权限才能发送语音消息")
    }

    fun ingestPickedUris(uris: List<Uri>, forceImage: Boolean) {
        if (uris.isEmpty()) return
        live.processingAttachments += uris.size
        scope.launch {
            val addedImgs = mutableListOf<ChatOutgoingImage>()
            val addedFiles = mutableListOf<ChatOutgoingFile>()
            val errors = mutableListOf<String>()
            val curImgCount = pendingImages.size
            val curFileCount = pendingFiles.size
            try {
                withContext(Dispatchers.IO) {
                    for (uri in uris) {
                        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
                        val displayName = queryDisplayName(context, uri).orEmpty()
                        val nameHint = displayName.lowercase(Locale.US)
                        val isImg = forceImage || mime.startsWith("image/") ||
                            nameHint.endsWith(".jpg") || nameHint.endsWith(".jpeg") ||
                            nameHint.endsWith(".png") || nameHint.endsWith(".webp") ||
                            nameHint.endsWith(".gif") || nameHint.endsWith(".heic") || nameHint.endsWith(".heif")
                        if (isImg) {
                            if (curImgCount + addedImgs.size >= 4) {
                                errors.add("最多附带 4 张图片")
                                continue
                            }
                            shrinkImageUri(context, uri, displayName.ifBlank { "photo.jpg" }, mime)
                                .onSuccess { addedImgs.add(it) }
                                .onFailure { e -> errors.add("图片读取失败：${e.message ?: "格式不支持"}") }
                        } else {
                            if (curFileCount + addedFiles.size >= 6) {
                                errors.add("最多附带 6 个文件")
                                continue
                            }
                            readFileUri(context, uri, mime)?.let { addedFiles.add(it) }
                                ?: errors.add("文件读取失败或超过 15 MB")
                        }
                    }
                }
            } finally {
                live.processingAttachments = (live.processingAttachments - uris.size).coerceAtLeast(0)
            }
            if (addedImgs.isNotEmpty()) pendingImages = (pendingImages + addedImgs).take(4)
            if (addedFiles.isNotEmpty()) pendingFiles = (pendingFiles + addedFiles).take(6)
            when {
                errors.isNotEmpty() -> onNotify(errors.distinct().joinToString("；"))
                addedImgs.isNotEmpty() && addedFiles.isEmpty() -> onNotify("已选 ${addedImgs.size} 张照片，点击发送")
                addedFiles.isNotEmpty() && addedImgs.isEmpty() -> onNotify("已选 ${addedFiles.size} 个文件，点击发送")
                addedImgs.isNotEmpty() && addedFiles.isNotEmpty() -> onNotify("已选 ${addedImgs.size} 张照片 · ${addedFiles.size} 个文件")
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(4)) { uris ->
        ingestPickedUris(uris, forceImage = true)
    }
    val legacyPhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        ingestPickedUris(uris, forceImage = true)
    }
    val attachLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        ingestPickedUris(uris, forceImage = false)
    }

    // Load agents list once, preserving richer companion metadata (model/running/queued) from parent
    LaunchedEffect(Unit) {
        chatClient.fetchAgents().onSuccess { fetched ->
            if (fetched.isNotEmpty()) {
                val existingById = agents.associateBy { it.id }
                agents = fetched.map { f ->
                    val prev = existingById[f.id]
                    if (prev != null) {
                        f.copy(
                            model = prev.model,
                            running = prev.running,
                            queued = prev.queued,
                        )
                    } else f
                }
            }
        }
    }

    // Load sessions list
    fun reloadSessions() {
        scope.launch {
            chatClient.fetchSessions(activeAgentId, sessionQuery).onSuccess { sessions = it }
        }
    }
    LaunchedEffect(activeAgentId, sessionQuery) {
        if (sessionQuery.isNotBlank()) delay(250L)
        reloadSessions()
    }

    // Load models state
    LaunchedEffect(activeAgentId, liveModelId) {
        if (activeAgent.live) {
            chatClient.fetchModels(activeAgentId, isPrimaryAgent).onSuccess { modelsState = it }
        }
    }

    // Load transcript tail (explicit params avoid Kotlin local-fun default-arg VerifyError in large @Composable)
    fun reloadTranscript(earlier: Boolean, clearPartialFallback: Boolean, retryOnLag: Boolean) {
        val sid = currentSessionId ?: return
        val reqAgent = activeAgentId
        val myGen = if (earlier) live.transcriptGen else ++live.transcriptGen
        scope.launch {
            val cur = sessionView
            val prevTotal = if (cur != null && cur.summary.id == sid) cur.total else -1
            val before = if (earlier && cur != null && cur.summary.id == sid) cur.from else null
            chatClient.fetchSessionView(reqAgent, sid, limit = 60, before = before)
                .onSuccess { fresh ->
                    if (reqAgent != activeAgentId) return@onSuccess
                    if (!earlier && myGen < live.transcriptGen) return@onSuccess
                    viewError = null
                    sessionView = if (earlier && cur != null && cur.summary.id == sid) {
                        fresh.copy(items = fresh.items + cur.items)
                    } else fresh
                    if (fresh.modelId.isNotBlank() && liveModelId.isBlank()) {
                        liveModelId = fresh.modelId
                        liveModelProvider = fresh.modelProvider
                    }
                    if (fresh.thinkingLevel.isNotBlank() && liveThinking.isBlank()) {
                        liveThinking = fresh.thinkingLevel
                    }
                    if (!earlier && live.awaitingTranscriptClear) {
                        val tail = fresh.items.takeLast(4)
                        val probe = visiblePartial(live.partialText).trim().take(24)
                        val landed = (prevTotal >= 0 && fresh.total > prevTotal) ||
                            (probe.isNotBlank() && tail.any { item ->
                                item is ChatTurnItem.Assistant &&
                                    (item.error?.contains(probe) == true || item.parts.toString().contains(probe))
                            }) ||
                            (live.partialError != null && tail.any { it is ChatTurnItem.Assistant && !it.error.isNullOrBlank() }) ||
                            clearPartialFallback
                        if (landed) {
                            live.partialText = ""
                            live.partialError = null
                            live.awaitingTranscriptClear = false
                        }
                    }
                    // Clear only pending sends that actually landed in transcript (keep unlanded & failed)
                    if (!earlier && pendingSends.isNotEmpty()) {
                        pendingSends = reconcilePendingSends(pendingSends, fresh.items, System.currentTimeMillis())
                    }
                }
                .onFailure {
                    if (reqAgent == activeAgentId && (earlier || myGen >= live.transcriptGen)) {
                        viewError = it.message ?: "无法读取会话"
                    }
                }
        }
        if (retryOnLag && !earlier) {
            scope.launch {
                delay(1_000L)
                if (reqAgent == activeAgentId && (live.awaitingTranscriptClear || pendingSends.any { it.acked && !it.failed })) {
                    reloadTranscript(false, false, false)
                }
                delay(2_200L)
                if (reqAgent == activeAgentId && ((live.awaitingTranscriptClear && !live.running) || pendingSends.any { it.acked && !it.failed })) {
                    reloadTranscript(false, live.awaitingTranscriptClear && !live.running, false)
                }
            }
        }
    }

    LaunchedEffect(activeAgentId, currentSessionId) {
        if (currentSessionId != null) reloadTranscript(false, false, false)
    }

    // Refresh transcript and revive SSE when returning to foreground
    DisposableEffect(context, activeAgentId, activeAgent.live) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> live.lastPausedAtMs = System.currentTimeMillis()
                Lifecycle.Event.ON_RESUME -> {
                    val pausedAt = live.lastPausedAtMs
                    if (pausedAt > 0L) {
                        val awayMs = System.currentTimeMillis() - pausedAt
                        reloadTranscript(false, false, false)
                        if (activeAgent.live && (linkState != ChatLinkState.LIVE || awayMs > 25_000L)) {
                            live.sseReconnectTick += 1
                        }
                    }
                }
                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    // SSE live event stream
    LaunchedEffect(activeAgentId, activeAgent.live, live.sseReconnectTick) {
        if (!activeAgent.live) {
            linkState = ChatLinkState.OFF
            return@LaunchedEffect
        }
        chatClient.streamEvents(
            agentId = activeAgentId,
            onLinkState = { st, err ->
                scope.launch { linkState = st; linkError = err }
            },
            onEvent = { ev ->
                scope.launch {
                    val type = ev.optString("type", "")
                    val at = ev.optString("at", "")
                    when (type) {
                        "hello", "session" -> {
                            val sObj = ev.optJSONObject("session")
                            val sid = sObj?.optString("id", "")?.takeIf { it.isNotBlank() && it != "null" }
                            val sidChanged = sid != null && sid != liveSessionId
                            if (sidChanged) {
                                liveSessionId = sid
                                liveExtras = emptyList()
                                serverErrandActive = null
                                browserHint = false
                            }
                            sObj?.optJSONObject("model")?.let { m ->
                                m.optString("id", "").takeIf { it.isNotBlank() }?.let { liveModelId = it }
                                m.optString("provider", "").takeIf { it.isNotBlank() }?.let { liveModelProvider = it }
                            }
                            sObj?.optString("thinkingLevel", "")?.takeIf { it.isNotBlank() && it != "null" }?.let {
                                liveThinking = it
                            }
                            if (type == "hello") {
                                val wasRunning = live.running
                                live.running = ev.optBoolean("running", false)
                                live.queued = ev.optInt("queued", 0)
                                val serverPartial = ev.optString("partial", "").takeIf { it != "null" }.orEmpty()
                                when {
                                    serverPartial.isNotEmpty() -> {
                                        live.partialText = serverPartial
                                        live.partialError = null
                                        live.awaitingTranscriptClear = false
                                    }
                                    !live.running && (live.partialText.isNotEmpty() || live.partialError != null) -> {
                                        live.awaitingTranscriptClear = true
                                    }
                                    wasRunning && !live.running -> {
                                        live.awaitingTranscriptClear = true
                                    }
                                }
                                // Always refresh transcript on reconnect to the same session so missed replies appear
                                if (!sidChanged && sid != null) {
                                    reloadTranscript(false, false, true)
                                }
                                serverErrandActive = ev.has("errand") && !ev.isNull("errand")
                                val cardsArr = ev.optJSONArray("cards")
                                if (cardsArr != null) {
                                    val incoming = mutableListOf<ChatTurnItem>()
                                    for (i in 0 until cardsArr.length()) {
                                        ChatCard.fromJson(cardsArr.optJSONObject(i))?.let { c ->
                                            val cardAt = c.createdAt.ifBlank { at }
                                            incoming.add(ChatTurnItem.CardMsg(c.cardId, cardAt, c))
                                        }
                                    }
                                    if (incoming.isNotEmpty()) liveExtras = mergeExtras(liveExtras, incoming)
                                }
                            }
                        }
                        "status" -> {
                            live.running = ev.optBoolean("running", false)
                            live.queued = ev.optInt("queued", 0)
                            if (!live.running) {
                                live.liveTools = emptyList()
                                if (live.partialText.isNotEmpty() || live.partialError != null) {
                                    live.awaitingTranscriptClear = true
                                }
                                reloadTranscript(false, false, true)
                                reloadSessions()
                            }
                        }
                        "delta" -> {
                            if (live.awaitingTranscriptClear) {
                                live.partialText = ""
                                live.partialError = null
                                live.awaitingTranscriptClear = false
                            }
                            live.partialText += ev.optString("text", "")
                        }
                        "tool" -> {
                            val name = ev.optString("name", "")
                            if (name in setOf("agent_browser", "agent_desktop", "agent_computer")) browserHint = true
                            if (ev.optString("phase") == "start" && name.isNotBlank()) {
                                live.liveTools = live.liveTools + name
                            } else {
                                reloadTranscript(false, false, false)
                            }
                        }
                        "assistant", "user", "reset" -> {
                            if (type == "assistant") {
                                val evText = ev.optString("text", "").takeIf { it != "null" }.orEmpty().trim()
                                val evErr = ev.optString("error", "").takeIf { it != "null" }.orEmpty().trim().ifBlank { null }
                                if (evText.isNotBlank()) live.partialText = evText
                                if (evErr != null) {
                                    live.partialError = evErr
                                    onNotify("回复异常：$evErr")
                                }
                                live.liveTools = emptyList()
                                live.awaitingTranscriptClear = true
                                reloadTranscript(false, false, true)
                            } else if (type == "reset") {
                                live.partialText = ""
                                live.partialError = null
                                live.awaitingTranscriptClear = false
                                live.liveTools = emptyList()
                                liveExtras = emptyList()
                                serverErrandActive = false
                                browserHint = false
                                reloadTranscript(false, false, true)
                            } else {
                                if (ev.optString("source") == "web" && pendingSends.isNotEmpty()) {
                                    val evText = ev.optString("text", "").trim()
                                    val evImgs = ev.optInt("images", 0)
                                    var marked = false
                                    pendingSends = pendingSends.map { p ->
                                        if (!marked && !p.failed && (
                                                (p.text.isNotBlank() && (evText == p.text.trim() || evText.startsWith(p.text.trim()))) ||
                                                    (p.text.isBlank() && p.imageCount > 0 && (evImgs > 0 || evText.contains("图片")))
                                                )
                                        ) {
                                            marked = true
                                            p.copy(acked = true, queued = false)
                                        } else p
                                    }
                                }
                                reloadTranscript(false, false, true)
                            }
                        }
                        "notice", "progress" -> {
                            val ref = ev.optString("ref", "").takeIf { it.isNotBlank() && it != "null" }
                            val key = if (type == "progress" && ref != null) "progress-$ref" else "n-${System.nanoTime()}"
                            val item = ChatTurnItem.Notice(key, at, ev.optString("text", ""), ref)
                            liveExtras = mergeExtras(liveExtras, listOf(item))
                        }
                        "file" -> {
                            val item = ChatTurnItem.FileMsg(
                                id = "f-${System.nanoTime()}",
                                at = at,
                                file = com.jason.homehub.data.ChatSentFile(
                                    kind = ev.optString("kind", "document"),
                                    path = ev.optString("path", ""),
                                    name = ev.optString("name", "文件"),
                                    caption = ev.optString("caption", "").takeIf { it.isNotBlank() && it != "null" },
                                ),
                            )
                            liveExtras = liveExtras + item
                        }
                        "card" -> {
                            ChatCard.fromJson(ev.optJSONObject("card"))?.let { c ->
                                val cardAt = c.createdAt.ifBlank { at }
                                liveExtras = mergeExtras(liveExtras, listOf(ChatTurnItem.CardMsg(c.cardId, cardAt, c)))
                                if (c is ChatCard.Errand) serverErrandActive = c.isActive
                            }
                        }
                        "card_update" -> {
                            val cid = ev.optString("cardId", "")
                            val patch = ev.optJSONObject("patch")
                            if (cid.isNotBlank() && patch != null) {
                                val enriched = JSONObject(patch.toString())
                                if (enriched.optString("updatedAt", "").let { it.isBlank() || it == "null" } && at.isNotBlank()) {
                                    enriched.put("updatedAt", at)
                                }
                                val hasInExtras = liveExtras.any { it is ChatTurnItem.CardMsg && it.card.cardId == cid }
                                val baseList = if (hasInExtras) {
                                    liveExtras
                                } else {
                                    val fromView = sessionView?.items?.firstOrNull { it is ChatTurnItem.CardMsg && it.card.cardId == cid }
                                    if (fromView != null) liveExtras + fromView else liveExtras
                                }
                                liveExtras = patchCardStatus(baseList, cid, enriched)
                                if (cid.startsWith("errand:")) {
                                    val st = enriched.optString("status", "")
                                    if (st in ERRAND_TERMINAL_STATUSES) serverErrandActive = false
                                    else if (st in ERRAND_ACTIVE_STATUSES) serverErrandActive = true
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    // Combined timeline items (chronologically merged with newer card fields winning, duplicate-safe IDs)
    val displayItems by remember(sessionView, liveExtras, isLiveSession) {
        derivedStateOf {
            val base = sessionView?.items.orEmpty()
            val merged = if (!isLiveSession) base else mergeTurnItems(base, liveExtras)
            dedupeTurnItemIds(
                merged.filterNot { it is ChatTurnItem.Assistant && it.parts.isEmpty() && it.error.isNullOrBlank() },
            )
        }
    }

    val activeErrand = remember(displayItems, serverErrandActive) {
        if (serverErrandActive == false) null
        else displayItems.filterIsInstance<ChatTurnItem.CardMsg>()
            .map { it.card }
            .filterIsInstance<ChatCard.Errand>()
            .lastOrNull { it.isActive }
    }

    LaunchedEffect(activeAgentId, displayItems, live.running, live.queued, serverErrandActive, isLiveSession) {
        if (isPrimaryAgent && isLiveSession) {
            val cards = displayItems.filterIsInstance<ChatTurnItem.CardMsg>().map { it.card }
            AgentLiveStateBus.publish(
                AgentLiveCardsSnapshot(
                    agentId = activeAgentId,
                    cards = cards,
                    running = live.running,
                    queued = live.queued,
                    errandActive = activeErrand != null || serverErrandActive == true,
                    fetchedAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    val listState = rememberLazyListState()
    val isAtBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total == 0) return@derivedStateOf true
            val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            if (lastVisible.index < total - 1) return@derivedStateOf false
            val itemBottom = lastVisible.offset + lastVisible.size
            val viewportBottom = info.viewportEndOffset - info.afterContentPadding
            itemBottom <= viewportBottom + 48
        }
    }
    var userScrolledUp by remember(activeAgentId, currentSessionId) { mutableStateOf(false) }

    LaunchedEffect(listState, activeAgentId, currentSessionId) {
        snapshotFlow { listState.isScrollInProgress to isAtBottom }
            .collect { (scrolling, atBottom) ->
                if (scrolling && !atBottom) {
                    userScrolledUp = true
                } else if (atBottom) {
                    userScrolledUp = false
                }
            }
    }

    // Throttled streaming auto-scroll: sticks to true bottom unless user scrolled up or is actively dragging
    LaunchedEffect(listState, activeAgentId, currentSessionId) {
        var lastScrollAtMs = 0L
        snapshotFlow {
            Triple(displayItems.size + pendingSends.size, live.partialText.length, live.running)
        }.collect {
            val total = listState.layoutInfo.totalItemsCount
            if (total <= 0 || userScrolledUp || listState.isScrollInProgress) return@collect
            val now = System.currentTimeMillis()
            val wait = 90L - (now - lastScrollAtMs)
            if (wait > 0L) delay(wait)
            if (!userScrolledUp && !listState.isScrollInProgress) {
                val curTotal = listState.layoutInfo.totalItemsCount
                if (curTotal > 0) {
                    runCatching { listState.scrollToItem(curTotal - 1, Int.MAX_VALUE) }
                    lastScrollAtMs = System.currentTimeMillis()
                }
            }
        }
    }

    LaunchedEffect(live.scrollToBottomTick) {
        if (live.scrollToBottomTick > 0) {
            userScrolledUp = false
            delay(40L)
            val count = listState.layoutInfo.totalItemsCount
            if (count > 0) runCatching { listState.scrollToItem(count - 1, Int.MAX_VALUE) }
        }
    }

    // Layered BackHandler: livePanelTarget -> showHistoryPanel -> showSlashMenu -> recording (confirm)
    // Prevents accidental back gesture from exiting chat and tearing down SSE.
    BackHandler(enabled = isVisible && (livePanelTarget != null || showHistoryPanel || showSlashMenu || recording)) {
        when {
            livePanelTarget != null -> livePanelTarget = null
            showHistoryPanel -> showHistoryPanel = false
            showSlashMenu -> showSlashMenu = false
            recording -> showDiscardRecordingDialog = true
        }
    }

    fun dispatchPending(
        pending: ChatPendingSend,
        imgs: List<ChatOutgoingImage>,
        fls: List<ChatOutgoingFile>,
        voice: ChatOutgoingVoice?,
    ) {
        val cid = pending.clientId
        scope.launch {
            chatClient.sendMessage(activeAgentId, currentSessionId, cid, pending.text, imgs, fls, voice)
                .onSuccess { ack ->
                    pendingSends = pendingSends.map {
                        if (it.clientId == cid) {
                            it.copy(
                                acked = true,
                                queued = ack.queued > 0 && live.running,
                                failed = false,
                                error = null,
                                retryImages = emptyList(),
                                retryFiles = emptyList(),
                                retryVoice = null,
                            )
                        } else it
                    }
                    delay(300L)
                    reloadTranscript(false, false, true)
                }
                .onFailure { err ->
                    val msg = err.message ?: "发送失败"
                    pendingSends = pendingSends.map {
                        if (it.clientId == cid) it.copy(failed = true, error = msg) else it
                    }
                    onNotify("发送失败：$msg")
                }
        }
    }

    fun stopReply() {
        showSlashMenu = false
        scope.launch {
            chatClient.postAction(activeAgentId, "stop")
                .onSuccess { onNotify("已发送停止指令") }
                .onFailure { onNotify(it.message ?: "停止失败") }
        }
    }

    fun startNewSession(incognito: Boolean) {
        if (busyAction) {
            onNotify("正在执行其他会话操作，请稍候")
            return
        }
        showSlashMenu = false
        scope.launch {
            busyAction = true
            val body = JSONObject().apply { if (incognito) put("incognito", true) }
            chatClient.postAction(activeAgentId, "new", body)
                .onSuccess { res ->
                    val sid = res.optJSONObject("session")?.optString("id", "")
                    if (!sid.isNullOrBlank()) liveSessionId = sid
                    viewingSessionId = null
                    liveExtras = emptyList()
                    serverErrandActive = false
                    browserHint = false
                    reloadSessions()
                    reloadTranscript(false, false, false)
                    val firstLine = res.optNonBlank("notice")
                        ?.lineSequence()
                        ?.firstOrNull { it.isNotBlank() }
                        ?.trim()
                    onNotify(firstLine ?: if (incognito) "已开启无痕新会话" else "已开启新会话")
                }
                .onFailure { onNotify(it.message ?: "开启失败") }
            busyAction = false
        }
    }

    fun compactSession(instructions: String) {
        if (busyAction) {
            onNotify("正在执行其他会话操作，请稍候")
            return
        }
        if (!isLiveSession || !activeAgent.live) {
            onNotify("请先切回当前活跃会话再压缩上下文")
            return
        }
        showSlashMenu = false
        val sid = liveSessionId
        val cleanInstructions = instructions.trim()
        scope.launch {
            busyAction = true
            onNotify("正在压缩会话上下文…")
            val body = JSONObject().apply {
                if (cleanInstructions.isNotEmpty()) put("instructions", cleanInstructions)
                if (!sid.isNullOrBlank()) put("sessionId", sid)
            }
            chatClient.postAction(activeAgentId, "compact", body)
                .onSuccess { res ->
                    val notice = res.optNonBlank("notice") ?: "会话上下文已压缩。"
                    val firstLine = notice.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "会话上下文已压缩。"
                    onNotify(firstLine)
                    reloadTranscript(false, false, true)
                    reloadSessions()
                }
                .onFailure { err ->
                    val raw = err.message.orEmpty()
                    val msg = if (raw.contains("HTTP 404") || raw.contains("HTTP 501")) {
                        "网关暂不支持原生上下文压缩，请先更新 NAS 端控制台与代理网关"
                    } else {
                        raw.ifBlank { "压缩失败" }
                    }
                    onNotify(msg)
                }
            busyAction = false
        }
    }

    fun sendCurrent(voice: ChatOutgoingVoice?) {
        val rawText = draft.trim()
        val quotedPrefix = replyQuote?.let { (_, qt) ->
            qt.trim().lines().take(4).joinToString("\n") { "> $it" } + "\n\n"
        }.orEmpty()
        val fullText = (quotedPrefix + rawText).trim()
        if (fullText.isEmpty() && pendingImages.isEmpty() && pendingFiles.isEmpty() && voice == null) return

        if (voice == null && pendingImages.isEmpty() && pendingFiles.isEmpty() && replyQuote == null) {
            val slash = parseSessionSlashCommand(rawText)
            if (slash != null) {
                draft = ""
                prefs.setChatDraft(activeAgentId, "")
                showSlashMenu = false
                when (slash.command) {
                    "compact" -> compactSession(slash.args)
                    "new" -> pendingNewSessionIncognito = isIncognitoSlashArg(slash.args)
                    "stop" -> stopReply()
                    "model" -> showModelDialog = true
                    "sessions" -> {
                        showHistoryPanel = true
                        if (!isExpanded) livePanelTarget = null
                    }
                    "status" -> showStatusDialog = true
                    "live" -> {
                        livePanelTarget = if (livePanelTarget != null) null else LivePanelTarget.DirectInput
                        if (livePanelTarget != null && !isExpanded) showHistoryPanel = false
                    }
                    "todo" -> onQuickAdd()
                }
                return
            }
        }

        val imgs = pendingImages
        val fls = pendingFiles
        val cid = UUID.randomUUID().toString().replace("-", "")
        val note = buildList {
            if (imgs.isNotEmpty()) add("图片 ${imgs.size} 张")
            fls.forEach { add("附件 ${it.name}") }
            if (voice != null) add("语音 ${voice.durationSec} 秒")
        }.joinToString(" · ")
        val nowMs = System.currentTimeMillis()
        val nowHhmm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs))
        val knownIds = sessionView?.items.orEmpty()
            .filterIsInstance<ChatTurnItem.User>()
            .takeLast(30)
            .map { it.id }
            .toSet()

        draft = ""
        prefs.setChatDraft(activeAgentId, "")
        replyQuote = null
        pendingImages = emptyList()
        pendingFiles = emptyList()
        showSlashMenu = false

        val pending = ChatPendingSend(
            clientId = cid,
            text = fullText,
            note = note,
            at = nowHhmm,
            sentAtMs = nowMs,
            knownUserIds = knownIds,
            imageCount = imgs.size,
            fileCount = fls.size,
            isVoice = voice != null,
            retryImages = imgs,
            retryFiles = fls,
            retryVoice = voice,
        )
        pendingSends = pendingSends + pending
        live.scrollToBottomTick += 1
        dispatchPending(pending, imgs, fls, voice)
    }

    fun triggerCardAction(cardId: String, act: String, onComplete: ((Boolean) -> Unit)? = null) {
        if (busyCardId != null) {
            onComplete?.invoke(false)
            return
        }
        val targetCard = liveExtras.asReversed()
            .filterIsInstance<ChatTurnItem.CardMsg>()
            .firstOrNull { it.card.cardId == cardId }?.card
            ?: sessionView?.items?.asReversed()
                ?.filterIsInstance<ChatTurnItem.CardMsg>()
                ?.firstOrNull { it.card.cardId == cardId }?.card
        if (shouldBlockExpiredCardAction(cardExpiresAtOrNull(targetCard), act)) {
            onNotify("该交互卡片已过期，无法提交")
            reloadTranscript(false, false, false)
            onComplete?.invoke(false)
            return
        }
        busyCardId = cardId
        scope.launch {
            var succeeded = false
            chatClient.postAction(activeAgentId, "card-action", JSONObject().put("cardId", cardId).put("action", act))
                .onSuccess { res ->
                    succeeded = true
                    val nextStatus = res.optNonBlank("status")
                        ?: when (act) {
                            "approve" -> "approved"
                            "confirm" -> "confirmed"
                            "deny" -> "denied"
                            "enter" -> "active"
                            "decline" -> "declined"
                            "exit" -> "exited"
                            "stop", "cancel" -> "cancelled"
                            "skip" -> "skipped"
                            "done" -> "done"
                            else -> null
                        }
                    val resultText = res.optNonBlank("text") ?: res.optNonBlank("error")
                    val taskId = res.optNonBlank("taskId")
                    if (nextStatus != null) {
                        val patch = JSONObject()
                            .put("status", nextStatus)
                            .put("resolvedBy", "web")
                            .put("updatedAt", Instant.now().toString())
                        if (resultText != null) patch.put("resultText", resultText)
                        if (taskId != null) patch.put("taskId", taskId)
                        val hasInExtras = liveExtras.any { it is ChatTurnItem.CardMsg && it.card.cardId == cardId }
                        val baseList = if (hasInExtras) {
                            liveExtras
                        } else {
                            val fromView = sessionView?.items?.firstOrNull { it is ChatTurnItem.CardMsg && it.card.cardId == cardId }
                            if (fromView != null) liveExtras + fromView else liveExtras
                        }
                        liveExtras = patchCardStatus(baseList, cardId, patch)
                        if (cardId.startsWith("errand:") && nextStatus in ERRAND_TERMINAL_STATUSES) {
                            serverErrandActive = false
                        }
                    }
                    if (resultText != null) {
                        onNotify(resultText)
                    } else if (act == "confirm") {
                        onNotify("已确认执行")
                    } else if (act == "cancel") {
                        onNotify("已取消")
                    }
                    reloadTranscript(false, false, false)
                }
                .onFailure { err ->
                    onNotify(err.message ?: "操作失败")
                    reloadTranscript(false, false, false)
                }
            busyCardId = null
            onComplete?.invoke(succeeded)
        }
    }

    fun sendTextDirect(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val cid = UUID.randomUUID().toString().replace("-", "")
        val nowMs = System.currentTimeMillis()
        val nowHhmm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs))
        val knownIds = sessionView?.items.orEmpty()
            .filterIsInstance<ChatTurnItem.User>()
            .takeLast(30)
            .map { it.id }
            .toSet()
        showSlashMenu = false
        val pending = ChatPendingSend(
            clientId = cid,
            text = clean,
            note = "",
            at = nowHhmm,
            sentAtMs = nowMs,
            knownUserIds = knownIds,
        )
        pendingSends = pendingSends + pending
        live.scrollToBottomTick += 1
        dispatchPending(pending, emptyList(), emptyList(), null)
    }

    fun prefillDraft(prefix: String) {
        draft = prefix
        prefs.setChatDraft(activeAgentId, prefix)
        showSlashMenu = false
    }

    fun stepAgent(delta: Int) {
        if (agents.size <= 1) return
        val idx = agents.indexOfFirst { it.id == activeAgentId }.coerceAtLeast(0)
        val next = agents[(idx + delta + agents.size) % agents.size]
        onSwitchAgent(next.id)
    }

    // Root container: IME-safe so keyboard smoothly lifts the composer
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperBg)
            .then(
                if (applySystemBarPadding) {
                    Modifier.statusBarsPadding().navigationBarsPadding()
                } else {
                    Modifier
                },
            )
            .imePadding(),
    ) {
        // Optional left session history rail on unfolded foldable
        if (isExpanded && showHistoryPanel) {
            SessionHistoryPane(
                sessions = sessions,
                liveSessionId = liveSessionId,
                openSessionId = currentSessionId,
                query = sessionQuery,
                onQueryChange = { sessionQuery = it },
                onPick = { sid -> viewingSessionId = if (sid == liveSessionId) null else sid },
                onClose = { showHistoryPanel = false },
                modifier = Modifier.width(240.dp).fillMaxHeight(),
            )
            VerticalDivider(color = LineColor)
        }

        // Main Chat Column
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Compact 52dp Paper-Letter header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(PaperBg)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (showBackButton) {
                        IconButton(onClick = onBack, modifier = Modifier.size(42.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回总览", tint = InkColor)
                        }
                    }
                    val pillCompanions = remember(agents, activeAgentId, liveModelId, live.running, live.queued, linkState) {
                        agents.map { a ->
                            if (a.id == activeAgentId) {
                                a.copy(
                                    live = linkState == ChatLinkState.LIVE || a.live,
                                    model = liveModelId.ifBlank { a.model },
                                    running = live.running,
                                    queued = live.queued,
                                )
                            } else a
                        }
                    }
                    SwipeableAgentPill(
                        agentName = activeAgent.name,
                        isLive = linkState == ChatLinkState.LIVE || activeAgent.live,
                        canSwitch = agents.size > 1,
                        onStep = ::stepAgent,
                        companions = pillCompanions,
                        activeAgentId = activeAgentId,
                        onSelectAgent = onSwitchAgent,
                    )
                    Text(
                        text = linkState.label,
                        fontSize = 11.sp,
                        color = if (linkState == ChatLinkState.DOWN) VermilionMark else MutedColor,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    // Live browser / desktop screen button
                    if (isLiveSession && activeAgent.live) {
                        val pulse = activeErrand != null || browserHint
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (showLivePanel) NavyAccent else if (pulse) VermilionSoft else SoftPanelBg,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 40.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    livePanelTarget = if (livePanelTarget != null) null else LivePanelTarget.DirectInput
                                    if (livePanelTarget != null && !isExpanded) showHistoryPanel = false
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier = Modifier.size(6.dp).clip(CircleShape).background(
                                        if (showLivePanel) OnAccentColor else if (pulse) VermilionMark else MutedColor,
                                    ),
                                )
                                Text(
                                    text = "画面",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (showLivePanel) OnAccentColor else InkColor,
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            showHistoryPanel = !showHistoryPanel
                            if (showHistoryPanel && !isExpanded) livePanelTarget = null
                        },
                        modifier = Modifier.size(42.dp),
                    ) {
                        Icon(Icons.Default.History, contentDescription = "历史会话", tint = InkColor, modifier = Modifier.size(20.dp))
                    }
                    if (onOpenManageDrawer != null) {
                        IconButton(
                            onClick = onOpenManageDrawer,
                            modifier = Modifier.size(42.dp),
                        ) {
                            Icon(Icons.Default.Settings, contentDescription = "管理与总览", tint = InkColor, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                // Slim model / thinking / context token ribbon
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PaperBg)
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val modelShort = liveModelId.substringAfterLast('/').ifBlank { "模型" }
                    val ctxText = sessionView?.contextTokens?.let { " · ${formatTokensShort(it)}" }.orEmpty()
                    val thinkText = liveThinking.takeIf { it.isNotBlank() }?.let { " / $it" }.orEmpty()
                    Text(
                        text = "$modelShort$thinkText$ctxText",
                        fontSize = 11.5.sp,
                        color = MutedColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable(enabled = isLiveSession) { showModelDialog = true },
                    )
                    if (isLiveSession && activeAgent.live) {
                        Text(
                            text = "新会话",
                            fontSize = 11.5.sp,
                            color = NavyAccent,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable(enabled = !busyAction) { pendingNewSessionIncognito = false }.padding(start = 8.dp),
                        )
                    }
                }
                HorizontalDivider(color = LineColor)

                // Messages List
                Box(modifier = Modifier.weight(1f).fillMaxWidth().background(ChatCanvasBg)) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val sv = sessionView
                        if (sv != null && sv.from > 0) {
                            item(key = "load_earlier") {
                                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    TextButton(onClick = { reloadTranscript(true, false, false) }) {
                                        Text("加载更早消息（还有 ${sv.from} 条）", fontSize = 12.sp, color = NavyAccent)
                                    }
                                }
                            }
                        }
                        if (viewError != null) {
                            item(key = "view_err") {
                                Text(viewError!!, fontSize = 12.5.sp, color = VermilionMark, modifier = Modifier.padding(8.dp))
                            }
                        }
                        if (currentSessionId == null && linkState == ChatLinkState.CONNECTING) {
                            item(key = "connecting") {
                                Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = NavyAccent)
                                }
                            }
                        }

                        items(displayItems, key = { it.id }) { item ->
                            when (item) {
                                is ChatTurnItem.User -> UserMessageRow(
                                    item = item,
                                    agentId = activeAgentId,
                                    sessionId = currentSessionId,
                                    chatClient = chatClient,
                                    onQuote = { txt ->
                                        replyQuote = (if (item.system) "系统汇报" else "我") to txt
                                    },
                                    onLongPress = { txt ->
                                        menuTargetText = (if (item.system) "系统汇报" else "我") to txt
                                    },
                                )
                                is ChatTurnItem.Assistant -> AssistantMessageRow(
                                    item = item,
                                    agentId = activeAgentId,
                                    sessionId = currentSessionId,
                                    chatClient = chatClient,
                                    agentName = activeAgent.name,
                                    onQuote = { t -> replyQuote = activeAgent.name to t },
                                    onLongPress = { t -> menuTargetText = activeAgent.name to t },
                                    onCopied = { onNotify("已复制代码") },
                                    onOpenLink = onOpenLink,
                                    onNotify = onNotify,
                                )
                                is ChatTurnItem.Notice -> Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    val isShort = !item.text.contains('\n') && item.text.length <= 20
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (isShort) InkColor.copy(alpha = 0.07f) else SoftPanelBg,
                                        border = if (isShort) null else BorderStroke(1.dp, LineColor.copy(alpha = 0.75f)),
                                        modifier = if (isShort) Modifier else Modifier.fillMaxWidth(0.94f),
                                    ) {
                                        Text(
                                            text = item.text,
                                            fontSize = if (isShort) 11.5.sp else 12.sp,
                                            lineHeight = 18.sp,
                                            softWrap = true,
                                            color = MutedColor,
                                            modifier = Modifier.padding(
                                                horizontal = if (isShort) 12.dp else 14.dp,
                                                vertical = if (isShort) 5.dp else 10.dp,
                                            ),
                                        )
                                    }
                                }
                                is ChatTurnItem.FileMsg -> {
                                    val tLabel = formatChatTimeHhmm(item.at)
                                    when (item.file.kind) {
                                        "voice" -> VoiceMessageBubble(
                                            file = item.file,
                                            timeLabel = tLabel,
                                            client = chatClient,
                                            transcript = transcripts[item.file.path],
                                            transcribing = transcribingPaths[item.file.path] == true,
                                            transcriptError = transcriptErrors[item.file.path],
                                            onTranscribe = {
                                                scope.launch {
                                                    transcribingPaths[item.file.path] = true
                                                    transcriptErrors.remove(item.file.path)
                                                    chatClient.transcribeVoice(activeAgentId, item.file.path)
                                                        .onSuccess { txt -> transcripts[item.file.path] = txt }
                                                        .onFailure { err ->
                                                            transcriptErrors[item.file.path] = err.message ?: "转文字失败"
                                                        }
                                                    transcribingPaths[item.file.path] = false
                                                }
                                            },
                                            onCopy = { txt -> copyToClipboard(context, txt); onNotify("已复制转写内容") },
                                        )
                                        "photo" -> ImageMessageBubble(item.file, tLabel, chatClient)
                                        else -> DocumentMessageBubble(item.file, tLabel, chatClient, onNotify)
                                    }
                                }
                                is ChatTurnItem.CardMsg -> Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    ChatStructuredCard(
                                        card = item.card,
                                        chatClient = chatClient,
                                        isLive = isLiveSession && activeAgent.live,
                                        busyCardId = busyCardId,
                                        secretDrafts = secretDrafts,
                                        onCardAction = ::triggerCardAction,
                                        onSecretFulfilled = { cid, lbl, tail, saved ->
                                            val patch = JSONObject()
                                                .put("status", "fulfilled")
                                                .put("label", lbl)
                                                .put("saved", saved)
                                                .put("updatedAt", Instant.now().toString())
                                            if (!tail.isNullOrBlank()) patch.put("tail", tail)
                                            val hasInExtras = liveExtras.any { it is ChatTurnItem.CardMsg && it.card.cardId == cid }
                                            val baseList = if (hasInExtras) {
                                                liveExtras
                                            } else {
                                                val fromView = sessionView?.items?.firstOrNull { it is ChatTurnItem.CardMsg && it.card.cardId == cid }
                                                if (fromView != null) liveExtras + fromView else liveExtras
                                            }
                                            liveExtras = patchCardStatus(baseList, cid, patch)
                                            onNotify("已安全交给代理")
                                            reloadTranscript(false, false, false)
                                        },
                                        onOpenTakeoverViewer = { tool, url, title, takeoverCtx ->
                                            livePanelTarget = resolveTakeoverViewerTarget(tool, url, title, takeoverCtx)
                                            if (!isExpanded) showHistoryPanel = false
                                        },
                                        onOpenVault = onOpenVault,
                                    )
                                }
                            }
                        }

                        // Pending outgoing sends
                        if (isLiveSession) {
                            items(pendingSends, key = { "p-${it.clientId}" }) { p ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    Surface(
                                        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp),
                                        color = if (p.acked && !p.failed) ChatMeBubble else ChatMeBubble.copy(alpha = 0.78f),
                                        border = BorderStroke(1.dp, if (p.failed) VermilionMark else ChatMeBorder),
                                        modifier = Modifier.fillMaxWidth(0.80f),
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            if (p.note.isNotBlank()) Text(p.note, fontSize = 11.5.sp, color = NavyAccent)
                                            if (p.text.isNotBlank()) Text(p.text, fontSize = 14.sp, color = InkColor, lineHeight = 20.sp)
                                            if (p.failed) {
                                                Text(
                                                    text = "发送失败 · ${p.error.orEmpty()}",
                                                    fontSize = 11.sp,
                                                    color = VermilionMark,
                                                )
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                    modifier = Modifier.align(Alignment.End).padding(top = 2.dp),
                                                ) {
                                                    Text(
                                                        text = "删除",
                                                        fontSize = 11.5.sp,
                                                        color = MutedColor,
                                                        modifier = Modifier.clickable {
                                                            pendingSends = pendingSends.filterNot { it.clientId == p.clientId }
                                                        },
                                                    )
                                                    Text(
                                                        text = "重试",
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = NavyAccent,
                                                        modifier = Modifier.clickable {
                                                            val retrying = p.copy(failed = false, error = null)
                                                            pendingSends = pendingSends.map { if (it.clientId == p.clientId) retrying else it }
                                                            dispatchPending(retrying, p.retryImages, p.retryFiles, p.retryVoice)
                                                        },
                                                    )
                                                }
                                            } else {
                                                val statusText = when {
                                                    p.acked && p.queued -> "已送达 · 排队中 ${p.at}"
                                                    p.acked -> "已送达 ${p.at}"
                                                    else -> "发送中… ${p.at}"
                                                }
                                                Text(
                                                    text = statusText,
                                                    fontSize = 10.5.sp,
                                                    color = MutedColor,
                                                    modifier = Modifier.align(Alignment.End),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Live streaming partial bubble
                        if (isLiveSession && (live.partialText.isNotEmpty() || live.partialError != null || live.liveTools.isNotEmpty() || live.running)) {
                            item(key = "live_partial") {
                                val shownPartial = remember(live.partialText) { visiblePartial(live.partialText) }
                                Surface(
                                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 5.dp),
                                    color = CardBg,
                                    border = BorderStroke(1.dp, if (live.partialError != null) VermilionMark else LineColor),
                                    modifier = Modifier.fillMaxWidth(0.88f),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (live.liveTools.isNotEmpty()) {
                                            Text(
                                                text = "正在调用：${live.liveTools.takeLast(4).joinToString(" · ")}",
                                                fontSize = 11.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = NavyAccent,
                                            )
                                        }
                                        if (shownPartial.isNotEmpty()) {
                                            ChatMarkdownText(
                                                text = shownPartial,
                                                textColor = InkColor,
                                                onCopied = { onNotify("已复制代码") },
                                                onOpenLink = onOpenLink,
                                            )
                                        } else if (live.partialError == null) {
                                            Text("${activeAgent.name}正在思考…", fontSize = 13.sp, color = MutedColor)
                                        }
                                        val pe = live.partialError
                                        if (pe != null) {
                                            Text("回复异常：$pe", fontSize = 12.sp, color = VermilionMark)
                                        }
                                        if (live.awaitingTranscriptClear && shownPartial.isNotEmpty()) {
                                            Text("同步中…", fontSize = 10.5.sp, color = MutedColor, modifier = Modifier.align(Alignment.End))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Floating "↓ 回到最新" capsule pill
                    if ((!isAtBottom || userScrolledUp) && listState.layoutInfo.totalItemsCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = CardBg,
                            border = BorderStroke(1.dp, NavyAccent.copy(alpha = 0.35f)),
                            shadowElevation = 3.dp,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(12.dp)
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    userScrolledUp = false
                                    scope.launch {
                                        val last = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                        listState.scrollToItem(last, Int.MAX_VALUE)
                                    }
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = "回到最新",
                                    tint = NavyAccent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "回到最新",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NavyAccent,
                                )
                            }
                        }
                    }
                }

                // Active errand sticky micro strip
                if (activeErrand != null && isLiveSession) {
                    HorizontalDivider(color = LineColor)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PaperBg)
                            .clickable {
                                livePanelTarget = LivePanelTarget.DirectInput
                                if (!isExpanded) showHistoryPanel = false
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(NavyAccent))
                        Text(
                            text = "差事 #${activeErrand.errandId} 进行中 · ${activeErrand.task}",
                            fontSize = 12.sp,
                            color = InkColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("查看", fontSize = 12.sp, color = NavyAccent, fontWeight = FontWeight.Medium)
                    }
                }

                // Composer or Read-Only Banner
                HorizontalDivider(color = LineColor)
                if (!isLiveSession || !activeAgent.live) {
                    Row(
                        modifier = Modifier.fillMaxWidth().background(PaperBg).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = if (activeAgent.live) "这是旧会话，只能看。" else "${activeAgent.name}未接入实时通道，只能看记录。",
                            fontSize = 13.sp,
                            color = MutedColor,
                        )
                        if (activeAgent.live) {
                            Text(
                                text = " 回到当前会话",
                                fontSize = 13.sp,
                                color = NavyAccent,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { viewingSessionId = null },
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxWidth().background(PaperBg)) {
                        // Queued / Running bar
                        if (live.running || live.queued > 0) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (live.queued > 0) "生成中 · 排队 ${live.queued} 条" else "生成中（仍可继续发消息排队）",
                                    fontSize = 11.5.sp,
                                    color = MutedColor,
                                    modifier = Modifier.weight(1f),
                                )
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 56.dp, minHeight = 40.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { stopReply() }
                                        .padding(horizontal = 12.dp),
                                ) {
                                    Text(
                                        text = "停止",
                                        fontSize = 12.5.sp,
                                        color = VermilionMark,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            HorizontalDivider(color = LineColor)
                        }

                        // TG-style grouped scrollable command & action menu
                        if (showSlashMenu) {
                            fun clearSlashIfAlone() {
                                val t = draft.trim()
                                if (t == "/" || (t.startsWith("/") && !t.any { it.isWhitespace() })) {
                                    draft = ""
                                    prefs.setChatDraft(activeAgentId, "")
                                }
                            }
                            ChatTgCommandMenu(
                                agentName = activeAgent.name,
                                running = live.running || live.queued > 0,
                                livePanelOpen = showLivePanel,
                                isPrimaryAgent = isPrimaryAgent,
                                filterQuery = draft,
                                onDismiss = { showSlashMenu = false },
                                onNewSession = { clearSlashIfAlone(); showSlashMenu = false; pendingNewSessionIncognito = false },
                                onCompactSession = { clearSlashIfAlone(); compactSession("") },
                                onStopReply = { clearSlashIfAlone(); stopReply() },
                                onOpenModel = { clearSlashIfAlone(); showSlashMenu = false; showModelDialog = true },
                                onOpenSessions = {
                                    clearSlashIfAlone()
                                    showSlashMenu = false
                                    showHistoryPanel = true
                                    if (!isExpanded) livePanelTarget = null
                                },
                                onOpenStatus = { clearSlashIfAlone(); showSlashMenu = false; showStatusDialog = true },
                                onToggleLive = {
                                    clearSlashIfAlone()
                                    showSlashMenu = false
                                    livePanelTarget = if (livePanelTarget != null) null else LivePanelTarget.DirectInput
                                    if (livePanelTarget != null && !isExpanded) showHistoryPanel = false
                                },
                                onPrefill = ::prefillDraft,
                                onSendDirect = { txt -> clearSlashIfAlone(); sendTextDirect(txt) },
                                onQuickAdd = { clearSlashIfAlone(); showSlashMenu = false; onQuickAdd() },
                                onOpenManageTab = { tab -> clearSlashIfAlone(); showSlashMenu = false; onOpenManageTab(tab) },
                                onOpenVault = { clearSlashIfAlone(); showSlashMenu = false; onOpenVault(null) },
                            )
                            HorizontalDivider(color = LineColor)
                        }

                        // Pending attachments strip
                        if (pendingImages.isNotEmpty() || pendingFiles.isNotEmpty() || live.processingAttachments > 0) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (pendingImages.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        pendingImages.forEachIndexed { idx, img ->
                                            PendingImageThumb(
                                                image = img,
                                                onRemove = {
                                                    pendingImages = pendingImages.filterIndexed { i, _ -> i != idx }
                                                },
                                            )
                                        }
                                    }
                                }
                                if (pendingFiles.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        pendingFiles.forEachIndexed { idx, file ->
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = CardBg,
                                                border = BorderStroke(1.dp, LineColor),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.AttachFile,
                                                        contentDescription = null,
                                                        tint = NavyAccent,
                                                        modifier = Modifier.size(13.dp),
                                                    )
                                                    Text(
                                                        text = file.name,
                                                        fontSize = 11.5.sp,
                                                        color = InkColor,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.widthIn(max = 160.dp),
                                                    )
                                                    Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier = Modifier
                                                            .size(40.dp)
                                                            .clip(CircleShape)
                                                            .clickable {
                                                                pendingFiles = pendingFiles.filterIndexed { i, _ -> i != idx }
                                                            },
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Close,
                                                            contentDescription = "移除文件 ${file.name}",
                                                            tint = MutedColor,
                                                            modifier = Modifier.size(16.dp),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (live.processingAttachments > 0) {
                                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.8.dp, color = NavyAccent)
                                    }
                                    Text(
                                        text = if (live.processingAttachments > 0) {
                                            "正在处理附件（${live.processingAttachments}）…"
                                        } else {
                                            "已选：${pendingImages.size} 图 · ${pendingFiles.size} 文件"
                                        },
                                        fontSize = 12.sp,
                                        color = NavyAccent,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (pendingImages.isNotEmpty() || pendingFiles.isNotEmpty()) {
                                        Text(
                                            text = "清空",
                                            fontSize = 12.sp,
                                            color = MutedColor,
                                            modifier = Modifier.clickable { pendingImages = emptyList(); pendingFiles = emptyList() },
                                        )
                                    }
                                }
                            }
                        }

                        // Reply quote bar
                        val rq = replyQuote
                        if (rq != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(modifier = Modifier.width(2.5.dp).height(26.dp).background(NavyAccent, RoundedCornerShape(2.dp)))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("回复 ${rq.first}", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = NavyAccent)
                                    Text(rq.second, fontSize = 11.5.sp, color = MutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { replyQuote = null }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "取消引用", tint = MutedColor, modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        // Recording strip
                        if (recording) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(VermilionMark))
                                Text(
                                    text = String.format(Locale.US, "录音中 %d:%02d", recordSec / 60, recordSec % 60),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = InkColor,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { stopAndReleaseRecorder(cancel = true) }) {
                                    Text("取消", color = MutedColor)
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = NavyAccent,
                                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable {
                                        val res = stopAndReleaseRecorder(cancel = false) ?: return@clickable
                                        val (file, sec) = res
                                        scope.launch {
                                            val b64 = withContext(Dispatchers.IO) {
                                                Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                                            }
                                            runCatching { file.delete() }
                                            sendCurrent(ChatOutgoingVoice("voice.m4a", "audio/mp4", b64, sec))
                                        }
                                    },
                                ) {
                                    Text("发送语音", color = OnAccentColor, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                                }
                            }
                        } else {
                            // Main TG input row
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box {
                                    IconButton(
                                        onClick = { live.showAttachMenu = true },
                                        modifier = Modifier.size(42.dp),
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = "添加附件", tint = InkColor)
                                    }
                                    DropdownMenu(
                                        expanded = live.showAttachMenu,
                                        onDismissRequest = { live.showAttachMenu = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("选择照片") },
                                            onClick = {
                                                live.showAttachMenu = false
                                                runCatching {
                                                    photoPickerLauncher.launch(
                                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                                    )
                                                }.onFailure {
                                                    runCatching { legacyPhotoLauncher.launch("image/*") }
                                                        .onFailure { onNotify("无法打开系统相册") }
                                                }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("选择文件") },
                                            onClick = {
                                                live.showAttachMenu = false
                                                runCatching { attachLauncher.launch(arrayOf("*/*")) }
                                                    .onFailure { onNotify("无法打开文件选择器") }
                                            },
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = CardBg,
                                    border = BorderStroke(1.dp, LineColor),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (showSlashMenu) NavyAccent else SoftPanelBg,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .clickable { showSlashMenu = !showSlashMenu },
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Menu,
                                                    contentDescription = "指令菜单",
                                                    tint = if (showSlashMenu) OnAccentColor else NavyAccent,
                                                    modifier = Modifier.size(13.dp),
                                                )
                                                Text(
                                                    text = "菜单",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (showSlashMenu) OnAccentColor else NavyAccent,
                                                )
                                            }
                                        }
                                        Box(modifier = Modifier.weight(1f)) {
                                            if (draft.isEmpty()) {
                                                Text("发消息给 ${activeAgent.name}…", fontSize = 14.sp, color = MutedColor)
                                            }
                                            BasicTextField(
                                                value = draft,
                                                onValueChange = { next ->
                                                    draft = next
                                                    prefs.setChatDraft(activeAgentId, next)
                                                    if (next.startsWith("/") && !next.any { it.isWhitespace() }) {
                                                        showSlashMenu = true
                                                    } else if (showSlashMenu && !next.startsWith("/")) {
                                                        showSlashMenu = false
                                                    } else if (showSlashMenu && next.any { it.isWhitespace() }) {
                                                        showSlashMenu = false
                                                    }
                                                },
                                                textStyle = TextStyle(fontSize = 14.sp, color = InkColor, lineHeight = 20.sp),
                                                cursorBrush = SolidColor(NavyAccent),
                                                maxLines = 5,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                                val hasPayload = draft.isNotBlank() || pendingImages.isNotEmpty() || pendingFiles.isNotEmpty()
                                Surface(
                                    shape = CircleShape,
                                    color = if (hasPayload) NavyAccent else SoftPanelBg,
                                    modifier = Modifier.size(42.dp).clip(CircleShape).clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (hasPayload) {
                                            sendCurrent(null)
                                        } else {
                                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                            if (granted) startRecording() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    },
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (hasPayload) Icons.AutoMirrored.Filled.Send else Icons.Default.Mic,
                                            contentDescription = if (hasPayload) "发送" else "录音",
                                            tint = if (hasPayload) OnAccentColor else InkColor,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Phone-mode overlay panels (History / Live Browser)
            if (!isExpanded && showHistoryPanel) {
                Surface(color = PaperBg, modifier = Modifier.fillMaxSize()) {
                    SessionHistoryPane(
                        sessions = sessions,
                        liveSessionId = liveSessionId,
                        openSessionId = currentSessionId,
                        query = sessionQuery,
                        onQueryChange = { sessionQuery = it },
                        onPick = { sid ->
                            viewingSessionId = if (sid == liveSessionId) null else sid
                            showHistoryPanel = false
                        },
                        onClose = { showHistoryPanel = false },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            val activeTarget = livePanelTarget
            if (!isExpanded && activeTarget != null) {
                val activeTakeover = activeTarget.takeoverContext()?.let { tc ->
                    val liveCard = displayItems.filterIsInstance<ChatTurnItem.CardMsg>()
                        .map { it.card }
                        .filterIsInstance<ChatCard.Takeover>()
                        .lastOrNull { it.cardId == tc.cardId }
                    if (liveCard != null && liveCard.status != "pending") null else tc
                }
                Surface(color = PaperBg, modifier = Modifier.fillMaxSize()) {
                    ChatLiveViewerPane(
                        target = activeTarget,
                        activeTakeover = activeTakeover,
                        takeoverBusy = activeTakeover != null && busyCardId == activeTakeover.cardId,
                        activeAgentId = activeAgentId,
                        isPrimaryAgent = isPrimaryAgent,
                        prefs = prefs,
                        gateway = gateway,
                        onSwitchTarget = { livePanelTarget = it },
                        onTakeoverAction = { cardId, action ->
                            triggerCardAction(cardId, action) { ok ->
                                if (ok) livePanelTarget = null
                            }
                        },
                        onClose = { livePanelTarget = null },
                        onMutated = { reloadTranscript(false, false, false) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        // Optional right live browser rail on unfolded foldable
        val expandedTarget = livePanelTarget
        if (isExpanded && expandedTarget != null) {
            val expandedTakeover = expandedTarget.takeoverContext()?.let { tc ->
                val liveCard = displayItems.filterIsInstance<ChatTurnItem.CardMsg>()
                    .map { it.card }
                    .filterIsInstance<ChatCard.Takeover>()
                    .lastOrNull { it.cardId == tc.cardId }
                if (liveCard != null && liveCard.status != "pending") null else tc
            }
            VerticalDivider(color = LineColor)
            ChatLiveViewerPane(
                target = expandedTarget,
                activeTakeover = expandedTakeover,
                takeoverBusy = expandedTakeover != null && busyCardId == expandedTakeover.cardId,
                activeAgentId = activeAgentId,
                isPrimaryAgent = isPrimaryAgent,
                prefs = prefs,
                gateway = gateway,
                onSwitchTarget = { livePanelTarget = it },
                onTakeoverAction = { cardId, action ->
                    triggerCardAction(cardId, action) { ok ->
                        if (ok) livePanelTarget = null
                    }
                },
                onClose = { livePanelTarget = null },
                onMutated = { reloadTranscript(false, false, false) },
                modifier = Modifier.width(380.dp).fillMaxHeight().background(PaperBg),
            )
        }
    }

    // Confirm starting a new session
    val confirmIncognito = pendingNewSessionIncognito
    if (confirmIncognito != null) {
        AlertDialog(
            onDismissRequest = { pendingNewSessionIncognito = null },
            containerColor = CardBg,
            title = {
                Text(
                    text = if (confirmIncognito) "开启无痕新会话？" else "开启新会话？",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkColor,
                )
            },
            text = {
                Text(
                    text = if (confirmIncognito) {
                        "将开启一段无痕新对话，当前对话仍保留在历史会话中。"
                    } else {
                        "将切换到全新上下文开始对话，当前对话会保留在历史会话中。"
                    },
                    fontSize = 13.sp,
                    color = MutedColor,
                )
            },
            dismissButton = {
                TextButton(onClick = { pendingNewSessionIncognito = null }) {
                    Text("取消", color = MutedColor)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val inc = confirmIncognito
                        pendingNewSessionIncognito = null
                        startNewSession(inc)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                ) {
                    Text("确认开启", color = OnAccentColor)
                }
            },
        )
    }

    // Confirm discarding active voice recording when back button is pressed
    if (showDiscardRecordingDialog && recording) {
        AlertDialog(
            onDismissRequest = { showDiscardRecordingDialog = false },
            containerColor = CardBg,
            title = { Text("放弃当前语音？", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkColor) },
            text = { Text("正在录音中，返回将丢弃尚未发送的语音片段。", fontSize = 13.sp, color = MutedColor) },
            dismissButton = {
                TextButton(onClick = { showDiscardRecordingDialog = false }) {
                    Text("继续录音", color = NavyAccent)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDiscardRecordingDialog = false
                        stopAndReleaseRecorder(cancel = true)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VermilionMark),
                ) {
                    Text("放弃录音", color = OnAccentColor)
                }
            },
        )
    }

    // Long-press message menu dialog
    val menuTarget = menuTargetText
    if (menuTarget != null) {
        AlertDialog(
            onDismissRequest = { menuTargetText = null },
            containerColor = CardBg,
            title = { Text("消息操作", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkColor) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { replyQuote = menuTarget; menuTargetText = null }, modifier = Modifier.fillMaxWidth()) {
                        Text("引用回复", color = InkColor, modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = { copyToClipboard(context, menuTarget.second); onNotify("已复制文本"); menuTargetText = null }, modifier = Modifier.fillMaxWidth()) {
                        Text("复制文本", color = InkColor, modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { menuTargetText = null }) { Text("关闭", color = NavyAccent) }
            },
        )
    }

    // Model & thinking picker dialog
    if (showModelDialog) {
        val ms = modelsState
        AlertDialog(
            onDismissRequest = { showModelDialog = false },
            containerColor = CardBg,
            title = { Text("模型与思考等级", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkColor) },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.height(340.dp)) {
                    if (ms != null && ms.thinkingLevels.isNotEmpty()) {
                        item { Text("思考等级", fontSize = 12.sp, color = MutedColor, fontWeight = FontWeight.SemiBold) }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                ms.thinkingLevels.forEach { (k, label) ->
                                    val sel = k == liveThinking
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (sel) NavyAccent else SoftPanelBg,
                                        modifier = Modifier.weight(1f).clickable {
                                            scope.launch {
                                                chatClient.postAction(activeAgentId, "thinking", JSONObject().put("level", k))
                                                    .onSuccess { liveThinking = k; onNotify("思考等级已切至 $label") }
                                            }
                                            showModelDialog = false
                                        },
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 7.dp)) {
                                            Text(label, fontSize = 12.sp, color = if (sel) OnAccentColor else InkColor)
                                        }
                                    }
                                }
                            }
                        }
                        item { HorizontalDivider(color = LineColor, modifier = Modifier.padding(vertical = 4.dp)) }
                    }
                    item { Text("可用模型", fontSize = 12.sp, color = MutedColor, fontWeight = FontWeight.SemiBold) }
                    items(ms?.models.orEmpty(), key = { "${it.provider}/${it.id}" }) { m ->
                        val sel = m.id == liveModelId && m.provider == liveModelProvider
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (sel) NavySoft else PaperBg,
                            modifier = Modifier.fillMaxWidth().clickable {
                                scope.launch {
                                    chatClient.postAction(activeAgentId, "model", JSONObject().put("provider", m.provider).put("id", m.id))
                                        .onSuccess {
                                            liveModelId = m.id
                                            liveModelProvider = m.provider
                                            onNotify("已切至 ${m.name}")
                                        }
                                }
                                showModelDialog = false
                            },
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Text(m.name, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = InkColor)
                                Text(m.providerTitle, fontSize = 11.sp, color = MutedColor)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModelDialog = false }) { Text("关闭", color = NavyAccent) }
            },
        )
    }

    // Native runtime status dialog (/status)
    if (showStatusDialog) {
        AlertDialog(
            onDismissRequest = { showStatusDialog = false },
            containerColor = CardBg,
            title = { Text("${activeAgent.name} · 运行状态", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkColor) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusInfoRow("连接通道", buildString {
                        append(linkState.label)
                        if (!linkError.isNullOrBlank() && linkState == ChatLinkState.DOWN) append("（$linkError）")
                    })
                    StatusInfoRow(
                        "会话同步",
                        if (isLiveSession && activeAgent.live) "与 Telegram 实时共享" else "只读历史会话",
                    )
                    currentSessionId?.takeIf { it.isNotBlank() }?.let { sid ->
                        StatusInfoRow("会话 ID", sid.take(16))
                    }
                    StatusInfoRow(
                        "当前模型",
                        liveModelId.ifBlank { "未上报" } + liveModelProvider.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                    )
                    StatusInfoRow("思考等级", liveThinking.ifBlank { "默认" })
                    StatusInfoRow(
                        "上下文",
                        sessionView?.contextTokens?.let { formatTokensShort(it) } ?: "—",
                    )
                    StatusInfoRow(
                        "队列状态",
                        (if (live.running) "正在生成" else "空闲") + if (live.queued > 0) " · 排队 ${live.queued} 条" else "",
                    )
                    StatusInfoRow(
                        "后台差事",
                        activeErrand?.let { "#${it.errandId} ${it.status} · ${it.task}" } ?: "无进行中差事",
                    )
                }
            },
            dismissButton = {
                if (isLiveSession && activeAgent.live) {
                    TextButton(onClick = { showStatusDialog = false; showModelDialog = true }) {
                        Text("切换模型", color = InkColor)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showStatusDialog = false }) { Text("关闭", color = NavyAccent) }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun UserMessageRow(
    item: ChatTurnItem.User,
    agentId: String,
    sessionId: String?,
    chatClient: ChatClient,
    onQuote: (String) -> Unit,
    onLongPress: (String) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var swiped by remember { mutableStateOf(false) }
    val displayText = remember(item.text, item.images) {
        if (item.system) item.text else stripUserSavedImageNote(item.text, item.images)
    }
    val inlineImagePaths = remember(item.text, item.images, item.system) {
        if (!item.system && item.images == 0) extractImagePathsInText(item.text) else emptyList()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(item.id, displayText) {
                var acc = 0f
                detectHorizontalDragGestures(
                    onDragStart = { acc = 0f; swiped = false },
                    onHorizontalDrag = { _, dx ->
                        acc += dx
                        if (!swiped && acc < -56f && displayText.isNotBlank()) {
                            swiped = true
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onQuote(displayText)
                        }
                    },
                )
            },
        horizontalArrangement = if (item.system) Arrangement.Center else Arrangement.End,
    ) {
        if (item.system) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SoftPanelBg,
                border = BorderStroke(1.dp, LineColor.copy(alpha = 0.75f)),
                modifier = Modifier.fillMaxWidth(0.94f),
            ) {
                Text(
                    text = item.text,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    softWrap = true,
                    color = MutedColor,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        } else {
            Surface(
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp),
                color = ChatMeBubble,
                border = BorderStroke(1.dp, ChatMeBorder),
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .combinedClickable(onClick = {}, onLongClick = { if (displayText.isNotBlank()) onLongPress(displayText) }),
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (item.images > 0) {
                        val sid = sessionId?.trim().orEmpty()
                        if (sid.isNotEmpty() && item.id.isNotBlank()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (idx in 0 until item.images) {
                                    SessionImageThumb(
                                        agentId = agentId,
                                        sessionId = sid,
                                        entryId = item.id,
                                        index = idx,
                                        client = chatClient,
                                        thumbSize = if (item.images == 1) 156.dp else 102.dp,
                                        contentDescription = "发送的图片 ${idx + 1}",
                                    )
                                }
                            }
                        } else {
                            Text("附带 ${item.images} 张图片", fontSize = 11.5.sp, color = NavyAccent)
                        }
                    } else if (inlineImagePaths.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            inlineImagePaths.forEach { path ->
                                MediaPathImageThumb(
                                    remotePath = path,
                                    client = chatClient,
                                    thumbSize = if (inlineImagePaths.size == 1) 156.dp else 102.dp,
                                    hideOnError = true,
                                )
                            }
                        }
                    }
                    if (displayText.isNotBlank()) {
                        SelectionContainer {
                            Text(displayText, fontSize = 14.sp, color = InkColor, lineHeight = 20.sp)
                        }
                    }
                    val t = formatChatTimeHhmm(item.at)
                    if (t.isNotBlank()) {
                        Text(t, fontSize = 10.5.sp, color = MutedColor, modifier = Modifier.align(Alignment.End))
                    }
                }
            }
        }
    }
}

private data class FullTextModalReq(
    val toolName: String,
    val entryId: String,
    val localText: String,
    val isError: Boolean,
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun AssistantMessageRow(
    item: ChatTurnItem.Assistant,
    agentId: String,
    sessionId: String?,
    chatClient: ChatClient,
    agentName: String,
    onQuote: (String) -> Unit,
    onLongPress: (String) -> Unit,
    onCopied: () -> Unit,
    onOpenLink: (String) -> Unit,
    onNotify: (String) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val textParts = item.parts.filterIsInstance<ChatStepPart.Text>()
    val stepParts = item.parts.filter { it is ChatStepPart.Thinking || it is ChatStepPart.Tool }
    val plainText = textParts.joinToString("\n\n") { it.text }.trim()
    var stepsOpen by remember(item.id) { mutableStateOf(false) }
    var fullTextModal by remember(item.id) { mutableStateOf<FullTextModalReq?>(null) }
    var fullThinkingText by remember(item.id) { mutableStateOf<String?>(null) }

    val toolParts = remember(stepParts) { stepParts.filterIsInstance<ChatStepPart.Tool>() }
    val errorToolCount = remember(toolParts) { toolParts.count { it.result?.isError == true } }
    val resultImagePaths = remember(toolParts) {
        toolParts.flatMap { t ->
            extractImagePathsInText(t.argsSummary) + extractImagePathsInText(t.result?.text)
        }.distinct().take(12)
    }
    val toolImageCount = remember(toolParts, resultImagePaths) {
        toolParts.sumOf { it.result?.images ?: 0 } + resultImagePaths.size
    }

    Surface(
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 5.dp),
        color = CardBg,
        border = BorderStroke(1.dp, LineColor),
        modifier = Modifier
            .fillMaxWidth(0.90f)
            .pointerInput(item.id, plainText) {
                var acc = 0f
                var swiped = false
                detectHorizontalDragGestures(
                    onDragStart = { acc = 0f; swiped = false },
                    onHorizontalDrag = { _, dx ->
                        acc += dx
                        if (!swiped && acc < -56f && plainText.isNotBlank()) {
                            swiped = true
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onQuote(plainText)
                        }
                    },
                )
            }
            .combinedClickable(onClick = {}, onLongClick = { if (plainText.isNotBlank()) onLongPress(plainText) }),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (stepParts.isNotEmpty()) {
                val stepHeader = buildString {
                    append("思考与工具步骤（${stepParts.size}")
                    if (errorToolCount > 0) append(" · $errorToolCount 报错")
                    if (toolImageCount > 0) append(" · $toolImageCount 图")
                    append("）")
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SoftPanelBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth().clickable { stepsOpen = !stepsOpen },
                        ) {
                            Text(
                                text = stepHeader,
                                fontSize = 11.5.sp,
                                color = if (errorToolCount > 0) VermilionMark else MutedColor,
                                fontWeight = FontWeight.Medium,
                            )
                            Icon(if (stepsOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, tint = MutedColor, modifier = Modifier.size(15.dp))
                        }
                        if (stepsOpen) {
                            val sid = sessionId?.trim().orEmpty()
                            stepParts.forEach { sp ->
                                when (sp) {
                                    is ChatStepPart.Thinking -> {
                                        val isLongThinking = sp.text.length > 600
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                text = if (isLongThinking) "${sp.text.take(600)}…" else sp.text,
                                                fontSize = 11.5.sp,
                                                color = MutedColor,
                                                lineHeight = 16.sp,
                                            )
                                            if (isLongThinking) {
                                                Box(
                                                    contentAlignment = Alignment.CenterStart,
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 40.dp)
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .clickable { fullThinkingText = sp.text }
                                                        .padding(horizontal = 4.dp),
                                                ) {
                                                    Text(
                                                        text = "展开全文（共 ${sp.text.length} 字） ›",
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = NavyAccent,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    is ChatStepPart.Tool -> {
                                        val res = sp.result
                                        val statusMark = when {
                                            res == null -> "…"
                                            res.isError -> "✗"
                                            else -> "✓"
                                        }
                                        val statusColor = when {
                                            res == null -> MutedColor
                                            res.isError -> VermilionMark
                                            else -> OkGreen
                                        }
                                        val ms = res?.durationMs?.let {
                                            if (it >= 1000L) String.format(Locale.US, " %.1fs", it / 1000.0) else " ${it}ms"
                                        }.orEmpty()
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(statusMark, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = statusColor)
                                                Text(
                                                    text = "${sp.name}$ms",
                                                    fontSize = 11.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (res?.isError == true) VermilionMark else InkColor,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (sp.argsSummary.isNotBlank() && sp.argsSummary != "{}") {
                                                Text(
                                                    text = sp.argsSummary,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MutedColor,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (res != null) {
                                                val pretty = remember(res.text) { prettyToolResultText(res.text) }
                                                val truncated = remember(res.text) { isToolResultTruncated(res.text) }
                                                val canOpenFull = truncated || pretty.length > 320 || pretty.count { it == '\n' } >= 8
                                                if (pretty.isNotBlank() || res.images == 0) {
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = if (res.isError) VermilionSoft else PaperBg,
                                                        border = BorderStroke(1.dp, if (res.isError) VermilionMark.copy(alpha = 0.35f) else LineColor),
                                                        modifier = Modifier.fillMaxWidth(),
                                                    ) {
                                                        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                            Text(
                                                                text = pretty.ifBlank { "（没有文字输出）" },
                                                                fontSize = 11.sp,
                                                                fontFamily = FontFamily.Monospace,
                                                                color = if (res.isError) VermilionMark else InkColor,
                                                                lineHeight = 15.5.sp,
                                                                maxLines = 10,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            if (canOpenFull) {
                                                                Text(
                                                                    text = if (truncated && res.entryId.isNotBlank() && sid.isNotEmpty()) "看全文 ›" else "展开全文 ›",
                                                                    fontSize = 11.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    color = NavyAccent,
                                                                    modifier = Modifier.clickable {
                                                                        fullTextModal = FullTextModalReq(
                                                                            toolName = sp.name,
                                                                            entryId = res.entryId,
                                                                            localText = pretty,
                                                                            isError = res.isError,
                                                                        )
                                                                    },
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                                val stepPaths = remember(res.text) { extractImagePathsInText(res.text) }
                                                if ((res.images > 0 && res.entryId.isNotBlank() && sid.isNotEmpty()) || stepPaths.isNotEmpty()) {
                                                    FlowRow(
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                                    ) {
                                                        if (res.images > 0 && res.entryId.isNotBlank() && sid.isNotEmpty()) {
                                                            for (idx in 0 until res.images) {
                                                                SessionImageThumb(
                                                                    agentId = agentId,
                                                                    sessionId = sid,
                                                                    entryId = res.entryId,
                                                                    index = idx,
                                                                    client = chatClient,
                                                                    thumbSize = 96.dp,
                                                                    contentDescription = "${sp.name} 结果图 ${idx + 1}",
                                                                )
                                                            }
                                                        }
                                                        stepPaths.forEach { p ->
                                                            MediaPathImageThumb(
                                                                remotePath = p,
                                                                client = chatClient,
                                                                thumbSize = 96.dp,
                                                                hideOnError = true,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }
                }
            }

            if (resultImagePaths.isNotEmpty() && !stepsOpen) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    resultImagePaths.forEach { path ->
                        MediaPathImageThumb(
                            remotePath = path,
                            client = chatClient,
                            thumbSize = if (resultImagePaths.size == 1) 168.dp else 104.dp,
                            hideOnError = true,
                        )
                    }
                }
            }

            if (plainText.isNotBlank()) {
                ChatMarkdownText(text = plainText, onCopied = onCopied, onOpenLink = onOpenLink)
            }
            if (!item.error.isNullOrBlank()) {
                Text("出错：${item.error}", fontSize = 12.sp, color = VermilionMark)
            }

            val meta = buildList {
                formatChatTimeHhmm(item.at).takeIf { it.isNotBlank() }?.let { add(it) }
                item.model?.substringAfterLast('/')?.let { add(it) }
                item.durationMs?.takeIf { it > 0 }?.let { add(String.format(Locale.US, "%.1fs", it / 1000.0)) }
                item.cost?.takeIf { it > 0.0 }?.let { add(String.format(Locale.US, "$%.3f", it)) }
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, fontSize = 10.5.sp, color = MutedColor)
            }
        }
    }

    val modal = fullTextModal
    if (modal != null) {
        val sid = sessionId?.trim().orEmpty()
        var loadingFull by remember(modal) { mutableStateOf(modal.entryId.isNotBlank() && sid.isNotEmpty()) }
        var fullText by remember(modal) { mutableStateOf(modal.localText) }
        var fetchErr by remember(modal) { mutableStateOf<String?>(null) }

        LaunchedEffect(modal) {
            if (modal.entryId.isNotBlank() && sid.isNotEmpty()) {
                loadingFull = true
                fetchErr = null
                chatClient.fetchSessionEntryText(agentId, sid, modal.entryId)
                    .onSuccess { raw ->
                        val pretty = prettyToolResultText(raw)
                        if (pretty.isNotBlank()) fullText = pretty
                    }
                    .onFailure { err ->
                        fetchErr = err.message ?: "全文加载失败，已显示截断内容"
                    }
                loadingFull = false
            }
        }

        AlertDialog(
            onDismissRequest = { fullTextModal = null },
            containerColor = CardBg,
            title = {
                Text(
                    text = "${modal.toolName} · 输出全文",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (modal.isError) VermilionMark else InkColor,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (loadingFull) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = NavyAccent)
                            Text("正在拉取完整输出…", fontSize = 12.sp, color = MutedColor)
                        }
                    }
                    if (!fetchErr.isNullOrBlank()) {
                        Text(fetchErr!!, fontSize = 11.5.sp, color = VermilionMark)
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (modal.isError) VermilionSoft else PaperBg,
                        border = BorderStroke(1.dp, LineColor),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    ) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
                            Text(
                                text = fullText.ifBlank { "（没有文字输出）" },
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (modal.isError) VermilionMark else InkColor,
                                lineHeight = 16.5.sp,
                            )
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        copyToClipboard(context, fullText)
                        onNotify("已复制工具输出")
                    },
                ) { Text("复制全文", color = InkColor) }
            },
            confirmButton = {
                TextButton(onClick = { fullTextModal = null }) { Text("关闭", color = NavyAccent) }
            },
        )
    }

    val thinkingDialogBody = fullThinkingText
    if (thinkingDialogBody != null) {
        AlertDialog(
            onDismissRequest = { fullThinkingText = null },
            containerColor = CardBg,
            title = {
                Text(
                    text = "思考过程全文（${thinkingDialogBody.length} 字）",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkColor,
                )
            },
            text = {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = PaperBg,
                    border = BorderStroke(1.dp, LineColor),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                ) {
                    SelectionContainer {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
                            Text(
                                text = thinkingDialogBody,
                                fontSize = 12.sp,
                                color = InkColor,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        copyToClipboard(context, thinkingDialogBody)
                        onNotify("已复制思考过程")
                    },
                ) { Text("复制全文", color = InkColor) }
            },
            confirmButton = {
                TextButton(onClick = { fullThinkingText = null }) { Text("关闭", color = NavyAccent) }
            },
        )
    }
    @Suppress("UNUSED_EXPRESSION")
    agentName
}

@Composable
private fun SessionHistoryPane(
    sessions: List<ChatSessionSummary>,
    liveSessionId: String?,
    openSessionId: String?,
    query: String,
    onQueryChange: (String) -> Unit,
    onPick: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.background(PaperBg).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("历史会话", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkColor)
            IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.Close, contentDescription = "关闭", tint = InkColor, modifier = Modifier.size(16.dp))
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("搜索会话…", fontSize = 12.5.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
            items(sessions, key = { it.id }) { s ->
                val isLive = s.id == liveSessionId
                val isOpen = s.id == openSessionId
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isOpen) CardBg else Color.Transparent,
                    border = if (isOpen) BorderStroke(1.dp, LineColor) else null,
                    modifier = Modifier.fillMaxWidth().clickable { onPick(s.id) },
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (isLive) Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(OkGreen))
                            Text(s.title, fontSize = 13.sp, fontWeight = if (isOpen) FontWeight.Bold else FontWeight.Medium, color = InkColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val modLabel = formatChatTimeHhmm(s.modified).ifBlank { s.modified.take(10) }
                        Text(
                            text = if (isLive) "当前会话 · ${s.messages} 条" else "$modLabel · ${s.messages} 条",
                            fontSize = 11.sp,
                            color = MutedColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, fontSize = 12.sp, color = MutedColor, modifier = Modifier.width(64.dp))
        Text(value, fontSize = 12.5.sp, color = InkColor, modifier = Modifier.weight(1f))
    }
}

private data class TgMenuEntry(
    val cmd: String,
    val title: String,
    val badge: String,
    val badgeAccent: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun ChatTgCommandMenu(
    agentName: String,
    running: Boolean,
    livePanelOpen: Boolean,
    isPrimaryAgent: Boolean,
    filterQuery: String,
    onDismiss: () -> Unit,
    onNewSession: () -> Unit,
    onCompactSession: () -> Unit,
    onStopReply: () -> Unit,
    onOpenModel: () -> Unit,
    onOpenSessions: () -> Unit,
    onOpenStatus: () -> Unit,
    onToggleLive: () -> Unit,
    onPrefill: (String) -> Unit,
    onSendDirect: (String) -> Unit,
    onQuickAdd: () -> Unit,
    onOpenManageTab: (String) -> Unit,
    onOpenVault: () -> Unit,
) {
    val allSessionEntries = listOf(
        TgMenuEntry("/new", "开启新会话", "直行", badgeAccent = true, onClick = onNewSession),
        TgMenuEntry("/compact", "压缩较早对话上下文", "直行", onClick = onCompactSession),
        TgMenuEntry("/stop", if (running) "停止当前回复（运行中）" else "停止当前回复", "直行", badgeAccent = running, onClick = onStopReply),
        TgMenuEntry("/model", "切换模型与思考等级", "界面", onClick = onOpenModel),
        TgMenuEntry("/sessions", "历史会话列表", "界面", onClick = onOpenSessions),
        TgMenuEntry("/status", "查看运行与同步状态", "界面", onClick = onOpenStatus),
        TgMenuEntry("/live", if (livePanelOpen) "收起实时画面" else "打开实时浏览器画面", "界面", onClick = onToggleLive),
    )
    val allPromptEntries = listOf(
        TgMenuEntry("/doing", "派个后台差事", "填入") { onPrefill("帮我跑个差事：") },
        TgMenuEntry("/remind", "添加定时提醒", "填入") { onPrefill("帮我定个提醒：") },
        TgMenuEntry("/jobs", "查看提醒与周期任务", "直发") { onSendDirect("帮我看看现在有哪些待执行的提醒和周期任务") },
        TgMenuEntry("/canceljob", "取消指定提醒", "填入") { onPrefill("帮我取消这个提醒：") },
        TgMenuEntry("/runs", "查看运行中差事与任务", "直发") { onSendDirect("查看当前运行中的差事和后台任务状态") },
        TgMenuEntry("/image", "ComfyUI 生成图片", "填入") { onPrefill("帮我用 ComfyUI 画一张：") },
        TgMenuEntry("/speed", "测试当前模型响应", "直发") { onSendDirect("请简短回复“收到”以测试当前模型响应") },
    )
    val allSystemEntries = buildList {
        add(TgMenuEntry("/todo", "快速记一条待办", "弹窗", onClick = onQuickAdd))
        add(TgMenuEntry("/skills", "技能与挂载管理", "跳转") { onOpenManageTab("mounts") })
        if (isPrimaryAgent) {
            add(TgMenuEntry("/vault", "安全保险柜", "跳转", onClick = onOpenVault))
        }
    }

    val cleanFilter = filterQuery.trim().takeIf { it.startsWith("/") && it.length > 1 }
    fun matchesFilter(e: TgMenuEntry): Boolean {
        if (cleanFilter == null) return true
        val noSlash = cleanFilter.removePrefix("/")
        return e.cmd.startsWith(cleanFilter, ignoreCase = true) ||
            e.cmd.removePrefix("/").startsWith(noSlash, ignoreCase = true) ||
            e.title.contains(noSlash, ignoreCase = true)
    }

    val sessionEntries = allSessionEntries.filter(::matchesFilter)
    val promptEntries = allPromptEntries.filter(::matchesFilter)
    val systemEntries = allSystemEntries.filter(::matchesFilter)
    val sections = listOf(
        "会话控制" to sessionEntries,
        "快捷指令" to promptEntries,
        "系统与管理" to systemEntries,
    ).filter { it.second.isNotEmpty() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 310.dp)
            .background(CardBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (cleanFilter != null) "匹配指令：$cleanFilter" else "指令与功能菜单",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = InkColor,
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.Close, contentDescription = "收起菜单", tint = MutedColor, modifier = Modifier.size(15.dp))
            }
        }
        if (sections.isEmpty()) {
            Text(
                text = "未匹配到以「$cleanFilter」开头的指令",
                fontSize = 12.sp,
                color = MutedColor,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            sections.forEachIndexed { idx, (title, entries) ->
                if (idx > 0) HorizontalDivider(color = LineColor)
                TgMenuSection(title, entries)
            }
        }
        Text(
            text = "“会话控制 / 系统”为原生直连执行；“快捷指令”发送给${agentName}调用对应工具完成。",
            fontSize = 10.5.sp,
            color = MutedColor,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun TgMenuSection(title: String, entries: List<TgMenuEntry>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MutedColor, modifier = Modifier.padding(bottom = 2.dp))
        entries.forEach { e ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = e.onClick)
                    .padding(horizontal = 6.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = e.cmd,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = NavyAccent,
                    modifier = Modifier.width(86.dp),
                )
                Text(
                    text = e.title,
                    fontSize = 12.5.sp,
                    color = InkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (e.badgeAccent) NavySoft else SoftPanelBg,
                ) {
                    Text(
                        text = e.badge,
                        fontSize = 10.sp,
                        color = if (e.badgeAccent) NavyAccent else MutedColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

internal val ERRAND_ACTIVE_STATUSES = setOf("running", "starting", "waiting", "question", "blocked")
internal val ERRAND_TERMINAL_STATUSES = setOf("done", "cancelled", "interrupted", "failed", "stalled", "limit", "error")

private fun compareIsoTimes(a: String, b: String): Int {
    val ia = parseIsoInstantOrNull(a)
    val ib = parseIsoInstantOrNull(b)
    return if (ia != null && ib != null) ia.compareTo(ib) else a.compareTo(b)
}

private fun itemSortAt(item: ChatTurnItem): String = when (item) {
    is ChatTurnItem.CardMsg -> item.at.ifBlank { item.card.createdAt }
    else -> item.at
}

internal fun mergeChatCards(current: ChatCard, incoming: ChatCard): ChatCard {
    val curAt = current.updatedAt.ifBlank { current.createdAt }
    val incAt = incoming.updatedAt.ifBlank { incoming.createdAt }
    val incomingNewer = compareIsoTimes(incAt, curAt) >= 0
    return when {
        current is ChatCard.Errand && incoming is ChatCard.Errand -> {
            val newer = if (incomingNewer) incoming else current
            val older = if (incomingNewer) current else incoming
            newer.copy(
                model = newer.model ?: older.model,
                summary = newer.summary ?: older.summary,
                detail = newer.detail ?: older.detail,
                reports = if (newer.reports.isNotEmpty()) newer.reports else older.reports,
                usage = newer.usage ?: older.usage,
                costLine = newer.costLine ?: older.costLine,
                createdAt = newer.createdAt.ifBlank { older.createdAt },
                updatedAt = newer.updatedAt.ifBlank { older.updatedAt },
            )
        }
        current is ChatCard.Approval && incoming is ChatCard.Approval -> {
            val newer = if (incomingNewer) incoming else current
            val older = if (incomingNewer) current else incoming
            newer.copy(
                tail = newer.tail ?: older.tail,
                label = newer.label ?: older.label,
                owner = newer.owner ?: older.owner,
                receipt = newer.receipt ?: older.receipt,
                resolvedBy = newer.resolvedBy ?: older.resolvedBy,
                disclaimer = newer.disclaimer ?: older.disclaimer,
                screenshotPath = newer.screenshotPath ?: older.screenshotPath,
                expiresAt = newer.expiresAt ?: older.expiresAt,
                createdAt = newer.createdAt.ifBlank { older.createdAt },
                updatedAt = newer.updatedAt.ifBlank { older.updatedAt },
            )
        }
        current is ChatCard.SecretAsk && incoming is ChatCard.SecretAsk -> {
            val newer = if (incomingNewer) incoming else current
            val older = if (incomingNewer) current else incoming
            newer.copy(
                host = newer.host ?: older.host,
                tail = newer.tail ?: older.tail,
                owner = newer.owner ?: older.owner,
                canSave = newer.canSave || older.canSave,
                saved = newer.saved ?: older.saved,
                expiresAt = newer.expiresAt ?: older.expiresAt,
                createdAt = newer.createdAt.ifBlank { older.createdAt },
                updatedAt = newer.updatedAt.ifBlank { older.updatedAt },
            )
        }
        current is ChatCard.Takeover && incoming is ChatCard.Takeover -> {
            val newer = if (incomingNewer) incoming else current
            val older = if (incomingNewer) current else incoming
            newer.copy(
                reason = newer.reason ?: older.reason,
                primaryViewerUrl = newer.primaryViewerUrl ?: older.primaryViewerUrl,
                viewerUrls = if (newer.viewerUrls.isNotEmpty()) newer.viewerUrls else older.viewerUrls,
                screenshotPath = newer.screenshotPath ?: older.screenshotPath,
                resolvedBy = newer.resolvedBy ?: older.resolvedBy,
                expiresAt = newer.expiresAt ?: older.expiresAt,
                createdAt = newer.createdAt.ifBlank { older.createdAt },
                updatedAt = newer.updatedAt.ifBlank { older.updatedAt },
            )
        }
        current is ChatCard.WorkBenchConfirm && incoming is ChatCard.WorkBenchConfirm -> {
            val newer = if (incomingNewer) incoming else current
            val older = if (incomingNewer) current else incoming
            newer.copy(
                targetLabel = newer.targetLabel ?: older.targetLabel,
                executorLabel = newer.executorLabel ?: older.executorLabel,
                executorOnline = newer.executorOnline ?: older.executorOnline,
                reason = newer.reason ?: older.reason,
                warning = newer.warning ?: older.warning,
                taskId = newer.taskId ?: older.taskId,
                resolvedBy = newer.resolvedBy ?: older.resolvedBy,
                resultText = newer.resultText ?: older.resultText,
                expiresAt = newer.expiresAt ?: older.expiresAt,
                createdAt = newer.createdAt.ifBlank { older.createdAt },
                updatedAt = newer.updatedAt.ifBlank { older.updatedAt },
            )
        }
        else -> if (incomingNewer) incoming else current
    }
}

internal fun mergeExtras(existing: List<ChatTurnItem>, incoming: List<ChatTurnItem>): List<ChatTurnItem> {
    val result = existing.toMutableList()
    for (inc in incoming) {
        if (inc is ChatTurnItem.CardMsg) {
            val idx = result.indexOfFirst { it is ChatTurnItem.CardMsg && it.card.cardId == inc.card.cardId }
            if (idx >= 0) {
                val prev = result[idx] as ChatTurnItem.CardMsg
                val mergedCard = mergeChatCards(prev.card, inc.card)
                result[idx] = prev.copy(at = mergedCard.createdAt.ifBlank { prev.at.ifBlank { inc.at } }, card = mergedCard)
            } else {
                result.add(inc.copy(at = inc.card.createdAt.ifBlank { inc.at }))
            }
        } else {
            val idx = result.indexOfFirst { it.id == inc.id }
            if (idx >= 0) result[idx] = inc else result.add(inc)
        }
    }
    return result
}

internal fun mergeTurnItems(base: List<ChatTurnItem>, extras: List<ChatTurnItem>): List<ChatTurnItem> {
    var keptUntil = ""
    for (item in base) {
        if (item.id.startsWith("lan:") && item.at.isNotBlank()) {
            if (keptUntil.isBlank() || compareIsoTimes(item.at, keptUntil) > 0) {
                keptUntil = item.at
            }
        }
    }
    val merged = base.toMutableList()
    for (extra in extras) {
        if (extra is ChatTurnItem.CardMsg) {
            val existingIdx = merged.indexOfFirst { it is ChatTurnItem.CardMsg && it.card.cardId == extra.card.cardId }
            if (existingIdx >= 0) {
                val existing = merged[existingIdx] as ChatTurnItem.CardMsg
                merged[existingIdx] = existing.copy(card = mergeChatCards(existing.card, extra.card))
                continue
            }
            val cardAt = extra.card.createdAt.ifBlank { extra.at }
            val cardItem = extra.copy(at = cardAt)
            var idx = merged.size
            while (idx > 0 && compareIsoTimes(itemSortAt(merged[idx - 1]), cardAt) > 0) {
                idx -= 1
            }
            merged.add(idx, cardItem)
            continue
        }
        if (extra is ChatTurnItem.Notice && !extra.ref.isNullOrBlank()) {
            val existingIdx = merged.indexOfLast { it is ChatTurnItem.Notice && it.ref == extra.ref }
            if (existingIdx >= 0) {
                val existing = merged[existingIdx] as ChatTurnItem.Notice
                merged[existingIdx] = existing.copy(text = extra.text)
                continue
            }
        }
        if (keptUntil.isNotBlank() && extra.at.isNotBlank() && compareIsoTimes(extra.at, keptUntil) <= 0) {
            continue
        }
        if (merged.any { it.id == extra.id }) continue
        var idx = merged.size
        while (idx > 0 && compareIsoTimes(itemSortAt(merged[idx - 1]), extra.at) > 0) {
            idx -= 1
        }
        merged.add(idx, extra)
    }
    return merged
}

private fun JSONObject.optNonBlank(key: String): String? =
    if (has(key) && !isNull(key)) optString(key, "").takeIf { it.isNotBlank() && it != "null" } else null

internal fun patchCardStatus(items: List<ChatTurnItem>, cardId: String, patch: JSONObject): List<ChatTurnItem> {
    val status = patch.optNonBlank("status")
    val resolvedBy = patch.optNonBlank("resolvedBy")
    val updatedAt = patch.optNonBlank("updatedAt")
    return items.map { item ->
        if (item is ChatTurnItem.CardMsg && item.card.cardId == cardId) {
            val updated = when (val c = item.card) {
                is ChatCard.Errand -> {
                    val repArr = patch.optJSONArray("reports")
                    val reports = if (repArr != null) {
                        buildList {
                            for (i in 0 until repArr.length()) {
                                val r = repArr.optJSONObject(i) ?: continue
                                add(
                                    ChatErrandReport(
                                        kind = r.optString("kind", "step"),
                                        text = r.optString("text", ""),
                                        at = r.optString("at", ""),
                                    ),
                                )
                            }
                        }
                    } else c.reports
                    val uObj = patch.optJSONObject("usage")
                    val usage = if (uObj != null) {
                        ChatErrandUsage(
                            calls = uObj.optInt("calls", 0),
                            tools = uObj.optInt("tools", 0),
                            cost = uObj.optDouble("cost", 0.0),
                            maxSteps = if (uObj.has("maxSteps") && !uObj.isNull("maxSteps")) uObj.optInt("maxSteps") else null,
                            maxUsd = if (uObj.has("maxUsd") && !uObj.isNull("maxUsd")) uObj.optDouble("maxUsd") else null,
                        )
                    } else c.usage
                    c.copy(
                        status = status ?: c.status,
                        summary = patch.optNonBlank("summary") ?: c.summary,
                        detail = patch.optNonBlank("detail") ?: c.detail,
                        reports = reports,
                        usage = usage,
                        costLine = patch.optNonBlank("costLine") ?: c.costLine,
                        updatedAt = updatedAt ?: c.updatedAt,
                    )
                }
                is ChatCard.Approval -> c.copy(
                    status = status ?: c.status,
                    resolvedBy = resolvedBy ?: c.resolvedBy,
                    updatedAt = updatedAt ?: c.updatedAt,
                )
                is ChatCard.SecretAsk -> c.copy(
                    status = status ?: c.status,
                    label = patch.optNonBlank("label") ?: c.label,
                    tail = patch.optNonBlank("tail") ?: c.tail,
                    saved = if (patch.has("saved") && !patch.isNull("saved")) patch.optBoolean("saved") else c.saved,
                    updatedAt = updatedAt ?: c.updatedAt,
                )
                is ChatCard.Takeover -> c.copy(
                    status = status ?: c.status,
                    resolvedBy = resolvedBy ?: c.resolvedBy,
                    updatedAt = updatedAt ?: c.updatedAt,
                )
                is ChatCard.WorkBenchConfirm -> c.copy(
                    status = status ?: c.status,
                    resolvedBy = resolvedBy ?: c.resolvedBy,
                    resultText = patch.optNonBlank("resultText") ?: c.resultText,
                    taskId = patch.optNonBlank("taskId") ?: c.taskId,
                    updatedAt = updatedAt ?: c.updatedAt,
                )
            }
            item.copy(card = updated)
        } else item
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

internal fun reconcilePendingSends(
    pending: List<ChatPendingSend>,
    transcriptItems: List<ChatTurnItem>,
    nowMs: Long,
): List<ChatPendingSend> {
    if (pending.isEmpty()) return pending
    val recentUsers = transcriptItems.takeLast(24).filterIsInstance<ChatTurnItem.User>()
    val consumedIds = mutableSetOf<String>()
    val maxStaleAckMs = 120_000L
    return pending.filter { p ->
        if (p.failed) return@filter true
        val match = recentUsers.firstOrNull { u ->
            if (u.id in consumedIds || u.id in p.knownUserIds || u.system) return@firstOrNull false
            val uText = u.text.trim()
            val pText = p.text.trim()
            val itemMs = parseIsoInstantOrNull(u.at)?.toEpochMilli()
            val timeOk = itemMs == null || itemMs >= p.sentAtMs - 15_000L
            if (!timeOk) return@firstOrNull false
            when {
                pText.isNotEmpty() -> uText == pText || uText.startsWith(pText) ||
                    (p.acked && (uText.contains("[已脱敏") || uText.contains("••")))
                p.imageCount > 0 -> u.images > 0 || uText.contains("图片") || uText.contains("附件")
                p.fileCount > 0 || p.isVoice -> uText.isNotEmpty() || u.images > 0
                else -> false
            }
        }
        if (match != null) {
            consumedIds.add(match.id)
            false
        } else {
            // Avoid leaking an orphaned ACK bubble forever if transcript was cleared/redacted externally
            !(p.acked && !p.queued && nowMs - p.sentAtMs > maxStaleAckMs)
        }
    }
}

internal fun dedupeTurnItemIds(items: List<ChatTurnItem>): List<ChatTurnItem> {
    if (items.size <= 1) return items
    val counts = HashMap<String, Int>(items.size)
    return items.map { item ->
        val seen = counts[item.id] ?: 0
        counts[item.id] = seen + 1
        if (seen == 0) item
        else {
            val suffix = "#$seen"
            when (item) {
                is ChatTurnItem.User -> item.copy(id = item.id + suffix)
                is ChatTurnItem.Assistant -> item.copy(id = item.id + suffix)
                is ChatTurnItem.Notice -> item.copy(id = item.id + suffix)
                is ChatTurnItem.FileMsg -> item.copy(id = item.id + suffix)
                is ChatTurnItem.CardMsg -> item.copy(id = item.id + suffix)
            }
        }
    }
}

internal data class ParsedSlashCommand(
    val command: String,
    val args: String,
)

internal fun parseSessionSlashCommand(raw: String): ParsedSlashCommand? {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("/") || trimmed.length <= 1) return null
    val wsIdx = trimmed.indexOfFirst { it.isWhitespace() }
    val head = (if (wsIdx < 0) trimmed else trimmed.substring(0, wsIdx))
        .removePrefix("/")
        .substringBefore("@")
        .lowercase(Locale.US)
    val args = if (wsIdx < 0) "" else trimmed.substring(wsIdx + 1).trim()
    return when (head) {
        "compact" -> ParsedSlashCommand("compact", args)
        "new" -> ParsedSlashCommand("new", args)
        "stop", "abort" -> if (args.isEmpty()) ParsedSlashCommand("stop", "") else null
        "model", "sessions", "status", "live", "todo" -> if (args.isEmpty()) ParsedSlashCommand(head, "") else null
        else -> null
    }
}

internal fun isIncognitoSlashArg(args: String): Boolean {
    val clean = args.trim().lowercase(Locale.US)
    if (clean.isEmpty()) return false
    return clean.contains("无痕") || clean.contains("incognito") || clean.contains("private")
}

private fun decodeBitmapViaFactory(context: android.content.Context, uri: Uri, maxTarget: Int): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: error("无法读取图片流")
    var sample = 1
    val maxRaw = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
    while (maxRaw / sample > maxTarget * 2) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        ?: error("无法解码图片")
    val maxDim = maxOf(decoded.width, decoded.height).coerceAtLeast(1)
    return if (maxDim > maxTarget) {
        val scale = maxTarget.toFloat() / maxDim
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== decoded) decoded.recycle()
        scaled
    } else {
        decoded
    }
}

private val DIRECT_IMAGE_MIMES = setOf("image/jpeg", "image/png", "image/webp", "image/gif")

private fun shrinkImageUri(
    context: android.content.Context,
    uri: Uri,
    displayName: String,
    mimeHint: String,
): Result<ChatOutgoingImage> = runCatching {
    val maxTarget = 1280
    val bmpResult = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val maxDim = maxOf(w, h)
                    if (maxDim > maxTarget) {
                        val scale = maxTarget.toFloat() / maxDim
                        decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                    }
                }
            }.getOrElse { decodeBitmapViaFactory(context, uri, maxTarget) }
        } else {
            decodeBitmapViaFactory(context, uri, maxTarget)
        }
    }
    val bmp = bmpResult.getOrNull()
    if (bmp == null) {
        val normMime = mimeHint.lowercase(Locale.US).substringBefore(';').trim()
        if (normMime in DIRECT_IMAGE_MIMES) {
            val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (raw != null && raw.isNotEmpty() && raw.size <= 6 * 1024 * 1024) {
                return@runCatching ChatOutgoingImage(
                    data = Base64.encodeToString(raw, Base64.NO_WRAP),
                    mimeType = normMime,
                    displayName = displayName,
                    sizeBytes = raw.size,
                )
            }
        }
        throw bmpResult.exceptionOrNull() ?: IllegalStateException("无法解码图片")
    }
    try {
        val baos = ByteArrayOutputStream()
        var quality = 82
        while (true) {
            baos.reset()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            if (baos.size() <= 1_000_000 || quality <= 48) break
            quality -= 12
        }
        val outBytes = baos.toByteArray()
        if (outBytes.isEmpty()) error("图片压缩结果为空")
        ChatOutgoingImage(
            data = Base64.encodeToString(outBytes, Base64.NO_WRAP),
            mimeType = "image/jpeg",
            displayName = displayName,
            sizeBytes = outBytes.size,
        )
    } finally {
        bmp.recycle()
    }
}

internal const val DEFAULT_GATEWAY_DESKTOP_PATH =
    "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale"

internal sealed class LivePanelTarget {
    data object DirectInput : LivePanelTarget()
    data class GatewayDesktop(
        val title: String,
        val path: String,
        val takeover: TakeoverOverlayContext? = null,
    ) : LivePanelTarget()
    data class ExternalViewer(
        val title: String,
        val url: String,
        val takeover: TakeoverOverlayContext? = null,
    ) : LivePanelTarget()

    fun takeoverContext(): TakeoverOverlayContext? = when (this) {
        is GatewayDesktop -> takeover
        is ExternalViewer -> takeover
        DirectInput -> null
    }
}

internal fun resolveTakeoverViewerTarget(
    tool: String,
    rawUrl: String?,
    title: String,
    takeover: TakeoverOverlayContext? = null,
): LivePanelTarget {
    val clean = rawUrl?.trim().orEmpty()
    val safeTitle = title.ifBlank { if (tool == "agent_computer") "云电脑" else "家里浏览器" }
    if (clean.isEmpty()) {
        return if (tool == "agent_desktop") {
            LivePanelTarget.GatewayDesktop(safeTitle, DEFAULT_GATEWAY_DESKTOP_PATH, takeover)
        } else {
            LivePanelTarget.DirectInput
        }
    }
    if (clean.startsWith("/app/desktop")) {
        return LivePanelTarget.GatewayDesktop(safeTitle, clean, takeover)
    }
    val parsed = runCatching { java.net.URI(clean) }.getOrNull()
    val path = parsed?.rawPath.orEmpty()
    val query = parsed?.rawQuery.orEmpty()
    if (path.startsWith("/app/desktop")) {
        val gwPath = if (query.isNotEmpty()) "$path?$query" else path
        return LivePanelTarget.GatewayDesktop(safeTitle, gwPath, takeover)
    }
    if (tool == "agent_desktop" && parsed?.port == 6080) {
        val passParam = query.split('&').firstOrNull { it.startsWith("password=") }
        val gwPath = if (!passParam.isNullOrBlank()) "$DEFAULT_GATEWAY_DESKTOP_PATH&$passParam" else DEFAULT_GATEWAY_DESKTOP_PATH
        return LivePanelTarget.GatewayDesktop(safeTitle, gwPath, takeover)
    }
    return LivePanelTarget.ExternalViewer(safeTitle, clean, takeover)
}

@Composable
private fun ChatLiveViewerPane(
    target: LivePanelTarget,
    activeTakeover: TakeoverOverlayContext? = null,
    takeoverBusy: Boolean = false,
    activeAgentId: String,
    isPrimaryAgent: Boolean,
    prefs: HubPrefs,
    gateway: HubGatewayClient,
    onSwitchTarget: (LivePanelTarget) -> Unit,
    onTakeoverAction: (cardId: String, action: String) -> Unit = { _, _ -> },
    onClose: () -> Unit,
    onMutated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (target) {
        is LivePanelTarget.GatewayDesktop -> DesktopVncSheet(
            title = target.title,
            path = target.path,
            prefs = prefs,
            client = gateway,
            takeoverContext = activeTakeover,
            takeoverBusy = takeoverBusy,
            onTakeoverDone = activeTakeover?.let { tc -> { onTakeoverAction(tc.cardId, "done") } },
            onTakeoverSkip = activeTakeover?.let { tc -> { onTakeoverAction(tc.cardId, "skip") } },
            onSwitchToDirectInput = if (isPrimaryAgent) {
                { onSwitchTarget(LivePanelTarget.DirectInput) }
            } else null,
            onClose = onClose,
            onCrossAppNavigate = { false },
            onMutated = onMutated,
            modifier = modifier,
        )
        is LivePanelTarget.ExternalViewer -> DesktopVncSheet(
            title = target.title,
            path = "/",
            overrideUrl = target.url,
            prefs = prefs,
            client = gateway,
            takeoverContext = activeTakeover,
            takeoverBusy = takeoverBusy,
            onTakeoverDone = activeTakeover?.let { tc -> { onTakeoverAction(tc.cardId, "done") } },
            onTakeoverSkip = activeTakeover?.let { tc -> { onTakeoverAction(tc.cardId, "skip") } },
            onSwitchToDirectInput = if (isPrimaryAgent) {
                { onSwitchTarget(LivePanelTarget.DirectInput) }
            } else null,
            onClose = onClose,
            onCrossAppNavigate = { false },
            onMutated = onMutated,
            modifier = modifier,
        )
        is LivePanelTarget.DirectInput -> Column(modifier = modifier) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Default.DesktopWindows, contentDescription = null, tint = NavyAccent, modifier = Modifier.size(16.dp))
                Text(
                    text = "实时浏览器 · 直接输入",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = InkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isPrimaryAgent) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = SoftPanelBg,
                        border = BorderStroke(1.dp, LineColor),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                onSwitchTarget(
                                    LivePanelTarget.GatewayDesktop("家里桌面 (noVNC)", DEFAULT_GATEWAY_DESKTOP_PATH),
                                )
                            },
                    ) {
                        Text(
                            text = "切桌面",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = NavyAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = InkColor, modifier = Modifier.size(18.dp))
                }
            }
            HorizontalDivider(color = LineColor)
            HubWebPane(
                path = "/app/piweb/manage?embed=1&tab=direct&agent=$activeAgentId",
                prefs = prefs,
                client = gateway,
                reloadSignal = 0,
                enableZoom = false,
                onCrossAppNavigate = { false },
                onMutated = onMutated,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

internal fun cardExpiresAtOrNull(card: ChatCard?): String? = when (card) {
    is ChatCard.Approval -> card.expiresAt
    is ChatCard.Takeover -> card.expiresAt
    is ChatCard.SecretAsk -> card.expiresAt
    is ChatCard.WorkBenchConfirm -> card.expiresAt
    else -> null
}

internal fun shouldBlockExpiredCardAction(
    expiresAt: String?,
    action: String,
    nowMs: Long = System.currentTimeMillis(),
): Boolean {
    if (action == "stop" || action == "exit") return false
    val rem = computeCardExpiryRemainingMs(expiresAt, nowMs) ?: return false
    return rem <= 0L
}

private val HIDDEN_STREAM_CLOSED_RE = Regex(
    """<(memory|state|mr_ir|mr_mem_proposal)(?:\s[^>]*)?>[\s\S]*?</\1>""",
    RegexOption.IGNORE_CASE,
)
private val HIDDEN_STREAM_OPEN_RE = Regex(
    """<(memory|state|mr_ir|mr_mem_proposal)(?:\s[^>]*)?>""",
    RegexOption.IGNORE_CASE,
)
private val HIDDEN_STREAM_TAG_NAMES = listOf("memory", "state", "mr_ir", "mr_mem_proposal")

/**
 * Strips hidden internal runtime tags (`<mr_mem_proposal>`, `<memory>`, `<state>`, `<mr_ir>`)
 * from streaming `live.partialText` — including closed blocks, unclosed open blocks, and partial
 * opening tag prefixes at the very end of the stream — to eliminate streaming flicker.
 */
internal fun visiblePartial(text: String): String {
    if (text.isEmpty()) return ""
    var rest = HIDDEN_STREAM_CLOSED_RE.replace(text, "")
    val openMatch = HIDDEN_STREAM_OPEN_RE.find(rest)
    if (openMatch != null) {
        rest = rest.substring(0, openMatch.range.first)
    }
    // Guard against a half-streamed opening tag at the very tail, e.g. "<mr_mem_" or "<memory attr"
    val lastLt = rest.lastIndexOf('<')
    if (lastLt >= 0 && rest.indexOf('>', lastLt) < 0) {
        val tail = rest.substring(lastLt + 1).lowercase(Locale.US)
        val maybeHiddenPrefix = tail.isEmpty() || HIDDEN_STREAM_TAG_NAMES.any { tag ->
            tag.startsWith(tail) || tail.startsWith("$tag ") || tail.startsWith("$tag\t") || tail.startsWith("$tag\n")
        }
        if (maybeHiddenPrefix) {
            rest = rest.substring(0, lastLt)
        }
    }
    return rest.trimEnd()
}

private fun readFileUri(context: android.content.Context, uri: Uri, mime: String): ChatOutgoingFile? = runCatching {
    val name = queryDisplayName(context, uri) ?: "file"
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    if (bytes.size > 15 * 1024 * 1024) return null
    ChatOutgoingFile(name, mime.ifBlank { "application/octet-stream" }, Base64.encodeToString(bytes, Base64.NO_WRAP), bytes.size.toLong())
}.getOrNull()
