package com.jason.homehub.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.jason.homehub.MainActivity
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.nextProxyMode
import com.jason.homehub.data.proxyModeZh
import com.jason.homehub.ui.QuickAddActivity
import com.jason.homehub.widget.HubWidgetCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun TileService.launchCompat(intent: Intent, reqCode: Int) {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val pi = PendingIntent.getActivity(this, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        startActivityAndCollapse(pi)
    } else {
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}

class HubQuickAddTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = "快速记入"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "中枢待办"
            updateTile()
        }
    }

    override fun onClick() {
        launchCompat(Intent(this, QuickAddActivity::class.java), 9101)
    }
}

class HubReviewTileService : TileService() {
    override fun onStartListening() {
        val snap = HubPrefs(this).loadCachedHub()
        val n = snap?.counts?.totalBossPending ?: 0
        qsTile?.apply {
            state = if (n > 0) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "待办验收"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = if (n > 0) "$n 项待拍板" else "已清零"
            updateTile()
        }
    }

    override fun onClick() {
        val i = Intent(this, MainActivity::class.java).apply { putExtra("open_tab", "workbench") }
        launchCompat(i, 9102)
    }
}

class HubProxyTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        val mode = HubPrefs(this).cachedProxyMode
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = "代理 · ${proxyModeZh(mode)}"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "点按轮切"
            updateTile()
        }
    }

    override fun onClick() {
        val prefs = HubPrefs(this)
        if (!prefs.hasCredentials()) {
            launchCompat(Intent(this, MainActivity::class.java).apply { putExtra("open_tab", "proxy") }, 9103)
            return
        }
        val target = nextProxyMode(prefs.cachedProxyMode)
        qsTile?.apply {
            label = "切换至 ${proxyModeZh(target)}"
            updateTile()
        }
        scope.launch {
            val result = HubGatewayClient(applicationContext, prefs).switchProxyMode(target)
            HubWidgetCoordinator.renderAllFromCache(applicationContext)
            result
                .onSuccess { switched ->
                    withContext(Dispatchers.Main) {
                        qsTile?.apply {
                            state = Tile.STATE_ACTIVE
                            label = "代理 · ${proxyModeZh(switched)}"
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "已切换"
                            updateTile()
                        }
                    }
                }
                .onFailure { err ->
                    val reason = err.message?.takeIf { it.isNotBlank() } ?: "网络不可达"
                    withContext(Dispatchers.Main) {
                        qsTile?.apply {
                            state = Tile.STATE_INACTIVE
                            label = "代理 · ${proxyModeZh(prefs.cachedProxyMode)}"
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "切换失败"
                            updateTile()
                        }
                        Toast.makeText(applicationContext, "代理切换失败：$reason", Toast.LENGTH_SHORT).show()
                    }
                }
        }
    }
}
