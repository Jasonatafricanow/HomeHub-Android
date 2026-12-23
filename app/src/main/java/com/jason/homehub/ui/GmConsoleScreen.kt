package com.jason.homehub.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.view.ViewGroup
import android.view.Window
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.jason.homehub.data.HubPrefs
import kotlinx.coroutines.launch

private val GmBarBg = Color(0xFF101521)
private val GmSurfaceDark = Color(0xFF0B0F19)
private val GmCardDark = Color(0xFF161D2E)
private val GmBorderDark = Color(0xFF26324A)
private val GmTextPrimary = Color(0xFFF3F5FA)
private val GmTextMuted = Color(0xFF9AA7C0)
private val GmHttpsAccent = Color(0xFF34D399)
private val GmDirectAccent = Color(0xFFF59E0B)
private val GmDangerAccent = Color(0xFFF87171)

private data class PendingHttpAuth(
    val handler: HttpAuthHandler,
    val host: String,
    val realm: String,
)

/**
 * Full-viewport WebView host for an external admin console inside HomeHub.
 *
 * Synced with WorkBench-Android's hardened GM implementation and extended with:
 * - Android 15 edge-to-edge WindowInsets.safeDrawing + dark system bar icon contrast
 * - LOAD_NO_CACHE + cache-clearing hard refresh so server updates show up immediately
 * - Auto `?embed=1` preservation & HTTP 401/Basic Auth recovery (no bare JSON unauthorized dead-end)
 * - Surgical GM-only session logout (never touches 中枢's own gateway cookie)
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GmConsolePane(
    prefs: HubPrefs,
    onBack: () -> Unit,
    applySystemBarInsets: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var source by remember {
        mutableStateOf(if (prefs.gmUseDirectIp) GmSource.DIRECT_IP else GmSource.HTTPS)
    }
    val directUrl = remember(prefs.gmDirectUrl) {
        GmConsoleConfig.normalizeDirectUrl(prefs.gmDirectUrl)
    }
    val targetUrl = remember(source, directUrl) {
        GmConsoleConfig.resolveUrl(source, directUrl)
    }

    val latestDirectUrl by rememberUpdatedState(directUrl)
    val latestSource by rememberUpdatedState(source)
    val latestTargetUrl by rememberUpdatedState(targetUrl)

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var lastLoadedTarget by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSslError by remember { mutableStateOf(false) }
    var pendingHttpAuth by remember { mutableStateOf<PendingHttpAuth?>(null) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var autoRecoverAttempts by remember { mutableIntStateOf(0) }

    fun flushCookiesQuietly() {
        runCatching { CookieManager.getInstance().flush() }
    }

    fun switchSource(next: GmSource) {
        source = next
        prefs.gmUseDirectIp = (next == GmSource.DIRECT_IP)
        errorMessage = null
        isSslError = false
        autoRecoverAttempts = 0
        pendingHttpAuth?.handler?.cancel()
        pendingHttpAuth = null
        val dest = GmConsoleConfig.resolveUrl(next, directUrl)
        lastLoadedTarget = dest
        webViewRef?.apply {
            clearCache(false)
            loadUrl(dest)
        }
        scope.launch {
            val host = GmConsoleConfig.extractHost(dest)
            snackbar.showSnackbar("已切换至 ${next.label} ($host)")
        }
    }

    fun hardReloadCurrent() {
        errorMessage = null
        isSslError = false
        autoRecoverAttempts = 0
        val wv = webViewRef ?: return
        runCatching { wv.clearCache(true) }
        val current = wv.url
        if (current.isNullOrBlank() || current == "about:blank") {
            lastLoadedTarget = targetUrl
            wv.loadUrl(targetUrl)
        } else {
            val ensured = GmConsoleConfig.ensureEmbedQueryIfAdmin(current)
            if (ensured != null) {
                wv.loadUrl(ensured)
            } else {
                wv.reload()
            }
        }
        scope.launch {
            snackbar.showSnackbar("已清理缓存并拉取最新 GM 后台")
        }
    }

    fun performLogout() {
        showLogoutConfirm = false
        pendingHttpAuth?.handler?.cancel()
        pendingHttpAuth = null
        errorMessage = null
        isSslError = false
        autoRecoverAttempts = 0
        val wv = webViewRef
        lastLoadedTarget = targetUrl
        clearGmSession(
            context = context,
            webView = wv,
            customDirectUrl = directUrl,
            onDone = {
                wv?.loadUrl(targetUrl)
            },
        )
        scope.launch {
            snackbar.showSnackbar("已退出 GM 登录并清理登录态与缓存")
        }
    }

    fun openExternal() {
        val url = webViewRef?.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: targetUrl
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    BackHandler(enabled = true) {
        val pending = pendingHttpAuth
        if (pending != null) {
            pending.handler.cancel()
            pendingHttpAuth = null
            return@BackHandler
        }
        val wv = webViewRef
        if (wv != null && (canGoBack || wv.canGoBack())) {
            wv.goBack()
        } else {
            flushCookiesQuietly()
            onBack()
        }
    }

    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                flushCookiesQuietly()
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            pendingHttpAuth?.handler?.cancel()
            pendingHttpAuth = null
            flushCookiesQuietly()
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    if (applySystemBarInsets) {
        val view = LocalView.current
        val hubColors = LocalHubColors.current
        DisposableEffect(view, hubColors.isDark, hubColors.bg) {
            val window = view.context.findActivityWindow()
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            runCatching {
                controller?.isAppearanceLightStatusBars = false
                controller?.isAppearanceLightNavigationBars = false
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    @Suppress("DEPRECATION")
                    window?.statusBarColor = GmBarBg.toArgb()
                    @Suppress("DEPRECATION")
                    window?.navigationBarColor = GmSurfaceDark.toArgb()
                }
            }
            onDispose {
                runCatching {
                    val lightBars = !hubColors.isDark
                    controller?.isAppearanceLightStatusBars = lightBars
                    controller?.isAppearanceLightNavigationBars = lightBars
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                        @Suppress("DEPRECATION")
                        window?.statusBarColor = hubColors.bg.toArgb()
                        @Suppress("DEPRECATION")
                        window?.navigationBarColor = hubColors.bg.toArgb()
                    }
                }
            }
        }
    }

    val topBarSafeInsets = WindowInsets.safeDrawing.only(
        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
    )
    val contentSafeInsets = if (applySystemBarInsets) {
        WindowInsets.safeDrawing
    } else {
        WindowInsets.ime
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = GmSurfaceDark,
        contentWindowInsets = contentSafeInsets,
        topBar = {
            Surface(
                color = GmBarBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (applySystemBarInsets) {
                                    Modifier.windowInsetsPadding(topBarSafeInsets)
                                } else {
                                    Modifier
                                },
                            )
                            .height(44.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                flushCookiesQuietly()
                                onBack()
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回中枢",
                                tint = GmTextPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Text(
                            text = "外部管理面板",
                            color = GmTextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )

                        val pillAccent = if (source == GmSource.HTTPS) GmHttpsAccent else GmDirectAccent
                        Surface(
                            color = pillAccent.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, pillAccent.copy(alpha = 0.45f)),
                            modifier = Modifier.clickable { switchSource(source.toggled()) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SwapHoriz,
                                    contentDescription = "切换源",
                                    tint = pillAccent,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = source.badge,
                                    color = pillAccent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }

                        Spacer(Modifier.width(2.dp))

                        IconButton(
                            onClick = { hardReloadCurrent() },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "清缓存刷新",
                                tint = GmTextPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        IconButton(
                            onClick = { openExternal() },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "外部浏览器打开",
                                tint = GmTextMuted,
                                modifier = Modifier.size(17.dp),
                            )
                        }

                        IconButton(
                            onClick = { showLogoutConfirm = true },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Logout,
                                contentDescription = "退出登录",
                                tint = GmDangerAccent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = GmBorderDark)
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .background(GmSurfaceDark),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setBackgroundColor(0xFF0B0F19.toInt())

                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        @Suppress("DEPRECATION")
                        settings.databaseEnabled = true
                        // Always bypass WebView cache so GM frontend/backend deployments take effect immediately
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(false)
                        settings.builtInZoomControls = false
                        settings.displayZoomControls = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress.coerceIn(0, 100)
                                if (newProgress >= 100) {
                                    loading = false
                                }
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val url = request?.url?.toString().orEmpty()
                                if (url.isBlank()) return false

                                val upgraded = GmConsoleConfig.maybeUpgradePrimaryHttps(url)
                                if (upgraded != null) {
                                    val ensured = GmConsoleConfig.ensureEmbedQueryIfAdmin(upgraded) ?: upgraded
                                    view?.loadUrl(ensured)
                                    return true
                                }

                                if (GmConsoleConfig.isAllowedInAppHost(url, latestDirectUrl)) {
                                    val ensured = GmConsoleConfig.ensureEmbedQueryIfAdmin(url)
                                    if (ensured != null) {
                                        view?.loadUrl(ensured)
                                        return true
                                    }
                                    return false
                                }

                                val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                if (scheme == "http" || scheme == "https") {
                                    runCatching {
                                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }
                                    return true
                                }
                                return false
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                loading = true
                                errorMessage = null
                                isSslError = false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                                canGoBack = view?.canGoBack() == true
                                flushCookiesQuietly()
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?,
                            ) {
                                if (request?.isForMainFrame != true) return
                                loading = false
                                isSslError = false
                                val desc = error?.description?.toString()?.takeIf { it.isNotBlank() }
                                    ?: "网络连接失败"
                                errorMessage = "无法加载 ${latestSource.label}：$desc"
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?,
                            ) {
                                if (request?.isForMainFrame != true) return
                                val status = errorResponse?.statusCode ?: return
                                if (status < 400) return
                                val reqUrl = request.url?.toString().orEmpty()
                                // If session expired or `?embed=1` was dropped on `/admin`, auto-recover once to embed entry
                                if (status == 401 && autoRecoverAttempts < 1) {
                                    autoRecoverAttempts += 1
                                    val dest = GmConsoleConfig.ensureEmbedQueryIfAdmin(reqUrl) ?: latestTargetUrl
                                    view?.post { view.loadUrl(dest) }
                                    return
                                }
                                loading = false
                                isSslError = false
                                errorMessage = when (status) {
                                    401 -> "登录状态已失效（HTTP 401），可点下方「重置登录」重新进入 GM 控制台。"
                                    403 -> "访问被拒（HTTP 403），请确认线路或切换到${latestSource.toggled().badge}。"
                                    in 500..599 -> "GM 服务端暂时异常（HTTP $status），请稍后重试或切至${latestSource.toggled().badge}。"
                                    else -> "页面返回异常状态（HTTP $status），可重试或切换线路。"
                                }
                            }

                            override fun onReceivedSslError(
                                view: WebView?,
                                handler: SslErrorHandler?,
                                error: SslError?,
                            ) {
                                handler?.cancel()
                                loading = false
                                isSslError = true
                                errorMessage = "HTTPS 证书校验未通过，为保护凭据安全已拒绝连接。请检查网络环境或服务端证书后重试。"
                            }

                            override fun onReceivedHttpAuthRequest(
                                view: WebView?,
                                handler: HttpAuthHandler?,
                                host: String?,
                                realm: String?,
                            ) {
                                if (handler == null) return
                                val currentUrl = view?.url.orEmpty()
                                val embedFix = GmConsoleConfig.ensureEmbedQueryIfAdmin(currentUrl)
                                if (embedFix != null && autoRecoverAttempts < 1) {
                                    autoRecoverAttempts += 1
                                    handler.cancel()
                                    view?.post { view.loadUrl(embedFix) }
                                    return
                                }
                                pendingHttpAuth?.handler?.cancel()
                                pendingHttpAuth = PendingHttpAuth(
                                    handler = handler,
                                    host = host.orEmpty().ifBlank { GmConsoleConfig.extractHost(currentUrl) },
                                    realm = realm.orEmpty(),
                                )
                            }
                        }

                        webViewRef = this
                        lastLoadedTarget = targetUrl
                        clearCache(false)
                        loadUrl(targetUrl)
                    }
                },
                update = { view ->
                    webViewRef = view
                    if (targetUrl != lastLoadedTarget) {
                        lastLoadedTarget = targetUrl
                        view.clearCache(false)
                        view.loadUrl(targetUrl)
                    }
                },
            )

            if (loading) {
                LinearProgressIndicator(
                    progress = { if (progress in 1..99) progress / 100f else 0.25f },
                    color = if (source == GmSource.HTTPS) GmHttpsAccent else GmDirectAccent,
                    trackColor = GmBorderDark,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.TopCenter),
                )
            }

            val err = errorMessage
            if (!err.isNullOrBlank()) {
                GmErrorOverlay(
                    message = err,
                    currentSource = source,
                    allowSwitchSource = !isSslError,
                    onRetry = { hardReloadCurrent() },
                    onSwitchSource = { switchSource(source.toggled()) },
                    onResetSession = { performLogout() },
                )
            }
        }
    }

    val authReq = pendingHttpAuth
    if (authReq != null) {
        GmHttpAuthDialog(
            host = authReq.host,
            realm = authReq.realm,
            onSubmit = { user, pass ->
                authReq.handler.proceed(user, pass)
                pendingHttpAuth = null
            },
            onBackToEmbed = {
                authReq.handler.cancel()
                pendingHttpAuth = null
                autoRecoverAttempts = 0
                lastLoadedTarget = targetUrl
                webViewRef?.loadUrl(targetUrl)
            },
            onCancel = {
                authReq.handler.cancel()
                pendingHttpAuth = null
            },
        )
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            containerColor = GmCardDark,
            titleContentColor = GmTextPrimary,
            textContentColor = GmTextMuted,
            title = { Text("退出 GM 登录", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "将清理外部管理面板域下的 Cookie、本地登录缓存与页面缓存（不影响中枢网关连接配置），并返回最新登录页。",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = { performLogout() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GmDangerAccent,
                        contentColor = Color(0xFF1A0808),
                    ),
                ) {
                    Text("确认退出", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text("取消", color = GmTextMuted)
                }
            },
        )
    }
}

@Composable
private fun GmErrorOverlay(
    message: String,
    currentSource: GmSource,
    allowSwitchSource: Boolean = true,
    onRetry: () -> Unit,
    onSwitchSource: () -> Unit,
    onResetSession: () -> Unit,
) {
    val alternate = currentSource.toggled()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GmSurfaceDark.copy(alpha = 0.94f))
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = GmCardDark,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, GmBorderDark),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "GM 后台加载受阻",
                    color = GmTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = message,
                    color = GmTextMuted,
                    fontSize = 13.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GmHttpsAccent,
                            contentColor = Color(0xFF062118),
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("清缓存重试", fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, maxLines = 1)
                    }
                    if (allowSwitchSource) {
                        OutlinedButton(
                            onClick = onSwitchSource,
                            border = BorderStroke(1.dp, GmDirectAccent.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "切至${alternate.badge}",
                                color = GmDirectAccent,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
                TextButton(
                    onClick = onResetSession,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                ) {
                    Text("重置 GM 登录态并重新登录", color = GmDangerAccent, fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
private fun GmHttpAuthDialog(
    host: String,
    realm: String,
    onSubmit: (username: String, password: String) -> Unit,
    onBackToEmbed: () -> Unit,
    onCancel: () -> Unit,
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = GmTextPrimary,
        unfocusedTextColor = GmTextPrimary,
        focusedLabelColor = GmHttpsAccent,
        unfocusedLabelColor = GmTextMuted,
        focusedBorderColor = GmHttpsAccent,
        unfocusedBorderColor = GmBorderDark,
        cursorColor = GmHttpsAccent,
    )

    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = GmCardDark,
        titleContentColor = GmTextPrimary,
        textContentColor = GmTextMuted,
        title = { Text("需要身份验证", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = buildString {
                        append("站点 $host 请求 HTTP Basic 鉴权")
                        if (realm.isNotBlank()) append("（$realm）")
                        append("。若需使用页内登录，可点下方直接返回嵌入模式。")
                    },
                    fontSize = 12.5.sp,
                    color = GmTextMuted,
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = onBackToEmbed,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                ) {
                    Text("返回嵌入模式 (?embed=1)", color = GmHttpsAccent, fontSize = 12.5.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(username.trim(), password) },
                enabled = username.isNotBlank() || password.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GmHttpsAccent,
                    contentColor = Color(0xFF062118),
                ),
            ) {
                Text("登录", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("取消", color = GmTextMuted)
            }
        },
    )
}

/**
 * Surgically clears cookies, WebStorage (localStorage/sessionStorage), HTTP Auth cache, and WebView cache
 * for external admin console origins without touching HomeHub's own gateway session.
 */
