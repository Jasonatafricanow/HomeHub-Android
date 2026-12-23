package com.jason.homehub.data

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

data class DeepLinkTarget(
    val tab: String,
    val sub: String? = null,
    val agent: String? = null,
    val taskId: String? = null,
    val qrCode: String? = null,
)

sealed class HubUrlAction {
    data class DeepLink(val target: DeepLinkTarget) : HubUrlAction()
    data class InAppGatewayPath(val path: String) : HubUrlAction()
    data class ExternalBrowser(val url: String) : HubUrlAction()
    data object Invalid : HubUrlAction()
}

/**
 * Pure JVM deep-link parser for Zhongshu (HomeHub-Android).
 *
 * Supported formats:
 * - Custom schemes:
 *   - `zhongshu://health` / `zhongshu://nutrition` / `zhongshu://pantry`
 *   - `zhongshu://workbench` / `zhongshu://workbench/calendar|timeline|projects`
 *   - `zhongshu://workbench/task/<id>` / `zhongshu://task/<id>`
 *   - `zhongshu://agent[/chat|models|usage|diagnostics|artifacts|vault|mounts]`
 *   - `zhongshu://companion/<id>[/chat|models|usage|diagnostics|artifacts|mounts]`
 *   - `zhongshu://proxy`, `zhongshu://arch`, `zhongshu://atlas`, `zhongshu://ow`, `zhongshu://fluxdown`, `zhongshu://admin`
 *   - `homehub://...` (alias for `zhongshu://`)
 * - HTTP(S) gateway & bridge URLs:
 *   - `https://hub.example.ts.net:8443/open/<target>`
 *   - `https://hub.example.ts.net:8443/app/health/` (and legacy `/app/nutrition/`)
 *   - `http://<nas>:8780/_hub/open/<target>`
 *   - `http://<nas>:8780/app/health/` (and legacy `/app/nutrition/`)
 *   - `https://<nas>:8001/app/health/` (and legacy `/app/nutrition/`)
 */
object HubDeepLink {
    private val CUSTOM_SCHEMES = setOf("zhongshu", "homehub")
    private val WEB_SCHEMES = setOf("http", "https")
    private val SAFE_TASK_ID_RE = Regex("^[A-Za-z0-9_-]{1,80}$")
    private val SAFE_QR_CODE_RE = Regex("^[A-Za-z0-9_-]{16,96}$")

    fun sanitizeTaskId(raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        return clean.takeIf { SAFE_TASK_ID_RE.matches(it) }
    }

    fun sanitizeQrCode(raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        return clean.takeIf { SAFE_QR_CODE_RE.matches(it) }
    }

    /**
     * Extracts a validated QR login challenge code from:
     * - `zhongshu://qr-login?code=<code>` or `homehub://qr-login?code=<code>`
     * - `http(s)://<host>/_hub/qr/info?code=<code>`
     * - a raw pasted challenge code matching [SAFE_QR_CODE_RE]
     */
    fun extractQrCodeFromPayload(rawInput: String?): String? {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        sanitizeQrCode(trimmed)?.let { return it }
        val parsed = parse(trimmed)
        if (parsed != null && parsed.tab == "qr_login" && !parsed.qrCode.isNullOrBlank()) {
            return sanitizeQrCode(parsed.qrCode)
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
        if (scheme in WEB_SCHEMES) {
            val segments = splitSegments(uri.rawPath)
            if (segments.size >= 3 &&
                segments[0].equals("_hub", ignoreCase = true) &&
                segments[1].equals("qr", ignoreCase = true)
            ) {
                val query = parseQuery(uri.rawQuery)
                return sanitizeQrCode(query["code"])
            }
        }
        return null
    }

    fun parse(rawUrl: String?): DeepLinkTarget? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
        val query = parseQuery(uri.rawQuery)

        if (scheme in CUSTOM_SCHEMES) {
            val host = uri.host?.lowercase(Locale.US).orEmpty()
            val segments = splitSegments(uri.rawPath)
            val all = if (host.isNotEmpty()) listOf(host) + segments else segments
            val normalized = if (all.firstOrNull() == "open") all.drop(1) else all
            return routeSegments(normalized, query)
        }

        if (scheme in WEB_SCHEMES) {
            val segments = splitSegments(uri.rawPath)
            if (segments.isEmpty()) return null
            val first = segments[0].lowercase(Locale.US)
            return when {
                first == "open" -> routeSegments(segments.drop(1), query)
                first == "_hub" && segments.getOrNull(1)?.lowercase(Locale.US) == "open" ->
                    routeSegments(segments.drop(2), query)
                first == "app" && segments.getOrNull(1)?.lowercase(Locale.US) == "piweb" &&
                    segments.getOrNull(2)?.lowercase(Locale.US) == "open" ->
                    routeSegments(segments.drop(3), query)
                first == "app" -> routeAppPath(segments.drop(1), query)
                first == "ow" -> DeepLinkTarget(tab = "ow")
                else -> null
            }
        }

        return null
    }

