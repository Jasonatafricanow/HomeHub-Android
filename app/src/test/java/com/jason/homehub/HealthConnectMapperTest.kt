package com.jason.homehub

import androidx.health.connect.client.permission.HealthPermission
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
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import com.jason.homehub.data.HealthExportPayload
import com.jason.homehub.health.HealthConnectMapper
import com.jason.homehub.health.HealthConnectSyncManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class HealthConnectMapperTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedNow = Instant.ofEpochMilli(1797390567842L) // 2026-12-16 ~11:09 CST

    @Test
    fun mapsLegacyV1RecordTypesWithDeterministicIds() {
        val raw = """
            {
              "ok": true,
              "schemaVersion": 1,
              "deviceId": "miband11-fe45",
              "serverTimeMs": 1797390000000,
              "nextSinceMs": 1797376140000,
              "nextSleepSinceMs": 1797299820000,
              "hasMore": false,
              "activityMinutes": [
                {
                  "recordId": "miband11:min:1797376080000",
                  "tsMs": 1797376080000,
                  "endTsMs": 1797376140000,
                  "localDate": "2026-12-16",
                  "steps": 45,
                  "hr": 98,
                  "spo2": 98,
                  "stress": 36,
                  "distanceCm": 3100,
                  "activeKcal": 3
                },
                {
                  "recordId": "miband11:min:1797376140000",
                  "tsMs": 1797376140000,
                  "endTsMs": 1797376200000,
                  "localDate": "2026-12-16",
                  "steps": 0,
                  "hr": 94,
                  "spo2": null,
                  "distanceCm": 0,
                  "activeKcal": 0
                }
              ],
              "sleepSessions": [
                {
                  "recordId": "miband11:sleep:1797287340000",
                  "startTsMs": 1797287340000,
                  "wakeupTsMs": 1797299820000,
                  "wakeDate": "2026-12-15",
                  "totalMin": 208,
                  "deepMin": 65,
                  "lightMin": 110,
                  "remMin": 6,
                  "awakeMin": 27,
                  "stages": [
                    {"tsMs": 1797287400000, "stageCode": 3, "stageName": "LIGHT"},
                    {"tsMs": 1797290000000, "stageCode": 2, "stageName": "DEEP"},
                    {"tsMs": 1797294000000, "stageCode": 4, "stageName": "REM"},
                    {"tsMs": 1797296000000, "stageCode": 5, "stageName": "AWAKE"}
                  ]
                }
              ],
              "dailySummaries": [
                {
                  "recordId": "miband11:daily:2026-12-16",
                  "dayDate": "2026-12-16",
                  "tsMs": 1797350400000,
                  "steps": 1903,
                  "hrResting": 74,
                  "spo2Avg": 98
                }
              ],
              "hydration": {
                "recordId": "miband11:water:sleep:1797217200",
                "cycleKey": "sleep:1797217200",
                "count": 6,
                "volumeMl": 1500
              },
              "summary": {
                "cycle": {"key": "sleep:1797217200", "anchorTs": 1797217200},
                "diet": {
                  "date": "2026-12-16",
                  "mealsScope": "today",
                  "lastMealTs": 1797382367,
                  "meals": [
                    {"slot": "早餐", "name": "煎饺", "kcal": 276, "protein": 11.5, "carbs": 32.0, "fat": 9.8},
                    {"slot": "午餐", "name": "牛肉面", "kcal": 520}
                  ]
                }
              }
            }
        """.trimIndent()

        val export = HealthExportPayload.fromJson(raw)
        assertNotNull(export)
        val records = HealthConnectMapper.mapExportToRecords(export!!, zoneId = zone, now = fixedNow)

        val steps = records.filterIsInstance<StepsRecord>()
        assertEquals(1, steps.size)
        assertEquals(45L, steps.first().count)
        assertEquals("miband11:steps:1797376080000", steps.first().metadata.clientRecordId)

        val dist = records.filterIsInstance<DistanceRecord>()
        assertEquals(1, dist.size)
        assertEquals(31.0, dist.first().distance.inMeters, 0.01)
        assertEquals("miband11:dist:1797376080000", dist.first().metadata.clientRecordId)

        val hr = records.filterIsInstance<HeartRateRecord>()
        assertEquals(1, hr.size)
        assertEquals(2, hr.first().samples.size)
        assertEquals(1797376140000L, hr.first().metadata.clientRecordVersion)

        val rhr = records.filterIsInstance<RestingHeartRateRecord>()
        assertEquals(1, rhr.size)
        assertEquals(74L, rhr.first().beatsPerMinute)
        assertEquals(1797350400000L, rhr.first().metadata.clientRecordVersion)

        val sleeps = records.filterIsInstance<SleepSessionRecord>()
        assertEquals(1, sleeps.size)
        val sleep = sleeps.first()
        assertEquals(1797390000000L, sleep.metadata.clientRecordVersion)
        assertEquals(4, sleep.stages.size)
        for (i in sleep.stages.indices) {
            val st = sleep.stages[i]
            assertTrue(!st.startTime.isBefore(sleep.startTime))
            assertTrue(!st.endTime.isAfter(sleep.endTime))
            assertTrue(st.endTime.isAfter(st.startTime))
            if (i + 1 < sleep.stages.size) {
                assertTrue(!st.endTime.isAfter(sleep.stages[i + 1].startTime))
            }
        }

        val hyd = records.filterIsInstance<HydrationRecord>()
        assertEquals(1, hyd.size)
        assertEquals(1500.0, hyd.first().volume.inMilliliters, 0.1)

        val meals = records.filterIsInstance<NutritionRecord>()
        assertEquals(2, meals.size)
        assertEquals("miband11:diet:2026-12-16:0", meals[0].metadata.clientRecordId)
    }

    @Test
    fun mapsSchemaV2FixesAndAllNewRecordTypes() {
        val serverNowMs = 1797390567842L
        val raw = """
            {
              "ok": true,
              "schemaVersion": 2,
              "deviceId": "miband11-fe45",
              "serverTimeMs": $serverNowMs,
              "nextSinceMs": 1797376200000,
              "nextSleepSinceMs": 1797143340000,
              "nextHrvSinceMs": 1797123059000,
              "hasMore": false,
              "activityMinutes": [
                {
                  "recordId": "miband11:min:1797376080000",
                  "tsMs": 1797376080000,
                  "endTsMs": 1797376140000,
                  "steps": 60,
                  "hr": 99,
                  "spo2": 98,
                  "distanceCm": 4250,
                  "activeKcal": 4
                }
              ],
              "heartRateBuckets": [
                {
                  "recordId": "miband11:hr:1797375600000",
                  "bucketStartMs": 1797375600000,
                  "startTsMs": 1797375960000,
                  "endTsMs": 1797376081000,
                  "version": 1797376080000,
                  "samples": [
                    {"tsMs": 1797375960000, "bpm": 88},
                    {"tsMs": 1797376020000, "bpm": 92},
                    {"tsMs": 1797376080000, "bpm": 99}
                  ]
                }
              ],
              "manualSamples": [
                {
                  "recordId": "miband11:manual:18:1797376080000",
                  "tsMs": 1797376080000,
                  "sampleType": 18,
                  "kind": "spo2",
                  "value": 97
                },
                {
                  "recordId": "miband11:manual:18:1797102765000",
                  "tsMs": 1797102765000,
                  "sampleType": 18,
                  "kind": "spo2",
                  "value": 96
                },
                {
                  "recordId": "miband11:manual:17:1797149093000",
                  "tsMs": 1797149093000,
                  "sampleType": 17,
                  "kind": "hr",
                  "value": 75
                }
              ],
              "sleepSessions": [
                {
                  "recordId": "miband11:sleep:1797121740000",
                  "startTsMs": 1797121740000,
                  "wakeupTsMs": 1797143340000,
                  "totalMin": 360,
                  "deepMin": 29,
                  "lightMin": 137,
                  "remMin": 36,
                  "awakeMin": 76,
                  "hrvAvg": 59,
                  "hrvMin": 34,
                  "hrvMax": 94,
                  "stages": [
                    {"tsMs": 1797121740000, "stageCode": 3, "stageName": "LIGHT"},
                    {"tsMs": 1797128760000, "stageCode": 2, "stageName": "DEEP"}
                  ]
                }
              ],
              "hrvSamples": [
                {"recordId": "miband11:hrv:1797122459000", "tsMs": 1797122459000, "localDate": "2026-12-13", "hrvMs": 89, "metric": "rmssd"},
                {"recordId": "miband11:hrv:1797123059000", "tsMs": 1797123059000, "localDate": "2026-12-13", "hrvMs": 94, "metric": "rmssd"},
                {"recordId": "miband11:hrv:1797123659000", "tsMs": 1797123659000, "localDate": "2026-12-13", "hrvMs": 260, "metric": "rmssd"}
              ],
              "dailySummaries": [
                {
                  "recordId": "miband11:daily:2026-12-16",
                  "dayDate": "2026-12-16",
                  "tsMs": 1797389340000,
                  "steps": 1998,
                  "minuteStepsSum": 1662,
                  "bandSteps": 1998,
                  "stepsReconcileDelta": 336,
                  "stepsReconcileId": "miband11:steps-reconcile:2026-12-16",
                  "hrResting": 68,
                  "calories": 220,
                  "activeCalories": 213
                },
                {
                  "recordId": "miband11:daily:2026-12-15",
                  "dayDate": "2026-12-15",
                  "tsMs": 1797350340000,
                  "steps": 325,
                  "minuteStepsSum": 325,
                  "bandSteps": 325,
                  "stepsReconcileDelta": 0,
                  "stepsReconcileId": "miband11:steps-reconcile:2026-12-15",
                  "hrResting": 70,
                  "calories": 47,
                  "activeCalories": 47
                }
              ],
              "hydration": {
                "cycleKey": "sleep:1797223680",
                "count": 0,
                "volumeMl": 0
              },
              "hydrationDaily": [
                {
                  "recordId": "miband11:water:day:2026-12-16",
                  "dayDate": "2026-12-16",
                  "count": 7,
                  "volumeMl": 1750,
                  "startTsMs": 1797350400000,
                  "endTsMs": 1797389521000,
                  "updatedAtMs": 1797389521000
                },
                {
                  "recordId": "miband11:water:day:2026-12-15",
                  "dayDate": "2026-12-15",
                  "count": 0,
                  "volumeMl": 0,
                  "startTsMs": 1797264000000,
                  "endTsMs": 1797350300000,
                  "updatedAtMs": 1797350300000
                }
              ],
              "nutritionMeals": [
                {
                  "recordId": "miband11:meal:m_abc",
                  "mealId": "m_abc",
                  "date": "2026-12-16",
                  "slot": "午餐",
                  "name": "素鸡炒青椒",
                  "kcal": 205,
                  "proteinG": 14.0,
                  "carbsG": 8.0,
                  "fatG": 13.0,
                  "createdAtMs": 1797382367000
                }
              ],
              "bodyProfile": {
                "heightCm": 168.0,
                "bmr": 1644,
                "weightKg": 73.85,
                "weightIsActual": false,
                "ewmaWeightKg": 73.85,
                "weightDate": "",
                "weightMeasuredAtMs": 1797149732068,
                "profileUpdatedAtMs": 1797149732068
              },
              "workouts": [
                {
                  "recordId": "miband11:kb:1797380000000",
                  "exerciseType": "strength_training",
                  "title": "壶铃力量训练 (16kg)",
                  "notes": "120次 · 16kg · 总容量 1920kg",
                  "startTsMs": 1797380000000,
                  "endTsMs": 1797380900000,
                  "durationSec": 900
                },
                {
                  "recordId": "miband11:football:m_99",
                  "exerciseType": "soccer",
                  "title": "周六夜场七人制",
                  "notes": "跑动 6.2km · 均心率 148",
                  "startTsMs": 1797300000000,
                  "endTsMs": 1797305400000,
                  "durationSec": 5400
                }
              ],
              "mindfulnessSessions": [
                {
                  "recordId": "miband11:mindfulness:1797385000000",
                  "startTsMs": 1797385000000,
                  "endTsMs": 1797385060000,
                  "durationSec": 60,
                  "sessionType": "breathing",
                  "hrBefore": 78,
                  "hrAfter": 66
                }
              ],
              "summary": {
                "diet": {
                  "date": "2026-12-16",
                  "mealsScope": "today",
                  "meals": [{"slot": "早餐", "name": "应被v2忽略的旧餐", "kcal": 300}]
                }
              }
            }
        """.trimIndent()

        val export = HealthExportPayload.fromJson(raw)!!
        val batch = HealthConnectMapper.mapExport(export, zoneId = zone, now = fixedNow)
        val records = batch.records

        // Bug fix 1: heartRateBuckets consumed directly with full 3 samples & bucket.version
        val hr = records.filterIsInstance<HeartRateRecord>()
        assertEquals(1, hr.size)
        assertEquals("miband11:hr:1797375600000", hr.first().metadata.clientRecordId)
        assertEquals(1797376080000L, hr.first().metadata.clientRecordVersion)
        assertEquals(3, hr.first().samples.size)

        // Bug fix 2: RestingHeartRateRecord uses monotonic d.tsMs, NOT rhr value
        val rhrs = records.filterIsInstance<RestingHeartRateRecord>()
        assertEquals(2, rhrs.size)
        val rhrToday = rhrs.first { it.metadata.clientRecordId == "miband11:rhr:2026-12-16" }
        assertEquals(68L, rhrToday.beatsPerMinute)
        assertEquals(1797389340000L, rhrToday.metadata.clientRecordVersion)

        // Bug fix 3: nutritionMeals consumed with stable mealId, createdAtMs, full P/C/F, serverTimeMs version
        val meals = records.filterIsInstance<NutritionRecord>()
        assertEquals(1, meals.size)
        assertEquals("miband11:meal:m_abc", meals.first().metadata.clientRecordId)
        assertEquals(serverNowMs, meals.first().metadata.clientRecordVersion)
        assertEquals(Instant.ofEpochMilli(1797382367000L), meals.first().startTime)
        assertEquals(MealType.MEAL_TYPE_LUNCH, meals.first().mealType)
        assertEquals(14.0, meals.first().protein!!.inGrams, 0.01)
        assertEquals(8.0, meals.first().totalCarbohydrate!!.inGrams, 0.01)
        assertEquals(13.0, meals.first().totalFat!!.inGrams, 0.01)

        // Bug fix 4: hydrationDaily uses calendar-day bounds + updatedAtMs version; 0 mL triggers delete
        val hyd = records.filterIsInstance<HydrationRecord>()
        assertEquals(1, hyd.size)
        assertEquals("miband11:water:day:2026-12-16", hyd.first().metadata.clientRecordId)
        assertEquals(1750.0, hyd.first().volume.inMilliliters, 0.1)
        assertEquals(1797389521000L, hyd.first().metadata.clientRecordVersion)
        assertEquals(listOf("miband11:water:day:2026-12-15"), batch.hydrationClientIdsToDelete)

        // Bug fix 5: band-authoritative steps reconcile insert + zero-delta delete
        val steps = records.filterIsInstance<StepsRecord>()
        assertEquals(2, steps.size)
        val reconcile = steps.first { it.metadata.clientRecordId == "miband11:steps-reconcile:2026-12-16" }
        assertEquals(336L, reconcile.count)
        assertEquals(serverNowMs, reconcile.metadata.clientRecordVersion)
        assertTrue(!reconcile.endTime.isAfter(fixedNow))
        assertTrue(reconcile.endTime.isAfter(reconcile.startTime))
        assertEquals(listOf("miband11:steps-reconcile:2026-12-15"), batch.stepsClientIdsToDelete)

        // Manual SpO2 merged & deduplicated against activityMinutes at same tsMs
        val spo2 = records.filterIsInstance<OxygenSaturationRecord>()
        assertEquals(2, spo2.size)
        assertEquals(98.0, spo2.first { it.metadata.clientRecordId == "miband11:spo2:1797376080000" }.percentage.value, 0.01)
        assertEquals(96.0, spo2.first { it.metadata.clientRecordId == "miband11:spo2:1797102765000" }.percentage.value, 0.01)

        // New 1: HeartRateVariabilityRmssdRecord (260ms out-of-range filtered out) + Sleep HRV notes
        val hrvs = records.filterIsInstance<HeartRateVariabilityRmssdRecord>()
        assertEquals(2, hrvs.size)
        assertEquals(89.0, hrvs[0].heartRateVariabilityMillis, 0.01)
        assertEquals("miband11:hrv:1797122459000", hrvs[0].metadata.clientRecordId)
        assertEquals(1797122459000L, hrvs[0].metadata.clientRecordVersion)
        val sleep = records.filterIsInstance<SleepSessionRecord>().single()
        assertTrue(sleep.notes!!.contains("HRV 59ms (34–94)"))
        assertEquals(serverNowMs, sleep.metadata.clientRecordVersion)

        // New 2: DistanceRecord
        val dist = records.filterIsInstance<DistanceRecord>().single()
        assertEquals(42.5, dist.distance.inMeters, 0.01)
        assertEquals("miband11:dist:1797376080000", dist.metadata.clientRecordId)

        // New 3: TotalCaloriesBurnedRecord (elapsed BMR + active calories, never under-reporting below BMR)
        val totalCals = records.filterIsInstance<TotalCaloriesBurnedRecord>()
        assertEquals(2, totalCals.size)
        val calToday = totalCals.first { it.metadata.clientRecordId == "miband11:totalkcal:2026-12-16" }
        // At 11:09:27 CST (~46.49% of day), elapsed BMR (~764.3) + active (220) ≈ 984.3 kcal
        assertEquals(984.29, calToday.energy.inKilocalories, 1.0)
        assertEquals(serverNowMs, calToday.metadata.clientRecordVersion)
        val calYesterday = totalCals.first { it.metadata.clientRecordId == "miband11:totalkcal:2026-12-15" }
        assertTrue(calYesterday.energy.inKilocalories > 1644.0)

        // New 4: BodyProfile (Weight with blank weightDate falls back to measured date, Height, BMR)
        val weight = records.filterIsInstance<WeightRecord>().single()
        assertEquals(73.85, weight.weight.inKilograms, 0.01)
        assertEquals("miband11:weight:2026-12-13", weight.metadata.clientRecordId)
        val height = records.filterIsInstance<HeightRecord>().single()
        assertEquals(1.68, height.height.inMeters, 0.001)
        assertEquals("miband11:height:profile", height.metadata.clientRecordId)
        val bmr = records.filterIsInstance<BasalMetabolicRateRecord>().single()
        assertEquals(1644.0, bmr.basalMetabolicRate.inKilocaloriesPerDay, 0.1)
        assertEquals("miband11:bmr:profile", bmr.metadata.clientRecordId)

        // New 5: ExerciseSessionRecord (strength_training + soccer)
        val workouts = records.filterIsInstance<ExerciseSessionRecord>()
        assertEquals(2, workouts.size)
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            workouts.first { it.metadata.clientRecordId == "miband11:kb:1797380000000" }.exerciseType,
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_SOCCER,
            workouts.first { it.metadata.clientRecordId == "miband11:football:m_99" }.exerciseType,
        )

        // New 6: MindfulnessSessionRecord (breathing)
        val mind = records.filterIsInstance<MindfulnessSessionRecord>().single()
        assertEquals("miband11:mindfulness:1797385000000", mind.metadata.clientRecordId)
        assertEquals(MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING, mind.mindfulnessSessionType)
        assertTrue(mind.notes!!.contains("78 → 66"))
    }

    @Test
    fun writePermissionsContainAllSixteenV2RecordTypes() {
        val perms = HealthConnectSyncManager.WRITE_PERMISSIONS
        assertEquals(16, perms.size)
        assertTrue("android.permission.health.WRITE_HEART_RATE_VARIABILITY" in perms)
        assertTrue("android.permission.health.WRITE_DISTANCE" in perms)
        assertTrue("android.permission.health.WRITE_TOTAL_CALORIES_BURNED" in perms)
        assertTrue("android.permission.health.WRITE_WEIGHT" in perms)
        assertTrue("android.permission.health.WRITE_HEIGHT" in perms)
        assertTrue("android.permission.health.WRITE_BASAL_METABOLIC_RATE" in perms)
        assertTrue("android.permission.health.WRITE_EXERCISE" in perms)
        assertTrue("android.permission.health.WRITE_MINDFULNESS_SESSION" in perms)
        assertEquals(
            HealthPermission.getWritePermission(MindfulnessSessionRecord::class),
            HealthConnectSyncManager.MINDFULNESS_WRITE_PERMISSION,
        )
    }

    @Test
    fun skipsNutritionWhenMealsScopeIsLastFallback() {
        val raw = """
            {
              "ok": true,
              "schemaVersion": 1,
              "summary": {
                "diet": {
                  "date": "2026-12-16",
                  "mealsScope": "last",
                  "meals": [{"slot": "晚餐", "name": "昨日晚餐", "kcal": 600}]
                }
              }
            }
        """.trimIndent()
        val export = HealthExportPayload.fromJson(raw)!!
        val records = HealthConnectMapper.mapExportToRecords(export, zoneId = zone, now = fixedNow)
        assertTrue(records.filterIsInstance<NutritionRecord>().isEmpty())
    }

    @Test
    fun sleepSessionWithEmptyStagesEmitsSleepingFallbackAndMonotonicVersion() {
        val raw = """
            {
              "ok": true,
              "schemaVersion": 2,
              "serverTimeMs": 1797437500000,
              "sleepSessions": [
                {
                  "recordId": "miband11:sleep:1797323820000",
                  "startTsMs": 1797323820000,
                  "wakeupTsMs": 1797334620000,
                  "wakeDate": "2026-12-15",
                  "totalMin": 180,
                  "stages": []
                }
              ]
            }
        """.trimIndent()
        val export = HealthExportPayload.fromJson(raw)!!
        val sleep = HealthConnectMapper.mapExportToRecords(export, zoneId = zone, now = fixedNow)
            .filterIsInstance<SleepSessionRecord>()
            .single()
        assertEquals(1797437500000L, sleep.metadata.clientRecordVersion)
        assertEquals(1, sleep.stages.size)
        assertEquals(SleepSessionRecord.STAGE_TYPE_SLEEPING, sleep.stages.single().stage)
        assertEquals(sleep.startTime, sleep.stages.single().startTime)
        assertEquals(sleep.endTime, sleep.stages.single().endTime)
    }

    @Test
    fun sleepSignatureReplacementTriggersOnStageBackfillOrManualForce() {
        val rawEmpty = """
            {
              "ok": true,
              "schemaVersion": 2,
              "serverTimeMs": 1797437500000,
              "sleepSessions": [
                {
                  "recordId": "miband11:sleep:1797391800000",
                  "startTsMs": 1797391800000,
                  "wakeupTsMs": 1797412080000,
                  "wakeDate": "2026-12-16",
                  "totalMin": 338,
                  "stages": []
                }
              ]
            }
        """.trimIndent()
        val rawStaged = """
            {
              "ok": true,
              "schemaVersion": 2,
              "serverTimeMs": 1797439000000,
              "sleepSessions": [
                {
                  "recordId": "miband11:sleep:1797391800000",
                  "startTsMs": 1797391800000,
                  "wakeupTsMs": 1797412080000,
                  "wakeDate": "2026-12-16",
                  "totalMin": 338,
                  "deepMin": 3,
                  "lightMin": 190,
                  "remMin": 32,
                  "awakeMin": 113,
                  "stages": [
                    {"tsMs": 1797391800000, "stageCode": 3, "stageName": "LIGHT"},
                    {"tsMs": 1797392880000, "stageCode": 2, "stageName": "DEEP"},
                    {"tsMs": 1797393060000, "stageCode": 5, "stageName": "AWAKE"}
                  ]
                }
              ]
            }
        """.trimIndent()
        val sEmpty = HealthConnectMapper.mapExportToRecords(HealthExportPayload.fromJson(rawEmpty)!!, zone, fixedNow)
            .filterIsInstance<SleepSessionRecord>()
        val sStaged = HealthConnectMapper.mapExportToRecords(HealthExportPayload.fromJson(rawStaged)!!, zone, fixedNow)
            .filterIsInstance<SleepSessionRecord>()

        val sigMap = mutableMapOf<String, String>()
        // First time seen (not in sigMap), background mode -> normal insert (no redundant delete)
        assertTrue(HealthConnectSyncManager.selectSleepIdsToReplace(sEmpty, sigMap, forceReplaceSleep = false).isEmpty())
        sigMap["miband11:sleep:1797391800000"] = HealthConnectSyncManager.buildSleepSignature(sEmpty.single())

        // Same signature, background mode -> no replace
        assertTrue(HealthConnectSyncManager.selectSleepIdsToReplace(sEmpty, sigMap, forceReplaceSleep = false).isEmpty())
        // Manual sync (`forceReplaceSleep = true`) -> forces delete+reinsert even if signature unchanged
        assertEquals(
            listOf("miband11:sleep:1797391800000"),
            HealthConnectSyncManager.selectSleepIdsToReplace(sEmpty, sigMap, forceReplaceSleep = true),
        )
        // Stages backfilled (0 -> 3 stages) -> automatically triggers delete+reinsert even in background!
        assertEquals(
            listOf("miband11:sleep:1797391800000"),
            HealthConnectSyncManager.selectSleepIdsToReplace(sStaged, sigMap, forceReplaceSleep = false),
        )
        // Serialization round-trip
        val serialized = HealthConnectSyncManager.serializeSleepSignatures(sigMap)
        assertEquals(sigMap, HealthConnectSyncManager.parseSleepSignatures(serialized))
    }

    @Test
    fun nutritionBreakfastRetroactiveAndCrossDateWritesUseCorrectMealTimes() {
        val lateNightNow = java.time.LocalDate.of(2026, 12, 16)
            .atTime(23, 30)
            .atZone(zone)
            .toInstant()
        val morningBreakfastMs = java.time.LocalDate.of(2026, 12, 16)
            .atTime(8, 25)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val afternoonRetroMs = java.time.LocalDate.of(2026, 12, 16)
            .atTime(15, 30)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val nightRetroMs = java.time.LocalDate.of(2026, 12, 16)
            .atTime(22, 39)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val explicitEatenMs = java.time.LocalDate.of(2026, 12, 16)
            .atTime(7, 45)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val serverNowMs = lateNightNow.toEpochMilli()

        val raw = """
            {
              "ok": true,
              "schemaVersion": 2,
              "serverTimeMs": $serverNowMs,
              "nutritionMeals": [
                {
                  "recordId": "miband11:meal:morning_ok",
                  "mealId": "morning_ok",
                  "date": "2026-12-16",
                  "slot": "早餐",
                  "name": "豆浆油条",
                  "kcal": 320,
                  "createdAtMs": $morningBreakfastMs
                },
                {
                  "recordId": "miband11:meal:retro_1",
                  "mealId": "retro_1",
                  "date": "2026-12-16",
                  "slot": "早餐",
                  "name": "鸡蛋",
                  "kcal": 140,
                  "createdAtMs": $afternoonRetroMs
                },
                {
                  "recordId": "miband11:meal:retro_2",
                  "mealId": "retro_2",
                  "date": "2026-12-16",
                  "slot": "Breakfast",
                  "name": "燕麦片",
                  "kcal": 210,
                  "createdAtMs": $nightRetroMs
                },
                {
                  "recordId": "miband11:meal:explicit_eaten",
                  "mealId": "explicit_eaten",
                  "date": "2026-12-16",
                  "slot": "早餐",
                  "name": "全麦三明治",
                  "kcal": 290,
                  "createdAtMs": $nightRetroMs,
                  "eatenAtMs": $explicitEatenMs
                },
                {
                  "recordId": "miband11:meal:cross_date_dinner",
                  "mealId": "cross_date_dinner",
                  "date": "2026-12-15",
                  "slot": "晚餐",
                  "name": "昨日烤鸡胸",
                  "kcal": 480,
                  "createdAtMs": $morningBreakfastMs
                },
                {
                  "recordId": "miband11:meal:afternoon_tea",
                  "mealId": "afternoon_tea",
                  "date": "2026-12-15",
                  "slot": "下午茶",
                  "name": "酸奶坚果",
                  "kcal": 180,
                  "createdAtMs": $morningBreakfastMs
                }
              ]
            }
        """.trimIndent()

        val export = HealthExportPayload.fromJson(raw)!!
        val meals = HealthConnectMapper.mapExportToRecords(export, zoneId = zone, now = lateNightNow)
            .filterIsInstance<NutritionRecord>()
            .associateBy { it.metadata.clientRecordId }

        assertEquals(6, meals.size)

        // Same-day morning breakfast preserves exact createdAtMs (08:25)
        assertEquals(Instant.ofEpochMilli(morningBreakfastMs), meals["miband11:meal:morning_ok"]!!.startTime)

        // Retroactive afternoon/night breakfast falls back to 08:00 and 08:01 on meal.date
        val expectedRetro1 = java.time.LocalDate.of(2026, 12, 16).atTime(8, 0).atZone(zone).toInstant()
        val expectedRetro2 = java.time.LocalDate.of(2026, 12, 16).atTime(8, 1).atZone(zone).toInstant()
        assertEquals(expectedRetro1, meals["miband11:meal:retro_1"]!!.startTime)
        assertEquals(MealType.MEAL_TYPE_BREAKFAST, meals["miband11:meal:retro_1"]!!.mealType)
        assertEquals(expectedRetro2, meals["miband11:meal:retro_2"]!!.startTime)
        assertEquals(MealType.MEAL_TYPE_BREAKFAST, meals["miband11:meal:retro_2"]!!.mealType)

        // Explicit eatenAtMs wins even when createdAtMs is late at night
        assertEquals(Instant.ofEpochMilli(explicitEatenMs), meals["miband11:meal:explicit_eaten"]!!.startTime)

        // Cross-date backfill falls back to target date's meal default hour (18:00 for dinner, 15:00 for 下午茶 snack)
        val expectedYesterdayDinner = java.time.LocalDate.of(2026, 12, 15).atTime(18, 0).atZone(zone).toInstant()
        val expectedYesterdayTea = java.time.LocalDate.of(2026, 12, 15).atTime(15, 0).atZone(zone).toInstant()
        assertEquals(expectedYesterdayDinner, meals["miband11:meal:cross_date_dinner"]!!.startTime)
        assertEquals(MealType.MEAL_TYPE_DINNER, meals["miband11:meal:cross_date_dinner"]!!.mealType)
        assertEquals(expectedYesterdayTea, meals["miband11:meal:afternoon_tea"]!!.startTime)
        assertEquals(MealType.MEAL_TYPE_SNACK, meals["miband11:meal:afternoon_tea"]!!.mealType)
    }
}
