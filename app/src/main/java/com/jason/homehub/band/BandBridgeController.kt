package com.jason.homehub.band

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.ComponentName
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.jason.homehub.data.BandMacFormat
import com.jason.homehub.data.BandOfflineRpkQueue
import com.jason.homehub.data.HubPrefs
import dev.miband11.bridge.MiWearCrypto
import dev.miband11.bridge.MiWearSppSession
import dev.miband11.bridge.android.AndroidRfcommProbe
import dev.miband11.bridge.android.BluetoothSocketSppTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

data class BandBridgeSnapshot(
    val serviceRunning: Boolean = false,
    val connected: Boolean = false,
    val probing: Boolean = false,
    val phase: String = "未开启",
    val methodUsed: String = "",
    val batteryLevel: Int? = null,
    val batteryState: Int? = null,
    val rpkAppCount: Int = 0,
    val rpkForwardedCount: Int = 0,
    val rawBinUploadedCount: Int = 0,
    val localVaultCount: Int = 0,
    val localPendingBinCount: Int = 0,
    val notifForwardedCount: Int = 0,
    val notifSuppressedCount: Int = 0,
    val pendingOfflineCount: Int = 0,
    val lastHeartbeatAtMs: Long = 0L,
    val lastRawBinAtMs: Long = 0L,
    val lastError: String = "",
    val probeLog: String = "",
    val cdmAssociated: Boolean = false,
    val notifListenerAuthorized: Boolean = false,
    val locationAuthorized: Boolean = false,
    val activityRecognitionAuthorized: Boolean = false,
    val phoneActivityLabel: String = "",
    val workoutGpsActive: Boolean = false,
    val workoutPaused: Boolean = false,
    val workoutGpsFixes: Int = 0,
    val rawBinSyncing: Boolean = false,
    val lastSyncFeedback: String = "",
    val lastSyncEventSeq: Long = 0L,
    val drivingActive: Boolean = false,
    val carName: String = "",
    val homeStatusLabel: String = "",
)

data class BandProbeSummary(
    val ok: Boolean,
    val methodUsed: String,
    val batteryLevel: Int?,
    val batteryState: Int?,
    val message: String,
    val detailsLog: String,
)

/**
 * Coordinates live runtime state, Android 15 Bluetooth permission checks, one-shot RFCOMM/AuthKey
 * probe verification, and CompanionDeviceManager (CDM) association for Mi Band 11.
 */
object BandBridgeController {
    private val _state = MutableStateFlow(BandBridgeSnapshot())
    val state: StateFlow<BandBridgeSnapshot> = _state.asStateFlow()

    internal fun updateState(transform: (BandBridgeSnapshot) -> BandBridgeSnapshot) {
        _state.update(transform)
    }

    fun hydrateFromPrefs(context: Context, prefs: HubPrefs) {
        val mac = prefs.bandMac
        val cdm = if (mac.isNotEmpty()) isCdmAssociated(context, mac) else false
        if (cdm != prefs.bandCdmAssociated) {
            prefs.bandCdmAssociated = cdm
        }
        val pendingCount = BandOfflineRpkQueue.parse(prefs.bandPendingRpkJson).size
        val notifOk = isNotificationListenerEnabled(context)
        val locOk = hasFineLocationPermission(context)
        val actOk = hasActivityRecognitionPermission(context)
        val vaultStats = runCatching {
            BandLocalRawVault(java.io.File(context.applicationContext.filesDir, "miband_raw_vault")).stats()
        }.getOrDefault(RawVaultStats())
        val homeLabel = HomeContextTracker(HomePresence.fromStored(prefs.bandHomePresence)).statusLabel()
        _state.update { cur ->
            cur.copy(
                methodUsed = cur.methodUsed.ifBlank { prefs.bandLastMethod },
                batteryLevel = cur.batteryLevel ?: prefs.bandLastBattery.takeIf { it in 0..100 },
                probeLog = cur.probeLog.ifBlank { prefs.bandLastProbeLog },
                localVaultCount = vaultStats.archivedCount,
                localPendingBinCount = vaultStats.pendingCount,
                pendingOfflineCount = pendingCount,
                cdmAssociated = cdm,
                notifListenerAuthorized = notifOk,
                locationAuthorized = locOk,
                activityRecognitionAuthorized = actOk,
                carName = prefs.carBtName,
                homeStatusLabel = cur.homeStatusLabel.ifBlank { homeLabel },
            )
        }
    }

    fun isNotificationListenerEnabled(context: Context): Boolean = runCatching {
        val enabled = Settings.Secure.getString(
            context.applicationContext.contentResolver,
            "enabled_notification_listeners",
        ).orEmpty()
        val flat = ComponentName(context.applicationContext, BandNotificationListenerService::class.java)
            .flattenToString()
        enabled.split(':').any { it.equals(flat, ignoreCase = true) || it.startsWith("${context.packageName}/") }
    }.getOrDefault(false)

    fun requiredRuntimePermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context.applicationContext,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasFineLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context.applicationContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

