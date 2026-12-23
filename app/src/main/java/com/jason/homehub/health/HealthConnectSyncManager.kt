package com.jason.homehub.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.feature.ExperimentalFeatureAvailabilityApi
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

enum class HealthConnectAvailability {
    AVAILABLE,
    UPDATE_REQUIRED,
    UNAVAILABLE,
}

data class HealthConnectStatus(
    val availability: HealthConnectAvailability = HealthConnectAvailability.UNAVAILABLE,
    val permissionsGranted: Boolean = false,
    val grantedCount: Int = 0,
    val requiredCount: Int = HealthConnectSyncManager.WRITE_PERMISSIONS.size,
) {
    val labelZh: String
        get() = when {
            availability == HealthConnectAvailability.UNAVAILABLE -> "设备不支持 Health Connect"
            availability == HealthConnectAvailability.UPDATE_REQUIRED -> "需安装或更新 Health Connect"
            permissionsGranted -> "Health Connect 已授权 ($grantedCount/$requiredCount)"
            else -> "待授权 Health Connect ($grantedCount/$requiredCount)"
        }
}

data class HealthSyncResult(
    val ok: Boolean,
    val writtenCount: Int,
    val pagesProcessed: Int,
    val message: String,
    val hasMoreRemaining: Boolean = false,
    val skippedReason: String? = null,
)

/**
 * Safe incremental sync coordinator for Android Health Connect (schemaVersion 2).
 *
 * Compatibility rule: always checks `HealthConnectClient.getSdkStatus(context) == SDK_AVAILABLE`
 * before creating a client, gates `MindfulnessSessionRecord` on `FEATURE_MINDFULNESS_SESSION`
 * availability, and silently skips writes without crashing when Health Connect is missing or
 * permissions have not been granted yet.
 */
object HealthConnectSyncManager {
    private const val INSERT_CHUNK_SIZE = 200
    private const val HRV_PAGE_SIZE = 500
    private const val LOOKBACK_7D_MS = 7L * 24L * 3600L * 1000L

    private val _lastSyncEvent = MutableStateFlow<Pair<Long, HealthSyncResult>?>(null)
    val lastSyncEvent: StateFlow<Pair<Long, HealthSyncResult>?> = _lastSyncEvent.asStateFlow()

    val MINDFULNESS_WRITE_PERMISSION: String =
        HealthPermission.getWritePermission(MindfulnessSessionRecord::class)

    val WRITE_PERMISSIONS: Set<String> = setOf(
        HealthPermission.getWritePermission(StepsRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class),
        HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
        HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(RestingHeartRateRecord::class),
        HealthPermission.getWritePermission(SleepSessionRecord::class),
        HealthPermission.getWritePermission(HydrationRecord::class),
        HealthPermission.getWritePermission(NutritionRecord::class),
        HealthPermission.getWritePermission(WeightRecord::class),
        HealthPermission.getWritePermission(HeightRecord::class),
        HealthPermission.getWritePermission(BasalMetabolicRateRecord::class),
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        MINDFULNESS_WRITE_PERMISSION,
    )

    fun checkAvailability(context: Context): HealthConnectAvailability = runCatching {
        when (HealthConnectClient.getSdkStatus(context.applicationContext)) {
            HealthConnectClient.SDK_AVAILABLE -> HealthConnectAvailability.AVAILABLE
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthConnectAvailability.UPDATE_REQUIRED
            else -> HealthConnectAvailability.UNAVAILABLE
        }
    }.getOrDefault(HealthConnectAvailability.UNAVAILABLE)

