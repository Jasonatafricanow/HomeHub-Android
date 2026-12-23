package com.jason.homehub.widget

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.jason.homehub.R
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.ProxyNetworkSnapshot
import com.jason.homehub.data.XFoldExitOption

class HubWidgetListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_4X2
        return HubListFactory(applicationContext, mode)
    }

    companion object {
        const val EXTRA_MODE = "hub_widget_mode"
        const val MODE_4X2 = "4x2"
        const val MODE_2X1 = "2x1"
        const val MODE_2X3 = "2x3"
        const val MODE_PROXY_DEVICES = "proxy_devices"
        const val MODE_PROXY_EXITS = "proxy_exits"
    }
}

internal data class WidgetRow(
    val stableId: Long,
    val badge: String,
    val badgeColor: Int,
    val title: String,
    val sub: String,
    val openTab: String,
    val openTaskId: String = "",
    val canPromoteNow: Boolean = false,
    val selected: Boolean = false,
)

private val COLOR_INK = Color.parseColor("#1D1D1C")
private val COLOR_MUTED = Color.parseColor("#6E6960")
private val COLOR_ALERT = Color.parseColor("#C2492D")

internal fun isPersonalTodoTitle(title: String): Boolean {
    val t = title.trim()
    return t.isNotEmpty() && !t.contains("开发进度")
}

internal fun resolveActiveProxyDeviceName(prefs: HubPrefs, snap: ProxyNetworkSnapshot?): String {
    val devices = snap?.allDeviceGroups(includeInfra = false).orEmpty()
    val saved = prefs.cachedSelectedProxyDevice
    return devices.firstOrNull { it.name == saved }?.name
        ?: devices.firstOrNull { it.name == XFoldExitOption.XFOLD_GROUP_NAME }?.name
        ?: devices.firstOrNull()?.name
        ?: XFoldExitOption.XFOLD_GROUP_NAME
}

internal fun loadWidgetRows(prefs: HubPrefs, mode: String): List<WidgetRow> {
    if (mode == HubWidgetListService.MODE_PROXY_DEVICES) {
        val pSnap = prefs.loadCachedProxyNetwork()
        val devices = pSnap?.allDeviceGroups(includeInfra = false).orEmpty()
        val activeName = resolveActiveProxyDeviceName(prefs, pSnap)
        return devices.mapIndexed { idx, dev ->
            val opt = XFoldExitOption.fromMihomoTargetOrNull(dev.now)
            WidgetRow(
                stableId = dev.name.hashCode().toLong() * 31L + idx,
                badge = "●",
                badgeColor = opt?.accentHex?.toInt() ?: COLOR_MUTED,
                title = ProxyNetworkSnapshot.friendlyDeviceName(dev.name),
                sub = dev.name,
                openTab = "proxy",
                openTaskId = dev.name,
                selected = dev.name == activeName,
            )
        }
    }
    if (mode == HubWidgetListService.MODE_PROXY_EXITS) {
        val pSnap = prefs.loadCachedProxyNetwork()
        val activeName = resolveActiveProxyDeviceName(prefs, pSnap)
        val activeDev = pSnap?.allDeviceGroups(includeInfra = false)?.firstOrNull { it.name == activeName }
        val rawTarget = activeDev?.now?.takeIf { it.isNotBlank() }
            ?: prefs.cachedXfoldExit.ifBlank { pSnap?.xfoldCurrentTarget().orEmpty() }
        val activeOpt = XFoldExitOption.fromMihomoTarget(rawTarget)
        return XFoldExitOption.entries.map { opt ->
            WidgetRow(
                stableId = 10_000L + opt.ordinal,
                badge = "●",
                badgeColor = opt.accentHex.toInt(),
                title = opt.shortLabel,
                sub = opt.mihomoTarget,
                openTab = "proxy",
                openTaskId = opt.mihomoTarget,
                selected = opt == activeOpt,
            )
        }
    }

    val snap = prefs.loadCachedHub() ?: return emptyList()
    val list = mutableListOf<WidgetRow>()
    if (mode != HubWidgetListService.MODE_2X3) {
        snap.nowSlot?.takeIf { isPersonalTodoTitle(it.title) }?.let { n ->
            list.add(
                WidgetRow(
                    stableId = ("now:${n.id}").hashCode().toLong(),
                    badge = "NOW",
                    badgeColor = COLOR_ALERT,
                    title = n.title,
                    sub = n.dueLabel,
                    openTab = "workbench",
                    openTaskId = n.id,
                ),
            )
        }
    }
    val nextLimit = if (mode == HubWidgetListService.MODE_2X3) 16 else 8
    snap.nextItems.filter { isPersonalTodoTitle(it.title) }.take(nextLimit).forEachIndexed { idx, t ->
        list.add(
            WidgetRow(
                stableId = ("next:${t.id}:$idx").hashCode().toLong(),
                badge = t.priorityLabel,
                badgeColor = COLOR_MUTED,
                title = t.title,
                sub = t.dueLabel,
                openTab = "workbench",
                openTaskId = t.id,
                canPromoteNow = true,
            ),
        )
    }
    return list
}

