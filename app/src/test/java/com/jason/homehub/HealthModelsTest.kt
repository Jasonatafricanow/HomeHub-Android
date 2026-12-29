package com.jason.homehub

import com.jason.homehub.data.HealthExportPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthModelsTest {
    @Test
    fun parseLegacyV1HealthExportPayloadWithNullables() {
        val raw = """
            {
              "ok": true,
              "schemaVersion": 1,
              "deviceId": "miband11-fe45",
              "nextSinceMs": 1797091980000,
              "nextSleepSinceMs": 1797334620000,
              "hasMore": true,
              "activityMinutes": [
                {
                  "recordId": "miband11:min:1797091920000",
                  "tsMs": 1797091920000,
                  "endTsMs": 1797091980000,
                  "steps": 12,
                  "hr": 105,
                  "spo2": null,
                  "distanceCm": 850,
                  "activeKcal": 2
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
                  "stages": [
                    {"tsMs": 1797121740000, "stageCode": 3, "stageName": "LIGHT"},
                    {"tsMs": 1797128760000, "stageCode": 2, "stageName": "DEEP"}
                  ]
                }
              ],
              "dailySummaries": [
                {
                  "dayDate": "2026-12-16",
                  "tsMs": 1797350400000,
                  "hrResting": 74
                }
              ],
              "hydration": {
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
                    {"slot": "早餐", "name": "煎饺", "kcal": 276}
                  ]
                }
              }
            }
        """.trimIndent()

        val exp = HealthExportPayload.fromJson(raw)
        assertNotNull(exp)
        exp!!
        assertTrue(exp.ok)
        assertEquals(1, exp.schemaVersion)
        assertEquals("miband11-fe45", exp.deviceId)
        assertTrue(exp.hasMore)
        assertEquals(1, exp.activityMinutes.size)
        assertNull(exp.activityMinutes.first().spo2)
        assertEquals(105, exp.activityMinutes.first().hr)
        assertEquals(850, exp.activityMinutes.first().distanceCm)
        assertEquals(1, exp.sleepSessions.size)
        assertEquals("DEEP", exp.sleepSessions.first().stages[1].stageName)
        assertEquals(74, exp.dailySummaries.first().hrResting)
        assertEquals(1500, exp.hydration?.volumeMl)
        assertEquals("煎饺", exp.summary?.diet?.meals?.first()?.name)
    }

    @Test
    fun parseLiveV2HealthExportPayload() {
        val raw = """
            {
              "ok": true,
              "schemaVersion": 2,
              "deviceId": "miband11-fe45",
              "serverTimeMs": 1797390567842,
              "nextSinceMs": 1797092040000,
              "nextSleepSinceMs": 1797334620000,
              "nextHrvSinceMs": 1797336063000,
              "hasMore": false,
              "activityMinutes": [
                {
                  "recordId": "miband11:min:1797091980000",
                  "tsMs": 1797091980000,
                  "endTsMs": 1797092040000,
                  "steps": 42,
                  "hr": 104,
                  "spo2": null,
                  "distanceCm": 2950,
                  "activeKcal": 3
                }
              ],
              "heartRateBuckets": [
                {
                  "recordId": "miband11:hr:1797091200000",
                  "bucketStartMs": 1797091200000,
                  "startTsMs": 1797091920000,
                  "endTsMs": 1797092041000,
                  "version": 1797092040000,
                  "samples": [
                    {"tsMs": 1797091920000, "bpm": 105},
                    {"tsMs": 1797091980000, "bpm": 104}
                  ]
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
                  "stages": []
                }
              ],
              "hrvSamples": [
                {
                  "recordId": "miband11:hrv:1797122459000",
                  "tsMs": 1797122459000,
                  "localDate": "2026-12-13",
                  "hrvMs": 89,
                  "metric": "rmssd"
                }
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
                  "hrResting": 73,
                  "calories": 220,
                  "activeCalories": 213
                }
              ],
              "manualSamples": [
                {
                  "recordId": "miband11:manual:18:1797102765000",
                  "tsMs": 1797102765000,
                  "sampleType": 18,
                  "kind": "spo2",
                  "value": 96
                }
              ],
              "hydrationDaily": [
                {
                  "recordId": "miband11:water:day:2026-12-16",
                  "dayDate": "2026-12-16",
                  "count": 7,
                  "volumeMl": 1750,
                  "startTsMs": 1797350400000,
                  "endTsMs": 1797389521000,
                  "updatedAtMs": 1797389521000
                }
              ],
              "nutritionMeals": [
                {
                  "recordId": "miband11:meal:m_4a5990d3",
                  "mealId": "m_4a5990d3",
                  "date": "2026-12-10",
                  "slot": "午餐",
                  "name": "素鸡炒青椒",
                  "kcal": 205,
                  "proteinG": 14.0,
                  "carbsG": 8.0,
                  "fatG": 13.0,
                  "weightG": 150,
                  "createdAtMs": 1796924404513,
                  "revision": 0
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
              ]
            }
        """.trimIndent()

        val exp = HealthExportPayload.fromJson(raw)!!
        assertEquals(2, exp.schemaVersion)
        assertEquals(1797390567842L, exp.serverTimeMs)
        assertEquals(1797336063000L, exp.nextHrvSinceMs)
        assertFalse(exp.hasMore)
        assertEquals(1, exp.heartRateBuckets.size)
        assertEquals(1797092040000L, exp.heartRateBuckets.first().version)
        assertEquals(59, exp.sleepSessions.first().hrvAvg)
        assertEquals(1, exp.hrvSamples.size)
        assertEquals(89, exp.hrvSamples.first().hrvMs)
        assertEquals(336, exp.dailySummaries.first().stepsReconcileDelta)
        assertEquals("miband11:steps-reconcile:2026-12-16", exp.dailySummaries.first().stepsReconcileId)
        assertEquals(220, exp.dailySummaries.first().calories)
        assertEquals(1, exp.manualSamples.size)
        assertEquals("spo2", exp.manualSamples.first().kind)
        assertEquals(1750, exp.hydrationDaily.first().volumeMl)
        assertEquals(14.0, exp.nutritionMeals.first().proteinG!!, 0.01)
        assertEquals(168.0, exp.bodyProfile?.heightCm!!, 0.01)
        assertEquals(1644, exp.bodyProfile?.bmr)
        assertEquals("", exp.bodyProfile?.weightDate)
        assertEquals("strength_training", exp.workouts.first().exerciseType)
        assertEquals("breathing", exp.mindfulnessSessions.first().sessionType)
        assertEquals(0L, exp.nutritionMeals.first().eatenAtMs)
    }

    @Test
    fun parsesNutritionMealEatenAtMsAndConsumedAtMs() {
        val withEaten = com.jason.homehub.data.NutritionMealData.fromJson(
            org.json.JSONObject(
                """
                {
                  "mealId": "m_eaten",
                  "date": "2026-12-16",
                  "slot": "早餐",
                  "name": "全麦面包",
                  "kcal": 240,
                  "createdAtMs": 1797431940000,
                  "eatenAtMs": 1797378300000
                }
                """.trimIndent(),
            ),
        )
        assertEquals(1797378300000L, withEaten?.eatenAtMs)
        assertEquals(1797431940000L, withEaten?.createdAtMs)

        val withConsumed = com.jason.homehub.data.NutritionMealData.fromJson(
            org.json.JSONObject(
                """
                {
                  "mealId": "m_consumed",
                  "date": "2026-12-16",
                  "slot": "早餐",
                  "name": "牛奶",
                  "kcal": 130,
                  "consumedAtMs": 1797378600000
                }
                """.trimIndent(),
            ),
        )
        assertEquals(1797378600000L, withConsumed?.eatenAtMs)
    }
}