    private fun routeAppPath(afterApp: List<String>, query: Map<String, String>): DeepLinkTarget? {
        val app = afterApp.firstOrNull()?.lowercase(Locale.US) ?: return null
        val rest = afterApp.drop(1)
        return when (app) {
            "health", "nutrition" -> DeepLinkTarget(tab = "health")
            "atlas-me", "atlas" -> DeepLinkTarget(tab = "atlas")
            "ow" -> DeepLinkTarget(tab = "ow")
            "fluxdown" -> DeepLinkTarget(tab = "fluxdown")
            "desktop" -> DeepLinkTarget(tab = "desktop")
            "proxypanel", "proxy" -> DeepLinkTarget(tab = "proxy")
            "workbench" -> routeWorkbench(rest, query)
            "piweb" -> routePiweb(rest, query)
            else -> null
        }
    }

    private fun routeSegments(segments: List<String>, query: Map<String, String>): DeepLinkTarget? {
        val head = segments.firstOrNull()?.lowercase(Locale.US) ?: return null
        val rest = segments.drop(1)
        return when (head) {
            "health", "nutrition", "pantry", "fridge" -> DeepLinkTarget(tab = "health")
            "workbench", "work", "wb" -> routeWorkbench(rest, query)
            "task" -> {
                if (rest.size > 1) return null
                val rawTid = rest.firstOrNull()?.takeIf { it.isNotBlank() } ?: query["task_id"] ?: query["id"]
                if (rawTid.isNullOrBlank()) {
                    DeepLinkTarget(tab = "workbench")
                } else {
                    val safeTid = sanitizeTaskId(rawTid) ?: return null
                    DeepLinkTarget(tab = "workbench", taskId = safeTid)
                }
            }
            "primary" -> routeCompanion(defaultAgent = "primary", rest = rest, query = query)
            "assistant" -> routeCompanion(defaultAgent = "assistant", rest = rest, query = query)
            "agent", "companion" -> {
                val firstSeg = rest.firstOrNull()?.lowercase(Locale.US)
                if (firstSeg != null && normalizeAgentSub(firstSeg) != null) {
                    routeCompanion(defaultAgent = "primary", rest = rest, query = query)
                } else {
                    val id = normalizeAgent(rest.firstOrNull()) ?: normalizeAgent(query["agent"]) ?: "primary"
                    routeCompanion(defaultAgent = id, rest = if (rest.isNotEmpty()) rest.drop(1) else emptyList(), query = query)
                }
            }
            "desktop" -> DeepLinkTarget(tab = "desktop")
            "proxy", "proxypanel" -> DeepLinkTarget(tab = "proxy")
            "arch", "architecture", "devices" -> DeepLinkTarget(tab = "arch")
            "atlas", "atlas-me" -> DeepLinkTarget(tab = "atlas")
            "ow" -> DeepLinkTarget(tab = "ow")
            "fluxdown", "downloads", "download" -> DeepLinkTarget(tab = "fluxdown")
            "admin", "gm" -> DeepLinkTarget(tab = "admin")
            "qr-login", "qr_login" -> {
                if (rest.size > 1) return null
                val rawCode = query["code"]?.takeIf { it.isNotBlank() } ?: rest.firstOrNull()
                val safeCode = sanitizeQrCode(rawCode) ?: return null
                DeepLinkTarget(tab = "qr_login", qrCode = safeCode)
            }
            else -> null
        }
    }

