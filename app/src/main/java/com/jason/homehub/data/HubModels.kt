package com.jason.homehub.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class TaskItem(
    val id: String,
    val title: String,
    val state: String,
    val priority: Int,
    val version: Int,
    val slot: String,
    val dueLabel: String,
    val nextAction: String,
    val lastNote: String,
) {
    val priorityLabel: String
        get() = when (priority.coerceIn(0, 4)) {
            0 -> "最高"
            1 -> "高"
            2 -> "普通"
            3 -> "低"
            else -> "最低"
        }

    companion object {
        fun fromJson(obj: JSONObject?): TaskItem? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            return TaskItem(
                id = id,
                title = obj.optString("title", ""),
                state = obj.optString("state", "READY"),
                priority = obj.optInt("priority", 2),
                version = obj.optInt("version", 1),
                slot = obj.optString("slot", ""),
                dueLabel = obj.optString("due_label", ""),
                nextAction = obj.optString("next_action", ""),
                lastNote = obj.optString("last_note", ""),
            )
        }
    }
}

data class PendingDeliverable(
    val id: String,
    val taskId: String,
    val taskTitle: String,
    val title: String,
    val revision: Int,
    val status: String,
    val reviewStatus: String,
    val reviewVerdict: String,
    val artifactUrl: String,
    val bossWhy: String,
    val bossWhat: String,
    val bossBlocker: String,
    val bossVerify: String,
) {
    val displayTitle: String get() = taskTitle.ifBlank { title }
    val hasBrief: Boolean get() = bossWhy.isNotBlank() || bossWhat.isNotBlank() || bossVerify.isNotBlank()
    val verdictBadge: String
        get() = when (reviewVerdict.lowercase(Locale.US)) {
            "approved" -> "审核通过"
            "conditional" -> "有条件通过"
            "rejected" -> "审核打回"
            else -> when (reviewStatus.lowercase(Locale.US)) {
                "passed" -> "审核通过"
                "pending" -> "审核中"
                else -> "待验收"
            }
        }

    companion object {
        fun fromJson(obj: JSONObject?): PendingDeliverable? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            return PendingDeliverable(
                id = id,
                taskId = obj.optString("task_id", ""),
                taskTitle = obj.optString("task_title", ""),
                title = obj.optString("title", ""),
                revision = obj.optInt("revision", 1),
                status = obj.optString("status", ""),
                reviewStatus = obj.optString("review_status", ""),
                reviewVerdict = obj.optString("review_verdict", ""),
                artifactUrl = obj.optString("artifact_url", ""),
                bossWhy = obj.optString("boss_why", ""),
                bossWhat = obj.optString("boss_what", ""),
                bossBlocker = obj.optString("boss_blocker", ""),
                bossVerify = obj.optString("boss_verify", ""),
            )
        }
    }
}

data class PendingApproval(
    val id: String,
    val taskId: String,
    val taskTitle: String,
    val requestedBy: String,
    val toolName: String,
    val summary: String,
    val details: String,
) {
    companion object {
        fun fromJson(obj: JSONObject?): PendingApproval? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            return PendingApproval(
                id = id,
                taskId = obj.optString("task_id", ""),
                taskTitle = obj.optString("task_title", ""),
                requestedBy = obj.optString("requested_by", ""),
                toolName = obj.optString("tool_name", ""),
                summary = obj.optString("summary", ""),
                details = obj.optString("details", ""),
            )
        }
    }
}

data class PendingHumanAction(
    val id: String,
    val taskId: String,
    val taskTitle: String,
    val kind: String,
    val urgency: String,
    val summary: String,
    val question: String,
) {
    companion object {
        fun fromJson(obj: JSONObject?): PendingHumanAction? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            return PendingHumanAction(
                id = id,
                taskId = obj.optString("task_id", ""),
                taskTitle = obj.optString("task_title", ""),
                kind = obj.optString("kind", ""),
                urgency = obj.optString("urgency", "notify"),
                summary = obj.optString("summary", ""),
                question = obj.optString("question", ""),
            )
        }
    }
}

