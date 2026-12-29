package com.jason.homehub

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.webkit.ValueCallback
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.health.connect.client.PermissionController
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.band.BandBridgeController
import com.jason.homehub.band.BandBridgeService
import com.jason.homehub.band.SportsTrackSyncHelper
import com.jason.homehub.band.SportsTrackSyncManager
import com.jason.homehub.band.SportsTrackSyncSnapshot
import com.jason.homehub.data.ArchitectureSnapshot
import com.jason.homehub.data.ChatAgent
import com.jason.homehub.data.ChatClient
import com.jason.homehub.data.DeepLinkTarget
import com.jason.homehub.data.GeminiAccountLedger
import com.jason.homehub.data.HubDeepLink
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.HubSnapshot
import com.jason.homehub.data.HubUrlAction
import com.jason.homehub.data.AgentOverview
import com.jason.homehub.data.proxyModeZh
import com.jason.homehub.health.HealthConnectAvailability
import com.jason.homehub.health.HealthConnectStatus
import com.jason.homehub.health.HealthConnectSyncManager
import com.jason.homehub.health.HealthConnectSyncWorker
import com.jason.homehub.notify.HubDecisionNotifier
import com.jason.homehub.notify.UrgentDecisionEngine
import com.jason.homehub.notify.AgentLiveStateBus
import com.jason.homehub.ui.ArchitectureScreen
import com.jason.homehub.ui.BandBluetoothBridgeCard
import com.jason.homehub.ui.BandBridgeConfigDialog
import com.jason.homehub.ui.CardBg
import com.jason.homehub.ui.DesktopVncSheet
import com.jason.homehub.ui.GmConsolePane
import com.jason.homehub.ui.HomeHubTheme
import com.jason.homehub.ui.HubThemeMode
import com.jason.homehub.ui.HubWebController
import com.jason.homehub.ui.HubWebPane
import com.jason.homehub.ui.InkColor
import com.jason.homehub.ui.LineColor
import com.jason.homehub.ui.MutedColor
import com.jason.homehub.ui.NativeChatScreen
import com.jason.homehub.ui.NavyAccent
import com.jason.homehub.ui.NavySoft
import com.jason.homehub.ui.OkGreen
import com.jason.homehub.ui.OnAccentColor
import com.jason.homehub.ui.PaperBg
import com.jason.homehub.ui.ProxyHubScreen
import com.jason.homehub.ui.QrLoginConfirmDialog
import com.jason.homehub.ui.QrScannerOverlay
import com.jason.homehub.ui.SoftPanelBg
import com.jason.homehub.ui.SportsTrackSyncCard
import com.jason.homehub.ui.SwipeableAgentPill
import com.jason.homehub.ui.VermilionMark
import com.jason.homehub.ui.WorkbenchNativePane
import com.jason.homehub.ui.AgentOverviewPane
import com.jason.homehub.widget.HubSyncWorker
import com.jason.homehub.widget.HubCompactWidgetProvider
import com.jason.homehub.widget.HubFocus2x3WidgetProvider
import com.jason.homehub.widget.HubHealthWidgetProvider
import com.jason.homehub.widget.HubWidgetCoordinator
import com.jason.homehub.widget.HubXfoldExitWidgetProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private enum class HubTab(val key: String, val label: String, val icon: ImageVector) {
    WORKBENCH("workbench", "工作", Icons.Default.CheckCircle),
    AGENT("agent", "Agent", Icons.Default.AutoAwesome),
    PROXY("proxy", "代理", Icons.Default.Public),
    ARCH("arch", "架构", Icons.Default.AccountTree),
    MORE("more", "更多", Icons.Default.MoreHoriz),
}

private enum class WorkbenchSub(val label: String, val webPath: String?) {
    NATIVE("验收与今日", null),
    CALENDAR("日历", "/app/workbench/calendar"),
    TIMELINE("时间线", "/app/workbench/timeline"),
    PROJECTS("项目池", "/app/workbench/projects"),
}

internal enum class AgentSub(
    val label: String,
    val subtitle: String = "",
    val manageTab: String? = null,
    val primaryOnly: Boolean = false,
) {
    CHAT("对话", "与智能体实时对话"),
    OVERVIEW("代理总览", "观测窗、模型、健康与近期状态"),
    MODELS("模型与路由", "主模型与思考等级配置", "models"),
    USAGE("Key 与用量", "调用统计、费用与 Gemini 账号", "usage"),
    DIAGNOSTICS("工具报错", "近 24 小时工具异常排查", "diagnostics"),
    AUDIT("改动与睡眠", "全局审计日志与夜间回顾", "audit"),
    ARTIFACTS("交互产物", "图片、文档与会话清理", "artifacts"),
    VAULT("保险柜", "卡号、登录凭据与一次性直填", "vault", primaryOnly = true),
    MOUNTS("内核与挂载", "工具清单、技能文档与目录挂载", "mounts"),
}

internal val AGENT_DRAWER_SUBS: List<AgentSub> = listOf(
    AgentSub.OVERVIEW,
    AgentSub.MODELS,
    AgentSub.USAGE,
    AgentSub.DIAGNOSTICS,
    AgentSub.AUDIT,
    AgentSub.ARTIFACTS,
    AgentSub.VAULT,
    AgentSub.MOUNTS,
)

private enum class MoreSub(val title: String) {
    MENU("更多模块"),
    ATLAS("记忆图谱"),
    OW("MR 观察窗"),
    HEALTH("健康检视台"),
    FLUXDOWN("下载管理"),
    ADMIN("外部管理面板"),
}

private data class NavRequest(
    val tab: String? = null,
    val sub: String? = null,
    val agent: String? = null,
    val taskId: String? = null,
    val qrCode: String? = null,
    val nonce: Long = 0L,
)

