package com.jason.homehub.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * The 4-stop circular rotary wheel for the primary mobile device's Mihomo exit group (`PrimaryPhone`).
 * Ships with customizable example group presets: 区域A ⇄ 区域B ⇄ 区域C ⇄ 智能.
 */
enum class XFoldExitOption(
    val shortLabel: String,
    val mihomoTarget: String,
    val tagline: String,
    val accentHex: Long,
) {
    REGION_A("区域A", "区域A出口", "边缘优选", 0xFFC2492DL),
    REGION_B("区域B", "区域B出口", "欧洲直出", 0xFF1F3A6BL),
    REGION_C("区域C", "区域C出口", "北美线路", 0xFF2E6B47L),
    SMART("智能", "智能分流", "规则自动", 0xFF6B4C9AL);

    fun prev(): XFoldExitOption = entries[(ordinal - 1 + entries.size) % entries.size]
    fun next(): XFoldExitOption = entries[(ordinal + 1) % entries.size]

    companion object {
        const val XFOLD_GROUP_NAME = "PrimaryPhone"

        fun fromMihomoTargetOrNull(raw: String?): XFoldExitOption? {
            val s = raw?.trim().orEmpty()
            if (s.isEmpty()) return null
            return entries.firstOrNull { opt ->
                opt.mihomoTarget.equals(s, ignoreCase = true) ||
                    opt.shortLabel.equals(s, ignoreCase = true) ||
                    opt.name.equals(s, ignoreCase = true)
            }
        }

        fun fromMihomoTarget(raw: String?): XFoldExitOption =
            fromMihomoTargetOrNull(raw) ?: SMART
    }
}

data class ProxyGatewayInfo(
    val version: String,
    val error: String,
    val mode: String,
    val mixedPort: Int,
    val allowLan: Boolean,
    val tunEnabled: Boolean,
    val tunDevice: String,
    val tunStack: String,
)

data class ProxyGroupInfo(
    val name: String,
    val type: String,
    val now: String,
    val all: List<String>,
) {
    val isSelectable: Boolean get() = type.equals("Selector", ignoreCase = true)
}

data class ProxyNodeInfo(
    val name: String,
    val type: String,
    val delay: Int?,
    val alive: Boolean?,
    val udp: Boolean,
)

data class ProxySourceStat(
    val ip: String,
    val count: Int,
    val up: Long,
    val down: Long,
    val topChain: String,
)

data class ProxyRecentConnection(
    val id: String,
    val start: String,
    val source: String,
    val host: String,
    val port: String,
    val network: String,
    val chain: String,
    val rule: String,
    val up: Long,
    val down: Long,
)

data class ProxyConnectionsInfo(
    val total: Int,
    val uploadTotal: Long,
    val downloadTotal: Long,
    val sources: List<ProxySourceStat>,
    val recent: List<ProxyRecentConnection>,
)

data class ProxyRuleInfo(
    val type: String,
    val payload: String,
    val proxy: String,
)

data class ProxyFuseInfo(
    val defaultGroup: String,
    val active: Boolean,
    val fusedGroup: String,
    val previous: String,
    val target: String,
    val at: String,
)

data class ResolvedExitLeaf(
    val targetName: String,
    val leafName: String,
    val delayMs: Int?,
    val alive: Boolean?,
)