internal fun formatTumblerLabel(
    title: String,
    dotColor: Int,
    selected: Boolean,
    inkColor: Int = COLOR_INK,
): CharSequence {
    if (!selected) return title
    val text = "● $title"
    return SpannableString(text).apply {
        setSpan(ForegroundColorSpan(dotColor), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(inkColor), 1, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(StyleSpan(Typeface.BOLD), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

internal fun buildWidgetRowRemoteViews(context: Context, mode: String, row: WidgetRow): RemoteViews {
    val inkColor = ContextCompat.getColor(context, R.color.widget_ink)
    val mutedColor = ContextCompat.getColor(context, R.color.widget_muted)
    val fill = Intent().apply {
        putExtra(HubWidgetCoordinator.EXTRA_OPEN_TAB, row.openTab)
        putExtra(HubWidgetCoordinator.EXTRA_TASK_ID, row.openTaskId)
    }
    return when (mode) {
        HubWidgetListService.MODE_PROXY_DEVICES, HubWidgetListService.MODE_PROXY_EXITS -> {
            val op = if (mode == HubWidgetListService.MODE_PROXY_EXITS) {
                HubWidgetCoordinator.OP_SELECT_PROXY_EXIT
            } else {
                HubWidgetCoordinator.OP_SELECT_PROXY_DEV
            }
            val pickFill = Intent().apply {
                putExtra(HubWidgetCoordinator.EXTRA_ITEM_OP, op)
                putExtra(HubWidgetCoordinator.EXTRA_TASK_ID, row.sub)
            }
            RemoteViews(context.packageName, R.layout.widget_item_proxy_dev).apply {
                setTextViewText(R.id.wxf_dev_item, formatTumblerLabel(row.title, row.badgeColor, row.selected, inkColor))
                setTextColor(R.id.wxf_dev_item, if (row.selected) inkColor else mutedColor)
                setInt(
                    R.id.wxf_dev_item,
                    "setBackgroundResource",
                    if (row.selected) R.drawable.widget_drum_win else android.R.color.transparent,
                )
                setOnClickFillInIntent(R.id.wxf_dev_item, pickFill)
            }
        }
        HubWidgetListService.MODE_2X1 -> {
            RemoteViews(context.packageName, R.layout.widget_item_2x1).apply {
                setTextViewText(R.id.w21_item_badge, row.badge)
                setTextColor(R.id.w21_item_badge, row.badgeColor)
                setTextViewText(R.id.w21_item_title, row.title)
                setOnClickFillInIntent(R.id.w21_item_root, fill)
            }
        }
        HubWidgetListService.MODE_2X3 -> {
            val promoteFill = Intent().apply {
                putExtra(HubWidgetCoordinator.EXTRA_OPEN_TAB, row.openTab)
                putExtra(HubWidgetCoordinator.EXTRA_TASK_ID, row.openTaskId)
                putExtra(HubWidgetCoordinator.EXTRA_ITEM_OP, HubWidgetCoordinator.OP_PROMOTE_NOW)
            }
            RemoteViews(context.packageName, R.layout.widget_item_2x3).apply {
                val label = if (!row.canPromoteNow && row.badge.isNotBlank()) "[${row.badge}] ${row.title}" else row.title
                setTextViewText(R.id.w23_item_title, label)
                if (row.sub.isNotBlank()) {
                    setTextViewText(R.id.w23_item_due, row.sub)
                    setViewVisibility(R.id.w23_item_due, View.VISIBLE)
                } else {
                    setViewVisibility(R.id.w23_item_due, View.GONE)
                }
                setOnClickFillInIntent(R.id.w23_item_open, fill)
                if (row.canPromoteNow && row.openTaskId.isNotBlank()) {
                    setViewVisibility(R.id.w23_item_now, View.VISIBLE)
                    setOnClickFillInIntent(R.id.w23_item_now, promoteFill)
                } else {
                    setViewVisibility(R.id.w23_item_now, View.GONE)
                }
            }
        }
        else -> {
            RemoteViews(context.packageName, R.layout.widget_item_4x2).apply {
                setTextViewText(R.id.w42_item_badge, row.badge)
                setTextColor(R.id.w42_item_badge, row.badgeColor)
                setTextViewText(R.id.w42_item_title, row.title)
                setTextViewText(R.id.w42_item_sub, row.sub.ifBlank { "点击打开详情" })
                setOnClickFillInIntent(R.id.w42_item_root, fill)
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
internal fun buildRemoteCollectionItems(context: Context, prefs: HubPrefs, mode: String): RemoteViews.RemoteCollectionItems {
    val rows = loadWidgetRows(prefs, mode)
    val builder = RemoteViews.RemoteCollectionItems.Builder()
        .setHasStableIds(true)
        .setViewTypeCount(1)
    for (row in rows) {
        builder.addItem(row.stableId, buildWidgetRowRemoteViews(context, mode, row))
    }
    return builder.build()
}

private class HubListFactory(
    private val context: Context,
    private val mode: String,
) : RemoteViewsService.RemoteViewsFactory {
    private var rows: List<WidgetRow> = emptyList()

    override fun onCreate() {}

    override fun onDataSetChanged() {
        rows = loadWidgetRows(HubPrefs(context), mode)
    }

    override fun onDestroy() {
        rows = emptyList()
    }

    override fun getCount(): Int = rows.size

    override fun getViewAt(position: Int): RemoteViews {
        val row = rows.getOrNull(position) ?: return getLoadingView()
        return buildWidgetRowRemoteViews(context, mode, row)
    }

    override fun getLoadingView(): RemoteViews = RemoteViews(
        context.packageName,
        when (mode) {
            HubWidgetListService.MODE_PROXY_DEVICES, HubWidgetListService.MODE_PROXY_EXITS -> R.layout.widget_item_proxy_dev
            HubWidgetListService.MODE_2X1 -> R.layout.widget_item_2x1
            HubWidgetListService.MODE_2X3 -> R.layout.widget_item_2x3
            else -> R.layout.widget_item_4x2
        },
    )

    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = rows.getOrNull(position)?.stableId ?: position.toLong()
    override fun hasStableIds(): Boolean = true
}
