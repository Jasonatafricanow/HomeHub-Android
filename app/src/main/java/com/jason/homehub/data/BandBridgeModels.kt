package com.jason.homehub.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.Locale

data class BandRpkReply(
    val packageId: String,
    val payloadJson: String,
) {
    val payloadBytes: ByteArray get() = payloadJson.toByteArray(Charsets.UTF_8)
}

data class BandRpkProxyResult(
    val ok: Boolean,
    val packageId: String,
    val replies: List<BandRpkReply>,
    val wireBytes: Int,
) {
    companion object {
        fun fromJson(raw: String?): BandRpkProxyResult? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                val ok = root.optBoolean("ok", false)
                val defaultPkg = root.optString("packageId", "").trim()
                val repliesArr = root.optJSONArray("replies")
                val replies = buildList {
                    if (repliesArr != null) {
                        for (i in 0 until repliesArr.length()) {
                            val item = repliesArr.optJSONObject(i) ?: continue
                            val pkg = item.optString("packageId", "").trim().ifBlank { defaultPkg }
                            val payloadAny = item.opt("payload")
                            val jsonStr = encodeAnyJsonPayload(payloadAny)
                            if (pkg.isNotEmpty() && jsonStr != null) {
                                add(BandRpkReply(packageId = pkg, payloadJson = jsonStr))
                            }
                        }
                    }
                    if (isEmpty() && root.has("reply") && !root.isNull("reply")) {
                        val jsonStr = encodeAnyJsonPayload(root.opt("reply"))
                        if (defaultPkg.isNotEmpty() && jsonStr != null) {
                            add(BandRpkReply(packageId = defaultPkg, payloadJson = jsonStr))
                        }
                    }
                }
                BandRpkProxyResult(
                    ok = ok,
                    packageId = defaultPkg,
                    replies = replies,
                    wireBytes = root.optInt("wireBytes", 0),
                )
            }.getOrNull()
        }

        private fun encodeAnyJsonPayload(value: Any?): String? = when (value) {
            null, JSONObject.NULL -> null
            is JSONObject -> value.toString()
            is JSONArray -> value.toString()
            is String -> value.takeIf { it.isNotBlank() }
            else -> value.toString()
        }
    }
}

data class BandRawBinUploadResult(
    val ok: Boolean,
    val savedFiles: List<String>,
    val skipped: Int,
    val nutritionPushedOk: Int,
    val sportWorkoutsCount: Int = 0,
    val sleepSessionsCount: Int = 0,
    val activityMinutesCount: Int = 0,
    val calibratedSleepsCount: Int = 0,
) {
    companion object {
        fun buildRequestBody(files: List<Pair<ByteArray, ByteArray>>): JSONObject {
            val encoder = Base64.getEncoder()
            val arr = JSONArray()
            for ((fileIdRaw, binData) in files) {
                arr.put(
                    JSONObject()
                        .put("fileIdB64", encoder.encodeToString(fileIdRaw))
                        .put("dataB64", encoder.encodeToString(binData)),
                )
            }
            return JSONObject().put("files", arr)
        }

        fun fromJson(raw: String?): BandRawBinUploadResult? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                val savedArr = root.optJSONArray("savedFiles")
                val saved = buildList {
                    if (savedArr != null) {
                        for (i in 0 until savedArr.length()) {
                            val name = savedArr.optString(i, "").trim()
                            if (name.isNotEmpty()) add(name)
                        }
                    }
                }
                val countsObj = root.optJSONObject("counts")
                BandRawBinUploadResult(
                    ok = root.optBoolean("ok", false),
                    savedFiles = saved,
                    skipped = root.optInt("skipped", 0),
                    nutritionPushedOk = root.optInt("nutritionPushedOk", 0),
                    sportWorkoutsCount = countsObj?.optInt("sport_workouts", 0) ?: 0,
                    sleepSessionsCount = countsObj?.optInt("sleep_sessions", 0) ?: 0,
                    activityMinutesCount = countsObj?.optInt("activity_minutes", 0) ?: 0,
                    calibratedSleepsCount = root.optInt("calibratedSleeps", 0),
                )
            }.getOrNull()
        }
    }
}

sealed class BandOutboxCommand {
    data class DeskAlert(
        val title: String,
        val body: String,
        val appName: String,
        val launchRpk: String,
        val reason: String,
        val seatedMin: Int,
    ) : BandOutboxCommand()

    data class SetSpo2Mode(
        val mode: Int,
        val durationSec: Int,
        val reason: String,
    ) : BandOutboxCommand()

    data class PushRpk(
        val packageId: String,
        val payloadJson: String,
        val hash: String,
    ) : BandOutboxCommand()

    data class LaunchRpk(
        val packageId: String,
    ) : BandOutboxCommand()

