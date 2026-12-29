package com.jason.homehub.ui

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.widget.Toast
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import kotlinx.coroutines.launch

/**
 * Unified authenticated WebView pane for all NAS internal panels behind zhongshu-gateway (:8780).
 *
 * - Warm paper background (#F8F7F3) prevents dark flashes.
 * - Optional `forceLightPaperProxy` locks MetaCubeXD to warm paper light theme matching the native shell.
 * - `home-console` natively honors `?embed=1&agent=<id>` with zero outer chrome, so zero DOM nav hacks are needed.
 */
internal enum class WebSchemeAction {
    HTTP_WEB,
    APP_DEEP_LINK,
    EXTERNAL_INTENT,
    BLOCK,
}

internal fun classifyWebViewScheme(rawScheme: String?): WebSchemeAction = when (rawScheme?.lowercase().orEmpty()) {
    "http", "https" -> WebSchemeAction.HTTP_WEB
    "zhongshu", "homehub" -> WebSchemeAction.APP_DEEP_LINK
    "mailto", "tel" -> WebSchemeAction.EXTERNAL_INTENT
    else -> WebSchemeAction.BLOCK
}

private fun encodePathSegmentUtf8(segment: String): String {
    val bytes = segment.toByteArray(Charsets.UTF_8)
    val sb = StringBuilder(bytes.size)
    for (b in bytes) {
        val c = b.toInt() and 0xFF
        val unreserved = (c in 'A'.code..'Z'.code) ||
            (c in 'a'.code..'z'.code) ||
            (c in '0'.code..'9'.code) ||
            c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code ||
            c == '!'.code || c == '$'.code || c == '&'.code || c == '\''.code ||
            c == '('.code || c == ')'.code || c == '*'.code || c == '+'.code ||
            c == ','.code || c == ';'.code || c == '='.code || c == ':'.code || c == '@'.code
        if (unreserved) {
            sb.append(c.toChar())
        } else {
            sb.append('%')
            sb.append("0123456789ABCDEF"[c ushr 4])
            sb.append("0123456789ABCDEF"[c and 0x0F])
        }
    }
    return sb.toString()
}

internal fun encodeWebPathSegments(rawPath: String): String {
    val normalized = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
    val hashIdx = normalized.indexOf('#')
    val beforeHash = if (hashIdx >= 0) normalized.substring(0, hashIdx) else normalized
    val hashSuffix = if (hashIdx >= 0) normalized.substring(hashIdx) else ""
    val qIdx = beforeHash.indexOf('?')
    val pathOnly = if (qIdx >= 0) beforeHash.substring(0, qIdx) else beforeHash
    val querySuffix = if (qIdx >= 0) beforeHash.substring(qIdx) else ""
    val trailingSlash = pathOnly.length > 1 && pathOnly.endsWith("/")
    val encodedSegments = pathOnly.split('/')
        .filter { it.isNotEmpty() && it != "." && it != ".." }
        .map { encodePathSegmentUtf8(it) }
    return buildString {
        append('/')
        append(encodedSegments.joinToString("/"))
        if (trailingSlash && encodedSegments.isNotEmpty()) append('/')
        append(querySuffix)
        append(hashSuffix)
    }
}

internal fun appendThemeQueryParam(rawUrl: String, isDark: Boolean): String {
    if (rawUrl.isBlank()) return rawUrl
    val themeVal = if (isDark) "dark" else "light"
    val hashIdx = rawUrl.indexOf('#')
    val beforeHash = if (hashIdx >= 0) rawUrl.substring(0, hashIdx) else rawUrl
    val hashPart = if (hashIdx >= 0) rawUrl.substring(hashIdx) else ""
    val qIdx = beforeHash.indexOf('?')
    if (qIdx < 0) {
        return "$beforeHash?theme=$themeVal$hashPart"
    }
    val base = beforeHash.substring(0, qIdx)
    val query = beforeHash.substring(qIdx + 1)
    val pairs = query.split('&').filter { it.isNotEmpty() }.toMutableList()
    var replaced = false
    for (i in pairs.indices) {
        val key = pairs[i].substringBefore('=')
        if (key == "theme") {
            pairs[i] = "theme=$themeVal"
            replaced = true
        }
    }
    if (!replaced) pairs.add("theme=$themeVal")
    return "$base?${pairs.joinToString("&")}$hashPart"
}

internal fun extractUrlPathPure(rawUrl: String?): String {
    val s = rawUrl?.trim().orEmpty()
    if (s.isEmpty()) return ""
    val withoutFragment = s.substringBefore('#')
    val withoutQuery = withoutFragment.substringBefore('?')
    val schemeSep = withoutQuery.indexOf("://")
    if (schemeSep >= 0) {
        val afterAuthority = withoutQuery.indexOf('/', schemeSep + 3)
        return if (afterAuthority >= 0) withoutQuery.substring(afterAuthority) else "/"
    }
    return if (withoutQuery.startsWith("/")) withoutQuery else ""
}

