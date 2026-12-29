package com.jason.homehub.data

import android.content.Context
import android.webkit.CookieManager
import com.jason.homehub.notify.AgentLiveCardsSnapshot
import com.jason.homehub.notify.AgentLiveStateBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Unified single-token client for Zhongshu NAS Gateway (:8780).
 *
 * - Automatically prefers LAN URL (1.5s fast probe) and transparently fails over to Tailscale URL when away.
 * - Uses one WorkBench Owner Token (`Authorization: Bearer`) for all native JSON APIs.
 * - Exchanges the token once at `POST /_hub/auth` for an HttpOnly `zhongshu_sid` cookie synced into
 *   WebView's CookieManager so all 5 internal panels open with zero login prompts.
 */
class HubGatewayClient(private val context: Context, private val prefs: HubPrefs) {

    @Volatile
    private var lastProbeAt: Long = 0L

    private fun candidateBases(): List<String> = listOf(prefs.lanUrl, prefs.tailscaleUrl)
        .map { it.trim().trimEnd('/') }
        .filter { it.startsWith("http://") || it.startsWith("https://") }
        .distinct()

    private fun probeHealth(base: String, timeoutMs: Int): Boolean = runCatching {
        val conn = (URL("$base/_hub/health").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
        }
        try {
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    suspend fun resolveBaseUrl(forceProbe: Boolean = false): String = withContext(Dispatchers.IO) {
        val candidates = candidateBases()
        if (candidates.isEmpty()) return@withContext ""
        val now = System.currentTimeMillis()
        val cached = prefs.activeBaseUrl
        if (!forceProbe && cached in candidates && (now - lastProbeAt) < 45_000L) {
            return@withContext cached
        }
        for ((idx, base) in candidates.withIndex()) {
            val timeout = if (idx == 0 && candidates.size > 1) 1500 else 4500
            if (probeHealth(base, timeout)) {
                prefs.activeBaseUrl = base
                lastProbeAt = now
                return@withContext base
            }
        }
        candidates.first()
    }

    fun syncSessionCookieToWebView(baseUrl: String = prefs.activeBaseUrl, cookie: String = prefs.sessionCookie) {
        if (cookie.isBlank() || baseUrl.isBlank()) return
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            val secureAttr = if (baseUrl.trim().startsWith("https://", ignoreCase = true)) "; Secure" else ""
            cm.setCookie(baseUrl, "$cookie; Path=/; HttpOnly; SameSite=Lax$secureAttr")
            cm.flush()
        }
    }

    suspend fun authenticateWebSession(forceBase: String? = null, forceToken: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            val base = (forceBase ?: resolveBaseUrl()).trim().trimEnd('/')
            val tok = (forceToken ?: prefs.ownerToken).trim()
            if (base.isBlank()) return@withContext Result.failure(IllegalStateException("请先配置中枢网关地址"))
            if (tok.isBlank()) return@withContext Result.failure(IllegalStateException("请先填写管理员令牌"))
            requestRaw("POST", "$base/_hub/auth", tok, JSONObject().put("token", tok), 8000, 10000).mapCatching { raw ->
                val obj = JSONObject(raw)
                val cookie = obj.optString("cookie", "").trim()
                if (cookie.isNotBlank()) {
                    prefs.sessionCookie = cookie
                    syncSessionCookieToWebView(base, cookie)
                }
                base
            }
        }

    suspend fun fetchQrLoginInfo(code: String): Result<QrChallengeInfo> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢网关与管理员令牌"))
        }
        val safeCode = HubDeepLink.sanitizeQrCode(code)
            ?: return@withContext Result.failure(IllegalArgumentException("无效的二维码授权码"))
        val enc = java.net.URLEncoder.encode(safeCode, "UTF-8")
        requestWithFailover("GET", "/_hub/qr/info?code=$enc", null, readTimeoutMs = 10_000).mapCatching { raw ->
            QrChallengeInfo.fromJson(raw, fallbackCode = safeCode)
                ?: error("二维码信息解析失败")
        }
    }

    suspend fun confirmQrLogin(code: String, approve: Boolean): Result<QrConfirmResult> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢网关与管理员令牌"))
        }
        val safeCode = HubDeepLink.sanitizeQrCode(code)
            ?: return@withContext Result.failure(IllegalArgumentException("无效的二维码授权码"))
        val payload = JSONObject()
            .put("code", safeCode)
            .put("approve", approve)
        requestWithFailover("POST", "/_hub/qr/confirm", payload, readTimeoutMs = 10_000).mapCatching { raw ->
            QrConfirmResult.fromJson(raw)
                ?: error("授权结果解析失败")
        }
    }

    suspend fun testConnection(lanUrl: String, tsUrl: String, ownerToken: String): Result<Pair<String, HubSnapshot>> =
        withContext(Dispatchers.IO) {
            val bases = listOf(HubPrefs.normalizeUrl(lanUrl), HubPrefs.normalizeUrl(tsUrl))
                .filter { it.startsWith("http://") || it.startsWith("https://") }
                .distinct()
            val tok = ownerToken.trim()
            if (bases.isEmpty()) return@withContext Result.failure(IllegalArgumentException("请填写局域网或 Tailscale 网关地址"))
            if (tok.isEmpty()) return@withContext Result.failure(IllegalArgumentException("请填写管理员令牌"))

            var lastErr: Throwable = IllegalStateException("无法连接中枢网关")
            for (base in bases) {
                val authRes = requestRaw("POST", "$base/_hub/auth", tok, JSONObject().put("token", tok), 3000, 6000)
                if (authRes.isSuccess) {
                    val cookie = runCatching { JSONObject(authRes.getOrThrow()).optString("cookie", "") }.getOrDefault("")
                    val hubRes = requestRaw("GET", "$base/app/workbench/api/mobile/hub", tok, null, 4000, 10000)
                    if (hubRes.isSuccess) {
                        val raw = hubRes.getOrThrow()
                        val snap = HubSnapshot.fromJson(raw)
                        if (snap != null) {
                            if (cookie.isNotBlank()) {
                                prefs.sessionCookie = cookie
                                syncSessionCookieToWebView(base, cookie)
                            }
                            prefs.activeBaseUrl = base
                            prefs.saveCachedHubJson(raw)
                            lastProbeAt = System.currentTimeMillis()
                            return@withContext Result.success(base to snap)
                        }
                    } else {
                        lastErr = hubRes.exceptionOrNull() ?: lastErr
                    }
                } else {
                    lastErr = authRes.exceptionOrNull() ?: lastErr
                }
            }
            Result.failure(lastErr)
        }

    suspend fun fetchHub(): Result<HubSnapshot> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢网关与管理员令牌"))
        }
        val base = resolveBaseUrl()
        val res = requestWithFailover("GET", "/app/workbench/api/mobile/hub", null)
        res.mapCatching { raw ->
            val snap = HubSnapshot.fromJson(raw) ?: error("返回数据解析失败")
            prefs.saveCachedHubJson(raw)
            snap
        }
    }

    suspend fun quickAdd(
        title: String,
        focusNow: Boolean = false,
        priority: Int = 2,
        nextAction: String = "",
    ): Result<HubSnapshot> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val payload = JSONObject().apply {
            put("title", title.trim())
            put("priority", priority.coerceIn(0, 4))
            put("focus_now", focusNow)
            put("state", "READY")
            put("next_action", nextAction.trim())
            put("idempotency_key", "hub-add-${UUID.randomUUID()}")
        }
        requestWithFailover("POST", "/app/workbench/api/mobile/quick_add", payload).mapCatching { raw ->
            val snap = HubSnapshot.fromJson(raw) ?: error("创建后解析失败")
            prefs.saveCachedHubJson(raw)
            snap
        }
    }

    suspend fun performAction(
        action: String,
        taskId: String = "",
        wakeId: String = "",
        deliverableId: String = "",
        targetTaskId: String = "",
        approvalId: String = "",
        humanActionId: String = "",
        reportId: String = "",
        deliverableIds: List<String> = emptyList(),
        bulkMode: String = "",
        approve: Boolean? = null,
        answer: String = "",
        reason: String = "",
    ): Result<Pair<String, HubSnapshot>> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val payload = JSONObject().apply {
            put("action", action)
            if (taskId.isNotBlank()) put("task_id", taskId)
            if (wakeId.isNotBlank()) put("wake_id", wakeId)
            if (deliverableId.isNotBlank()) put("deliverable_id", deliverableId)
            if (targetTaskId.isNotBlank()) put("target_task_id", targetTaskId)
            if (approvalId.isNotBlank()) put("approval_id", approvalId)
            if (humanActionId.isNotBlank()) put("human_action_id", humanActionId)
            if (reportId.isNotBlank()) put("report_id", reportId)
            if (deliverableIds.isNotEmpty()) put("deliverable_ids", JSONArray(deliverableIds))
            if (bulkMode.isNotBlank()) put("bulk_mode", bulkMode)
            if (approve != null) put("approve", approve)
            if (answer.isNotBlank()) put("answer", answer)
            if (reason.isNotBlank()) put("reason", reason)
            put("idempotency_key", "hub-act-${UUID.randomUUID()}")
        }
        val readTimeout = if (action == "bulk_deliverables" || action == "apply_triage_batch") 30_000 else 15_000
        requestWithFailover("POST", "/app/workbench/api/mobile/action", payload, readTimeoutMs = readTimeout).mapCatching { raw ->
            val msg = runCatching { JSONObject(raw).optString("message", "") }.getOrDefault("")
            val snap = HubSnapshot.fromJson(raw) ?: error("操作后解析失败")
            prefs.saveCachedHubJson(raw)
            msg to snap
        }
    }

    suspend fun fetchAgentOverview(agentId: String = "primary"): Result<AgentOverview> = withContext(Dispatchers.IO) {
        coroutineScope {
            if (!prefs.hasCredentials()) {
                return@coroutineScope Result.failure(IllegalStateException("请先配置中枢连接"))
            }
            val cleanAgent = agentId.trim().ifBlank { "primary" }
            val q = "?agent=$cleanAgent"

            suspend fun getJson(subPath: String): JSONObject? {
                return requestWithFailover("GET", "/app/piweb$subPath", null, readTimeoutMs = 12_000).getOrNull()?.let {
                    runCatching { JSONObject(it) }.getOrNull()
                }
            }

            val agentsDef = async { getJson("/api/agents") }
            val usageDef = async { getJson("/api/manage/usage$q") }
            val diagDef = async { getJson("/api/manage/diagnostics$q") }
            val netDef = async { getJson("/api/manage/network") }
            val sbDef = async { if (cleanAgent == "primary") getJson("/api/manage/statebar$q") else null }
            val mountsDef = async { getJson("/api/manage/mounts$q") }

            val agentsJson = agentsDef.await()
                ?: return@coroutineScope Result.failure(IllegalStateException("暂时无法读取控制台数据"))

            val agents = parseAgents(agentsJson)
            val (todayUsage, weekUsage) = parseUsage(usageDef.await())
            val (diagGroups, diagTotal) = parseDiagnostics(diagDef.await())
            val netInfo = parseNetwork(netDef.await())
            val (sbText, sbAt) = parseStatebar(sbDef.await())
            val obs = parseObservability(mountsDef.await())

            val overview = AgentOverview(
                agentId = cleanAgent,
                agents = agents,
                todayUsage = todayUsage,
                weekUsage = weekUsage,
                diagGroups = diagGroups,
                diagTotalCount = diagTotal,
                network = netInfo,
                statebarText = sbText,
                statebarAt = sbAt,
                observability = obs,
            )
            val primary = overview.primaryAgent
            if (cleanAgent == primary?.id || cleanAgent == "primary") {
                prefs.cachedAgentLive = primary?.live == true
                prefs.cachedAgentName = primary?.name ?: "Agent"
                prefs.cachedAgentCalls = todayUsage.calls
                prefs.cachedAgentErrors = diagTotal
            }
            if (netInfo.mode.isNotBlank()) prefs.cachedProxyMode = netInfo.mode
            Result.success(overview)
        }
    }

    suspend fun fetchArchitecture(): Result<ArchitectureSnapshot> = withContext(Dispatchers.IO) {
        coroutineScope {
            if (!prefs.hasCredentials()) {
                return@coroutineScope Result.failure(IllegalStateException("请先配置中枢连接"))
            }
            val archDef = async { requestWithFailover("GET", "/app/workbench/api/mobile/architecture", null) }
            val sysDef = async { requestWithFailover("GET", "/_hub/system", null) }
            val specDef = async { requestWithFailover("GET", "/app/piweb/api/manage/specialists", null) }
            val archRes = archDef.await()
            val sysRes = sysDef.await()
            val specRes = specDef.await()
            if (archRes.isFailure && sysRes.isFailure) {
                val ex = archRes.exceptionOrNull() ?: sysRes.exceptionOrNull()
                val msg = ex?.message?.takeIf { it.isNotBlank() } ?: ex?.javaClass?.simpleName ?: "架构状态获取失败"
                return@coroutineScope Result.failure(IllegalStateException(msg))
            }
            Result.success(ArchitectureSnapshot.fromJson(archRes.getOrNull(), sysRes.getOrNull(), specRes.getOrNull()))
        }
    }

    suspend fun stopActiveErrand(errandId: String, agentId: String = "primary"): Result<String> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val cleanId = errandId.trim()
        val cardId = if (cleanId.startsWith("errand:")) cleanId else "errand:$cleanId"
        val body = JSONObject().put("cardId", cardId).put("action", "stop")
        requestWithFailover("POST", "/app/piweb/api/chat/card-action?agent=${agentId.trim().ifBlank { "primary" }}", body)
            .map { "已发送停止差事指令" }
    }

    /**
     * Opens a short-lived SSE read against `/app/piweb/api/chat/events` just long enough to parse
     * the initial `hello` snapshot (pending interactive cards + running/queued/errand status),
     * then closes immediately. Used by background workers and foreground refreshes outside ChatScreen.
     */
    suspend fun fetchLiveChatHello(agentId: String = "primary"): Result<AgentLiveCardsSnapshot> =
        withContext(Dispatchers.IO) {
            if (!prefs.hasCredentials()) {
                return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
            }
            val tok = prefs.ownerToken
            val cleanAgent = agentId.trim().ifBlank { "primary" }
            val encAgent = java.net.URLEncoder.encode(cleanAgent, "UTF-8")
            runWithBaseFailover { base ->
                runCatching {
                    val conn = (URL("$base/app/piweb/api/chat/events?agent=$encAgent&since=0").openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 5_000
                        readTimeout = 6_000
                        setRequestProperty("Authorization", "Bearer $tok")
                        setRequestProperty("Accept", "text/event-stream")
                        setRequestProperty("Cache-Control", "no-cache")
                    }
                    try {
                        val code = conn.responseCode
                        if (code !in 200..299) throw HttpStatusException(code, "HTTP $code")
                        val dataBuf = StringBuilder()
                        var parsed: AgentLiveCardsSnapshot? = null
                        BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                            var linesRead = 0
                            while (linesRead < 120) {
                                val line = reader.readLine() ?: break
                                linesRead += 1
                                when {
                                    line.startsWith("data:") -> {
                                        if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                        dataBuf.append(line.removePrefix("data:").trimStart())
                                    }
                                    line.isEmpty() -> {
                                        if (dataBuf.isNotEmpty()) {
                                            val ev = runCatching { JSONObject(dataBuf.toString()) }.getOrNull()
                                            dataBuf.setLength(0)
                                            if (ev != null && ev.optString("type") == "hello") {
                                                val cardsArr = ev.optJSONArray("cards")
                                                val cards = buildList {
                                                    if (cardsArr != null) {
                                                        for (i in 0 until cardsArr.length()) {
                                                            ChatCard.fromJson(cardsArr.optJSONObject(i))?.let { add(it) }
                                                        }
                                                    }
                                                }
                                                parsed = AgentLiveCardsSnapshot(
                                                    agentId = cleanAgent,
                                                    cards = cards,
                                                    running = ev.optBoolean("running", false),
                                                    queued = ev.optInt("queued", 0),
                                                errandActive = ev.has("errand") && !ev.isNull("errand"),
                                                fetchedAtMs = System.currentTimeMillis(),
                                            )
                                            break
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val snap = parsed ?: error("未收到实时会话快照")
                    if (cleanAgent == "primary") {
                        AgentLiveStateBus.publish(snap)
                    }
                    snap
                } finally {
                    runCatching { conn.disconnect() }
                }
            }
            }
        }

    private fun parseObservability(obj: JSONObject?): ObservabilitySnapshot? {
        if (obj == null) return null
        val services = obj.optJSONObject("services")
        val sbData = services?.optJSONObject("statebar")?.optJSONObject("data")
        val statesArr = sbData?.optJSONArray("states")
        val activeStates = buildList {
            if (statesArr != null) {
                for (i in 0 until statesArr.length()) {
                    val s = statesArr.optJSONObject(i) ?: continue
                    val st = s.optString("status", "")
                    if (st == "active" || st == "planned" || st == "tentative") {
                        add(
                            StatebarEntry(
                                category = s.optString("category", ""),
                                key = s.optString("key", ""),
                                value = s.optString("value", ""),
                                status = st,
                            ),
                        )
                    }
                    if (size >= 6) break
                }
            }
        }
        val sbEvents = sbData?.optJSONObject("totals")?.optInt("events", 0) ?: 0

        val nuData = services?.optJSONObject("nutrition")?.optJSONObject("data")
        val firstDay = nuData?.optJSONArray("days")?.optJSONObject(0)
        val nuDay = if (firstDay != null) {
            NutritionDaySummary(
                date = firstDay.optString("date", ""),
                intakeKcal = firstDay.optInt("intake_kcal", 0),
                targetTdee = firstDay.optInt("target_tdee", 0),
                weightKg = firstDay.optDouble("scale_weight_kg", 0.0),
                sleepHours = firstDay.optDouble("sleep_hours", 0.0),
                steps = firstDay.optInt("steps", 0),
            )
        } else null

        val memArr = services?.optJSONObject("memory")?.optJSONArray("data")
        var memTotal = 0
        if (memArr != null) {
            for (i in 0 until memArr.length()) {
                val item = memArr.optJSONObject(i) ?: continue
                memTotal += item.optJSONArray("entries")?.length() ?: item.optInt("count", 0)
            }
        }
        val manifest = obj.optJSONObject("manifest")
        val toolsArr = manifest?.optJSONArray("tools")
        var toolsN = 0
        if (toolsArr != null) {
            for (i in 0 until toolsArr.length()) {
                if (toolsArr.optJSONObject(i)?.optBoolean("active", true) == true) toolsN += 1
            }
        }
        val skillsN = manifest?.optJSONObject("skills")?.optJSONArray("mounted")?.length()
            ?: manifest?.optJSONArray("skills")?.length()
            ?: 0
        val modelObj = manifest?.optJSONObject("model")
        val activeModel = listOf(modelObj?.optString("provider", ""), modelObj?.optString("id", ""))
            .filter { !it.isNullOrBlank() }
            .joinToString("/")

        return ObservabilitySnapshot(
            activeStates = activeStates,
            statebarTotalEvents = sbEvents,
            todayNutrition = nuDay,
            memoryTotal = memTotal,
            toolsCount = toolsN,
            skillsCount = skillsN,
            activeModel = activeModel,
        )
    }

    suspend fun switchProxyMode(nextMode: String): Result<String> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val body = JSONObject().put("action", "mode").put("mode", nextMode)
        requestWithFailover("POST", "/app/piweb/api/manage/network", body).map {
            prefs.cachedProxyMode = nextMode
            nextMode
        }
    }

    suspend fun fetchProxyNetwork(): Result<ProxyNetworkSnapshot> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        requestWithFailover("GET", "/app/piweb/api/manage/network", null, readTimeoutMs = 15_000).mapCatching { raw ->
            val snap = ProxyNetworkSnapshot.fromJson(raw) ?: error("代理状态数据解析失败")
            prefs.saveCachedProxyNetworkJson(raw, snap)
            prefs.cachedXfoldStatusNote = ""
            snap
        }
    }

    suspend fun selectProxyGroup(group: String, member: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val body = JSONObject()
            .put("action", "select")
            .put("group", group)
            .put("name", member)
        requestWithFailover("POST", "/app/piweb/api/manage/network", body).map {
            if (group == XFoldExitOption.XFOLD_GROUP_NAME) {
                prefs.cachedXfoldExit = member
                prefs.cachedXfoldStatusNote = ""
            }
        }
    }

    suspend fun testProxyGroupDelay(group: String): Result<Map<String, Int>> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val body = JSONObject()
            .put("action", "groupDelay")
            .put("group", group)
        requestWithFailover("POST", "/app/piweb/api/manage/network", body, readTimeoutMs = 18_000).mapCatching { raw ->
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optInt(k, -1)
                    if (v > 0) put(k, v)
                }
            }
        }
    }

    suspend fun testProxyNodeDelay(nodeName: String): Result<Int> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val body = JSONObject()
            .put("action", "delay")
            .put("name", nodeName)
        requestWithFailover("POST", "/app/piweb/api/manage/network", body, readTimeoutMs = 12_000).mapCatching { raw ->
            val obj = JSONObject(raw)
            val delay = obj.optInt("delay", -1)
            if (delay <= 0) error("节点超时或不可达")
            delay
        }
    }

    suspend fun fuseProxy(group: String, target: String = "DIRECT"): Result<Unit> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val body = JSONObject()
            .put("action", "fuse")
            .put("group", group)
            .put("target", target)
        requestWithFailover("POST", "/app/piweb/api/manage/network", body).map { }
    }

    suspend fun unfuseProxy(): Result<Unit> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val body = JSONObject().put("action", "unfuse")
        requestWithFailover("POST", "/app/piweb/api/manage/network", body).map { }
    }

    suspend fun closeProxyConnection(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val body = JSONObject()
            .put("action", "close")
            .put("id", id)
        requestWithFailover("POST", "/app/piweb/api/manage/network", body).map { }
    }

    /**
     * Best-effort closes active Mihomo connections belonging to the given device selector group
     * so an exit switch takes effect immediately instead of sticking to old long-lived sockets.
     */
    suspend fun closeProxyConnectionsForDevice(groupName: String, snapshot: ProxyNetworkSnapshot? = null): Int =
        withContext(Dispatchers.IO) {
            if (!prefs.hasCredentials()) return@withContext 0
            val snap = snapshot ?: fetchProxyNetwork().getOrNull() ?: return@withContext 0
            val targetIp = snap.deviceIpFor(groupName).trim()
            if (targetIp.isEmpty()) return@withContext 0
            val matching = snap.connections.recent
                .filter { it.source.trim() == targetIp && it.id.isNotBlank() }
                .map { it.id }
                .distinct()
            if (matching.isEmpty()) return@withContext 0
            var closed = 0
            for (cid in matching) {
                if (closeProxyConnection(cid).isSuccess) closed += 1
            }
            closed
        }

    suspend fun fetchHealthExport(
        sinceMs: Long = 0L,
        sleepSinceMs: Long? = null,
        hrvSinceMs: Long? = null,
        limit: Int = 1440,
        includeDiet: Boolean = true,
    ): Result<HealthExportPayload> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        val clampedLimit = limit.coerceIn(1, 2880)
        val params = buildList {
            add("since_ms=${sinceMs.coerceAtLeast(0L)}")
            if (sleepSinceMs != null) add("sleep_since_ms=${sleepSinceMs.coerceAtLeast(0L)}")
            if (hrvSinceMs != null) add("hrv_since_ms=${hrvSinceMs.coerceAtLeast(0L)}")
            add("limit=$clampedLimit")
            add("include_diet=${if (includeDiet) 1 else 0}")
        }.joinToString("&")
        requestWithFailover("GET", "/_miband/api/mobile/health/export?$params", null).mapCatching { raw ->
            val parsed = HealthExportPayload.fromJson(raw) ?: error("手环健康数据解析失败")
            if (!parsed.ok) error("手环健康接口返回异常")
            parsed
        }
    }

    suspend fun proxyBandRpk(
        packageId: String,
        payloadText: String,
        eventId: String = "",
    ): Result<BandRpkProxyResult> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        val cleanPkg = packageId.trim()
        val (normalizedPayload, resolvedEventId) = BandOfflineRpkQueue.prepareMutationPayload(
            packageId = cleanPkg,
            payloadText = payloadText,
            explicitEventId = eventId,
        )
        val parsedObj = runCatching { JSONObject(normalizedPayload) }.getOrNull()
        val payloadVal: Any = parsedObj ?: normalizedPayload
        val body = JSONObject()
            .put("packageId", cleanPkg)
            .put("payload", payloadVal)
        if (resolvedEventId.isNotEmpty()) {
            body.put("eventId", resolvedEventId)
        }
        requestWithFailover("POST", "/_miband/api/mobile/band/rpk", body).mapCatching { raw ->
            val parsed = BandRpkProxyResult.fromJson(raw) ?: error("RPK 代理返回解析失败")
            if (!parsed.ok) error("RPK 代理接口返回异常")
            parsed
        }
    }

    suspend fun uploadBandRawBins(
        files: List<Pair<ByteArray, ByteArray>>,
    ): Result<BandRawBinUploadResult> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        val body = BandRawBinUploadResult.buildRequestBody(files)
        requestWithFailover("POST", "/_miband/api/mobile/band/raw-bin", body, readTimeoutMs = 25_000).mapCatching { raw ->
            val parsed = BandRawBinUploadResult.fromJson(raw) ?: error("raw-bin 返回解析失败")
            if (!parsed.ok) error("raw-bin 接口返回异常")
            parsed
        }
    }

    suspend fun sendBandHeartbeat(
        host: String,
        appVersion: String,
        connected: Boolean,
        battery: Int?,
        mac: String,
        notifForwardedCount: Int? = null,
        notifSuppressedCount: Int? = null,
    ): Result<BandHeartbeatResult> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        val body = JSONObject().apply {
            put("host", host.take(48))
            put("appVersion", appVersion.take(24))
            put("connected", connected)
            if (battery != null && battery in 0..100) put("battery", battery) else put("battery", JSONObject.NULL)
            put("mac", mac.take(24))
            if (notifForwardedCount != null && notifForwardedCount >= 0) put("notifCount", notifForwardedCount)
            if (notifSuppressedCount != null && notifSuppressedCount >= 0) put("notifSuppressed", notifSuppressedCount)
        }
        requestWithFailover("POST", "/_miband/api/mobile/band/heartbeat", body).mapCatching { raw ->
            val parsed = BandHeartbeatResult.fromJson(raw) ?: error("心跳返回解析失败")
            if (!parsed.ok) error("手环心跳接口返回异常")
            parsed
        }
    }

    suspend fun fetchBandArtifactBytes(filename: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        val safeName = android.net.Uri.encode(filename.trim())
        requestWithFailover("GET", "/_miband/api/mobile/band/artifact/$safeName", null, readTimeoutMs = 25_000).mapCatching { raw ->
            val root = JSONObject(raw)
            if (!root.optBoolean("ok", false)) error(root.optString("error", "拉取手环产物失败"))
            val b64 = root.optString("dataB64", "").trim()
            if (b64.isEmpty()) error("手环产物内容为空")
            java.util.Base64.getDecoder().decode(b64)
        }
    }

    suspend fun reportBandCommandResult(
        id: String,
        type: String,
        ok: Boolean,
        replyB64: String? = null,
        detail: String = "",
        error: String = "",
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        val body = JSONObject().apply {
            put("id", id)
            put("type", type)
            put("ok", ok)
            if (!replyB64.isNullOrBlank()) put("replyB64", replyB64)
            if (detail.isNotBlank()) put("detail", detail)
            if (error.isNotBlank()) put("error", error)
        }
        requestWithFailover("POST", "/_miband/api/mobile/band/cmd-result", body).map { Unit }
    }

    suspend fun uploadTimelineEvents(eventsPayload: JSONObject): Result<Int> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        requestWithFailover("POST", "/_miband/api/mobile/timeline/events", eventsPayload).mapCatching { raw ->
            val root = JSONObject(raw)
            if (!root.optBoolean("ok", false)) error(root.optString("error", "上传时间轴事件失败"))
            root.optInt("accepted", 0)
        }
    }

    suspend fun fetchDayTimeline(dateStr: String = ""): Result<String> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        val path = if (dateStr.isBlank()) {
            "/_miband/api/mobile/timeline/day"
        } else {
            "/_miband/api/mobile/timeline/day?date=${android.net.Uri.encode(dateStr.trim())}"
        }
        requestWithFailover("GET", path, null).onSuccess { raw ->
            runCatching {
                val root = JSONObject(raw)
                if (root.optBoolean("ok", false)) {
                    prefs.cachedTimelineJson = raw
                }
            }
        }
    }

    suspend fun logWaterDrink(delta: Int = 1): Result<Unit> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        val payload = JSONObject().apply {
            put("cmd", "log_water")
            put("delta", delta)
        }
        proxyBandRpk("com.jason.healthband", payload.toString()).map { Unit }
    }

    suspend fun uploadSportTrack(
        filename: String,
        rawBytes: ByteArray,
        title: String = "",
        forceFootball: Boolean = false,
    ): Result<SportTrackUploadResult> = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        }
        if (rawBytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("运动文件为空"))
        }
        val body = JSONObject().apply {
            put("filename", filename.trim().ifBlank { "track.fit" })
            if (title.isNotBlank()) put("title", title.trim())
            put("forceFootball", forceFootball)
            put("dataB64", java.util.Base64.getEncoder().encodeToString(rawBytes))
        }
        requestWithFailover(
            method = "POST",
            path = "/_miband/api/mobile/sports/upload-track",
            body = body,
            readTimeoutMs = 35_000,
        ).mapCatching { raw ->
            val parsed = SportTrackUploadResult.fromJson(raw)
                ?: error("专业运动回执解析失败")
            if (!parsed.ok) {
                error(parsed.error.ifBlank { "上传专业运动轨迹失败" })
            }
            parsed
        }
    }

    internal class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

    internal suspend fun <T> runWithBaseFailover(
        forceProbeFirst: Boolean = false,
        block: suspend (base: String) -> Result<T>,
    ): Result<T> = withContext(Dispatchers.IO) {
        val primary = resolveBaseUrl(forceProbe = forceProbeFirst).trim().trimEnd('/')
        if (primary.isBlank()) return@withContext Result.failure(IllegalStateException("请先配置中枢连接"))
        val first = block(primary)
        if (first.isSuccess) return@withContext first
        val err = first.exceptionOrNull()
        // Definitive 4xx responses mean the gateway & backend were reached; never retry business/auth errors on alt URL.
        if (err is HttpStatusException && err.code in 400..499) return@withContext first
        val alt = candidateBases().firstOrNull { it != primary } ?: return@withContext first
        val retry = block(alt)
        if (retry.isSuccess) {
            prefs.activeBaseUrl = alt
            lastProbeAt = System.currentTimeMillis()
        }
        retry
    }

    private suspend fun requestWithFailover(
        method: String,
        path: String,
        body: JSONObject?,
        readTimeoutMs: Int = 15_000,
    ): Result<String> {
        val tok = prefs.ownerToken
        return runWithBaseFailover { base ->
            requestRaw(method, "$base$path", tok, body, 6000, readTimeoutMs)
        }
    }

    private fun requestRaw(
        method: String,
        fullUrl: String,
        token: String,
        body: JSONObject?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Result<String> = runCatching {
        val conn = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = if (stream != null) BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() } else ""
            if (code !in 200..299) {
                val msg = runCatching {
                    val j = JSONObject(text)
                    j.optString("message").ifBlank { j.optString("error").ifBlank { j.optString("code") } }
                }.getOrDefault("")
                when (code) {
                    401, 403 -> throw HttpStatusException(code, "令牌无效或当前网络不在白名单（HTTP $code）")
                    else -> throw HttpStatusException(code, msg.ifBlank { "请求失败（HTTP $code）" })
                }
            }
            text
        } finally {
            conn.disconnect()
        }
    }

    private fun parseAgents(obj: JSONObject): List<AgentInfo> {
        val arr = obj.optJSONArray("agents") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                add(AgentInfo(it.optString("id", ""), it.optString("name", it.optString("id", "Agent")), it.optBoolean("live", false)))
            }
        }
    }

    private fun parseUsage(obj: JSONObject?): Pair<UsageTotals, UsageTotals> {
        val totals = obj?.optJSONObject("report")?.optJSONObject("totals")
        fun one(t: JSONObject?) = if (t == null) UsageTotals() else UsageTotals(
            calls = t.optInt("calls", 0),
            inputTokens = t.optLong("input", 0L),
            outputTokens = t.optLong("output", 0L),
            cacheReadTokens = t.optLong("cacheRead", 0L),
            cost = t.optDouble("cost", 0.0),
        )
        return one(totals?.optJSONObject("today")) to one(totals?.optJSONObject("week"))
    }

    private fun parseDiagnostics(obj: JSONObject?): Pair<List<DiagGroup>, Int> {
        val arr = obj?.optJSONArray("groups") ?: return emptyList<DiagGroup>() to 0
        // Match home-console DiagnosticsPanel default: only keep errors seen within the last 3 days (72h)
        val recentCutoff = System.currentTimeMillis() - 3L * 24L * 3600L * 1000L
        var total = 0
        val list = buildList {
            for (i in 0 until arr.length()) {
                val g = arr.optJSONObject(i) ?: continue
                val lastAt = g.optLong("lastAt", 0L)
                if (lastAt > 0L && lastAt < recentCutoff) continue
                val cnt = g.optInt("count", 0)
                total += cnt
                add(DiagGroup(g.optString("tool", "tool"), g.optString("signature", ""), cnt, lastAt))
            }
        }
        return list to total
    }

    private fun parseNetwork(obj: JSONObject?): NetworkInfo {
        if (obj == null) return NetworkInfo()
        val gw = obj.optJSONObject("gateway")
        val tun = gw?.optJSONObject("tun")
        return NetworkInfo(
            version = gw?.optString("version", "").orEmpty(),
            mode = gw?.optString("mode", "").orEmpty(),
            tunEnabled = tun?.optBoolean("enable", false) ?: false,
            containerCount = obj.optJSONArray("containers")?.length() ?: 0,
            proxyCount = obj.optJSONObject("proxies")?.length() ?: 0,
            error = gw?.optString("error")?.takeIf { it.isNotBlank() && it != "null" },
        )
    }

    private fun parseStatebar(obj: JSONObject?): Pair<String, String> {
        val nowObj = obj?.optJSONObject("now") ?: return "" to ""
        return nowObj.optString("text", "") to nowObj.optString("at", "")
    }
}