    @OptIn(ExperimentalFeatureAvailabilityApi::class)
    private fun isMindfulnessSupported(hcClient: HealthConnectClient): Boolean = runCatching {
        hcClient.features.getFeatureStatus(HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    }.getOrDefault(false)

    private fun requiredWritePermissionsFor(hcClient: HealthConnectClient): Set<String> =
        if (isMindfulnessSupported(hcClient)) WRITE_PERMISSIONS else WRITE_PERMISSIONS - MINDFULNESS_WRITE_PERMISSION

    fun getRequiredWritePermissions(context: Context): Set<String> = runCatching {
        if (checkAvailability(context) != HealthConnectAvailability.AVAILABLE) {
            return@runCatching WRITE_PERMISSIONS
        }
        val hcClient = HealthConnectClient.getOrCreate(context.applicationContext)
        requiredWritePermissionsFor(hcClient)
    }.getOrDefault(WRITE_PERMISSIONS)

    suspend fun getStatus(context: Context): HealthConnectStatus = withContext(Dispatchers.IO) {
        val avail = checkAvailability(context)
        if (avail != HealthConnectAvailability.AVAILABLE) {
            return@withContext HealthConnectStatus(
                availability = avail,
                permissionsGranted = false,
                grantedCount = 0,
                requiredCount = WRITE_PERMISSIONS.size,
            )
        }
        val hcClient = runCatching { HealthConnectClient.getOrCreate(context.applicationContext) }.getOrElse {
            return@withContext HealthConnectStatus(
                availability = HealthConnectAvailability.UNAVAILABLE,
                permissionsGranted = false,
                grantedCount = 0,
                requiredCount = WRITE_PERMISSIONS.size,
            )
        }
        val required = requiredWritePermissionsFor(hcClient)
        val granted = runCatching {
            hcClient.permissionController.getGrantedPermissions()
        }.getOrDefault(emptySet())
        val matched = required.count { it in granted }
        HealthConnectStatus(
            availability = avail,
            permissionsGranted = matched == required.size,
            grantedCount = matched,
            requiredCount = required.size,
        )
    }

    internal fun buildSleepSignature(rec: SleepSessionRecord): String {
        val stagedCount = rec.stages.count { it.stage != SleepSessionRecord.STAGE_TYPE_SLEEPING }
        val firstStageMs = rec.stages.firstOrNull()?.startTime?.toEpochMilli() ?: 0L
        val lastStageMs = rec.stages.lastOrNull()?.endTime?.toEpochMilli() ?: 0L
        return "${rec.startTime.toEpochMilli()}:${rec.endTime.toEpochMilli()}:${rec.stages.size}:$stagedCount:$firstStageMs:$lastStageMs"
    }

    internal fun parseSleepSignatures(raw: String): MutableMap<String, String> {
        val out = LinkedHashMap<String, String>()
        if (raw.isBlank()) return out
        raw.split(';').forEach { entry ->
            val idx = entry.indexOf('=')
            if (idx > 0 && idx + 1 < entry.length) {
                out[entry.substring(0, idx)] = entry.substring(idx + 1)
            }
        }
        return out
    }

    internal fun serializeSleepSignatures(map: Map<String, String>, maxEntries: Int = 40): String {
        val entries = map.entries.toList()
        val kept = if (entries.size > maxEntries) entries.takeLast(maxEntries) else entries
        return kept.joinToString(";") { "${it.key}=${it.value}" }
    }

    internal fun selectSleepIdsToReplace(
        sleepRecords: List<SleepSessionRecord>,
        previousSignatures: Map<String, String>,
        forceReplaceSleep: Boolean,
    ): List<String> = buildList {
        for (rec in sleepRecords) {
            val cid = rec.metadata.clientRecordId.orEmpty()
            if (cid.isBlank()) continue
            val sig = buildSleepSignature(rec)
            val prevSig = previousSignatures[cid]
            // Delete + fresh insert when manually triggered OR when stage breakdown / bounds changed
            // (forces Google Health / Fitbit to replace cached unstaged sessions with full multi-stage hypnograms).
            if (forceReplaceSleep || (prevSig != null && prevSig != sig)) {
                add(cid)
            }
        }
    }

    suspend fun syncIncremental(
        context: Context,
        prefs: HubPrefs,
        client: HubGatewayClient,
        maxPages: Int = 8,
        forceReplaceSleep: Boolean = false,
    ): HealthSyncResult = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext HealthSyncResult(
                ok = false,
                writtenCount = 0,
                pagesProcessed = 0,
                message = "请先配置中枢网关与令牌",
                skippedReason = "no_credentials",
            )
        }

