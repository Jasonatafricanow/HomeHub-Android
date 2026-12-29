package com.jason.homehub.data

import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.optCleanString(key: String): String {
    if (!has(key) || isNull(key)) return ""
    val raw = optString(key, "").trim()
    return if (raw == "null") "" else raw
}

private fun JSONObject.optNullableInt(key: String): Int? {
    if (!has(key) || isNull(key)) return null
    val v = opt(key)
    return when (v) {
        is Number -> v.toInt()
        is String -> v.trim().toDoubleOrNull()?.toInt()
        else -> null
    }
}

private fun JSONObject.optNullableLong(key: String): Long? {
    if (!has(key) || isNull(key)) return null
    val v = opt(key)
    return when (v) {
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull()
        else -> null
    }
}

private fun JSONObject.optNullableDouble(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    val v = opt(key)
    val d = when (v) {
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull()
        else -> null
    }
    return if (d != null && d.isFinite()) d else null
}

data class ActivityMinuteRecord(
    val recordId: String,
    val tsMs: Long,
    val endTsMs: Long,
    val steps: Int,
    val hr: Int?,
    val spo2: Int?,
    val distanceCm: Int = 0,
    val activeKcal: Int = 0,
) {
    companion object {
        fun fromJson(obj: JSONObject?): ActivityMinuteRecord? {
            if (obj == null) return null
            val tsMs = obj.optNullableLong("tsMs") ?: return null
            if (tsMs <= 0L) return null
            val endTsMs = obj.optNullableLong("endTsMs")?.takeIf { it > tsMs } ?: (tsMs + 60_000L)
            return ActivityMinuteRecord(
                recordId = obj.optCleanString("recordId").ifBlank { "miband11:min:$tsMs" },
                tsMs = tsMs,
                endTsMs = endTsMs,
                steps = obj.optNullableInt("steps") ?: 0,
                hr = obj.optNullableInt("hr"),
                spo2 = obj.optNullableInt("spo2"),
                distanceCm = (obj.optNullableInt("distanceCm") ?: 0).coerceAtLeast(0),
                activeKcal = obj.optNullableInt("activeKcal") ?: 0,
            )
        }
    }
}

data class HeartRateBucketSample(
    val tsMs: Long,
    val bpm: Int,
) {
    companion object {
        fun fromJson(obj: JSONObject?): HeartRateBucketSample? {
            if (obj == null) return null
            val tsMs = obj.optNullableLong("tsMs") ?: return null
            val bpm = obj.optNullableInt("bpm") ?: return null
            if (tsMs <= 0L || bpm !in 1..300) return null
            return HeartRateBucketSample(tsMs = tsMs, bpm = bpm)
        }
    }
}

data class HeartRateBucketData(
    val recordId: String,
    val bucketStartMs: Long,
    val startTsMs: Long,
    val endTsMs: Long,
    val version: Long,
    val samples: List<HeartRateBucketSample>,
) {
    companion object {
        fun fromJson(obj: JSONObject?): HeartRateBucketData? {
            if (obj == null) return null
            val bucketStartMs = obj.optNullableLong("bucketStartMs") ?: 0L
            val sampArr = obj.optJSONArray("samples")
            val samples = buildList {
                if (sampArr != null) {
                    for (i in 0 until sampArr.length()) {
                        HeartRateBucketSample.fromJson(sampArr.optJSONObject(i))?.let { add(it) }
                    }
                }
            }
            if (samples.isEmpty()) return null
            val firstTs = samples.minOf { it.tsMs }
            val lastTs = samples.maxOf { it.tsMs }
            val startTsMs = obj.optNullableLong("startTsMs")?.takeIf { it > 0L } ?: firstTs
            val endTsMs = obj.optNullableLong("endTsMs")?.takeIf { it > startTsMs }
                ?: if (lastTs > firstTs) lastTs + 1000L else firstTs + 60_000L
            val resolvedBucketStart = if (bucketStartMs > 0L) bucketStartMs else firstTs
            return HeartRateBucketData(
                recordId = obj.optCleanString("recordId").ifBlank { "miband11:hr:$resolvedBucketStart" },
                bucketStartMs = resolvedBucketStart,
                startTsMs = startTsMs,
                endTsMs = endTsMs,
                version = (obj.optNullableLong("version") ?: lastTs).coerceAtLeast(1L),
                samples = samples,
            )
        }
    }
}