    fun hasActivityRecognitionPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(
            context.applicationContext,
            Manifest.permission.ACTIVITY_RECOGNITION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun getBluetoothAdapter(context: Context): BluetoothAdapter? = runCatching {
        val mgr = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        mgr?.adapter
    }.getOrNull()

    @SuppressLint("MissingPermission")
    fun listBondedDevices(context: Context): List<Pair<String, String>> {
        if (!hasBluetoothConnectPermission(context)) return emptyList()
        val adapter = getBluetoothAdapter(context) ?: return emptyList()
        return runCatching {
            adapter.bondedDevices.orEmpty()
                .map { dev -> (dev.name?.trim().orEmpty().ifBlank { "未知蓝牙设备" }) to dev.address.uppercase() }
                .sortedWith(
                    compareByDescending<Pair<String, String>> { (name, _) ->
                        val low = name.lowercase()
                        low.contains("band") || low.contains("xiaomi") || low.contains("mi ") || low.contains("手环")
                    }.thenBy { it.first },
                )
        }.getOrDefault(emptyList())
    }

    /**
     * One-shot real-device verification on vivo X Fold5:
     * `AndroidRfcommProbe.probeAndConnect()` -> `MiWearSppSession.authenticate()` -> `fetchBattery()`.
     * Never resets or unbinds the band; reuses the existing 16-byte AuthKey.
     */
    suspend fun runProbe(
        context: Context,
        prefs: HubPrefs,
        macInput: String = prefs.bandMac,
        authKeyInput: String = prefs.bandAuthKeyHex,
    ): BandProbeSummary = withContext(Dispatchers.IO) {
        if (_state.value.serviceRunning) {
            return@withContext BandProbeSummary(
                ok = false,
                methodUsed = "busy",
                batteryLevel = _state.value.batteryLevel,
                batteryState = _state.value.batteryState,
                message = "请先关闭常驻蓝牙桥开关后再执行探针测试（避免同时抢占 RFCOMM 通道）",
                detailsLog = "FAIL:bridge-service-running",
            )
        }
        val cleanMac = BandMacFormat.normalize(macInput)
        if (cleanMac.isEmpty()) {
            return@withContext BandProbeSummary(
                ok = false,
                methodUsed = "none",
                batteryLevel = null,
                batteryState = null,
                message = "请先填写有效的手环蓝牙 MAC 地址",
                detailsLog = "FAIL:invalid-mac",
            )
        }
        val authKey = runCatching { MiWearCrypto.parseAuthKey(authKeyInput) }.getOrElse {
            return@withContext BandProbeSummary(
                ok = false,
                methodUsed = "none",
                batteryLevel = null,
                batteryState = null,
                message = "请填写 32 位十六进制（16 字节）现有 AuthKey",
                detailsLog = "FAIL:invalid-authkey",
            )
        }
        if (!hasBluetoothConnectPermission(context)) {
            return@withContext BandProbeSummary(
                ok = false,
                methodUsed = "none",
                batteryLevel = null,
                batteryState = null,
                message = "缺少附近设备（蓝牙连接）权限，请先授权",
                detailsLog = "FAIL:missing-bt-permission",
            )
        }
        val adapter = getBluetoothAdapter(context)
        if (adapter == null || !adapter.isEnabled) {
            return@withContext BandProbeSummary(
                ok = false,
                methodUsed = "none",
                batteryLevel = null,
                batteryState = null,
                message = "请先开启手机蓝牙",
                detailsLog = "FAIL:bluetooth-disabled",
            )
        }

        _state.update { it.copy(probing = true, phase = "探针测试中…", lastError = "") }
        val logLines = mutableListOf<String>()
        logLines.add("Target: $cleanMac (AuthKey ${MiWearCrypto.redactAuthKey(authKey)})")

        try {
            val probe = AndroidRfcommProbe.probeAndConnect(adapter, cleanMac)
            logLines.addAll(probe.log)
            val sock = probe.socket
            if (!probe.ok || sock == null) {
                val detail = logLines.joinToString("\n")
                val errMsg = "RFCOMM 建链失败（确认已停 NAS miband-ble-daemon.service 且手环在附近）"
                prefs.bandLastProbeLog = detail
                _state.update {
                    it.copy(
                        probing = false,
                        phase = "探针未通连",
                        lastError = errMsg,
                        probeLog = detail,
                    )
                }
                return@withContext BandProbeSummary(
                    ok = false,
                    methodUsed = probe.methodUsed,
                    batteryLevel = null,
                    batteryState = null,
                    message = errMsg,
                    detailsLog = detail,
                )
            }

            val phoneModel = Build.MODEL?.trim().orEmpty().ifBlank { "Android-Bridge" }
            val session = MiWearSppSession(
                transport = BluetoothSocketSppTransport(sock),
                authKey = authKey,
                phoneName = phoneModel,
                phoneApiLevel = Build.VERSION.SDK_INT.toFloat(),
            )
            session.use { s ->
                s.authenticate(timeoutMs = 12_000L)
                logLines.add("OK:authenticate (SPPv2 HKDF+CCM)")
                val bat = runCatching { s.fetchBattery(timeoutMs = 6_000L) }.getOrNull()
                if (bat?.level != null) {
                    logLines.add("OK:fetchBattery level=${bat.level}% state=${bat.state}")
                } else {
                    logLines.add("WARN:fetchBattery returned null")
                }
                val detail = logLines.joinToString("\n")
                prefs.bandLastMethod = probe.methodUsed
                bat?.level?.let { prefs.bandLastBattery = it }
                prefs.bandLastProbeLog = detail
                val okMsg = buildString {
                    append("通连成功（${probe.methodUsed}）")
                    if (bat?.level != null) append(" · 电量 ${bat.level}%")
                }
                _state.update {
                    it.copy(
                        probing = false,
                        phase = "探针已通连",
                        methodUsed = probe.methodUsed,
                        batteryLevel = bat?.level ?: it.batteryLevel,
                        batteryState = bat?.state,
                        lastError = "",
                        probeLog = detail,
                    )
                }
                BandProbeSummary(
                    ok = true,
                    methodUsed = probe.methodUsed,
                    batteryLevel = bat?.level,
                    batteryState = bat?.state,
                    message = okMsg,
                    detailsLog = detail,
                )
            }
        } catch (e: Exception) {
            val reason = e.cause?.message ?: e.message ?: e.javaClass.simpleName
            logLines.add("FAIL:session (${e.javaClass.simpleName}: $reason)")
            val detail = logLines.joinToString("\n")
            val errMsg = when {
                reason.contains("AuthKey", ignoreCase = true) || e is SecurityException ->
                    "AuthKey 校验未通过，请核对 16 字节密钥"
                else -> "握手/读取电量失败：$reason"
            }
            prefs.bandLastProbeLog = detail
            _state.update {
                it.copy(
                    probing = false,
                    phase = "探针失败",
                    lastError = errMsg,
                    probeLog = detail,
                )
            }
            BandProbeSummary(
                ok = false,
                methodUsed = "failed",
                batteryLevel = null,
                batteryState = null,
                message = errMsg,
                detailsLog = detail,
            )
        }
    }

    @Suppress("DEPRECATION")
    fun isCdmAssociated(context: Context, mac: String): Boolean {
        val cleanMac = BandMacFormat.normalize(mac)
        if (cleanMac.isEmpty()) return false
        return runCatching {
            val cdm = context.applicationContext.getSystemService(Context.COMPANION_DEVICE_SERVICE)
                as? CompanionDeviceManager ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.myAssociations.any { info ->
                    BandMacFormat.normalize(info.deviceMacAddress?.toString().orEmpty()) == cleanMac
                }
            } else {
                cdm.associations.any { addr -> BandMacFormat.normalize(addr) == cleanMac }
            }
        }.getOrDefault(false)
    }

