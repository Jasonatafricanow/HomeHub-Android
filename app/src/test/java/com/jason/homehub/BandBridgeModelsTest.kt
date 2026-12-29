package com.jason.homehub

import com.jason.homehub.data.BandHeartbeatResult
import com.jason.homehub.data.BandMacFormat
import com.jason.homehub.data.BandOfflineRpkQueue
import com.jason.homehub.data.BandOutboxCommand
import com.jason.homehub.data.BandRawBinUploadResult
import com.jason.homehub.data.BandRpkProxyResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class BandBridgeModelsTest {

    @Test
    fun parsesRpkProxyRepliesAndFallbackReply() {
        val withReplies = """
            {
              "ok": true,
              "packageId": "com.jason.healthband",
              "reply": {"t": "summary"},
              "replies": [
                {"packageId": "com.jason.healthband", "payload": {"t": "summary", "w": 7}}
              ],
              "wireBytes": 24
            }
        """.trimIndent()
        val parsed = BandRpkProxyResult.fromJson(withReplies)
        assertNotNull(parsed)
        assertTrue(parsed!!.ok)
        assertEquals(1, parsed.replies.size)
        assertEquals("com.jason.healthband", parsed.replies.first().packageId)
        assertTrue(parsed.replies.first().payloadJson.contains("\"w\":7"))

        val replyOnly = """
            {
              "ok": true,
              "packageId": "com.jason.focus",
              "reply": {"ok": true},
              "replies": [],
              "wireBytes": 11
            }
        """.trimIndent()
        val parsed2 = BandRpkProxyResult.fromJson(replyOnly)!!
        assertEquals(1, parsed2.replies.size)
        assertEquals("com.jason.focus", parsed2.replies.first().packageId)
    }

    @Test
    fun encodesRawBinUploadPayloadAndParsesResponse() {
        val fid = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
        val data = byteArrayOf(10, 20, 30, 40, 50)
        val req = BandRawBinUploadResult.buildRequestBody(listOf(fid to data))
        val files = req.getJSONArray("files")
        assertEquals(1, files.length())
        val f0 = files.getJSONObject(0)
        assertEquals(Base64.getEncoder().encodeToString(fid), f0.getString("fileIdB64"))
        assertEquals(Base64.getEncoder().encodeToString(data), f0.getString("dataB64"))

        val resp = BandRawBinUploadResult.fromJson(
            """{"ok":true,"savedFiles":["20261216_01.bin"],"skipped":0,"nutritionPushedOk":1,"counts":{"sport_workouts":1,"sleep_sessions":2,"activity_minutes":28}}""",
        )!!
        assertTrue(resp.ok)
        assertEquals(listOf("20261216_01.bin"), resp.savedFiles)
        assertEquals(1, resp.nutritionPushedOk)
        assertEquals(1, resp.sportWorkoutsCount)
        assertEquals(2, resp.sleepSessionsCount)
        assertEquals(28, resp.activityMinutesCount)
    }

    @Test
    fun parsesHeartbeatOutboxCommands() {
        val raw = """
            {
              "ok": true,
              "commands": [
                {
                  "type": "desk_alert",
                  "title": "起来活动一下",
                  "body": "连续久坐 52 分钟",
                  "appName": "办公护航",
                  "launchRpk": "com.jason.focus",
                  "reason": "sedentary_50m",
                  "seatedMin": 52
                },
                {
                  "type": "set_spo2_mode",
                  "mode": 2,
                  "durationSec": 240,
                  "reason": "rest_window"
                },
                {
                  "type": "push_rpk",
                  "packageId": "com.jason.healthband",
                  "payload": {"autoClose": true, "water": 7},
                  "hash": "abc123"
                },
                {
                  "type": "launch_rpk",
                  "packageId": "com.jason.workbench"
                },
                {
                  "type": "install_rpk",
                  "id": "job-1",
                  "packageId": "com.jason.focus",
                  "versionCode": 12,
                  "versionName": "0.2.10",
                  "filename": "com.jason.focus.debug.0.2.10.rpk"
                },
                {
                  "type": "raw_command",
                  "id": "job-2",
                  "cmdB64": "CAIQHQ==",
                  "expectCmdType": 2,
                  "expectSubtype": 29,
                  "timeoutMs": 5000
                }
              ]
            }
        """.trimIndent()
        val hb = BandHeartbeatResult.fromJson(raw)!!
        assertTrue(hb.ok)
        assertEquals(6, hb.commands.size)
        val alert = hb.commands[0] as BandOutboxCommand.DeskAlert
        assertEquals("起来活动一下", alert.title)
        assertEquals("com.jason.focus", alert.launchRpk)
        val spo2 = hb.commands[1] as BandOutboxCommand.SetSpo2Mode
        assertEquals(2, spo2.mode)
        val push = hb.commands[2] as BandOutboxCommand.PushRpk
        assertEquals("com.jason.healthband", push.packageId)
        assertTrue(push.payloadJson.contains("\"water\":7"))
        val launch = hb.commands[3] as BandOutboxCommand.LaunchRpk
        assertEquals("com.jason.workbench", launch.packageId)
        val inst = hb.commands[4] as BandOutboxCommand.InstallRpk
        assertEquals("com.jason.focus", inst.packageId)
        assertEquals(12, inst.versionCode)
        assertEquals("com.jason.focus.debug.0.2.10.rpk", inst.filename)
        val rawCmd = hb.commands[5] as BandOutboxCommand.RawCommand
        assertEquals("job-2", rawCmd.id)
        assertEquals(2, rawCmd.expectCmdType)
        assertEquals(29, rawCmd.expectSubtype)
    }

    @Test
    fun offlineRpkQueueFiltersMutationsAndPreservesFifo() {
        assertTrue(BandOfflineRpkQueue.isQueueableMutation("""{"cmd":"log_water","delta":1}"""))
        assertTrue(BandOfflineRpkQueue.isQueueableMutation("""{"cmd":"log_dose","id":"vit_b"}"""))
        assertTrue(BandOfflineRpkQueue.isQueueableMutation("""{"cmd":"focus_break_done"}"""))
        assertFalse(BandOfflineRpkQueue.isQueueableMutation("""{"cmd":"get_summary"}"""))

        var q = ""
        q = BandOfflineRpkQueue.enqueue(q, "com.jason.healthband", """{"cmd":"log_water","delta":1}""", nowMs = 1000L, maxItems = 2)
        q = BandOfflineRpkQueue.enqueue(q, "com.jason.healthband", """{"cmd":"log_dose","id":"vit_d3"}""", nowMs = 2000L, maxItems = 2)
        q = BandOfflineRpkQueue.enqueue(q, "com.jason.focus", """{"cmd":"focus_break_done"}""", nowMs = 3000L, maxItems = 2)
        val parsed = BandOfflineRpkQueue.parse(q)
        assertEquals(2, parsed.size)
        assertEquals(2000L, parsed[0].enqueuedAtMs)
        assertEquals(3000L, parsed[1].enqueuedAtMs)
        assertTrue(parsed[0].eventId.startsWith("rpk-"))
        assertTrue(parsed[1].eventId.startsWith("rpk-"))
    }

    @Test
    fun offlineRpkQueueStampsDeterministicEventIdAndDeduplicatesReplays() {
        val rawPayload = """{"cmd":"log_water","delta":1}"""
        val (stamped, evId) = BandOfflineRpkQueue.prepareMutationPayload(
            packageId = "com.jason.healthband",
            payloadText = rawPayload,
            nowMs = 1735488000123L,
        )
        assertTrue(evId.startsWith("rpk-"))
        assertEquals(28, evId.length)
        assertTrue(stamped.contains("\"eventId\":\"$evId\""))

        // Re-preparing an already-stamped payload at a later timestamp preserves the original eventId
        val (restamped, evId2) = BandOfflineRpkQueue.prepareMutationPayload(
            packageId = "com.jason.healthband",
            payloadText = stamped,
            nowMs = 1735488099999L,
        )
        assertEquals(evId, evId2)
        assertTrue(restamped.contains("\"eventId\":\"$evId\""))

        // Enqueuing the same eventId twice suppresses duplicate offline entries
        var q = BandOfflineRpkQueue.enqueue("", "com.jason.healthband", stamped, nowMs = 1735488000123L)
        q = BandOfflineRpkQueue.enqueue(q, "com.jason.healthband", stamped, nowMs = 1735488005000L)
        val items = BandOfflineRpkQueue.parse(q)
        assertEquals(1, items.size)
        assertEquals(evId, items[0].eventId)

        // Read-only commands are never mutated with synthetic eventIds
        val (readPayload, readEvId) = BandOfflineRpkQueue.prepareMutationPayload(
            packageId = "com.jason.healthband",
            payloadText = """{"cmd":"get_summary"}""",
            nowMs = 1735488000123L,
        )
        assertEquals("", readEvId)
        assertEquals("""{"cmd":"get_summary"}""", readPayload)
    }

    @Test
    fun macNormalizationAcceptsCommonFormats() {
        assertEquals("AA:BB:CC:DD:EE:FF", BandMacFormat.normalize("aa-bb-cc-dd-ee-ff"))
        assertEquals("AA:BB:CC:DD:EE:FF", BandMacFormat.normalize("aabbccddeeff"))
        assertTrue(BandMacFormat.isValid("12:34:56:78:9a:bc"))
        assertFalse(BandMacFormat.isValid("12:34:56"))
    }
}