data class TriageRecommendation(
    val deliverableId: String,
    val action: String,
    val targetTaskId: String,
    val reason: String,
) {
    val actionLabel: String
        get() = when (action) {
            "supersede" -> "归档（已覆盖）"
            "merge" -> "合流到后续单"
            "accept" -> "直接签收"
            else -> "保留人工核验"
        }

    companion object {
        fun fromJson(obj: JSONObject?): TriageRecommendation? {
            if (obj == null) return null
            val did = obj.optString("deliverable_id", "").trim()
            if (did.isEmpty()) return null
            return TriageRecommendation(
                deliverableId = did,
                action = obj.optString("action", "keep"),
                targetTaskId = obj.optString("target_task_id", ""),
                reason = obj.optString("reason", ""),
            )
        }
    }
}

data class TriageReport(
    val id: String,
    val status: String,
    val summary: String,
    val recommendations: List<TriageRecommendation>,
) {
    companion object {
        fun fromJson(obj: JSONObject?): TriageReport? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            val arr = obj.optJSONArray("recommendations")
            val recs = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        TriageRecommendation.fromJson(arr.optJSONObject(i))?.let { add(it) }
                    }
                }
            }
            return TriageReport(
                id = id,
                status = obj.optString("status", ""),
                summary = obj.optString("summary", ""),
                recommendations = recs,
            )
        }
    }
}

data class MergeTarget(
    val id: String,
    val title: String,
    val state: String,
) {
    companion object {
        fun fromJson(obj: JSONObject?): MergeTarget? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            return MergeTarget(id, obj.optString("title", ""), obj.optString("state", ""))
        }
    }
}

data class HubCounts(
    val doing: Int = 0,
    val needsMe: Int = 0,
    val stale: Int = 0,
    val dueThisWeek: Int = 0,
    val activeNext: Int = 0,
    val deferred: Int = 0,
    val pendingDeliverables: Int = 0,
    val pendingApprovals: Int = 0,
    val pendingHumanActions: Int = 0,
    val unknownOutcomes: Int = 0,
) {
    val totalBossPending: Int get() = pendingDeliverables + pendingApprovals + pendingHumanActions

    companion object {
        fun fromJson(obj: JSONObject?): HubCounts {
            if (obj == null) return HubCounts()
            return HubCounts(
                doing = obj.optInt("doing", 0),
                needsMe = obj.optInt("needs_me", 0),
                stale = obj.optInt("stale", 0),
                dueThisWeek = obj.optInt("due_this_week", 0),
                activeNext = obj.optInt("active_next", 0),
                deferred = obj.optInt("deferred", 0),
                pendingDeliverables = obj.optInt("pending_deliverables", 0),
                pendingApprovals = obj.optInt("pending_approvals", 0),
                pendingHumanActions = obj.optInt("pending_human_actions", 0),
                unknownOutcomes = obj.optInt("unknown_outcomes", 0),
            )
        }
    }
}

data class HubSnapshot(
    val now: String = "",
    val nowSlot: TaskItem? = null,
    val nextItems: List<TaskItem> = emptyList(),
    val deferredItems: List<TaskItem> = emptyList(),
    val pendingDeliverables: List<PendingDeliverable> = emptyList(),
    val pendingApprovals: List<PendingApproval> = emptyList(),
    val pendingHumanActions: List<PendingHumanAction> = emptyList(),
    val triage: TriageReport? = null,
    val mergeTargets: List<MergeTarget> = emptyList(),
    val counts: HubCounts = HubCounts(),
) {
    companion object {
        private fun <T> parseList(arr: JSONArray?, mapper: (JSONObject?) -> T?): List<T> = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    mapper(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        }

        fun fromJson(raw: String): HubSnapshot? = runCatching {
            val root = JSONObject(raw)
            val target = if (root.has("today") && !root.isNull("today")) root.getJSONObject("today") else root
            HubSnapshot(
                now = target.optString("now", ""),
                nowSlot = TaskItem.fromJson(target.optJSONObject("now_slot")),
                nextItems = parseList(target.optJSONArray("next_items"), TaskItem::fromJson),
                deferredItems = parseList(target.optJSONArray("deferred_items"), TaskItem::fromJson),
                pendingDeliverables = parseList(target.optJSONArray("pending_deliverables"), PendingDeliverable::fromJson),
                pendingApprovals = parseList(target.optJSONArray("pending_approvals"), PendingApproval::fromJson),
                pendingHumanActions = parseList(target.optJSONArray("pending_human_actions"), PendingHumanAction::fromJson),
                triage = TriageReport.fromJson(target.optJSONObject("triage")),
                mergeTargets = parseList(target.optJSONArray("merge_targets"), MergeTarget::fromJson),
                counts = HubCounts.fromJson(target.optJSONObject("counts")),
            )
        }.getOrNull()
    }
}