internal fun isRecoverableGatewaySubrequest401(
    isOverride: Boolean,
    allowedHost: String,
    requestHost: String,
    requestPath: String,
    isForMainFrame: Boolean,
): Boolean {
    if (isForMainFrame || isOverride) return false
    val expectedHost = allowedHost.trim().lowercase()
    val actualHost = requestHost.trim().lowercase()
    if (expectedHost.isEmpty() || actualHost != expectedHost) return false
    val p = requestPath.trim()
    if (p.isEmpty()) return false
    if (
        p == "/_hub/auth" ||
        p.startsWith("/_hub/auth/") ||
        p == "/_hub/login" ||
        p.startsWith("/_hub/login/") ||
        p == "/_hub/logout" ||
        p.startsWith("/_hub/qr/")
    ) {
        return false
    }
    return p.contains("/api/") ||
        p.endsWith("/api") ||
        p.startsWith("/_hub/") ||
        p.startsWith("/_miband/") ||
        p.startsWith("/ow/") ||
        p.startsWith("/app/")
}

/**
 * Coordinates single-flight, cooldown-guarded WebView session re-authentication across both
 * main-frame HTTP 401 responses and same-origin gateway API/app sub-resource 401 responses,
 * while preventing infinite reload loops when credentials or upstream services persistently 401.
 */
internal class WebAuthRecoveryGate(
    private val cooldownMs: Long = 15_000L,
    private val postReloadVerifyWindowMs: Long = 12_000L,
    private val quietResetMs: Long = 60_000L,
) {
    private var inFlight: Boolean = false
    private var mainFrameReloginTried: Boolean = false
    private var mainFrameHttpErrorCode: Int = 0
    private var lastReloginAttemptMs: Long = 0L
    private var pendingSubrequestReload: Boolean = false
    private var subrequestReloadStartedMs: Long = 0L
    private var subrequestCircuitOpen: Boolean = false
    private var lastSubrequest401Ms: Long = 0L

    @Synchronized
    fun reset() {
        inFlight = false
        mainFrameReloginTried = false
        mainFrameHttpErrorCode = 0
        lastReloginAttemptMs = 0L
        pendingSubrequestReload = false
        subrequestReloadStartedMs = 0L
        subrequestCircuitOpen = false
        lastSubrequest401Ms = 0L
    }

    @Synchronized
    fun onMainFrameStarted(nowMs: Long = System.currentTimeMillis()) {
        mainFrameHttpErrorCode = 0
        if (pendingSubrequestReload) {
            pendingSubrequestReload = false
            subrequestReloadStartedMs = nowMs
        }
    }

    @Synchronized
    fun onMainFrameHttpError(statusCode: Int) {
        if (statusCode >= 400) {
            mainFrameHttpErrorCode = statusCode
        }
    }

    @Synchronized
    fun onMainFrameFinished(rawUrl: String?) {
        val path = extractUrlPathPure(rawUrl)
        if (!inFlight && mainFrameHttpErrorCode == 0 && !path.startsWith("/_hub/login")) {
            mainFrameReloginTried = false
        }
    }

    @Synchronized
    fun tryBeginMainFrameRelogin(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (inFlight || mainFrameReloginTried) return false
        inFlight = true
        mainFrameReloginTried = true
        lastReloginAttemptMs = nowMs
        return true
    }

    @Synchronized
    fun tryBeginSubrequestRelogin(nowMs: Long = System.currentTimeMillis()): Boolean {
        val prev401Ms = lastSubrequest401Ms
        lastSubrequest401Ms = nowMs
        if (subrequestCircuitOpen && prev401Ms > 0L && (nowMs - prev401Ms) >= quietResetMs) {
            subrequestCircuitOpen = false
            subrequestReloadStartedMs = 0L
        }
        if (
            !inFlight &&
            !pendingSubrequestReload &&
            subrequestReloadStartedMs > 0L &&
            (nowMs - subrequestReloadStartedMs) in 0L..postReloadVerifyWindowMs
        ) {
            subrequestCircuitOpen = true
            return false
        }
        if (inFlight || subrequestCircuitOpen || pendingSubrequestReload) return false
        if (lastReloginAttemptMs > 0L && (nowMs - lastReloginAttemptMs) in 0L until cooldownMs) {
            return false
        }
        inFlight = true
        lastReloginAttemptMs = nowMs
        return true
    }

    @Synchronized
    fun finishRelogin(
        nowMs: Long = System.currentTimeMillis(),
        success: Boolean,
        wasSubrequest: Boolean,
    ) {
        inFlight = false
        lastReloginAttemptMs = nowMs
        if (wasSubrequest) {
            if (success) {
                pendingSubrequestReload = true
            } else {
                subrequestCircuitOpen = true
            }
        }
    }
}

internal const val SOFT_REFRESH_JS =
    "(function(){try{if(typeof window.refreshAll==='function'){window.refreshAll();return 'soft';}}catch(e){}return 'reload';})();"

internal fun shouldFallbackToFullReload(jsEvalResult: String?): Boolean {
    val clean = jsEvalResult?.trim()?.trim('"')?.trim('\'') ?: return true
    return clean != "soft"
}

internal fun isDestructiveJsConfirm(message: String): Boolean {
    val lower = message.lowercase()
    return listOf("删除", "移除", "扔掉", "清空", "作废", "撤销", "delete", "remove", "discard").any {
        lower.contains(it)
    }
}