data class SleepStagePoint(
    val tsMs: Long,
    val stageCode: Int,
    val stageName: String,
) {
    companion object {
        fun fromJson(obj: JSONObject?): SleepStagePoint? {
            if (obj == null) return null
            val tsMs = obj.optNullableLong("tsMs") ?: return null
            if (tsMs <= 0L) return null
            return SleepStagePoint(
                tsMs = tsMs,
                stageCode = obj.optNullableInt("stageCode") ?: -1,
                stageName = obj.optCleanString("stageName"),
            )
        }
    }
}

data class SleepSessionData(
    val recordId: String,
    val startTsMs: Long,
    val wakeupTsMs: Long,
    val totalMin: Int,
    val deepMin: Int?,
    val lightMin: Int?,
    val remMin: Int?,
    val awakeMin: Int?,
    val hrvAvg: Int? = null,
    val hrvMin: Int? = null,
    val hrvMax: Int? = null,
    val stages: List<SleepStagePoint>,
) {
    companion object {
        fun fromJson(obj: JSONObject?): SleepSessionData? {
            if (obj == null) return null
            val start = obj.optNullableLong("startTsMs") ?: return null
            val wake = obj.optNullableLong("wakeupTsMs") ?: return null
            if (start <= 0L || wake <= start) return null
            val stagesArr = obj.optJSONArray("stages")
            val stages = buildList {
                if (stagesArr != null) {
                    for (i in 0 until stagesArr.length()) {
                        SleepStagePoint.fromJson(stagesArr.optJSONObject(i))?.let { add(it) }
                    }
                }
            }
            return SleepSessionData(
                recordId = obj.optCleanString("recordId").ifBlank { "miband11:sleep:$start" },
                startTsMs = start,
                wakeupTsMs = wake,
                totalMin = obj.optNullableInt("totalMin") ?: ((wake - start) / 60_000L).toInt().coerceAtLeast(1),
                deepMin = obj.optNullableInt("deepMin"),
                lightMin = obj.optNullableInt("lightMin"),
                remMin = obj.optNullableInt("remMin"),
                awakeMin = obj.optNullableInt("awakeMin"),
                hrvAvg = obj.optNullableInt("hrvAvg"),
                hrvMin = obj.optNullableInt("hrvMin"),
                hrvMax = obj.optNullableInt("hrvMax"),
                stages = stages,
            )
        }
    }
}

data class HrvSampleData(
    val recordId: String,
    val tsMs: Long,
    val localDate: String,
    val hrvMs: Int,
    val metric: String = "rmssd",
) {
    companion object {
        fun fromJson(obj: JSONObject?): HrvSampleData? {
            if (obj == null) return null
            val tsMs = obj.optNullableLong("tsMs") ?: return null
            val hrvMs = obj.optNullableInt("hrvMs") ?: return null
            if (tsMs <= 0L || hrvMs <= 0) return null
            return HrvSampleData(
                recordId = obj.optCleanString("recordId").ifBlank { "miband11:hrv:$tsMs" },
                tsMs = tsMs,
                localDate = obj.optCleanString("localDate"),
                hrvMs = hrvMs,
                metric = obj.optCleanString("metric").ifBlank { "rmssd" },
            )
        }
    }
}

data class DailyHealthSummary(
    val dayDate: String,
    val tsMs: Long,
    val hrResting: Int?,
    val steps: Int = 0,
    val minuteStepsSum: Int = 0,
    val bandSteps: Int = 0,
    val stepsReconcileDelta: Int = 0,
    val stepsReconcileId: String = "",
    val calories: Int? = null,
    val activeCalories: Int? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject?): DailyHealthSummary? {
            if (obj == null) return null
            val dayDate = obj.optCleanString("dayDate")
            if (dayDate.isEmpty()) return null
            return DailyHealthSummary(
                dayDate = dayDate,
                tsMs = obj.optNullableLong("tsMs") ?: 0L,
                hrResting = obj.optNullableInt("hrResting"),
                steps = (obj.optNullableInt("steps") ?: 0).coerceAtLeast(0),
                minuteStepsSum = (obj.optNullableInt("minuteStepsSum") ?: 0).coerceAtLeast(0),
                bandSteps = (obj.optNullableInt("bandSteps") ?: 0).coerceAtLeast(0),
                stepsReconcileDelta = (obj.optNullableInt("stepsReconcileDelta") ?: 0).coerceAtLeast(0),
                stepsReconcileId = obj.optCleanString("stepsReconcileId"),
                calories = obj.optNullableInt("calories"),
                activeCalories = obj.optNullableInt("activeCalories"),
            )
        }
    }
}