        val status = getStatus(context)
        if (status.availability != HealthConnectAvailability.AVAILABLE) {
            val msg = status.labelZh
            prefs.hcLastSyncStatus = msg
            return@withContext HealthSyncResult(
                ok = true,
                writtenCount = 0,
                pagesProcessed = 0,
                message = msg,
                skippedReason = "sdk_unavailable",
            )
        }
        if (status.grantedCount <= 0) {
            val msg = "待授权 Health Connect (${status.grantedCount}/${status.requiredCount})"
            prefs.hcLastSyncStatus = msg
            return@withContext HealthSyncResult(
                ok = true,
                writtenCount = 0,
                pagesProcessed = 0,
                message = msg,
                skippedReason = "permission_required",
            )
        }

        val hcClient = runCatching { HealthConnectClient.getOrCreate(context.applicationContext) }.getOrElse {
            val msg = "Health Connect 初始化跳过"
            prefs.hcLastSyncStatus = msg
            return@withContext HealthSyncResult(
                ok = true,
                writtenCount = 0,
                pagesProcessed = 0,
                message = msg,
                skippedReason = "client_init_failed",
            )
        }
        val mindfulnessSupported = isMindfulnessSupported(hcClient)
        val grantedPermissions = runCatching {
            hcClient.permissionController.getGrantedPermissions()
        }.getOrDefault(emptySet())
        val sleepWritePerm = HealthPermission.getWritePermission(SleepSessionRecord::class)
        val stepsWritePerm = HealthPermission.getWritePermission(StepsRecord::class)
        val hydrationWritePerm = HealthPermission.getWritePermission(HydrationRecord::class)

        var sinceMs = prefs.hcSinceMs
        var sleepSinceMs = prefs.hcSleepSinceMs
        var hrvSinceMs = prefs.hcHrvSinceMs
        val sleepSigMap = parseSleepSignatures(prefs.hcSleepSignatures)
        var sleepSigsDirty = false
        var totalWritten = 0
        var sleepWrittenCount = 0
        var stagedSleepCount = 0
        var workoutWrittenCount = 0
        var hrvWrittenCount = 0
        var mindfulnessWrittenCount = 0
        var otherWrittenCount = 0
        var pages = 0
        var hasMore = true
        val typeErrors = mutableListOf<String>()