private fun clearGmSession(
    context: Context,
    webView: WebView?,
    customDirectUrl: String,
    onDone: () -> Unit = {},
) {
    runCatching {
        val cookieManager = CookieManager.getInstance()
        val origins = GmConsoleConfig.cookieCleanupOrigins(customDirectUrl)
        val probeUrls = buildList {
            addAll(origins)
            add(GmConsoleConfig.DEFAULT_HTTPS_URL)
            add(GmConsoleConfig.DEFAULT_DIRECT_URL)
            add(GmConsoleConfig.normalizeDirectUrl(customDirectUrl))
            webView?.url?.takeIf { GmConsoleConfig.isAllowedInAppHost(it, customDirectUrl) }?.let { add(it) }
        }.distinct()

        for (origin in origins) {
            val originHost = GmConsoleConfig.extractHost(origin)
            val cookieNames = linkedSetOf<String>()
            for (probe in probeUrls) {
                if (GmConsoleConfig.extractHost(probe) == originHost) {
                    cookieNames.addAll(GmConsoleConfig.parseCookieNames(cookieManager.getCookie(probe)))
                }
            }
            for (name in cookieNames) {
                for (directive in GmConsoleConfig.buildCookieClearDirectives(name, origin)) {
                    cookieManager.setCookie(origin, directive)
                }
            }
        }
        cookieManager.flush()
    }

    runCatching {
        val storage = WebStorage.getInstance()
        for (origin in GmConsoleConfig.cookieCleanupOrigins(customDirectUrl)) {
            storage.deleteOrigin(origin)
        }
    }

    runCatching {
        @Suppress("DEPRECATION")
        WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
    }

    if (webView != null) {
        val ranJs = runCatching {
            webView.evaluateJavascript(
                "(function(){try{localStorage.clear();sessionStorage.clear();}catch(e){}})();",
            ) {
                runCatching { webView.clearCache(true) }
                onDone()
            }
        }.isSuccess
        if (!ranJs) {
            runCatching { webView.clearCache(true) }
            onDone()
        }
    } else {
        onDone()
    }
}

private tailrec fun Context.findActivityWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.findActivityWindow()
    else -> null
}