    fun startObservingPresenceIfAssociated(context: Context, mac: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val cleanMac = BandMacFormat.normalize(mac)
        if (cleanMac.isEmpty() || !isCdmAssociated(context, cleanMac)) return false
        return runCatching {
            val cdm = context.applicationContext.getSystemService(Context.COMPANION_DEVICE_SERVICE)
                as? CompanionDeviceManager ?: return false
            cdm.startObservingDevicePresence(cleanMac)
            true
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    fun requestCompanionAssociation(
        context: Context,
        mac: String,
        onIntentSender: (IntentSender) -> Unit,
        onFinished: (Boolean, String) -> Unit,
    ) {
        val cleanMac = BandMacFormat.normalize(mac)
        if (cleanMac.isEmpty()) {
            onFinished(false, "请先填写有效的手环 MAC 地址")
            return
        }
        val cdm = runCatching {
            context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager
        }.getOrNull()
        if (cdm == null) {
            onFinished(false, "当前系统不支持 CompanionDeviceManager")
            return
        }
        if (isCdmAssociated(context, cleanMac)) {
            startObservingPresenceIfAssociated(context, cleanMac)
            _state.update { it.copy(cdmAssociated = true) }
            onFinished(true, "已绑定伴侣设备（CDM 保活已激活）")
            return
        }
        runCatching {
            val filter = BluetoothDeviceFilter.Builder()
                .setAddress(cleanMac)
                .build()
            val req = AssociationRequest.Builder()
                .addDeviceFilter(filter)
                .setSingleDevice(true)
                .build()
            val callback = object : CompanionDeviceManager.Callback() {
                override fun onAssociationPending(intentSender: IntentSender) {
                    onIntentSender(intentSender)
                }

                override fun onDeviceFound(chooserLauncher: IntentSender) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        onIntentSender(chooserLauncher)
                    }
                }

                override fun onFailure(error: CharSequence?) {
                    onFinished(false, "伴侣设备绑定失败：${error ?: "未找到设备（请确认手环已与本机蓝牙配对）"}")
                }
            }
            cdm.associate(req, callback, null)
        }.onFailure { err ->
            onFinished(false, "伴侣设备绑定不可用：${err.message ?: err.javaClass.simpleName}")
        }
    }
}
