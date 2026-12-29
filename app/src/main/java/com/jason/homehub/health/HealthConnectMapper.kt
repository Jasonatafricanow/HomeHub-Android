package com.jason.homehub.health

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Volume
import com.jason.homehub.data.ActivityMinuteRecord
import com.jason.homehub.data.HealthExportPayload
import com.jason.homehub.data.HeartRateBucketData
import com.jason.homehub.data.HrvSampleData
import com.jason.homehub.data.ManualHealthSample
import com.jason.homehub.data.MindfulnessSessionData
import com.jason.homehub.data.NutritionMealData
import com.jason.homehub.data.SleepSessionData
import com.jason.homehub.data.SleepStagePoint
import com.jason.homehub.data.WorkoutSessionData
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

data class HealthConnectMappedBatch(
    val records: List<Record>,
    val stepsClientIdsToDelete: List<String> = emptyList(),
    val hydrationClientIdsToDelete: List<String> = emptyList(),
)

/**
 * Pure-JVM idempotent mapper converting NAS `/api/mobile/health/export` (schemaVersion 1 & 2)
 * records into Jetpack Health Connect [Record] instances with deterministic `clientRecordId`
 * and monotonic timestamp-based `clientRecordVersion` values.
 */
object HealthConnectMapper {
    private const val HR_BUCKET_MS = 15L * 60_000L
    private const val MIN_HRV_RMSSD = 1.0
    private const val MAX_HRV_RMSSD = 200.0

    private val BAND_DEVICE = Device(
        manufacturer = "Xiaomi",
        model = "Mi Band 11",
        type = Device.TYPE_FITNESS_BAND,
    )

    private val GARMIN_DEVICE = Device(
        manufacturer = "Garmin",
        model = "Forerunner 935",
        type = Device.TYPE_WATCH,
    )

    private fun autoMetadata(
        clientRecordId: String,
        version: Long = 1L,
        device: Device = BAND_DEVICE,
    ): Metadata = Metadata(
        clientRecordId = clientRecordId,
        clientRecordVersion = version.coerceAtLeast(1L),
        device = device,
        recordingMethod = Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED,
    )

    private fun manualMetadata(clientRecordId: String, version: Long = 1L): Metadata = Metadata(
        clientRecordId = clientRecordId,
        clientRecordVersion = version.coerceAtLeast(1L),
        recordingMethod = Metadata.RECORDING_METHOD_MANUAL_ENTRY,
    )

    fun mapExport(
        export: HealthExportPayload,
        zoneId: ZoneId = ZoneId.systemDefault(),
        now: Instant = Instant.now(),
    ): HealthConnectMappedBatch {
        val records = mutableListOf<Record>()
        val emittedSpo2TsMs = HashSet<Long>()

        val useLegacyHrBucketing = export.heartRateBuckets.isEmpty() && export.schemaVersion < 2
        records.addAll(
            mapActivityMinutes(
                minutes = export.activityMinutes,
                zoneId = zoneId,
                includeLegacyHrBuckets = useLegacyHrBucketing,
                emittedSpo2TsMs = emittedSpo2TsMs,
            ),
        )
        if (export.heartRateBuckets.isNotEmpty()) {
            records.addAll(mapHeartRateBuckets(export.heartRateBuckets, zoneId))
        }
        records.addAll(mapManualSamples(export.manualSamples, zoneId, emittedSpo2TsMs))

        val (dailyRecords, stepsIdsToDelete) = mapDailySummaries(export, zoneId, now)
        records.addAll(dailyRecords)

        records.addAll(mapSleepSessions(export.sleepSessions, zoneId, export.serverTimeMs))
        records.addAll(mapHrvSamples(export.hrvSamples, zoneId))

        val (hydrationRecords, hydrationIdsToDelete) = mapHydration(export, zoneId, now)
        records.addAll(hydrationRecords)

        records.addAll(mapNutrition(export, zoneId, now))
        records.addAll(mapBodyProfile(export, zoneId, now))
        records.addAll(mapWorkouts(export.workouts, zoneId, now, export.serverTimeMs))
        records.addAll(mapMindfulnessSessions(export.mindfulnessSessions, zoneId, now, export.serverTimeMs))

        return HealthConnectMappedBatch(
            records = records,
            stepsClientIdsToDelete = stepsIdsToDelete.distinct(),
            hydrationClientIdsToDelete = hydrationIdsToDelete.distinct(),
        )
    }

    fun mapExportToRecords(
        export: HealthExportPayload,
        zoneId: ZoneId = ZoneId.systemDefault(),
        now: Instant = Instant.now(),
    ): List<Record> = mapExport(export, zoneId, now).records

