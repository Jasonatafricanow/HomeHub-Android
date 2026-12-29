package com.jason.homehub.band

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.jason.homehub.MainActivity
import com.jason.homehub.R
import com.jason.homehub.data.BandMacFormat
import com.jason.homehub.data.BandOfflineRpkQueue
import com.jason.homehub.data.BandOutboxCommand
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.health.HealthConnectSyncManager
import com.jason.homehub.health.HealthConnectSyncWorker
import com.jason.homehub.widget.HubWidgetCoordinator
import dev.miband11.bridge.MiWearCrypto
import dev.miband11.bridge.MiWearProto
import dev.miband11.bridge.MiWearSppSession
import dev.miband11.bridge.SppTransport
import dev.miband11.bridge.android.AndroidRfcommProbe
import dev.miband11.bridge.android.BluetoothSocketSppTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Headless `connectedDevice` foreground service bridging Mi Band 11 BT Classic SPPv2 to NAS
 * `/_miband/api/mobile/band/{rpk,raw-bin,heartbeat}` with zero business logic on Android.
 */
class BandBridgeService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rpkQueueMutex = Mutex()
    private val notifIdGen = AtomicInteger(((System.currentTimeMillis() / 1000L) and 0x7FFFL).toInt().coerceAtLeast(1000))

    private lateinit var prefs: HubPrefs
    private lateinit var client: HubGatewayClient
    private lateinit var localRawVault: BandLocalRawVault
    private lateinit var homeContextMonitor: HomeContextMonitor
    private lateinit var workoutGpsBridge: BandWorkoutGpsBridge
    private lateinit var carBluetoothMonitor: CarBluetoothMonitor
    private lateinit var phoneScreenMonitor: PhoneScreenMonitor
    private lateinit var phoneActivityMonitor: PhoneActivityMonitor
    private var mainLoopJob: Job? = null
    private val spo2Lock = Any()
    private var spo2AutoCloseJob: Job? = null
    private var wakeCatchupJob: Job? = null
    @Volatile private var activeSession: MiWearSppSession? = null
    @Volatile private var spo2AutoCloseDeadlineElapsedMs: Long = 0L
    @Volatile private var closeSpo2OnTeardown: Boolean = false
    @Volatile private var lastBatteryPollAtMs: Long = 0L
    @Volatile private var lastRawBinSyncAtMs: Long = 0L
    @Volatile private var lastPastScanAtMs: Long = 0L
    @Volatile private var lastPastScanDayKey: String = ""

    override fun onCreate() {
        super.onCreate()
        prefs = HubPrefs(applicationContext)
        client = HubGatewayClient(applicationContext, prefs)
        localRawVault = BandLocalRawVault(java.io.File(applicationContext.filesDir, "miband_raw_vault"))
        homeContextMonitor = HomeContextMonitor(applicationContext, prefs, client, serviceScope)
        workoutGpsBridge = BandWorkoutGpsBridge(
            context = applicationContext,
            scope = serviceScope,
            sessionProvider = { activeSession },
            onWorkoutFinished = {
                val s = activeSession
                if (s != null && s.isAuthenticated) {
                    serviceScope.launch { syncRawBinsOnce(s, manual = true, forceIncludePast = true) }
                }
            },
        )
        carBluetoothMonitor = CarBluetoothMonitor(
            context = applicationContext,
            prefs = prefs,
            onTimelineEvent = { ev -> homeContextMonitor.enqueueExternalEvent(ev) },
            onCarDisconnected = {
                serviceScope.launch {
                    val s = activeSession
                    if (s != null && s.isAuthenticated) {
                        syncRawBinsOnce(s, forceIncludePast = true)
                    }
                    runCatching { HubWidgetCoordinator.syncAllQuiet(applicationContext) }
                }
            },
        )
        phoneScreenMonitor = PhoneScreenMonitor(
            context = applicationContext,
            scope = serviceScope,
            onTimelineEvent = { ev -> homeContextMonitor.enqueueExternalEvent(ev, flushNow = false) },
            onScreenInteractiveChanged = { isScreenOn, prevDurationMs, nowMs ->
                if (isScreenOn && BandRadioPowerPolicy.shouldTriggerWakeCatchupSync(prevDurationMs, lastRawBinSyncAtMs, nowMs)) {
                    val s = activeSession
                    if (s != null && s.isAuthenticated) {
                        wakeCatchupJob?.cancel()
                        wakeCatchupJob = serviceScope.launch {
                            delay(5_000L)
                            val live = activeSession
                            if (live != null && live.isAuthenticated) {
                                Log.i(TAG, "Wake catch-up raw-bin sync after ${prevDurationMs / 60_000L}m screen-off")
                                syncRawBinsOnce(live, manual = false, forceIncludePast = true)
                            }
                        }
                    }
                }
            },
        )
        phoneActivityMonitor = PhoneActivityMonitor(
            context = applicationContext,
            onTimelineEvent = { ev -> homeContextMonitor.enqueueExternalEvent(ev, flushNow = false) },
        )
        activeInstance.set(this)
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBridgeCleanly()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_SYNC_RAW_BIN) {
            val s = activeSession
            if (s != null && s.isAuthenticated) {
                serviceScope.launch { syncRawBinsOnce(s, manual = true, forceIncludePast = true) }
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_CLOSE_SPO2_WINDOW) {
            if (mainLoopJob?.isActive != true) {
                stopSelf()
                return START_NOT_STICKY
            }
            val wl = runCatching {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HomeHub:Spo2AutoClose")?.apply {
                    setReferenceCounted(false)
                    acquire(10_000L)
                }
            }.getOrNull()
            val closeJob = serviceScope.launch {
                try {
                    closeSpo2WindowIfDue(expectedDeadlineElapsed = null, source = "alarm")
                } finally {
                    runCatching { if (wl?.isHeld == true) wl.release() }
                }
            }
            closeJob.invokeOnCompletion {
                runCatching { if (wl?.isHeld == true) wl.release() }
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_TEST_NOTIF) {
            pushPhoneNotification(
                WristNotificationPayload(
                    packageName = "nodomain.freeyourgadget.gadgetbridge",
                    appName = "中枢测试",
                    title = "通知转发测试",
                    body = "如果你看到这条消息，说明手机通知已直通小米手环 11！",
                ),
            )
            return START_STICKY
        }

        if (!BandBridgeController.hasBluetoothConnectPermission(this)) {
            prefs.bandBridgeEnabled = false
            BandBridgeController.updateState {
                it.copy(
                    serviceRunning = false,
                    connected = false,
                    phase = "缺少蓝牙权限",
                    lastError = "请先授予附近设备（蓝牙）权限后再开启蓝牙桥",
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val cleanMac = BandMacFormat.normalize(prefs.bandMac)
        val authKey = runCatching { MiWearCrypto.parseAuthKey(prefs.bandAuthKeyHex) }.getOrNull()
        if (cleanMac.isEmpty() || authKey == null) {
            prefs.bandBridgeEnabled = false
            BandBridgeController.updateState {
                it.copy(
                    serviceRunning = false,
                    connected = false,
                    phase = "配置不完整",
                    lastError = "请先配置手环 MAC 与 16 字节 AuthKey",
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val fgStarted = runCatching {
            val notif = buildNotification("连接中…", "准备连接小米手环 11 ($cleanMac)")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val hasLoc = BandBridgeController.hasFineLocationPermission(this)
                val fgsType = if (hasLoc) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                }
                runCatching { startForeground(NOTIF_ID, notif, fgsType) }
                    .getOrElse { startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
            } else {
                startForeground(NOTIF_ID, notif)
            }
        }.isSuccess
        if (!fgStarted) {
            prefs.bandBridgeEnabled = false
            BandBridgeController.updateState {
                it.copy(
                    serviceRunning = false,
                    connected = false,
                    phase = "前台服务启动受限",
                    lastError = "系统拒绝启动 connectedDevice 前台服务，请检查蓝牙权限与伴侣设备绑定",
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }

        BandBridgeController.startObservingPresenceIfAssociated(this, cleanMac)
        homeContextMonitor.start()
        carBluetoothMonitor.start()
        phoneScreenMonitor.start()
        phoneActivityMonitor.start()
        BandBridgeController.updateState {
            it.copy(
                serviceRunning = true,
                phase = if (it.connected) it.phase else "正在连接手环…",
                lastError = "",
                cdmAssociated = BandBridgeController.isCdmAssociated(this, cleanMac),
                pendingOfflineCount = BandOfflineRpkQueue.parse(prefs.bandPendingRpkJson).size,
            )
        }

        if (mainLoopJob == null || mainLoopJob?.isActive != true) {
            mainLoopJob = serviceScope.launch {
                runConnectionLoop(cleanMac, authKey)
            }
        }
        return START_STICKY
    }

    private suspend fun runConnectionLoop(mac: String, authKey: ByteArray) {
        var backoffMs = 5_000L
        val appVer = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        }.getOrDefault("1.4.0").ifBlank { "1.4.0" }
        val hostName = Build.MODEL?.trim().orEmpty().ifBlank { "Android-Bridge" }

        while (serviceScope.isActive && prefs.bandBridgeEnabled) {
            val adapter = BandBridgeController.getBluetoothAdapter(this)
            if (adapter == null || !adapter.isEnabled) {
                BandBridgeController.updateState {
                    it.copy(connected = false, phase = "等待蓝牙开启…", lastError = "手机蓝牙未开启")
                }
                updateNotification("等待蓝牙开启", "开启蓝牙后将自动重连手环")
                delay(15_000L)
                continue
            }

            BandBridgeController.updateState {
                it.copy(connected = false, phase = "RFCOMM 连接中…", lastError = "")
            }
            updateNotification("正在连接小米手环 11", "尝试建立 SPPv2 通道…")

            val probe = runCatching { AndroidRfcommProbe.probeAndConnect(adapter, mac) }.getOrNull()
            val sock = probe?.socket
            if (probe == null || !probe.ok || sock == null) {
                val err = probe?.log?.lastOrNull() ?: "RFCOMM 连接失败"
                BandBridgeController.updateState {
                    it.copy(
                        connected = false,
                        phase = "重连等待（${backoffMs / 1000}s）",
                        lastError = "未连上手环：$err",
                    )
                }
                updateNotification("等待重连小米手环 11", "将在 ${backoffMs / 1000} 秒后重试")
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(60_000L)
                continue
            }

            val disconnectSignal = CompletableDeferred<Unit>()
            val transport = NotifyingSppTransport(BluetoothSocketSppTransport(sock)) {
                disconnectSignal.complete(Unit)
            }

            var session: MiWearSppSession? = null
            var heartbeatJob: Job? = null
            var rawBinJob: Job? = null

            try {
                lateinit var createdSession: MiWearSppSession
                createdSession = MiWearSppSession(
                    transport = transport,
                    authKey = authKey,
                    phoneName = hostName,
                    phoneApiLevel = Build.VERSION.SDK_INT.toFloat(),
                    onWearRpkMessage = { ref, payload ->
                        // Dispatch off the SPPv2 RX thread so ACK frames return immediately (<1ms)
                        serviceScope.launch {
                            handleIncomingWearRpk(createdSession, ref, payload)
                        }
                        null
                    },
                    onWorkoutOpen = { req ->
                        workoutGpsBridge.onWorkoutOpen(req)
                    },
                    onWorkoutStatus = { ev ->
                        workoutGpsBridge.onWorkoutStatus(ev)
                    },
                    onWorkoutLiveStats = { st ->
                        workoutGpsBridge.onWorkoutLiveStats(st)
                    },
                    onDiagnosticLog = { msg ->
                        Log.i(TAG, msg)
                    },
                )
                session = createdSession
                activeSession = createdSession

                createdSession.authenticate(timeoutMs = 12_000L)
                Log.i(TAG, "SPPv2 authenticated via ${probe.methodUsed}!")
                backoffMs = 5_000L
                prefs.bandLastMethod = probe.methodUsed
                prefs.bandLastProbeLog = ""

                // Ensure band screen wakes on incoming notifications (Mi Band 11 defaults this off; DEV_LOG #23)
                runCatching { createdSession.setNotificationScreenOn(true) }
                    .onFailure { Log.w(TAG, "setNotificationScreenOn failed: ${it.message}") }

                // Reconnect GET_SPO2 patrol: any BT disconnect terminates an in-flight rest window,
                // so always force sticky high-drain all-day SpO2 (mode=2) back to mode=0 (OFF) on reconnect.
                runCatching {
                    val curSpo2 = createdSession.getSpo2Mode(timeoutMs = 3_500L)
                    Log.i(TAG, "Reconnect GET_SPO2 patrol: mode=$curSpo2")
                    if (curSpo2 == 2) {
                        createdSession.setSpo2Mode(0)
                        synchronized(spo2Lock) {
                            spo2AutoCloseDeadlineElapsedMs = 0L
                            cancelLocalSpo2AutoCloseLocked()
                        }
                        Log.w(TAG, "Reconnect GET_SPO2 patrol: sticky mode=2 detected -> forced mode=0 (OFF)")
                    } else if (curSpo2 != null && spo2AutoCloseDeadlineElapsedMs > 0L) {
                        synchronized(spo2Lock) {
                            spo2AutoCloseDeadlineElapsedMs = 0L
                            cancelLocalSpo2AutoCloseLocked()
                        }
                    }
                }.onFailure { Log.w(TAG, "GET_SPO2 patrol skipped: ${it.message}") }

                val initBat = runCatching { createdSession.fetchBattery(timeoutMs = 5_000L) }.getOrNull()
                Log.i(TAG, "Initial battery=${initBat?.level}% state=${initBat?.state}")
                if (initBat?.level != null) {
                    prefs.bandLastBattery = initBat.level
                    lastBatteryPollAtMs = System.currentTimeMillis()
                }
                val rpkApps = runCatching { createdSession.fetchRpkList(timeoutMs = 5_000L) }.getOrDefault(emptyList())
                Log.i(TAG, "RPK apps count=${rpkApps.size}")

                BandBridgeController.updateState {
                    it.copy(
                        serviceRunning = true,
                        connected = true,
                        phase = "已连接（${probe.methodUsed}）",
                        methodUsed = probe.methodUsed,
                        batteryLevel = initBat?.level ?: it.batteryLevel,
                        batteryState = initBat?.state,
                        rpkAppCount = rpkApps.size,
                        lastError = "",
                        probeLog = "",
                    )
                }
                val batLabel = initBat?.level?.let { "电量 $it%" } ?: "已认证"
                updateNotification("小米手环 11 · 已连接", "$batLabel · 透传桥运行中")

                // Task 1: HTTP-only heartbeat + NAS outbox poll (every 3 min; ZERO BT Classic traffic
                // unless battery cache is stale beyond fallback threshold — battery normally piggybacks
                // onto `raw-bin` sync windows to keep the band in BR/EDR Sniff Subrating).
                heartbeatJob = serviceScope.launch {
                    while (isActive && !disconnectSignal.isCompleted) {
                        drainOfflineRpkQueue()
                        drainLocalRawVault()
                        runCatching { homeContextMonitor.evaluateAndFlush("heartbeat") }

                        val loopNowMs = System.currentTimeMillis()
                        val loopElapsedMs = SystemClock.elapsedRealtime()
                        if (spo2AutoCloseDeadlineElapsedMs > 0L && loopElapsedMs >= spo2AutoCloseDeadlineElapsedMs) {
                            closeSpo2WindowIfDue(expectedDeadlineElapsed = null, source = "heartbeat_guard")
                        }

                        val isQuiet = BandRadioPowerPolicy.isQuietSleepMode(
                            isScreenOn = phoneScreenMonitor.isScreenOnNow(),
                            screenOffSinceMs = phoneScreenMonitor.screenOffSinceMs(),
                            nowMs = loopNowMs,
                        )
                        val bat = if (BandRadioPowerPolicy.shouldPollBatteryInHeartbeat(lastBatteryPollAtMs, isQuiet, loopNowMs)) {
                            runCatching { createdSession.fetchBattery(timeoutMs = 5_000L) }.getOrNull().also { b ->
                                if (b?.level != null) {
                                    lastBatteryPollAtMs = System.currentTimeMillis()
                                    prefs.bandLastBattery = b.level
                                }
                            }
                        } else {
                            null
                        }
                        val batLevel = bat?.level ?: BandBridgeController.state.value.batteryLevel

                        val snap = BandBridgeController.state.value
                        client.sendBandHeartbeat(
                            host = hostName,
                            appVersion = appVer,
                            connected = true,
                            battery = batLevel,
                            mac = mac,
                            notifForwardedCount = snap.notifForwardedCount,
                            notifSuppressedCount = snap.notifSuppressedCount,
                        ).onSuccess { hb ->
                            val nowMs = System.currentTimeMillis()
                            BandBridgeController.updateState {
                                it.copy(
                                    batteryLevel = batLevel,
                                    batteryState = bat?.state ?: it.batteryState,
                                    lastHeartbeatAtMs = nowMs,
                                    lastError = "",
                                )
                            }
                            val liveBatLabel = batLevel?.let { "电量 $it%" } ?: "在线"
                            updateNotification("小米手环 11 · 已连接", "$liveBatLabel · 透传桥运行中")
                            executeOutboxCommands(createdSession, hb.commands)
                        }.onFailure { err ->
                            BandBridgeController.updateState {
                                it.copy(lastError = "心跳失败：${err.message ?: "网络异常"}")
                            }
                        }

                        delay(HEARTBEAT_INTERVAL_MS)
                    }
                }

                // Task 2: Raw `.bin` paginated sync -> NAS -> safe ACK (15s after connect, then 20m active / 45m quiet)
                rawBinJob = serviceScope.launch {
                    delay(15_000L)
                    var firstRun = true
                    while (isActive && !disconnectSignal.isCompleted) {
                        syncRawBinsOnce(createdSession, manual = false, forceIncludePast = firstRun)
                        firstRun = false
                        val nextDelayMs = BandRadioPowerPolicy.nextRawBinDelayMs(
                            isScreenOn = phoneScreenMonitor.isScreenOnNow(),
                            screenOffSinceMs = phoneScreenMonitor.screenOffSinceMs(),
                            nowMs = System.currentTimeMillis(),
                        )
                        delay(nextDelayMs)
                    }
                }

                // Suspend until Bluetooth socket closes or service stops
                disconnectSignal.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = e.cause?.message ?: e.message ?: e.javaClass.simpleName
                Log.w(TAG, "Session loop exception: ${e.javaClass.simpleName}: $reason")
                BandBridgeController.updateState {
                    it.copy(
                        connected = false,
                        phase = "连接中断，准备重连",
                        lastError = "会话异常：$reason",
                    )
                }
            } finally {
                heartbeatJob?.cancel()
                rawBinJob?.cancel()
                wakeCatchupJob?.cancel()
                val shouldCloseSpo2 = synchronized(spo2Lock) {
                    val flag = closeSpo2OnTeardown
                    closeSpo2OnTeardown = false
                    cancelLocalSpo2AutoCloseLocked()
                    flag
                }
                if (shouldCloseSpo2 && !disconnectSignal.isCompleted && session?.isAuthenticated == true) {
                    runCatching {
                        session.setSpo2Mode(0)
                        Log.i(TAG, "SmartSpO2 closed mode=0 cleanly before socket teardown")
                        // Brief drain pause so BT RFCOMM flushes the mode=0 frame before DLC teardown
                        runCatching { Thread.sleep(150L) }
                    }.onFailure { err ->
                        Log.w(TAG, "SmartSpO2 teardown close failed: ${err.message}")
                    }
                }
                activeSession = null
                runCatching { session?.close() }
                runCatching { transport.close() }
                workoutGpsBridge.onDisconnected()
                BandBridgeController.updateState { it.copy(connected = false) }
            }

            if (serviceScope.isActive && prefs.bandBridgeEnabled) {
                updateNotification("小米手环 11 · 连接已断开", "将在 ${backoffMs / 1000} 秒后自动重连")
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(60_000L)
            }
        }
    }

    private suspend fun handleIncomingWearRpk(
        session: MiWearSppSession,
        ref: MiWearProto.RpkAppRef,
        payloadBytes: ByteArray,
    ) {
        val rawPayloadText = payloadBytes.toString(Charsets.UTF_8)
        val enqueueTs = System.currentTimeMillis()
        val (payloadText, eventId) = BandOfflineRpkQueue.prepareMutationPayload(
            packageId = ref.appId,
            payloadText = rawPayloadText,
            nowMs = enqueueTs,
        )
        val res = client.proxyBandRpk(ref.appId, payloadText, eventId = eventId)
        res.onSuccess { proxy ->
            for (reply in proxy.replies) {
                val replyRef = if (reply.packageId == ref.appId) {
                    ref
                } else {
                    session.rpkApps.firstOrNull { it.appId == reply.packageId } ?: MiWearProto.RpkAppRef(reply.packageId)
                }
                runCatching { session.sendRpkMessage(replyRef, reply.payloadBytes) }
            }
            BandBridgeController.updateState {
                it.copy(rpkForwardedCount = it.rpkForwardedCount + 1, lastError = "")
            }
            drainOfflineRpkQueue()
        }.onFailure { err ->
            if (BandOfflineRpkQueue.isQueueableMutation(payloadText)) {
                val count = rpkQueueMutex.withLock {
                    val updated = BandOfflineRpkQueue.enqueue(
                        prefs.bandPendingRpkJson,
                        ref.appId,
                        payloadText,
                        nowMs = enqueueTs,
                    )
                    prefs.bandPendingRpkJson = updated
                    BandOfflineRpkQueue.parse(updated).size
                }
                BandBridgeController.updateState {
                    it.copy(
                        pendingOfflineCount = count,
                        lastError = "断网已暂存手环操作（待补发 $count 条）",
                    )
                }
                runCatching {
                    session.sendRpkMessage(ref, """{"ok":true,"queued":true}""".toByteArray(Charsets.UTF_8))
                }
            } else {
                BandBridgeController.updateState {
                    it.copy(lastError = "RPK 透传失败：${err.message ?: "网络不可用"}")
                }
            }
        }
    }

    private suspend fun drainOfflineRpkQueue() {
        val snapshot = rpkQueueMutex.withLock {
            BandOfflineRpkQueue.parse(prefs.bandPendingRpkJson)
        }
        if (snapshot.isEmpty()) return
        val remaining = mutableListOf<com.jason.homehub.data.PendingRpkCommand>()
        var stopped = false
        for (item in snapshot) {
            if (stopped) {
                remaining.add(item)
                continue
            }
            val res = client.proxyBandRpk(item.packageId, item.payloadJson, eventId = item.eventId)
            if (res.isSuccess) {
                BandBridgeController.updateState { it.copy(rpkForwardedCount = it.rpkForwardedCount + 1) }
            } else {
                remaining.add(item)
                stopped = true
            }
        }
        rpkQueueMutex.withLock {
            prefs.bandPendingRpkJson = BandOfflineRpkQueue.serialize(remaining)
        }
        BandBridgeController.updateState { it.copy(pendingOfflineCount = remaining.size) }
    }

    private val rawBinSyncMutex = Mutex()

    /**
     * Non-blocking drain for `heartbeatJob`: if `syncRawBinsOnce` is already holding `rawBinSyncMutex`,
     * return immediately so `heartbeatJob`, `HomeContextMonitor`, and `spo2AutoCloseDeadlineMs` never stall.
     */
    private suspend fun drainLocalRawVault(): Int {
        if (!rawBinSyncMutex.tryLock()) return 0
        return try {
            drainLocalRawVaultLocked()
        } finally {
            rawBinSyncMutex.unlock()
        }
    }

    private suspend fun drainLocalRawVaultLocked(): Int {
        if (!prefs.hasCredentials()) return 0
        val pending = localRawVault.listPending(limit = 20)
        if (pending.isEmpty()) return 0
        val res = client.uploadBandRawBins(pending)
        val body = res.getOrNull()
        if (body != null && body.ok) {
            val st = localRawVault.markUploaded(pending.map { it.first })
            BandBridgeController.updateState {
                it.copy(
                    localVaultCount = st.archivedCount,
                    localPendingBinCount = st.pendingCount,
                    rawBinUploadedCount = it.rawBinUploadedCount + pending.size,
                )
            }
            Log.i(TAG, "Drained ${pending.size} locally cached raw-bin(s) to NAS")
            return pending.size
        }
        return 0
    }

    private suspend fun syncRawBinsOnce(
        session: MiWearSppSession,
        manual: Boolean = false,
        forceIncludePast: Boolean = false,
    ) = rawBinSyncMutex.withLock {
        BandBridgeController.updateState { it.copy(rawBinSyncing = true) }
        var uploadedTotal = 0
        var workoutsAdded = 0
        var sleepsAdded = 0
        var calibratedSleeps = 0
        var minutesAdded = 0
        var failedErr: String? = null
        val syncStartMs = System.currentTimeMillis()
        val todayDayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(syncStartMs))
        val includePast = BandRadioPowerPolicy.shouldIncludePastFiles(
            lastPastScanAtMs = lastPastScanAtMs,
            lastPastScanDayKey = lastPastScanDayKey,
            currentDayKey = todayDayKey,
            forceIncludePast = forceIncludePast || manual,
            nowMs = syncStartMs,
        )
        var fetchedOk = false
        try {
            uploadedTotal = drainLocalRawVaultLocked()
            val syncedHexes = mutableSetOf<String>()
            for (page in 0 until 8) {
                val batch = runCatching {
                    session.fetchActivityBatchWithSkip(
                        timeoutMs = 15_000L,
                        includePast = includePast,
                        alreadyHandledHexes = syncedHexes,
                        uploadedArchiveTimeSec = { fidBytes -> localRawVault.getUploadedArchiveTimeSec(fidBytes) },
                        ackSkippedArchived = true,
                    )
                }.getOrElse { err ->
                    Log.w(TAG, "raw-bin fetch page=$page error: ${err.message}")
                    if (manual && uploadedTotal == 0) failedErr = "拉取手环数据失败：${err.message ?: "连接异常"}"
                    null
                }
                Log.i(
                    TAG,
                    "raw-bin fetch page=$page includePast=$includePast count=${batch?.files?.size ?: -1} " +
                        "skipped=${batch?.skippedCount ?: 0} today=${batch?.todayCount ?: 0} past=${batch?.pastCount ?: 0}",
                )
                if (batch == null) break
                fetchedOk = true
                val files = batch.files
                val windowSaturated = batch.todayCount >= 10 || batch.pastCount >= 10
                if (files.isEmpty()) {
                    if (batch.ackedSkippedCount > 0 && windowSaturated) {
                        delay(250L)
                        continue
                    }
                    break
                }

                val rawPairs = files.map { (fid, bin) -> fid.raw to bin }
                // Step 1: Always retain a phone-local copy BEFORE touching the network
                val preStats = localRawVault.saveBatch(rawPairs, uploadedToNas = false)
                BandBridgeController.updateState {
                    it.copy(
                        localVaultCount = preStats.archivedCount,
                        localPendingBinCount = preStats.pendingCount,
                    )
                }

                // Step 2: Upload to NAS; only clear pending & ACK band after NAS confirms persistence
                val uploadRes = client.uploadBandRawBins(rawPairs)
                val body = uploadRes.getOrNull()
                if (body == null || !body.ok) {
                    val errMsg = uploadRes.exceptionOrNull()?.message ?: "网络不可用"
                    Log.w(TAG, "raw-bin upload failed (retained locally in phone vault): $errMsg")
                    // Safety rule: NEVER ACK activity files unless NAS confirmed persistence (`ok: true`)
                    failedErr = "已暂存手机本地，待网络恢复补传 NAS：$errMsg"
                    BandBridgeController.updateState {
                        it.copy(
                            lastError = failedErr!!,
                            lastSyncFeedback = failedErr!!,
                            lastSyncEventSeq = it.lastSyncEventSeq + 1L,
                        )
                    }
                    break
                }

                val postStats = localRawVault.markUploaded(rawPairs.map { it.first })
                BandBridgeController.updateState {
                    it.copy(
                        localVaultCount = postStats.archivedCount,
                        localPendingBinCount = postStats.pendingCount,
                    )
                }

                // Safe ACK: MiWearSppSession.ackActivityFiles keeps live <20m DailyDetails chunks un-acked
                runCatching { session.ackActivityFiles(files.map { it.first }) }
                val count = body.savedFiles.size.coerceAtLeast(files.size)
                uploadedTotal += count
                workoutsAdded += body.sportWorkoutsCount
                sleepsAdded += body.sleepSessionsCount
                calibratedSleeps += body.calibratedSleepsCount
                minutesAdded += body.activityMinutesCount
                Log.i(TAG, "raw-bin upload page=$page saved=$count files=${body.savedFiles}")
                if (!windowSaturated) break
                delay(250L)
            }

            val nowMs = System.currentTimeMillis()
            val hhmm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs))
            if (uploadedTotal > 0) {
                prefs.bandLastSyncAtMs = nowMs
                val detailParts = buildList {
                    if (workoutsAdded > 0) add("运动 $workoutsAdded 次")
                    if (sleepsAdded > 0) add("睡眠 $sleepsAdded 段")
                    if (calibratedSleeps > 0) add("已校对睡眠 $calibratedSleeps 段")
                    if (minutesAdded > 0) add("活动 $minutesAdded 分钟")
                }
                val detailSuffix = if (detailParts.isNotEmpty()) "（${detailParts.joinToString("、")}）" else ""
                val feedback = "蓝牙桥上传成功：$uploadedTotal 个文件已入库 NAS$detailSuffix · $hhmm"
                BandBridgeController.updateState {
                    it.copy(
                        rawBinUploadedCount = it.rawBinUploadedCount + uploadedTotal,
                        lastRawBinAtMs = nowMs,
                        lastError = "",
                        lastSyncFeedback = feedback,
                        lastSyncEventSeq = it.lastSyncEventSeq + 1L,
                    )
                }
                val batLabel = BandBridgeController.state.value.batteryLevel?.let { "电量 $it%" } ?: "在线"
                updateNotification("小米手环 11 · 已连接", "$batLabel · $hhmm 已上传 $uploadedTotal 个文件")
                // When NAS calibrated/updated sleep, sync directly with forceReplaceSleep so Google
                // Health immediately redraws our calibrated 4-stage hypnogram in-place!
                if (calibratedSleeps > 0) {
                    runCatching {
                        HealthConnectSyncManager.syncIncremental(
                            context = applicationContext,
                            prefs = prefs,
                            client = client,
                            maxPages = 4,
                            forceReplaceSleep = true,
                        )
                    }.onFailure {
                        runCatching { HealthConnectSyncWorker.enqueueOneTime(applicationContext) }
                    }
                } else {
                    runCatching { HealthConnectSyncWorker.enqueueOneTime(applicationContext) }
                }
                runCatching {
                    client.fetchDayTimeline()
                    HubWidgetCoordinator.renderAllFromCache(applicationContext)
                }
            } else if (manual && failedErr == null) {
                val feedback = "手环已是最新，暂无新增数据（$hhmm）"
                BandBridgeController.updateState {
                    it.copy(
                        lastError = "",
                        lastSyncFeedback = feedback,
                        lastSyncEventSeq = it.lastSyncEventSeq + 1L,
                    )
                }
            } else if (manual && failedErr != null && BandBridgeController.state.value.lastSyncFeedback != failedErr) {
                BandBridgeController.updateState {
                    it.copy(
                        lastError = failedErr!!,
                        lastSyncFeedback = failedErr!!,
                        lastSyncEventSeq = it.lastSyncEventSeq + 1L,
                    )
                }
            }
            val doneMs = System.currentTimeMillis()
            if (fetchedOk) {
                lastRawBinSyncAtMs = doneMs
                if (includePast) {
                    lastPastScanAtMs = doneMs
                    lastPastScanDayKey = todayDayKey
                }
                // Piggyback a battery read while BT Classic radio is ALREADY awake from raw-bin sync
                if (BandRadioPowerPolicy.shouldPiggybackBatteryOnRawSync(lastBatteryPollAtMs, manual, doneMs)) {
                    val freshBat = runCatching { session.fetchBattery(timeoutMs = 4_000L) }.getOrNull()
                    if (freshBat?.level != null) {
                        lastBatteryPollAtMs = System.currentTimeMillis()
                        prefs.bandLastBattery = freshBat.level
                        BandBridgeController.updateState {
                            it.copy(batteryLevel = freshBat.level, batteryState = freshBat.state ?: it.batteryState)
                        }
                    }
                }
            }
        } finally {
            BandBridgeController.updateState { it.copy(rawBinSyncing = false) }
        }
    }

    private fun pushPhoneNotification(payload: WristNotificationPayload) {
        val session = activeSession ?: return
        if (!session.isAuthenticated) return
        serviceScope.launch {
            val tsStamp = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).format(Date())
            runCatching {
                // Use the NAS-proven Gadgetbridge package ID so Mi Band 11 immediately renders
                // & vibrates with `appName` (微信 / Telegram / 来电 / 短信) without stalling on
                // custom icon upload handshakes (`NotificationIconQuery` subtype=16).
                session.sendNotification(
                    title = payload.title,
                    body = payload.body,
                    appName = payload.appName,
                    pkg = "nodomain.freeyourgadget.gadgetbridge",
                    notifId = notifIdGen.incrementAndGet(),
                    timestamp = tsStamp,
                )
            }.onSuccess {
                Log.i(TAG, "Forwarded wrist notification: ${payload.appName} (src=${payload.packageName})")
                BandBridgeController.updateState {
                    it.copy(notifForwardedCount = it.notifForwardedCount + 1)
                }
            }.onFailure { err ->
                Log.w(TAG, "Forward wrist notification failed: ${err.message}")
            }
        }
    }

    private suspend fun executeOutboxCommands(session: MiWearSppSession, commands: List<BandOutboxCommand>) {
        if (commands.isEmpty()) return
        val tsStamp = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).format(Date())
        for (cmd in commands) {
            runCatching {
                when (cmd) {
                    is BandOutboxCommand.DeskAlert -> {
                        session.sendNotification(
                            title = cmd.title,
                            body = cmd.body,
                            appName = cmd.appName,
                            notifId = notifIdGen.incrementAndGet(),
                            timestamp = tsStamp,
                        )
                        if (cmd.launchRpk.isNotBlank()) {
                            session.launchRpk(cmd.launchRpk)
                        }
                    }
                    is BandOutboxCommand.SetSpo2Mode -> {
                        if (cmd.mode == 2) {
                            val rawSec = if (cmd.durationSec <= 0) 240 else cmd.durationSec
                            val durMs = rawSec.coerceIn(60, 600) * 1000L
                            val deadlineElapsed = SystemClock.elapsedRealtime() + durMs
                            // Arm local deadline + Doze alarm BEFORE writing mode=2 so even a post-write
                            // timeout exception cannot leave mode=2 orphaned on the band.
                            synchronized(spo2Lock) {
                                spo2AutoCloseDeadlineElapsedMs = deadlineElapsed
                                scheduleLocalSpo2AutoCloseLocked(durMs, deadlineElapsed)
                            }
                            session.setSpo2Mode(2)
                            Log.i(TAG, "SmartSpO2 opened mode=2 with monotonic local auto-close in ${durMs / 1000L}s")
                        } else {
                            session.setSpo2Mode(cmd.mode)
                            synchronized(spo2Lock) {
                                cancelLocalSpo2AutoCloseLocked()
                                spo2AutoCloseDeadlineElapsedMs = 0L
                            }
                        }
                    }
                    is BandOutboxCommand.PushRpk -> {
                        val ref = session.rpkApps.firstOrNull { it.appId == cmd.packageId }
                            ?: MiWearProto.RpkAppRef(cmd.packageId)
                        session.sendRpkMessage(
                            ref = ref,
                            payload = cmd.payloadJson.toByteArray(Charsets.UTF_8),
                            syncStatusIfNeeded = true,
                        )
                    }
                    is BandOutboxCommand.LaunchRpk -> {
                        session.launchRpk(cmd.packageId)
                    }
                    is BandOutboxCommand.InstallRpk -> {
                        Log.i(TAG, "Executing outbox install_rpk: ${cmd.packageId} v${cmd.versionName}(${cmd.versionCode}) file=${cmd.filename}")
                        val res = runCatching {
                            val bytes = client.fetchBandArtifactBytes(cmd.filename).getOrThrow()
                            val apps = session.installRpk(cmd.packageId, cmd.versionCode, bytes)
                            apps.joinToString(",") { it.appId }
                        }
                        if (res.isSuccess) {
                            Log.i(TAG, "Outbox install_rpk OK: ${cmd.packageId} apps=${res.getOrNull()}")
                            BandBridgeController.updateState { it.copy(rpkAppCount = session.rpkApps.size, lastError = "") }
                            client.reportBandCommandResult(
                                id = cmd.id,
                                type = "install_rpk",
                                ok = true,
                                detail = "installed=${cmd.packageId}@${cmd.versionCode}; apps=${res.getOrNull().orEmpty()}",
                            )
                        } else {
                            val msg = res.exceptionOrNull()?.message ?: "unknown"
                            Log.w(TAG, "Outbox install_rpk FAILED: $msg")
                            client.reportBandCommandResult(
                                id = cmd.id,
                                type = "install_rpk",
                                ok = false,
                                error = msg,
                            )
                        }
                    }
                    is BandOutboxCommand.InstallWatchface -> {
                        Log.i(TAG, "Executing outbox install_watchface: wfId=${cmd.wfId} file=${cmd.filename}")
                        val res = runCatching {
                            val bytes = client.fetchBandArtifactBytes(cmd.filename).getOrThrow()
                            session.installWatchface(cmd.wfId, bytes, activate = cmd.activate)
                        }
                        client.reportBandCommandResult(
                            id = cmd.id,
                            type = "install_watchface",
                            ok = res.isSuccess,
                            detail = if (res.isSuccess) "wfId=${cmd.wfId} activate=${cmd.activate}" else "",
                            error = res.exceptionOrNull()?.message.orEmpty(),
                        )
                    }
                    is BandOutboxCommand.RawCommand -> {
                        Log.i(TAG, "Executing outbox raw_command: id=${cmd.id} expect=(${cmd.expectCmdType},${cmd.expectSubtype})")
                        val res = runCatching {
                            val rawReq = java.util.Base64.getDecoder().decode(cmd.cmdB64)
                            val rawReply = session.sendRawCommandAndWait(
                                cmdBytes = rawReq,
                                expectCmdType = cmd.expectCmdType,
                                expectSubtype = cmd.expectSubtype,
                                timeoutMs = cmd.timeoutMs,
                            )
                            rawReply?.let { java.util.Base64.getEncoder().encodeToString(it) }
                        }
                        Log.i(TAG, "Outbox raw_command id=${cmd.id} ok=${res.isSuccess} replyB64Len=${res.getOrNull()?.length ?: 0}")
                        client.reportBandCommandResult(
                            id = cmd.id,
                            type = "raw_command",
                            ok = res.isSuccess,
                            replyB64 = res.getOrNull(),
                            error = res.exceptionOrNull()?.message.orEmpty(),
                        )
                    }
                }
            }
        }
    }

    private fun buildSpo2ClosePendingIntent(): PendingIntent {
        val intent = Intent(this, BandBridgeService::class.java).apply {
            action = ACTION_CLOSE_SPO2_WINDOW
        }
        return PendingIntent.getService(
            this,
            SPO2_CLOSE_ALARM_REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun scheduleLocalSpo2AutoCloseLocked(durMs: Long, deadlineElapsed: Long) {
        cancelLocalSpo2AutoCloseLocked()
        spo2AutoCloseJob = serviceScope.launch {
            delay(durMs)
            closeSpo2WindowIfDue(expectedDeadlineElapsed = deadlineElapsed, source = "local_timer")
        }
        runCatching {
            val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return@runCatching
            val pi = buildSpo2ClosePendingIntent()
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadlineElapsed, pi)
        }.onFailure { err ->
            Log.w(TAG, "SmartSpO2 Doze-safe alarm schedule failed: ${err.message}")
        }
    }

    private fun cancelLocalSpo2AutoCloseLocked() {
        spo2AutoCloseJob?.cancel()
        spo2AutoCloseJob = null
        runCatching {
            val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return@runCatching
            am.cancel(buildSpo2ClosePendingIntent())
        }
    }

    private fun closeSpo2WindowIfDue(expectedDeadlineElapsed: Long?, source: String) {
        val curDeadline = synchronized(spo2Lock) {
            val dl = spo2AutoCloseDeadlineElapsedMs
            if (dl <= 0L) return
            if (expectedDeadlineElapsed != null && dl != expectedDeadlineElapsed) return
            val nowElapsed = SystemClock.elapsedRealtime()
            if (expectedDeadlineElapsed == null && nowElapsed + 5_000L < dl) return
            dl
        }
        val s = activeSession
        if (s == null || !s.isAuthenticated) {
            Log.w(TAG, "SmartSpO2 local auto-close ($source) deferred: session unavailable (will retry)")
            return
        }
        val closedOk = runCatching {
            s.setSpo2Mode(0)
            Log.i(TAG, "SmartSpO2 local auto-close ($source) -> mode=0 (OFF)")
            true
        }.onFailure { err ->
            Log.w(TAG, "SmartSpO2 local auto-close ($source) failed (keeping deadline for retry): ${err.message}")
        }.getOrDefault(false)
        if (!closedOk) return

        synchronized(spo2Lock) {
            // Only clear & cancel timers if no newer SetSpo2Mode(2) armed a later deadline while closing
            if (spo2AutoCloseDeadlineElapsedMs != curDeadline) return
            spo2AutoCloseDeadlineElapsedMs = 0L
            if (source == "local_timer") {
                spo2AutoCloseJob = null
                runCatching {
                    val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return@runCatching
                    am.cancel(buildSpo2ClosePendingIntent())
                }
            } else {
                cancelLocalSpo2AutoCloseLocked()
            }
        }
    }

    private fun closeSessionSafely(closingSession: MiWearSppSession?, closeOpenSpo2: Boolean) {
        if (closingSession == null) return
        if (closeOpenSpo2 && closingSession.isAuthenticated) {
            Thread(
                {
                    try {
                        runCatching {
                            closingSession.setSpo2Mode(0)
                            Log.i(TAG, "SmartSpO2 closed mode=0 before service teardown")
                        }
                    } finally {
                        runCatching { closingSession.close() }
                    }
                },
                "spo2-teardown-close",
            ).apply {
                isDaemon = true
                start()
            }
        } else {
            runCatching { closingSession.close() }
        }
    }

    private fun stopBridgeCleanly() {
        prefs.bandBridgeEnabled = false
        homeContextMonitor.stop()
        carBluetoothMonitor.stop()
        phoneScreenMonitor.stop()
        phoneActivityMonitor.stop()
        wakeCatchupJob?.cancel()
        val loopJob = mainLoopJob
        val loopOwnsTeardown = loopJob != null && !loopJob.isCompleted
        val hadOpenSpo2 = synchronized(spo2Lock) {
            val open = spo2AutoCloseDeadlineElapsedMs > 0L
            spo2AutoCloseDeadlineElapsedMs = 0L
            cancelLocalSpo2AutoCloseLocked()
            if (loopOwnsTeardown && open) {
                closeSpo2OnTeardown = true
            }
            open
        }
        if (loopOwnsTeardown) {
            // Keep `mainLoopJob` reference until it completes so onDestroy() sees `!isCompleted`
            // and never closes `activeSession` out from under runConnectionLoop's ordered teardown!
            loopJob?.cancel()
        } else {
            mainLoopJob = null
            val closingSession = activeSession
            activeSession = null
            closeSessionSafely(closingSession, closeOpenSpo2 = hadOpenSpo2)
        }
        workoutGpsBridge.stopWorkoutAndGps(triggerSync = false)

        val mac = prefs.bandMac
        val bat = BandBridgeController.state.value.batteryLevel
        val hostName = Build.MODEL?.trim().orEmpty().ifBlank { "Android-Bridge" }
        val appVer = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        }.getOrDefault("1.4.0")
        if (prefs.hasCredentials() && mac.isNotEmpty()) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    val snapStop = BandBridgeController.state.value
                    client.sendBandHeartbeat(
                        host = hostName,
                        appVersion = appVer,
                        connected = false,
                        battery = bat,
                        mac = mac,
                        notifForwardedCount = snapStop.notifForwardedCount,
                        notifSuppressedCount = snapStop.notifSuppressedCount,
                    )
                }
            }
        }

        BandBridgeController.updateState {
            it.copy(serviceRunning = false, connected = false, phase = "已停止")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        activeInstance.compareAndSet(this, null)
        runCatching { homeContextMonitor.stop() }
        runCatching { carBluetoothMonitor.stop() }
        runCatching { phoneScreenMonitor.stop() }
        runCatching { phoneActivityMonitor.stop() }
        wakeCatchupJob?.cancel()
        val loopJob = mainLoopJob
        val loopOwnsTeardown = loopJob != null && !loopJob.isCompleted
        val hadOpenSpo2 = synchronized(spo2Lock) {
            val open = spo2AutoCloseDeadlineElapsedMs > 0L
            spo2AutoCloseDeadlineElapsedMs = 0L
            cancelLocalSpo2AutoCloseLocked()
            if (loopOwnsTeardown && open) {
                closeSpo2OnTeardown = true
            }
            open
        }
        if (loopOwnsTeardown) {
            loopJob?.cancel()
        } else {
            mainLoopJob = null
            val closingSession = activeSession
            activeSession = null
            closeSessionSafely(closingSession, closeOpenSpo2 = hadOpenSpo2)
        }
        runCatching { workoutGpsBridge.stopWorkoutAndGps(triggerSync = false) }
        serviceScope.cancel()
        BandBridgeController.updateState {
            it.copy(serviceRunning = false, connected = false, phase = if (prefs.bandBridgeEnabled) "已暂停" else "未开启")
        }
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "小米手环 11 蓝牙桥",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "保持小米手环 11 SPPv2 透传连接与健康数据同步"
            setShowBadge(false)
        }
        mgr.createNotificationChannel(ch)
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra("open_tab", "more")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            2026,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pi)
            .build()
    }

    private fun updateNotification(title: String, text: String) {
        runCatching {
            val mgr = getSystemService(NotificationManager::class.java) ?: return
            mgr.notify(NOTIF_ID, buildNotification(title, text))
        }
    }

    private class NotifyingSppTransport(
        private val delegate: SppTransport,
        private val onDisconnected: () -> Unit,
    ) : SppTransport {
        private val notified = AtomicBoolean(false)

        private fun signalDisconnect() {
            if (notified.compareAndSet(false, true)) {
                onDisconnected()
            }
        }

        override fun read(buffer: ByteArray): Int {
            return try {
                val n = delegate.read(buffer)
                if (n <= 0) signalDisconnect()
                n
            } catch (e: Exception) {
                signalDisconnect()
                throw e
            }
        }

        override fun write(data: ByteArray) {
            try {
                delegate.write(data)
            } catch (e: Exception) {
                signalDisconnect()
                throw e
            }
        }

        override fun close() {
            signalDisconnect()
            delegate.close()
        }
    }

    companion object {
        private const val TAG = "BandBridgeService"
        private const val CHANNEL_ID = "zhongshu_band_bridge"
        private const val NOTIF_ID = 4101
        private const val SPO2_CLOSE_ALARM_REQ_CODE = 4102
        private const val HEARTBEAT_INTERVAL_MS = BandRadioPowerPolicy.HEARTBEAT_INTERVAL_MS
        private const val ACTION_START = "com.jason.homehub.band.START"
        private const val ACTION_STOP = "com.jason.homehub.band.STOP"
        private const val ACTION_SYNC_RAW_BIN = "com.jason.homehub.band.SYNC_RAW_BIN"
        private const val ACTION_CLOSE_SPO2_WINDOW = "com.jason.homehub.band.CLOSE_SPO2_WINDOW"
        private const val ACTION_TEST_NOTIF = "com.jason.homehub.band.TEST_NOTIF"

        private val activeInstance = AtomicReference<BandBridgeService?>(null)

        fun isConnected(): Boolean = activeInstance.get()?.activeSession?.isAuthenticated == true

        fun forwardPhoneNotification(payload: WristNotificationPayload): Boolean {
            val svc = activeInstance.get() ?: return false
            svc.pushPhoneNotification(payload)
            return true
        }

        fun sendTestNotification(): Boolean = forwardPhoneNotification(
            WristNotificationPayload(
                packageName = "nodomain.freeyourgadget.gadgetbridge",
                appName = "中枢测试",
                title = "通知转发测试",
                body = "如果你看到这条消息，说明手机通知已直通小米手环 11！",
            ),
        )

        fun triggerRawBinSync(context: Context): Boolean {
            val svc = activeInstance.get()
            if (svc != null && svc.activeSession?.isAuthenticated == true) {
                svc.serviceScope.launch { svc.syncRawBinsOnce(svc.activeSession ?: return@launch, manual = true) }
                return true
            }
            return runCatching {
                val intent = Intent(context.applicationContext, BandBridgeService::class.java).apply {
                    action = ACTION_SYNC_RAW_BIN
                }
                context.applicationContext.startService(intent)
                true
            }.getOrDefault(false)
        }

        fun start(context: Context): Boolean = runCatching {
            val intent = Intent(context.applicationContext, BandBridgeService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
            true
        }.getOrDefault(false)

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context.applicationContext, BandBridgeService::class.java).apply {
                    action = ACTION_STOP
                }
                context.applicationContext.startService(intent)
            }
        }
    }
}