    data class InstallRpk(
        val id: String,
        val packageId: String,
        val versionCode: Int,
        val versionName: String,
        val filename: String,
    ) : BandOutboxCommand()

    data class InstallWatchface(
        val id: String,
        val wfId: String,
        val activate: Boolean,
        val filename: String,
    ) : BandOutboxCommand()

    data class RawCommand(
        val id: String,
        val cmdB64: String,
        val expectCmdType: Int?,
        val expectSubtype: Int?,
        val timeoutMs: Long,
    ) : BandOutboxCommand()

    companion object {
        fun fromJson(obj: JSONObject?): BandOutboxCommand? {
            if (obj == null) return null
            return when (obj.optString("type", "").trim().lowercase(Locale.US)) {
                "desk_alert" -> DeskAlert(
                    title = obj.optString("title", "").trim(),
                    body = obj.optString("body", "").trim(),
                    appName = obj.optString("appName", "办公护航").trim().ifBlank { "办公护航" },
                    launchRpk = obj.optString("launchRpk", "").trim(),
                    reason = obj.optString("reason", "").trim(),
                    seatedMin = obj.optInt("seatedMin", 0),
                )
                "set_spo2_mode" -> SetSpo2Mode(
                    mode = obj.optInt("mode", 0),
                    durationSec = obj.optInt("durationSec", 0),
                    reason = obj.optString("reason", "").trim(),
                )
                "push_rpk" -> {
                    val pkg = obj.optString("packageId", "").trim()
                    val payloadObj = obj.opt("payload")
                    val payloadStr = when (payloadObj) {
                        is JSONObject -> payloadObj.toString()
                        is JSONArray -> payloadObj.toString()
                        is String -> payloadObj
                        else -> ""
                    }
                    if (pkg.isEmpty() || payloadStr.isBlank()) {
                        null
                    } else {
                        PushRpk(
                            packageId = pkg,
                            payloadJson = payloadStr,
                            hash = obj.optString("hash", "").trim(),
                        )
                    }
                }
                "launch_rpk" -> {
                    val pkg = obj.optString("packageId", "").trim()
                        .ifBlank { obj.optString("launchRpk", "").trim() }
                    if (pkg.isEmpty()) null else LaunchRpk(pkg)
                }
                "install_rpk" -> {
                    val pkg = obj.optString("packageId", "").trim()
                    val fn = obj.optString("filename", "").trim()
                    val vc = obj.optInt("versionCode", 1)
                    if (pkg.isEmpty() || fn.isEmpty()) {
                        null
                    } else {
                        InstallRpk(
                            id = obj.optString("id", "").trim().ifBlank { "rpk-$pkg-$vc" },
                            packageId = pkg,
                            versionCode = vc,
                            versionName = obj.optString("versionName", "").trim(),
                            filename = fn,
                        )
                    }
                }
                "install_watchface" -> {
                    val wfId = obj.optString("wfId", "").trim()
                    val fn = obj.optString("filename", "").trim()
                    if (wfId.isEmpty() || fn.isEmpty()) {
                        null
                    } else {
                        InstallWatchface(
                            id = obj.optString("id", "").trim().ifBlank { "wf-$wfId" },
                            wfId = wfId,
                            activate = obj.optBoolean("activate", false),
                            filename = fn,
                        )
                    }
                }
                "raw_command" -> {
                    val cmdB64 = obj.optString("cmdB64", "").trim()
                    if (cmdB64.isEmpty()) {
                        null
                    } else {
                        RawCommand(
                            id = obj.optString("id", "").trim().ifBlank { "raw-${System.currentTimeMillis()}" },
                            cmdB64 = cmdB64,
                            expectCmdType = if (obj.has("expectCmdType") && !obj.isNull("expectCmdType")) obj.optInt("expectCmdType") else null,
                            expectSubtype = if (obj.has("expectSubtype") && !obj.isNull("expectSubtype")) obj.optInt("expectSubtype") else null,
                            timeoutMs = obj.optLong("timeoutMs", 5_000L).coerceIn(500L, 20_000L),
                        )
                    }
                }
                else -> null
            }
        }
    }
}

data class BandHeartbeatResult(
    val ok: Boolean,
    val commands: List<BandOutboxCommand>,
) {
    companion object {
        fun fromJson(raw: String?): BandHeartbeatResult? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                val cmdsArr = root.optJSONArray("commands")
                val cmds = buildList {
                    if (cmdsArr != null) {
                        for (i in 0 until cmdsArr.length()) {
                            BandOutboxCommand.fromJson(cmdsArr.optJSONObject(i))?.let { add(it) }
                        }
                    }
                }
                BandHeartbeatResult(
                    ok = root.optBoolean("ok", false),
                    commands = cmds,
                )
            }.getOrNull()
        }
    }
}

data class PendingRpkCommand(
    val packageId: String,
    val payloadJson: String,
    val enqueuedAtMs: Long,
    val eventId: String = "",
)

