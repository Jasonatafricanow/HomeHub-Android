package com.jason.homehub.ui

import android.content.ClipboardManager
import android.content.Context
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jason.homehub.data.HubDeepLink
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.QrChallengeInfo
import com.jason.homehub.data.QrDecodeHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private val WarmInkBg = Color(0xFF141311)
private val WarmInkCard = Color(0xFF1E1D1A)
private val WarmInkBorder = Color(0xFF34312C)
private val WarmInkText = Color(0xFFF2EFE9)
private val WarmInkMuted = Color(0xFFA7A196)
private val WarmInkAccent = Color(0xFF7CA6E8)

/**
 * Full-screen warm-ink QR scanner overlay (CameraX + offline ZXing, zero GMS).
 * Supports torch toggle, runtime camera permission fallback, and manual paste fallback.
 */
@Composable
fun QrScannerOverlay(
    hasCameraPermission: Boolean,
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onCodeScanned: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var torchOn by remember { mutableStateOf(false) }
    var hasTorch by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var cameraInitError by remember { mutableStateOf<String?>(null) }
    var statusTip by remember { mutableStateOf("对准电脑浏览器 :8780 登录页二维码，自动识别") }
    var lastWarnAtMs by remember { mutableLongStateOf(0L) }
    var showPasteDialog by remember { mutableStateOf(false) }

    val scanConsumed = remember { AtomicBoolean(false) }
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            analyzerExecutor.shutdownNow()
        }
    }

    LaunchedEffect(hasCameraPermission) {
        if (!hasCameraPermission) {
            onRequestCameraPermission()
        }
    }

    BackHandler(onBack = onClose)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(WarmInkBg),
    ) {
        if (hasCameraPermission && cameraInitError == null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val previewView = PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    }
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    cameraProviderFuture.addListener(
                        {
                            runCatching {
                                val provider = cameraProviderFuture.get()
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                @Suppress("DEPRECATION")
                                val analysis = ImageAnalysis.Builder()
                                    .setTargetResolution(Size(1280, 720))
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                    .also { useCase ->
                                        useCase.setAnalyzer(analyzerExecutor) { image ->
                                            try {
                                                if (scanConsumed.get()) return@setAnalyzer
                                                val raw = decodeImageProxy(image) ?: return@setAnalyzer
                                                val code = HubDeepLink.extractQrCodeFromPayload(raw)
                                                if (code != null) {
                                                    if (scanConsumed.compareAndSet(false, true)) {
                                                        ContextCompat.getMainExecutor(ctx).execute {
                                                            onCodeScanned(code)
                                                        }
                                                    }
                                                } else {
                                                    val now = System.currentTimeMillis()
                                                    if (now - lastWarnAtMs > 2500L) {
                                                        lastWarnAtMs = now
                                                        ContextCompat.getMainExecutor(ctx).execute {
                                                            statusTip = "未识别为中枢登录二维码，请对准 :8780 登录页"
                                                        }
                                                    }
                                                }
                                            } finally {
                                                image.close()
                                            }
                                        }
                                    }
                                provider.unbindAll()
                                val cam = provider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    analysis,
                                )
                                boundCamera = cam
                                hasTorch = cam.cameraInfo.hasFlashUnit()
                            }.onFailure { err ->
                                cameraInitError = err.message ?: "无法打开后置相机"
                            }
                        },
                        ContextCompat.getMainExecutor(ctx),
                    )
                    previewView
                },
            )

            // Warm-ink translucent scrim with crisp central cutout & glowing corner brackets
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
            ) {
                val frameSide = (size.minDimension * 0.66f).coerceIn(200.dp.toPx(), 300.dp.toPx())
                val left = (size.width - frameSide) / 2f
                val top = (size.height - frameSide) / 2f - 28.dp.toPx()
                val rect = Rect(Offset(left, top), ComposeSize(frameSide, frameSide))
                val cornerR = 16.dp.toPx()

                drawRect(color = WarmInkBg.copy(alpha = 0.68f))
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = rect.topLeft,
                    size = rect.size,
                    cornerRadius = CornerRadius(cornerR, cornerR),
                    blendMode = BlendMode.Clear,
                )
                drawRoundRect(
                    color = WarmInkText.copy(alpha = 0.28f),
                    topLeft = rect.topLeft,
                    size = rect.size,
                    cornerRadius = CornerRadius(cornerR, cornerR),
                    style = Stroke(width = 1.2.dp.toPx()),
                )

                val bracket = 26.dp.toPx()
                val stroke = 3.5.dp.toPx()
                // Top-left
                drawLine(WarmInkAccent, Offset(rect.left, rect.top + bracket), Offset(rect.left, rect.top), stroke, StrokeCap.Round)
                drawLine(WarmInkAccent, Offset(rect.left, rect.top), Offset(rect.left + bracket, rect.top), stroke, StrokeCap.Round)
                // Top-right
                drawLine(WarmInkAccent, Offset(rect.right - bracket, rect.top), Offset(rect.right, rect.top), stroke, StrokeCap.Round)
                drawLine(WarmInkAccent, Offset(rect.right, rect.top), Offset(rect.right, rect.top + bracket), stroke, StrokeCap.Round)
                // Bottom-left
                drawLine(WarmInkAccent, Offset(rect.left, rect.bottom - bracket), Offset(rect.left, rect.bottom), stroke, StrokeCap.Round)
                drawLine(WarmInkAccent, Offset(rect.left, rect.bottom), Offset(rect.left + bracket, rect.bottom), stroke, StrokeCap.Round)
                // Bottom-right
                drawLine(WarmInkAccent, Offset(rect.right - bracket, rect.bottom), Offset(rect.right, rect.bottom), stroke, StrokeCap.Round)
                drawLine(WarmInkAccent, Offset(rect.right, rect.bottom - bracket), Offset(rect.right, rect.bottom), stroke, StrokeCap.Round)
            }
        } else {
            // Permission denied or camera unavailable fallback card
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = WarmInkCard,
                    border = BorderStroke(1.dp, WarmInkBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            tint = WarmInkAccent,
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            text = if (cameraInitError != null) "相机暂不可用" else "需要相机权限进行离线扫码",
                            color = WarmInkText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = cameraInitError
                                ?: "扫码识别完全在手机本地离线完成，不上传任何画面。拒绝权限时仍可直接粘贴授权码或链接完成登录。",
                            color = WarmInkMuted,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            textAlign = TextAlign.Center,
                        )
                        if (!hasCameraPermission) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = onRequestCameraPermission,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = WarmInkAccent,
                                        contentColor = WarmInkBg,
                                    ),
                                ) {
                                    Text("授予相机权限", fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedButton(
                                    onClick = onOpenAppSettings,
                                    border = BorderStroke(1.dp, WarmInkBorder),
                                ) {
                                    Text("去系统设置", color = WarmInkText)
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = { showPasteDialog = true },
                            border = BorderStroke(1.dp, WarmInkAccent.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, tint = WarmInkAccent, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("粘贴授权码 / 链接登录", color = WarmInkAccent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Top floating toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(
                shape = CircleShape,
                color = WarmInkCard.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, WarmInkBorder),
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "关闭扫码",
                        tint = WarmInkText,
                    )
                }
            }
            Text(
                text = "扫码登录电脑端",
                color = WarmInkText,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Surface(
                shape = CircleShape,
                color = if (torchOn) WarmInkAccent else WarmInkCard.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, if (torchOn) WarmInkAccent else WarmInkBorder),
            ) {
                IconButton(
                    enabled = hasCameraPermission && hasTorch && cameraInitError == null,
                    onClick = {
                        val next = !torchOn
                        torchOn = next
                        runCatching { boundCamera?.cameraControl?.enableTorch(next) }
                    },
                ) {
                    Icon(
                        imageVector = if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = if (torchOn) "关闭闪光灯" else "开启闪光灯",
                        tint = if (torchOn) WarmInkBg else WarmInkText,
                    )
                }
            }
        }

        // Bottom hint & manual paste button
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = WarmInkCard.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, WarmInkBorder),
            ) {
                Text(
                    text = statusTip,
                    color = WarmInkText,
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            OutlinedButton(
                onClick = { showPasteDialog = true },
                border = BorderStroke(1.dp, WarmInkBorder),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = WarmInkCard.copy(alpha = 0.92f)),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, tint = WarmInkAccent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("手动粘贴授权码 / 链接", color = WarmInkText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }

    if (showPasteDialog) {
        QrManualPasteDialog(
            context = context,
            onDismiss = { showPasteDialog = false },
            onSubmitCode = { code ->
                showPasteDialog = false
                if (scanConsumed.compareAndSet(false, true)) {
                    onCodeScanned(code)
                }
            },
        )
    }
}

@Composable
private fun QrManualPasteDialog(
    context: Context,
    onDismiss: () -> Unit,
    onSubmitCode: (String) -> Unit,
) {
    var input by remember { mutableStateOf("") }
    var errMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        title = { Text("粘贴授权码或链接", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = InkColor) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "支持粘贴 zhongshu://qr-login?code=... 完整链接，或直接粘贴授权码。",
                    fontSize = 12.5.sp,
                    color = MutedColor,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        errMsg = null
                    },
                    label = { Text("二维码链接 / 授权码") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
                        if (clip.isNotBlank()) {
                            input = clip
                            errMsg = null
                        } else {
                            errMsg = "剪贴板为空"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("从剪贴板填入")
                }
                if (!errMsg.isNullOrBlank()) {
                    Text(errMsg!!, color = VermilionMark, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = HubDeepLink.extractQrCodeFromPayload(input)
                    if (parsed != null) {
                        onSubmitCode(parsed)
                    } else {
                        errMsg = "格式无效，请粘贴完整 zhongshu://qr-login 链接或有效授权码"
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = NavyAccent, contentColor = OnAccentColor),
            ) { Text("识别并核对") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/**
 * Confirmation dialog shown after scanning/deep-linking a QR login challenge.
 * Fetches challenge metadata via HubGatewayClient (LAN <-> Tailscale failover) and lets the owner
 * inspect device/IP + 6-char verify code before approving (30d session) or rejecting.
 */
@Composable
fun QrLoginConfirmDialog(
    code: String,
    client: HubGatewayClient,
    onDismiss: () -> Unit,
    onRescan: () -> Unit,
    onFinished: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var submitting by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<QrChallengeInfo?>(null) }
    var remainingSec by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var doneState by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    fun loadInfo() {
        scope.launch {
            loading = true
            errorMsg = null
            client.fetchQrLoginInfo(code)
                .onSuccess { fetched ->
                    info = fetched
                    remainingSec = fetched.expiresInSec
                }
                .onFailure { err ->
                    errorMsg = err.message ?: "无法查询二维码信息，请检查网络"
                }
            loading = false
        }
    }

    LaunchedEffect(code) {
        loadInfo()
    }

    LaunchedEffect(info?.code, info?.status, remainingSec > 0) {
        val current = info ?: return@LaunchedEffect
        if (current.status != "pending" || remainingSec <= 0) return@LaunchedEffect
        while (remainingSec > 0 && doneState == null) {
            delay(1000L)
            remainingSec = (remainingSec - 1).coerceAtLeast(0)
        }
    }

    fun submitDecision(approve: Boolean) {
        if (submitting) return
        scope.launch {
            submitting = true
            errorMsg = null
            client.confirmQrLogin(code, approve = approve)
                .onSuccess { res ->
                    val okMsg = res.message.ifBlank {
                        if (approve) "已授权电脑端登录（有效期 30 天）" else "已拒绝本次电脑端登录请求"
                    }
                    doneState = approve to okMsg
                    onFinished(okMsg)
                }
                .onFailure { err ->
                    errorMsg = err.message ?: "提交失败，请重试"
                }
            submitting = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        containerColor = CardBg,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = when {
                        doneState?.first == true -> Icons.Default.CheckCircle
                        doneState?.first == false -> Icons.Default.Warning
                        else -> Icons.Default.Computer
                    },
                    contentDescription = null,
                    tint = when {
                        doneState?.first == true -> OkGreen
                        doneState?.first == false -> VermilionMark
                        else -> NavyAccent
                    },
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = when {
                        doneState?.first == true -> "授权登录成功"
                        doneState?.first == false -> "已拒绝登录请求"
                        else -> "确认电脑端扫码登录"
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = InkColor,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    doneState != null -> {
                        val (approved, msg) = doneState!!
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (approved) OkGreenSoft else VermilionSoft,
                            border = BorderStroke(
                                1.dp,
                                if (approved) OkGreen.copy(alpha = 0.4f) else VermilionMark.copy(alpha = 0.4f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = msg,
                                    color = if (approved) OkGreen else VermilionMark,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                )
                                Text(
                                    text = if (approved) {
                                        "电脑浏览器将在 2 秒内自动进入 HomeHub 统一门户。"
                                    } else {
                                        "本次一次性二维码已作废，电脑端不会获得任何访问权限。"
                                    },
                                    color = MutedColor,
                                    fontSize = 12.5.sp,
                                )
                            }
                        }
                    }

                    loading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.4.dp,
                                color = NavyAccent,
                            )
                            Spacer(Modifier.size(10.dp))
                            Text("正在向中枢网关核对扫码来源…", fontSize = 13.sp, color = MutedColor)
                        }
                    }

                    errorMsg != null && info == null -> {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = VermilionSoft,
                            border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = errorMsg!!,
                                color = VermilionMark,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }

                    info != null -> {
                        val data = info!!
                        val expiredNow = data.status == "expired" || (data.status == "pending" && remainingSec <= 0)
                        val canDecide = data.status == "pending" && remainingSec > 0

                        // Prominent 6-char verify code card
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = NavySoft,
                            border = BorderStroke(1.dp, NavyAccent.copy(alpha = 0.38f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 14.dp, horizontal = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("请核对电脑屏幕上的 6 位安全核对码", fontSize = 11.5.sp, color = MutedColor)
                                Text(
                                    text = data.verifyCode.ifBlank { "--- ---" },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 3.sp,
                                    color = NavyAccent,
                                )
                            }
                        }

                        // Source device, IP, and countdown
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SoftPanelBg,
                            border = BorderStroke(1.dp, LineColor),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                InfoRow("登录设备", data.deviceSummary)
                                InfoRow("来源 IP", data.clientIp.ifBlank { "未知" })
                                InfoRow(
                                    "有效状态",
                                    when {
                                        expiredNow -> "已过期，请在电脑端刷新二维码"
                                        data.status == "approved" -> "已被授权"
                                        data.status == "rejected" -> "已被拒绝"
                                        else -> "待确认 · 剩余 ${remainingSec} 秒"
                                    },
                                    valueColor = if (canDecide) OkGreen else VermilionMark,
                                )
                            }
                        }

                        if (!errorMsg.isNullOrBlank()) {
                            Text(errorMsg!!, color = VermilionMark, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            val data = info
            val canDecide = doneState == null && !loading && data != null && data.status == "pending" && remainingSec > 0
            when {
                doneState != null -> {
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent, contentColor = OnAccentColor),
                    ) { Text("完成") }
                }
                canDecide -> {
                    Button(
                        onClick = { submitDecision(approve = true) },
                        enabled = !submitting,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent, contentColor = OnAccentColor),
                    ) {
                        if (submitting) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = OnAccentColor)
                            Spacer(Modifier.size(6.dp))
                        }
                        Text("确认授权登录（30 天）", fontWeight = FontWeight.SemiBold)
                    }
                }
                !loading -> {
                    Button(
                        onClick = onRescan,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent, contentColor = OnAccentColor),
                    ) { Text("重新扫码") }
                }
            }
        },
        dismissButton = {
            val data = info
            val canDecide = doneState == null && !loading && data != null && data.status == "pending" && remainingSec > 0
            if (canDecide) {
                OutlinedButton(
                    onClick = { submitDecision(approve = false) },
                    enabled = !submitting,
                    border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.55f)),
                ) {
                    Text("拒绝", color = VermilionMark, fontWeight = FontWeight.SemiBold)
                }
            } else if (doneState == null) {
                TextButton(enabled = !submitting, onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}

@Composable
private fun InfoRow(label: String, value: String, valueColor: Color = InkColor) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.sp, color = MutedColor)
        Text(value, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = valueColor)
    }
}

private fun decodeImageProxy(image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val yBytes = ByteArray(width * height)
    if (pixelStride == 1 && rowStride == width) {
        buffer.rewind()
        buffer.get(yBytes, 0, minOf(yBytes.size, buffer.remaining()))
    } else {
        val rowBuf = ByteArray(rowStride)
        buffer.rewind()
        for (row in 0 until height) {
            val avail = minOf(rowStride, buffer.remaining())
            if (avail <= 0) break
            buffer.get(rowBuf, 0, avail)
            val dstBase = row * width
            if (pixelStride == 1) {
                System.arraycopy(rowBuf, 0, yBytes, dstBase, minOf(width, avail))
            } else {
                for (col in 0 until width) {
                    val idx = col * pixelStride
                    if (idx < avail) yBytes[dstBase + col] = rowBuf[idx]
                }
            }
        }
    }
    return QrDecodeHelper.decodeQrFromYuv(yBytes, width, height)
}