    internal fun mapActivityMinutes(
        minutes: List<ActivityMinuteRecord>,
        zoneId: ZoneId,
        includeLegacyHrBuckets: Boolean = true,
        emittedSpo2TsMs: MutableSet<Long> = HashSet(),
    ): List<Record> = buildList {
        val hrBuckets = LinkedHashMap<Long, MutableList<ActivityMinuteRecord>>()

        for (m in minutes) {
            if (m.tsMs <= 0L) continue
            val start = Instant.ofEpochMilli(m.tsMs)
            val end = Instant.ofEpochMilli(if (m.endTsMs > m.tsMs) m.endTsMs else m.tsMs + 60_000L)
            val startOff = zoneId.rules.getOffset(start)
            val endOff = zoneId.rules.getOffset(end)

            if (m.steps > 0) {
                add(
                    StepsRecord(
                        startTime = start,
                        startZoneOffset = startOff,
                        endTime = end,
                        endZoneOffset = endOff,
                        count = m.steps.toLong().coerceIn(1L, 1_000_000L),
                        metadata = autoMetadata("miband11:steps:${m.tsMs}", version = m.tsMs),
                    ),
                )
            }

            if (m.distanceCm in 1..100_000_000) {
                add(
                    DistanceRecord(
                        startTime = start,
                        startZoneOffset = startOff,
                        endTime = end,
                        endZoneOffset = endOff,
                        distance = Length.meters(m.distanceCm / 100.0),
                        metadata = autoMetadata("miband11:dist:${m.tsMs}", version = m.tsMs),
                    ),
                )
            }

            if (includeLegacyHrBuckets) {
                val hrVal = m.hr
                if (hrVal != null && hrVal in 1..300) {
                    val bucketStart = (m.tsMs / HR_BUCKET_MS) * HR_BUCKET_MS
                    hrBuckets.getOrPut(bucketStart) { mutableListOf() }.add(m)
                }
            }

            val spo2Val = m.spo2
            if (spo2Val != null && spo2Val in 50..100 && emittedSpo2TsMs.add(m.tsMs)) {
                add(
                    OxygenSaturationRecord(
                        time = start,
                        zoneOffset = startOff,
                        percentage = Percentage(spo2Val.toDouble()),
                        metadata = autoMetadata("miband11:spo2:${m.tsMs}", version = m.tsMs),
                    ),
                )
            }

            if (m.activeKcal in 1..100_000) {
                add(
                    ActiveCaloriesBurnedRecord(
                        startTime = start,
                        startZoneOffset = startOff,
                        endTime = end,
                        endZoneOffset = endOff,
                        energy = Energy.kilocalories(m.activeKcal.toDouble()),
                        metadata = autoMetadata("miband11:kcal:${m.tsMs}", version = m.tsMs),
                    ),
                )
            }
        }

        if (includeLegacyHrBuckets) {
            // Legacy v1 fallback: batch heart rate minutes into 15-minute series records
            for ((bucketStart, rows) in hrBuckets) {
                val byTs = LinkedHashMap<Long, HeartRateRecord.Sample>()
                rows.sortedBy { it.tsMs }.forEach { r ->
                    val bpm = r.hr?.toLong() ?: return@forEach
                    if (bpm in 1L..300L) {
                        byTs[r.tsMs] = HeartRateRecord.Sample(
                            time = Instant.ofEpochMilli(r.tsMs),
                            beatsPerMinute = bpm,
                        )
                    }
                }
                val samples = byTs.values.toList()
                if (samples.isEmpty()) continue
                val firstTime = samples.first().time
                val lastTime = samples.last().time
                val endTime = if (lastTime.isAfter(firstTime)) lastTime.plusSeconds(1) else firstTime.plusSeconds(60)
                add(
                    HeartRateRecord(
                        startTime = firstTime,
                        startZoneOffset = zoneId.rules.getOffset(firstTime),
                        endTime = endTime,
                        endZoneOffset = zoneId.rules.getOffset(endTime),
                        samples = samples,
                        metadata = autoMetadata("miband11:hr:$bucketStart", version = lastTime.toEpochMilli()),
                    ),
                )
            }
        }
    }

    internal fun mapHeartRateBuckets(
        buckets: List<HeartRateBucketData>,
        zoneId: ZoneId,
    ): List<HeartRateRecord> = buildList {
        for (bucket in buckets) {
            val byTs = LinkedHashMap<Long, HeartRateRecord.Sample>()
            bucket.samples.sortedBy { it.tsMs }.forEach { s ->
                if (s.tsMs > 0L && s.bpm in 1..300) {
                    byTs[s.tsMs] = HeartRateRecord.Sample(
                        time = Instant.ofEpochMilli(s.tsMs),
                        beatsPerMinute = s.bpm.toLong(),
                    )
                }
            }
            val samples = byTs.values.toList()
            if (samples.isEmpty()) continue
            val firstTime = samples.first().time
            val lastTime = samples.last().time
            val startTime = if (bucket.startTsMs > 0L && bucket.startTsMs <= firstTime.toEpochMilli()) {
                Instant.ofEpochMilli(bucket.startTsMs)
            } else {
                firstTime
            }
            val candidateEnd = if (bucket.endTsMs > lastTime.toEpochMilli()) {
                Instant.ofEpochMilli(bucket.endTsMs)
            } else if (lastTime.isAfter(firstTime)) {
                lastTime.plusSeconds(1)
            } else {
                firstTime.plusSeconds(60)
            }
            val endTime = if (candidateEnd.isAfter(startTime)) candidateEnd else startTime.plusSeconds(60)
            val version = bucket.version.takeIf { it > 0L } ?: lastTime.toEpochMilli()
            add(
                HeartRateRecord(
                    startTime = startTime,
                    startZoneOffset = zoneId.rules.getOffset(startTime),
                    endTime = endTime,
                    endZoneOffset = zoneId.rules.getOffset(endTime),
                    samples = samples,
                    metadata = autoMetadata(bucket.recordId, version = version),
                ),
            )
        }
    }