data class ManualHealthSample(
    val recordId: String,
    val tsMs: Long,
    val sampleType: Int,
    val kind: String,
    val value: Int?,
) {
    companion object {
        fun fromJson(obj: JSONObject?): ManualHealthSample? {
            if (obj == null) return null
            val tsMs = obj.optNullableLong("tsMs") ?: return null
            if (tsMs <= 0L) return null
            val sampleType = obj.optNullableInt("sampleType") ?: 0
            return ManualHealthSample(
                recordId = obj.optCleanString("recordId").ifBlank { "miband11:manual:$sampleType:$tsMs" },
                tsMs = tsMs,
                sampleType = sampleType,
                kind = obj.optCleanString("kind"),
                value = obj.optNullableInt("value"),
            )
        }
    }
}

data class HydrationData(
    val cycleKey: String,
    val count: Int,
    val volumeMl: Int,
    val updatedAtMs: Long = 0L,
) {
    companion object {
        fun fromJson(obj: JSONObject?): HydrationData? {
            if (obj == null) return null
            return HydrationData(
                cycleKey = obj.optCleanString("cycleKey"),
                count = obj.optNullableInt("count") ?: 0,
                volumeMl = (obj.optNullableInt("volumeMl") ?: 0).coerceAtLeast(0),
                updatedAtMs = (obj.optNullableLong("updatedAtMs") ?: 0L).coerceAtLeast(0L),
            )
        }
    }
}

data class HydrationDailyData(
    val recordId: String,
    val dayDate: String,
    val count: Int,
    val volumeMl: Int,
    val startTsMs: Long,
    val endTsMs: Long,
    val updatedAtMs: Long,
) {
    companion object {
        fun fromJson(obj: JSONObject?): HydrationDailyData? {
            if (obj == null) return null
            val dayDate = obj.optCleanString("dayDate")
            if (dayDate.isEmpty()) return null
            return HydrationDailyData(
                recordId = obj.optCleanString("recordId").ifBlank { "miband11:water:day:$dayDate" },
                dayDate = dayDate,
                count = (obj.optNullableInt("count") ?: 0).coerceAtLeast(0),
                volumeMl = (obj.optNullableInt("volumeMl") ?: 0).coerceAtLeast(0),
                startTsMs = obj.optNullableLong("startTsMs") ?: 0L,
                endTsMs = obj.optNullableLong("endTsMs") ?: 0L,
                updatedAtMs = obj.optNullableLong("updatedAtMs") ?: 0L,
            )
        }
    }
}

data class NutritionMealData(
    val recordId: String,
    val mealId: String,
    val date: String,
    val slot: String,
    val name: String,
    val kcal: Int,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val weightG: Int? = null,
    val createdAtMs: Long = 0L,
    val revision: Int = 0,
    val eatenAtMs: Long = 0L,
) {
    companion object {
        fun fromJson(obj: JSONObject?): NutritionMealData? {
            if (obj == null) return null
            val kcal = obj.optNullableInt("kcal") ?: return null
            if (kcal <= 0) return null
            val name = obj.optCleanString("name")
            if (name.isEmpty()) return null
            val mealId = obj.optCleanString("mealId")
            val recordId = obj.optCleanString("recordId").ifBlank {
                if (mealId.isNotEmpty()) "miband11:meal:$mealId" else ""
            }
            if (recordId.isEmpty()) return null
            return NutritionMealData(
                recordId = recordId,
                mealId = mealId,
                date = obj.optCleanString("date"),
                slot = obj.optCleanString("slot"),
                name = name,
                kcal = kcal,
                proteinG = obj.optNullableDouble("proteinG") ?: obj.optNullableDouble("protein"),
                carbsG = obj.optNullableDouble("carbsG") ?: obj.optNullableDouble("carbs"),
                fatG = obj.optNullableDouble("fatG") ?: obj.optNullableDouble("fat"),
                weightG = obj.optNullableInt("weightG"),
                createdAtMs = (obj.optNullableLong("createdAtMs") ?: 0L).coerceAtLeast(0L),
                revision = obj.optNullableInt("revision") ?: 0,
                eatenAtMs = (
                    obj.optNullableLong("eatenAtMs")
                        ?: obj.optNullableLong("consumedAtMs")
                        ?: 0L
                    ).coerceAtLeast(0L),
            )
        }
    }
}

