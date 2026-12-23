package com.jason.homehub.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.jason.homehub.MainActivity
import com.jason.homehub.R
import com.jason.homehub.band.BandBridgeController
import com.jason.homehub.band.HomeContextTracker
import com.jason.homehub.band.HomePresence
import com.jason.homehub.data.HubDeepLink
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.ProxyNetworkSnapshot
import com.jason.homehub.data.XFoldExitOption
import com.jason.homehub.data.nextProxyMode
import com.jason.homehub.data.proxyModeZh
import com.jason.homehub.notify.HubDecisionNotifier
import com.jason.homehub.ui.ProxyQuickSheetActivity
import com.jason.homehub.ui.QuickAddActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

object HubWidgetCoordinator {
    const val ACTION_REFRESH = "com.jason.homehub.WIDGET_REFRESH"
    const val ACTION_DONE_NOW = "com.jason.homehub.WIDGET_DONE_NOW"
    const val ACTION_PROMOTE = "com.jason.homehub.WIDGET_PROMOTE"
    const val ACTION_LOG_WATER = "com.jason.homehub.WIDGET_LOG_WATER"
    const val ACTION_ITEM_CLICK = "com.jason.homehub.WIDGET_ITEM_CLICK"
    const val ACTION_CYCLE_PROXY = "com.jason.homehub.WIDGET_CYCLE_PROXY"
    const val ACTION_XFOLD_STEP_PREV = "com.jason.homehub.WIDGET_XFOLD_PREV"
    const val ACTION_XFOLD_STEP_NEXT = "com.jason.homehub.WIDGET_XFOLD_NEXT"
    const val ACTION_XFOLD_SELECT = "com.jason.homehub.WIDGET_XFOLD_SELECT"
    const val ACTION_PROXY_DEV_PREV = "com.jason.homehub.WIDGET_PROXY_DEV_PREV"
    const val ACTION_PROXY_DEV_NEXT = "com.jason.homehub.WIDGET_PROXY_DEV_NEXT"
    const val EXTRA_OPEN_TAB = "open_tab"
    const val EXTRA_OPEN_SUB = "open_sub"
    const val EXTRA_TASK_ID = "open_task_id"
    const val EXTRA_ITEM_OP = "item_op"
    const val EXTRA_XFOLD_EXIT = "xfold_exit_target"
    const val OP_OPEN_APP = "open"
    const val OP_PROMOTE_NOW = "promote"
    const val OP_SELECT_PROXY_DEV = "select_proxy_dev"
    const val OP_SELECT_PROXY_EXIT = "select_proxy_exit"

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun renderAllFromCache(context: Context) {
        val mgr = AppWidgetManager.getInstance(context)
        val prefs = HubPrefs(context)

        val ids21 = mgr.getAppWidgetIds(ComponentName(context, HubCompactWidgetProvider::class.java))
        for (id in ids21) HubCompactWidgetProvider.render(context, mgr, id, prefs)

        val ids23 = mgr.getAppWidgetIds(ComponentName(context, HubFocus2x3WidgetProvider::class.java))
        if (ids23.isNotEmpty()) {
            for (id in ids23) HubFocus2x3WidgetProvider.render(context, mgr, id, prefs)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                mgr.notifyAppWidgetViewDataChanged(ids23, R.id.w23_list)
            }
        }

        val idsHealth = mgr.getAppWidgetIds(ComponentName(context, HubHealthWidgetProvider::class.java))
        for (id in idsHealth) HubHealthWidgetProvider.render(context, mgr, id, prefs)

