package com.jason.homehub.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

enum class ChatLinkState(val label: String) {
    CONNECTING("连接中"),
    LIVE("在线"),
    RETRYING("重连中"),
    DOWN("断开"),
    OFF("只读"),
}

class ChatClient(
    private val context: Context,
    private val prefs: HubPrefs,
    private val gateway: HubGatewayClient,
) {
    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private suspend fun base(forceProbe: Boolean = false): String =
        gateway.resolveBaseUrl(forceProbe = forceProbe).trim().trimEnd('/')

    private suspend fun httpJson(
        method: String,
        path: String,
        body: JSONObject? = null,
        readTimeoutMs: Int = 30_000,
    ): Result<String> = withContext(Dispatchers.IO) {
        val tok = prefs.ownerToken
        if (tok.isBlank()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val payloadBytes = body?.toString()?.toByteArray(Charsets.UTF_8)
        gateway.runWithBaseFailover { b ->
            runCatching {
                val conn = (URL("$b$path").openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 8_000
                    readTimeout = readTimeoutMs
                    setRequestProperty("Authorization", "Bearer $tok")
                    setRequestProperty("Accept", "application/json")
                    if (payloadBytes != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setFixedLengthStreamingMode(payloadBytes.size)
                    }
                }
                try {
                    if (payloadBytes != null) {
                        conn.outputStream.use { it.write(payloadBytes) }
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) {
                        val err = runCatching { JSONObject(raw).optString("error", "") }.getOrNull().orEmpty()
                        throw HubGatewayClient.HttpStatusException(
                            code,
                            if (err.isNotBlank()) "HTTP $code: $err" else "HTTP $code",
                        )
                    }
                    raw
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    suspend fun fetchAgents(): Result<List<ChatAgent>> =
        httpJson("GET", "/app/piweb/api/agents").mapCatching { raw ->
            val arr = JSONObject(raw).optJSONArray("agents") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val id = a.optString("id", "").trim()
                    if (id.isNotEmpty()) add(ChatAgent(id, a.optString("name", id), a.optBoolean("live", false)))
                }
            }
        }

    suspend fun fetchSessions(agentId: String, query: String = ""): Result<List<ChatSessionSummary>> {
        val q = if (query.isNotBlank()) "&q=${enc(query.trim())}" else ""
        return httpJson("GET", "/app/piweb/api/sessions?agent=${enc(agentId)}$q").mapCatching { raw ->
            val arr = JSONObject(raw).optJSONArray("sessions") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    ChatSessionSummary.fromJson(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        }
    }

    suspend fun fetchSessionView(
        agentId: String,
        sessionId: String,
        limit: Int = 60,
        before: Int? = null,
    ): Result<ChatSessionView> {
        val p = if (before != null) "before=$before&limit=$limit" else "limit=$limit"
        return httpJson("GET", "/app/piweb/api/sessions/${enc(sessionId)}?agent=${enc(agentId)}&$p").mapCatching { raw ->
            val obj = JSONObject(raw)
            val summary = ChatSessionSummary.fromJson(obj.optJSONObject("summary"))
                ?: ChatSessionSummary(sessionId, "当前会话", "", "", 0)
            val mObj = obj.optJSONObject("model")
            ChatSessionView(
                summary = summary,
                items = parseChatItemsArray(obj.optJSONArray("items")),
                from = obj.optInt("from", 0),
                total = obj.optInt("total", 0),
                modelProvider = mObj?.optString("provider", "").orEmpty(),
                modelId = mObj?.optString("id", "").orEmpty(),
                thinkingLevel = obj.optString("thinkingLevel", "").takeIf { it != "null" }.orEmpty(),
                contextTokens = if (obj.has("contextTokens") && !obj.isNull("contextTokens")) obj.optInt("contextTokens") else null,
            )
        }
    }

    suspend fun fetchModels(agentId: String, isPrimary: Boolean): Result<ChatModelsState> {
        val path = if (isPrimary) "/app/piweb/api/manage/models" else "/app/piweb/api/chat/models?agent=${enc(agentId)}"
        return httpJson("GET", path).mapCatching { raw ->
            val gw = JSONObject(raw).optJSONObject("gateway") ?: JSONObject()
            val pArr = gw.optJSONArray("providers") ?: JSONArray()
            val models = buildList {
                for (i in 0 until pArr.length()) {
                    val p = pArr.optJSONObject(i) ?: continue
                    val pid = p.optString("id", "")
                    val ptitle = p.optString("title", pid)
                    val mArr = p.optJSONArray("models") ?: continue
                    for (j in 0 until mArr.length()) {
                        val m = mArr.optJSONObject(j) ?: continue
                        val mid = m.optString("id", "")
                        if (mid.isNotEmpty()) add(ChatModelEntry(pid, ptitle, mid, m.optString("name", mid).ifBlank { mid }))
                    }
                }
            }
            val lObj = gw.optJSONObject("thinkingLevels") ?: JSONObject()
            val levels = buildList {
                val keys = lObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    add(k to lObj.optString(k, k))
                }
            }
            ChatModelsState(models, levels)
        }
    }

    suspend fun sendMessage(
        agentId: String,
        sessionId: String?,
        clientId: String,
        text: String,
        images: List<ChatOutgoingImage> = emptyList(),
        files: List<ChatOutgoingFile> = emptyList(),
        voice: ChatOutgoingVoice? = null,
    ): Result<ChatSendAck> {
        val body = JSONObject().apply {
            put("text", text)
            put("clientId", clientId)
            if (!sessionId.isNullOrBlank()) put("sessionId", sessionId)
            val iArr = JSONArray()
            images.forEach { iArr.put(JSONObject().put("data", it.data).put("mimeType", it.mimeType)) }
            put("images", iArr)
            val fArr = JSONArray()
            files.forEach {
                fArr.put(JSONObject().put("name", it.name).put("mimeType", it.mimeType).put("data", it.data))
            }
            put("files", fArr)
            if (voice != null) {
                put(
                    "voice",
                    JSONObject()
                        .put("name", voice.name)
                        .put("mimeType", voice.mimeType)
                        .put("data", voice.data)
                        .put("duration", voice.durationSec),
                )
            }
        }
        return httpJson("POST", "/app/piweb/api/chat/send?agent=${enc(agentId)}", body, readTimeoutMs = 60_000).mapCatching { raw ->
            if (raw.isBlank()) ChatSendAck()
            else {
                val obj = runCatching { JSONObject(raw) }.getOrNull()
                ChatSendAck(
                    queued = obj?.optInt("queued", 0) ?: 0,
                    duplicate = obj?.optBoolean("duplicate", false) ?: false,
                )
            }
        }
    }

    suspend fun postAction(agentId: String, action: String, body: JSONObject = JSONObject()): Result<JSONObject> =
        httpJson(
            "POST",
            "/app/piweb/api/chat/${enc(action)}?agent=${enc(agentId)}",
            body,
            readTimeoutMs = when (action) {
                "compact" -> 300_000
                "new", "model" -> 120_000
                else -> 30_000
            },
        ).mapCatching { raw ->
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }

    suspend fun transcribeVoice(agentId: String, filePath: String): Result<String> {
        val body = JSONObject().put("path", filePath)
        return httpJson(
            "POST",
            "/app/piweb/api/chat/transcribe?agent=${enc(agentId)}",
            body,
            readTimeoutMs = 120_000,
        ).mapCatching { raw ->
            val obj = JSONObject(raw)
            obj.optString("text", "").trim().ifBlank { error("未识别到语音文字") }
        }
    }

    suspend fun downloadChatFile(remotePath: String, displayName: String = ""): Result<File> = withContext(Dispatchers.IO) {
        val tok = prefs.ownerToken
        if (tok.isBlank()) return@withContext Result.failure(IllegalStateException("未配置中枢"))
        val dir = File(context.cacheDir, "chat_media").apply { mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256").digest(remotePath.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        val safeName = displayName.trim().ifBlank { remotePath.substringAfterLast('/') }
            .replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
            .take(80)
        val ext = remotePath.substringAfterLast('.', "bin").take(8).replace(Regex("[^a-zA-Z0-9]"), "")
        val fileName = if (safeName.isNotBlank() && safeName.contains('.')) "${hash}_$safeName" else "$hash.$ext"
        val out = File(dir, fileName)
        if (out.exists() && out.length() > 0L) return@withContext Result.success(out)
        gateway.runWithBaseFailover { b ->
            runCatching {
                val part = File(dir, "$fileName.part")
                val conn = (URL("$b/app/piweb/api/chat/file?path=${enc(remotePath)}").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 120_000
                    setRequestProperty("Authorization", "Bearer $tok")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw HubGatewayClient.HttpStatusException(code, "下载失败 HTTP $code")
                    conn.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
                    if (!part.renameTo(out)) {
                        part.copyTo(out, overwrite = true)
                        part.delete()
                    }
                    out
                } finally {
                    conn.disconnect()
                    if (part.exists()) runCatching { part.delete() }
                }
            }
        }
    }

    suspend fun downloadSessionImage(
        agentId: String,
        sessionId: String,
        entryId: String,
        index: Int,
    ): Result<File> = withContext(Dispatchers.IO) {
        val tok = prefs.ownerToken
        if (tok.isBlank()) return@withContext Result.failure(IllegalStateException("未配置中枢"))
        val sid = sessionId.trim()
        val eid = entryId.trim()
        if (sid.isEmpty() || eid.isEmpty() || index < 0) {
            return@withContext Result.failure(IllegalArgumentException("图片参数不完整"))
        }
        val dir = File(context.cacheDir, "chat_media").apply { mkdirs() }
        val key = "simg:${agentId.trim()}:$sid:$eid:$index"
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(18)
        val out = File(dir, "simg_$hash.img")
        if (out.exists() && out.length() > 0L) return@withContext Result.success(out)
        gateway.runWithBaseFailover { b ->
            runCatching {
                val part = File(dir, "simg_$hash.part")
                val url = "$b/app/piweb/api/sessions/${enc(sid)}/image?agent=${enc(agentId)}&entry=${enc(eid)}&i=$index"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 30_000
                    setRequestProperty("Authorization", "Bearer $tok")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw HubGatewayClient.HttpStatusException(code, "图片加载失败 HTTP $code")
                    conn.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
                    if (!part.renameTo(out)) {
                        part.copyTo(out, overwrite = true)
                        part.delete()
                    }
                    out
                } finally {
                    conn.disconnect()
                    if (part.exists()) runCatching { part.delete() }
                }
            }
        }
    }

    suspend fun fetchSessionEntryText(
        agentId: String,
        sessionId: String,
        entryId: String,
    ): Result<String> {
        val sid = sessionId.trim()
        val eid = entryId.trim()
        if (sid.isEmpty() || eid.isEmpty()) return Result.failure(IllegalArgumentException("缺少条目参数"))
        return httpJson(
            "GET",
            "/app/piweb/api/sessions/${enc(sid)}/text?agent=${enc(agentId)}&entry=${enc(eid)}",
            readTimeoutMs = 30_000,
        ).mapCatching { raw ->
            JSONObject(raw).optString("text", "")
        }
    }

    suspend fun downloadMediaImage(remotePath: String): Result<File> = withContext(Dispatchers.IO) {
        val tok = prefs.ownerToken
        if (tok.isBlank()) return@withContext Result.failure(IllegalStateException("未配置中枢"))
        val clean = remotePath.trim()
        if (clean.isEmpty()) return@withContext Result.failure(IllegalArgumentException("图片路径为空"))
        val dir = File(context.cacheDir, "chat_media").apply { mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256").digest("media:$clean".toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        val ext = clean.substringAfterLast('.', "png").take(8).replace(Regex("[^a-zA-Z0-9]"), "").ifBlank { "png" }
        val out = File(dir, "card_${hash}.$ext")
        if (out.exists() && out.length() > 0L) return@withContext Result.success(out)
        gateway.runWithBaseFailover { b ->
            runCatching {
                val urls = listOf(
                    "$b/app/piweb/api/manage/media?path=${enc(clean)}",
                    "$b/app/piweb/api/chat/file?path=${enc(clean)}",
                )
                var lastCode = 0
                for (u in urls) {
                    val part = File(dir, "card_${hash}.part")
                    val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8_000
                        readTimeout = 30_000
                        setRequestProperty("Authorization", "Bearer $tok")
                    }
                    try {
                        lastCode = conn.responseCode
                        if (lastCode in 200..299) {
                            conn.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
                            if (!part.renameTo(out)) {
                                part.copyTo(out, overwrite = true)
                                part.delete()
                            }
                            return@runCatching out
                        }
                    } finally {
                        conn.disconnect()
                        if (part.exists()) runCatching { part.delete() }
                    }
                }
                throw HubGatewayClient.HttpStatusException(lastCode, "截图加载失败 HTTP $lastCode")
            }
        }
    }

    suspend fun fetchVaultRequestCanSave(requestId: String): Result<Boolean> =
        httpJson("GET", "/app/piweb/api/manage/vault/request?id=${enc(requestId)}").mapCatching { raw ->
            JSONObject(raw).optBoolean("can_save", false)
        }

    suspend fun fulfillVaultRequest(
        requestId: String,
        fields: Map<String, String>,
        save: Boolean,
        label: String,
        owner: String,
    ): Result<VaultFulfillResult> {
        val fObj = JSONObject()
        fields.forEach { (k, v) -> fObj.put(k, v) }
        val body = JSONObject()
            .put("id", requestId)
            .put("fields", fObj)
            .put("save", save)
            .put("label", label)
            .put("owner", owner.ifBlank { "self" })
        return httpJson("POST", "/app/piweb/api/manage/vault/request", body, readTimeoutMs = 30_000).mapCatching { raw ->
            val obj = JSONObject(raw)
            VaultFulfillResult(
                label = obj.optString("label", label).ifBlank { label },
                tail = obj.optString("tail", "").takeIf { it.isNotBlank() && it != "null" },
                saved = obj.optBoolean("saved", false),
            )
        }
    }

    suspend fun fetchGeminiLedger(agentId: String = "primary"): Result<List<GeminiAccountLedger>> =
        httpJson("GET", "/app/piweb/api/manage/gemini?agent=${enc(agentId)}").mapCatching { raw ->
            val arr = JSONObject(raw).optJSONArray("accounts") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val acc = a.optString("account", "").trim()
                    if (acc.isEmpty()) continue
                    val l = a.optJSONObject("ledger")
                    add(
                        GeminiAccountLedger(
                            account = acc,
                            credit = l?.optString("credit", "").orEmpty().takeIf { it != "null" }.orEmpty(),
                            balance = l?.optString("balance", "").orEmpty().takeIf { it != "null" }.orEmpty(),
                            expires = l?.optString("expires", "").orEmpty().takeIf { it != "null" }.orEmpty(),
                            source = l?.optString("source", "").orEmpty().takeIf { it != "null" }.orEmpty(),
                            note = l?.optString("note", "").orEmpty().takeIf { it != "null" }.orEmpty(),
                            updatedAt = l?.optString("at", "").orEmpty().takeIf { it != "null" }.orEmpty(),
                        ),
                    )
                }
            }
        }

    /**
     * Long-lived SSE event loop with automatic reconnect & Last-Event-ID / `since` resumption.
     * Cancel the calling coroutine to stop streaming.
     */
    suspend fun streamEvents(
        agentId: String,
        initialSince: Long = 0L,
        onLinkState: (ChatLinkState, String?) -> Unit,
        onEvent: (JSONObject) -> Unit,
    ) = withContext(Dispatchers.IO) {
        var lastId = initialSince
        var backoffMs = 1_000L
        var forceProbeNext = false
        while (currentCoroutineContext().isActive) {
            val b = base(forceProbe = forceProbeNext)
            val tok = prefs.ownerToken
            if (b.isBlank() || tok.isBlank()) {
                onLinkState(ChatLinkState.DOWN, "未配置中枢")
                forceProbeNext = true
                delay(5_000L)
                continue
            }
            onLinkState(if (lastId > 0L) ChatLinkState.RETRYING else ChatLinkState.CONNECTING, null)
            var conn: HttpURLConnection? = null
            var reachedLive = false
            try {
                conn = (URL("$b/app/piweb/api/chat/events?agent=${enc(agentId)}&since=$lastId").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 45_000 // Expects 15s ping; reconnects if silent >45s
                    setRequestProperty("Authorization", "Bearer $tok")
                    setRequestProperty("Accept", "text/event-stream")
                    setRequestProperty("Cache-Control", "no-cache")
                    if (lastId > 0L) setRequestProperty("Last-Event-ID", lastId.toString())
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    onLinkState(ChatLinkState.DOWN, "网关 HTTP $code")
                    if (code !in 400..499) forceProbeNext = true
                } else {
                    reachedLive = true
                    forceProbeNext = false
                    onLinkState(ChatLinkState.LIVE, null)
                    backoffMs = 1_000L
                    BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                        var eventName = ""
                        val dataBuf = StringBuilder()
                        while (currentCoroutineContext().isActive) {
                            val line = reader.readLine() ?: break
                            when {
                                line.startsWith("id:") -> {
                                    line.removePrefix("id:").trim().toLongOrNull()?.let { lastId = it }
                                }
                                line.startsWith("event:") -> {
                                    eventName = line.removePrefix("event:").trim()
                                }
                                line.startsWith("data:") -> {
                                    if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                    dataBuf.append(line.removePrefix("data:").trimStart())
                                }
                                line.isEmpty() -> {
                                    if (eventName != "ping" && dataBuf.isNotEmpty()) {
                                        val json = runCatching { JSONObject(dataBuf.toString()) }.getOrNull()
                                        if (json != null) {
                                            val eid = json.optLong("id", -1L)
                                            val evType = json.optString("type")
                                            when {
                                                evType == "reset" -> lastId = if (eid > 0L) eid else 0L
                                                evType == "hello" -> if (eid > 0L && lastId == 0L) lastId = eid
                                                eid > 0L -> lastId = eid
                                            }
                                            onEvent(json)
                                        }
                                    }
                                    eventName = ""
                                    dataBuf.setLength(0)
                                }
                            }
                        }
                    }
                    // Stream ended unexpectedly; re-probe gateway on reconnect in case network roamed (Wi-Fi <-> 5G)
                    forceProbeNext = true
                }
            } catch (e: Exception) {
                forceProbeNext = true
                if (currentCoroutineContext().isActive) {
                    onLinkState(ChatLinkState.RETRYING, e.message)
                }
            } finally {
                runCatching { conn?.disconnect() }
            }
            if (currentCoroutineContext().isActive) {
                // Fast failover when first attempt failed (likely stale LAN cache after roaming to 5G)
                val waitMs = if (!reachedLive && backoffMs == 1_000L) 350L else backoffMs
                delay(waitMs)
                backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
            }
        }
    }
}