data class BodyProfileData(
    val heightCm: Double?,
    val bmr: Int?,
    val weightKg: Double?,
    val weightIsActual: Boolean,
    val ewmaWeightKg: Double?,
    val weightDate: String,
    val weightMeasuredAtMs: Long,
    val profileUpdatedAtMs: Long,
) {
    companion object {
        fun fromJson(obj: JSONObject?): BodyProfileData? {
            if (obj == null) return null
            return BodyProfileData(
                heightCm = obj.optNullableDouble("heightCm"),
                bmr = obj.optNullableInt("bmr"),
                weightKg = obj.optNullableDouble("weightKg"),
                weightIsActual = obj.optBoolean("weightIsActual", false),
                ewmaWeightKg = obj.optNullableDouble("ewmaWeightKg"),
                weightDate = obj.optCleanString("weightDate"),
                weightMeasuredAtMs = (obj.optNullableLong("weightMeasuredAtMs") ?: 0L).coerceAtLeast(0L),
                profileUpdatedAtMs = (obj.optNullableLong("profileUpdatedAtMs") ?: 0L).coerceAtLeast(0L),
            )
        }
    }
}

data class WorkoutSessionData(
    val recordId: String,
    val exerciseType: String,
    val title: String,
    val notes: String,
    val startTsMs: Long,
    val endTsMs: Long,
    val durationSec: Int,
    val distanceM: Int? = null,
    val avgHr: Int? = null,
    val maxSpeedKmh: Double? = null,
    val source: String = "",
) {
    companion object {
        fun fromJson(obj: JSONObject?): WorkoutSessionData? {
            if (obj == null) return null
            val start = obj.optNullableLong("startTsMs") ?: return null
            val end = obj.optNullableLong("endTsMs") ?: return null
            if (start <= 0L || end <= start) return null
            return WorkoutSessionData(
                recordId = obj.optCleanString("recordId").ifBlank { "miband11:workout:$start" },
                exerciseType = obj.optCleanString("exerciseType"),
                title = obj.optCleanString("title"),
                notes = obj.optCleanString("notes"),
                startTsMs = start,
                endTsMs = end,
                durationSec = obj.optNullableInt("durationSec") ?: ((end - start) / 1000L).toInt().coerceAtLeast(1),
                distanceM = obj.optNullableInt("distanceM"),
                avgHr = obj.optNullableInt("avgHr"),
                maxSpeedKmh = obj.optNullableDouble("maxSpeedKmh"),
                source = obj.optCleanString("source"),
            )
        }
    }
}

data class MindfulnessSessionData(
    val recordId: String,
    val startTsMs: Long,
    val endTsMs: Long,
    val durationSec: Int,
    val sessionType: String,
    val hrBefore: Int? = null,
    val hrAfter: Int? = null,
    val source: String = "",
) {
    companion object {
        fun fromJson(obj: JSONObject?): MindfulnessSessionData? {
            if (obj == null) return null
            val start = obj.optNullableLong("startTsMs") ?: return null
            val end = obj.optNullableLong("endTsMs") ?: return null
            if (start <= 0L || end <= start) return null
            return MindfulnessSessionData(
                recordId = obj.optCleanString("recordId").ifBlank { "miband11:mindfulness:$start" },
                startTsMs = start,
                endTsMs = end,
                durationSec = obj.optNullableInt("durationSec") ?: ((end - start) / 1000L).toInt().coerceAtLeast(1),
                sessionType = obj.optCleanString("sessionType").ifBlank { "breathing" },
                hrBefore = obj.optNullableInt("hrBefore"),
                hrAfter = obj.optNullableInt("hrAfter"),
                source = obj.optCleanString("source"),
            )
        }
    }
}

data class BioCycleInfo(
    val key: String = "",
    val anchorTsSec: Long = 0L,
) {
    companion object {
        fun fromJson(obj: JSONObject?): BioCycleInfo? {
            if (obj == null) return null
            return BioCycleInfo(
                key = obj.optCleanString("key"),
                anchorTsSec = obj.optNullableLong("anchorTs") ?: 0L,
            )
        }
    }
}