data class ProxyNetworkSnapshot(
    val gateway: ProxyGatewayInfo,
    val groups: List<ProxyGroupInfo>,
    val nodes: List<ProxyNodeInfo>,
    val connections: ProxyConnectionsInfo,
    val rules: List<ProxyRuleInfo>,
    val fuse: ProxyFuseInfo,
    val proxiesError: String = "",
) {
    private val groupMap: Map<String, ProxyGroupInfo> by lazy { groups.associateBy { it.name } }
    private val nodeMap: Map<String, ProxyNodeInfo> by lazy { nodes.associateBy { it.name } }

    fun groupByName(name: String): ProxyGroupInfo? = groupMap[name]

    fun nodeByName(name: String): ProxyNodeInfo? = nodeMap[name]

    fun xfoldGroup(): ProxyGroupInfo? = groupMap[XFoldExitOption.XFOLD_GROUP_NAME]

    fun xfoldCurrentTarget(): String = xfoldGroup()?.now.orEmpty()

    /**
     * Resolves a group or proxy member down to its active leaf node & latency (cycle-safe).
     */
    fun resolveLeaf(startName: String): ResolvedExitLeaf {
        val clean = startName.trim()
        if (clean.isEmpty()) return ResolvedExitLeaf("", "", null, null)
        if (clean == "智能分流") {
            val smartGroup = groupMap["智能"]
            if (smartGroup != null && smartGroup.now.isNotBlank()) {
                val smartLeaf = resolveLeaf(smartGroup.now)
                return ResolvedExitLeaf(
                    targetName = clean,
                    leafName = smartLeaf.leafName.ifBlank { smartGroup.now },
                    delayMs = smartLeaf.delayMs,
                    alive = smartLeaf.alive,
                )
            }
            return ResolvedExitLeaf(clean, "规则自动分流", null, true)
        }
        var curr = clean
        val visited = mutableSetOf<String>()
        for (step in 0 until 8) {
            if (!visited.add(curr)) break
            val node = nodeMap[curr]
            if (node != null) {
                return ResolvedExitLeaf(clean, node.name, node.delay, node.alive)
            }
            val grp = groupMap[curr] ?: break
            val next = grp.now.trim()
            if (next.isEmpty()) break
            curr = next
        }
        return ResolvedExitLeaf(clean, curr, nodeMap[curr]?.delay, nodeMap[curr]?.alive)
    }

    /**
     * Compact subtitle for one of the 4 rotary wheel stops (used by both in-app wheel & desktop widget).
     */
    fun wheelSubtitleFor(option: XFoldExitOption): String {
        val leaf = resolveLeaf(option.mihomoTarget)
        val delay = leaf.delayMs?.takeIf { it > 0 }
        return when (option) {
            XFoldExitOption.SMART -> {
                val winner = shortNodeName(leaf.leafName)
                when {
                    delay != null && winner.isNotBlank() -> "$winner · ${delay}ms"
                    delay != null -> "优选 · ${delay}ms"
                    else -> option.tagline
                }
            }
            else -> {
                val leafShort = shortNodeName(leaf.leafName)
                when {
                    delay != null && leafShort.isNotBlank() && leafShort != option.shortLabel -> "$leafShort · ${delay}ms"
                    delay != null -> "${delay}ms"
                    leaf.alive == false -> "线路离线"
                    leafShort.isNotBlank() -> leafShort
                    else -> option.tagline
                }
            }
        }
    }

    /**
     * Compact latency or tagline badge for side wheel slots.
     */
    fun wheelCompactLatencyFor(option: XFoldExitOption): String {
        val leaf = resolveLeaf(option.mihomoTarget)
        val delay = leaf.delayMs?.takeIf { it > 0 }
        return when {
            option == XFoldExitOption.SMART && delay != null -> "智能·${delay}ms"
            option == XFoldExitOption.SMART -> "自动分流"
            delay != null -> "${delay}ms"
            leaf.alive == false -> "离线"
            else -> option.tagline
        }
    }

    /**
     * Strict, deduplicated list of ALL controllable physical device selector groups (PrimaryPhone first).
     * Drops overly broad `智能分流` / `跟随默认规则` matches and ignores `*-模式` / `*-分流` / `*-测速` helpers,
     * then deduplicates aliases such as `MacBook` vs `设备-MacBook` (preferring canonical order or active rules).
     */
    fun allDeviceGroups(includeInfra: Boolean = false): List<ProxyGroupInfo> {
        val personalOrder = listOf(
            XFoldExitOption.XFOLD_GROUP_NAME,
            "Laptop-A",
            "设备-MacBook",
            "MiniPC-B",
            "iPhone",
        )
        val infraOrder = listOf(
            "设备-Repeater",
            "设备-Router",
        )
        val order = if (includeInfra) personalOrder + infraOrder else personalOrder
        val infraKeys = infraOrder.map { normalizedDeviceKey(it) }.toSet()
        val ruleProxies = rules.map { it.proxy.trim() }.toSet()
        val ignoredSuffixes = listOf("-模式", "-分流", "-测速", "-备用", "-容灾", "-规则", "-直连")

        val candidates = groups.filter { g ->
            if (!g.isSelectable) return@filter false
            if (ignoredSuffixes.any { g.name.endsWith(it) }) return@filter false
            val isExplicit = g.name in personalOrder ||
                g.name in infraOrder ||
                g.name.startsWith("设备-") ||
                g.name.startsWith("本机")
            if (!isExplicit) return@filter false
            if (!includeInfra && normalizedDeviceKey(g.name) in infraKeys) return@filter false
            true
        }

        // Deduplicate by normalized device identity (e.g. `MacBook` and `设备-MacBook`)
        val grouped = LinkedHashMap<String, ProxyGroupInfo>()
        for (g in candidates) {
            val key = normalizedDeviceKey(g.name)
            val existing = grouped[key]
            if (existing == null) {
                grouped[key] = g
            } else {
                val existingScore = deviceCandidateScore(existing, order, ruleProxies)
                val newScore = deviceCandidateScore(g, order, ruleProxies)
                if (newScore > existingScore) grouped[key] = g
            }
        }

        return grouped.values.sortedWith(
            compareBy<ProxyGroupInfo> { g ->
                val exact = order.indexOf(g.name)
                if (exact >= 0) exact
                else {
                    val nk = normalizedDeviceKey(g.name)
                    val byKey = order.indexOfFirst { normalizedDeviceKey(it) == nk }
                    if (byKey >= 0) byKey else 100
                }
            }.thenBy { friendlyDeviceName(it.name) },
        )
    }

    private fun deviceCandidateScore(g: ProxyGroupInfo, order: List<String>, ruleProxies: Set<String>): Int {
        var score = 0
        if (g.name in order) score += 100
        if (g.name in ruleProxies) score += 50
        if (g.now.isNotBlank()) score += 10
        score += g.all.size.coerceAtMost(9)
        return score
    }

    /**
     * Resolves a device group name to its LAN IP using Mihomo SrcIPCIDR rules first, then known defaults.
     */
    fun deviceIpFor(groupName: String): String {
        val clean = groupName.trim()
        val ipRegex = Regex("""(?:^|,)SrcIPCIDR,(\d+\.\d+\.\d+\.\d+)(?:/\d+)?""")
        for (r in rules) {
            if (r.proxy.trim() == clean) {
                val m = ipRegex.find(r.payload)
                if (m != null) return m.groupValues[1]
            }
        }
        return when (normalizedDeviceKey(clean)) {
            "primaryphone" -> "192.0.2.11"
            "laptop-a" -> "192.0.2.12"
            "macbook" -> "192.0.2.13"
            "minipc-b" -> "192.0.2.14"
            "iphone" -> "192.0.2.15"
            else -> ""
        }
    }

    /**
     * LAN device selector groups excluding the primary mobile device (deduplicated).
     */
    fun lanDeviceGroups(includeInfra: Boolean = false): List<ProxyGroupInfo> =
        allDeviceGroups(includeInfra).filter { it.name != XFoldExitOption.XFOLD_GROUP_NAME }

    /**
     * Streamlined primary routing / exit groups (hides redundant `*-线路`, `*-容灾`, and nested wrapper groups).
     */
    fun primaryRoutingGroups(): List<ProxyGroupInfo> {
        val priority = listOf(
            "🚀 节点选择",
            "智能",
            "区域A出口",
            "区域B出口",
            "区域C出口",
            "指定服务代理",
        )
        return priority.mapNotNull { groupMap[it] }
    }

    /**
     * Secondary / internal Mihomo groups (collapsed by default behind "高级 / 内部策略组").
     */
    fun advancedRoutingGroups(): List<ProxyGroupInfo> {
        val hiddenNames = allDeviceGroups(includeInfra = true).map { it.name }.toSet() +
            primaryRoutingGroups().map { it.name }.toSet() +
            setOf("GLOBAL", "DIRECT", "REJECT", "COMPATIBLE", "PASS", "PrimaryPhone-模式")
        return groups
            .filter { g -> g.name !in hiddenNames && !g.name.endsWith("-模式") }
            .sortedBy { it.name }
    }

    /**
     * Backwards-compatible union of core routing groups (primary first, then advanced).
     */
    fun coreRoutingGroups(): List<ProxyGroupInfo> = primaryRoutingGroups() + advancedRoutingGroups()

    /**
     * Flattens nested non-selectable Fallback/URLTest wrapper groups down to deduplicated leaf node names.
     */
    fun resolveLeafMembers(groupName: String): List<String> {
        val root = groupMap[groupName] ?: return emptyList()
        val out = LinkedHashSet<String>()
        val visited = mutableSetOf(groupName)

        fun visit(name: String, depth: Int) {
            if (depth > 8) return
            val clean = name.trim()
            if (clean.isEmpty()) return
            if (clean == "DIRECT" || clean == "REJECT" || nodeMap.containsKey(clean)) {
                out.add(clean)
                return
            }
            val sub = groupMap[clean]
            if (sub == null) {
                out.add(clean)
                return
            }
            // Keep selectable top-level subgroups if this is the main node selector, otherwise flatten wrappers
            if (groupName == "🚀 节点选择" && depth == 0 && sub.name in setOf("智能", "区域A出口", "区域B出口", "区域C出口")) {
                out.add(clean)
                return
            }
            if (!visited.add(clean)) return
            for (m in sub.all) visit(m, depth + 1)
        }

        for (m in root.all) visit(m, 0)
        return out.toList()
    }

    companion object {
        fun fromJson(raw: String): ProxyNetworkSnapshot? = runCatching {
            val root = JSONObject(raw)
            val gwObj = root.optJSONObject("gateway") ?: JSONObject()
            val tunObj = gwObj.optJSONObject("tun") ?: JSONObject()
            val gateway = ProxyGatewayInfo(
                version = gwObj.optString("version", "").takeIf { it != "null" }.orEmpty(),
                error = gwObj.optString("error", "").takeIf { it != "null" }.orEmpty(),
                mode = gwObj.optString("mode", "rule").takeIf { it != "null" && it.isNotBlank() } ?: "rule",
                mixedPort = gwObj.optInt("mixedPort", 0),
                allowLan = gwObj.optBoolean("allowLan", false),
                tunEnabled = tunObj.optBoolean("enable", false),
                tunDevice = tunObj.optString("device", "").takeIf { it != "null" }.orEmpty(),
                tunStack = tunObj.optString("stack", "").takeIf { it != "null" }.orEmpty(),
            )

            val proxiesWrap = root.optJSONObject("proxies") ?: JSONObject()
            val proxiesError = proxiesWrap.optString("error", "").takeIf { it != "null" }.orEmpty()
            val proxiesData = proxiesWrap.optJSONObject("data") ?: JSONObject()

            val groups = buildList {
                val arr = proxiesData.optJSONArray("groups") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i) ?: continue
                    val name = g.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val allArr = g.optJSONArray("all") ?: JSONArray()
                    val members = buildList {
                        for (j in 0 until allArr.length()) {
                            val m = allArr.optString(j, "").trim()
                            if (m.isNotEmpty()) add(m)
                        }
                    }
                    add(
                        ProxyGroupInfo(
                            name = name,
                            type = g.optString("type", ""),
                            now = g.optString("now", "").takeIf { it != "null" }.orEmpty(),
                            all = members,
                        ),
                    )
                }
            }

            val nodes = buildList {
                val arr = proxiesData.optJSONArray("nodes") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val n = arr.optJSONObject(i) ?: continue
                    val name = n.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val delay = if (n.isNull("delay")) null else n.optInt("delay", 0).takeIf { it > 0 }
                    val alive = if (n.isNull("alive")) null else n.optBoolean("alive")
                    add(
                        ProxyNodeInfo(
                            name = name,
                            type = n.optString("type", ""),
                            delay = delay,
                            alive = alive,
                            udp = n.optBoolean("udp", false),
                        ),
                    )
                }
            }

            val connWrap = root.optJSONObject("connections") ?: JSONObject()
            val connData = connWrap.optJSONObject("data") ?: JSONObject()
            val sources = buildList {
                val arr = connData.optJSONArray("sources") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val chainsArr = s.optJSONArray("chains") ?: JSONArray()
                    val topChain = chainsArr.optJSONObject(0)?.optString("chain", "").orEmpty()
                    add(
                        ProxySourceStat(
                            ip = s.optString("ip", "?"),
                            count = s.optInt("count", 0),
                            up = s.optLong("up", 0L),
                            down = s.optLong("down", 0L),
                            topChain = topChain,
                        ),
                    )
                }
            }
            val recent = buildList {
                val arr = connData.optJSONArray("recent") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    add(
                        ProxyRecentConnection(
                            id = c.optString("id", ""),
                            start = c.optString("start", ""),
                            source = c.optString("source", ""),
                            host = c.optString("host", ""),
                            port = c.optString("port", ""),
                            network = c.optString("network", ""),
                            chain = c.optString("chain", ""),
                            rule = c.optString("rule", ""),
                            up = c.optLong("up", 0L),
                            down = c.optLong("down", 0L),
                        ),
                    )
                }
            }
            val connections = ProxyConnectionsInfo(
                total = connData.optInt("total", 0),
                uploadTotal = connData.optLong("uploadTotal", 0L),
                downloadTotal = connData.optLong("downloadTotal", 0L),
                sources = sources,
                recent = recent,
            )

            val rules = buildList {
                val rulesData = root.optJSONObject("rules")?.optJSONArray("data") ?: JSONArray()
                for (i in 0 until rulesData.length()) {
                    val r = rulesData.optJSONObject(i) ?: continue
                    add(
                        ProxyRuleInfo(
                            type = r.optString("type", ""),
                            payload = r.optString("payload", ""),
                            proxy = r.optString("proxy", ""),
                        ),
                    )
                }
            }

            val fuseObj = root.optJSONObject("fuse") ?: JSONObject()
            val fuseState = fuseObj.optJSONObject("state")
            val fuse = ProxyFuseInfo(
                defaultGroup = fuseObj.optString("group", "").takeIf { it != "null" }.orEmpty(),
                active = fuseState != null,
                fusedGroup = fuseState?.optString("group", "").orEmpty(),
                previous = fuseState?.optString("previous", "").orEmpty(),
                target = fuseState?.optString("target", "").orEmpty(),
                at = fuseState?.optString("at", "").orEmpty(),
            )

            ProxyNetworkSnapshot(
                gateway = gateway,
                groups = groups,
                nodes = nodes,
                connections = connections,
                rules = rules,
                fuse = fuse,
                proxiesError = proxiesError,
            )
        }.getOrNull()

        fun normalizedDeviceKey(groupName: String): String {
            val clean = groupName.trim()
                .removePrefix("设备-")
                .removePrefix("本机")
                .replace(" ", "")
                .lowercase(Locale.US)
            return when {
                clean.contains("primaryphone") -> "primaryphone"
                clean.contains("minipc") -> "minipc-b"
                clean.contains("laptop") -> "laptop-a"
                clean.contains("macbook") -> "macbook"
                clean.contains("iphone") -> "iphone"
                clean.contains("repeater") || clean.contains("中继") -> "repeater"
                clean.contains("router") || clean.contains("网关") -> "router"
                else -> clean
            }
        }

        fun friendlyDeviceName(groupName: String): String = when (groupName) {
            "MiniPC-B" -> "MiniPC"
            "设备-MacBook" -> "MacBook"
            "设备-Repeater" -> "WiFi 中继"
            "设备-Router" -> "主网关"
            else -> groupName.removePrefix("设备-")
        }

        fun friendlyExitChip(member: String): String = when (member) {
            "区域A出口" -> "区域A"
            "区域B出口" -> "区域B"
            "区域C出口" -> "区域C"
            "智能分流" -> "智能"
            "跟随默认规则" -> "默认"
            "DIRECT" -> "直连"
            "REJECT" -> "拦截"
            else -> member
        }

        fun shortNodeName(nodeName: String): String {
            val clean = nodeName.trim()
            if (clean.isEmpty()) return ""
            return clean
                .replace("区域A-QUIC-", "QUIC·")
                .replace("区域A-中转-", "中转·")
                .replace("区域C-中转-", "CDN·")
                .replace("区域C-CDN-", "CDN·")
                .replace("区域B-CDN-", "CDN·")
                .replace("边缘", "边缘")
                .take(14)
        }

        fun friendlySourceLabel(ip: String): String = when (ip.trim()) {
            "192.0.2.11" -> "PrimaryPhone ($ip)"
            "192.0.2.12" -> "Laptop-A ($ip)"
            "192.0.2.13" -> "MacBook ($ip)"
            "192.0.2.14" -> "MiniPC-B ($ip)"
            "192.0.2.15" -> "iPhone ($ip)"
            "192.0.2.10" -> "NAS ($ip)"
            else -> ip
        }

        fun formatBytes(bytes: Long): String {
            val b = bytes.coerceAtLeast(0L)
            return when {
                b >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", b / 1_073_741_824.0)
                b >= 1_048_576L -> String.format(Locale.US, "%.1f MB", b / 1_048_576.0)
                b >= 1024L -> String.format(Locale.US, "%.0f KB", b / 1024.0)
                else -> "${b} B"
            }
        }
    }
}