// --- Agent Console & Proxy Models ---

data class AgentInfo(val id: String, val name: String, val live: Boolean)

data class UsageTotals(
    val calls: Int = 0,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val cacheReadTokens: Long = 0L,
    val cost: Double = 0.0,
) {
    val cacheHitRate: Int
        get() {
            val denom = inputTokens + cacheReadTokens
            return if (denom <= 0L) 0 else ((cacheReadTokens * 100L) / denom).toInt().coerceIn(0, 100)
        }
}

data class DiagGroup(val tool: String, val signature: String, val count: Int, val lastAt: Long)

data class NetworkInfo(
    val version: String = "",
    val mode: String = "",
    val tunEnabled: Boolean = false,
    val containerCount: Int = 0,
    val proxyCount: Int = 0,
    val error: String? = null,
)

data class StatebarEntry(
    val category: String,
    val key: String,
    val value: String,
    val status: String,
)

data class NutritionDaySummary(
    val date: String,
    val intakeKcal: Int,
    val targetTdee: Int,
    val weightKg: Double,
    val sleepHours: Double,
    val steps: Int,
)

data class ObservabilitySnapshot(
    val activeStates: List<StatebarEntry> = emptyList(),
    val statebarTotalEvents: Int = 0,
    val todayNutrition: NutritionDaySummary? = null,
    val memoryTotal: Int = 0,
    val toolsCount: Int = 0,
    val skillsCount: Int = 0,
    val activeModel: String = "",
)

data class AgentOverview(
    val agentId: String = "primary",
    val agents: List<AgentInfo> = emptyList(),
    val todayUsage: UsageTotals = UsageTotals(),
    val weekUsage: UsageTotals = UsageTotals(),
    val diagGroups: List<DiagGroup> = emptyList(),
    val diagTotalCount: Int = 0,
    val network: NetworkInfo = NetworkInfo(),
    val statebarText: String = "",
    val statebarAt: String = "",
    val observability: ObservabilitySnapshot? = null,
) {
    val activeAgent: AgentInfo? get() = agents.firstOrNull { it.id == agentId } ?: primaryAgent
    val primaryAgent: AgentInfo? get() = agents.firstOrNull { it.live } ?: agents.firstOrNull()

    /**
     * Active repeated tool errors within the last 24h after the user's last acknowledgment.
     * Prevents ancient historical errors or 1-off self-corrected LLM argument typos from inflating the Architecture badge.
     */
    fun activeRecentDiagAlerts(ackAtMs: Long, nowMs: Long = System.currentTimeMillis()): List<DiagGroup> {
        val cutoff = maxOf(ackAtMs, nowMs - 24L * 3600L * 1000L)
        return diagGroups.filter { it.lastAt > cutoff && it.count >= 2 }
    }
}

data class DeviceAgentStatus(
    val principalId: String,
    val displayName: String,
    val client: String,
    val device: String,
    val online: Boolean,
    val runnerStatus: String,
    val wakeEnabled: Boolean,
    val lastSeenAt: String,
    val activeTaskId: String,
    val activeTaskTitle: String,
    val isReviewer: Boolean,
    val lastNote: String,
)

data class DeviceGroup(
    val name: String,
    val onlineCount: Int,
    val totalCount: Int,
    val agents: List<DeviceAgentStatus>,
)

data class LoopStage(
    val id: String,
    val title: String,
    val owner: String,
    val count: Int,
    val status: String,
    val detail: String,
)

