package com.jason.homehub.ui

import java.net.URI

enum class GmSource(
    val key: String,
    val badge: String,
    val label: String,
) {
    HTTPS("https", "HTTPS", "HTTPS 主源"),
    DIRECT_IP("direct_ip", "直连IP", "直连备用源");

    fun toggled(): GmSource = if (this == HTTPS) DIRECT_IP else HTTPS
}

object GmConsoleConfig {
    const val DEFAULT_HTTPS_URL = "https://admin.example.com/admin/?embed=1"
    const val DEFAULT_DIRECT_URL = "http://192.0.2.20/admin/?embed=1"
    const val PRIMARY_HOST = "admin.example.com"
    const val DIRECT_IP_HOST = "192.0.2.20"

    private val COOKIE_PATHS = listOf("/", "/admin")
    private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    fun normalizeDirectUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return DEFAULT_DIRECT_URL
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return DEFAULT_DIRECT_URL
        val scheme = parsed.scheme?.lowercase().orEmpty()
        val host = parsed.host?.lowercase().orEmpty()
        if ((scheme != "http" && scheme != "https") || host.isEmpty()) {
            return DEFAULT_DIRECT_URL
        }
        return ensureEmbedQueryIfAdmin(trimmed) ?: trimmed
    }

    fun resolveUrl(source: GmSource, customDirectUrl: String? = DEFAULT_DIRECT_URL): String {
        return when (source) {
            GmSource.HTTPS -> DEFAULT_HTTPS_URL
            GmSource.DIRECT_IP -> normalizeDirectUrl(customDirectUrl)
        }
    }

    fun extractHost(url: String?): String {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return runCatching { URI(trimmed).host?.lowercase().orEmpty() }.getOrDefault("")
    }

    fun extractOrigin(url: String?): String? {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val portPart = if (uri.port != -1 &&
            !((scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443))
        ) {
            ":${uri.port}"
        } else {
            ""
        }
        return "$scheme://$host$portPart"
    }

    fun isAllowedInAppHost(url: String?, customDirectUrl: String? = DEFAULT_DIRECT_URL): Boolean {
        val host = extractHost(url)
        if (host.isEmpty()) return false
        if (host == PRIMARY_HOST || host.endsWith(".$PRIMARY_HOST")) return true
        if (host == DIRECT_IP_HOST) return true
        val customHost = extractHost(normalizeDirectUrl(customDirectUrl))
        return customHost.isNotEmpty() && host == customHost
    }

    fun maybeUpgradePrimaryHttps(url: String?): String? {
        val trimmed = url?.trim().orEmpty()
        if (!trimmed.lowercase().startsWith("http://")) return null
        val host = extractHost(trimmed)
        if (host == PRIMARY_HOST || host.endsWith(".$PRIMARY_HOST")) {
            return "https://" + trimmed.substring("http://".length)
        }
        return null
    }

    /**
     * Bare `/admin` without `embed=1` triggers HTTP 401 Basic Auth JSON
     * instead of the in-page login screen. Returns an updated URL with `embed=1` appended when needed,
     * or `null` if the URL already carries `embed=1` or does not target an admin HTML entry path.
     */
    fun ensureEmbedQueryIfAdmin(url: String?): String? {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") return null
        val path = uri.path.orEmpty()
        val isAdminEntry = path == "/admin" || path == "/admin/"
        if (!isAdminEntry) return null

        val query = uri.rawQuery.orEmpty()
        val hasEmbed = query.split('&').any { part ->
            part.equals("embed=1", ignoreCase = true) || part.equals("embed=true", ignoreCase = true)
        }
        if (hasEmbed) return null

        val hashIdx = trimmed.indexOf('#')
        val basePart = if (hashIdx >= 0) trimmed.substring(0, hashIdx) else trimmed
        val fragPart = if (hashIdx >= 0) trimmed.substring(hashIdx) else ""
        val normalizedBase = if (!basePart.contains('?') && !basePart.endsWith('/')) "$basePart/" else basePart
        val sep = if (normalizedBase.contains('?')) '&' else '?'
        return "${normalizedBase}${sep}embed=1$fragPart"
    }

    fun parseCookieNames(cookieHeader: String?): List<String> {
        if (cookieHeader.isNullOrBlank()) return emptyList()
        return cookieHeader
            .split(';')
            .mapNotNull { part ->
                val eq = part.indexOf('=')
                val name = (if (eq >= 0) part.substring(0, eq) else part).trim()
                name.takeIf { it.isNotEmpty() }
            }
            .distinct()
    }

    fun buildCookieClearDirectives(cookieName: String, originUrl: String): List<String> {
        val cleanName = cookieName.trim()
        if (cleanName.isEmpty()) return emptyList()
        val isHttps = originUrl.lowercase().startsWith("https://")
        val host = extractHost(originUrl)
        val includeDotDomain = host.isNotEmpty() && !IPV4_REGEX.matches(host) && !host.contains(":")

        val directives = mutableListOf<String>()
        val expiry = "Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT"
        for (path in COOKIE_PATHS) {
            directives.add("$cleanName=; $expiry; Path=$path")
            if (isHttps) {
                directives.add("$cleanName=; $expiry; Path=$path; Secure")
            }
            if (includeDotDomain) {
                directives.add("$cleanName=; $expiry; Path=$path; Domain=.$host")
                if (isHttps) {
                    directives.add("$cleanName=; $expiry; Path=$path; Domain=.$host; Secure")
                }
            }
        }
        return directives
    }

    fun cookieCleanupOrigins(customDirectUrl: String? = DEFAULT_DIRECT_URL): List<String> {
        val origins = linkedSetOf<String>()
        extractOrigin(DEFAULT_HTTPS_URL)?.let { origins.add(it) }
        extractOrigin(DEFAULT_DIRECT_URL)?.let { origins.add(it) }
        extractOrigin(normalizeDirectUrl(customDirectUrl))?.let { origins.add(it) }
        return origins.toList()
    }
}