    private fun routeWorkbench(rest: List<String>, query: Map<String, String>): DeepLinkTarget? {
        val seg0 = rest.firstOrNull()?.lowercase(Locale.US)
        if (seg0 == "devices") return DeepLinkTarget(tab = "arch")
        if (seg0 == "task") {
            if (rest.size > 2) return null
            val rawTid = rest.getOrNull(1)?.takeIf { it.isNotBlank() } ?: query["task_id"] ?: query["id"]
            if (rawTid.isNullOrBlank()) return DeepLinkTarget(tab = "workbench")
            val safeTid = sanitizeTaskId(rawTid) ?: return null
            return DeepLinkTarget(tab = "workbench", taskId = safeTid)
        }
        val rawQueryTask = query["task_id"]?.takeIf { it.isNotBlank() }
        if (rawQueryTask != null) {
            val safeTid = sanitizeTaskId(rawQueryTask) ?: return null
            return DeepLinkTarget(tab = "workbench", taskId = safeTid)
        }
        val sub = normalizeWorkbenchSub(seg0 ?: query["sub"])
        return DeepLinkTarget(tab = "workbench", sub = sub)
    }

    private fun routePiweb(rest: List<String>, query: Map<String, String>): DeepLinkTarget {
        val agent = normalizeAgent(query["agent"]) ?: "primary"
        val seg0 = rest.firstOrNull()?.lowercase(Locale.US)
        val sub = when (seg0) {
            "chat" -> "chat"
            "manage" -> normalizeAgentSub(query["tab"]) ?: "models"
            else -> normalizeAgentSub(query["sub"] ?: query["tab"])
        }
        return DeepLinkTarget(tab = "agent", sub = sub, agent = agent)
    }

    private fun routeCompanion(
        defaultAgent: String,
        rest: List<String>,
        query: Map<String, String>,
    ): DeepLinkTarget {
        val agent = normalizeAgent(query["agent"]) ?: defaultAgent
        val rawSub = rest.firstOrNull()?.lowercase(Locale.US) ?: query["sub"] ?: query["tab"]
        val sub = normalizeAgentSub(rawSub)
        return DeepLinkTarget(tab = "agent", sub = sub, agent = agent)
    }

    private fun normalizeWorkbenchSub(raw: String?): String? = when (raw?.lowercase(Locale.US)) {
        "native", "today", "review" -> "native"
        "calendar" -> "calendar"
        "timeline" -> "timeline"
        "projects" -> "projects"
        else -> null
    }

    private val BUILTIN_GATEWAY_ORIGINS: Set<Pair<String, Int>> = setOf(
        "hub.local" to 8780,
        "hub.local" to 8001,
        "hub.example.ts.net" to 8443,
    )

    private fun originOf(uri: URI): Pair<String, Int>? {
        val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        if (host.isEmpty()) return null
        val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
        return host to port
    }

    private fun relativePathWithQuery(uri: URI): String {
        val p = uri.rawPath?.takeIf { it.isNotBlank() } ?: "/"
        val q = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
        val f = uri.rawFragment?.takeIf { it.isNotBlank() }?.let { "#$it" }.orEmpty()
        return "$p$q$f"
    }

    /**
     * Classifies a tapped URL (from WorkBench deliverables or Chat Markdown) into:
     * - [HubUrlAction.DeepLink]: custom scheme (`zhongshu://`, `homehub://`) or known in-app deep link
     * - [HubUrlAction.InAppGatewayPath]: same-origin NAS/gateway link or relative `/...` path (opens in authenticated WebView)
     * - [HubUrlAction.ExternalBrowser]: third-party HTTP(S) URL
     * - [HubUrlAction.Invalid]: blank or unsafe scheme (`javascript:`, `file:`, `data:`, etc.)
     */
    fun classifyUrl(
        rawUrl: String?,
        knownBaseUrls: Collection<String> = emptyList(),
        preferDeepLink: Boolean = false,
    ): HubUrlAction {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return HubUrlAction.Invalid

        if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
            if (preferDeepLink) {
                val fake = parse("http://hub.local$trimmed")
                if (fake != null && isDirectNavDeepLinkPath(trimmed)) {
                    return HubUrlAction.DeepLink(fake)
                }
            }
            return HubUrlAction.InAppGatewayPath(trimmed)
        }

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return HubUrlAction.Invalid
        val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()

