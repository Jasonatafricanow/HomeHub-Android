package com.jason.homehub.band

import android.app.Notification
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.jason.homehub.data.HubPrefs

/**
 * Lightweight Android NotificationListenerService forwarding phone alerts (WeChat, Telegram,
 * calls, SMS, etc.) to Mi Band 11 through [BandBridgeService] when enabled by the user.
 */
class BandNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val prefs = HubPrefs(applicationContext)
        if (!prefs.bandNotifForwardEnabled) return
        if (!BandBridgeService.isConnected()) return

        val n = sbn.notification ?: return
        val extras = n.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val body = bigText.ifBlank { text }

        val flags = n.flags
        val isOngoing = (flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isCall = n.category == Notification.CATEGORY_CALL
        val channelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) n.channelId.orEmpty() else ""

        val pkg = sbn.packageName.orEmpty()
        val fallbackLabel = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault("")

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isPhoneScreenOn = runCatching { pm?.isInteractive == true }.getOrDefault(false)

        val decision = BandNotificationFilter.evaluateWithDecision(
            packageName = pkg,
            title = title,
            body = body,
            isOngoing = isOngoing,
            isGroupSummary = isGroupSummary,
            isCallCategory = isCall,
            forwardAllApps = prefs.bandNotifForwardAllApps,
            fallbackAppLabel = fallbackLabel,
            isPhoneScreenOn = isPhoneScreenOn,
            channelId = channelId,
        )
        val payload = decision.payload
        if (payload == null) {
            if (decision.dropReason != NotificationDropReason.IGNORED) {
                BandBridgeController.updateState {
                    it.copy(notifSuppressedCount = it.notifSuppressedCount + 1)
                }
                Log.d("BandNotifListener", "Suppressed wrist notification (${decision.dropReason}): $pkg")
            }
            return
        }

        BandBridgeService.forwardPhoneNotification(payload)
    }
}