        while (hasMore && pages < maxPages.coerceIn(1, 20)) {
            // On page 0, always look back 7 days for sleep & HRV so any backfilled stages,
            // sleep calibrations, or delayed HRV points overwrite stale Health Connect records.
            val reqSleepSince = if (pages == 0 && sleepSinceMs > 0L) {
                (sleepSinceMs - LOOKBACK_7D_MS).coerceAtLeast(0L)
            } else if (sleepSinceMs > 0L) {
                sleepSinceMs
            } else {
                null
            }
            val reqHrvSince = if (pages == 0 && hrvSinceMs > 0L) {
                (hrvSinceMs - LOOKBACK_7D_MS).coerceAtLeast(0L)
            } else {
                hrvSinceMs
            }
            val pageRes = client.fetchHealthExport(
                sinceMs = sinceMs,
                sleepSinceMs = reqSleepSince,
                hrvSinceMs = reqHrvSince,
                limit = 1440,
                includeDiet = (pages == 0),
            )
            val export = pageRes.getOrElse { err ->
                val msg = err.message ?: "拉取手环增量数据失败"
                prefs.hcLastSyncStatus = "同步失败：$msg"
                return@withContext HealthSyncResult(
                    ok = false,
                    writtenCount = totalWritten,
                    pagesProcessed = pages,
                    message = msg,
                )
            }

            val mapped = HealthConnectMapper.mapExport(export)
            // Filter strictly by currently granted write permissions so 1 missing optional permission
            // (e.g. Mindfulness) NEVER blocks Sleep / Steps / HR / HRV from syncing!
            val permittedRecords = mapped.records.filter { rec ->
                if (rec is MindfulnessSessionRecord && !mindfulnessSupported) return@filter false
                val perm = runCatching { HealthPermission.getWritePermission(rec::class) }.getOrNull()
                perm != null && perm in grantedPermissions
            }

            // Group by Record class so a single OEM/type error cannot abort Sleep or other classes
            val byClass = permittedRecords.groupBy { it::class }
            var sleepWriteFailed = false
            var activityWriteFailed = false
            var hrvWriteFailed = false

            for ((recClass, classRecords) in byClass) {
                if (recClass == SleepSessionRecord::class && sleepWritePerm in grantedPermissions) {
                    val sleepBatch = classRecords.filterIsInstance<SleepSessionRecord>()
                    val idsToReplace = selectSleepIdsToReplace(
                        sleepRecords = sleepBatch,
                        previousSignatures = sleepSigMap,
                        forceReplaceSleep = forceReplaceSleep && pages == 0,
                    )
                    if (idsToReplace.isNotEmpty()) {
                        runCatching {
                            hcClient.deleteRecords(
                                recordType = SleepSessionRecord::class,
                                recordIdsList = emptyList(),
                                clientRecordIdsList = idsToReplace,
                            )
                        }
                    }
                    val sleepRes = runCatching {
                        sleepBatch.chunked(INSERT_CHUNK_SIZE).forEach { batch ->
                            hcClient.insertRecords(batch)
                        }
                    }
                    if (sleepRes.isSuccess) {
                        totalWritten += sleepBatch.size
                        sleepWrittenCount += sleepBatch.size
                        stagedSleepCount += sleepBatch.count { s ->
                            s.stages.any { it.stage != SleepSessionRecord.STAGE_TYPE_SLEEPING }
                        }
                        sleepBatch.forEach { rec ->
                            val cid = rec.metadata.clientRecordId.orEmpty()
                            if (cid.isNotBlank()) {
                                sleepSigMap[cid] = buildSleepSignature(rec)
                                sleepSigsDirty = true
                            }
                        }
                    } else {
                        sleepWriteFailed = true
                        val errMsg = sleepRes.exceptionOrNull()?.message?.take(48) ?: "unknown"
                        typeErrors.add("睡眠:$errMsg")
                    }
                    continue
                }

                val res = runCatching {
                    classRecords.chunked(INSERT_CHUNK_SIZE).forEach { batch ->
                        hcClient.insertRecords(batch)
                    }
                }
                if (res.isSuccess) {
                    totalWritten += classRecords.size
                    when (recClass) {
                        ExerciseSessionRecord::class -> workoutWrittenCount += classRecords.size
                        HeartRateVariabilityRmssdRecord::class -> hrvWrittenCount += classRecords.size
                        MindfulnessSessionRecord::class -> mindfulnessWrittenCount += classRecords.size
                        else -> otherWrittenCount += classRecords.size
                    }
                } else {
                    if (recClass == StepsRecord::class || recClass == HeartRateRecord::class) {
                        activityWriteFailed = true
                    }
                    if (recClass == HeartRateVariabilityRmssdRecord::class) {
                        hrvWriteFailed = true
                    }
                    val shortName = recClass.simpleName?.removeSuffix("Record") ?: "Record"
                    val errMsg = res.exceptionOrNull()?.message?.take(40) ?: "err"
                    typeErrors.add("$shortName:$errMsg")
                }
            }

            // Clean up stale band-steps reconciliation records when delta returns to 0
            if (mapped.stepsClientIdsToDelete.isNotEmpty() && stepsWritePerm in grantedPermissions) {
                runCatching {
                    mapped.stepsClientIdsToDelete.chunked(INSERT_CHUNK_SIZE).forEach { ids ->
                        hcClient.deleteRecords(
                            recordType = StepsRecord::class,
                            recordIdsList = emptyList(),
                            clientRecordIdsList = ids,
                        )
                    }
                }
            }

            // Clean up day hydration records if undone back to 0 mL
            if (mapped.hydrationClientIdsToDelete.isNotEmpty() && hydrationWritePerm in grantedPermissions) {
                runCatching {
                    mapped.hydrationClientIdsToDelete.chunked(INSERT_CHUNK_SIZE).forEach { ids ->
                        hcClient.deleteRecords(
                            recordType = HydrationRecord::class,
                            recordIdsList = emptyList(),
                            clientRecordIdsList = ids,
                        )
                    }
                }
            }

            // Advance each cursor ONLY if its corresponding record class succeeded
            val prevSince = sinceMs
            val prevHrvSince = hrvSinceMs
            if (!activityWriteFailed && export.nextSinceMs > sinceMs) {
                sinceMs = export.nextSinceMs
                prefs.hcSinceMs = sinceMs
            }
            if (!sleepWriteFailed && export.nextSleepSinceMs > sleepSinceMs) {
                sleepSinceMs = export.nextSleepSinceMs
                prefs.hcSleepSinceMs = sleepSinceMs
            }
            if (!hrvWriteFailed && export.nextHrvSinceMs > hrvSinceMs) {
                hrvSinceMs = export.nextHrvSinceMs
                prefs.hcHrvSinceMs = hrvSinceMs
            }

            pages += 1
            val hasMoreActivity = !activityWriteFailed && export.hasMore && sinceMs > prevSince
            val hasMoreHrv = !hrvWriteFailed && export.hrvSamples.size >= HRV_PAGE_SIZE && hrvSinceMs > prevHrvSince
            hasMore = hasMoreActivity || hasMoreHrv
        }

