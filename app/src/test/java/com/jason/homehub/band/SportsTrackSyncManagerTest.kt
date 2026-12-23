package com.jason.homehub.band

import com.jason.homehub.data.SportTrackUploadResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsTrackSyncManagerTest {

    @Test
    fun supportedFilenamesAndFitMagicDetection() {
        assertTrue(SportsTrackSyncHelper.isSupportedTrackFilename("97LL3212.FIT"))
        assertTrue(SportsTrackSyncHelper.isSupportedTrackFilename("run_morning.fit"))
        assertTrue(SportsTrackSyncHelper.isSupportedTrackFilename("track.GPX"))
        assertFalse(SportsTrackSyncHelper.isSupportedTrackFilename("photo.jpg"))
        assertFalse(SportsTrackSyncHelper.isSupportedTrackFilename("notes.txt"))

        val fakeFit = ByteArray(14)
        fakeFit[0] = 14
        fakeFit[8] = '.'.code.toByte()
        fakeFit[9] = 'F'.code.toByte()
        fakeFit[10] = 'I'.code.toByte()
        fakeFit[11] = 'T'.code.toByte()
        assertTrue(SportsTrackSyncHelper.isFitMagic(fakeFit))
        assertEquals("export.fit", SportsTrackSyncHelper.inferFallbackFilename("export.bin", fakeFit))
        assertEquals("garmin_activity.fit", SportsTrackSyncHelper.inferFallbackFilename(null, fakeFit))

        val gpxBytes = "<gpx version=\"1.1\"></gpx>".toByteArray()
        assertFalse(SportsTrackSyncHelper.isFitMagic(gpxBytes))
        assertEquals("morning.gpx", SportsTrackSyncHelper.inferFallbackFilename("morning.xml", gpxBytes))
    }

    @Test
    fun sha256AndBoundedHashSetSerialization() {
        val h1 = SportsTrackSyncHelper.sha256Hex("fit-payload-1".toByteArray())
        val h2 = SportsTrackSyncHelper.sha256Hex("fit-payload-2".toByteArray())
        assertEquals(64, h1.length)
        assertTrue(h1 != h2)

        val raw = SportsTrackSyncHelper.serializeHashSet(listOf(h1, h2, h1, "bad"), maxEntries = 10)
        val parsed = SportsTrackSyncHelper.parseHashSet(raw)
        assertEquals(2, parsed.size)
        assertTrue(h1 in parsed)
        assertTrue(h2 in parsed)

        val cappedRaw = SportsTrackSyncHelper.serializeHashSet(listOf(h1, h2), maxEntries = 1)
        val capped = SportsTrackSyncHelper.parseHashSet(cappedRaw)
        assertEquals(1, capped.size)
        assertTrue(h2 in capped)
    }

    @Test
    fun uploadResultParsingCoversFitAndGpxResponses() {
        val fitJson = """
            {
              "ok": true,
              "archivedFile": "20261219T080000Z_abcdef123456.fit",
              "workoutStartMs": 1797667200000,
              "source": "merged_garmin935_miband11",
              "mergedWithMiBand11": true,
              "exerciseType": "running",
              "title": "running (佳明935 · 97LL3212)",
              "gpsPoints": 2400,
              "hrAvg": 152,
              "hrMax": 178,
              "distanceM": 10240,
              "imu25Hz": {"sampleCount": 60000, "playerLoad": 84.2},
              "healthConnectRecordId": "miband11:sport:1797667200000"
            }
        """.trimIndent()
        val res = SportTrackUploadResult.fromJson(fitJson)
        assertNotNull(res)
        assertTrue(res!!.ok)
        assertTrue(res.mergedWithMiBand11)
        assertTrue(res.hasImu25Hz)
        assertEquals(10240, res.distanceM)
        assertEquals(152, res.hrAvg)
        assertTrue(res.shortSummaryZh().contains("10.24km"))
        assertTrue(res.shortSummaryZh().contains("已合拢手环11"))
        assertTrue(res.shortSummaryZh().contains("25Hz"))

        val gpxJson = """
            {
              "ok": true,
              "match": {
                "title": "晚间轨迹",
                "dist_km": 6.5,
                "avg_hr": 148,
                "start_ts_ms": 1797667200000,
                "source": "gpx_upload"
              }
            }
        """.trimIndent()
        val gpxRes = SportTrackUploadResult.fromJson(gpxJson)
        assertNotNull(gpxRes)
        assertTrue(gpxRes!!.ok)
        assertTrue(gpxRes.isFootballMatch)
        assertEquals(6500, gpxRes.distanceM)
        assertEquals(148, gpxRes.hrAvg)
    }

    @Test
    fun treeDisplayNameExtractionHandlesSafUris() {
        val raw = "content://com.android.externalstorage.documents/tree/primary%3AAndroid%2Fdata%2FGadgetbridge%2Fexport"
        assertEquals("Android/data/Gadgetbridge/export", SportsTrackSyncHelper.extractTreeDisplayName(raw))
    }

    @Test
    fun shareUriAndTrackMagicValidationBlocksFileAndSelfProviderAndNonTrackPayloads() {
        val pkg = "com.jason.homehub"
        assertFalse(SportsTrackSyncHelper.isSafeExternalShareUri("file", "", pkg))
        assertFalse(SportsTrackSyncHelper.isSafeExternalShareUri("content", "com.jason.homehub.fileprovider", pkg))
        assertFalse(SportsTrackSyncHelper.isSafeExternalShareUri("content", "COM.JASON.HOMEHUB.FILEPROVIDER", pkg))
        assertFalse(SportsTrackSyncHelper.isSafeExternalShareUri("content", "", pkg))
        assertTrue(SportsTrackSyncHelper.isSafeExternalShareUri("content", "nodomain.freeyourgadget.gadgetbridge.provider", pkg))

        val sharedPrefsXml = "<?xml version='1.0' encoding='utf-8'?><map><string name=\"owner_token\">secret</string></map>".toByteArray()
        assertFalse(SportsTrackSyncHelper.isValidTrackBytes(sharedPrefsXml))
        assertFalse(SportsTrackSyncHelper.isValidTrackBytes("<html><gpx>fake</gpx></html>".toByteArray()))
        assertFalse(SportsTrackSyncHelper.isValidTrackBytes(byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)))

        val validGpxWithProlog = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!-- garmin -->\n<gpx version=\"1.1\"></gpx>".toByteArray()
        assertTrue(SportsTrackSyncHelper.isGpxMagic(validGpxWithProlog))
        assertTrue(SportsTrackSyncHelper.isValidTrackBytes(validGpxWithProlog))
    }
}