data class LoopBlocker(
    val wakeId: String = "",
    val kind: String,
    val where: String,
    val taskId: String,
    val title: String,
    val reason: String,
    val at: String,
)

data class ReviewerStats(
    val online: Boolean = false,
    val pendingQueue: Int = 0,
    val passed7d: Int = 0,
    val conditional7d: Int = 0,
    val rejected7d: Int = 0,
    val latestAt: String = "",
    val agents: List<DeviceAgentStatus> = emptyList(),
)

data class NasServiceStatus(
    val id: String,
    val label: String,
    val port: Int,
    val online: Boolean,
    val latencyMs: Int,
)

data class ErrandTenantStatus(
    val scope: String,
    val label: String,
    val desktopConfigured: Boolean,
    val desktopReady: Boolean,
    val browserInitialized: Boolean,
    val browserReady: Boolean,
    val active: Boolean,
    val viewerPath: String? = null,
    val viewerAvailable: Boolean = false,
)

data class CompanionStatus(
    val id: String,
    val name: String,
    val live: Boolean,
    val running: Boolean = false,
    val queued: Int = 0,
    val model: String = "",
    val line: String = "",
    val error: String? = null,
)

data class ErrandActiveJob(
    val id: String,
    val task: String,
    val status: String,
    val summary: String,
)

data class ErrandSpecialistStatus(
    val online: Boolean = false,
    val model: String = "",
    val thinkingLevel: String = "",
    val activeJob: ErrandActiveJob? = null,
    val tenants: List<ErrandTenantStatus> = emptyList(),
    val error: String? = null,
)

data class VaultStatus(
    val initialized: Boolean = false,
    val unlocked: Boolean = false,
    val count: Int = 0,
    val error: String? = null,
)

data class SpecialistsSnapshot(
    val errand: ErrandSpecialistStatus = ErrandSpecialistStatus(),
    val vault: VaultStatus = VaultStatus(),
    val companions: List<CompanionStatus> = emptyList(),
) {
    companion object {
        fun fromJson(raw: String?): SpecialistsSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                val eObj = root.optJSONObject("errand")
                val jobObj = eObj?.optJSONObject("activeJob")
                val activeJob = if (jobObj != null && jobObj.optString("task", "").isNotBlank()) {
                    ErrandActiveJob(
                        id = jobObj.optString("id", ""),
                        task = jobObj.optString("task", ""),
                        status = jobObj.optString("status", ""),
                        summary = jobObj.optString("summary", ""),
                    )
                } else null
                val tArr = eObj?.optJSONArray("tenants")
                val tenants = buildList {
                    if (tArr != null) {
                        for (i in 0 until tArr.length()) {
                            val t = tArr.optJSONObject(i) ?: continue
                            val vp = t.optString("viewerPath", t.optString("viewer", ""))
                                .takeIf { it.isNotBlank() && it != "null" }
                            add(
                                ErrandTenantStatus(
                                    scope = t.optString("scope", ""),
                                    label = t.optString("label", t.optString("scope", "")),
                                    desktopConfigured = t.optBoolean("desktopConfigured", false),
                                    desktopReady = t.optBoolean("desktopReady", false),
                                    browserInitialized = t.optBoolean("browserInitialized", false),
                                    browserReady = t.optBoolean("browserReady", false),
                                    active = t.optBoolean("active", false),
                                    viewerPath = vp,
                                    viewerAvailable = t.optBoolean("viewerAvailable", vp != null),
                                ),
                            )
                        }
                    }
                }
                val errand = ErrandSpecialistStatus(
                    online = eObj?.optBoolean("online", false) ?: false,
                    model = eObj?.optString("model", "").orEmpty(),
                    thinkingLevel = eObj?.optString("thinkingLevel", "").orEmpty(),
                    activeJob = activeJob,
                    tenants = tenants,
                    error = eObj?.optString("error")?.takeIf { it.isNotBlank() && it != "null" },
                )
                val vObj = root.optJSONObject("vault")
                val vault = VaultStatus(
                    initialized = vObj?.optBoolean("initialized", false) ?: false,
                    unlocked = vObj?.optBoolean("unlocked", false) ?: false,
                    count = vObj?.optInt("count", 0) ?: 0,
                    error = vObj?.optString("error")?.takeIf { it.isNotBlank() && it != "null" },
                )
                val cArr = root.optJSONArray("companions")
                val companions = buildList {
                    if (cArr != null) {
                        for (i in 0 until cArr.length()) {
                            val c = cArr.optJSONObject(i) ?: continue
                            val cid = c.optString("id", "").trim()
                            if (cid.isEmpty()) continue
                            add(
                                CompanionStatus(
                                    id = cid,
                                    name = c.optString("name", cid).ifBlank { cid },
                                    live = c.optBoolean("live", false),
                                    running = c.optBoolean("running", false),
                                    queued = c.optInt("queued", 0),
                                    model = c.optString("model", "").takeIf { it != "null" }.orEmpty(),
                                    line = c.optString("line", "").takeIf { it != "null" }.orEmpty(),
                                    error = c.optString("error", "").takeIf { it.isNotBlank() && it != "null" },
                                ),
                            )
                        }
                    }
                }
                SpecialistsSnapshot(errand, vault, companions)
            }.getOrNull()
        }
    }
}