        if (sleepSigsDirty) {
            prefs.hcSleepSignatures = serializeSleepSignatures(sleepSigMap)
        }

        prefs.hcLastSyncAtMs = System.currentTimeMillis()
        prefs.hcTotalWritten = prefs.hcTotalWritten + totalWritten.toLong()
        val missingPermCount = (status.requiredCount - status.grantedCount).coerceAtLeast(0)
        val detailParts = buildList {
            if (workoutWrittenCount > 0) add("运动 $workoutWrittenCount 次")
            if (sleepWrittenCount > 0) {
                add(if (stagedSleepCount > 0) "睡眠 $sleepWrittenCount 段(含分期)" else "睡眠 $sleepWrittenCount 段")
            }
            if (mindfulnessWrittenCount > 0) add("呼吸正念 $mindfulnessWrittenCount 次")
            if (hrvWrittenCount > 0) add("HRV $hrvWrittenCount 条")
            if (otherWrittenCount > 0) add("日常体征 $otherWrittenCount 条")
        }
        val summaryMsg = buildString {
            when {
                totalWritten > 0 && hasMore -> {
                    append("Health Connect 已同步 $totalWritten 条（还有历史待续）")
                }
                totalWritten > 0 -> {
                    val body = if (detailParts.isNotEmpty()) detailParts.joinToString("、") else "共 $totalWritten 条"
                    append("Health Connect 同步成功：$body")
                }
                typeErrors.isNotEmpty() -> append("Health Connect 同步失败：${typeErrors.first()}")
                else -> append("Health Connect 已是最新，暂无新增数据")
            }
            if (missingPermCount > 0) {
                append(" · 缺 $missingPermCount 项权限")
            } else if (typeErrors.isNotEmpty() && totalWritten > 0) {
                append(" · 部分跳过(${typeErrors.first()})")
            }
        }
        prefs.hcLastSyncStatus = summaryMsg
        val syncResult = HealthSyncResult(
            ok = typeErrors.isEmpty() || totalWritten > 0,
            writtenCount = totalWritten,
            pagesProcessed = pages,
            message = summaryMsg,
            hasMoreRemaining = hasMore,
        )
        _lastSyncEvent.value = System.currentTimeMillis() to syncResult
        syncResult
    }
}
