package com.jason.homehub.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.net.Uri
import android.webkit.ValueCallback
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import org.json.JSONObject

data class TakeoverOverlayContext(
    val cardId: String,
    val toolName: String,
    val reason: String? = null,
    val expiresAt: String? = null,
)

/**
 * Pure JVM JavaScript snippet builder for noVNC mobile controls (keyboard focus,
 * combo key synthesis, right-click synthesis, and viewport/zoom reset).
 */
internal object VncKeyScriptBuilder {
    private fun keysymFor(key: String, code: String): Int = when (code) {
        "Escape" -> 0xFF1B
        "Tab" -> 0xFF09
        "Enter" -> 0xFF0D
        "Backspace" -> 0xFF08
        "ArrowLeft" -> 0xFF51
        "ArrowUp" -> 0xFF52
        "ArrowRight" -> 0xFF53
        "ArrowDown" -> 0xFF54
        "ControlLeft" -> 0xFFE3
        "AltLeft" -> 0xFFE9
        else -> if (key.length == 1) key[0].code else 0
    }

    fun focusKeyboardJs(): String =
        """
        (function(){
          try {
            var kbBtn = document.getElementById('noVNC_keyboard_button');
            if (kbBtn && !kbBtn.classList.contains('noVNC_selected')) {
              kbBtn.click();
            }
            var kb = document.getElementById('noVNC_keyboardinput');
            if (kb) {
              kb.focus();
              kb.click();
              return 'kb';
            }
            var cv = document.querySelector('#noVNC_screen canvas, canvas');
            if (cv) {
              cv.setAttribute('tabindex', '0');
              cv.focus();
              return 'canvas';
            }
          } catch(e) {}
          return 'none';
        })();
        """.trimIndent()

    fun dispatchKeyJs(
        key: String,
        code: String,
        keyCode: Int,
        ctrl: Boolean = false,
        alt: Boolean = false,
    ): String {
        val qKey = JSONObject.quote(key)
        val qCode = JSONObject.quote(code)
        val keysym = keysymFor(key, code)
        val ctrlFlag = if (ctrl) "true" else "false"
        val altFlag = if (alt) "true" else "false"
        return """
        (function(){
          try {
            var rfb = (window.UI && window.UI.rfb) || window.rfb || null;
            if (rfb && typeof rfb.sendKey === 'function' && $keysym > 0) {
              if ($ctrlFlag) rfb.sendKey(0xFFE3, 'ControlLeft', true);
              if ($altFlag) rfb.sendKey(0xFFE9, 'AltLeft', true);
              rfb.sendKey($keysym, $qCode, true);
              rfb.sendKey($keysym, $qCode, false);
              if ($altFlag) rfb.sendKey(0xFFE9, 'AltLeft', false);
              if ($ctrlFlag) rfb.sendKey(0xFFE3, 'ControlLeft', false);
              return 'rfb';
            }
            var target = document.querySelector('#noVNC_screen canvas, canvas')
              || document.getElementById('noVNC_keyboardinput')
              || document.activeElement
              || document;
            if (target && target.setAttribute) target.setAttribute('tabindex', '0');
            if (target && target.focus) target.focus();
            var fire = function(type, k, c, kc, ctrlK, altK) {
              var ev = new KeyboardEvent(type, {
                key: k,
                code: c,
                keyCode: kc,
                which: kc,
                ctrlKey: ctrlK,
                altKey: altK,
                bubbles: true,
                cancelable: true
              });
              try {
                Object.defineProperty(ev, 'keyCode', { value: kc });
                Object.defineProperty(ev, 'which', { value: kc });
              } catch(_) {}
              target.dispatchEvent(ev);
              window.dispatchEvent(ev);
            };
            if ($ctrlFlag) fire('keydown', 'Control', 'ControlLeft', 17, true, $altFlag);
            if ($altFlag) fire('keydown', 'Alt', 'AltLeft', 18, $ctrlFlag, true);
            fire('keydown', $qKey, $qCode, $keyCode, $ctrlFlag, $altFlag);
            fire('keyup', $qKey, $qCode, $keyCode, $ctrlFlag, $altFlag);
            if ($altFlag) fire('keyup', 'Alt', 'AltLeft', 18, $ctrlFlag, false);
            if ($ctrlFlag) fire('keyup', 'Control', 'ControlLeft', 17, false, false);
            return 'canvas';
          } catch(e) { return 'err'; }
        })();
        """.trimIndent()
    }