    internal fun mapManualSamples(
        samples: List<ManualHealthSample>,
        zoneId: ZoneId,
        emittedSpo2TsMs: MutableSet<Long>,
    ): List<Record> = buildList {
        for (m in samples) {
            if (m.tsMs <= 0L) continue
            val isSpo2 = m.kind.equals("spo2", ignoreCase = true) || m.sampleType == 18
            if (!isSpo2) continue
            val pct = m.value ?: continue
            if (pct !in 50..100) continue
            if (!emittedSpo2TsMs.add(m.tsMs)) continue
            val time = Instant.ofEpochMilli(m.tsMs)
            add(
                OxygenSaturationRecord(
                    time = time,
                    zoneOffset = zoneId.rules.getOffset(time),
                    percentage = Percentage(pct.toDouble()),
                    metadata = autoMetadata("miband11:spo2:${m.tsMs}", version = m.tsMs),
                ),
            )
        }
    }

    internal fun mapHrvSamples(
        samples: List<HrvSampleData>,
        zoneId: ZoneId,
    ): List<HeartRateVariabilityRmssdRecord> = buildList {
        for (s in samples) {
            if (s.tsMs <= 0L) continue
            val hrv = s.hrvMs.toDouble()
            if (hrv < MIN_HRV_RMSSD || hrv > MAX_HRV_RMSSD) {
                continue
            }
            val time = Instant.ofEpochMilli(s.tsMs)
            add(
                HeartRateVariabilityRmssdRecord(
                    time = time,
                    zoneOffset = zoneId.rules.getOffset(time),
                    heartRateVariabilityMillis = hrv,
                    metadata = autoMetadata(s.recordId.ifBlank { "miband11:hrv:${s.tsMs}" }, version = s.tsMs),
                ),
            )
        }
    }