        val idsXfold = mgr.getAppWidgetIds(ComponentName(context, HubXfoldExitWidgetProvider::class.java))
        if (idsXfold.isNotEmpty()) {
            for (id in idsXfold) HubXfoldExitWidgetProvider.render(context, mgr, id, prefs)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                mgr.notifyAppWidgetViewDataChanged(idsXfold, R.id.wxf_dev_list)
            }
        }
    }

    suspend fun syncAllQuiet(context: Context) {
        val appCtx = context.applicationContext
        val prefs = HubPrefs(appCtx)
        if (!prefs.hasCredentials()) return
        val client = HubGatewayClient(appCtx, prefs)
        val freshHub = client.fetchHub().getOrNull()
        val agentOverview = client.fetchAgentOverview().getOrNull()
        val companionIds = agentOverview?.agents
            ?.filter { it.live && it.id.isNotBlank() }
            ?.map { it.id.trim() }
            ?.distinct()
            .orEmpty()
            .ifEmpty { listOf("primary") }
        val companionCards = LinkedHashMap<String, List<com.jason.homehub.data.ChatCard>?>()
        for (cid in companionIds) {
            companionCards[cid] = client.fetchLiveChatHello(cid).getOrNull()?.cards
        }
        client.fetchDayTimeline()
        client.fetchProxyNetwork()
        HubDecisionNotifier.reconcileMultiCompanion(
            context = appCtx,
            prefs = prefs,
            hub = freshHub,
            companionCards = companionCards,
        )
        renderAllFromCache(appCtx)
    }

    internal fun openTabPi(context: Context, reqCode: Int, tab: String, sub: String = ""): PendingIntent {
        val i = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, tab)
            if (sub.isNotBlank()) putExtra(EXTRA_OPEN_SUB, sub)
        }
        return PendingIntent.getActivity(context, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun quickProxySheetPi(context: Context, reqCode: Int): PendingIntent {
        val i = Intent(context, ProxyQuickSheetActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(context, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun quickAddPi(context: Context, reqCode: Int): PendingIntent {
        val i = Intent(context, QuickAddActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(context, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun broadcastPi(context: Context, action: String, reqCode: Int, taskId: String = ""): PendingIntent {
        val i = Intent(context, HubWidgetActionReceiver::class.java).apply {
            this.action = action
            if (taskId.isNotBlank()) putExtra(EXTRA_TASK_ID, taskId)
        }
        return PendingIntent.getBroadcast(context, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun broadcastXfoldSelectPi(context: Context, target: String, reqCode: Int): PendingIntent {
        val i = Intent(context, HubWidgetActionReceiver::class.java).apply {
            action = ACTION_XFOLD_SELECT
            putExtra(EXTRA_XFOLD_EXIT, target)
        }
        return PendingIntent.getBroadcast(context, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun itemTemplatePi(context: Context, reqCode: Int): PendingIntent {
        val i = Intent(context, HubWidgetActionReceiver::class.java).apply { action = ACTION_ITEM_CLICK }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, reqCode, i, flags)
    }

    internal fun handleCommonReceive(provider: BroadcastReceiver, context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REFRESH -> {
                val pending = provider.goAsync()
                scope.launch {
                    try {
                        syncAllQuiet(context)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_CYCLE_PROXY -> {
                val pending = provider.goAsync()
                scope.launch {
                    try {
                        val appCtx = context.applicationContext
                        val prefs = HubPrefs(appCtx)
                        if (prefs.hasCredentials()) {
                            val next = nextProxyMode(prefs.cachedProxyMode)
                            HubGatewayClient(appCtx, prefs).switchProxyMode(next)
                        }
                        renderAllFromCache(appCtx)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_DONE_NOW -> {
                val tid = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
                if (tid.isBlank()) return
                val pending = provider.goAsync()
                scope.launch {
                    try {
                        val appCtx = context.applicationContext
                        val prefs = HubPrefs(appCtx)
                        HubGatewayClient(appCtx, prefs).performAction("done", taskId = tid)
                        renderAllFromCache(appCtx)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_PROMOTE -> {
                val tid = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
                if (tid.isBlank()) return
                val pending = provider.goAsync()
                scope.launch {
                    try {
                        val appCtx = context.applicationContext
                        val prefs = HubPrefs(appCtx)
                        HubGatewayClient(appCtx, prefs).performAction("set_now", taskId = tid)
                        renderAllFromCache(appCtx)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_LOG_WATER -> {
                val pending = provider.goAsync()
                scope.launch {
                    try {
                        val appCtx = context.applicationContext
                        val prefs = HubPrefs(appCtx)
                        val client = HubGatewayClient(appCtx, prefs)
                        client.logWaterDrink(1)
                        client.fetchDayTimeline()
                        renderAllFromCache(appCtx)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_PROXY_DEV_PREV, ACTION_PROXY_DEV_NEXT -> {
                val appCtx = context.applicationContext
                val prefs = HubPrefs(appCtx)
                val snap = prefs.loadCachedProxyNetwork()
                val devices = snap?.allDeviceGroups(includeInfra = false).orEmpty()
                if (devices.size > 1) {
                    val curIdx = devices.indexOfFirst { it.name == prefs.cachedSelectedProxyDevice }.coerceAtLeast(0)
                    val delta = if (intent.action == ACTION_PROXY_DEV_PREV) -1 else 1
                    val nextIdx = (curIdx + delta + devices.size) % devices.size
                    prefs.cachedSelectedProxyDevice = devices[nextIdx].name
                    prefs.cachedXfoldStatusNote = ""
                    renderAllFromCache(appCtx)
                }
            }
            ACTION_XFOLD_STEP_PREV, ACTION_XFOLD_STEP_NEXT, ACTION_XFOLD_SELECT -> {
                switchActiveDeviceExit(
                    provider = provider,
                    context = context,
                    action = intent.action.orEmpty(),
                    explicitTarget = intent.getStringExtra(EXTRA_XFOLD_EXIT),
                )
            }
            ACTION_ITEM_CLICK -> {
                val op = intent.getStringExtra(EXTRA_ITEM_OP).orEmpty().ifBlank { OP_OPEN_APP }
                val tab = intent.getStringExtra(EXTRA_OPEN_TAB).orEmpty().ifBlank { "workbench" }
                val tid = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
                if (op == OP_SELECT_PROXY_DEV && tid.isNotBlank()) {
                    val appCtx = context.applicationContext
                    val prefs = HubPrefs(appCtx)
                    prefs.cachedSelectedProxyDevice = tid
                    prefs.cachedXfoldStatusNote = ""
                    renderAllFromCache(appCtx)
                } else if (op == OP_SELECT_PROXY_EXIT && tid.isNotBlank()) {
                    switchActiveDeviceExit(
                        provider = provider,
                        context = context,
                        action = ACTION_XFOLD_SELECT,
                        explicitTarget = tid,
                    )
                } else if (op == OP_PROMOTE_NOW && tid.isNotBlank()) {
                    val pending = provider.goAsync()
                    scope.launch {
                        try {
                            val appCtx = context.applicationContext
                            val prefs = HubPrefs(appCtx)
                            HubGatewayClient(appCtx, prefs).performAction("set_now", taskId = tid)
                            renderAllFromCache(appCtx)
                        } finally {
                            pending.finish()
                        }
                    }
                } else {
                    val safeTid = HubDeepLink.sanitizeTaskId(tid)
                    val open = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        putExtra(EXTRA_OPEN_TAB, tab)
                        if (safeTid != null) putExtra(EXTRA_TASK_ID, safeTid)
                    }
                    context.startActivity(open)
                }
            }
        }
    }

    private fun switchActiveDeviceExit(
        provider: BroadcastReceiver,
        context: Context,
        action: String,
        explicitTarget: String?,
    ) {
        val pending = provider.goAsync()
        scope.launch {
            try {
                val appCtx = context.applicationContext
                val prefs = HubPrefs(appCtx)
                if (!prefs.hasCredentials()) {
                    renderAllFromCache(appCtx)
                    return@launch
                }
                val snap = prefs.loadCachedProxyNetwork()
                val devices = snap?.allDeviceGroups(includeInfra = false).orEmpty()
                val activeName = resolveActiveProxyDeviceName(prefs, snap)
                val activeDev = devices.firstOrNull { it.name == activeName }
                val groupName = activeDev?.name ?: activeName
                val prevRaw = activeDev?.now?.takeIf { it.isNotBlank() } ?: prefs.cachedXfoldExit
                val currentOpt = XFoldExitOption.fromMihomoTarget(prevRaw)
                val targetOpt = when (action) {
                    ACTION_XFOLD_STEP_PREV -> currentOpt.prev()
                    ACTION_XFOLD_STEP_NEXT -> currentOpt.next()
                    else -> XFoldExitOption.fromMihomoTarget(explicitTarget)
                }
                if (groupName == XFoldExitOption.XFOLD_GROUP_NAME) {
                    prefs.cachedXfoldExit = targetOpt.mihomoTarget
                }
                prefs.cachedXfoldStatusNote = "切至 ${targetOpt.shortLabel}…"
                renderAllFromCache(appCtx)

                val client = HubGatewayClient(appCtx, prefs)
                val res = client.selectProxyGroup(groupName, targetOpt.mihomoTarget)
                if (res.isSuccess) {
                    client.closeProxyConnectionsForDevice(groupName, snap)
                    prefs.cachedXfoldStatusNote = ""
                    client.fetchProxyNetwork()
                } else {
                    if (groupName == XFoldExitOption.XFOLD_GROUP_NAME) {
                        prefs.cachedXfoldExit = prevRaw
                    }
                    prefs.cachedXfoldStatusNote = "切换失败"
                }
                renderAllFromCache(appCtx)
            } finally {
                pending.finish()
            }
        }
    }

    internal fun bindListAdapter(
        context: Context,
        views: RemoteViews,
        widgetId: Int,
        viewId: Int,
        mode: String,
        prefs: HubPrefs,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setRemoteAdapter(viewId, buildRemoteCollectionItems(context, prefs, mode))
        } else {
            val svc = Intent(context, HubWidgetListService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                putExtra(HubWidgetListService.EXTRA_MODE, mode)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(viewId, svc)
        }
    }
}

/**
 * Non-exported internal receiver for all custom widget PendingIntent actions.
 * Keeps state-mutating actions unreachable from third-party apps while AppWidgetProviders
 * remain exported solely for system APPWIDGET_UPDATE broadcasts.
 */
class HubWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        HubWidgetCoordinator.handleCommonReceive(this, context, intent)
    }
}

class HubCompactWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        val prefs = HubPrefs(context)
        for (id in ids) render(context, mgr, id, prefs)
        if (!prefs.hasCredentials()) return
        val pending = goAsync()
        HubWidgetCoordinator.scope.launch {
            try {
                HubWidgetCoordinator.syncAllQuiet(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun render(context: Context, mgr: AppWidgetManager, widgetId: Int, prefs: HubPrefs) {
            val views = RemoteViews(context.packageName, R.layout.widget_hub_2x1)
            views.setOnClickPendingIntent(R.id.w21_open, HubWidgetCoordinator.openTabPi(context, 2101, "workbench"))
            views.setOnClickPendingIntent(R.id.w21_btn_add, HubWidgetCoordinator.quickAddPi(context, 2102))

            val refreshPi = HubWidgetCoordinator.broadcastPi(context, HubWidgetCoordinator.ACTION_REFRESH, 2103)
            val snap = prefs.loadCachedHub()
            val nowTask = snap?.nowSlot?.takeIf { !it.title.contains("开发进度") }
            val nextTodos = snap?.nextItems.orEmpty().filter { !it.title.contains("开发进度") }

            if (!prefs.hasCredentials()) {
                views.setTextViewText(R.id.w21_tag, "中枢")
                views.setTextColor(R.id.w21_tag, ContextCompat.getColor(context, R.color.widget_muted))
                views.setTextViewText(R.id.w21_empty, "点此配置网关")
                views.setTextViewText(R.id.w21_sub, "")
                views.setTextViewText(R.id.w21_btn_action, "↻")
                views.setOnClickPendingIntent(R.id.w21_btn_action, refreshPi)
            } else {
                views.setTextViewText(R.id.w21_tag, "● NOW · 可做 ${nextTodos.size}")
                views.setTextColor(R.id.w21_tag, ContextCompat.getColor(context, R.color.widget_vermilion))
                if (nowTask != null) {
                    views.setTextViewText(R.id.w21_empty, nowTask.title)
                    views.setTextViewText(R.id.w21_sub, nextTodos.firstOrNull()?.let { "下条：${it.title}" } ?: "")
                    views.setTextViewText(R.id.w21_btn_action, "✓")
                    views.setOnClickPendingIntent(
                        R.id.w21_btn_action,
                        HubWidgetCoordinator.broadcastPi(context, HubWidgetCoordinator.ACTION_DONE_NOW, 2104, nowTask.id),
                    )
                } else {
                    views.setTextViewText(R.id.w21_empty, nextTodos.firstOrNull()?.title ?: "今日已清空")
                    views.setTextViewText(R.id.w21_sub, if (nextTodos.isNotEmpty()) "暂无 NOW · 点进挑一件" else "点 ＋ 快速记入")
                    views.setTextViewText(R.id.w21_btn_action, "↻")
                    views.setOnClickPendingIntent(R.id.w21_btn_action, refreshPi)
                }
            }
            mgr.updateAppWidget(widgetId, views)
        }
    }
}

/**
 * Widget 4: 1:1 port of WorkBench 2x3 vertical scrollable Focus card (pinned NOW + ✓ + scrollable
 * pending reviews & Next list with 1-tap promote to NOW) so standalone WorkBench can be retired.
 */
class HubFocus2x3WidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        val prefs = HubPrefs(context)
        for (id in ids) render(context, mgr, id, prefs)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.w23_list)
        }
        if (!prefs.hasCredentials()) return
        val pending = goAsync()
        HubWidgetCoordinator.scope.launch {
            try {
                HubWidgetCoordinator.syncAllQuiet(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun render(context: Context, mgr: AppWidgetManager, widgetId: Int, prefs: HubPrefs) {
            val views = RemoteViews(context.packageName, R.layout.widget_hub_2x3)
            val openWbPi = HubWidgetCoordinator.openTabPi(context, 2301, "workbench")
            views.setOnClickPendingIntent(R.id.w23_header_open, openWbPi)
            views.setOnClickPendingIntent(R.id.w23_now_open, openWbPi)
            views.setOnClickPendingIntent(R.id.w23_empty_hint, openWbPi)
            views.setOnClickPendingIntent(R.id.w23_btn_add, HubWidgetCoordinator.quickAddPi(context, 2302))
            views.setOnClickPendingIntent(
                R.id.w23_btn_refresh,
                HubWidgetCoordinator.broadcastPi(context, HubWidgetCoordinator.ACTION_REFRESH, 2303),
            )

            HubWidgetCoordinator.bindListAdapter(
                context = context,
                views = views,
                widgetId = widgetId,
                viewId = R.id.w23_list,
                mode = HubWidgetListService.MODE_2X3,
                prefs = prefs,
            )
            views.setEmptyView(R.id.w23_list, R.id.w23_empty_hint)
            views.setPendingIntentTemplate(
                R.id.w23_list,
                HubWidgetCoordinator.itemTemplatePi(context, 2310),
            )

            if (!prefs.hasCredentials()) {
                views.setTextViewText(R.id.w23_subtitle, "未配置")
                views.setTextViewText(R.id.w23_now_title, "点此配置中枢网关与令牌")
                views.setTextViewText(R.id.w23_empty_hint, "配置后可上下滑动浏览全部待办")
                views.setViewVisibility(R.id.w23_btn_done_now, View.GONE)
                mgr.updateAppWidget(widgetId, views)
                return
            }

            val snap = prefs.loadCachedHub()
            if (snap == null) {
                views.setTextViewText(R.id.w23_subtitle, "点 ↻ 同步")
                views.setTextViewText(R.id.w23_now_title, "暂未同步数据")
                views.setTextViewText(R.id.w23_empty_hint, "点右上角 ↻ 刷新")
                views.setViewVisibility(R.id.w23_btn_done_now, View.GONE)
                mgr.updateAppWidget(widgetId, views)
                return
            }

            val nowTask = snap.nowSlot?.takeIf { !it.title.contains("开发进度") }
            val nextCount = snap.nextItems.count { !it.title.contains("开发进度") }
            val totalTodo = (if (nowTask != null) 1 else 0) + nextCount
            views.setTextViewText(R.id.w23_subtitle, "$totalTodo")
            views.setTextViewText(R.id.w23_empty_hint, "可做列表为空")
            if (nowTask != null) {
                views.setTextViewText(R.id.w23_now_title, nowTask.title)
                views.setViewVisibility(R.id.w23_btn_done_now, View.VISIBLE)
                views.setOnClickPendingIntent(
                    R.id.w23_btn_done_now,
                    HubWidgetCoordinator.broadcastPi(
                        context,
                        HubWidgetCoordinator.ACTION_DONE_NOW,
                        2315,
                        nowTask.id,
                    ),
                )
            } else {
                views.setTextViewText(R.id.w23_now_title, "暂无 NOW，向下滑动挑一件")
                views.setViewVisibility(R.id.w23_btn_done_now, View.GONE)
            }
            mgr.updateAppWidget(widgetId, views)
        }
    }
}

/**
 * Widget 5: Mi Band 11 + All-Day Behavior Timeline OriginOS 4x2 atomic widget with 1-tap +1 water.
 */
class HubHealthWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        val prefs = HubPrefs(context)
        for (id in ids) render(context, mgr, id, prefs)
        if (!prefs.hasCredentials()) return
        val pending = goAsync()
        HubWidgetCoordinator.scope.launch {
            try {
                HubWidgetCoordinator.syncAllQuiet(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun render(context: Context, mgr: AppWidgetManager, widgetId: Int, prefs: HubPrefs) {
            val views = RemoteViews(context.packageName, R.layout.widget_hub_health_4x2)
            val openHealthPi = HubWidgetCoordinator.openTabPi(context, 4801, "health")
            views.setOnClickPendingIntent(R.id.wh_header_open, openHealthPi)
            views.setOnClickPendingIntent(R.id.wh_metrics_row, openHealthPi)
            views.setOnClickPendingIntent(R.id.wh_timeline_box, openHealthPi)
            views.setOnClickPendingIntent(
                R.id.wh_btn_water,
                HubWidgetCoordinator.broadcastPi(context, HubWidgetCoordinator.ACTION_LOG_WATER, 4802),
            )
            views.setOnClickPendingIntent(
                R.id.wh_btn_refresh,
                HubWidgetCoordinator.broadcastPi(context, HubWidgetCoordinator.ACTION_REFRESH, 4803),
            )

            val bandSnap = BandBridgeController.state.value
            val rawTl = prefs.cachedTimelineJson
            val root = if (rawTl.isNotBlank()) runCatching { JSONObject(rawTl) }.getOrNull() else null
            val summary = root?.optJSONObject("summary")
            val live = root?.optJSONObject("live")

            val bat = bandSnap.batteryLevel
                ?: live?.optInt("battery", -1)?.takeIf { it in 0..100 }
                ?: prefs.bandLastBattery.takeIf { it in 0..100 }
            val presenceLabel = when {
                bandSnap.drivingActive -> "驾车中"
                bandSnap.workoutGpsActive -> "运动GPS"
                bandSnap.homeStatusLabel.isNotBlank() -> bandSnap.homeStatusLabel
                else -> HomeContextTracker(HomePresence.fromStored(prefs.bandHomePresence)).statusLabel()
            }
            val connLabel = if (bandSnap.connected || live?.optBoolean("connected", false) == true) "手环在线" else "手环待连"
            val statusLine = buildList {
                add(connLabel)
                bat?.let { add("电量 $it%") }
                if (presenceLabel.isNotBlank()) add(presenceLabel)
                prefs.lastSyncLabel().takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" · ")
            views.setTextViewText(R.id.wh_status, statusLine)
            views.setTextColor(
                R.id.wh_status,
                if (bandSnap.drivingActive || bandSnap.workoutGpsActive) ContextCompat.getColor(context, R.color.widget_vermilion)
                else if (bandSnap.connected || live?.optBoolean("connected", false) == true) ContextCompat.getColor(context, R.color.widget_ok)
                else ContextCompat.getColor(context, R.color.widget_muted),
            )

            if (root == null || summary == null) {
                views.setTextViewText(R.id.wh_steps, "—")
                views.setTextViewText(R.id.wh_hr_spo2, "—")
                views.setTextViewText(R.id.wh_sleep_hrv, "—")
                views.setTextViewText(R.id.wh_water_kcal, "—")
                views.setTextViewText(R.id.wh_tl_1, if (prefs.hasCredentials()) "点右上角 ↻ 同步今日健康与行为时间轴" else "点此配置中枢网关")
                views.setViewVisibility(R.id.wh_tl_2, View.GONE)
                mgr.updateAppWidget(widgetId, views)
                return
            }

            val steps = summary.optInt("bandSteps", root.optInt("bandSteps", 0))
            val hr = live?.optInt("hr", 0)?.takeIf { it > 0 }
            val spo2 = live?.optInt("spo2", 0)?.takeIf { it in 50..100 }
            val sleepMin = summary.optInt("sleepMin", 0)
            val sleepHrv = live?.optInt("sleepHrv", 0)?.takeIf { it > 0 }
            val waterCnt = summary.optInt("waterCount", 0)
            val waterTarget = summary.optInt("waterTarget", 8).coerceAtLeast(1)
            val kcal = summary.optInt("intakeKcal", 0)

            views.setTextViewText(R.id.wh_steps, "$steps")
            views.setTextViewText(
                R.id.wh_hr_spo2,
                buildList {
                    hr?.let { add("$it") }
                    spo2?.let { add("$it%") }
                }.joinToString("·").ifBlank { "—" },
            )
            views.setTextViewText(
                R.id.wh_sleep_hrv,
                buildList {
                    if (sleepMin > 0) add(String.format("%.1fh", sleepMin / 60.0))
                    sleepHrv?.let { add("${it}ms") }
                }.joinToString("·").ifBlank { "—" },
            )
            views.setTextViewText(
                R.id.wh_water_kcal,
                if (kcal > 0) "$waterCnt/$waterTarget·$kcal" else "$waterCnt/$waterTarget 杯",
            )

            val segs = root.optJSONArray("segments")
            val recent = mutableListOf<String>()
            if (segs != null && segs.length() > 0) {
                val startIdx = (segs.length() - 2).coerceAtLeast(0)
                for (i in segs.length() - 1 downTo startIdx) {
                    val s = segs.optJSONObject(i) ?: continue
                    val st = s.optString("start", "")
                    val en = s.optString("end", "")
                    val title = s.optString("title", "")
                    if (title.isNotBlank()) {
                        recent.add("$st-$en $title")
                    }
                }
            }
            if (recent.isEmpty()) {
                views.setTextViewText(R.id.wh_tl_1, "今日暂无行为记录")
                views.setViewVisibility(R.id.wh_tl_2, View.GONE)
            } else {
                val suffix = sleepHrv?.let { " · HRV $it" }.orEmpty()
                views.setTextViewText(R.id.wh_tl_1, "${recent[0]}$suffix")
                if (recent.size >= 2) {
                    views.setTextViewText(R.id.wh_tl_2, recent[1])
                    views.setViewVisibility(R.id.wh_tl_2, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.wh_tl_2, View.GONE)
                }
            }
            mgr.updateAppWidget(widgetId, views)
        }
    }
}

/**
 * Widget 6: Dedicated vivo X Fold5 exit rotary wheel widget (4x2 OriginOS atomic widget).
 * Circular ring: 马普托 ⇄ 伦敦 ⇄ 西雅图 ⇄ 智能.
 * Tap left/right neighbor slots to spin the wheel left/right, or tap bottom 4 bezel ticks to jump directly.
 */
class HubXfoldExitWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        val prefs = HubPrefs(context)
        for (id in ids) render(context, mgr, id, prefs)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.wxf_dev_list)
        }
        if (!prefs.hasCredentials()) return
        val pending = goAsync()
        HubWidgetCoordinator.scope.launch {
            try {
                HubWidgetCoordinator.syncAllQuiet(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private fun accentInt(opt: XFoldExitOption): Int = opt.accentHex.toInt()

        fun render(context: Context, mgr: AppWidgetManager, widgetId: Int, prefs: HubPrefs) {
            val views = RemoteViews(context.packageName, R.layout.widget_hub_xfold_exit)
            val quickSheetPi = HubWidgetCoordinator.quickProxySheetPi(context, 6101)
            views.setOnClickPendingIntent(R.id.wxf_header_open, quickSheetPi)
            views.setOnClickPendingIntent(R.id.wxf_slot_center, quickSheetPi)
            views.setOnClickPendingIntent(R.id.wxf_dev_empty, quickSheetPi)
            views.setOnClickPendingIntent(
                R.id.wxf_btn_refresh,
                HubWidgetCoordinator.broadcastPi(
                    context,
                    HubWidgetCoordinator.ACTION_REFRESH,
                    6102,
                ),
            )
            views.setOnClickPendingIntent(
                R.id.wxf_slot_prev,
                HubWidgetCoordinator.broadcastPi(
                    context,
                    HubWidgetCoordinator.ACTION_XFOLD_STEP_PREV,
                    6103,
                ),
            )
            views.setOnClickPendingIntent(
                R.id.wxf_slot_next,
                HubWidgetCoordinator.broadcastPi(
                    context,
                    HubWidgetCoordinator.ACTION_XFOLD_STEP_NEXT,
                    6104,
                ),
            )

            // Top: vertically scrollable device combination-lock tumbler (RemoteCollectionItems on Android 12+)
            HubWidgetCoordinator.bindListAdapter(
                context = context,
                views = views,
                widgetId = widgetId,
                viewId = R.id.wxf_dev_list,
                mode = HubWidgetListService.MODE_PROXY_DEVICES,
                prefs = prefs,
            )
            views.setEmptyView(R.id.wxf_dev_list, R.id.wxf_dev_empty)
            views.setPendingIntentTemplate(
                R.id.wxf_dev_list,
                HubWidgetCoordinator.itemTemplatePi(context, 6110),
            )

            val snap = prefs.loadCachedProxyNetwork()
            val devices = snap?.allDeviceGroups(includeInfra = false).orEmpty()
            val activeName = resolveActiveProxyDeviceName(prefs, snap)
            val curDevIdx = devices.indexOfFirst { it.name == activeName }
            val activeDev = devices.getOrNull(curDevIdx)
            val curDevLabel = activeDev?.let { ProxyNetworkSnapshot.friendlyDeviceName(it.name) } ?: "XFold5"
            views.setTextViewText(R.id.wxf_dev_empty, curDevLabel)
            if (curDevIdx >= 0) {
                views.setScrollPosition(R.id.wxf_dev_list, (curDevIdx - 1).coerceAtLeast(0))
            }

            val rawTarget = activeDev?.now?.takeIf { it.isNotBlank() }
                ?: prefs.cachedXfoldExit.ifBlank { snap?.xfoldCurrentTarget().orEmpty() }
            val matched = XFoldExitOption.fromMihomoTargetOrNull(rawTarget)
            val currentOpt = matched ?: XFoldExitOption.SMART
            val prevOpt = currentOpt.prev()
            val nextOpt = currentOpt.next()

            val note = prefs.cachedXfoldStatusNote
            val modeRaw = snap?.gateway?.mode?.ifBlank { prefs.cachedProxyMode } ?: prefs.cachedProxyMode
            val modeShort = when (modeRaw.lowercase()) {
                "global" -> "全局"
                "direct" -> "直连"
                else -> "规则"
            }
            views.setTextViewText(R.id.wxf_mode_badge, modeShort)

            val leaf = snap?.resolveLeaf(currentOpt.mihomoTarget)
            val leafDelay = leaf?.delayMs?.takeIf { it > 0 }

            // Delay shown cleanly beside the top-right refresh button (NOT inside the exit wheel)
            val delayText = when {
                !prefs.hasCredentials() -> ""
                leafDelay != null -> "${leafDelay}ms"
                leaf?.alive == false -> "离线"
                else -> ""
            }
            views.setTextViewText(R.id.wxf_delay, delayText)
            views.setTextColor(
                R.id.wxf_delay,
                when {
                    leaf?.alive == false -> ContextCompat.getColor(context, R.color.widget_vermilion)
                    leafDelay != null && leafDelay >= 260 -> ContextCompat.getColor(context, R.color.widget_warn)
                    else -> ContextCompat.getColor(context, R.color.widget_ok)
                },
            )

            // Status line shows leaf node / switching note without repeating delay
            val statusText = when {
                !prefs.hasCredentials() -> "未配置网关"
                note.isNotBlank() -> note
                matched == null && rawTarget.isNotBlank() -> ProxyNetworkSnapshot.friendlyExitChip(rawTarget)
                leaf != null -> ProxyNetworkSnapshot.shortNodeName(leaf.leafName).ifBlank { currentOpt.tagline }
                else -> currentOpt.tagline
            }
            views.setTextViewText(R.id.wxf_status, statusText)
            views.setTextColor(
                R.id.wxf_status,
                when {
                    note.contains("失败") -> ContextCompat.getColor(context, R.color.widget_vermilion)
                    note.isNotBlank() -> ContextCompat.getColor(context, R.color.widget_navy)
                    else -> ContextCompat.getColor(context, R.color.widget_muted)
                },
            )

            // Center exit label with colored dot (theme-aware ink color)
            views.setTextViewText(
                R.id.wxf_center_label,
                formatTumblerLabel(
                    currentOpt.shortLabel,
                    accentInt(currentOpt),
                    selected = true,
                    inkColor = ContextCompat.getColor(context, R.color.widget_ink),
                ),
            )
            views.setTextViewText(R.id.wxf_slot_prev, prevOpt.shortLabel)
            views.setTextViewText(R.id.wxf_slot_next, nextOpt.shortLabel)

            mgr.updateAppWidget(widgetId, views)
        }
    }
}