internal fun shouldUseNumericJsPromptKeyboard(message: String, defaultValue: String): Boolean {
    val trimmedDefault = defaultValue.trim()
    if (trimmedDefault.isNotEmpty()) {
        if (trimmedDefault.contains('-') && trimmedDefault.count { it == '-' } >= 2) return false
        val parsed = trimmedDefault.toDoubleOrNull()
        return parsed != null && parsed.isFinite()
    }
    val lower = message.lowercase()
    val hasTextCue = listOf("日期", "时间", "方式", "说明", "症状", "名称", "备注", "yyyy-mm-dd").any {
        lower.contains(it)
    }
    if (hasTextCue) return false
    return listOf("克", "克重", "份量", "kg", "kcal", "bpm", "ml", "分钟").any { lower.contains(it) }
}

private sealed interface WebJsDialogState {
    val message: String

    fun cancelSafely()

    data class Alert(
        override val message: String,
        val result: JsResult,
    ) : WebJsDialogState {
        override fun cancelSafely() {
            runCatching { result.cancel() }
        }
    }

    data class Confirm(
        override val message: String,
        val result: JsResult,
    ) : WebJsDialogState {
        override fun cancelSafely() {
            runCatching { result.cancel() }
        }
    }

    data class Prompt(
        override val message: String,
        val defaultValue: String,
        val result: JsPromptResult,
    ) : WebJsDialogState {
        override fun cancelSafely() {
            runCatching { result.cancel() }
        }
    }
}

class HubWebController {
    @Volatile
    private var attachedView: WebView? = null

    internal fun attach(view: WebView) {
        attachedView = view
    }

    internal fun detach(view: WebView?) {
        if (view == null || attachedView === view) {
            attachedView = null
        }
    }

    fun evaluateJs(script: String) {
        val wv = attachedView ?: return
        wv.post {
            runCatching { wv.evaluateJavascript(script, null) }
        }
    }

    /**
     * Triggers an in-page `window.refreshAll()` when available so the active member, tab, scroll
     * position, and Leaflet viewport stay intact; falls back to `WebView.reload()` otherwise.
     */
    fun softRefreshOrReload() {
        val wv = attachedView ?: return
        wv.post {
            runCatching {
                wv.evaluateJavascript(SOFT_REFRESH_JS) { result ->
                    if (shouldFallbackToFullReload(result)) {
                        runCatching { wv.reload() }
                    }
                }
            }.onFailure {
                runCatching { wv.reload() }
            }
        }
    }

