package com.jason.homehub.data

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.json.JSONObject

data class QrChallengeInfo(
    val code: String,
    val status: String,
    val verifyCode: String,
    val clientIp: String,
    val deviceSummary: String,
    val expiresInSec: Int,
) {
    val isPending: Boolean get() = status == "pending" && expiresInSec > 0
    val isExpired: Boolean get() = status == "expired" || expiresInSec <= 0

    companion object {
        fun fromJson(raw: String, fallbackCode: String = ""): QrChallengeInfo? = runCatching {
            val obj = JSONObject(raw)
            val code = obj.optString("code", fallbackCode).trim().ifBlank { fallbackCode }
            val status = obj.optString("status", "").trim().lowercase()
            if (code.isBlank() || status.isBlank()) return@runCatching null
            QrChallengeInfo(
                code = code,
                status = status,
                verifyCode = obj.optString("verify_code", "").trim(),
                clientIp = obj.optString("client_ip", "").trim(),
                deviceSummary = obj.optString("device_summary", "").trim().ifBlank { "桌面浏览器" },
                expiresInSec = obj.optInt("expires_in", 0).coerceAtLeast(0),
            )
        }.getOrNull()
    }
}

data class QrConfirmResult(
    val ok: Boolean,
    val status: String,
    val verifyCode: String,
    val message: String,
) {
    companion object {
        fun fromJson(raw: String): QrConfirmResult? = runCatching {
            val obj = JSONObject(raw)
            QrConfirmResult(
                ok = obj.optBoolean("ok", false),
                status = obj.optString("status", "").trim().lowercase(),
                verifyCode = obj.optString("verify_code", "").trim(),
                message = obj.optString("message", "").trim(),
            )
        }.getOrNull()
    }
}

/**
 * 100% offline ZXing QR decoder helpers (zero GMS dependency, JVM-testable).
 */
object QrDecodeHelper {
    private val HINTS: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    fun decodeQrFromLuminance(source: LuminanceSource): String? {
        val reader = MultiFormatReader().apply { setHints(HINTS) }
        val normal = runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull()
        if (!normal.isNullOrBlank()) return normal
        reader.reset()
        return runCatching {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert()))).text
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun decodeQrFromYuv(yData: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || yData.size < width * height) return null
        val source = PlanarYUVLuminanceSource(
            yData,
            width,
            height,
            0,
            0,
            width,
            height,
            false,
        )
        return decodeQrFromLuminance(source)
    }

    fun decodeQrFromBooleanMatrix(matrix: Array<BooleanArray>, scale: Int = 4, quiet: Int = 4): String? {
        val n = matrix.size
        if (n <= 0) return null
        val dim = (n + quiet * 2) * scale
        val pixels = IntArray(dim * dim) { -1 } // white 0xFFFFFFFF
        for (r in 0 until n) {
            val row = matrix[r]
            for (c in 0 until row.size) {
                if (!row[c]) continue
                val y0 = (r + quiet) * scale
                val x0 = (c + quiet) * scale
                for (dy in 0 until scale) {
                    val base = (y0 + dy) * dim + x0
                    for (dx in 0 until scale) {
                        pixels[base + dx] = -16777216 // black 0xFF000000
                    }
                }
            }
        }
        return decodeQrFromLuminance(RGBLuminanceSource(dim, dim, pixels))
    }
}
