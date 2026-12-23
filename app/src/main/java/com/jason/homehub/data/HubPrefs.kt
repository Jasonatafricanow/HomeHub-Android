package com.jason.homehub.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class HubPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getSecret(prefKey: String): String {
        val raw = prefs.getString(prefKey, "").orEmpty().trim()
        if (raw.isEmpty()) return ""
        if (raw.startsWith(ENC_PREFIX)) {
            return decryptSecret(prefKey, raw).orEmpty().trim()
        }
        // Transparent migration from legacy plaintext preference entry to Android Keystore AES/GCM.
        runCatching {
            val encrypted = encryptSecret(prefKey, raw)
            prefs.edit().putString(prefKey, encrypted).apply()
        }
        return raw
    }

    private fun setSecret(prefKey: String, value: String) {
        val clean = value.trim()
        if (clean.isEmpty()) {
            prefs.edit().remove(prefKey).apply()
            return
        }
        val encrypted = encryptSecret(prefKey, clean)
        prefs.edit().putString(prefKey, encrypted).apply()
    }

    var lanUrl: String
        get() = normalizeUrl(prefs.getString(KEY_LAN_URL, DEFAULT_LAN_URL).orEmpty()).ifBlank { DEFAULT_LAN_URL }
        set(value) = prefs.edit().putString(KEY_LAN_URL, normalizeUrl(value)).apply()

    var tailscaleUrl: String
        get() = normalizeUrl(prefs.getString(KEY_TS_URL, DEFAULT_TS_URL).orEmpty())
        set(value) = prefs.edit().putString(KEY_TS_URL, normalizeUrl(value)).apply()

    var ownerToken: String
        get() = getSecret(KEY_OWNER_TOKEN)
        set(value) = setSecret(KEY_OWNER_TOKEN, value)

    var activeBaseUrl: String
        get() = normalizeUrl(prefs.getString(KEY_ACTIVE_URL, "").orEmpty()).ifBlank { lanUrl }
        set(value) = prefs.edit().putString(KEY_ACTIVE_URL, normalizeUrl(value)).apply()

    var sessionCookie: String
        get() = getSecret(KEY_SESSION_COOKIE)
        set(value) = setSecret(KEY_SESSION_COOKIE, value)

    var gmUseDirectIp: Boolean
        get() = prefs.getBoolean(KEY_GM_USE_DIRECT, false)
        set(value) = prefs.edit().putBoolean(KEY_GM_USE_DIRECT, value).apply()

    var gmDirectUrl: String
        get() = prefs.getString(KEY_GM_DIRECT_URL, DEFAULT_GM_DIRECT_URL).orEmpty().trim().ifBlank { DEFAULT_GM_DIRECT_URL }
        set(value) = prefs.edit().putString(KEY_GM_DIRECT_URL, value.trim().ifBlank { DEFAULT_GM_DIRECT_URL }).apply()

    var fluxdownUrl: String
        get() = normalizeOptionalUrl(prefs.getString(KEY_FLUXDOWN_URL, "").orEmpty())
        set(value) = prefs.edit().putString(KEY_FLUXDOWN_URL, normalizeOptionalUrl(value)).apply()

    var themeMode: String
        get() = when (prefs.getString(KEY_THEME_MODE, "system")?.trim()?.lowercase(Locale.US)) {
            "light" -> "light"
            "dark" -> "dark"
            else -> "system"
        }
        set(value) {
            val clean = when (value.trim().lowercase(Locale.US)) {
                "light" -> "light"
                "dark" -> "dark"
                else -> "system"
            }
            prefs.edit().putString(KEY_THEME_MODE, clean).apply()
        }

    var cachedProxyMode: String
        get() = prefs.getString(KEY_PROXY_MODE, "rule").orEmpty().lowercase(Locale.US).ifBlank { "rule" }
        set(value) = prefs.edit().putString(KEY_PROXY_MODE, value.lowercase(Locale.US)).apply()

    var cachedSelectedProxyDevice: String
        get() = prefs.getString(KEY_SELECTED_PROXY_DEVICE, XFoldExitOption.XFOLD_GROUP_NAME).orEmpty()
            .trim().ifBlank { XFoldExitOption.XFOLD_GROUP_NAME }
        set(value) = prefs.edit().putString(
            KEY_SELECTED_PROXY_DEVICE,
            value.trim().ifBlank { XFoldExitOption.XFOLD_GROUP_NAME },
        ).apply()

    var cachedXfoldExit: String
        get() = prefs.getString(KEY_XFOLD_EXIT, XFoldExitOption.SMART.mihomoTarget).orEmpty()
            .ifBlank { XFoldExitOption.SMART.mihomoTarget }
        set(value) = prefs.edit().putString(KEY_XFOLD_EXIT, value.trim().ifBlank { XFoldExitOption.SMART.mihomoTarget }).apply()

    var cachedXfoldStatusNote: String
        get() = prefs.getString(KEY_XFOLD_STATUS_NOTE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_XFOLD_STATUS_NOTE, value.trim()).apply()

    var cachedProxySyncHhmm: String
        get() = prefs.getString(KEY_PROXY_SYNC_HHMM, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_PROXY_SYNC_HHMM, value.trim()).apply()

    fun saveCachedProxyNetworkJson(rawJson: String, snap: ProxyNetworkSnapshot? = null) {
        val stamp = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val edit = prefs.edit()
            .putString(KEY_CACHED_PROXY_NETWORK, rawJson)
            .putString(KEY_PROXY_SYNC_HHMM, stamp)
        val parsed = snap ?: ProxyNetworkSnapshot.fromJson(rawJson)
        if (parsed != null) {
            if (parsed.gateway.mode.isNotBlank()) {
                edit.putString(KEY_PROXY_MODE, parsed.gateway.mode.lowercase(Locale.US))
            }
            val xfoldNow = parsed.xfoldCurrentTarget()
            if (xfoldNow.isNotBlank()) {
                edit.putString(KEY_XFOLD_EXIT, xfoldNow)
            }
        }
        edit.apply()
    }

    fun loadCachedProxyNetwork(): ProxyNetworkSnapshot? {
        val raw = prefs.getString(KEY_CACHED_PROXY_NETWORK, null) ?: return null
        return ProxyNetworkSnapshot.fromJson(raw)
    }

    var cachedAgentLive: Boolean
        get() = prefs.getBoolean(KEY_AGENT_LIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_AGENT_LIVE, value).apply()

    var cachedAgentName: String
        get() = prefs.getString(KEY_AGENT_NAME, "Agent").orEmpty().ifBlank { "Agent" }
        set(value) = prefs.edit().putString(KEY_AGENT_NAME, value).apply()

    var cachedAgentCalls: Int
        get() = prefs.getInt(KEY_AGENT_CALLS, 0)
        set(value) = prefs.edit().putInt(KEY_AGENT_CALLS, value).apply()

    var cachedAgentErrors: Int
        get() = prefs.getInt(KEY_AGENT_ERRORS, 0)
        set(value) = prefs.edit().putInt(KEY_AGENT_ERRORS, value).apply()

    var diagAckAtMs: Long
        get() = prefs.getLong(KEY_DIAG_ACK_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_DIAG_ACK_AT, value).apply()

    var urgentNotifEnabled: Boolean
        get() = prefs.getBoolean(KEY_URGENT_NOTIF_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_URGENT_NOTIF_ENABLED, value).apply()

    var notifBannerDismissed: Boolean
        get() = prefs.getBoolean(KEY_NOTIF_BANNER_DISMISSED, false)
        set(value) = prefs.edit().putBoolean(KEY_NOTIF_BANNER_DISMISSED, value).apply()

    var notifiedDecisionIds: Set<String>
        get() = prefs.getStringSet(KEY_NOTIFIED_DECISION_IDS, emptySet())?.toSet().orEmpty()
        set(value) = prefs.edit().putStringSet(KEY_NOTIFIED_DECISION_IDS, HashSet(value)).apply()

    var hcSinceMs: Long
        get() = prefs.getLong(KEY_HC_SINCE_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_HC_SINCE_MS, value.coerceAtLeast(0L)).apply()

    var hcSleepSinceMs: Long
        get() = prefs.getLong(KEY_HC_SLEEP_SINCE_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_HC_SLEEP_SINCE_MS, value.coerceAtLeast(0L)).apply()

    var hcHrvSinceMs: Long
        get() = prefs.getLong(KEY_HC_HRV_SINCE_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_HC_HRV_SINCE_MS, value.coerceAtLeast(0L)).apply()

    var hcLastSyncAtMs: Long
        get() = prefs.getLong(KEY_HC_LAST_SYNC_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_HC_LAST_SYNC_MS, value.coerceAtLeast(0L)).apply()

    var hcLastSyncStatus: String
        get() = prefs.getString(KEY_HC_LAST_STATUS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_HC_LAST_STATUS, value).apply()

    var hcTotalWritten: Long
        get() = prefs.getLong(KEY_HC_TOTAL_WRITTEN, 0L)
        set(value) = prefs.edit().putLong(KEY_HC_TOTAL_WRITTEN, value.coerceAtLeast(0L)).apply()

    var hcSleepSignatures: String
        get() = prefs.getString(KEY_HC_SLEEP_SIGNATURES, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_HC_SLEEP_SIGNATURES, value).apply()

    var bandMac: String
        get() = BandMacFormat.normalize(prefs.getString(KEY_BAND_MAC, "").orEmpty())
        set(value) {
            val clean = BandMacFormat.normalize(value)
            prefs.edit().putString(KEY_BAND_MAC, clean.ifBlank { value.trim().uppercase(Locale.US) }).apply()
        }

    var bandAuthKeyHex: String
        get() = getSecret(KEY_BAND_AUTH_KEY)
        set(value) = setSecret(KEY_BAND_AUTH_KEY, value)

    var bandBridgeEnabled: Boolean
        get() = prefs.getBoolean(KEY_BAND_BRIDGE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_BAND_BRIDGE_ENABLED, value).apply()

    var bandLastMethod: String
        get() = prefs.getString(KEY_BAND_LAST_METHOD, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_BAND_LAST_METHOD, value).apply()

    var bandLastBattery: Int
        get() = prefs.getInt(KEY_BAND_LAST_BATTERY, -1)
        set(value) = prefs.edit().putInt(KEY_BAND_LAST_BATTERY, value).apply()

    var bandLastProbeLog: String
        get() = prefs.getString(KEY_BAND_LAST_PROBE_LOG, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_BAND_LAST_PROBE_LOG, value).apply()

    var bandLastSyncAtMs: Long
        get() = prefs.getLong(KEY_BAND_LAST_SYNC_AT_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_BAND_LAST_SYNC_AT_MS, value.coerceAtLeast(0L)).apply()

    var bandPendingRpkJson: String
        get() = prefs.getString(KEY_BAND_PENDING_RPK_JSON, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_BAND_PENDING_RPK_JSON, value).apply()

    var bandCdmAssociated: Boolean
        get() = prefs.getBoolean(KEY_BAND_CDM_ASSOCIATED, false)
        set(value) = prefs.edit().putBoolean(KEY_BAND_CDM_ASSOCIATED, value).apply()

    var bandNotifForwardEnabled: Boolean
        get() = prefs.getBoolean(KEY_BAND_NOTIF_FORWARD, true)
        set(value) = prefs.edit().putBoolean(KEY_BAND_NOTIF_FORWARD, value).apply()

    var bandNotifForwardAllApps: Boolean
        get() = prefs.getBoolean(KEY_BAND_NOTIF_ALL_APPS, false)
        set(value) = prefs.edit().putBoolean(KEY_BAND_NOTIF_ALL_APPS, value).apply()

    var bandHomePresence: String
        get() = prefs.getString(KEY_BAND_HOME_PRESENCE, "").orEmpty().trim()
        set(value) = prefs.edit().putString(KEY_BAND_HOME_PRESENCE, value.trim()).apply()

    var bandPendingTimelineJson: String
        get() = prefs.getString(KEY_BAND_PENDING_TIMELINE_JSON, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_BAND_PENDING_TIMELINE_JSON, value).apply()

    var cachedTimelineJson: String
        get() = prefs.getString(KEY_CACHED_TIMELINE_JSON, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CACHED_TIMELINE_JSON, value).apply()

    var carBtMac: String
        get() = BandMacFormat.normalize(prefs.getString(KEY_CAR_BT_MAC, "").orEmpty())
        set(value) = prefs.edit().putString(KEY_CAR_BT_MAC, BandMacFormat.normalize(value)).apply()

    var carBtName: String
        get() = prefs.getString(KEY_CAR_BT_NAME, "").orEmpty().trim()
        set(value) = prefs.edit().putString(KEY_CAR_BT_NAME, value.trim()).apply()

    var lastParkedLat: Float
        get() = prefs.getFloat(KEY_LAST_PARKED_LAT, 0f)
        set(value) = prefs.edit().putFloat(KEY_LAST_PARKED_LAT, value).apply()

    var lastParkedLon: Float
        get() = prefs.getFloat(KEY_LAST_PARKED_LON, 0f)
        set(value) = prefs.edit().putFloat(KEY_LAST_PARKED_LON, value).apply()

    var lastParkedAtMs: Long
        get() = prefs.getLong(KEY_LAST_PARKED_AT_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_PARKED_AT_MS, value.coerceAtLeast(0L)).apply()

    var sportsExportTreeUri: String
        get() = prefs.getString(KEY_SPORTS_TREE_URI, "").orEmpty().trim()
        set(value) = prefs.edit().putString(KEY_SPORTS_TREE_URI, value.trim()).apply()

    var sportsExportTreeLabel: String
        get() = prefs.getString(KEY_SPORTS_TREE_LABEL, "").orEmpty().trim()
        set(value) = prefs.edit().putString(KEY_SPORTS_TREE_LABEL, value.trim()).apply()

    var sportsUploadedHashesJson: String
        get() = prefs.getString(KEY_SPORTS_UPLOADED_HASHES, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SPORTS_UPLOADED_HASHES, value).apply()

    var sportsLastSyncAtMs: Long
        get() = prefs.getLong(KEY_SPORTS_LAST_SYNC_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_SPORTS_LAST_SYNC_MS, value.coerceAtLeast(0L)).apply()

    var sportsLastSyncStatus: String
        get() = prefs.getString(KEY_SPORTS_LAST_STATUS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SPORTS_LAST_STATUS, value).apply()

    var sportsUploadedTotal: Int
        get() = prefs.getInt(KEY_SPORTS_UPLOADED_TOTAL, 0)
        set(value) = prefs.edit().putInt(KEY_SPORTS_UPLOADED_TOTAL, value.coerceAtLeast(0)).apply()

    fun sportsLastSyncLabel(): String {
        val ms = sportsLastSyncAtMs
        if (ms <= 0L) return ""
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
    }

    fun hasBandConfig(): Boolean = BandMacFormat.isValid(bandMac) && bandAuthKeyHex.isNotBlank()

    fun hcLastSyncLabel(): String {
        val ms = hcLastSyncAtMs
        if (ms <= 0L) return ""
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
    }

    fun hasCredentials(): Boolean =
        (lanUrl.startsWith("http://") || lanUrl.startsWith("https://") ||
            tailscaleUrl.startsWith("http://") || tailscaleUrl.startsWith("https://")) &&
            ownerToken.isNotEmpty()

    fun saveCachedHubJson(rawJson: String) {
        val stamp = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        prefs.edit()
            .putString(KEY_CACHED_HUB, rawJson)
            .putString(KEY_LAST_SYNC, stamp)
            .apply()
    }

    fun loadCachedHub(): HubSnapshot? {
        val raw = prefs.getString(KEY_CACHED_HUB, null) ?: return null
        return HubSnapshot.fromJson(raw)
    }

    fun chatDraft(agentId: String): String =
        prefs.getString("${KEY_CHAT_DRAFT_PREFIX}${agentId.trim().lowercase(Locale.US)}", "").orEmpty()

    fun setChatDraft(agentId: String, text: String) {
        val k = "${KEY_CHAT_DRAFT_PREFIX}${agentId.trim().lowercase(Locale.US)}"
        if (text.isEmpty()) prefs.edit().remove(k).apply()
        else prefs.edit().putString(k, text).apply()
    }

    fun lastSyncLabel(): String = prefs.getString(KEY_LAST_SYNC, "").orEmpty()

    companion object {
        private const val PREFS_NAME = "zhongshu_hub_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "zhongshu_hub_prefs_aes_gcm_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val ENC_PREFIX = "enc:v1:"
        private val keystoreLock = Any()

        private fun getOrCreateSecretKey(): SecretKey = synchronized(keystoreLock) {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
            if (existing != null) {
                existing
            } else {
                val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
                keyGen.init(spec)
                keyGen.generateKey()
            }
        }

        private fun encryptSecret(prefKey: String, plaintext: String): String {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            cipher.updateAAD(prefKey.toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv ?: error("Missing GCM IV")
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            return ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }

        private fun decryptSecret(prefKey: String, encoded: String): String? = runCatching {
            if (!encoded.startsWith(ENC_PREFIX)) return@runCatching null
            val raw = Base64.decode(encoded.substring(ENC_PREFIX.length), Base64.NO_WRAP)
            if (raw.size < 1 + 12 + 16) return@runCatching null
            val ivLen = raw[0].toInt() and 0xFF
            if (ivLen !in 12..16 || raw.size < 1 + ivLen + 16) return@runCatching null
            val iv = raw.copyOfRange(1, 1 + ivLen)
            val ciphertext = raw.copyOfRange(1 + ivLen, raw.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(prefKey.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
        private const val KEY_LAN_URL = "lan_url"
        private const val KEY_TS_URL = "tailscale_url"
        private const val KEY_OWNER_TOKEN = "owner_token"
        private const val KEY_ACTIVE_URL = "active_base_url"
        private const val KEY_SESSION_COOKIE = "session_cookie"
        private const val KEY_CACHED_HUB = "cached_hub_json"
        private const val KEY_LAST_SYNC = "last_sync_hhmm"
        private const val KEY_GM_USE_DIRECT = "gm_use_direct_ip"
        private const val KEY_GM_DIRECT_URL = "gm_direct_url"
        private const val KEY_FLUXDOWN_URL = "fluxdown_custom_url"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_PROXY_MODE = "cached_proxy_mode"
        private const val KEY_SELECTED_PROXY_DEVICE = "selected_proxy_device"
        private const val KEY_CHAT_DRAFT_PREFIX = "chat_draft_"
        private const val KEY_XFOLD_EXIT = "cached_xfold_exit"
        private const val KEY_XFOLD_STATUS_NOTE = "cached_xfold_status_note"
        private const val KEY_PROXY_SYNC_HHMM = "cached_proxy_sync_hhmm"
        private const val KEY_CACHED_PROXY_NETWORK = "cached_proxy_network_json"
        private const val KEY_AGENT_LIVE = "cached_agent_live"
        private const val KEY_AGENT_NAME = "cached_agent_name"
        private const val KEY_AGENT_CALLS = "cached_agent_calls"
        private const val KEY_AGENT_ERRORS = "cached_agent_errors"
        private const val KEY_DIAG_ACK_AT = "diag_ack_at_ms"
        private const val KEY_URGENT_NOTIF_ENABLED = "urgent_notif_enabled"
        private const val KEY_NOTIF_BANNER_DISMISSED = "notif_banner_dismissed"
        private const val KEY_NOTIFIED_DECISION_IDS = "notified_decision_ids"
        private const val KEY_HC_SINCE_MS = "hc_since_ms"
        private const val KEY_HC_SLEEP_SINCE_MS = "hc_sleep_since_ms"
        private const val KEY_HC_HRV_SINCE_MS = "hc_hrv_since_ms"
        private const val KEY_HC_LAST_SYNC_MS = "hc_last_sync_at_ms"
        private const val KEY_HC_LAST_STATUS = "hc_last_sync_status"
        private const val KEY_HC_TOTAL_WRITTEN = "hc_total_written"
        private const val KEY_HC_SLEEP_SIGNATURES = "hc_sleep_signatures"
        private const val KEY_BAND_MAC = "band_mac"
        private const val KEY_BAND_AUTH_KEY = "band_auth_key_hex"
        private const val KEY_BAND_BRIDGE_ENABLED = "band_bridge_enabled"
        private const val KEY_BAND_LAST_METHOD = "band_last_method"
        private const val KEY_BAND_LAST_BATTERY = "band_last_battery"
        private const val KEY_BAND_LAST_PROBE_LOG = "band_last_probe_log"
        private const val KEY_BAND_LAST_SYNC_AT_MS = "band_last_sync_at_ms"
        private const val KEY_BAND_PENDING_RPK_JSON = "band_pending_rpk_json"
        private const val KEY_BAND_CDM_ASSOCIATED = "band_cdm_associated"
        private const val KEY_BAND_NOTIF_FORWARD = "band_notif_forward_enabled"
        private const val KEY_BAND_NOTIF_ALL_APPS = "band_notif_forward_all_apps"
        private const val KEY_BAND_HOME_PRESENCE = "band_home_presence"
        private const val KEY_BAND_PENDING_TIMELINE_JSON = "band_pending_timeline_json"
        private const val KEY_CACHED_TIMELINE_JSON = "cached_day_timeline_json"
        private const val KEY_CAR_BT_MAC = "car_bt_mac"
        private const val KEY_CAR_BT_NAME = "car_bt_name"
        private const val KEY_LAST_PARKED_LAT = "last_parked_lat"
        private const val KEY_LAST_PARKED_LON = "last_parked_lon"
        private const val KEY_LAST_PARKED_AT_MS = "last_parked_at_ms"
        private const val KEY_SPORTS_TREE_URI = "sports_export_tree_uri"
        private const val KEY_SPORTS_TREE_LABEL = "sports_export_tree_label"
        private const val KEY_SPORTS_UPLOADED_HASHES = "sports_uploaded_hashes_json"
        private const val KEY_SPORTS_LAST_SYNC_MS = "sports_last_sync_at_ms"
        private const val KEY_SPORTS_LAST_STATUS = "sports_last_sync_status"
        private const val KEY_SPORTS_UPLOADED_TOTAL = "sports_uploaded_total"

        const val DEFAULT_LAN_URL = "http://hub.local:8780"
        const val DEFAULT_TS_URL = "https://hub.example.ts.net:8443"
        const val DEFAULT_GM_HTTPS_URL = "https://admin.example.com/admin/?embed=1"
        const val DEFAULT_GM_DIRECT_URL = "http://192.0.2.20/admin/?embed=1"
        const val DEFAULT_FLUXDOWN_PATH = "/app/fluxdown/"

        fun normalizeUrl(raw: String): String {
            var u = raw.trim().trimEnd('/')
            if (u.isEmpty()) return ""
            if (!u.startsWith("http://") && !u.startsWith("https://")) {
                u = "http://$u"
            }
            return u
        }

        /**
         * Normalizes an optional override URL while preserving trailing slashes, paths, and query strings.
         * Returns empty string for blank input or non-HTTP(S) / malformed URLs.
         */
        fun normalizeOptionalUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val lower = trimmed.lowercase(Locale.US)
            val candidate = when {
                lower.startsWith("http://") -> "http://" + trimmed.substring(7)
                lower.startsWith("https://") -> "https://" + trimmed.substring(8)
                lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("file:") -> return ""
                trimmed.contains("://") -> return ""
                else -> "http://$trimmed"
            }
            val uri = runCatching { java.net.URI(candidate) }.getOrNull() ?: return ""
            return if (uri.host.isNullOrBlank()) "" else candidate
        }
    }
}
