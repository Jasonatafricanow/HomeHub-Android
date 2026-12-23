package com.jason.homehub.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

enum class HubThemeMode(val prefValue: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "暖纸浅色"),
    DARK("dark", "暖墨深色"),
    ;

    companion object {
        fun fromPref(raw: String?): HubThemeMode = when (raw?.trim()?.lowercase()) {
            "light" -> LIGHT
            "dark" -> DARK
            else -> SYSTEM
        }
    }
}

internal fun resolveIsDarkTheme(mode: HubThemeMode, systemDark: Boolean): Boolean = when (mode) {
    HubThemeMode.LIGHT -> false
    HubThemeMode.DARK -> true
    HubThemeMode.SYSTEM -> systemDark
}

@Immutable
data class HubColors(
    val bg: Color,
    val card: Color,
    val soft: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val navy: Color,
    val navySoft: Color,
    val onAccent: Color,
    val vermilion: Color,
    val vermilionSoft: Color,
    val ok: Color,
    val okSoft: Color,
    val warn: Color,
    val warnSoft: Color,
    val chatCanvas: Color,
    val chatMeBubble: Color,
    val chatMeBorder: Color,
    val drumTrackBg: Color,
    val drumTrackBorder: Color,
    val drumNotch: Color,
    val isDark: Boolean,
)

val HubLightColors = HubColors(
    bg = Color(0xFFF8F7F3),
    card = Color(0xFFFFFFFF),
    soft = Color(0xFFF1EFE8),
    ink = Color(0xFF1D1D1C),
    muted = Color(0xFF7D786E),
    line = Color(0xFFE2DED3),
    navy = Color(0xFF1F3A6B),
    navySoft = Color(0xFFE7EDF7),
    onAccent = Color.White,
    vermilion = Color(0xFFC2492D),
    vermilionSoft = Color(0xFFF6E5DE),
    ok = Color(0xFF2E6B47),
    okSoft = Color(0xFFE6F2EB),
    warn = Color(0xFFB45309),
    warnSoft = Color(0xFFFEF3C7),
    chatCanvas = Color(0xFFF2EFE9),
    chatMeBubble = Color(0xFFE6ECF6),
    chatMeBorder = Color(0xFFD2DDEC),
    drumTrackBg = Color(0xFFEBE8DF),
    drumTrackBorder = Color(0xFFD8D3C6),
    drumNotch = Color(0xFFC3BDB0),
    isDark = false,
)

val HubDarkColors = HubColors(
    bg = Color(0xFF141311),
    card = Color(0xFF1E1D1A),
    soft = Color(0xFF282622),
    ink = Color(0xFFF2EFE9),
    muted = Color(0xFFA7A196),
    line = Color(0xFF34312C),
    navy = Color(0xFF7CA6E8),
    navySoft = Color(0xFF202B3D),
    onAccent = Color(0xFF141311),
    vermilion = Color(0xFFE57A62),
    vermilionSoft = Color(0xFF38221D),
    ok = Color(0xFF5BC27A),
    okSoft = Color(0xFF1B3023),
    warn = Color(0xFFE8A15A),
    warnSoft = Color(0xFF332614),
    chatCanvas = Color(0xFF11100E),
    chatMeBubble = Color(0xFF1F2B3F),
    chatMeBorder = Color(0xFF2E405E),
    drumTrackBg = Color(0xFF23211E),
    drumTrackBorder = Color(0xFF393630),
    drumNotch = Color(0xFF5A554C),
    isDark = true,
)

val LocalHubColors = staticCompositionLocalOf { HubLightColors }

val PaperBg: Color @Composable get() = LocalHubColors.current.bg
val CardBg: Color @Composable get() = LocalHubColors.current.card
val SoftPanelBg: Color @Composable get() = LocalHubColors.current.soft
val InkColor: Color @Composable get() = LocalHubColors.current.ink
val MutedColor: Color @Composable get() = LocalHubColors.current.muted
val LineColor: Color @Composable get() = LocalHubColors.current.line
val NavyAccent: Color @Composable get() = LocalHubColors.current.navy
val NavySoft: Color @Composable get() = LocalHubColors.current.navySoft
val OnAccentColor: Color @Composable get() = LocalHubColors.current.onAccent
val VermilionMark: Color @Composable get() = LocalHubColors.current.vermilion
val VermilionSoft: Color @Composable get() = LocalHubColors.current.vermilionSoft
val OkGreen: Color @Composable get() = LocalHubColors.current.ok
val OkGreenSoft: Color @Composable get() = LocalHubColors.current.okSoft
val ObsidianDark = Color(0xFF101521)

private val HubLightScheme = lightColorScheme(
    primary = HubLightColors.navy,
    onPrimary = Color.White,
    primaryContainer = HubLightColors.navySoft,
    onPrimaryContainer = HubLightColors.navy,
    background = HubLightColors.bg,
    onBackground = HubLightColors.ink,
    surface = HubLightColors.card,
    onSurface = HubLightColors.ink,
    surfaceVariant = HubLightColors.soft,
    onSurfaceVariant = HubLightColors.muted,
    outline = HubLightColors.line,
    error = HubLightColors.vermilion,
    onError = Color.White,
)

private val HubDarkScheme = darkColorScheme(
    primary = HubDarkColors.navy,
    onPrimary = HubDarkColors.onAccent,
    primaryContainer = HubDarkColors.navySoft,
    onPrimaryContainer = HubDarkColors.navy,
    background = HubDarkColors.bg,
    onBackground = HubDarkColors.ink,
    surface = HubDarkColors.card,
    onSurface = HubDarkColors.ink,
    surfaceVariant = HubDarkColors.soft,
    onSurfaceVariant = HubDarkColors.muted,
    outline = HubDarkColors.line,
    error = HubDarkColors.vermilion,
    onError = HubDarkColors.onAccent,
)

private tailrec fun Context.findThemeWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.findThemeWindow()
    else -> null
}

@Composable
fun SyncSystemBarAppearance(darkTheme: Boolean, bgColor: Color = if (darkTheme) HubDarkColors.bg else HubLightColors.bg) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findThemeWindow() ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                @Suppress("DEPRECATION")
                window.statusBarColor = bgColor.toArgb()
                @Suppress("DEPRECATION")
                window.navigationBarColor = bgColor.toArgb()
            }
        }
    }
}

@Composable
fun HomeHubTheme(
    themeMode: HubThemeMode = HubThemeMode.SYSTEM,
    syncSystemBars: Boolean = true,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val darkTheme = resolveIsDarkTheme(themeMode, systemDark)
    val colors = if (darkTheme) HubDarkColors else HubLightColors
    val scheme = if (darkTheme) HubDarkScheme else HubLightScheme

    if (syncSystemBars) {
        SyncSystemBarAppearance(darkTheme = darkTheme, bgColor = colors.bg)
    }

    CompositionLocalProvider(LocalHubColors provides colors) {
        MaterialTheme(
            colorScheme = scheme,
            content = content,
        )
    }
}