    fun sendTextJs(text: String): String {
        val qText = JSONObject.quote(text)
        return """
        (function(){
          try {
            var str = $qText;
            if (!str) return 'empty';
            var rfb = (window.UI && window.UI.rfb) || window.rfb || null;
            var isAscii = /^[\x20-\x7E\n]+$/.test(str);
            if (rfb && typeof rfb.sendKey === 'function' && isAscii) {
              for (var i = 0; i < str.length; i++) {
                var ch = str.charAt(i);
                var sym = ch === '\n' ? 0xFF0D : str.charCodeAt(i);
                var cd = ch === '\n' ? 'Enter' : '';
                rfb.sendKey(sym, cd, true);
                rfb.sendKey(sym, cd, false);
              }
              return 'rfb-keys';
            }
            if (rfb && typeof rfb.clipboardPasteFrom === 'function') {
              rfb.clipboardPasteFrom(str);
              if (typeof rfb.sendKey === 'function') {
                rfb.sendKey(0xFFE3, 'ControlLeft', true);
                rfb.sendKey(0x76, 'KeyV', true);
                rfb.sendKey(0x76, 'KeyV', false);
                rfb.sendKey(0xFFE3, 'ControlLeft', false);
              }
              return 'rfb-paste';
            }
            var cv = document.querySelector('#noVNC_screen canvas, canvas');
            if (cv) {
              cv.setAttribute('tabindex', '0');
              cv.focus();
            }
            var kb = document.getElementById('noVNC_keyboardinput');
            if (kb) {
              kb.focus();
              kb.value = str;
              kb.dispatchEvent(new Event('input', { bubbles: true }));
              kb.value = '';
              return 'kb-input';
            }
            if (cv) {
              for (var j = 0; j < str.length; j++) {
                var c = str.charAt(j);
                var kc = c === '\n' ? 13 : str.charCodeAt(j);
                var kName = c === '\n' ? 'Enter' : c;
                cv.dispatchEvent(new KeyboardEvent('keydown', { key: kName, keyCode: kc, which: kc, bubbles: true, cancelable: true }));
                cv.dispatchEvent(new KeyboardEvent('keyup', { key: kName, keyCode: kc, which: kc, bubbles: true, cancelable: true }));
              }
              return 'canvas-keys';
            }
            return 'none';
          } catch(e) { return 'err'; }
        })();
        """.trimIndent()
    }

    fun rightClickJs(): String =
        """
        (function(){
          try {
            var cv = document.querySelector('#noVNC_screen canvas, canvas');
            if (!cv) return 'no-canvas';
            var r = cv.getBoundingClientRect();
            var x = Math.round(r.left + r.width / 2);
            var y = Math.round(r.top + r.height / 2);
            if (typeof PointerEvent === 'function') {
              var pDown = { bubbles: true, cancelable: true, pointerId: 1, pointerType: 'mouse', isPrimary: true, button: 2, buttons: 2, clientX: x, clientY: y };
              var pUp = { bubbles: true, cancelable: true, pointerId: 1, pointerType: 'mouse', isPrimary: true, button: 2, buttons: 0, clientX: x, clientY: y };
              cv.dispatchEvent(new PointerEvent('pointermove', pDown));
              cv.dispatchEvent(new PointerEvent('pointerdown', pDown));
              cv.dispatchEvent(new PointerEvent('pointerup', pUp));
            } else {
              var mDown = { bubbles: true, cancelable: true, button: 2, buttons: 2, clientX: x, clientY: y };
              var mUp = { bubbles: true, cancelable: true, button: 2, buttons: 0, clientX: x, clientY: y };
              cv.dispatchEvent(new MouseEvent('mousemove', mDown));
              cv.dispatchEvent(new MouseEvent('mousedown', mDown));
              cv.dispatchEvent(new MouseEvent('mouseup', mUp));
            }
            cv.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, button: 2, buttons: 2, clientX: x, clientY: y }));
            return 'ok';
          } catch(e) { return 'err'; }
        })();
        """.trimIndent()