        if (scheme in CUSTOM_SCHEMES) {
            val target = parse(trimmed)
            return if (target != null) HubUrlAction.DeepLink(target) else HubUrlAction.Invalid
        }

        if (scheme !in WEB_SCHEMES) return HubUrlAction.Invalid
        val origin = originOf(uri) ?: return HubUrlAction.Invalid

        val allowedOrigins = LinkedHashSet(BUILTIN_GATEWAY_ORIGINS)
        for (base in knownBaseUrls) {
            val bUri = runCatching { URI(base.trim()) }.getOrNull() ?: continue
            originOf(bUri)?.let { allowedOrigins.add(it) }
        }

        val isSameGateway = origin in allowedOrigins
        val relPath = relativePathWithQuery(uri)
        if (isSameGateway) {
            val dl = parse(trimmed)
            if (dl != null && (preferDeepLink && isDirectNavDeepLinkPath(relPath) || isExplicitOpenDeepLink(relPath))) {
                return HubUrlAction.DeepLink(dl)
            }
            return HubUrlAction.InAppGatewayPath(relPath)
        }

        return HubUrlAction.ExternalBrowser(trimmed)
    }

    private fun isExplicitOpenDeepLink(relPath: String): Boolean {
        val lower = relPath.lowercase(Locale.US)
        return lower.startsWith("/_hub/open/") || lower.startsWith("/open/")
    }

    private fun isDirectNavDeepLinkPath(relPath: String): Boolean {
        val pathOnly = relPath.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        if (pathOnly.contains("/api/") || pathOnly.contains("/artifacts/")) return false
        return pathOnly.startsWith("/_hub/open/") ||
            pathOnly.startsWith("/open/") ||
            pathOnly.startsWith("/app/workbench/task/") ||
            pathOnly == "/app/workbench" || pathOnly == "/app/workbench/" ||
            pathOnly == "/app/health" || pathOnly == "/app/health/" ||
            pathOnly == "/app/nutrition" || pathOnly == "/app/nutrition/" ||
            pathOnly == "/app/atlas-me" || pathOnly == "/app/atlas-me/" ||
            pathOnly == "/app/proxypanel" || pathOnly == "/app/proxypanel/" ||
            pathOnly == "/app/fluxdown" || pathOnly == "/app/fluxdown/" ||
            pathOnly == "/app/desktop" || pathOnly == "/app/desktop/" ||
            pathOnly == "/ow" || pathOnly == "/ow/" || pathOnly == "/app/ow" || pathOnly == "/app/ow/" ||
            pathOnly == "/app/piweb/chat" || pathOnly == "/app/piweb/manage"
    }

    private fun normalizeAgentSub(raw: String?): String? = when (raw?.lowercase(Locale.US)) {
        "overview" -> "overview"
        "chat" -> "chat"
        "manage", "models" -> "models"
        "usage" -> "usage"
        "diagnostics", "diag" -> "diagnostics"
        "audit", "sleep" -> "audit"
        "network", "net" -> "network"
        "artifacts" -> "artifacts"
        "vault" -> "vault"
        "mounts" -> "mounts"
        else -> null
    }

    private val SAFE_AGENT_RE = Regex("^[a-z][a-z0-9_-]{0,31}$")

    private fun normalizeAgent(raw: String?): String? {
        val clean = raw?.trim()?.lowercase(Locale.US).orEmpty()
        return clean.takeIf { it.isNotEmpty() && SAFE_AGENT_RE.matches(it) }
    }

    private fun splitSegments(rawPath: String?): List<String> {
        if (rawPath.isNullOrBlank()) return emptyList()
        return rawPath.split('/')
            .map { decodePart(it).trim() }
            .filter { it.isNotEmpty() }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val key = decodePart(if (idx >= 0) pair.substring(0, idx) else pair).lowercase(Locale.US)
            val value = if (idx >= 0) decodePart(pair.substring(idx + 1)) else ""
            if (key.isNotEmpty()) out[key] = value
        }
        return out
    }

    private fun decodePart(part: String): String =
        runCatching { URLDecoder.decode(part, "UTF-8") }.getOrDefault(part)
}