/**
 * Pure-JVM offline queue for write/mutation RPK commands (`log_water`, `log_dose`, `focus_break_done`, etc.)
 * when the phone loses network temporarily while walking away from WiFi/5G.
 *
 * Injects a deterministic request-level `eventId` into mutation payloads so a dropped HTTP response
 * followed by offline replay carries the exact same idempotency key and never double-applies deltas.
 */
object BandOfflineRpkQueue {
    private val QUEUEABLE_CMDS = setOf(
        "log_water",
        "log_dose",
        "focus_break_done",
        "log_kb",
        "focus_start",
        "focus_done",
    )

    fun isQueueableMutation(payloadText: String): Boolean {
        val cmd = runCatching { JSONObject(payloadText).optString("cmd", "").trim().lowercase(Locale.US) }
            .getOrDefault("")
        return cmd in QUEUEABLE_CMDS
    }

    fun computeDeterministicEventId(
        packageId: String,
        canonicalPayload: String,
        timestampMs: Long,
    ): String {
        val seed = "${packageId.trim()}|$timestampMs|${canonicalPayload.trim()}"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(24)
        for (i in 0 until 12) {
            hex.append(String.format(Locale.US, "%02x", digest[i].toInt() and 0xFF))
        }
        return "rpk-$hex"
    }

    /**
     * Ensures a queueable mutation JSON carries a stable `"eventId"` field before the first HTTP
     * attempt or offline enqueue. Non-mutation or non-JSON payloads are returned unchanged.
     */
    fun prepareMutationPayload(
        packageId: String,
        payloadText: String,
        nowMs: Long = System.currentTimeMillis(),
        explicitEventId: String = "",
    ): Pair<String, String> {
        val trimmed = payloadText.trim()
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return trimmed to ""
        val cmd = obj.optString("cmd", "").trim().lowercase(Locale.US)
        if (cmd !in QUEUEABLE_CMDS) {
            val existingNonMut = obj.optString("eventId", "").trim()
            return trimmed to existingNonMut
        }
        val existingId = explicitEventId.trim().ifEmpty {
            obj.optString("eventId", "").trim().ifEmpty {
                obj.optString("clientEventId", "").trim()
            }
        }
        val eventId = existingId.ifEmpty {
            computeDeterministicEventId(packageId, trimmed, nowMs)
        }
        obj.put("eventId", eventId)
        return obj.toString() to eventId
    }

    fun parse(rawJson: String?): List<PendingRpkCommand> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val pkg = obj.optString("packageId", "").trim()
                    val payload = obj.optString("payloadJson", "").trim()
                    val ts = obj.optLong("enqueuedAtMs", 0L)
                    val storedEventId = obj.optString("eventId", "").trim()
                    if (pkg.isNotEmpty() && payload.isNotEmpty()) {
                        val (stampedPayload, resolvedEventId) = prepareMutationPayload(
                            packageId = pkg,
                            payloadText = payload,
                            nowMs = ts,
                            explicitEventId = storedEventId,
                        )
                        add(PendingRpkCommand(pkg, stampedPayload, ts, resolvedEventId))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun serialize(items: List<PendingRpkCommand>): String {
        if (items.isEmpty()) return ""
        val arr = JSONArray()
        for (it in items) {
            val itemObj = JSONObject()
                .put("packageId", it.packageId)
                .put("payloadJson", it.payloadJson)
                .put("enqueuedAtMs", it.enqueuedAtMs)
            if (it.eventId.isNotBlank()) {
                itemObj.put("eventId", it.eventId)
            }
            arr.put(itemObj)
        }
        return arr.toString()
    }

    fun enqueue(
        existingJson: String?,
        packageId: String,
        payloadJson: String,
        nowMs: Long = System.currentTimeMillis(),
        maxItems: Int = 50,
    ): String {
        val cleanPkg = packageId.trim()
        val (stampedPayload, eventId) = prepareMutationPayload(cleanPkg, payloadJson, nowMs)
        val current = parse(existingJson).toMutableList()
        if (eventId.isNotEmpty() && current.any { it.eventId == eventId }) {
            return serialize(current)
        }
        current.add(PendingRpkCommand(cleanPkg, stampedPayload, nowMs, eventId))
        val trimmed = if (current.size > maxItems) current.takeLast(maxItems) else current
        return serialize(trimmed)
    }
}

object BandMacFormat {
    private val HEX_ONLY_RE = Regex("[^0-9A-Fa-f]")

    fun normalize(raw: String): String {
        val hex = raw.trim().replace(HEX_ONLY_RE, "").uppercase(Locale.US)
        if (hex.length != 12) return ""
        return hex.chunked(2).joinToString(":")
    }

    fun isValid(raw: String): Boolean = normalize(raw).isNotEmpty()
}