    internal fun mapDailySummaries(
        export: HealthExportPayload,
        zoneId: ZoneId,
        now: Instant,
    ): Pair<List<Record>, List<String>> {
        val records = mutableListOf<Record>()
        val stepsToDelete = mutableListOf<String>()

        for (d in export.dailySummaries) {
            val parsedDate = runCatching { LocalDate.parse(d.dayDate) }.getOrNull()
            val summaryVersion = d.tsMs.takeIf { it > 0L } ?: export.serverTimeMs.coerceAtLeast(1L)

            val rhr = d.hrResting
            if (rhr != null && rhr in 20..220) {
                val candidateTime = when {
                    parsedDate != null -> parsedDate.atTime(12, 0).atZone(zoneId).toInstant()
                    d.tsMs > 0L -> Instant.ofEpochMilli(d.tsMs)
                    else -> now
                }
                val time = if (candidateTime.isAfter(now)) now else candidateTime
                records.add(
                    RestingHeartRateRecord(
                        time = time,
                        zoneOffset = zoneId.rules.getOffset(time),
                        beatsPerMinute = rhr.toLong(),
                        metadata = autoMetadata("miband11:rhr:${d.dayDate}", version = summaryVersion),
                    ),
                )
            }

            val rawCal = maxOf(d.calories ?: 0, d.activeCalories ?: 0)
            if (rawCal in 1..1_000_000 && parsedDate != null) {
                val dayStart = parsedDate.atStartOfDay(zoneId).toInstant()
                val dayEnd = parsedDate.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1)
                val end = if (dayEnd.isAfter(now)) now else dayEnd
                if (end.isAfter(dayStart)) {
                    // Mi Band 11 DailySummary v5 reports active calories (~200-500 kcal), NOT BMR+active.
                    // Combine elapsed-day BMR + active calories so Google Health TotalCaloriesBurned is accurate
                    // without double-counting if a future firmware already reports >= BMR.
                    val bmrPerDay = export.bodyProfile?.bmr?.takeIf { it in 500..10_000 }
                    val totalBurnKcal = if (bmrPerDay != null && rawCal < bmrPerDay) {
                        val elapsedSec = java.time.Duration.between(dayStart, end).seconds.coerceIn(0L, 86_400L)
                        val basalKcal = bmrPerDay * (elapsedSec.toDouble() / 86_400.0)
                        (basalKcal + rawCal.toDouble()).coerceIn(1.0, 1_000_000.0)
                    } else {
                        rawCal.toDouble()
                    }
                    val calVersion = maxOf(summaryVersion, export.serverTimeMs).coerceAtLeast(1L)
                    records.add(
                        TotalCaloriesBurnedRecord(
                            startTime = dayStart,
                            startZoneOffset = zoneId.rules.getOffset(dayStart),
                            endTime = end,
                            endZoneOffset = zoneId.rules.getOffset(end),
                            energy = Energy.kilocalories(totalBurnKcal),
                            metadata = autoMetadata("miband11:totalkcal:${d.dayDate}", version = calVersion),
                        ),
                    )
                }
            }

            val reconcileId = d.stepsReconcileId.ifBlank {
                if (export.schemaVersion >= 2) "miband11:steps-reconcile:${d.dayDate}" else ""
            }
            if (reconcileId.isNotBlank()) {
                if (d.stepsReconcileDelta > 0 && parsedDate != null) {
                    val dayStart = parsedDate.atStartOfDay(zoneId).toInstant()
                    val dayEnd = parsedDate.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1)
                    val end = if (dayEnd.isAfter(now)) now else dayEnd
                    if (end.isAfter(dayStart)) {
                        val candStart = end.minusSeconds(60)
                        val start = if (candStart.isBefore(dayStart)) dayStart else candStart
                        val reconcileVersion = export.serverTimeMs.takeIf { it > 0L } ?: summaryVersion
                        records.add(
                            StepsRecord(
                                startTime = start,
                                startZoneOffset = zoneId.rules.getOffset(start),
                                endTime = end,
                                endZoneOffset = zoneId.rules.getOffset(end),
                                count = d.stepsReconcileDelta.toLong().coerceIn(1L, 1_000_000L),
                                metadata = autoMetadata(reconcileId, version = reconcileVersion),
                            ),
                        )
                    }
                } else if (d.stepsReconcileDelta == 0) {
                    stepsToDelete.add(reconcileId)
                }
            }
        }
        return records to stepsToDelete
    }

    internal fun mapSleepSessions(
        sessions: List<SleepSessionData>,
        zoneId: ZoneId,
        serverTimeMs: Long = 0L,
    ): List<Record> = buildList {
        for (s in sessions) {
            if (s.startTsMs <= 0L || s.wakeupTsMs <= s.startTsMs) continue
            val start = Instant.ofEpochMilli(s.startTsMs)
            val end = Instant.ofEpochMilli(s.wakeupTsMs)
            val rawStages = buildSleepStages(s.stages, s.startTsMs, s.wakeupTsMs)
            // If firmware didn't emit stage transitions (e.g. short daytime nap), emit a single honest
            // STAGE_TYPE_SLEEPING span rather than an empty list so Google Fit doesn't show "missing third-party data".
            val stages = if (rawStages.isNotEmpty()) {
                rawStages
            } else {
                listOf(
                    SleepSessionRecord.Stage(
                        startTime = start,
                        endTime = end,
                        stage = SleepSessionRecord.STAGE_TYPE_SLEEPING,
                    ),
                )
            }
            val sleepVersion = maxOf(s.wakeupTsMs, serverTimeMs).coerceAtLeast(1L)
            add(
                SleepSessionRecord(
                    startTime = start,
                    startZoneOffset = zoneId.rules.getOffset(start),
                    endTime = end,
                    endZoneOffset = zoneId.rules.getOffset(end),
                    title = "小米手环 11 睡眠",
                    notes = buildString {
                        append("总时长 ${s.totalMin} 分钟")
                        if (s.deepMin != null) append(" · 深睡 ${s.deepMin}m")
                        if (s.lightMin != null) append(" · 浅睡 ${s.lightMin}m")
                        if (s.remMin != null) append(" · REM ${s.remMin}m")
                        if (s.hrvAvg != null) {
                            append(" · HRV ${s.hrvAvg}ms")
                            if (s.hrvMin != null && s.hrvMax != null) {
                                append(" (${s.hrvMin}–${s.hrvMax})")
                            }
                        }
                    },
                    stages = stages,
                    metadata = autoMetadata(
                        clientRecordId = s.recordId.ifBlank { "miband11:sleep:${s.startTsMs}" },
                        version = sleepVersion,
                    ),
                ),
            )
        }
    }

    /**
     * Convert transition timestamps into strictly non-overlapping, in-bounds Health Connect stages.
     * Prioritizes `stageName` (matching live Mi Band 11 `DEEP`/`LIGHT`/`REM`/`AWAKE` strings) before
     * falling back to `stageCode`.
     */
    internal fun buildSleepStages(
        points: List<SleepStagePoint>,
        sessionStartMs: Long,
        sessionEndMs: Long,
    ): List<SleepSessionRecord.Stage> {
        if (points.isEmpty() || sessionEndMs <= sessionStartMs) return emptyList()
        val sorted = points
            .filter { it.tsMs in sessionStartMs until sessionEndMs }
            .sortedBy { it.tsMs }
            .distinctBy { it.tsMs }
        if (sorted.isEmpty()) return emptyList()

        return buildList {
            for (i in sorted.indices) {
                val cur = sorted[i]
                val nextMs = if (i + 1 < sorted.size) sorted[i + 1].tsMs else sessionEndMs
                val segStart = cur.tsMs.coerceAtLeast(sessionStartMs)
                val segEnd = nextMs.coerceAtMost(sessionEndMs)
                if (segEnd <= segStart) continue
                add(
                    SleepSessionRecord.Stage(
                        startTime = Instant.ofEpochMilli(segStart),
                        endTime = Instant.ofEpochMilli(segEnd),
                        stage = mapSleepStageType(cur.stageName, cur.stageCode),
                    ),
                )
            }
        }
    }

    internal fun mapSleepStageType(stageName: String, stageCode: Int): Int {
        when (stageName.trim().lowercase(Locale.US)) {
            "deep" -> return SleepSessionRecord.STAGE_TYPE_DEEP
            "light" -> return SleepSessionRecord.STAGE_TYPE_LIGHT
            "rem" -> return SleepSessionRecord.STAGE_TYPE_REM
            "awake" -> return SleepSessionRecord.STAGE_TYPE_AWAKE
            "out_of_bed" -> return SleepSessionRecord.STAGE_TYPE_OUT_OF_BED
            "sleeping" -> return SleepSessionRecord.STAGE_TYPE_SLEEPING
        }
        // Fallback by code (Mi Band 11 raw_store uses 2=DEEP, 3=LIGHT, 4=REM, 5=AWAKE; spec fallback 0=AWAKE, 1=LIGHT)
        return when (stageCode) {
            2 -> SleepSessionRecord.STAGE_TYPE_DEEP
            3, 1 -> SleepSessionRecord.STAGE_TYPE_LIGHT
            4 -> SleepSessionRecord.STAGE_TYPE_REM
            5, 0 -> SleepSessionRecord.STAGE_TYPE_AWAKE
            else -> SleepSessionRecord.STAGE_TYPE_UNKNOWN
        }
    }

    internal fun mapHydration(
        export: HealthExportPayload,
        zoneId: ZoneId,
        now: Instant,
    ): Pair<List<HydrationRecord>, List<String>> {
        if (export.hydrationDaily.isNotEmpty()) {
            val records = mutableListOf<HydrationRecord>()
            val idsToDelete = mutableListOf<String>()
            for (h in export.hydrationDaily) {
                if (h.volumeMl <= 0) {
                    if (h.recordId.isNotBlank()) idsToDelete.add(h.recordId)
                    continue
                }
                val parsedDate = runCatching { LocalDate.parse(h.dayDate) }.getOrNull()
                val rawStart = when {
                    h.startTsMs > 0L -> Instant.ofEpochMilli(h.startTsMs)
                    parsedDate != null -> parsedDate.atStartOfDay(zoneId).toInstant()
                    else -> now.minusSeconds(60)
                }
                val rawEnd = when {
                    h.endTsMs > h.startTsMs -> Instant.ofEpochMilli(h.endTsMs)
                    else -> rawStart.plusSeconds(60)
                }
                val safeEnd = if (rawEnd.isAfter(now)) now else rawEnd
                val safeStart = if (!rawStart.isBefore(safeEnd)) safeEnd.minusSeconds(60) else rawStart
                val version = h.updatedAtMs.takeIf { it > 0L } ?: export.serverTimeMs.coerceAtLeast(1L)
                records.add(
                    HydrationRecord(
                        startTime = safeStart,
                        startZoneOffset = zoneId.rules.getOffset(safeStart),
                        endTime = safeEnd,
                        endZoneOffset = zoneId.rules.getOffset(safeEnd),
                        volume = Volume.milliliters(h.volumeMl.toDouble().coerceAtMost(100_000.0)),
                        metadata = manualMetadata(
                            clientRecordId = h.recordId,
                            version = version,
                        ),
                    ),
                )
            }
            return records to idsToDelete
        }

        if (export.schemaVersion >= 2) {
            return emptyList<HydrationRecord>() to emptyList()
        }

        val h = export.hydration ?: return emptyList<HydrationRecord>() to emptyList()
        if (h.volumeMl <= 0) return emptyList<HydrationRecord>() to emptyList()
        val cycleKey = h.cycleKey.ifBlank {
            export.summary?.cycle?.key.orEmpty().ifBlank { LocalDate.now(zoneId).toString() }
        }
        val anchorSec = export.summary?.cycle?.anchorTsSec ?: 0L
        val rawStart = when {
            anchorSec > 1_700_000_000L -> Instant.ofEpochSecond(anchorSec)
            else -> LocalDate.now(zoneId).atStartOfDay(zoneId).toInstant()
        }
        val safeStart = if (rawStart.isAfter(now.minusSeconds(60))) now.minusSeconds(60) else rawStart
        val safeEnd = now
        val version = h.updatedAtMs.takeIf { it > 0L } ?: h.count.toLong().coerceAtLeast(1L)
        return listOf(
            HydrationRecord(
                startTime = safeStart,
                startZoneOffset = zoneId.rules.getOffset(safeStart),
                endTime = safeEnd,
                endZoneOffset = zoneId.rules.getOffset(safeEnd),
                volume = Volume.milliliters(h.volumeMl.toDouble().coerceAtMost(100_000.0)),
                metadata = manualMetadata(
                    clientRecordId = "miband11:water:$cycleKey",
                    version = version,
                ),
            ),
        ) to emptyList()
    }

    internal fun mapNutrition(
        export: HealthExportPayload,
        zoneId: ZoneId,
        now: Instant,
    ): List<Record> {
        if (export.nutritionMeals.isNotEmpty()) {
            val slotFallbackCounts = mutableMapOf<Pair<LocalDate, Int>, Int>()
            return buildList {
                for (meal in export.nutritionMeals) {
                    if (meal.kcal !in 1..100_000) continue
                    val mealType = mapMealType(meal.slot)
                    val parsedDate = runCatching { LocalDate.parse(meal.date) }.getOrNull()
                    val slotKey = parsedDate?.let { it to mealType }
                    val fallbackIdx = slotKey?.let { slotFallbackCounts[it] ?: 0 } ?: 0
                    val start = resolveNutritionMealStartTime(
                        meal = meal,
                        mealType = mealType,
                        parsedDate = parsedDate,
                        zoneId = zoneId,
                        now = now,
                        slotFallbackIndex = fallbackIdx,
                    )
                    if (slotKey != null && meal.eatenAtMs <= 1_700_000_000_000L) {
                        val usedCreated = meal.createdAtMs > 1_700_000_000_000L &&
                            Instant.ofEpochMilli(meal.createdAtMs).atZone(zoneId).let { z ->
                                z.toLocalDate() == parsedDate && isPlausibleCreatedHourForMealSlot(mealType, z.hour)
                            }
                        if (!usedCreated) {
                            slotFallbackCounts[slotKey] = fallbackIdx + 1
                        }
                    }
                    val end = start.plusSeconds(60)
                    val version = maxOf(export.serverTimeMs, meal.eatenAtMs, meal.createdAtMs, 1L)
                    add(
                        NutritionRecord(
                            startTime = start,
                            startZoneOffset = zoneId.rules.getOffset(start),
                            endTime = end,
                            endZoneOffset = zoneId.rules.getOffset(end),
                            energy = Energy.kilocalories(meal.kcal.toDouble()),
                            protein = meal.proteinG?.takeIf { it > 0.0 && it <= 100_000.0 }?.let { Mass.grams(it) },
                            totalCarbohydrate = meal.carbsG?.takeIf { it > 0.0 && it <= 100_000.0 }?.let { Mass.grams(it) },
                            totalFat = meal.fatG?.takeIf { it > 0.0 && it <= 100_000.0 }?.let { Mass.grams(it) },
                            name = meal.name,
                            mealType = mealType,
                            metadata = manualMetadata(
                                clientRecordId = meal.recordId,
                                version = version,
                            ),
                        ),
                    )
                }
            }
        }

        if (export.schemaVersion >= 2) return emptyList()

        val diet = export.summary?.diet ?: return emptyList()
        if (diet.mealsScope != "today" || diet.date.isBlank() || diet.meals.isEmpty()) return emptyList()
        val parsedDate = runCatching { LocalDate.parse(diet.date) }.getOrNull() ?: return emptyList()

        return buildList {
            diet.meals.forEachIndexed { idx, meal ->
                val kcal = meal.kcal ?: return@forEachIndexed
                if (kcal !in 1..100_000) return@forEachIndexed

                val mealType = mapMealType(meal.slot)
                val defaultStart = parsedDate
                    .atTime(defaultHourForMeal(mealType), (idx * 2).coerceAtMost(58))
                    .atZone(zoneId)
                    .toInstant()
                val rawStart = if (idx == 0 && diet.lastMealTsSec > 1_700_000_000L) {
                    val lastInstant = Instant.ofEpochSecond(diet.lastMealTsSec)
                    val lastZoned = lastInstant.atZone(zoneId)
                    if (lastZoned.toLocalDate() == parsedDate && isPlausibleCreatedHourForMealSlot(mealType, lastZoned.hour)) {
                        lastInstant
                    } else {
                        defaultStart
                    }
                } else {
                    defaultStart
                }
                val start = if (rawStart.isAfter(now.minusSeconds(60))) now.minusSeconds(60) else rawStart
                val end = start.plusSeconds(60)
                val off: ZoneOffset = zoneId.rules.getOffset(start)

                add(
                    NutritionRecord(
                        startTime = start,
                        startZoneOffset = off,
                        endTime = end,
                        endZoneOffset = zoneId.rules.getOffset(end),
                        energy = Energy.kilocalories(kcal.toDouble()),
                        protein = meal.proteinG?.takeIf { it > 0.0 }?.let { Mass.grams(it) },
                        totalCarbohydrate = meal.carbsG?.takeIf { it > 0.0 }?.let { Mass.grams(it) },
                        totalFat = meal.fatG?.takeIf { it > 0.0 }?.let { Mass.grams(it) },
                        name = meal.name,
                        mealType = mealType,
                        metadata = manualMetadata(
                            clientRecordId = "miband11:diet:${diet.date}:$idx",
                            version = export.serverTimeMs.takeIf { it > 0L } ?: kcal.toLong().coerceAtLeast(1L),
                        ),
                    ),
                )
            }
        }
    }

    internal fun mapBodyProfile(
        export: HealthExportPayload,
        zoneId: ZoneId,
        now: Instant,
    ): List<Record> = buildList {
        val p = export.bodyProfile ?: return@buildList
        val rawProfileTime = if (p.profileUpdatedAtMs > 0L) Instant.ofEpochMilli(p.profileUpdatedAtMs) else now
        val profileTime = if (rawProfileTime.isAfter(now)) now else rawProfileTime
        val profileVersion = maxOf(p.profileUpdatedAtMs, export.serverTimeMs).coerceAtLeast(1L)

        val weightKg = p.weightKg
        if (weightKg != null && weightKg in 1.0..1000.0) {
            val rawWeightTime = when {
                p.weightMeasuredAtMs > 0L -> Instant.ofEpochMilli(p.weightMeasuredAtMs)
                p.weightDate.isNotBlank() -> runCatching {
                    LocalDate.parse(p.weightDate).atTime(8, 0).atZone(zoneId).toInstant()
                }.getOrNull() ?: profileTime
                else -> profileTime
            }
            val weightTime = if (rawWeightTime.isAfter(now)) now else rawWeightTime
            val weightDateKey = p.weightDate.ifBlank { weightTime.atZone(zoneId).toLocalDate().toString() }
            val weightVersion = maxOf(p.weightMeasuredAtMs, p.profileUpdatedAtMs, export.serverTimeMs).coerceAtLeast(1L)
            add(
                WeightRecord(
                    time = weightTime,
                    zoneOffset = zoneId.rules.getOffset(weightTime),
                    weight = Mass.kilograms(weightKg),
                    metadata = manualMetadata("miband11:weight:$weightDateKey", version = weightVersion),
                ),
            )
        }

        val heightCm = p.heightCm
        if (heightCm != null && heightCm in 30.0..300.0) {
            add(
                HeightRecord(
                    time = profileTime,
                    zoneOffset = zoneId.rules.getOffset(profileTime),
                    height = Length.meters(heightCm / 100.0),
                    metadata = manualMetadata("miband11:height:profile", version = profileVersion),
                ),
            )
        }

        val bmr = p.bmr
        if (bmr != null && bmr in 100..10_000) {
            add(
                BasalMetabolicRateRecord(
                    time = profileTime,
                    zoneOffset = zoneId.rules.getOffset(profileTime),
                    basalMetabolicRate = Power.kilocaloriesPerDay(bmr.toDouble()),
                    metadata = manualMetadata("miband11:bmr:profile", version = profileVersion),
                ),
            )
        }
    }

    internal fun mapWorkouts(
        workouts: List<WorkoutSessionData>,
        zoneId: ZoneId,
        now: Instant,
        serverTimeMs: Long = 0L,
    ): List<ExerciseSessionRecord> = buildList {
        for (w in workouts) {
            if (w.startTsMs <= 0L || w.endTsMs <= w.startTsMs) continue
            val start = Instant.ofEpochMilli(w.startTsMs)
            val rawEnd = Instant.ofEpochMilli(w.endTsMs)
            val end = if (rawEnd.isAfter(now)) now else rawEnd
            if (!end.isAfter(start)) continue
            val notes = w.notes.ifBlank {
                buildList {
                    w.distanceM?.takeIf { it > 0 }?.let { add("${it}m") }
                    w.avgHr?.takeIf { it > 0 }?.let { add("均心率 $it bpm") }
                    w.maxSpeedKmh?.takeIf { it > 0.0 }?.let { add("极速 $it km/h") }
                }.joinToString(" · ")
            }.ifBlank { null }
            val workoutDevice = if (w.source.contains("garmin", ignoreCase = true)) GARMIN_DEVICE else BAND_DEVICE
            add(
                ExerciseSessionRecord(
                    startTime = start,
                    startZoneOffset = zoneId.rules.getOffset(start),
                    endTime = end,
                    endZoneOffset = zoneId.rules.getOffset(end),
                    exerciseType = mapExerciseType(w.exerciseType),
                    title = w.title.ifBlank { null },
                    notes = notes,
                    metadata = autoMetadata(
                        clientRecordId = w.recordId,
                        version = maxOf(w.endTsMs, serverTimeMs).coerceAtLeast(1L),
                        device = workoutDevice,
                    ),
                ),
            )
        }
    }

    internal fun mapMindfulnessSessions(
        sessions: List<MindfulnessSessionData>,
        zoneId: ZoneId,
        now: Instant,
        serverTimeMs: Long = 0L,
    ): List<MindfulnessSessionRecord> = buildList {
        for (m in sessions) {
            if (m.startTsMs <= 0L || m.endTsMs <= m.startTsMs) continue
            val start = Instant.ofEpochMilli(m.startTsMs)
            val rawEnd = Instant.ofEpochMilli(m.endTsMs)
            val end = if (rawEnd.isAfter(now)) now else rawEnd
            if (!end.isAfter(start)) continue
            val sessionType = mapMindfulnessType(m.sessionType)
            val title = if (sessionType == MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING) {
                "小米手环 11 呼吸训练"
            } else {
                "小米手环 11 正念"
            }
            val notes = buildString {
                append("时长 ${m.durationSec} 秒")
                if (m.hrBefore != null && m.hrAfter != null) {
                    append(" · 心率 ${m.hrBefore} → ${m.hrAfter} bpm")
                }
            }
            add(
                MindfulnessSessionRecord(
                    startTime = start,
                    startZoneOffset = zoneId.rules.getOffset(start),
                    endTime = end,
                    endZoneOffset = zoneId.rules.getOffset(end),
                    mindfulnessSessionType = sessionType,
                    title = title,
                    notes = notes,
                    metadata = autoMetadata(m.recordId, version = maxOf(m.endTsMs, serverTimeMs).coerceAtLeast(1L)),
                ),
            )
        }
    }

    internal fun mapExerciseType(rawType: String): Int = when (rawType.trim().lowercase(Locale.US)) {
        "strength_training", "kettlebell", "kb" -> ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        "weightlifting" -> ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING
        "soccer", "football" -> ExerciseSessionRecord.EXERCISE_TYPE_SOCCER
        "running", "run" -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        "treadmill", "running_treadmill" -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
        "walking", "walk" -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
        "biking", "cycling" -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
        "biking_stationary", "indoor_cycling" -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY
        "hiking" -> ExerciseSessionRecord.EXERCISE_TYPE_HIKING
        "swimming", "swimming_pool" -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
        "swimming_open_water" -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER
        "elliptical" -> ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL
        "rowing_machine", "rowing" -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE
        "jump_rope", "calisthenics" -> ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS
        "hiit", "high_intensity_interval_training" -> ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
        "badminton" -> ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON
        "basketball" -> ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL
        "volleyball" -> ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL
        "table_tennis" -> ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS
        "tennis" -> ExerciseSessionRecord.EXERCISE_TYPE_TENNIS
        "boxing" -> ExerciseSessionRecord.EXERCISE_TYPE_BOXING
        "martial_arts" -> ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS
        "yoga" -> ExerciseSessionRecord.EXERCISE_TYPE_YOGA
        "pilates" -> ExerciseSessionRecord.EXERCISE_TYPE_PILATES
        "stretching" -> ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING
        "gymnastics" -> ExerciseSessionRecord.EXERCISE_TYPE_GYMNASTICS
        "rock_climbing" -> ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING
        "stair_climbing" -> ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING
        "stair_climbing_machine" -> ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE
        "frisbee_disc" -> ExerciseSessionRecord.EXERCISE_TYPE_FRISBEE_DISC
        "golf" -> ExerciseSessionRecord.EXERCISE_TYPE_GOLF
        "skiing" -> ExerciseSessionRecord.EXERCISE_TYPE_SKIING
        "snowboarding" -> ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING
        else -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
    }

    internal fun mapMindfulnessType(rawType: String): Int = when (rawType.trim().lowercase(Locale.US)) {
        "", "breathing", "breath", "guided_breathing" -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING
        "meditation" -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_MEDITATION
        "music" -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_MUSIC
        "movement" -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_MOVEMENT
        "unguided" -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_UNGUIDED
        "unknown" -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_UNKNOWN
        else -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_OTHER
    }

    internal fun isPlausibleCreatedHourForMealSlot(mealType: Int, hour: Int): Boolean = when (mealType) {
        MealType.MEAL_TYPE_BREAKFAST -> hour in 4..11
        else -> true
    }

    internal fun resolveNutritionMealStartTime(
        meal: NutritionMealData,
        mealType: Int,
        parsedDate: LocalDate?,
        zoneId: ZoneId,
        now: Instant,
        slotFallbackIndex: Int = 0,
    ): Instant {
        val fallbackStart = parsedDate?.let { d ->
            val minuteOffset = slotFallbackIndex.coerceIn(0, 58)
            d.atTime(defaultHourForMeal(mealType), minuteOffset).atZone(zoneId).toInstant()
        } ?: now.minusSeconds(60)

        val rawStart = when {
            meal.eatenAtMs > 1_700_000_000_000L -> Instant.ofEpochMilli(meal.eatenAtMs)
            meal.createdAtMs > 1_700_000_000_000L -> {
                val createdInstant = Instant.ofEpochMilli(meal.createdAtMs)
                if (parsedDate == null) {
                    createdInstant
                } else {
                    val createdZoned = createdInstant.atZone(zoneId)
                    val sameDay = createdZoned.toLocalDate() == parsedDate
                    if (sameDay && isPlausibleCreatedHourForMealSlot(mealType, createdZoned.hour)) {
                        createdInstant
                    } else {
                        fallbackStart
                    }
                }
            }
            else -> fallbackStart
        }
        return if (rawStart.isAfter(now.minusSeconds(60))) now.minusSeconds(60) else rawStart
    }

    private fun defaultHourForMeal(mealType: Int): Int = when (mealType) {
        MealType.MEAL_TYPE_BREAKFAST -> 8
        MealType.MEAL_TYPE_LUNCH -> 12
        MealType.MEAL_TYPE_DINNER -> 18
        else -> 15
    }

    internal fun mapMealType(slot: String): Int {
        val clean = slot.trim()
        val lower = clean.lowercase(Locale.ROOT)
        return when {
            clean.contains("早") || lower.contains("breakfast") -> MealType.MEAL_TYPE_BREAKFAST
            clean.contains("下午茶") -> MealType.MEAL_TYPE_SNACK
            clean.contains("午") || clean.contains("中") || lower.contains("lunch") -> MealType.MEAL_TYPE_LUNCH
            clean.contains("晚") || lower.contains("dinner") || lower.contains("supper") -> MealType.MEAL_TYPE_DINNER
            clean.contains("加") || clean.contains("宵") || clean.contains("零食") ||
                clean.contains("点心") || clean.contains("练前") || clean.contains("练后") ||
                lower.contains("snack") -> MealType.MEAL_TYPE_SNACK
            else -> MealType.MEAL_TYPE_UNKNOWN
        }
    }
}