data class MealCompactItem(
    val slot: String,
    val name: String,
    val kcal: Int?,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject?): MealCompactItem? {
            if (obj == null) return null
            val name = obj.optCleanString("name")
            if (name.isEmpty()) return null
            return MealCompactItem(
                slot = obj.optCleanString("slot"),
                name = name,
                kcal = obj.optNullableInt("kcal"),
                proteinG = obj.optNullableDouble("protein") ?: obj.optNullableDouble("p"),
                carbsG = obj.optNullableDouble("totalCarbohydrate")
                    ?: obj.optNullableDouble("carbs")
                    ?: obj.optNullableDouble("c"),
                fatG = obj.optNullableDouble("totalFat")
                    ?: obj.optNullableDouble("fat")
                    ?: obj.optNullableDouble("f"),
            )
        }
    }
}

data class DietSummaryData(
    val date: String,
    val mealsScope: String,
    val lastMealTsSec: Long,
    val meals: List<MealCompactItem>,
) {
    companion object {
        fun fromJson(obj: JSONObject?): DietSummaryData? {
            if (obj == null) return null
            val arr = obj.optJSONArray("meals")
            val meals = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        MealCompactItem.fromJson(arr.optJSONObject(i))?.let { add(it) }
                    }
                }
            }
            return DietSummaryData(
                date = obj.optCleanString("date"),
                mealsScope = obj.optCleanString("mealsScope").ifBlank { "today" },
                lastMealTsSec = obj.optNullableLong("lastMealTs") ?: 0L,
                meals = meals,
            )
        }
    }
}

data class HealthBandSummary(
    val cycle: BioCycleInfo?,
    val diet: DietSummaryData?,
) {
    companion object {
        fun fromJson(obj: JSONObject?): HealthBandSummary? {
            if (obj == null) return null
            return HealthBandSummary(
                cycle = BioCycleInfo.fromJson(obj.optJSONObject("cycle")),
                diet = DietSummaryData.fromJson(obj.optJSONObject("diet")),
            )
        }
    }
}

data class HealthExportPayload(
    val ok: Boolean,
    val schemaVersion: Int = 1,
    val deviceId: String,
    val serverTimeMs: Long = 0L,
    val nextSinceMs: Long,
    val nextSleepSinceMs: Long,
    val nextHrvSinceMs: Long = 0L,
    val hasMore: Boolean,
    val activityMinutes: List<ActivityMinuteRecord>,
    val heartRateBuckets: List<HeartRateBucketData> = emptyList(),
    val sleepSessions: List<SleepSessionData>,
    val hrvSamples: List<HrvSampleData> = emptyList(),
    val dailySummaries: List<DailyHealthSummary>,
    val manualSamples: List<ManualHealthSample> = emptyList(),
    val hydration: HydrationData?,
    val hydrationDaily: List<HydrationDailyData> = emptyList(),
    val nutritionMeals: List<NutritionMealData> = emptyList(),
    val bodyProfile: BodyProfileData? = null,
    val workouts: List<WorkoutSessionData> = emptyList(),
    val mindfulnessSessions: List<MindfulnessSessionData> = emptyList(),
    val summary: HealthBandSummary?,
) {
    companion object {
        private fun <T> parseList(arr: JSONArray?, mapper: (JSONObject?) -> T?): List<T> = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    mapper(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        }

        fun fromJson(raw: String?): HealthExportPayload? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                HealthExportPayload(
                    ok = root.optBoolean("ok", false),
                    schemaVersion = root.optNullableInt("schemaVersion") ?: 1,
                    deviceId = root.optCleanString("deviceId"),
                    serverTimeMs = (root.optNullableLong("serverTimeMs") ?: 0L).coerceAtLeast(0L),
                    nextSinceMs = root.optNullableLong("nextSinceMs") ?: 0L,
                    nextSleepSinceMs = root.optNullableLong("nextSleepSinceMs") ?: 0L,
                    nextHrvSinceMs = root.optNullableLong("nextHrvSinceMs") ?: 0L,
                    hasMore = root.optBoolean("hasMore", false),
                    activityMinutes = parseList(root.optJSONArray("activityMinutes"), ActivityMinuteRecord::fromJson),
                    heartRateBuckets = parseList(root.optJSONArray("heartRateBuckets"), HeartRateBucketData::fromJson),
                    sleepSessions = parseList(root.optJSONArray("sleepSessions"), SleepSessionData::fromJson),
                    hrvSamples = parseList(root.optJSONArray("hrvSamples"), HrvSampleData::fromJson),
                    dailySummaries = parseList(root.optJSONArray("dailySummaries"), DailyHealthSummary::fromJson),
                    manualSamples = parseList(root.optJSONArray("manualSamples"), ManualHealthSample::fromJson),
                    hydration = HydrationData.fromJson(root.optJSONObject("hydration")),
                    hydrationDaily = parseList(root.optJSONArray("hydrationDaily"), HydrationDailyData::fromJson),
                    nutritionMeals = parseList(root.optJSONArray("nutritionMeals"), NutritionMealData::fromJson),
                    bodyProfile = BodyProfileData.fromJson(root.optJSONObject("bodyProfile")),
                    workouts = parseList(root.optJSONArray("workouts"), WorkoutSessionData::fromJson),
                    mindfulnessSessions = parseList(
                        root.optJSONArray("mindfulnessSessions"),
                        MindfulnessSessionData::fromJson,
                    ),
                    summary = HealthBandSummary.fromJson(root.optJSONObject("summary")),
                )
            }.getOrNull()
        }
    }
}