    fun resetViewportJs(): String =
        """
        (function(){
          try {
            window.scrollTo(0, 0);
            var screen = document.getElementById('noVNC_screen');
            if (screen) { screen.scrollLeft = 0; screen.scrollTop = 0; }
            var bar = document.getElementById('noVNC_control_bar');
            if (bar) bar.classList.remove('noVNC_open');
            window.dispatchEvent(new Event('resize'));
          } catch(e) {}
        })();
        """.trimIndent()
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Mobile noVNC takeover & desktop control shell.
 *
 * Wraps `/app/desktop` noVNC WebViews with:
 * - Collapsible floating mobile control bar (soft keyboard, combo keys Esc/Tab/Ctrl/Alt/arrows,
 *   right-click trigger & gesture hint, zoom reset, reload, landscape fullscreen toggle).
 * - Persistent takeover summary + one-screen completion ("已完成接管" / "跳过") when opened from a Takeover card.
 * - Left-edge Android system gesture exclusion + collapsed noVNC sidebar so left-edge touches never fight system back.
 */
@Composable
fun DesktopVncSheet(
    title: String,
    path: String,
    prefs: HubPrefs,
    client: HubGatewayClient,
    overrideUrl: String = "",
    reloadSignal: Int = 0,
    takeoverContext: TakeoverOverlayContext? = null,
    takeoverBusy: Boolean = false,
    onTakeoverDone: (() -> Unit)? = null,
    onTakeoverSkip: (() -> Unit)? = null,
    onSwitchToDirectInput: (() -> Unit)? = null,
    onClose: () -> Unit,
    onRequestFileChooser: ((ValueCallback<Array<Uri>>) -> Unit)? = null,
    onCrossAppNavigate: ((String) -> Boolean)? = null,
    onMutated: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val density = LocalDensity.current
    val webController = remember { HubWebController() }

    var localReload by remember { mutableIntStateOf(0) }
    var controlsExpanded by remember { mutableStateOf(true) }
    var showComboKeys by remember { mutableStateOf(true) }
    var showQuickInput by remember { mutableStateOf(false) }
    var quickInputText by remember { mutableStateOf("") }
    var showRightClickHint by remember { mutableStateOf(false) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var isLandscape by remember { mutableStateOf(false) }

    DisposableEffect(activity) {
        onDispose {
            if (activity != null && isLandscape) {
                runCatching { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            }
        }
    }

    fun toggleLandscape() {
        val next = !isLandscape
        isLandscape = next
        activity?.let { act ->
            runCatching {
                act.requestedOrientation = if (next) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }
    }

    fun sendKey(key: String, code: String, keyCode: Int, forceCtrl: Boolean = false, forceAlt: Boolean = false) {
        val useCtrl = forceCtrl || ctrlArmed
        val useAlt = forceAlt || altArmed
        webController.evaluateJs(VncKeyScriptBuilder.dispatchKeyJs(key, code, keyCode, useCtrl, useAlt))
        if (!forceCtrl && ctrlArmed) ctrlArmed = false
        if (!forceAlt && altArmed) altArmed = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PaperBg),
    ) {
        // Compact header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PaperBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "关闭画面", tint = InkColor, modifier = Modifier.size(20.dp))
            }
            Icon(Icons.Default.DesktopWindows, contentDescription = null, tint = NavyAccent, modifier = Modifier.size(16.dp))
            Text(
                text = title.ifBlank { "家里桌面 (noVNC)" },
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.5.sp,
                color = InkColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (onSwitchToDirectInput != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = SoftPanelBg,
                    border = BorderStroke(1.dp, LineColor),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onSwitchToDirectInput),
                ) {
                    Text(
                        text = "直接输入",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = NavyAccent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            IconButton(onClick = ::toggleLandscape, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.ScreenRotation,
                    contentDescription = if (isLandscape) "恢复竖屏" else "横屏全屏",
                    tint = if (isLandscape) NavyAccent else InkColor,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = { localReload += 1 }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = InkColor, modifier = Modifier.size(18.dp))
            }
        }
        HorizontalDivider(color = LineColor)

        // Persistent takeover bar when launched from a Takeover card
        if (takeoverContext != null) {
            val expiry = rememberCardExpiryState(takeoverContext.expiresAt)
            Surface(
                color = VermilionSoft,
                border = BorderStroke(1.dp, VermilionMark.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "接管中 · ${takeoverContext.toolName}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp,
                            color = VermilionMark,
                            modifier = Modifier.weight(1f),
                        )
                        if (expiry.hasExpiry) {
                            CardExpiryCountdown(state = expiry)
                        }
                    }
                    if (!takeoverContext.reason.isNullOrBlank()) {
                        Text(
                            text = takeoverContext.reason,
                            fontSize = 12.sp,
                            color = InkColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 16.sp,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { onTakeoverDone?.invoke() },
                            enabled = !takeoverBusy && !expiry.expired && onTakeoverDone != null,
                            colors = ButtonDefaults.buttonColors(containerColor = OkGreen, contentColor = OnAccentColor),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1.4f).height(34.dp),
                        ) {
                            Text(
                                text = if (takeoverBusy) "提交中…" else "✅ 已完成接管",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = OnAccentColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        OutlinedButton(
                            onClick = { onTakeoverSkip?.invoke() },
                            enabled = !takeoverBusy && !expiry.expired && onTakeoverSkip != null,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.weight(0.75f).height(34.dp),
                        ) {
                            Text("跳过", fontSize = 12.sp, color = MutedColor, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            HorizontalDivider(color = LineColor)
        }

        // VNC viewport with left-edge system gesture exclusion + floating control shell
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .systemGestureExclusion { coords ->
                    val stripWidthPx = with(density) { 36.dp.toPx() }
                    val maxHeightPx = with(density) { 180.dp.toPx() }
                    val h = coords.size.height.toFloat()
                    val bandH = minOf(h, maxHeightPx)
                    val top = ((h - bandH) / 2f).coerceAtLeast(0f)
                    Rect(0f, top, stripWidthPx, top + bandH)
                },
        ) {
            HubWebPane(
                path = path,
                overrideUrl = overrideUrl,
                prefs = prefs,
                client = client,
                reloadSignal = reloadSignal + localReload,
                enableZoom = true,
                collapseNoVncSidebar = true,
                controller = webController,
                onRequestFileChooser = onRequestFileChooser,
                onCrossAppNavigate = onCrossAppNavigate,
                onMutated = onMutated,
                modifier = Modifier.fillMaxSize(),
            )

            // Floating collapsible control bar at bottom
            if (!controlsExpanded) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ObsidianDark,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { controlsExpanded = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Default.Keyboard, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Text("控制条", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Medium)
                        Icon(Icons.Default.ExpandLess, contentDescription = "展开控制条", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ObsidianDark,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        if (showRightClickHint) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "已发送画面中心右键；也可在画面上双指轻点触发右键菜单",
                                    fontSize = 11.sp,
                                    color = Color(0xFFDDE5F4),
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "关闭提示",
                                    tint = Color(0xFFDDE5F4),
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clickable { showRightClickHint = false },
                                )
                            }
                        }

                        if (showComboKeys) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                VncKeyChip("Esc") { sendKey("Escape", "Escape", 27) }
                                VncKeyChip("Tab") { sendKey("Tab", "Tab", 9) }
                                VncKeyChip("Ctrl", active = ctrlArmed) { ctrlArmed = !ctrlArmed }
                                VncKeyChip("Alt", active = altArmed) { altArmed = !altArmed }
                                VncKeyChip("←") { sendKey("ArrowLeft", "ArrowLeft", 37) }
                                VncKeyChip("↑") { sendKey("ArrowUp", "ArrowUp", 38) }
                                VncKeyChip("↓") { sendKey("ArrowDown", "ArrowDown", 40) }
                                VncKeyChip("→") { sendKey("ArrowRight", "ArrowRight", 39) }
                                VncKeyChip("Enter") { sendKey("Enter", "Enter", 13) }
                                VncKeyChip("Bksp") { sendKey("Backspace", "Backspace", 8) }
                                VncKeyChip("Ctrl+C") { sendKey("c", "KeyC", 67, forceCtrl = true) }
                                VncKeyChip("Ctrl+V") { sendKey("v", "KeyV", 86, forceCtrl = true) }
                            }
                        }

                        if (showQuickInput) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedTextField(
                                    value = quickInputText,
                                    onValueChange = { quickInputText = it },
                                    singleLine = true,
                                    placeholder = { Text("输入要发送到远程桌面的文字…", fontSize = 11.5.sp, color = Color(0xFFB7C0D0)) },
                                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = Color.White),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = NavyAccent,
                                        unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                                        cursorColor = Color.White,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                VncToolbarChip("发送", primary = true) {
                                    val payload = quickInputText
                                    if (payload.isNotEmpty()) {
                                        webController.evaluateJs(VncKeyScriptBuilder.sendTextJs(payload))
                                        quickInputText = ""
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            VncToolbarChip("⌨ 键盘", primary = true) {
                                webController.focusAndShowSoftKeyboard(VncKeyScriptBuilder.focusKeyboardJs())
                            }
                            VncToolbarChip(if (showQuickInput) "收起输入" else "快捷输入", active = showQuickInput) {
                                showQuickInput = !showQuickInput
                            }
                            VncToolbarChip(if (showComboKeys) "隐藏组合键" else "组合键", active = showComboKeys) {
                                showComboKeys = !showComboKeys
                            }
                            VncToolbarChip("右键", active = showRightClickHint) {
                                webController.evaluateJs(VncKeyScriptBuilder.rightClickJs())
                                showRightClickHint = true
                            }
                            VncToolbarChip("重置缩放") {
                                webController.resetZoom(VncKeyScriptBuilder.resetViewportJs())
                            }
                            VncToolbarChip("刷新") {
                                localReload += 1
                            }
                            VncToolbarChip(if (isLandscape) "竖屏" else "横屏", active = isLandscape) {
                                toggleLandscape()
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.White.copy(alpha = 0.12f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { controlsExpanded = false },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Icon(Icons.Default.ExpandMore, contentDescription = "收起", tint = Color.White, modifier = Modifier.size(14.dp))
                                    Text("收起", fontSize = 11.5.sp, color = Color.White, maxLines = 1, softWrap = false)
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
private fun VncKeyChip(
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = if (active) VermilionMark else Color.White.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, if (active) VermilionMark else Color.White.copy(alpha = 0.18f)),
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) OnAccentColor else Color.White,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun VncToolbarChip(
    label: String,
    primary: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        primary -> NavyAccent
        active -> Color(0xFF2F4F88)
        else -> Color.White.copy(alpha = 0.12f)
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (primary) OnAccentColor else Color.White,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
        )
    }
}
