package com.jason.homehub.band

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.os.Build
import androidx.annotation.RequiresApi
import com.jason.homehub.data.HubPrefs

/**
 * OS-level CompanionDeviceManager (CDM) presence service (Android 12–15 / OriginOS 5).
 *
 * Keeps the app exempt from aggressive background process freezing while the associated
 * Mi Band 11 is in range, and auto-restarts [BandBridgeService] when the band reappears
 * (only when the user has enabled the phone Bluetooth bridge switch).
 */
@RequiresApi(Build.VERSION_CODES.S)
class BandCompanionDeviceService : CompanionDeviceService() {

    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        handleDeviceAppeared()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onDeviceAppeared(address: String) {
        handleDeviceAppeared()
    }

    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        // Keep service loop running with backoff reconnect while user toggle stays enabled
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onDeviceDisappeared(address: String) {
        // No-op: handled by BandBridgeService transport EOF listener
    }

    private fun handleDeviceAppeared() {
        val prefs = HubPrefs(applicationContext)
        if (!prefs.bandBridgeEnabled || !prefs.hasBandConfig()) return
        if (!BandBridgeController.hasBluetoothConnectPermission(applicationContext)) return
        if (!BandBridgeController.state.value.serviceRunning) {
            BandBridgeService.start(applicationContext)
        }
    }
}