    fun focusAndShowSoftKeyboard(preFocusJs: String? = null) {
        val wv = attachedView ?: return
        wv.post {
            runCatching {
                wv.isFocusable = true
                wv.isFocusableInTouchMode = true
                wv.requestFocus()
                if (!preFocusJs.isNullOrBlank()) {
                    wv.evaluateJavascript(preFocusJs, null)
                }
                val imm = wv.context.getSystemService(InputMethodManager::class.java)
                imm?.showSoftInput(wv, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    fun resetZoom(afterResetJs: String? = null) {
        val wv = attachedView ?: return
        wv.post {
            runCatching {
                var guard = 0
                while (guard < 12 && wv.zoomOut()) {
                    guard += 1
                }
                wv.setInitialScale(0)
                if (!afterResetJs.isNullOrBlank()) {
                    wv.evaluateJavascript(afterResetJs, null)
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HubWebPane(
    path: String,
    prefs: HubPrefs,
    client: HubGatewayClient,
    overrideUrl: String = "",
    reloadSignal: Int = 0,
    isVisible: Boolean = true,
    compactWorkbenchDetail: Boolean = false,
    hideWorkbenchMast: Boolean = false,
    forceLightPaperProxy: Boolean = false,
    enableZoom: Boolean = false,
    collapseNoVncSidebar: Boolean = false,
    controller: HubWebController? = null,
    onRequestFileChooser: ((ValueCallback<Array<Uri>>) -> Unit)? = null,
    onCrossAppNavigate: ((String) -> Boolean)? = null,
    onMutated: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hubColors = LocalHubColors.current
    val isDark = hubColors.isDark
    val webBgArgb = if (isDark) 0xFF141311.toInt() else 0xFFF8F7F3.toInt()

    val cleanOverride = remember(overrideUrl) {
        overrideUrl.trim().takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }.orEmpty()
    }
    val isOverride = cleanOverride.isNotEmpty()

    var baseUrl by remember { mutableStateOf(prefs.activeBaseUrl) }
    var sessionReady by remember(isOverride) { mutableStateOf(isOverride || prefs.sessionCookie.isNotBlank()) }
    var loading by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf<String?>(null) }
    val authRecoveryGate = remember { WebAuthRecoveryGate() }
    var autoFailoverTried by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewGeneration by remember { mutableIntStateOf(0) }
    var renderProcessDead by remember { mutableStateOf(false) }
    var lastLoadedUrl by remember { mutableStateOf("") }
    var lastReloadSignal by remember { mutableIntStateOf(reloadSignal) }
    var activeJsDialog by remember { mutableStateOf<WebJsDialogState?>(null) }
    var jsPromptInput by remember { mutableStateOf("") }
    val latestIsVisible by rememberUpdatedState(isVisible)

    fun dismissJsDialogSafely() {
        val pending = activeJsDialog ?: return
        activeJsDialog = null
        pending.cancelSafely()
    }

    fun destroyWebViewSafely(wv: WebView?) {
        if (wv == null) return
        dismissJsDialogSafely()
        controller?.detach(wv)
        runCatching {
            wv.stopLoading()
            wv.loadUrl("about:blank")
            wv.clearHistory()
            wv.removeAllViews()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
    }

    LaunchedEffect(isVisible) {
        if (!isVisible) {
            dismissJsDialogSafely()
            webViewRef?.clearFocus()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            destroyWebViewSafely(webViewRef)
            webViewRef = null
        }
    }

    fun handleSpecialScheme(u: Uri): Boolean {
        return when (classifyWebViewScheme(u.scheme)) {
            WebSchemeAction.APP_DEEP_LINK -> {
                val appIntent = Intent(Intent.ACTION_VIEW, u).apply {
                    setPackage(context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                val launched = runCatching { context.startActivity(appIntent); true }.getOrDefault(false)
                if (!launched) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, u)) }
                }
                true
            }
            WebSchemeAction.EXTERNAL_INTENT -> {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, u)) }
                    .onFailure { Toast.makeText(context, "未找到可打开此链接的应用", Toast.LENGTH_SHORT).show() }
                true
            }
            WebSchemeAction.BLOCK -> true
            WebSchemeAction.HTTP_WEB -> false
        }
    }

    val cleanPath = remember(path) { encodeWebPathSegments(path) }
    val zoomEnabled = remember(enableZoom, cleanPath, cleanOverride) {
        enableZoom || cleanPath.startsWith("/app/desktop") || cleanOverride.contains("vnc.html", ignoreCase = true)
    }
    val targetUrl = remember(baseUrl, cleanPath, cleanOverride) {
        when {
            cleanOverride.isNotEmpty() -> cleanOverride
            baseUrl.isBlank() -> ""
            else -> "${baseUrl.trimEnd('/')}$cleanPath"
        }
    }
    val latestIsDark by rememberUpdatedState(isDark)
    fun buildInitialLoadUrl(canonicalUrl: String): String =
        if (canonicalUrl.isBlank() || cleanOverride.isNotEmpty()) canonicalUrl else appendThemeQueryParam(canonicalUrl, latestIsDark)
    val allowedHost = remember(baseUrl, cleanOverride) {
        val source = if (cleanOverride.isNotEmpty()) cleanOverride else baseUrl
        runCatching { Uri.parse(source).host.orEmpty().lowercase() }.getOrDefault("")
    }
    val latestIsOverride by rememberUpdatedState(isOverride)
    val latestAllowedHost by rememberUpdatedState(allowedHost)
    val latestTargetUrl by rememberUpdatedState(targetUrl)
    val latestBaseUrl by rememberUpdatedState(baseUrl)

    fun retryLoad() {
        pageError = null
        authRecoveryGate.reset()
        autoFailoverTried = false
        loading = true
        val needRecreate = renderProcessDead || webViewRef == null
        renderProcessDead = false
        if (isOverride) {
            lastLoadedUrl = targetUrl
            if (needRecreate) {
                destroyWebViewSafely(webViewRef)
                webViewRef = null
                webViewGeneration += 1
            } else {
                webViewRef?.loadUrl(targetUrl)
            }
        } else {
            scope.launch {
                val resolved = client.resolveBaseUrl(forceProbe = true)
                if (resolved.isNotBlank()) baseUrl = resolved
                val auth = client.authenticateWebSession(forceBase = resolved)
                if (auth.isFailure && prefs.sessionCookie.isBlank()) {
                    loading = false
                    pageError = auth.exceptionOrNull()?.message ?: "网关会话认证失败"
                    return@launch
                }
                sessionReady = true
                val canonicalNow = "${resolved.trimEnd('/')}$cleanPath"
                lastLoadedUrl = canonicalNow
                val loadNow = buildInitialLoadUrl(canonicalNow)
                if (needRecreate) {
                    destroyWebViewSafely(webViewRef)
                    webViewRef = null
                    webViewGeneration += 1
                } else {
                    webViewRef?.loadUrl(loadNow)
                }
            }
        }
    }

    LaunchedEffect(prefs.lanUrl, prefs.tailscaleUrl, prefs.ownerToken, isOverride) {
        if (isOverride) {
            pageError = null
            sessionReady = true
            return@LaunchedEffect
        }
        val resolved = client.resolveBaseUrl()
        if (resolved.isNotBlank()) baseUrl = resolved
        if (prefs.sessionCookie.isBlank() && prefs.hasCredentials()) {
            val auth = client.authenticateWebSession(forceBase = resolved)
            if (auth.isSuccess) {
                pageError = null
                sessionReady = true
            } else {
                loading = false
                pageError = auth.exceptionOrNull()?.message ?: "网关会话认证失败"
            }
        } else {
            client.syncSessionCookieToWebView(resolved)
            pageError = null
            sessionReady = true
        }
    }

    fun injectNativeEnhancements(view: WebView?, darkMode: Boolean = isDark) {
        val themeAttr = if (darkMode) "dark" else "light"
        val wbExtra = when {
            compactWorkbenchDetail -> ".wd-spine{display:none!important}.wd-cols{display:block!important;grid-template-columns:1fr!important}.wd-sheet{padding:12px 14px 24px!important}"
            hideWorkbenchMast -> ".wd-spine .wd-nav,.wd-mast{display:none!important}.wd-sheet{padding-top:10px!important;padding-bottom:24px!important}"
            else -> ""
        }
        val proxyCss = if (forceLightPaperProxy) {
            if (darkMode) {
                ":root,[data-theme]{color-scheme:dark!important;}html,body,#__nuxt{background-color:#141311!important;color:#F2EFE9!important;}.bg-base-100{background-color:#1E1D1A!important;}.bg-base-200,.bg-base-300{background-color:#141311!important;}"
            } else {
                ":root,[data-theme]{color-scheme:light!important;--b1:97.4% 0.006 85!important;--b2:94.8% 0.008 85!important;--b3:90.2% 0.010 85!important;--bc:16% 0.005 85!important;--p:34% 0.09 258!important;--pc:99% 0 0!important;}html,body,#__nuxt{background-color:#F8F7F3!important;color:#1D1D1C!important;}.bg-base-100{background-color:#FFFFFF!important;}.bg-base-200,.bg-base-300{background-color:#F8F7F3!important;}"
            }
        } else ""
        val noVncCss = if (collapseNoVncSidebar) {
            "#noVNC_control_bar_anchor,#noVNC_control_bar_handle{opacity:0.25!important;pointer-events:none!important;}"
        } else ""
        val css = ".pb-hub,.wb-mob-nav{display:none!important}.mg{height:100dvh!important}$wbExtra$proxyCss$noVncCss"

        val noVncScript = if (collapseNoVncSidebar) {
            """
            try {
              var collapseBar = function() {
                var bar = document.getElementById('noVNC_control_bar');
                if (bar) bar.classList.remove('noVNC_open');
                var anchor = document.getElementById('noVNC_control_bar_anchor');
                if (anchor) anchor.classList.remove('noVNC_open');
              };
              collapseBar();
              setTimeout(collapseBar, 400);
              setTimeout(collapseBar, 1200);
            } catch(e) {}
            """.trimIndent()
        } else ""

        val proxyScript = if (forceLightPaperProxy) {
            """
            try {
              window.__zsTargetTheme = '$themeAttr';
              localStorage.setItem('autoSwitchTheme', 'false');
              localStorage.setItem('curTheme', window.__zsTargetTheme);
              localStorage.setItem('favDayTheme', 'light');
              localStorage.setItem('favNightTheme', 'dark');
              var enforce = function() {
                var want = window.__zsTargetTheme || '$themeAttr';
                if (document.documentElement.getAttribute('data-theme') !== want) {
                  document.documentElement.setAttribute('data-theme', want);
                }
              };
              enforce();
              if (!window.__zsThemeObs) {
                window.__zsThemeObs = new MutationObserver(enforce);
                window.__zsThemeObs.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
              }
            } catch(e) {}
            """.trimIndent()
        } else {
            """
            try {
              document.documentElement.setAttribute('data-theme', '$themeAttr');
              document.documentElement.style.colorScheme = '$themeAttr';
            } catch(e) {}
            """.trimIndent()
        }

        view?.evaluateJavascript(
            """
            (function(){
              try {
                var el = document.getElementById('zs-native-css');
                if (!el) { el = document.createElement('style'); el.id = 'zs-native-css'; document.head.appendChild(el); }
                el.textContent = ${org.json.JSONObject.quote(css)};
                var hub = document.querySelector('.pb-hub');
                if (hub && hub.nextElementSibling && hub.nextElementSibling.style && hub.nextElementSibling.style.height) {
                  hub.nextElementSibling.style.height = '100dvh';
                }
              } catch(e) {}
              $proxyScript
              $noVncScript
            })();
            """.trimIndent(),
            null,
        )
    }

    LaunchedEffect(isDark, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        wv.setBackgroundColor(webBgArgb)
        injectNativeEnhancements(wv, isDark)
    }

    BackHandler(enabled = isVisible && canGoBack) {
        webViewRef?.goBack()
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (loading || progress in 1..99) {
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    color = NavyAccent,
                    trackColor = LineColor,
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            } else {
                LinearProgressIndicator(
                    color = NavyAccent,
                    trackColor = LineColor,
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            }
        }

        if (pageError != null) {
            Surface(color = VermilionSoft, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = pageError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = VermilionMark,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Button(
                        onClick = ::retryLoad,
                    ) { Text("重连", maxLines = 1, softWrap = false) }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (sessionReady && targetUrl.isNotBlank() && !renderProcessDead) {
                key(webViewGeneration) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            visibility = if (latestIsVisible) View.VISIBLE else View.INVISIBLE
                            importantForAccessibility = if (latestIsVisible) {
                                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                            } else {
                                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                            }
                            setBackgroundColor(webBgArgb)
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                            if (!isOverride) client.syncSessionCookieToWebView(baseUrl)

                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                allowFileAccess = false
                                allowContentAccess = false
                                loadWithOverviewMode = true
                                useWideViewPort = true
                                setSupportZoom(zoomEnabled)
                                builtInZoomControls = zoomEnabled
                                displayZoomControls = false
                                setSupportMultipleWindows(true)
                                javaScriptCanOpenWindowsAutomatically = true
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                cacheMode = WebSettings.LOAD_DEFAULT
                            }

                            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                                val parsed = runCatching { Uri.parse(url) }.getOrNull()
                                val scheme = parsed?.scheme?.lowercase().orEmpty()
                                if (parsed == null || (scheme != "http" && scheme != "https")) {
                                    return@setDownloadListener
                                }
                                val enqueued = runCatching {
                                    val filename = URLUtil.guessFileName(url, contentDisposition, mimeType)
                                        .replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
                                        .ifBlank { "download.bin" }
                                    val req = DownloadManager.Request(parsed).apply {
                                        setTitle(filename)
                                        setDescription("通过中枢下载")
                                        if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                                        val cookie = CookieManager.getInstance().getCookie(url)
                                        if (!cookie.isNullOrBlank()) addRequestHeader("Cookie", cookie)
                                        if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                                        setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
                                    }
                                    val dm = ctx.getSystemService(DownloadManager::class.java)
                                        ?: error("DownloadManager unavailable")
                                    dm.enqueue(req)
                                    Toast.makeText(ctx, "已开始下载：$filename（通知栏可查看）", Toast.LENGTH_SHORT).show()
                                    true
                                }.getOrDefault(false)
                                if (!enqueued) {
                                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, parsed)) }
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                    if (newProgress >= 100) loading = false
                                }

                                override fun onJsAlert(
                                    view: WebView?,
                                    url: String?,
                                    message: String?,
                                    result: JsResult?,
                                ): Boolean {
                                    if (result == null) return false
                                    if (!latestIsVisible) {
                                        runCatching { result.cancel() }
                                        return true
                                    }
                                    dismissJsDialogSafely()
                                    activeJsDialog = WebJsDialogState.Alert(
                                        message = message.orEmpty().ifBlank { "提示" },
                                        result = result,
                                    )
                                    return true
                                }

                                override fun onJsConfirm(
                                    view: WebView?,
                                    url: String?,
                                    message: String?,
                                    result: JsResult?,
                                ): Boolean {
                                    if (result == null) return false
                                    if (!latestIsVisible) {
                                        runCatching { result.cancel() }
                                        return true
                                    }
                                    dismissJsDialogSafely()
                                    activeJsDialog = WebJsDialogState.Confirm(
                                        message = message.orEmpty().ifBlank { "确认执行此操作？" },
                                        result = result,
                                    )
                                    return true
                                }

                                override fun onJsPrompt(
                                    view: WebView?,
                                    url: String?,
                                    message: String?,
                                    defaultValue: String?,
                                    result: JsPromptResult?,
                                ): Boolean {
                                    if (result == null) return false
                                    if (!latestIsVisible) {
                                        runCatching { result.cancel() }
                                        return true
                                    }
                                    dismissJsDialogSafely()
                                    val defVal = defaultValue.orEmpty()
                                    jsPromptInput = defVal
                                    activeJsDialog = WebJsDialogState.Prompt(
                                        message = message.orEmpty().ifBlank { "请输入内容" },
                                        defaultValue = defVal,
                                        result = result,
                                    )
                                    return true
                                }

                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    filePathCallback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: FileChooserParams?,
                                ): Boolean {
                                    val cb = filePathCallback ?: return false
                                    if (!latestIsVisible) {
                                        runCatching { cb.onReceiveValue(null) }
                                        return true
                                    }
                                    val handler = onRequestFileChooser ?: return false
                                    handler(cb)
                                    return true
                                }

                                override fun onCreateWindow(
                                    view: WebView?,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message?,
                                ): Boolean {
                                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                    val parent = view ?: return false
                                    val popup = WebView(parent.context).apply {
                                        webViewClient = object : WebViewClient() {
                                            private fun handleTarget(u: Uri): Boolean {
                                                val reqHost = u.host.orEmpty().lowercase()
                                                val reqPath = u.path.orEmpty()
                                                val host = latestAllowedHost
                                                if (!latestIsOverride && host.isNotEmpty() && reqHost == host) {
                                                    if (reqPath.startsWith("/app/desktop")) {
                                                        parent.settings.setSupportZoom(true)
                                                        parent.settings.builtInZoomControls = true
                                                        parent.settings.displayZoomControls = false
                                                        parent.loadUrl(u.toString())
                                                        return true
                                                    }
                                                    if (onCrossAppNavigate != null && onCrossAppNavigate(reqPath)) {
                                                        return true
                                                    }
                                                    parent.loadUrl(u.toString())
                                                    return true
                                                }
                                                if (u.scheme == "http" || u.scheme == "https") {
                                                    if (u.toString().contains("vnc.html", ignoreCase = true)) {
                                                        parent.settings.setSupportZoom(true)
                                                        parent.settings.builtInZoomControls = true
                                                        parent.settings.displayZoomControls = false
                                                        parent.loadUrl(u.toString())
                                                    } else {
                                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, u)) }
                                                    }
                                                    return true
                                                }
                                                return handleSpecialScheme(u)
                                            }

                                            override fun shouldOverrideUrlLoading(
                                                v: WebView?,
                                                request: WebResourceRequest?,
                                            ): Boolean {
                                                val u = request?.url ?: return false
                                                val handled = handleTarget(u)
                                                v?.destroy()
                                                return handled
                                            }
                                        }
                                    }
                                    transport.webView = popup
                                    resultMsg.sendToTarget()
                                    return true
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val u = request?.url ?: return true
                                    if (classifyWebViewScheme(u.scheme) != WebSchemeAction.HTTP_WEB) {
                                        return handleSpecialScheme(u)
                                    }
                                    val reqHost = u.host.orEmpty().lowercase()
                                    val reqPath = u.path.orEmpty()
                                    val host = latestAllowedHost
                                    if (!latestIsOverride && host.isNotEmpty() && reqHost == host && onCrossAppNavigate != null) {
                                        if (onCrossAppNavigate(reqPath)) return true
                                    }
                                    if (host.isNotEmpty() && reqHost.isNotEmpty() && reqHost != host) {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, u)) }
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    authRecoveryGate.onMainFrameStarted()
                                    loading = true
                                    pageError = null
                                    if (forceLightPaperProxy) {
                                        injectNativeEnhancements(view)
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    authRecoveryGate.onMainFrameFinished(url)
                                    loading = false
                                    canGoBack = view?.canGoBack() == true
                                    injectNativeEnhancements(view)
                                    if (url != null && url.contains("ok=")) {
                                        onMutated?.invoke()
                                    }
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
                                    if (!latestIsOverride && !autoFailoverTried) {
                                        autoFailoverTried = true
                                        scope.launch {
                                            val prevBase = latestBaseUrl
                                            val resolved = client.resolveBaseUrl(forceProbe = true)
                                            if (resolved.isNotBlank() && resolved != prevBase) {
                                                baseUrl = resolved
                                                val auth = client.authenticateWebSession(forceBase = resolved)
                                                if (auth.isSuccess || prefs.sessionCookie.isNotBlank()) {
                                                    client.syncSessionCookieToWebView(resolved)
                                                    val canonicalNow = "${resolved.trimEnd('/')}$cleanPath"
                                                    lastLoadedUrl = canonicalNow
                                                    pageError = null
                                                    loading = true
                                                    view?.loadUrl(buildInitialLoadUrl(canonicalNow))
                                                    return@launch
                                                }
                                            }
                                            loading = false
                                            pageError = "页面加载失败：${error?.description ?: "网络不可达"}"
                                        }
                                        return
                                    }
                                    loading = false
                                    pageError = "页面加载失败：${error?.description ?: "网络不可达"}"
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?,
                                ): Boolean {
                                    val crashed = detail?.didCrash() == true
                                    loading = false
                                    canGoBack = false
                                    renderProcessDead = true
                                    pageError = if (crashed) {
                                        "页面渲染进程异常退出，请点击重连恢复"
                                    } else {
                                        "系统内存回收了页面渲染进程，请点击重连恢复"
                                    }
                                    if (view != null) {
                                        destroyWebViewSafely(view)
                                        if (webViewRef === view) webViewRef = null
                                    }
                                    return true
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?,
                                ) {
                                    val isMainFrame = request?.isForMainFrame == true
                                    val code = errorResponse?.statusCode ?: 0
                                    if (isMainFrame) {
                                        authRecoveryGate.onMainFrameHttpError(code)
                                    }
                                    if (code == 401 && !latestIsOverride && prefs.hasCredentials()) {
                                        val reqUrl = request?.url
                                        val reqHost = reqUrl?.host.orEmpty()
                                        val reqPath = reqUrl?.path.orEmpty()
                                        val nowMs = System.currentTimeMillis()
                                        val shouldRecover = if (isMainFrame) {
                                            authRecoveryGate.tryBeginMainFrameRelogin(nowMs)
                                        } else if (
                                            isRecoverableGatewaySubrequest401(
                                                isOverride = latestIsOverride,
                                                allowedHost = latestAllowedHost,
                                                requestHost = reqHost,
                                                requestPath = reqPath,
                                                isForMainFrame = false,
                                            )
                                        ) {
                                            authRecoveryGate.tryBeginSubrequestRelogin(nowMs)
                                        } else {
                                            false
                                        }
                                        if (shouldRecover) {
                                            val failedMainUrl = if (
                                                isMainFrame &&
                                                reqHost.equals(latestAllowedHost, ignoreCase = true) &&
                                                !reqPath.startsWith("/_hub/login")
                                            ) {
                                                reqUrl?.toString().orEmpty()
                                            } else {
                                                ""
                                            }
                                            scope.launch {
                                                val auth = client.authenticateWebSession(forceBase = latestBaseUrl)
                                                val resolvedBase = auth.getOrDefault(latestBaseUrl)
                                                if (auth.isSuccess) {
                                                    client.syncSessionCookieToWebView(resolvedBase)
                                                }
                                                authRecoveryGate.finishRelogin(
                                                    nowMs = System.currentTimeMillis(),
                                                    success = auth.isSuccess,
                                                    wasSubrequest = !isMainFrame,
                                                )
                                                if (auth.isSuccess && view != null) {
                                                    pageError = null
                                                    loading = true
                                                    if (isMainFrame) {
                                                        val reloadTarget = failedMainUrl.ifBlank {
                                                            buildInitialLoadUrl(latestTargetUrl)
                                                        }
                                                        view.loadUrl(reloadTarget)
                                                    } else if (view.url.isNullOrBlank()) {
                                                        view.loadUrl(buildInitialLoadUrl(latestTargetUrl))
                                                    } else {
                                                        view.reload()
                                                    }
                                                } else if (isMainFrame) {
                                                    loading = false
                                                    pageError = "令牌已失效或无访问权限（HTTP 401）"
                                                }
                                            }
                                            return
                                        }
                                    }
                                    if (isMainFrame && code >= 400) {
                                        loading = false
                                        pageError = if (code == 401) {
                                            "令牌已失效或无访问权限（HTTP 401）"
                                        } else {
                                            "服务返回 HTTP $code"
                                        }
                                    }
                                }
                            }

                            webViewRef = this
                            controller?.attach(this)
                            lastLoadedUrl = targetUrl
                            lastReloadSignal = reloadSignal
                            loadUrl(buildInitialLoadUrl(targetUrl))
                        }
                    },
                    update = { view ->
                        webViewRef = view
                        controller?.attach(view)
                        val targetVis = if (isVisible) View.VISIBLE else View.INVISIBLE
                        if (view.visibility != targetVis) {
                            view.visibility = targetVis
                            view.importantForAccessibility = if (isVisible) {
                                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                            } else {
                                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                            }
                            if (!isVisible) view.clearFocus()
                        }
                        view.setBackgroundColor(webBgArgb)
                        if (view.settings.supportZoom() != zoomEnabled) {
                            view.settings.setSupportZoom(zoomEnabled)
                            view.settings.builtInZoomControls = zoomEnabled
                            view.settings.displayZoomControls = false
                        }
                        if (targetUrl != lastLoadedUrl) {
                            lastLoadedUrl = targetUrl
                            lastReloadSignal = reloadSignal
                            authRecoveryGate.reset()
                            autoFailoverTried = false
                            if (!isOverride) client.syncSessionCookieToWebView(baseUrl)
                            view.loadUrl(buildInitialLoadUrl(targetUrl))
                        } else if (reloadSignal != lastReloadSignal) {
                            lastReloadSignal = reloadSignal
                            authRecoveryGate.reset()
                            autoFailoverTried = false
                            if (!isOverride) client.syncSessionCookieToWebView(baseUrl)
                            if (view.url.isNullOrBlank()) view.loadUrl(buildInitialLoadUrl(targetUrl)) else view.reload()
                        }
                    },
                )
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (pageError == null && !renderProcessDead) {
                            CircularProgressIndicator(
                                color = NavyAccent,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = if (!sessionReady) "正在建立中枢会话…" else "正在准备页面…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedColor,
                            )
                        } else {
                            Text(
                                text = pageError ?: "页面连接已中断",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedColor,
                            )
                            Button(onClick = ::retryLoad) {
                                Text("重新连接", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }

    val dialog = activeJsDialog
    if (isVisible && dialog != null) {
        when (dialog) {
            is WebJsDialogState.Alert -> {
                AlertDialog(
                    onDismissRequest = {
                        activeJsDialog = null
                        runCatching { dialog.result.confirm() }
                    },
                    containerColor = CardBg,
                    titleContentColor = InkColor,
                    textContentColor = InkColor,
                    title = { Text("提示", style = MaterialTheme.typography.titleMedium) },
                    text = { Text(dialog.message, style = MaterialTheme.typography.bodyMedium) },
                    confirmButton = {
                        Button(
                            onClick = {
                                activeJsDialog = null
                                runCatching { dialog.result.confirm() }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NavyAccent,
                                contentColor = OnAccentColor,
                            ),
                        ) { Text("知道了") }
                    },
                )
            }
            is WebJsDialogState.Confirm -> {
                val destructive = isDestructiveJsConfirm(dialog.message)
                AlertDialog(
                    onDismissRequest = {
                        activeJsDialog = null
                        dialog.cancelSafely()
                    },
                    containerColor = CardBg,
                    titleContentColor = InkColor,
                    textContentColor = InkColor,
                    title = {
                        Text(
                            if (destructive) "确认删除或变更" else "确认操作",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    },
                    text = { Text(dialog.message, style = MaterialTheme.typography.bodyMedium) },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                activeJsDialog = null
                                dialog.cancelSafely()
                            },
                        ) { Text("取消", color = MutedColor) }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                activeJsDialog = null
                                runCatching { dialog.result.confirm() }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (destructive) VermilionMark else NavyAccent,
                                contentColor = OnAccentColor,
                            ),
                        ) { Text(if (destructive) "确认" else "确定") }
                    },
                )
            }
            is WebJsDialogState.Prompt -> {
                val numeric = remember(dialog.message, dialog.defaultValue) {
                    shouldUseNumericJsPromptKeyboard(dialog.message, dialog.defaultValue)
                }
                AlertDialog(
                    onDismissRequest = {
                        activeJsDialog = null
                        dialog.cancelSafely()
                    },
                    containerColor = CardBg,
                    titleContentColor = InkColor,
                    textContentColor = InkColor,
                    title = { Text("编辑内容", style = MaterialTheme.typography.titleMedium) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(dialog.message, style = MaterialTheme.typography.bodyMedium)
                            OutlinedTextField(
                                value = jsPromptInput,
                                onValueChange = { jsPromptInput = it },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                activeJsDialog = null
                                dialog.cancelSafely()
                            },
                        ) { Text("取消", color = MutedColor) }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val value = jsPromptInput
                                activeJsDialog = null
                                runCatching { dialog.result.confirm(value) }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NavyAccent,
                                contentColor = OnAccentColor,
                            ),
                        ) { Text("保存") }
                    },
                )
            }
        }
    }
}
