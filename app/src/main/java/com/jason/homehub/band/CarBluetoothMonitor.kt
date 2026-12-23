package com.jason.homehub.band

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.jason.homehub.data.BandMacFormat
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.widget.HubWidgetCoordinator
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-permission-overhead passive Car Bluetooth monitor attached to [BandBridgeService].
 *
 * Uses existing `BLUETOOTH_CONNECT` permission (no extra pairing or audio hijacking): listens to
 * Android system `ACTION_ACL_CONNECTED` / `ACTION_ACL_DISCONNECTED` broadcasts for the user's
 * configured Car Bluetooth MAC (`prefs.carBtMac`), emitting `car_bt_connect` / `car_bt_disconnect`
 * events to NAS All-Day Timeline, updating OriginOS desktop widgets (`驾车中`), and recording the
 * last-known parking coordinates on disconnect when location permission is available.
 */
class CarBluetoothMonitor(
    private val context: Context,
    private val prefs: HubPrefs,
    private val onTimelineEvent: (PendingTimelineEvent) -> Unit,
    private val onCarDisconnected: () -> Unit,
) {
    private val registered = AtomicBoolean(false)

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val targetMac = BandMacFormat.normalize(prefs.carBtMac)
            if (targetMac.isEmpty()) return

            val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            } ?: return

            val mac = BandMacFormat.normalize(dev.address.orEmpty())
            if (mac != targetMac) return

            val carLabel = prefs.carBtName.ifBlank {
                runCatching { dev.name.orEmpty() }.getOrDefault("").ifBlank { "车载蓝牙" }
            }
            val nowMs = System.currentTimeMillis()
            when (action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    Log.i(TAG, "Car Bluetooth connected: $carLabel ($mac)")
                    BandBridgeController.updateState { it.copy(drivingActive = true, carName = carLabel) }
                    HubWidgetCoordinator.renderAllFromCache(context)
                    onTimelineEvent(
                        PendingTimelineEvent(
                            tsMs = nowMs,
                            kind = KIND_CAR_CONNECT,
                            label = "car_bt",
                            place = carLabel,
                        ),
                    )
                }

                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    Log.i(TAG, "Car Bluetooth disconnected: $carLabel ($mac)")
                    BandBridgeController.updateState { it.copy(drivingActive = false) }
                    val parkedLoc = getCachedParkingLocation()
                    if (parkedLoc != null) {
                        prefs.lastParkedLat = parkedLoc.latitude.toFloat()
                        prefs.lastParkedLon = parkedLoc.longitude.toFloat()
                        prefs.lastParkedAtMs = nowMs
                        Log.i(TAG, "Recorded parking spot: %.5f, %.5f".format(parkedLoc.latitude, parkedLoc.longitude))
                    }
                    HubWidgetCoordinator.renderAllFromCache(context)
                    onTimelineEvent(
                        PendingTimelineEvent(
                            tsMs = nowMs,
                            kind = KIND_CAR_DISCONNECT,
                            label = "car_bt",
                            place = carLabel,
                            lat = parkedLoc?.latitude,
                            lon = parkedLoc?.longitude,
                        ),
                    )
                    onCarDisconnected()
                }
            }
        }
    }

    fun start() {
        if (!registered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        runCatching {
            ContextCompat.registerReceiver(
                context.applicationContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
        }.onFailure { err ->
            registered.set(false)
            Log.w(TAG, "Failed to register CarBluetoothMonitor: ${err.message}")
        }
    }

    fun stop() {
        if (!registered.compareAndSet(true, false)) return
        runCatching { context.applicationContext.unregisterReceiver(receiver) }
        BandBridgeController.updateState { it.copy(drivingActive = false) }
    }

    @SuppressLint("MissingPermission")
    private fun getCachedParkingLocation(): Location? {
        if (!BandBridgeController.hasFineLocationPermission(context)) return null
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null
        val now = System.currentTimeMillis()
        val candidates = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull { p ->
            runCatching { lm.getLastKnownLocation(p) }.getOrNull()
        }.filter { (now - it.time) in 0L..10L * 60_000L }
        return candidates.minByOrNull { it.accuracy }
    }

    companion object {
        private const val TAG = "CarBluetoothMonitor"
        const val KIND_CAR_CONNECT = "car_bt_connect"
        const val KIND_CAR_DISCONNECT = "car_bt_disconnect"
    }
}
