package com.jason.homehub

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.jason.homehub.data.DeepLinkTarget
import com.jason.homehub.data.HubDeepLink
import com.jason.homehub.data.QrChallengeInfo
import com.jason.homehub.data.QrConfirmResult
import com.jason.homehub.data.QrDecodeHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrLoginTest {
    private val sampleCode = "AbCdEfGhIjKlMnOpQrStUvWxYz012345"
    private val samplePayload = "zhongshu://qr-login?code=$sampleCode"

    // Exact 33x33 Version-4 ISO/IEC 18004 QR matrix produced by nas-gateway/gateway.py's inline pure-JS QR encoder
    // for payload "zhongshu://qr-login?code=AbCdEfGhIjKlMnOpQrStUvWxYz012345".
    private val gatewayJsQrRows = listOf(
        "111111101100011101100110101111111",
        "100000100110100000001010001000001",
        "101110101011010101001110101011101",
        "101110100000100001001010101011101",
        "101110100110010100001000001011101",
        "100000101111001101100010101000001",
        "111111101010101010101010101111111",
        "000000000100101110100011000000000",
        "101000110100100010011001000100101",
        "001110011010110110011001111100100",
        "011001100001000100110101000111101",
        "101111011100110100011010001011000",
        "101111111100010100100001001101010",
        "011000010010000000110110100100101",
        "011011101010101101011101101010101",
        "010100010101000000010001010111001",
        "111010101001111110000001011101010",
        "000110011101000010010001111101101",
        "001111101011011110111001000000001",
        "100100001100000100111001111001011",
        "010001100101001110100100001111001",
        "000011000001011010111111111100111",
        "110110101010010011010001010111001",
        "001111011101010110100010001111010",
        "110010110101110010101001111111110",
        "000000001111001110111000100011100",
        "111111101010111101010000101011001",
        "100000100101001000000010100011001",
        "101110100110011110100001111111001",
        "101110100011110001101011100110111",
        "101110101001010101011000010010011",
        "100000100110010010100011000111000",
        "111111101110110111001000111011001",
    )

    @Test
    fun zxingDecodesGatewayInlineJsQrMatrixEndToEnd() {
        val matrix = Array(gatewayJsQrRows.size) { r ->
            BooleanArray(gatewayJsQrRows[r].length) { c -> gatewayJsQrRows[r][c] == '1' }
        }
        val decoded = QrDecodeHelper.decodeQrFromBooleanMatrix(matrix, scale = 4, quiet = 4)
        assertEquals(samplePayload, decoded)
        assertEquals(sampleCode, HubDeepLink.extractQrCodeFromPayload(decoded))
        assertEquals(DeepLinkTarget(tab = "qr_login", qrCode = sampleCode), HubDeepLink.parse(decoded))
    }

    @Test
    fun zxingYuvDecoderRoundTripsStandardQrPayload() {
        val writer = QRCodeWriter()
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 4,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val bm = writer.encode(samplePayload, BarcodeFormat.QR_CODE, 240, 240, hints)
        val yData = ByteArray(bm.width * bm.height) { idx ->
            val x = idx % bm.width
            val y = idx / bm.width
            if (bm[x, y]) 0x10.toByte() else 0xF0.toByte()
        }
        val decoded = QrDecodeHelper.decodeQrFromYuv(yData, bm.width, bm.height)
        assertEquals(samplePayload, decoded)
        assertEquals(sampleCode, HubDeepLink.extractQrCodeFromPayload(decoded))
    }

    @Test
    fun deepLinkAndManualPasteExtractionValidation() {
        assertEquals(
            DeepLinkTarget(tab = "qr_login", qrCode = sampleCode),
            HubDeepLink.parse("zhongshu://qr-login?code=$sampleCode"),
        )
        assertEquals(
            DeepLinkTarget(tab = "qr_login", qrCode = sampleCode),
            HubDeepLink.parse("homehub://qr-login?code=$sampleCode"),
        )
        assertEquals(
            DeepLinkTarget(tab = "qr_login", qrCode = sampleCode),
            HubDeepLink.parse("zhongshu://open/qr-login?code=$sampleCode"),
        )
        assertEquals(sampleCode, HubDeepLink.extractQrCodeFromPayload(sampleCode))
        assertEquals(sampleCode, HubDeepLink.extractQrCodeFromPayload("http://192.0.2.10:8780/_hub/qr/info?code=$sampleCode"))

        // Reject invalid / too-short / traversal / non-qr inputs
        assertNull(HubDeepLink.parse("zhongshu://qr-login"))
        assertNull(HubDeepLink.parse("zhongshu://qr-login?code=short"))
        assertNull(HubDeepLink.parse("zhongshu://qr-login?code=../../etc/passwd"))
        assertNull(HubDeepLink.extractQrCodeFromPayload("https://example.com/hello"))
        assertNull(HubDeepLink.extractQrCodeFromPayload("javascript:alert(1)"))
    }

    @Test
    fun parseChallengeInfoAndConfirmResultJson() {
        val pending = QrChallengeInfo.fromJson(
            """{"ok":true,"code":"$sampleCode","status":"pending","verify_code":"A7K-9M2","client_ip":"192.0.2.42","device_summary":"Windows · Chrome","expires_in":112}""",
        )
        assertNotNull(pending)
        assertEquals(sampleCode, pending!!.code)
        assertEquals("A7K-9M2", pending.verifyCode)
        assertEquals("192.0.2.42", pending.clientIp)
        assertEquals("Windows · Chrome", pending.deviceSummary)
        assertEquals(112, pending.expiresInSec)
        assertTrue(pending.isPending)
        assertFalse(pending.isExpired)

        val expired = QrChallengeInfo.fromJson(
            """{"ok":true,"code":"$sampleCode","status":"expired","verify_code":"A7K-9M2","client_ip":"192.0.2.42","device_summary":"macOS · Safari","expires_in":0}""",
        )
        assertNotNull(expired)
        assertFalse(expired!!.isPending)
        assertTrue(expired.isExpired)

        val confirm = QrConfirmResult.fromJson(
            """{"ok":true,"status":"approved","verify_code":"A7K-9M2","message":"已授权电脑端登录（有效期 30 天）"}""",
        )
        assertNotNull(confirm)
        assertTrue(confirm!!.ok)
        assertEquals("approved", confirm.status)
        assertEquals("A7K-9M2", confirm.verifyCode)
        assertTrue(confirm.message.contains("30 天"))
    }
}