class MainActivity : ComponentActivity() {
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var navNonce = 0L
    private val pendingNavRequest = mutableStateOf<NavRequest?>(null)
    private val hcPermissionNonce = mutableIntStateOf(0)
    private val hcResumeNonce = mutableIntStateOf(0)
    private val notifPermissionNonce = mutableIntStateOf(0)
    private val cameraPermissionNonce = mutableIntStateOf(0)
    private var pendingBtPermissionAction: (() -> Unit)? = null
    private var pendingCdmCallback: ((Boolean, String) -> Unit)? = null
    private var pendingCdmMac: String = ""
    private val pendingSharedTrackUris = mutableStateOf<Pair<Long, List<Uri>>?>(null)
    private var pendingSportsFilesCallback: ((List<Uri>) -> Unit)? = null
    private var pendingSportsFolderCallback: ((Uri) -> Unit)? = null

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        pendingFileCallback?.onReceiveValue(uris.toTypedArray())
        pendingFileCallback = null
    }

    private val sportsFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val cb = pendingSportsFilesCallback
        pendingSportsFilesCallback = null
        if (uris.isNotEmpty()) cb?.invoke(uris)
    }

    private val sportsFolderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val cb = pendingSportsFolderCallback
        pendingSportsFolderCallback = null
        if (uri != null) cb?.invoke(uri)
    }

    private val healthConnectPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) {
        hcPermissionNonce.intValue += 1
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        notifPermissionNonce.intValue += 1
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        cameraPermissionNonce.intValue += 1
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val action = pendingBtPermissionAction
        pendingBtPermissionAction = null
        action?.invoke()
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val prefs = HubPrefs(this)
        BandBridgeController.hydrateFromPrefs(this, prefs)
        if (prefs.bandBridgeEnabled && BandBridgeController.hasFineLocationPermission(this)) {
            BandBridgeService.start(this)
        }
    }

    private val cdmAssociationLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { res ->
        val cb = pendingCdmCallback
        val mac = pendingCdmMac
        pendingCdmCallback = null
        pendingCdmMac = ""
        val ok = res.resultCode == Activity.RESULT_OK
        val prefs = HubPrefs(this)
        if (ok && mac.isNotBlank()) {
            BandBridgeController.startObservingPresenceIfAssociated(this, mac)
        }
        BandBridgeController.hydrateFromPrefs(this, prefs)
        val associatedNow = if (mac.isNotBlank()) BandBridgeController.isCdmAssociated(this, mac) else ok
        cb?.invoke(
            associatedNow || ok,
            if (associatedNow || ok) "CDM 伴侣设备已绑定，后台保活已生效" else "已取消伴侣设备绑定",
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HubDecisionNotifier.ensureChannel(this)
        HubSyncWorker.schedule(this)
        HealthConnectSyncWorker.schedule(this)
        consumeIntent(intent)

        val prefs = HubPrefs(this)
        val client = HubGatewayClient(this, prefs)
        BandBridgeController.hydrateFromPrefs(this, prefs)
        SportsTrackSyncManager.hydrateFromPrefs(prefs)
        if (prefs.bandBridgeEnabled && prefs.hasBandConfig() &&
            BandBridgeController.hasBluetoothConnectPermission(this) &&
            !BandBridgeController.state.value.serviceRunning
        ) {
            BandBridgeService.start(this)
        }

        setContent {
            var themeModePref by remember { mutableStateOf(prefs.themeMode) }
            HomeHubTheme(themeMode = HubThemeMode.fromPref(themeModePref)) {
                HomeHubRoot(
                    prefs = prefs,
                    client = client,
                    themeMode = HubThemeMode.fromPref(themeModePref),
                    onChangeThemeMode = { next ->
                        prefs.themeMode = next.prefValue
                        themeModePref = next.prefValue
                    },
                    navRequest = pendingNavRequest.value,
                    onConsumeRequest = { pendingNavRequest.value = null },
                    hcPermissionTick = hcPermissionNonce.intValue,
                    hcResumeTick = hcResumeNonce.intValue,
                    notifPermissionTick = notifPermissionNonce.intValue,
                    cameraPermissionTick = cameraPermissionNonce.intValue,
                    onRequestCameraPermission = {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                    onOpenAppSettings = {
                        runCatching {
                            startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null),
                                ),
                            )
                        }
                    },
                    onRequestNotifPermission = {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                            !HubDecisionNotifier.hasRuntimePermission(this)
                        ) {
                            val askedBefore = prefs.notifBannerDismissed
                            if (!askedBefore || shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)) {
                                notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                HubDecisionNotifier.openNotificationSettings(this)
                            }
                        } else {
                            HubDecisionNotifier.openUrgentChannelSettings(this)
                        }
                    },
                    onRequestHcPermissions = {
                        if (HealthConnectSyncManager.checkAvailability(this) == HealthConnectAvailability.AVAILABLE) {
                            runCatching {
                                healthConnectPermissionLauncher.launch(
                                    HealthConnectSyncManager.getRequiredWritePermissions(this),
                                )
                            }
                        }
                    },
                    onOpenHcInstall = {
                        runCatching {
                            startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("market://details?id=com.google.android.apps.healthdata"),
                                ),
                            )
                        }
                    },
                    onEnsureBluetoothPermissions = { afterGranted ->
                        val perms = BandBridgeController.requiredRuntimePermissions()
                        if (perms.isEmpty() || BandBridgeController.hasBluetoothConnectPermission(this)) {
                            afterGranted()
                        } else {
                            pendingBtPermissionAction = afterGranted
                            bluetoothPermissionLauncher.launch(perms)
                        }
                    },
                    onRequestLocationPermission = {
                        val reqPerms = buildList {
                            add(android.Manifest.permission.ACCESS_FINE_LOCATION)
                            add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                add(android.Manifest.permission.ACTIVITY_RECOGNITION)
                            }
                        }.toTypedArray()
                        locationPermissionLauncher.launch(reqPerms)
                    },
                    onLaunchCdmAssociation = { mac, onResult ->
                        BandBridgeController.requestCompanionAssociation(
                            context = this,
                            mac = mac,
                            onIntentSender = { sender: IntentSender ->
                                pendingCdmMac = mac
                                pendingCdmCallback = onResult
                                runCatching {
                                    cdmAssociationLauncher.launch(IntentSenderRequest.Builder(sender).build())
                                }.onFailure { err ->
                                    pendingCdmCallback = null
                                    onResult(false, "拉起 CDM 弹窗失败：${err.message ?: err.javaClass.simpleName}")
                                }
                            },
                            onFinished = onResult,
                        )
                    },
                    onRequestFileChooser = { cb ->
                        pendingFileCallback?.onReceiveValue(null)
                        pendingFileCallback = cb
                        filePickerLauncher.launch(arrayOf("*/*"))
                    },
                    sharedTrackUris = pendingSharedTrackUris.value,
                    onConsumeSharedTracks = { pendingSharedTrackUris.value = null },
                    onPickSportsFiles = { cb ->
                        pendingSportsFilesCallback = cb
                        sportsFilePickerLauncher.launch(
                            arrayOf(
                                "application/octet-stream",
                                "application/gpx+xml",
                                "application/xml",
                                "text/xml",
                                "*/*",
                            ),
                        )
                    },
                    onPickSportsFolder = { cb ->
                        pendingSportsFolderCallback = cb
                        sportsFolderPickerLauncher.launch(null)
                    },
                    onDispatchDeepLink = { dl ->
                        pendingNavRequest.value = NavRequest(
                            tab = dl.tab,
                            sub = dl.sub,
                            agent = dl.agent,
                            taskId = dl.taskId,
                            qrCode = dl.qrCode,
                            nonce = ++navNonce,
                        )
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hcResumeNonce.intValue += 1
        val prefs = HubPrefs(this)
        BandBridgeController.hydrateFromPrefs(this, prefs)
        SportsTrackSyncManager.hydrateFromPrefs(prefs)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIntent(intent)
    }

    private fun consumeIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val sharedUris = extractSharedStreamUris(intent)
            if (sharedUris.isNotEmpty()) {
                pendingSharedTrackUris.value = (++navNonce) to sharedUris
                pendingNavRequest.value = NavRequest(tab = "more", nonce = ++navNonce)
                return
            }
        }
        if (intent.action == "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE" ||
            intent.action == "android.intent.action.VIEW_PERMISSION_USAGE"
        ) {
            pendingNavRequest.value = NavRequest(tab = "more", nonce = ++navNonce)
            return
        }
        val extraTab = intent.getStringExtra("open_tab")?.takeIf { it.isNotBlank() }
        val extraSub = intent.getStringExtra("open_sub")?.takeIf { it.isNotBlank() }
        val extraAgent = intent.getStringExtra("open_agent")?.takeIf { it.isNotBlank() }
        val rawExtraTaskId = intent.getStringExtra("open_task_id")?.takeIf { it.isNotBlank() }
        val extraTaskId = HubDeepLink.sanitizeTaskId(rawExtraTaskId)
        if (rawExtraTaskId != null && extraTaskId == null) {
            return
        }
        if (extraTab != null || extraSub != null || extraAgent != null || extraTaskId != null) {
            pendingNavRequest.value = NavRequest(
                tab = extraTab,
                sub = extraSub,
                agent = extraAgent,
                taskId = extraTaskId,
                nonce = ++navNonce,
            )
            return
        }
        val parsed = HubDeepLink.parse(intent.dataString) ?: return
        val safeParsedTaskId = parsed.taskId?.let { HubDeepLink.sanitizeTaskId(it) ?: return }
        val safeParsedQrCode = parsed.qrCode?.let { HubDeepLink.sanitizeQrCode(it) ?: return }
        pendingNavRequest.value = NavRequest(
            tab = parsed.tab,
            sub = parsed.sub,
            agent = parsed.agent,
            taskId = safeParsedTaskId,
            qrCode = safeParsedQrCode,
            nonce = ++navNonce,
        )
    }

    @Suppress("DEPRECATION")
    private fun extractSharedStreamUris(intent: Intent): List<Uri> = buildList {
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val u = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (u != null && SportsTrackSyncHelper.isSafeExternalShareUri(u.scheme, u.authority, packageName)) {
                    add(u)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                if (list != null) {
                    for (u in list) {
                        if (SportsTrackSyncHelper.isSafeExternalShareUri(u.scheme, u.authority, packageName)) {
                            add(u)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeHubRoot(
    prefs: HubPrefs,
    client: HubGatewayClient,
    themeMode: HubThemeMode,
    onChangeThemeMode: (HubThemeMode) -> Unit,
    navRequest: NavRequest?,
    onConsumeRequest: () -> Unit,
    hcPermissionTick: Int,
    hcResumeTick: Int,
    notifPermissionTick: Int,
    cameraPermissionTick: Int,
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRequestNotifPermission: () -> Unit,
    onRequestHcPermissions: () -> Unit,
    onOpenHcInstall: () -> Unit,
    onEnsureBluetoothPermissions: (() -> Unit) -> Unit,
    onRequestLocationPermission: () -> Unit,
    onLaunchCdmAssociation: (String, (Boolean, String) -> Unit) -> Unit,
    onRequestFileChooser: (ValueCallback<Array<Uri>>) -> Unit,
    sharedTrackUris: Pair<Long, List<Uri>>?,
    onConsumeSharedTracks: () -> Unit,
    onPickSportsFiles: ((List<Uri>) -> Unit) -> Unit,
    onPickSportsFolder: ((Uri) -> Unit) -> Unit,
    onDispatchDeepLink: (DeepLinkTarget) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val isExpanded = LocalConfiguration.current.screenWidthDp >= 600
    val tabStateHolder = rememberSaveableStateHolder()
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    var activeTabName by rememberSaveable { mutableStateOf(HubTab.WORKBENCH.name) }
    val activeTab = HubTab.entries.firstOrNull { it.name == activeTabName } ?: HubTab.WORKBENCH

    var wbSubName by rememberSaveable { mutableStateOf(WorkbenchSub.NATIVE.name) }
    val wbSub = WorkbenchSub.entries.firstOrNull { it.name == wbSubName } ?: WorkbenchSub.NATIVE
    var openedTaskId by rememberSaveable { mutableStateOf<String?>(null) }

    var agentSubName by rememberSaveable { mutableStateOf(AgentSub.CHAT.name) }
    val agentSub = AgentSub.entries.firstOrNull { it.name == agentSubName } ?: AgentSub.CHAT
    var showAgentDrawer by remember { mutableStateOf(false) }
    var activeAgentId by rememberSaveable { mutableStateOf("primary") }
    var vaultRequestId by rememberSaveable { mutableStateOf<String?>(null) }
    var desktopViewerTarget by rememberSaveable(
        stateSaver = listSaver(
            save = { it?.let { p -> listOf(p.first, p.second) } ?: emptyList() },
            restore = { if (it.size == 2) it[0] to it[1] else null },
        ),
    ) { mutableStateOf<Pair<String, String>?>(null) }

    var moreSubName by rememberSaveable { mutableStateOf(MoreSub.MENU.name) }
    val moreSub = MoreSub.entries.firstOrNull { it.name == moreSubName } ?: MoreSub.MENU

    var hubSnap by remember { mutableStateOf(prefs.loadCachedHub()) }
    var agentOverview by remember { mutableStateOf<AgentOverview?>(null) }
    var archSnap by remember { mutableStateOf<ArchitectureSnapshot?>(null) }
    var proxyMode by remember { mutableStateOf(prefs.cachedProxyMode) }
    var loading by remember { mutableStateOf(false) }
    var busyHubIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var hubError by remember { mutableStateOf<String?>(null) }
    var agentError by remember { mutableStateOf<String?>(null) }
    var archError by remember { mutableStateOf<String?>(null) }
    var webReloadTick by remember { mutableIntStateOf(0) }
    val healthWebController = remember { HubWebController() }
    var healthReloadTick by remember { mutableIntStateOf(0) }
    var diagAckAtMs by remember { mutableStateOf(prefs.diagAckAtMs) }
    var fluxdownUrl by remember { mutableStateOf(prefs.fluxdownUrl) }
    var showSettings by remember { mutableStateOf(!prefs.hasCredentials()) }
    var showQuickAdd by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var pendingQrLoginCode by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraGranted by remember(cameraPermissionTick, hcResumeTick) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var hcStatus by remember { mutableStateOf(HealthConnectStatus()) }
    var hcSyncing by remember { mutableStateOf(false) }
    var hcLastSyncLabel by remember { mutableStateOf(prefs.hcLastSyncLabel()) }
    var hcLastSyncStatus by remember { mutableStateOf(prefs.hcLastSyncStatus) }
    var hcTotalWritten by remember { mutableStateOf(prefs.hcTotalWritten) }
    val bandSnap by BandBridgeController.state.collectAsState()
    val sportsSnap by SportsTrackSyncManager.state.collectAsState()
    val agentLiveSnap by AgentLiveStateBus.state.collectAsState()
    var notifGranted by remember { mutableStateOf(HubDecisionNotifier.hasRuntimePermission(context)) }
    var urgentNotifEnabled by remember { mutableStateOf(prefs.urgentNotifEnabled) }
    var notifBannerDismissed by remember { mutableStateOf(prefs.notifBannerDismissed) }
    var bandBridgeEnabled by remember { mutableStateOf(prefs.bandBridgeEnabled) }
    var bandNotifEnabled by remember { mutableStateOf(prefs.bandNotifForwardEnabled) }
    var bandMac by remember { mutableStateOf(prefs.bandMac) }
    var bandHasAuthKey by remember { mutableStateOf(prefs.bandAuthKeyHex.isNotBlank()) }
    var showBandConfig by remember { mutableStateOf(false) }
    var showWidgetPinDialog by remember { mutableStateOf(false) }
    var bondedBtDevices by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    fun openBandConfigDialog() {
        onEnsureBluetoothPermissions {
            bondedBtDevices = BandBridgeController.listBondedDevices(context)
            showBandConfig = true
        }
    }

    fun runBandProbeNow() {
        if (!prefs.hasBandConfig()) {
            openBandConfigDialog()
            scope.launch { snackbar.showSnackbar("请先填入 MAC 与 16 字节 AuthKey") }
            return
        }
        onEnsureBluetoothPermissions {
            scope.launch {
                val res = BandBridgeController.runProbe(context, prefs)
                snackbar.showSnackbar(res.message)
            }
        }
    }

    fun toggleBandBridge(enable: Boolean) {
        if (!enable) {
            prefs.bandBridgeEnabled = false
            bandBridgeEnabled = false
            BandBridgeService.stop(context)
            scope.launch { snackbar.showSnackbar("已关闭手机蓝牙桥") }
            return
        }
        if (!prefs.hasBandConfig()) {
            openBandConfigDialog()
            scope.launch { snackbar.showSnackbar("请先填入 MAC 与 16 字节 AuthKey 并完成探针测试") }
            return
        }
        onEnsureBluetoothPermissions {
            if (!BandBridgeController.hasBluetoothConnectPermission(context)) {
                scope.launch { snackbar.showSnackbar("未授予蓝牙连接权限，无法启动蓝牙桥") }
                return@onEnsureBluetoothPermissions
            }
            prefs.bandBridgeEnabled = true
            bandBridgeEnabled = true
            val started = BandBridgeService.start(context)
            if (!started) {
                prefs.bandBridgeEnabled = false
                bandBridgeEnabled = false
                scope.launch { snackbar.showSnackbar("启动前台服务失败，请检查系统权限") }
            } else {
                scope.launch { snackbar.showSnackbar("已开启小米手环 11 手机蓝牙桥（connectedDevice 保活）") }
            }
        }
    }

    fun refreshHcStatusQuiet() {
        scope.launch {
            hcStatus = HealthConnectSyncManager.getStatus(context)
            hcLastSyncLabel = prefs.hcLastSyncLabel()
            hcLastSyncStatus = prefs.hcLastSyncStatus
            hcTotalWritten = prefs.hcTotalWritten
        }
    }

    fun syncHealthConnectNow() {
        if (hcSyncing) return
        scope.launch {
            hcSyncing = true
            val res = HealthConnectSyncManager.syncIncremental(
                context = context,
                prefs = prefs,
                client = client,
                maxPages = 12,
                forceReplaceSleep = true,
            )
            hcStatus = HealthConnectSyncManager.getStatus(context)
            hcLastSyncLabel = prefs.hcLastSyncLabel()
            hcLastSyncStatus = prefs.hcLastSyncStatus
            hcTotalWritten = prefs.hcTotalWritten
            hcSyncing = false
            snackbar.showSnackbar(res.message)
        }
    }

    fun refreshHubQuiet() {
        if (!prefs.hasCredentials()) return
        scope.launch {
            client.fetchHub().onSuccess {
                hubSnap = it
                HubDecisionNotifier.reconcile(context, prefs, it, agentLiveSnap.cards)
                HubWidgetCoordinator.renderAllFromCache(context)
            }
        }
    }

    fun refreshAgentQuiet(targetAgent: String = activeAgentId) {
        if (!prefs.hasCredentials()) return
        scope.launch {
            coroutineScope {
                val ovDef = async { client.fetchAgentOverview(targetAgent) }
                val liveDef = async { client.fetchLiveChatHello("primary") }
                ovDef.await()
                    .onSuccess {
                        if (targetAgent == activeAgentId) {
                            agentOverview = it
                            agentError = null
                        }
                        if (it.network.mode.isNotBlank()) proxyMode = it.network.mode
                        HubWidgetCoordinator.renderAllFromCache(context)
                    }
                    .onFailure {
                        if (targetAgent == activeAgentId) agentError = it.message ?: "状态同步失败"
                    }
                liveDef.await().onSuccess { liveSnap ->
                    HubDecisionNotifier.reconcile(context, prefs, hubSnap, liveSnap.cards)
                }
            }
        }
    }

    fun refreshArchQuiet() {
        if (!prefs.hasCredentials()) return
        scope.launch {
            client.fetchArchitecture()
                .onSuccess { archSnap = it; archError = null }
                .onFailure { archError = it.message ?: "架构状态加载失败" }
        }
    }

    fun refreshAll() {
        if (!prefs.hasCredentials()) {
            showSettings = true
            return
        }
        scope.launch {
            loading = true
            hubError = null
            agentError = null
            archError = null
            client.resolveBaseUrl(forceProbe = true)
            client.authenticateWebSession()
            val targetAgent = activeAgentId
            coroutineScope {
                val hubDef = async { client.fetchHub() }
                val agentDef = async { client.fetchAgentOverview(targetAgent) }
                val liveDef = async { client.fetchLiveChatHello("primary") }
                val archDef = async { client.fetchArchitecture() }
                val proxyDef = async { client.fetchProxyNetwork() }

                var latestHub = hubSnap
                hubDef.await()
                    .onSuccess { hubSnap = it; latestHub = it }
                    .onFailure { hubError = it.message ?: "工作台同步失败" }
                agentDef.await()
                    .onSuccess {
                        agentOverview = it
                        if (it.network.mode.isNotBlank()) proxyMode = it.network.mode
                    }
                    .onFailure { agentError = it.message ?: "代理状态同步失败" }
                val latestLiveCards = liveDef.await().getOrNull()?.cards ?: agentLiveSnap.cards
                archDef.await()
                    .onSuccess { archSnap = it }
                    .onFailure { archError = it.message ?: "架构状态同步失败" }
                proxyDef.await()
                    .onSuccess { net ->
                        if (net.gateway.mode.isNotBlank()) proxyMode = net.gateway.mode
                    }
                HubDecisionNotifier.reconcile(context, prefs, latestHub, latestLiveCards)
            }
            HubWidgetCoordinator.renderAllFromCache(context)
            webReloadTick += 1
            loading = false
        }
    }

    fun runHubAction(
        okFallback: String,
        busyKey: String? = null,
        call: suspend () -> Result<Pair<String, HubSnapshot>>,
    ) {
        scope.launch {
            if (busyKey != null) {
                busyHubIds = busyHubIds + busyKey
            } else {
                loading = true
            }
            hubError = null
            val res = try {
                call()
            } finally {
                if (busyKey != null) {
                    busyHubIds = busyHubIds - busyKey
                } else {
                    loading = false
                }
            }
            res
                .onSuccess { (msg, snap) ->
                    hubSnap = snap
                    HubDecisionNotifier.reconcile(context, prefs, snap, agentLiveSnap.cards)
                    HubWidgetCoordinator.renderAllFromCache(context)
                    if (isExpanded && openedTaskId != null) webReloadTick += 1
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        snackbar.showSnackbar(msg.ifBlank { okFallback })
                    }
                }
                .onFailure {
                    val m = it.message ?: "操作失败"
                    hubError = m
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        snackbar.showSnackbar(m)
                    }
                }
        }
    }

    fun openSmartUrl(rawUrl: String, preferDeepLink: Boolean, fallbackTitle: String = "站内页面") {
        when (
            val action = HubDeepLink.classifyUrl(
                rawUrl = rawUrl,
                knownBaseUrls = listOf(prefs.lanUrl, prefs.tailscaleUrl, prefs.activeBaseUrl),
                preferDeepLink = preferDeepLink,
            )
        ) {
            is HubUrlAction.DeepLink -> {
                desktopViewerTarget = null
                onDispatchDeepLink(action.target)
            }
            is HubUrlAction.InAppGatewayPath -> {
                val label = if (action.path.startsWith("/app/desktop")) "家里桌面 (noVNC)" else fallbackTitle
                desktopViewerTarget = label to action.path
            }
            is HubUrlAction.ExternalBrowser -> {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(action.url))) }
                    .onFailure { scope.launch { snackbar.showSnackbar("无法打开外部链接") } }
            }
            HubUrlAction.Invalid -> {
                scope.launch { snackbar.showSnackbar("链接格式无效或不受支持") }
            }
        }
    }

    fun handleCrossAppPath(path: String): Boolean {
        return when {
            path.startsWith("/app/workbench/devices") -> {
                activeTabName = HubTab.ARCH.name
                refreshArchQuiet()
                true
            }
            path.startsWith("/app/workbench") && activeTab != HubTab.WORKBENCH -> {
                activeTabName = HubTab.WORKBENCH.name
                wbSubName = WorkbenchSub.NATIVE.name
                true
            }
            (path.startsWith("/app/health") || path.startsWith("/app/nutrition")) && (activeTab != HubTab.MORE || moreSub != MoreSub.HEALTH) -> {
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.HEALTH.name
                true
            }
            path.startsWith("/app/proxypanel") && activeTab != HubTab.PROXY -> {
                activeTabName = HubTab.PROXY.name
                true
            }
            path.startsWith("/app/atlas-me") && (activeTab != HubTab.MORE || moreSub != MoreSub.ATLAS) -> {
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.ATLAS.name
                true
            }
            (path == "/ow" || path.startsWith("/ow/") || path == "/app/ow" || path.startsWith("/app/ow/")) &&
                (activeTab != HubTab.MORE || moreSub != MoreSub.OW) -> {
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.OW.name
                true
            }
            path.startsWith("/app/fluxdown") && (activeTab != HubTab.MORE || moreSub != MoreSub.FLUXDOWN) -> {
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.FLUXDOWN.name
                true
            }
            path.startsWith("/app/desktop") -> {
                desktopViewerTarget = "家里桌面 (noVNC)" to path
                true
            }
            else -> false
        }
    }

    LaunchedEffect(Unit) {
        refreshHcStatusQuiet()
        if (prefs.hasCredentials()) refreshAll()
    }

    LaunchedEffect(hcResumeTick) {
        if (hcResumeTick > 0) {
            refreshHcStatusQuiet()
            notifGranted = HubDecisionNotifier.hasRuntimePermission(context)
        }
    }

    LaunchedEffect(notifPermissionTick) {
        if (notifPermissionTick > 0) {
            notifGranted = HubDecisionNotifier.hasRuntimePermission(context)
            if (notifGranted) {
                HubDecisionNotifier.ensureChannel(context)
                HubDecisionNotifier.reconcile(context, prefs, hubSnap, agentLiveSnap.cards)
                snackbar.showSnackbar("已开启紧急待拍板系统通知")
            } else {
                snackbar.showSnackbar("未授予通知权限，可在更多页中随时开启")
            }
        }
    }

    LaunchedEffect(hubSnap, agentLiveSnap.cards, urgentNotifEnabled, notifGranted) {
        if (prefs.hasCredentials()) {
            HubDecisionNotifier.reconcile(context, prefs, hubSnap, agentLiveSnap.cards)
        }
    }

    var lastObservedBandSyncSeq by remember { mutableStateOf(bandSnap.lastSyncEventSeq) }
    LaunchedEffect(bandSnap.lastSyncEventSeq) {
        if (bandSnap.lastSyncEventSeq > lastObservedBandSyncSeq) {
            lastObservedBandSyncSeq = bandSnap.lastSyncEventSeq
            val msg = bandSnap.lastSyncFeedback.ifBlank { bandSnap.lastError }
            if (msg.isNotBlank()) {
                snackbar.showSnackbar(msg)
            }
        }
    }

    val hcSyncEvent by HealthConnectSyncManager.lastSyncEvent.collectAsState()
    var lastObservedHcEventTs by remember { mutableStateOf(hcSyncEvent?.first ?: 0L) }
    LaunchedEffect(hcSyncEvent) {
        val ev = hcSyncEvent ?: return@LaunchedEffect
        if (ev.first > lastObservedHcEventTs) {
            lastObservedHcEventTs = ev.first
            hcLastSyncLabel = prefs.hcLastSyncLabel()
            hcLastSyncStatus = prefs.hcLastSyncStatus
            hcTotalWritten = prefs.hcTotalWritten
            // If a background worker completed with fresh writes while app is open (not triggered by manual button),
            // inform the user cleanly.
            if (!hcSyncing && ev.second.writtenCount > 0) {
                snackbar.showSnackbar(ev.second.message)
            }
        }
    }

    LaunchedEffect(hcPermissionTick) {
        if (hcPermissionTick > 0) {
            val st = HealthConnectSyncManager.getStatus(context)
            hcStatus = st
            if (st.permissionsGranted && prefs.hasCredentials()) {
                syncHealthConnectNow()
            } else if (!st.permissionsGranted) {
                snackbar.showSnackbar("未授予全部 Health Connect 写入权限")
            }
        }
    }

    LaunchedEffect(sharedTrackUris?.first) {
        val batch = sharedTrackUris ?: return@LaunchedEffect
        onConsumeSharedTracks()
        if (batch.second.isNotEmpty()) {
            val res = SportsTrackSyncManager.importUris(
                context = context,
                prefs = prefs,
                client = client,
                uris = batch.second,
                triggerHealthConnect = true,
            )
            refreshHcStatusQuiet()
            snackbar.showSnackbar(res.message)
        }
    }

    LaunchedEffect(navRequest) {
        val req = navRequest ?: return@LaunchedEffect
        val reqTab = req.tab
        val reqSub = req.sub
        val reqAgent = req.agent
        val reqTaskId = req.taskId
        val reqQrCode = req.qrCode
        if (reqTab == null && reqSub == null && reqAgent == null && reqTaskId == null && reqQrCode == null) {
            onConsumeRequest()
            return@LaunchedEffect
        }
        if (reqTab == "qr_login" && !reqQrCode.isNullOrBlank()) {
            if (!prefs.hasCredentials()) {
                showSettings = true
                snackbar.showSnackbar("请先配置中枢网关与管理员令牌，再扫码授权电脑端")
            } else {
                showQrScanner = false
                pendingQrLoginCode = reqQrCode
            }
            onConsumeRequest()
            return@LaunchedEffect
        }
        when (reqTab) {
            "workbench" -> {
                activeTabName = HubTab.WORKBENCH.name
                wbSubName = when (reqSub) {
                    "calendar" -> WorkbenchSub.CALENDAR.name
                    "timeline" -> WorkbenchSub.TIMELINE.name
                    "projects" -> WorkbenchSub.PROJECTS.name
                    else -> WorkbenchSub.NATIVE.name
                }
                if (reqTaskId.isNullOrBlank()) openedTaskId = null
            }
            "agent" -> {
                if (reqSub == "network") {
                    activeTabName = HubTab.PROXY.name
                    openedTaskId = null
                } else {
                    activeTabName = HubTab.AGENT.name
                    openedTaskId = null
                    val targetAgent = reqAgent?.trim()?.takeIf { it.isNotBlank() } ?: activeAgentId
                    val primaryId = agentOverview?.agents?.firstOrNull()?.id ?: "primary"
                    activeAgentId = targetAgent
                    val nextSub = when (reqSub) {
                        "overview" -> AgentSub.OVERVIEW
                        "chat" -> AgentSub.CHAT
                        "manage", "models" -> AgentSub.MODELS
                        "usage" -> AgentSub.USAGE
                        "diagnostics" -> AgentSub.DIAGNOSTICS
                        "audit" -> AgentSub.AUDIT
                        "artifacts" -> AgentSub.ARTIFACTS
                        "vault" -> if (targetAgent == primaryId) AgentSub.VAULT else AgentSub.CHAT
                        "mounts" -> AgentSub.MOUNTS
                        else -> null
                    }
                    if (nextSub != null) {
                        agentSubName = nextSub.name
                    } else if (targetAgent != primaryId && agentSub.primaryOnly) {
                        agentSubName = AgentSub.CHAT.name
                    }
                    refreshAgentQuiet(targetAgent)
                }
            }
            "desktop" -> {
                desktopViewerTarget = "家里桌面 (noVNC)" to com.jason.homehub.ui.DEFAULT_GATEWAY_DESKTOP_PATH
            }
            "arch", "devices" -> {
                activeTabName = HubTab.ARCH.name
                openedTaskId = null
                refreshArchQuiet()
            }
            "health" -> {
                val alreadyHealth = activeTab == HubTab.MORE && moreSub == MoreSub.HEALTH
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.HEALTH.name
                openedTaskId = null
                if (alreadyHealth && prefs.hasCredentials()) {
                    healthWebController.softRefreshOrReload()
                }
            }
            "atlas" -> {
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.ATLAS.name
                openedTaskId = null
            }
            "ow" -> {
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.OW.name
                openedTaskId = null
            }
            "fluxdown" -> {
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.FLUXDOWN.name
                openedTaskId = null
            }
            "admin", "gm" -> {
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.ADMIN.name
                openedTaskId = null
            }
            "proxy" -> {
                activeTabName = HubTab.PROXY.name
                openedTaskId = null
            }
            "more" -> {
                activeTabName = HubTab.MORE.name
                moreSubName = MoreSub.MENU.name
                openedTaskId = null
                refreshHcStatusQuiet()
            }
        }
        if (!reqTaskId.isNullOrBlank()) {
            activeTabName = HubTab.WORKBENCH.name
            wbSubName = WorkbenchSub.NATIVE.name
            openedTaskId = reqTaskId
        }
        onConsumeRequest()
    }

    val showCompactTaskDetail = !isExpanded &&
        activeTab == HubTab.WORKBENCH && wbSub == WorkbenchSub.NATIVE && openedTaskId != null
    val inMoreSubPage = activeTab == HubTab.MORE && moreSub != MoreSub.MENU
    val inAgentManageSub = activeTab == HubTab.AGENT && agentSub != AgentSub.CHAT

    BackHandler(enabled = showCompactTaskDetail) {
        openedTaskId = null
        refreshHubQuiet()
    }
    BackHandler(enabled = inMoreSubPage) {
        moreSubName = MoreSub.MENU.name
    }
    BackHandler(enabled = inAgentManageSub && desktopViewerTarget == null) {
        agentSubName = AgentSub.CHAT.name
    }

    if (activeTab == HubTab.MORE && moreSub == MoreSub.ADMIN) {
        GmConsolePane(prefs = prefs, onBack = { moreSubName = MoreSub.MENU.name })
        return
    }

    val pendingBadge = hubSnap?.counts?.totalBossPending ?: 0
    val agentBadgeCounts = remember(agentLiveSnap, archSnap) {
        UrgentDecisionEngine.countAgentLiveBadge(
            agentCards = agentLiveSnap.cards,
            activeErrandJobId = archSnap?.specialists?.errand?.activeJob?.id,
            errandActiveFlag = agentLiveSnap.errandActive,
        )
    }
    val showNotifBanner = prefs.hasCredentials() &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
        !notifGranted &&
        !notifBannerDismissed
    val activeDiagAlerts = agentOverview?.activeRecentDiagAlerts(diagAckAtMs).orEmpty()
    val offlineNasCount = archSnap?.nasServices?.count { !it.online } ?: 0
    val blockerBadge = (archSnap?.blockers?.size ?: 0) + activeDiagAlerts.size + offlineNasCount
    val activeCompanion = agentOverview?.agents?.firstOrNull { it.id == activeAgentId }
        ?: archSnap?.specialists?.companions?.firstOrNull { it.id == activeAgentId }?.let {
            com.jason.homehub.data.AgentInfo(it.id, it.name, it.live)
        }
    val activeCompanionName = activeCompanion?.name?.takeIf { it.isNotBlank() } ?: when (activeAgentId) {
        "primary" -> "Agent"
        else -> activeAgentId
    }
    val allCompanions = remember(agentOverview, archSnap, activeAgentId) {
        val specById = archSnap?.specialists?.companions.orEmpty().associateBy { it.id }
        val activeObsModel = agentOverview?.observability?.activeModel.orEmpty()
        agentOverview?.agents?.takeIf { it.isNotEmpty() }?.map { a ->
            val sp = specById[a.id]
            ChatAgent(
                id = a.id,
                name = a.name,
                live = sp?.live ?: a.live,
                model = sp?.model?.ifBlank { if (a.id == activeAgentId) activeObsModel else "" }
                    ?: if (a.id == activeAgentId) activeObsModel else "",
                running = sp?.running ?: false,
                queued = sp?.queued ?: 0,
            )
        }
            ?: archSnap?.specialists?.companions?.takeIf { it.isNotEmpty() }?.map { sp ->
                ChatAgent(
                    id = sp.id,
                    name = sp.name,
                    live = sp.live,
                    model = sp.model,
                    running = sp.running,
                    queued = sp.queued,
                )
            }
            ?: listOf(ChatAgent("primary", "Agent", true))
    }
    val primaryCompanionId = allCompanions.firstOrNull()?.id ?: "primary"

    var geminiLedgers by remember { mutableStateOf<List<GeminiAccountLedger>>(emptyList()) }
    LaunchedEffect(activeTab, activeAgentId) {
        if (activeTab == HubTab.AGENT && prefs.hasCredentials()) {
            ChatClient(context, prefs, client).fetchGeminiLedger(activeAgentId)
                .onSuccess { geminiLedgers = it }
        }
    }

    val inNativeChatTab = activeTab == HubTab.AGENT && agentSub == AgentSub.CHAT && prefs.hasCredentials()
    var chatKeepAliveMounted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(inNativeChatTab) {
        if (inNativeChatTab) chatKeepAliveMounted = true
    }
    val inHealthWebTab = activeTab == HubTab.MORE && moreSub == MoreSub.HEALTH && prefs.hasCredentials()
    var healthKeepAliveMounted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(inHealthWebTab, prefs.hasCredentials()) {
        if (!prefs.hasCredentials()) {
            healthKeepAliveMounted = false
        } else if (inHealthWebTab) {
            healthKeepAliveMounted = true
        }
    }
    val activeDesktopOverlay = desktopViewerTarget

    val topTitle = when {
        showCompactTaskDetail -> "任务详情"
        activeTab == HubTab.WORKBENCH -> "中枢 · 工作台"
        activeTab == HubTab.AGENT -> "中枢 · $activeCompanionName · ${agentSub.label}"
        activeTab == HubTab.PROXY -> "中枢 · 旁路代理"
        activeTab == HubTab.ARCH -> "中枢 · 闭环架构"
        moreSub != MoreSub.MENU -> "中枢 · ${moreSub.title}"
        else -> "中枢 · 更多"
    }

    val splitTaskId = remember(openedTaskId, hubSnap) {
        openedTaskId
            ?: hubSnap?.pendingDeliverables?.firstOrNull()?.taskId
            ?: hubSnap?.nowSlot?.id
            ?: hubSnap?.nextItems?.firstOrNull()?.id
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
        containerColor = PaperBg,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (!inNativeChatTab) {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PaperBg, titleContentColor = InkColor),
                navigationIcon = {
                    if (inMoreSubPage) {
                        IconButton(onClick = { moreSubName = MoreSub.MENU.name }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回更多", tint = InkColor)
                        }
                    } else if (inAgentManageSub) {
                        IconButton(onClick = { agentSubName = AgentSub.CHAT.name }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回对话", tint = InkColor)
                        }
                    } else if (showCompactTaskDetail) {
                        IconButton(onClick = { openedTaskId = null; refreshHubQuiet() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = InkColor)
                        }
                    }
                },
                title = {
                    if (activeTab == HubTab.AGENT) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SwipeableAgentPill(
                                agentName = activeCompanionName,
                                isLive = activeCompanion?.live != false,
                                canSwitch = allCompanions.size > 1,
                                companions = allCompanions,
                                activeAgentId = activeAgentId,
                                onSelectAgent = { nextId ->
                                    activeAgentId = nextId
                                    if (nextId != primaryCompanionId && agentSub.primaryOnly) agentSubName = AgentSub.CHAT.name
                                    refreshAgentQuiet(nextId)
                                },
                                onStep = { delta ->
                                    val idx = allCompanions.indexOfFirst { it.id == activeAgentId }.coerceAtLeast(0)
                                    val next = allCompanions[(idx + delta + allCompanions.size) % allCompanions.size]
                                    activeAgentId = next.id
                                    if (next.id != primaryCompanionId && agentSub.primaryOnly) agentSubName = AgentSub.CHAT.name
                                    refreshAgentQuiet(next.id)
                                },
                            )
                            Text(
                                text = agentSub.label,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = InkColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Column {
                            Text(topTitle, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (activeTab == HubTab.MORE && moreSub == MoreSub.FLUXDOWN && fluxdownUrl.isNotBlank()) {
                                val parsed = runCatching { Uri.parse(fluxdownUrl) }.getOrNull()
                                val hostLabel = buildString {
                                    val h = parsed?.host.orEmpty()
                                    if (h.isNotBlank()) {
                                        append(h)
                                        val p = parsed?.port ?: -1
                                        if (p > 0) append(":$p")
                                    } else {
                                        append(fluxdownUrl)
                                    }
                                }
                                Text("自定义地址 · $hostLabel", fontSize = 11.sp, color = MutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            } else {
                                val sync = prefs.lastSyncLabel()
                                if (sync.isNotBlank() && prefs.hasCredentials()) {
                                    val netTag = if (prefs.activeBaseUrl.contains("100.")) "Tailscale" else "局域网"
                                    Text("$netTag · 同步 $sync", fontSize = 11.sp, color = MutedColor)
                                }
                            }
                        }
                    }
                },
                actions = {
                    if (prefs.hasCredentials() && !showCompactTaskDetail) {
                        IconButton(onClick = { showQrScanner = true }) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = "扫码登录电脑端", tint = InkColor)
                        }
                    }
                    if (activeTab == HubTab.AGENT) {
                        IconButton(onClick = { showAgentDrawer = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "管理与总览", tint = InkColor)
                        }
                    }
                    val reloadCustomFluxdown = activeTab == HubTab.MORE && moreSub == MoreSub.FLUXDOWN && fluxdownUrl.isNotBlank()
                    val directWebRefresh = reloadCustomFluxdown || inHealthWebTab
                    IconButton(
                        onClick = {
                            when {
                                reloadCustomFluxdown -> webReloadTick += 1
                                inHealthWebTab -> healthWebController.softRefreshOrReload()
                                else -> refreshAll()
                            }
                        },
                        enabled = directWebRefresh || !loading,
                    ) {
                        if (loading && !directWebRefresh) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NavyAccent)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = InkColor)
                        }
                    }
                },
            )
            }
        },
        bottomBar = {
            if (!isExpanded && !showCompactTaskDetail && !(inNativeChatTab && imeVisible)) {
                NavigationBar(containerColor = CardBg, tonalElevation = 0.dp) {
                    val navColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = NavyAccent,
                        selectedTextColor = NavyAccent,
                        indicatorColor = NavySoft,
                        unselectedIconColor = MutedColor,
                        unselectedTextColor = MutedColor,
                    )
                    HubTab.entries.forEach { tab ->
                        val tabLabel = if (tab == HubTab.AGENT) activeCompanionName.ifBlank { tab.label } else tab.label
                        NavigationBarItem(
                            selected = activeTab == tab,
                            onClick = {
                                if (tab == HubTab.MORE && activeTab == HubTab.MORE) {
                                    moreSubName = MoreSub.MENU.name
                                } else if (tab == HubTab.AGENT && activeTab == HubTab.AGENT && agentSub != AgentSub.CHAT) {
                                    agentSubName = AgentSub.CHAT.name
                                }
                                activeTabName = tab.name
                                when (tab) {
                                    HubTab.WORKBENCH -> refreshHubQuiet()
                                    HubTab.AGENT -> refreshAgentQuiet(activeAgentId)
                                    HubTab.ARCH -> { refreshArchQuiet(); refreshAgentQuiet(primaryCompanionId) }
                                    HubTab.MORE -> refreshHcStatusQuiet()
                                    else -> Unit
                                }
                            },
                            icon = {
                                val badgeNum = when (tab) {
                                    HubTab.WORKBENCH -> pendingBadge
                                    HubTab.AGENT -> agentBadgeCounts.total
                                    HubTab.ARCH -> blockerBadge
                                    else -> 0
                                }
                                val badgeColor = if (tab == HubTab.AGENT && agentBadgeCounts.pendingCards == 0) {
                                    NavyAccent
                                } else {
                                    VermilionMark
                                }
                                if (badgeNum > 0) {
                                    BadgedBox(badge = { Badge(containerColor = badgeColor) { Text("$badgeNum") } }) {
                                        Icon(tab.icon, contentDescription = tabLabel)
                                    }
                                } else {
                                    Icon(tab.icon, contentDescription = tabLabel)
                                }
                            },
                            label = { Text(tabLabel, fontSize = 11.sp, maxLines = 1, softWrap = false) },
                            colors = navColors,
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (!isExpanded && prefs.hasCredentials() &&
                activeTab == HubTab.WORKBENCH && wbSub == WorkbenchSub.NATIVE && !showCompactTaskDetail
            ) {
                FloatingActionButton(
                    onClick = { showQuickAdd = true },
                    containerColor = NavyAccent,
                    contentColor = OnAccentColor,
                ) {
                    Icon(Icons.Default.Add, contentDescription = "快速记入")
                }
            }
        },
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        ) {
            if (isExpanded) {
                NavigationRail(
                    containerColor = CardBg,
                    header = {
                        if (prefs.hasCredentials()) {
                            FloatingActionButton(
                                onClick = { showQuickAdd = true },
                                containerColor = NavyAccent,
                                contentColor = OnAccentColor,
                                modifier = Modifier.padding(vertical = 8.dp).size(46.dp),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "快速记入")
                            }
                        }
                    },
                ) {
                    val railColors = NavigationRailItemDefaults.colors(
                        selectedIconColor = NavyAccent,
                        selectedTextColor = NavyAccent,
                        indicatorColor = NavySoft,
                        unselectedIconColor = MutedColor,
                        unselectedTextColor = MutedColor,
                    )
                    HubTab.entries.forEach { tab ->
                        val tabLabel = if (tab == HubTab.AGENT) activeCompanionName.ifBlank { tab.label } else tab.label
                        NavigationRailItem(
                            selected = activeTab == tab,
                            onClick = {
                                if (tab == HubTab.MORE && activeTab == HubTab.MORE) {
                                    moreSubName = MoreSub.MENU.name
                                } else if (tab == HubTab.AGENT && activeTab == HubTab.AGENT && agentSub != AgentSub.CHAT) {
                                    agentSubName = AgentSub.CHAT.name
                                }
                                activeTabName = tab.name
                                when (tab) {
                                    HubTab.WORKBENCH -> refreshHubQuiet()
                                    HubTab.AGENT -> refreshAgentQuiet(activeAgentId)
                                    HubTab.ARCH -> { refreshArchQuiet(); refreshAgentQuiet(primaryCompanionId) }
                                    HubTab.MORE -> refreshHcStatusQuiet()
                                    else -> Unit
                                }
                            },
                            icon = {
                                val badgeNum = when (tab) {
                                    HubTab.WORKBENCH -> pendingBadge
                                    HubTab.AGENT -> agentBadgeCounts.total
                                    HubTab.ARCH -> blockerBadge
                                    else -> 0
                                }
                                val badgeColor = if (tab == HubTab.AGENT && agentBadgeCounts.pendingCards == 0) {
                                    NavyAccent
                                } else {
                                    VermilionMark
                                }
                                if (badgeNum > 0) {
                                    BadgedBox(badge = { Badge(containerColor = badgeColor) { Text("$badgeNum") } }) {
                                        Icon(tab.icon, contentDescription = tabLabel)
                                    }
                                } else {
                                    Icon(tab.icon, contentDescription = tabLabel)
                                }
                            },
                            label = { Text(tabLabel, fontSize = 11.sp, maxLines = 1, softWrap = false) },
                            colors = railColors,
                        )
                    }
                }
                VerticalDivider(thickness = 1.dp, color = LineColor)
            }

            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // Keep NativeChatScreen composed once visited so switching tabs never tears down SSE or loses scroll/draft state
                if (prefs.hasCredentials() && (chatKeepAliveMounted || inNativeChatTab)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(if (inNativeChatTab) 2f else 0f)
                            .graphicsLayer { alpha = if (inNativeChatTab) 1f else 0f },
                    ) {
                        NativeChatScreen(
                            activeAgentId = activeAgentId,
                            companions = allCompanions,
                            prefs = prefs,
                            gateway = client,
                            isExpanded = isExpanded,
                            showBackButton = false,
                            applySystemBarPadding = false,
                            isVisible = inNativeChatTab,
                            onSwitchAgent = { nextId ->
                                activeAgentId = nextId
                                refreshAgentQuiet(nextId)
                            },
                            onBack = { agentSubName = AgentSub.OVERVIEW.name },
                            onOpenManageDrawer = { showAgentDrawer = true },
                            onOpenVault = { reqId ->
                                vaultRequestId = reqId
                                agentSubName = AgentSub.VAULT.name
                            },
                            onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } },
                            onOpenManageTab = { tabId ->
                                if (tabId == "network") {
                                    activeTabName = HubTab.PROXY.name
                                } else {
                                    val matched = AgentSub.entries.firstOrNull { it.manageTab == tabId }
                                    agentSubName = (matched ?: AgentSub.MODELS).name
                                }
                            },
                            onQuickAdd = {
                                context.startActivity(
                                    Intent(context, com.jason.homehub.ui.QuickAddActivity::class.java),
                                )
                            },
                            onOpenLink = { url -> openSmartUrl(url, preferDeepLink = true, fallbackTitle = "站内链接") },
                        )
                    }
                }

                // Keep Health WebView mounted once visited so switching tabs / sub-pages never cold-reloads all Health APIs or resets map/member state
                if (prefs.hasCredentials() && (healthKeepAliveMounted || inHealthWebTab)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(if (inHealthWebTab) 2f else 0f)
                            .graphicsLayer { alpha = if (inHealthWebTab) 1f else 0f },
                    ) {
                        Surface(color = PaperBg, modifier = Modifier.fillMaxSize()) {
                            HubWebPane(
                                path = "/app/health/",
                                prefs = prefs,
                                client = client,
                                reloadSignal = healthReloadTick,
                                isVisible = inHealthWebTab,
                                controller = healthWebController,
                                onRequestFileChooser = onRequestFileChooser,
                                onCrossAppNavigate = ::handleCrossAppPath,
                            )
                        }
                    }
                }

                if (!inNativeChatTab && !inHealthWebTab) {
                Surface(color = PaperBg, modifier = Modifier.fillMaxSize().zIndex(1f)) {
                if (!prefs.hasCredentials() && activeTab != HubTab.MORE) {
                    SetupBanner(
                        onOpenSettings = { showSettings = true },
                        onOpenGm = {
                            activeTabName = HubTab.MORE.name
                            moreSubName = MoreSub.ADMIN.name
                        },
                    )
                } else {
                    tabStateHolder.SaveableStateProvider(activeTab.key) {
                    when (activeTab) {
                        HubTab.WORKBENCH -> {
                            if (showCompactTaskDetail) {
                                HubWebPane(
                                    path = "/app/workbench/task/${Uri.encode(openedTaskId.orEmpty())}",
                                    prefs = prefs,
                                    client = client,
                                    reloadSignal = webReloadTick,
                                    hideWorkbenchMast = true,
                                    onCrossAppNavigate = ::handleCrossAppPath,
                                    onMutated = { refreshHubQuiet() },
                                )
                            } else {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(PaperBg)
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        WorkbenchSub.entries.forEach { sub ->
                                            FilterChip(
                                                selected = wbSub == sub,
                                                onClick = { wbSubName = sub.name },
                                                label = { Text(sub.label, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                                            )
                                        }
                                    }
                                    HorizontalDivider(thickness = 1.dp, color = LineColor)

                                    val wbWebPath = wbSub.webPath
                                    if (wbWebPath != null) {
                                        HubWebPane(
                                            path = wbWebPath,
                                            prefs = prefs,
                                            client = client,
                                            reloadSignal = webReloadTick,
                                            hideWorkbenchMast = true,
                                            onCrossAppNavigate = ::handleCrossAppPath,
                                            onMutated = { refreshHubQuiet() },
                                            modifier = Modifier.weight(1f),
                                        )
                                    } else {
                                        val nativeBody: @Composable (Modifier) -> Unit = { mod ->
                                            WorkbenchNativePane(
                                                snapshot = hubSnap,
                                                refreshing = loading,
                                                busyIds = busyHubIds,
                                                errorMsg = hubError,
                                                selectedTaskId = if (isExpanded) splitTaskId else null,
                                                onRefresh = { refreshAll() },
                                                onRefreshQuiet = { refreshHubQuiet() },
                                                onOpenTask = { tid -> openedTaskId = tid },
                                                onConfirmDeliverable = { dlv ->
                                                    runHubAction("已签收并结案：${dlv.displayTitle}", busyKey = "dlv:${dlv.id}") {
                                                        client.performAction("confirm_deliverable_close", deliverableId = dlv.id)
                                                    }
                                                },
                                                onRejectDeliverable = { dlv, why ->
                                                    runHubAction("已打回返工：${dlv.displayTitle}", busyKey = "dlv:${dlv.id}") {
                                                        client.performAction("reject_deliverable", deliverableId = dlv.id, reason = why)
                                                    }
                                                },
                                                onSupersedeTask = { tid, why ->
                                                    runHubAction("已归档关闭（未拉起 Agent）", busyKey = "task:$tid") {
                                                        client.performAction("supersede_task", taskId = tid, reason = why)
                                                    }
                                                },
                                                onMergeTask = { tid, targetId, why ->
                                                    runHubAction("已合流并关闭本单", busyKey = "task:$tid") {
                                                        client.performAction("merge_tasks", taskId = tid, targetTaskId = targetId, reason = why)
                                                    }
                                                },
                                                onBulkDeliverables = { ids, mode ->
                                                    runHubAction("批量操作已完成", busyKey = "bulk") {
                                                        client.performAction("bulk_deliverables", deliverableIds = ids, bulkMode = mode)
                                                    }
                                                },
                                                onRequestTriage = {
                                                    runHubAction("已拉起 AI 体检 Agent，每 5 秒自动刷新查看建议", busyKey = "triage") {
                                                        client.performAction("request_triage")
                                                    }
                                                },
                                                onDismissTriage = { rid ->
                                                    runHubAction("已关闭体检报告", busyKey = "triage") {
                                                        client.performAction("dismiss_triage", reportId = rid)
                                                    }
                                                },
                                                onApplyTriage = { rid, ids ->
                                                    runHubAction("已执行勾选体检建议", busyKey = "triage") {
                                                        client.performAction("apply_triage_batch", reportId = rid, deliverableIds = ids)
                                                    }
                                                },
                                                onDecideApproval = { apr, ok ->
                                                    runHubAction(if (ok) "已批准执行" else "已驳回", busyKey = "apr:${apr.id}") {
                                                        client.performAction("decide_approval", approvalId = apr.id, approve = ok)
                                                    }
                                                },
                                                onReplyHumanAction = { hum, text ->
                                                    runHubAction("已提交老板批示", busyKey = "hum:${hum.id}") {
                                                        client.performAction("respond_human_action", humanActionId = hum.id, approve = true, answer = text)
                                                    }
                                                },
                                                onTaskAction = { act, tid, okMsg ->
                                                    val key = if (act == "clear_now") "clear_now" else "task:$tid"
                                                    runHubAction(okMsg, busyKey = key) {
                                                        client.performAction(act, taskId = tid)
                                                    }
                                                },
                                                onDismissUnknownBulk = {
                                                    runHubAction("已归档清理历史待核对记录", busyKey = "unknown_bulk") {
                                                        client.performAction("dismiss_unknown_bulk")
                                                    }
                                                },
                                                onOpenUrl = { url ->
                                                    openSmartUrl(url, preferDeepLink = false, fallbackTitle = "交付产物预览")
                                                },
                                                agentCards = agentLiveSnap.cards,
                                                showNotifPromptBanner = showNotifBanner,
                                                onRequestNotifPermission = onRequestNotifPermission,
                                                onDismissNotifBanner = {
                                                    prefs.notifBannerDismissed = true
                                                    notifBannerDismissed = true
                                                },
                                                onOpenAgentCard = { _ ->
                                                    activeTabName = HubTab.AGENT.name
                                                    activeAgentId = primaryCompanionId
                                                    agentSubName = AgentSub.CHAT.name
                                                    refreshAgentQuiet(primaryCompanionId)
                                                },
                                                modifier = mod,
                                            )
                                        }

                                        if (isExpanded) {
                                            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                                nativeBody(Modifier.weight(0.46f))
                                                VerticalDivider(thickness = 1.dp, color = LineColor)
                                                Box(modifier = Modifier.weight(0.54f).fillMaxHeight()) {
                                                    if (splitTaskId != null) {
                                                        HubWebPane(
                                                            path = "/app/workbench/task/${Uri.encode(splitTaskId)}",
                                                            prefs = prefs,
                                                            client = client,
                                                            reloadSignal = webReloadTick,
                                                            compactWorkbenchDetail = true,
                                                            onCrossAppNavigate = ::handleCrossAppPath,
                                                            onMutated = { refreshHubQuiet() },
                                                        )
                                                    } else {
                                                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                                            Text("点左侧任意待验收单或任务，右侧直出完整详情。", color = MutedColor, fontSize = 13.sp)
                                                        }
                                                    }
                                                }
                                            }
                                        } else {
                                            nativeBody(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }

                        HubTab.AGENT -> when (agentSub) {
                            AgentSub.CHAT -> Box(Modifier.fillMaxSize())
                            AgentSub.OVERVIEW -> AgentOverviewPane(
                                activeAgentId = activeAgentId,
                                overview = agentOverview,
                                geminiLedgers = geminiLedgers,
                                loading = loading,
                                error = agentError,
                                isWide = isExpanded,
                                onRefresh = { refreshAll() },
                                onOpenChat = { agentSubName = AgentSub.CHAT.name },
                                onOpenManageTab = { tabId ->
                                    if (tabId == "network") {
                                        activeTabName = HubTab.PROXY.name
                                    } else {
                                        val matched = AgentSub.entries.firstOrNull { it.manageTab == tabId }
                                        agentSubName = (matched ?: AgentSub.MODELS).name
                                    }
                                },
                                onOpenHealth = {
                                    activeTabName = HubTab.MORE.name
                                    moreSubName = MoreSub.HEALTH.name
                                },
                                onOpenArchitecture = {
                                    activeTabName = HubTab.ARCH.name
                                    refreshArchQuiet()
                                },
                            )
                            else -> {
                                val reqSuffix = if (agentSub == AgentSub.VAULT && !vaultRequestId.isNullOrBlank()) {
                                    "&request=${Uri.encode(vaultRequestId)}"
                                } else ""
                                HubWebPane(
                                    path = "/app/piweb/manage?embed=1&tab=${agentSub.manageTab ?: "models"}&agent=$activeAgentId$reqSuffix",
                                    prefs = prefs,
                                    client = client,
                                    reloadSignal = webReloadTick,
                                    onRequestFileChooser = onRequestFileChooser,
                                    onCrossAppNavigate = ::handleCrossAppPath,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }

                        HubTab.PROXY -> ProxyHubScreen(
                            prefs = prefs,
                            client = client,
                            currentMode = proxyMode,
                            switchingMode = loading,
                            reloadSignal = webReloadTick,
                            onSelectMode = { next ->
                                scope.launch {
                                    loading = true
                                    client.switchProxyMode(next)
                                        .onSuccess {
                                            proxyMode = it
                                            HubWidgetCoordinator.renderAllFromCache(context)
                                            snackbar.showSnackbar("代理已切换为：${proxyModeZh(it)}")
                                        }
                                        .onFailure { snackbar.showSnackbar(it.message ?: "切换失败") }
                                    loading = false
                                }
                            },
                            onModeSynced = { syncedMode ->
                                if (syncedMode.isNotBlank()) proxyMode = syncedMode
                            },
                            onNotify = { msg ->
                                scope.launch { snackbar.showSnackbar(msg) }
                            },
                        )

                        HubTab.ARCH -> ArchitectureScreen(
                            arch = archSnap,
                            agentOverview = agentOverview,
                            prefs = prefs,
                            client = client,
                            reloadSignal = webReloadTick,
                            diagAckAtMs = diagAckAtMs,
                            busy = loading,
                            errorMsg = archError,
                            onRefresh = { refreshAll() },
                            onOpenTask = { tid ->
                                activeTabName = HubTab.WORKBENCH.name
                                wbSubName = WorkbenchSub.NATIVE.name
                                openedTaskId = tid
                            },
                            onDismissBlocker = { blocker ->
                                scope.launch {
                                    loading = true
                                    client.performAction("dismiss_blocker", taskId = blocker.taskId, wakeId = blocker.wakeId)
                                        .onSuccess { (msg, snap) ->
                                            hubSnap = snap
                                            refreshArchQuiet()
                                            snackbar.showSnackbar(msg.ifBlank { "已忽略该卡点" })
                                        }
                                        .onFailure { snackbar.showSnackbar(it.message ?: "处理失败") }
                                    loading = false
                                }
                            },
                            onDismissAllBlockers = {
                                scope.launch {
                                    loading = true
                                    client.performAction("dismiss_all_blockers")
                                        .onSuccess { (msg, snap) ->
                                            hubSnap = snap
                                            refreshArchQuiet()
                                            snackbar.showSnackbar(msg.ifBlank { "已清空全部卡点" })
                                        }
                                        .onFailure { snackbar.showSnackbar(it.message ?: "清空失败") }
                                    loading = false
                                }
                            },
                            onAckDiagAlerts = {
                                val now = System.currentTimeMillis()
                                prefs.diagAckAtMs = now
                                diagAckAtMs = now
                                scope.launch { snackbar.showSnackbar("已将当前工具报错标为已阅") }
                            },
                            onOpenAgentDiagnostics = {
                                activeTabName = HubTab.AGENT.name
                                activeAgentId = primaryCompanionId
                                agentSubName = AgentSub.DIAGNOSTICS.name
                            },
                            onOpenDesktopViewer = { title, pathOrUrl ->
                                desktopViewerTarget = title to pathOrUrl
                            },
                            onStopErrand = { errandId ->
                                scope.launch {
                                    loading = true
                                    client.stopActiveErrand(errandId, primaryCompanionId)
                                        .onSuccess { msg ->
                                            refreshArchQuiet()
                                            snackbar.showSnackbar(msg)
                                        }
                                        .onFailure { snackbar.showSnackbar(it.message ?: "停止差事失败") }
                                    loading = false
                                }
                            },
                            onOpenVault = {
                                vaultRequestId = null
                                activeTabName = HubTab.AGENT.name
                                activeAgentId = primaryCompanionId
                                agentSubName = AgentSub.VAULT.name
                            },
                            onOpenCompanionChat = { agentId ->
                                activeTabName = HubTab.AGENT.name
                                activeAgentId = agentId
                                agentSubName = AgentSub.CHAT.name
                                refreshAgentQuiet(agentId)
                            },
                            onOpenReviewQueue = {
                                activeTabName = HubTab.WORKBENCH.name
                                wbSubName = WorkbenchSub.NATIVE.name
                                openedTaskId = null
                                refreshHubQuiet()
                            },
                            onOpenAgentAudit = {
                                activeTabName = HubTab.AGENT.name
                                activeAgentId = primaryCompanionId
                                agentSubName = AgentSub.AUDIT.name
                            },
                            onCrossAppNavigate = ::handleCrossAppPath,
                        )

                        HubTab.MORE -> when (moreSub) {
                            MoreSub.ATLAS -> HubWebPane(
                                path = "/app/atlas-me/",
                                prefs = prefs,
                                client = client,
                                reloadSignal = webReloadTick,
                                onCrossAppNavigate = ::handleCrossAppPath,
                            )
                            MoreSub.OW -> HubWebPane(
                                path = "/ow/agent/",
                                prefs = prefs,
                                client = client,
                                reloadSignal = webReloadTick,
                                onCrossAppNavigate = ::handleCrossAppPath,
                            )
                            MoreSub.HEALTH -> HubWebPane(
                                path = "/app/health/",
                                prefs = prefs,
                                client = client,
                                reloadSignal = webReloadTick,
                                onRequestFileChooser = onRequestFileChooser,
                                onCrossAppNavigate = ::handleCrossAppPath,
                            )
                            MoreSub.FLUXDOWN -> HubWebPane(
                                path = HubPrefs.DEFAULT_FLUXDOWN_PATH,
                                overrideUrl = fluxdownUrl,
                                prefs = prefs,
                                client = client,
                                reloadSignal = webReloadTick,
                                onRequestFileChooser = onRequestFileChooser,
                                onCrossAppNavigate = ::handleCrossAppPath,
                            )
                            MoreSub.ADMIN -> GmConsolePane(prefs = prefs, onBack = { moreSubName = MoreSub.MENU.name })
                            MoreSub.MENU -> MoreHubScreen(
                                hasCredentials = prefs.hasCredentials(),
                                hcStatus = hcStatus,
                                hcSyncing = hcSyncing,
                                hcLastSyncLabel = hcLastSyncLabel,
                                hcLastSyncStatus = hcLastSyncStatus,
                                hcTotalWritten = hcTotalWritten,
                                onRequestHcPermissions = onRequestHcPermissions,
                                onSyncHcNow = ::syncHealthConnectNow,
                                onOpenHcInstall = onOpenHcInstall,
                                bandSnap = bandSnap,
                                bandBridgeEnabled = bandBridgeEnabled,
                                bandNotifEnabled = bandNotifEnabled,
                                bandMac = bandMac,
                                bandHasAuthKey = bandHasAuthKey,
                                onToggleBandBridge = ::toggleBandBridge,
                                onRunBandProbe = ::runBandProbeNow,
                                onSyncBandNow = {
                                    val ok = BandBridgeService.triggerRawBinSync(context)
                                    if (!ok) {
                                        scope.launch { snackbar.showSnackbar("手环未连接，请先开启蓝牙桥") }
                                    }
                                },
                                onOpenBandConfig = ::openBandConfigDialog,
                                sportsSnap = sportsSnap,
                                onPickSportsFiles = {
                                    onPickSportsFiles { uris ->
                                        scope.launch {
                                            val res = SportsTrackSyncManager.importUris(
                                                context = context,
                                                prefs = prefs,
                                                client = client,
                                                uris = uris,
                                                triggerHealthConnect = true,
                                            )
                                            refreshHcStatusQuiet()
                                            snackbar.showSnackbar(res.message)
                                        }
                                    }
                                },
                                onBindSportsFolder = {
                                    onPickSportsFolder { treeUri ->
                                        val label = SportsTrackSyncManager.bindExportFolder(context, prefs, treeUri)
                                        scope.launch {
                                            snackbar.showSnackbar("已绑定导出目录：$label，正在扫描合拢…")
                                            val res = SportsTrackSyncManager.syncExportFolder(
                                                context = context,
                                                prefs = prefs,
                                                client = client,
                                                triggerHealthConnect = true,
                                            )
                                            refreshHcStatusQuiet()
                                            snackbar.showSnackbar(res.message)
                                        }
                                    }
                                },
                                onSyncSportsFolderNow = {
                                    scope.launch {
                                        val res = SportsTrackSyncManager.syncExportFolder(
                                            context = context,
                                            prefs = prefs,
                                            client = client,
                                            triggerHealthConnect = true,
                                        )
                                        refreshHcStatusQuiet()
                                        snackbar.showSnackbar(res.message)
                                    }
                                },
                                onOpenAtlas = { moreSubName = MoreSub.ATLAS.name },
                                onOpenOw = { moreSubName = MoreSub.OW.name },
                                onOpenHealth = { moreSubName = MoreSub.HEALTH.name },
                                onOpenQrScanner = { showQrScanner = true },
                                fluxdownUrl = fluxdownUrl,
                                onOpenFluxdown = { moreSubName = MoreSub.FLUXDOWN.name },
                                onOpenGm = { moreSubName = MoreSub.ADMIN.name },
                                notifGranted = notifGranted,
                                urgentNotifEnabled = urgentNotifEnabled,
                                onToggleUrgentNotif = { enabled ->
                                    prefs.urgentNotifEnabled = enabled
                                    urgentNotifEnabled = enabled
                                    if (!enabled) {
                                        HubDecisionNotifier.cancelAll(context, prefs)
                                        scope.launch { snackbar.showSnackbar("已关闭紧急待拍板系统通知") }
                                    } else {
                                        if (!notifGranted) {
                                            onRequestNotifPermission()
                                        } else {
                                            HubDecisionNotifier.reconcile(context, prefs, hubSnap, agentLiveSnap.cards)
                                            scope.launch { snackbar.showSnackbar("已开启紧急待拍板系统通知") }
                                        }
                                    }
                                },
                                onOpenNotifSettings = onRequestNotifPermission,
                                themeMode = themeMode,
                                onChangeThemeMode = onChangeThemeMode,
                                onOpenWidgets = { showWidgetPinDialog = true },
                                onOpenSettings = { showSettings = true },
                            )
                        }
                    }
                    }
                }
                }
                }
            }
        }
        }

        // Desktop viewer overlay sits above fullscreen chat / main shell without unmounting chat or killing SSE
        if (activeDesktopOverlay != null) {
            val (dtTitle, dtTarget) = activeDesktopOverlay
            val isGatewayRel = dtTarget.startsWith("/")
            val isVncViewer = dtTarget.startsWith("/app/desktop") || dtTarget.contains("vnc.html", ignoreCase = true)
            BackHandler { desktopViewerTarget = null }
            Surface(color = PaperBg, modifier = Modifier.fillMaxSize()) {
                if (isVncViewer) {
                    DesktopVncSheet(
                        title = dtTitle,
                        path = if (isGatewayRel) dtTarget else "/",
                        overrideUrl = if (isGatewayRel) "" else dtTarget,
                        prefs = prefs,
                        client = client,
                        reloadSignal = webReloadTick,
                        onClose = { desktopViewerTarget = null },
                        onRequestFileChooser = onRequestFileChooser,
                        onCrossAppNavigate = ::handleCrossAppPath,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Scaffold(
                        containerColor = PaperBg,
                        topBar = {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(containerColor = PaperBg, titleContentColor = InkColor),
                                navigationIcon = {
                                    IconButton(onClick = { desktopViewerTarget = null }) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "关闭画面", tint = InkColor)
                                    }
                                },
                                title = {
                                    Text(dtTitle, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                actions = {
                                    IconButton(onClick = { webReloadTick += 1 }) {
                                        Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = InkColor)
                                    }
                                },
                            )
                        },
                    ) { pad ->
                        HubWebPane(
                            path = if (isGatewayRel) dtTarget else "/",
                            overrideUrl = if (isGatewayRel) "" else dtTarget,
                            prefs = prefs,
                            client = client,
                            reloadSignal = webReloadTick,
                            enableZoom = true,
                            onRequestFileChooser = onRequestFileChooser,
                            onCrossAppNavigate = ::handleCrossAppPath,
                            modifier = Modifier.fillMaxSize().padding(pad).imePadding(),
                        )
                    }
                }
            }
        }
        if (showQrScanner) {
            QrScannerOverlay(
                hasCameraPermission = cameraGranted,
                onRequestCameraPermission = onRequestCameraPermission,
                onOpenAppSettings = onOpenAppSettings,
                onCodeScanned = { code ->
                    showQrScanner = false
                    pendingQrLoginCode = code
                },
                onClose = { showQrScanner = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    if (!pendingQrLoginCode.isNullOrBlank()) {
        val targetCode = pendingQrLoginCode!!
        QrLoginConfirmDialog(
            code = targetCode,
            client = client,
            onDismiss = { pendingQrLoginCode = null },
            onRescan = {
                pendingQrLoginCode = null
                showQrScanner = true
            },
            onFinished = { msg ->
                scope.launch { snackbar.showSnackbar(msg) }
            },
        )
    }

    if (showQuickAdd) {
        QuickAddModal(
            busy = loading,
            onDismiss = { showQuickAdd = false },
            onSubmit = { title, priority, focusNow ->
                scope.launch {
                    loading = true
                    client.quickAdd(title = title, focusNow = focusNow, priority = priority)
                        .onSuccess {
                            hubSnap = it
                            showQuickAdd = false
                            HubWidgetCoordinator.renderAllFromCache(context)
                            snackbar.showSnackbar(if (focusNow) "已记入并锁定 NOW" else "已记入待办")
                        }
                        .onFailure { snackbar.showSnackbar(it.message ?: "记入失败") }
                    loading = false
                }
            },
        )
    }

    if (showAgentDrawer) {
        val drawerSubs = AGENT_DRAWER_SUBS.filter { !it.primaryOnly || activeAgentId == primaryCompanionId }
        ModalBottomSheet(
            onDismissRequest = { showAgentDrawer = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = CardBg,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "$activeCompanionName · 管理与总览",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkColor,
                        )
                        Text(
                            text = "进入任意子页后按系统返回即可回到对话",
                            fontSize = 11.5.sp,
                            color = MutedColor,
                        )
                    }
                    if (agentSub != AgentSub.CHAT) {
                        TextButton(
                            onClick = {
                                showAgentDrawer = false
                                agentSubName = AgentSub.CHAT.name
                            },
                        ) {
                            Text("回对话", color = NavyAccent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                HorizontalDivider(color = LineColor)
                drawerSubs.forEach { sub ->
                    val selected = agentSub == sub
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) NavySoft else SoftPanelBg,
                        border = BorderStroke(1.dp, if (selected) NavyAccent.copy(alpha = 0.45f) else LineColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                if (sub != AgentSub.VAULT) vaultRequestId = null
                                agentSubName = sub.name
                                showAgentDrawer = false
                                if (sub == AgentSub.OVERVIEW) refreshAgentQuiet(activeAgentId)
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = sub.label,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) NavyAccent else InkColor,
                                )
                                if (sub.subtitle.isNotBlank()) {
                                    Text(
                                        text = sub.subtitle,
                                        fontSize = 11.5.sp,
                                        color = MutedColor,
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = if (selected) NavyAccent else MutedColor,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        HubSettingsDialog(
            prefs = prefs,
            client = client,
            themeMode = themeMode,
            onChangeThemeMode = onChangeThemeMode,
            onDismiss = { showSettings = false },
            onAuxSaved = { fluxdownUrl = prefs.fluxdownUrl },
            onConnected = { snap ->
                hubSnap = snap
                fluxdownUrl = prefs.fluxdownUrl
                showSettings = false
                healthReloadTick += 1
                refreshAll()
            },
        )
    }

    if (showWidgetPinDialog) {
        HubWidgetPinDialog(
            onDismiss = { showWidgetPinDialog = false },
            onMessage = { msg -> scope.launch { snackbar.showSnackbar(msg) } },
        )
    }

    if (showBandConfig) {
        BandBridgeConfigDialog(
            prefs = prefs,
            bondedDevices = bondedBtDevices,
            cdmAssociated = bandSnap.cdmAssociated,
            notifListenerAuthorized = bandSnap.notifListenerAuthorized,
            locationAuthorized = bandSnap.locationAuthorized,
            connected = bandSnap.connected,
            onRequestCdmAssociate = { targetMac ->
                onEnsureBluetoothPermissions {
                    onLaunchCdmAssociation(targetMac) { _, msg ->
                        scope.launch { snackbar.showSnackbar(msg) }
                    }
                }
            },
            onRequestLocationPermission = onRequestLocationPermission,
            onOpenNotificationAccess = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            },
            onSendTestNotification = {
                val ok = BandBridgeService.sendTestNotification()
                scope.launch {
                    snackbar.showSnackbar(if (ok) "已向手环发送测试通知，请看腕上弹窗" else "手环尚未连接")
                }
            },
            onDismiss = { showBandConfig = false },
            onSaved = { savedMac, _, notifOn ->
                bandMac = savedMac
                bandHasAuthKey = true
                bandNotifEnabled = notifOn
                showBandConfig = false
                BandBridgeController.hydrateFromPrefs(context, prefs)
                scope.launch { snackbar.showSnackbar("已保存手环配置（$savedMac）") }
            },
        )
    }
}

@Composable
private fun MoreHubScreen(
    hasCredentials: Boolean,
    hcStatus: HealthConnectStatus,
    hcSyncing: Boolean,
    hcLastSyncLabel: String,
    hcLastSyncStatus: String,
    hcTotalWritten: Long,
    onRequestHcPermissions: () -> Unit,
    onSyncHcNow: () -> Unit,
    onOpenHcInstall: () -> Unit,
    bandSnap: com.jason.homehub.band.BandBridgeSnapshot,
    bandBridgeEnabled: Boolean,
    bandNotifEnabled: Boolean,
    bandMac: String,
    bandHasAuthKey: Boolean,
    onToggleBandBridge: (Boolean) -> Unit,
    onRunBandProbe: () -> Unit,
    onSyncBandNow: () -> Unit,
    onOpenBandConfig: () -> Unit,
    sportsSnap: SportsTrackSyncSnapshot,
    onPickSportsFiles: () -> Unit,
    onBindSportsFolder: () -> Unit,
    onSyncSportsFolderNow: () -> Unit,
    onOpenAtlas: () -> Unit,
    onOpenOw: () -> Unit,
    onOpenHealth: () -> Unit,
    onOpenQrScanner: () -> Unit,
    fluxdownUrl: String,
    onOpenFluxdown: () -> Unit,
    onOpenGm: () -> Unit,
    notifGranted: Boolean,
    urgentNotifEnabled: Boolean,
    onToggleUrgentNotif: (Boolean) -> Unit,
    onOpenNotifSettings: () -> Unit,
    themeMode: HubThemeMode,
    onChangeThemeMode: (HubThemeMode) -> Unit,
    onOpenWidgets: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("核心扩展模块", fontSize = 12.sp, color = MutedColor, fontWeight = FontWeight.Medium)

        MoreEntryCard(
            icon = Icons.Default.Hub,
            title = "记忆图谱",
            subtitle = "MR-Mem 长期记忆关系图谱与时间轴浏览",
            enabled = hasCredentials,
            onClick = onOpenAtlas,
        )

        MoreEntryCard(
            icon = Icons.Default.Visibility,
            title = "MR 观察窗（OW）",
            subtitle = "心智运行时状态、瞬时轨迹与记忆脉络",
            enabled = hasCredentials,
            onClick = onOpenOw,
        )

        MoreEntryCard(
            icon = Icons.Default.Favorite,
            title = "健康检视台",
            subtitle = "生理深潜、专业运动轨迹、饮食代谢与家庭药箱",
            enabled = hasCredentials,
            onClick = onOpenHealth,
        )

        MoreEntryCard(
            icon = Icons.Default.Download,
            title = "下载管理（FluxDown）",
            subtitle = if (fluxdownUrl.isNotBlank()) "自定义覆盖：$fluxdownUrl" else "NAS 下载任务、BT/磁力与队列管理（默认经统一网关）",
            enabled = hasCredentials || fluxdownUrl.isNotBlank(),
            onClick = onOpenFluxdown,
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = LineColor)
        Text("外置工具与连接", fontSize = 12.sp, color = MutedColor, fontWeight = FontWeight.Medium)

        MoreEntryCard(
            icon = Icons.Default.QrCodeScanner,
            title = "扫码登录电脑端",
            subtitle = "扫描电脑浏览器 :8780 登录二维码，核对 6 位码后一键授权（30 天免输令牌）",
            enabled = hasCredentials,
            onClick = onOpenQrScanner,
        )

        HealthConnectSyncCard(
            hasCredentials = hasCredentials,
            status = hcStatus,
            syncing = hcSyncing,
            lastSyncLabel = hcLastSyncLabel,
            lastSyncStatus = hcLastSyncStatus,
            totalWritten = hcTotalWritten,
            onRequestPermission = onRequestHcPermissions,
            onSyncNow = onSyncHcNow,
            onOpenInstall = onOpenHcInstall,
        )

        BandBluetoothBridgeCard(
            snapshot = bandSnap,
            bridgeEnabled = bandBridgeEnabled,
            notifForwardEnabled = bandNotifEnabled,
            bandMac = bandMac,
            hasAuthKey = bandHasAuthKey,
            hasCredentials = hasCredentials,
            onToggleBridge = onToggleBandBridge,
            onRunProbe = onRunBandProbe,
            onSyncBandNow = onSyncBandNow,
            onOpenConfig = onOpenBandConfig,
        )

        SportsTrackSyncCard(
            snapshot = sportsSnap,
            hasCredentials = hasCredentials,
            onPickFiles = onPickSportsFiles,
            onBindFolder = onBindSportsFolder,
            onSyncFolderNow = onSyncSportsFolderNow,
        )

        MoreEntryCard(
            icon = Icons.Default.AdminPanelSettings,
            title = "外部管理面板",
            subtitle = "自定义外部 Web 管理后台与运行状态面板",
            enabled = true,
            onClick = onOpenGm,
        )

        MoreEntryCard(
            icon = Icons.Default.Widgets,
            title = "桌面小组件一键添加",
            subtitle = "直达系统弹窗固定代理出口转轮、手环健康、任务焦点等组件到桌面",
            enabled = true,
            onClick = onOpenWidgets,
        )

        UrgentNotificationsSettingsCard(
            permissionGranted = notifGranted,
            enabled = urgentNotifEnabled,
            onToggleEnabled = onToggleUrgentNotif,
            onOpenSettings = onOpenNotifSettings,
        )

        ThemeModeSettingsCard(
            themeMode = themeMode,
            onSelect = onChangeThemeMode,
        )

        MoreEntryCard(
            icon = Icons.Default.Settings,
            title = "中枢网关与连接设置",
            subtitle = "局域网 / Tailscale 自动容灾、管理员令牌与连接测试",
            enabled = true,
            onClick = onOpenSettings,
        )
    }
}

@Composable
private fun HealthConnectSyncCard(
    hasCredentials: Boolean,
    status: HealthConnectStatus,
    syncing: Boolean,
    lastSyncLabel: String,
    lastSyncStatus: String,
    totalWritten: Long,
    onRequestPermission: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenInstall: () -> Unit,
) {
    val dotColor = when {
        status.availability == HealthConnectAvailability.AVAILABLE && status.permissionsGranted -> OkGreen
        status.availability == HealthConnectAvailability.AVAILABLE -> VermilionMark
        else -> MutedColor
    }
    val metaParts = buildList {
        if (lastSyncLabel.isNotBlank()) add("上次同步 $lastSyncLabel")
        if (totalWritten > 0L) add("累计 $totalWritten 条")
    }
    val statusDetail = when {
        lastSyncStatus.isNotBlank() && metaParts.isNotEmpty() -> "$lastSyncStatus · ${metaParts.joinToString(" · ")}"
        lastSyncStatus.isNotBlank() -> lastSyncStatus
        metaParts.isNotEmpty() -> metaParts.joinToString(" · ")
        else -> "每 30 分钟后台将手环步数/心率/血氧/睡眠/运动/饮水/饮食自动同步至 Health Connect"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (status.permissionsGranted) NavySoft else SoftPanelBg,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Sync,
                        contentDescription = null,
                        tint = if (status.permissionsGranted) NavyAccent else MutedColor,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                    Text(
                        "Health Connect 同步",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = InkColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    status.labelZh,
                    fontSize = 11.5.sp,
                    color = MutedColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    statusDetail,
                    fontSize = 11.5.sp,
                    color = MutedColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                status.availability == HealthConnectAvailability.AVAILABLE && status.permissionsGranted -> {
                    Button(
                        onClick = onSyncNow,
                        enabled = hasCredentials && !syncing,
                        colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        if (syncing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = OnAccentColor)
                        } else {
                            Text("立即同步", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
                status.availability == HealthConnectAvailability.AVAILABLE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (status.grantedCount > 0) {
                            OutlinedButton(
                                onClick = onSyncNow,
                                enabled = hasCredentials && !syncing,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Text("同步", fontSize = 12.sp, color = NavyAccent, maxLines = 1, softWrap = false)
                            }
                        }
                        Button(
                            onClick = onRequestPermission,
                            colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(
                                if (status.grantedCount > 0) "补授权" else "授权",
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                status.availability == HealthConnectAvailability.UPDATE_REQUIRED -> {
                    OutlinedButton(
                        onClick = onOpenInstall,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("安装", fontSize = 12.sp, color = NavyAccent, maxLines = 1, softWrap = false)
                    }
                }
                else -> {
                    Surface(shape = RoundedCornerShape(6.dp), color = SoftPanelBg) {
                        Text(
                            "已跳过",
                            fontSize = 11.sp,
                            color = MutedColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UrgentNotificationsSettingsCard(
    permissionGranted: Boolean,
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val active = permissionGranted && enabled
    val dotColor = when {
        active -> OkGreen
        !permissionGranted -> VermilionMark
        else -> MutedColor
    }
    val statusText = when {
        !permissionGranted -> "未授予系统通知权限（Android 13+ 需手动授权）"
        enabled -> "已开启高优通知渠道（紧急审批 / 接管 / 直填 / 提问）"
        else -> "已暂停紧急通知推送"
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
                    color = if (active) NavySoft else SoftPanelBg,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = if (active) NavyAccent else MutedColor,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                        Text("紧急待拍板系统通知", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = InkColor)
                    }
                    Text(statusText, fontSize = 12.sp, color = MutedColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(
                    onClick = onOpenSettings,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Text(
                        text = if (permissionGranted) "系统渠道设置" else "前往授权通知",
                        fontSize = 12.sp,
                        color = NavyAccent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreEntryCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = CardBg),
        border = BorderStroke(1.dp, LineColor),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (enabled) NavySoft else SoftPanelBg,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = if (enabled) NavyAccent else MutedColor, modifier = Modifier.size(21.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = if (enabled) InkColor else MutedColor)
                Text(subtitle, fontSize = 12.sp, color = MutedColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MutedColor)
        }
    }
}

@Composable
private fun SetupBanner(onOpenSettings: () -> Unit, onOpenGm: () -> Unit) {
    Column(modifier = Modifier.padding(16.dp)) {
        Surface(
            color = CardBg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, LineColor),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("连接你的中枢网关", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = InkColor)
                Text(
                    "只需填入 1 把管理员令牌（沿用 WorkBench Owner Token），即可免二次登录直通工作台、智能体对话、闭环架构、家庭健康、旁路代理与记忆图谱。",
                    fontSize = 13.sp,
                    color = MutedColor,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onOpenSettings, colors = ButtonDefaults.buttonColors(containerColor = NavyAccent)) {
                        Text("去配置连接", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(onClick = onOpenGm) {
                        Text("外部管理面板", color = InkColor, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickAddModal(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String, Int, Boolean) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var priority by remember { mutableIntStateOf(2) }
    var focusNow by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("快速记入待办", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("事项标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "高", 2 to "普通", 3 to "低").forEach { (p, label) ->
                        FilterChip(selected = priority == p, onClick = { priority = p }, label = { Text(label) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { focusNow = !focusNow }) {
                    Checkbox(checked = focusNow, onCheckedChange = { focusNow = it })
                    Text("立即设为今日 NOW", fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (title.isNotBlank()) onSubmit(title.trim(), priority, focusNow) },
                enabled = !busy && title.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
            ) { Text("记入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ThemeModeSettingsCard(
    themeMode: HubThemeMode,
    onSelect: (HubThemeMode) -> Unit,
) {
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NavySoft,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.DarkMode,
                            contentDescription = null,
                            tint = NavyAccent,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("外观主题（双端同步）", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = InkColor)
                    Text("暖纸浅色 / 暖墨深色，同步内嵌管理页与门户昼夜", fontSize = 12.sp, color = MutedColor)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HubThemeMode.entries.forEach { mode ->
                    val selected = themeMode == mode
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) NavyAccent else SoftPanelBg,
                        border = BorderStroke(1.dp, if (selected) NavyAccent else LineColor),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(mode) },
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)) {
                            Text(
                                text = mode.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) OnAccentColor else InkColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HubSettingsDialog(
    prefs: HubPrefs,
    client: HubGatewayClient,
    themeMode: HubThemeMode,
    onChangeThemeMode: (HubThemeMode) -> Unit,
    onDismiss: () -> Unit,
    onAuxSaved: () -> Unit,
    onConnected: (HubSnapshot) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var lanUrl by remember { mutableStateOf(prefs.lanUrl) }
    var tsUrl by remember { mutableStateOf(prefs.tailscaleUrl) }
    var token by remember { mutableStateOf(prefs.ownerToken) }
    var gmDirect by remember { mutableStateOf(prefs.gmDirectUrl) }
    var fluxdownInput by remember { mutableStateOf(prefs.fluxdownUrl) }
    var testing by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var isErr by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("中枢网关连接设置", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("局域网优先连接，出门自动切换 Tailscale，全站共享同一把管理员令牌。", fontSize = 12.sp, color = MutedColor)
                OutlinedTextField(
                    value = lanUrl,
                    onValueChange = { lanUrl = it },
                    label = { Text("局域网网关地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = tsUrl,
                    onValueChange = { tsUrl = it },
                    label = { Text("Tailscale 备用地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("管理员令牌（WorkBench Owner Token）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = gmDirect,
                    onValueChange = { gmDirect = it },
                    label = { Text("外部管理面板备用直连地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = fluxdownInput,
                    onValueChange = { fluxdownInput = it },
                    label = { Text("FluxDown 自定义地址（留空走网关）") },
                    placeholder = { Text("http://127.0.0.1:17800") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("外观主题", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkColor)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HubThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = themeMode == mode,
                            onClick = { onChangeThemeMode(mode) },
                            label = { Text(mode.label, fontSize = 11.5.sp, maxLines = 1, softWrap = false) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (!statusMsg.isNullOrBlank()) {
                    Text(statusMsg!!, fontSize = 12.sp, color = if (isErr) VermilionMark else NavyAccent)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val rawFd = fluxdownInput.trim()
                    val normFd = HubPrefs.normalizeOptionalUrl(rawFd)
                    if (rawFd.isNotEmpty() && normFd.isEmpty()) {
                        isErr = true
                        statusMsg = "FluxDown 地址格式无效，请填写 http(s) 地址或留空"
                        return@Button
                    }
                    scope.launch {
                        testing = true
                        statusMsg = "正在探测网关并校验令牌..."
                        isErr = false
                        client.testConnection(lanUrl, tsUrl, token)
                            .onSuccess { (activeBase, snap) ->
                                prefs.lanUrl = lanUrl
                                prefs.tailscaleUrl = tsUrl
                                prefs.ownerToken = token
                                prefs.gmDirectUrl = gmDirect
                                prefs.fluxdownUrl = normFd
                                prefs.activeBaseUrl = activeBase
                                statusMsg = "连接成功：$activeBase"
                                onConnected(snap)
                            }
                            .onFailure {
                                isErr = true
                                statusMsg = it.message ?: "连接失败"
                            }
                        testing = false
                    }
                },
                enabled = !testing,
                colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
            ) { Text(if (testing) "连接中..." else "测试并保存") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (fluxdownInput.trim() != prefs.fluxdownUrl) {
                    TextButton(
                        enabled = !testing,
                        onClick = {
                            val rawFd = fluxdownInput.trim()
                            val normFd = HubPrefs.normalizeOptionalUrl(rawFd)
                            if (rawFd.isNotEmpty() && normFd.isEmpty()) {
                                isErr = true
                                statusMsg = "FluxDown 地址格式无效，请填写 http(s) 地址或留空"
                                return@TextButton
                            }
                            prefs.fluxdownUrl = normFd
                            fluxdownInput = normFd
                            onAuxSaved()
                            isErr = false
                            statusMsg = if (normFd.isEmpty()) "已恢复 FluxDown 默认网关地址" else "已保存 FluxDown 地址（未改动网关凭据）"
                        },
                    ) { Text("仅存地址") }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}

private data class HubWidgetEntry(
    val title: String,
    val sizeTag: String,
    val desc: String,
    val providerClass: Class<*>,
)

@Composable
private fun HubWidgetPinDialog(
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val mgr = remember { AppWidgetManager.getInstance(context) }
    val pinSupported = remember { runCatching { mgr.isRequestPinAppWidgetSupported }.getOrDefault(false) }
    var refreshTick by remember { mutableIntStateOf(0) }

    val entries = remember {
        listOf(
            HubWidgetEntry("今日待办", "2x3", "精简为我的 Todo：NOW 焦点与可做清单（可拉宽）", HubFocus2x3WidgetProvider::class.java),
            HubWidgetEntry("紧凑待办", "2x1", "一眼看 NOW 与下一条预告，右侧一键完成与快记", HubCompactWidgetProvider::class.java),
            HubWidgetEntry("手环与健康", "4x2", "电量、步数心率睡眠、一键喝水与最新行为轴", HubHealthWidgetProvider::class.java),
            HubWidgetEntry("代理切换", "2x2", "紧凑双向滚轮：上滚切设备，下滚切四档出口", HubXfoldExitWidgetProvider::class.java),
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("桌面小组件一键添加", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (pinSupported) {
                        "当前系统桌面支持应用内直接固定组件。点击右侧「加到桌面」即可呼出系统确认弹窗（若桌面上当前页空位不足，请先切到有空位的屏）。"
                    } else {
                        "当前系统桌面未开放应用内固定接口，请在桌面双指捏合 → 原子组件 → 拉到底部「安卓微件/更多组件」中添加。"
                    },
                    fontSize = 12.sp,
                    color = MutedColor,
                )
                entries.forEach { item ->
                    val boundCount = remember(refreshTick) {
                        runCatching { mgr.getAppWidgetIds(ComponentName(context, item.providerClass)).size }.getOrDefault(0)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SoftPanelBg,
                        border = BorderStroke(1.dp, LineColor),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(item.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = InkColor)
                                    Text(item.sizeTag, fontSize = 10.5.sp, color = NavyAccent, fontWeight = FontWeight.Medium)
                                    if (boundCount > 0) {
                                        Text("已上桌 $boundCount", fontSize = 10.5.sp, color = OkGreen)
                                    }
                                }
                                Text(item.desc, fontSize = 11.sp, color = MutedColor, maxLines = 2)
                            }
                            Button(
                                onClick = {
                                    val ok = runCatching {
                                        mgr.requestPinAppWidget(ComponentName(context, item.providerClass), null, null)
                                    }.getOrDefault(false)
                                    refreshTick += 1
                                    if (ok) {
                                        onMessage("已发起「${item.title}」桌面添加请求，请在系统弹窗点确认")
                                    } else {
                                        onMessage("系统桌面未接受固定请求，请从桌面小组件列表手动添加")
                                    }
                                },
                                enabled = pinSupported,
                                colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("加到桌面", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}
