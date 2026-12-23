package com.jason.homehub.band

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

enum class HomePresence {
    UNKNOWN,
    HOME,
    AWAY;

    companion object {
        fun fromStored(raw: String): HomePresence = when (raw.trim().uppercase()) {
            "HOME" -> HOME
            "AWAY" -> AWAY
            else -> UNKNOWN
        }
    }
}

enum class LanProbeOutcome {
    /** Home LAN TCP probe succeeded -> definitely at home. */
    HOME_REACHABLE,
    /** Confirmed departure signal (cellular switch or awake on external Wi-Fi). */
    AWAY_CONFIRMED,
    /** Android Doze / screen-off Wi-Fi sleep blocked probing -> hold current state, never emit false exit. */
    INCONCLUSIVE_DOZE,
}

data class PendingTimelineEvent(
    val tsMs: Long,
    val kind: String,
    val label: String = "",
    val place: String = "",
    val activity: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
)

/**
 * Pure-JVM state machine detecting Home-LAN arrival (`wifi_home_enter`) and debounced departure
 * (`wifi_home_exit`) without requiring Android location permissions or GPS polling.
 *
 * - Leaving home requires Home LAN to stay unreachable for `exitDebounceMs` (default 90s) so
 *   brief Wi-Fi roaming, router blips, or screen-lock handoffs never fabricate false outings.
 * - When departure is confirmed, the emitted `wifi_home_exit` carries the exact initial timestamp
 *   when Home LAN first became unreachable.
 */
class HomeContextTracker(
    initialPresence: HomePresence = HomePresence.UNKNOWN,
    val exitDebounceMs: Long = DEFAULT_EXIT_DEBOUNCE_MS,
) {
    @Volatile
    var presence: HomePresence = initialPresence
        private set

    @Volatile
    var pendingExitSinceMs: Long? = null
        private set

    fun hasPendingExit(): Boolean = pendingExitSinceMs != null

    fun statusLabel(): String = when (presence) {
        HomePresence.HOME -> "在家"
        HomePresence.AWAY -> "外出"
        HomePresence.UNKNOWN -> ""
    }

    @Synchronized
    fun onProbeOutcome(outcome: LanProbeOutcome, nowMs: Long): List<PendingTimelineEvent> = when (outcome) {
        LanProbeOutcome.HOME_REACHABLE -> onReachabilitySample(homeLanReachable = true, nowMs = nowMs)
        LanProbeOutcome.AWAY_CONFIRMED -> onReachabilitySample(homeLanReachable = false, nowMs = nowMs)
        LanProbeOutcome.INCONCLUSIVE_DOZE -> {
            // Doze / screen-off Wi-Fi sleep is NOT leaving home: cancel any pending exit and hold state.
            pendingExitSinceMs = null
            emptyList()
        }
    }

    @Synchronized
    fun onReachabilitySample(homeLanReachable: Boolean, nowMs: Long): List<PendingTimelineEvent> {
        if (homeLanReachable) {
            pendingExitSinceMs = null
            if (presence == HomePresence.AWAY) {
                presence = HomePresence.HOME
                return listOf(
                    PendingTimelineEvent(
                        tsMs = nowMs,
                        kind = KIND_HOME_ENTER,
                        label = "home_lan",
                    ),
                )
            }
            presence = HomePresence.HOME
            return emptyList()
        }

        // Home LAN is NOT reachable
        return when (presence) {
            HomePresence.HOME -> {
                val started = pendingExitSinceMs
                if (started == null) {
                    pendingExitSinceMs = nowMs
                    emptyList()
                } else if (nowMs - started >= exitDebounceMs) {
                    presence = HomePresence.AWAY
                    pendingExitSinceMs = null
                    listOf(
                        PendingTimelineEvent(
                            tsMs = started,
                            kind = KIND_HOME_EXIT,
                            label = "home_lan",
                        ),
                    )
                } else {
                    emptyList()
                }
            }

            HomePresence.UNKNOWN -> {
                // Silent baseline initialization when service starts away from home
                presence = HomePresence.AWAY
                pendingExitSinceMs = null
                emptyList()
            }

            HomePresence.AWAY -> {
                pendingExitSinceMs = null
                emptyList()
            }
        }
    }

    companion object {
        const val DEFAULT_EXIT_DEBOUNCE_MS = 90_000L
        const val KIND_HOME_EXIT = "wifi_home_exit"
        const val KIND_HOME_ENTER = "wifi_home_enter"
    }
}

object TimelineEventQueue {
    const val MAX_EVENTS = 120

    fun parse(rawJson: String): List<PendingTimelineEvent> {
        val text = rawJson.trim()
        if (text.isEmpty()) return emptyList()
        return runCatching {
            val arr = JSONArray(text)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val ts = obj.optLong("tsMs", 0L)
                    val kind = obj.optString("kind", "").trim()
                    if (ts > 0L && kind.isNotEmpty()) {
                        add(
                            PendingTimelineEvent(
                                tsMs = ts,
                                kind = kind,
                                label = obj.optString("label", ""),
                                place = obj.optString("place", ""),
                                activity = obj.optString("activity", ""),
                                lat = if (obj.has("lat") && !obj.isNull("lat")) obj.optDouble("lat") else null,
                                lon = if (obj.has("lon") && !obj.isNull("lon")) obj.optDouble("lon") else null,
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun serialize(events: List<PendingTimelineEvent>): String {
        val arr = JSONArray()
        for (ev in events.takeLast(MAX_EVENTS)) {
            arr.put(
                JSONObject().apply {
                    put("tsMs", ev.tsMs)
                    put("kind", ev.kind)
                    if (ev.label.isNotEmpty()) put("label", ev.label)
                    if (ev.place.isNotEmpty()) put("place", ev.place)
                    if (ev.activity.isNotEmpty()) put("activity", ev.activity)
                    if (ev.lat != null && ev.lon != null) {
                        put("lat", ev.lat)
                        put("lon", ev.lon)
                    }
                },
            )
        }
        return arr.toString()
    }

    fun enqueue(existingJson: String, added: List<PendingTimelineEvent>): String {
        if (added.isEmpty()) return existingJson
        val merged = LinkedHashMap<String, PendingTimelineEvent>()
        for (ev in parse(existingJson) + added) {
            merged["${ev.tsMs}:${ev.kind}"] = ev
        }
        val sorted = merged.values.sortedBy { it.tsMs }.takeLast(MAX_EVENTS)
        return serialize(sorted)
    }

    fun toUploadPayload(events: List<PendingTimelineEvent>): JSONObject {
        val arr = JSONArray()
        for (ev in events) {
            arr.put(
                JSONObject().apply {
                    put("tsMs", ev.tsMs)
                    put("kind", ev.kind)
                    if (ev.label.isNotEmpty()) put("label", ev.label)
                    if (ev.place.isNotEmpty()) put("place", ev.place)
                    if (ev.activity.isNotEmpty()) put("activity", ev.activity)
                    if (ev.lat != null && ev.lon != null) {
                        put("lat", ev.lat)
                        put("lon", ev.lon)
                    }
                },
            )
        }
        return JSONObject().put("events", arr)
    }

    fun parseHostPort(lanUrl: String): Pair<String, Int>? {
        val trimmed = lanUrl.trim()
        if (trimmed.isEmpty()) return null
        val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        return runCatching {
            val uri = URI(normalized)
            val host = uri.host?.trim().orEmpty()
            if (host.isEmpty()) return null
            val port = when {
                uri.port in 1..65535 -> uri.port
                uri.scheme.equals("https", ignoreCase = true) -> 443
                else -> 80
            }
            host to port
        }.getOrNull()
    }
}