data class SportTrackUploadResult(
    val ok: Boolean,
    val title: String = "",
    val exerciseType: String = "",
    val source: String = "",
    val mergedWithMiBand11: Boolean = false,
    val gpsPoints: Int = 0,
    val hrAvg: Int? = null,
    val hrMax: Int? = null,
    val distanceM: Int? = null,
    val hasImu25Hz: Boolean = false,
    val isFootballMatch: Boolean = false,
    val archivedFile: String = "",
    val workoutStartMs: Long = 0L,
    val healthConnectRecordId: String = "",
    val error: String = "",
) {
    fun shortSummaryZh(): String {
        val label = title.ifBlank { archivedFile.ifBlank { "专业运动轨迹" } }
        val tags = buildList {
            distanceM?.takeIf { it > 0 }?.let { add(String.format(java.util.Locale.US, "%.2fkm", it / 1000.0)) }
            hrAvg?.takeIf { it > 0 }?.let { add("均心率 $it") }
            if (mergedWithMiBand11) add("已合拢手环11")
            if (hasImu25Hz) add("含25Hz高频IMU")
        }
        return if (tags.isNotEmpty()) "$label（${tags.joinToString(" · ")}）" else label
    }

    companion object {
        fun fromJson(raw: String?): SportTrackUploadResult? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                val matchObj = root.optJSONObject("match") ?: root.optJSONObject("footballMatch")
                val imuObj = root.optJSONObject("imu25Hz")
                val distM = root.optNullableInt("distanceM")
                    ?: matchObj?.optNullableDouble("dist_km")?.takeIf { it > 0.0 }?.let { Math.round(it * 1000.0).toInt() }
                val hrAvg = root.optNullableInt("hrAvg") ?: matchObj?.optNullableInt("avg_hr")
                val hrMax = root.optNullableInt("hrMax") ?: matchObj?.optNullableInt("max_hr")
                SportTrackUploadResult(
                    ok = root.optBoolean("ok", false),
                    title = root.optCleanString("title").ifBlank { matchObj?.optCleanString("title").orEmpty() },
                    exerciseType = root.optCleanString("exerciseType").ifBlank { if (matchObj != null) "soccer" else "" },
                    source = root.optCleanString("source").ifBlank { matchObj?.optCleanString("source").orEmpty() },
                    mergedWithMiBand11 = root.optBoolean("mergedWithMiBand11", false),
                    gpsPoints = root.optNullableInt("gpsPoints") ?: 0,
                    hrAvg = hrAvg,
                    hrMax = hrMax,
                    distanceM = distM,
                    hasImu25Hz = imuObj != null && imuObj.length() > 0,
                    isFootballMatch = matchObj != null,
                    archivedFile = root.optCleanString("archivedFile"),
                    workoutStartMs = root.optNullableLong("workoutStartMs")
                        ?: matchObj?.optNullableLong("start_ts_ms")
                        ?: 0L,
                    healthConnectRecordId = root.optCleanString("healthConnectRecordId"),
                    error = root.optCleanString("error"),
                )
            }.getOrNull()
        }
    }
}