data class DeskflowNodeStatus(
    val device: String,
    val coreUp: Boolean,
    val daemonUp: Boolean,
    val bridgeUp: Boolean,
    val peerConnected: Boolean,
    val role: String,
    val peerIp: String,
    val version: String,
)

data class DeskflowLinkStatus(
    val available: Boolean = false,
    val linked: Boolean = false,
    val status: String = "unknown",
    val summary: String = "",
    val nodes: List<DeskflowNodeStatus> = emptyList(),
)

data class ArchitectureSnapshot(
    val devices: List<DeviceGroup> = emptyList(),
    val loopStages: List<LoopStage> = emptyList(),
    val blockers: List<LoopBlocker> = emptyList(),
    val reviewer: ReviewerStats = ReviewerStats(),
    val nasServices: List<NasServiceStatus> = emptyList(),
    val specialists: SpecialistsSnapshot? = null,
    val deskflow: DeskflowLinkStatus? = null,
) {
    companion object {
        private fun parseAgent(o: JSONObject?): DeviceAgentStatus? {
            if (o == null) return null
            val pid = o.optString("principal_id", "").trim()
            if (pid.isEmpty()) return null
            return DeviceAgentStatus(
                principalId = pid,
                displayName = o.optString("display_name", pid),
                client = o.optString("client", ""),
                device = o.optString("device", ""),
                online = o.optBoolean("online", false),
                runnerStatus = o.optString("runner_status", "offline"),
                wakeEnabled = o.optBoolean("wake_enabled", false),
                lastSeenAt = o.optString("last_seen_at", ""),
                activeTaskId = o.optString("active_task_id", ""),
                activeTaskTitle = o.optString("active_task_title", ""),
                isReviewer = o.optBoolean("is_reviewer", false),
                lastNote = o.optString("last_note", ""),
            )
        }

        fun fromJson(archRaw: String?, sysRaw: String?, specialistsRaw: String? = null): ArchitectureSnapshot {
            val root = runCatching { if (!archRaw.isNullOrBlank()) JSONObject(archRaw) else null }.getOrNull()
            val devices = buildList {
                val arr = root?.optJSONArray("devices")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val d = arr.optJSONObject(i) ?: continue
                        val agArr = d.optJSONArray("agents")
                        val ags = buildList {
                            if (agArr != null) {
                                for (j in 0 until agArr.length()) parseAgent(agArr.optJSONObject(j))?.let { add(it) }
                            }
                        }
                        add(DeviceGroup(d.optString("name", ""), d.optInt("online_count", 0), d.optInt("total_count", ags.size), ags))
                    }
                }
            }
            val stages = buildList {
                val arr = root?.optJSONArray("loop_stages")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optJSONObject(i) ?: continue
                        add(
                            LoopStage(
                                id = s.optString("id", ""),
                                title = s.optString("title", ""),
                                owner = s.optString("owner", ""),
                                count = s.optInt("count", 0),
                                status = s.optString("status", "ok"),
                                detail = s.optString("detail", ""),
                            ),
                        )
                    }
                }
            }
            val blockers = buildList {
                val arr = root?.optJSONArray("blockers")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val b = arr.optJSONObject(i) ?: continue
                        add(
                            LoopBlocker(
                                wakeId = b.optString("wake_id", ""),
                                kind = b.optString("kind", ""),
                                where = b.optString("where", ""),
                                taskId = b.optString("task_id", ""),
                                title = b.optString("title", ""),
                                reason = b.optString("reason", ""),
                                at = b.optString("at", ""),
                            ),
                        )
                    }
                }
            }
            val revObj = root?.optJSONObject("reviewer")
            val revAgents = buildList {
                val arr = revObj?.optJSONArray("agents")
                if (arr != null) {
                    for (i in 0 until arr.length()) parseAgent(arr.optJSONObject(i))?.let { add(it) }
                }
            }
            val rev = ReviewerStats(
                online = revObj?.optBoolean("online", false) ?: false,
                pendingQueue = revObj?.optInt("pending_queue", 0) ?: 0,
                passed7d = revObj?.optInt("passed_7d", 0) ?: 0,
                conditional7d = revObj?.optInt("conditional_7d", 0) ?: 0,
                rejected7d = revObj?.optInt("rejected_7d", 0) ?: 0,
                latestAt = revObj?.optString("latest_at", "").orEmpty(),
                agents = revAgents,
            )
            val nasServices = buildList {
                val sRoot = runCatching { if (!sysRaw.isNullOrBlank()) JSONObject(sysRaw) else null }.getOrNull()
                val arr = sRoot?.optJSONArray("services")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optJSONObject(i) ?: continue
                        add(
                            NasServiceStatus(
                                id = s.optString("id", ""),
                                label = s.optString("label", ""),
                                port = s.optInt("port", 0),
                                online = s.optBoolean("online", false),
                                latencyMs = s.optInt("latency_ms", 0),
                            ),
                        )
                    }
                }
            }
            val dfObj = root?.optJSONObject("deskflow")
            val deskflow = if (dfObj != null) {
                val nArr = dfObj.optJSONArray("nodes")
                val nodes = buildList {
                    if (nArr != null) {
                        for (i in 0 until nArr.length()) {
                            val n = nArr.optJSONObject(i) ?: continue
                            add(
                                DeskflowNodeStatus(
                                    device = n.optString("device", ""),
                                    coreUp = n.optBoolean("core_up", false),
                                    daemonUp = n.optBoolean("daemon_up", false),
                                    bridgeUp = n.optBoolean("bridge_up", false),
                                    peerConnected = n.optBoolean("peer_connected", false),
                                    role = n.optString("role", ""),
                                    peerIp = n.optString("peer_ip", ""),
                                    version = n.optString("version", ""),
                                ),
                            )
                        }
                    }
                }
                DeskflowLinkStatus(
                    available = dfObj.optBoolean("available", false),
                    linked = dfObj.optBoolean("linked", false),
                    status = dfObj.optString("status", "unknown"),
                    summary = dfObj.optString("summary", ""),
                    nodes = nodes,
                )
            } else null
            return ArchitectureSnapshot(devices, stages, blockers, rev, nasServices, SpecialistsSnapshot.fromJson(specialistsRaw), deskflow)
        }
    }
}

data class AgentManageTab(val id: String, val label: String)

val AGENT_MANAGE_TABS = listOf(
    AgentManageTab("models", "模型"),
    AgentManageTab("usage", "用量"),
    AgentManageTab("diagnostics", "报错"),
    AgentManageTab("audit", "改动与睡眠"),
    AgentManageTab("network", "网络"),
    AgentManageTab("vault", "保险柜"),
    AgentManageTab("artifacts", "产物"),
    AgentManageTab("mounts", "内核"),
)

fun proxyModeZh(mode: String): String = when (mode.lowercase(Locale.US)) {
    "rule" -> "规则"
    "global" -> "全局"
    "direct" -> "直连"
    else -> mode.ifBlank { "未知" }
}

fun nextProxyMode(current: String): String = when (current.lowercase(Locale.US)) {
    "rule" -> "global"
    "global" -> "direct"
    else -> "rule"
}
