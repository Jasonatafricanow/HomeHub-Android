package com.jason.homehub.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ChatAgent(
    val id: String,
    val name: String,
    val live: Boolean,
    val model: String = "",
    val running: Boolean = false,
    val queued: Int = 0,
)

data class ChatSessionSummary(
    val id: String,
    val title: String,
    val started: String,
    val modified: String,
    val messages: Int,
) {
    companion object {
        fun fromJson(obj: JSONObject?): ChatSessionSummary? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            return ChatSessionSummary(
                id = id,
                title = obj.optString("title", "").trim().ifBlank { "未命名会话" },
                started = obj.optString("started", ""),
                modified = obj.optString("modified", ""),
                messages = obj.optInt("messages", 0),
            )
        }
    }
}

data class ChatToolResult(
    val text: String,
    val isError: Boolean,
    val durationMs: Long?,
    val images: Int = 0,
    val entryId: String = "",
)

sealed class ChatStepPart {
    data class Text(val text: String) : ChatStepPart()
    data class Thinking(val text: String) : ChatStepPart()
    data class Tool(
        val callId: String,
        val name: String,
        val argsSummary: String,
        val result: ChatToolResult?,
    ) : ChatStepPart()
}

data class ChatSentFile(
    val kind: String, // "photo" | "document" | "voice"
    val path: String,
    val name: String,
    val caption: String?,
)

data class ChatErrandReport(val kind: String, val text: String, val at: String)

data class ChatErrandUsage(
    val calls: Int,
    val tools: Int,
    val cost: Double,
    val maxSteps: Int?,
    val maxUsd: Double?,
)

data class ChatReceiptItem(val name: String, val amount: String)

data class ChatReceipt(
    val button: String,
    val items: List<ChatReceiptItem>,
    val moreCount: Int,
    val amount: String?,
    val total: String?,
)

data class ChatViewerUrl(
    val label: String,
    val url: String,
)

data class VaultFulfillResult(
    val label: String,
    val tail: String?,
    val saved: Boolean,
)

sealed class ChatCard {
    abstract val cardId: String
    abstract val status: String
    abstract val createdAt: String
    abstract val updatedAt: String

    data class Errand(
        override val cardId: String,
        val errandId: String,
        val task: String,
        val model: String?,
        override val status: String,
        val summary: String?,
        val detail: String?,
        val reports: List<ChatErrandReport>,
        val usage: ChatErrandUsage?,
        val costLine: String?,
        override val createdAt: String = "",
        override val updatedAt: String = "",
    ) : ChatCard() {
        val isActive: Boolean
            get() = status in setOf("running", "starting", "waiting", "question", "blocked")
    }

    data class Approval(
        override val cardId: String,
        val approvalId: String,
        val approvalKind: String, // "card" | "pay"
        override val status: String,
        val host: String,
        val tail: String?,
        val label: String?,
        val owner: String?,
        val receipt: ChatReceipt?,
        val resolvedBy: String?,
        val disclaimer: String? = null,
        val screenshotPath: String? = null,
        val expiresAt: String? = null,
        override val createdAt: String = "",
        override val updatedAt: String = "",
    ) : ChatCard()

    data class SecretAsk(
        override val cardId: String,
        val requestId: String,
        val secretKind: String, // "card" | "login"
        val label: String,
        val reason: String,
        val host: String?,
        override val status: String,
        val tail: String?,
        val owner: String? = null,
        val canSave: Boolean = false,
        val saved: Boolean? = null,
        val expiresAt: String? = null,
        override val createdAt: String = "",
        override val updatedAt: String = "",
    ) : ChatCard()

    data class Takeover(
        override val cardId: String,
        val takeoverId: String,
        val tool: String,
        override val status: String,
        val reason: String?,
        val primaryViewerUrl: String?,
        val viewerUrls: List<ChatViewerUrl> = emptyList(),
        val screenshotPath: String? = null,
        val resolvedBy: String? = null,
        val expiresAt: String? = null,
        override val createdAt: String = "",
        override val updatedAt: String = "",
    ) : ChatCard()

    data class WorkBenchConfirm(
        override val cardId: String,
        val confirmId: String,
        val action: String, // "dispatch" | "complete" | "merge_tasks" | "kill" | "high_risk_change"
        val actionLabel: String,
        val summary: String,
        val targetLabel: String?,
        val executorLabel: String?,
        val executorOnline: Boolean?,
        val reason: String?,
        val warning: String?,
        val taskId: String?,
        override val status: String, // "pending" | "confirmed" | "cancelled" | "failed" | "expired"
        val resolvedBy: String?,
        val resultText: String?,
        val expiresAt: String?,
        override val createdAt: String = "",
        override val updatedAt: String = "",
    ) : ChatCard()

    companion object {
        fun fromJson(obj: JSONObject?): ChatCard? {
            if (obj == null) return null
            val cardId = obj.optString("cardId", "").trim()
            val kind = obj.optString("kind", "").trim()
            if (cardId.isEmpty() || kind.isEmpty()) return null
            val status = obj.optString("status", "pending")
            val createdAt = obj.optString("createdAt", "").takeIf { it != "null" }.orEmpty()
            val updatedAt = obj.optString("updatedAt", "").takeIf { it != "null" }.orEmpty()
            return when (kind) {
                "errand" -> {
                    val repArr = obj.optJSONArray("reports")
                    val reports = buildList {
                        if (repArr != null) {
                            for (i in 0 until repArr.length()) {
                                val r = repArr.optJSONObject(i) ?: continue
                                add(
                                    ChatErrandReport(
                                        kind = r.optString("kind", "step"),
                                        text = r.optString("text", ""),
                                        at = r.optString("at", ""),
                                    ),
                                )
                            }
                        }
                    }
                    val uObj = obj.optJSONObject("usage")
                    val usage = if (uObj != null) {
                        ChatErrandUsage(
                            calls = uObj.optInt("calls", 0),
                            tools = uObj.optInt("tools", 0),
                            cost = uObj.optDouble("cost", 0.0),
                            maxSteps = if (uObj.has("maxSteps") && !uObj.isNull("maxSteps")) uObj.optInt("maxSteps") else null,
                            maxUsd = if (uObj.has("maxUsd") && !uObj.isNull("maxUsd")) uObj.optDouble("maxUsd") else null,
                        )
                    } else null
                    Errand(
                        cardId = cardId,
                        errandId = obj.optString("errandId", ""),
                        task = obj.optString("task", "差事"),
                        model = obj.optString("model", "").takeIf { it.isNotBlank() && it != "null" },
                        status = status,
                        summary = obj.optString("summary", "").takeIf { it.isNotBlank() && it != "null" },
                        detail = obj.optString("detail", "").takeIf { it.isNotBlank() && it != "null" },
                        reports = reports,
                        usage = usage,
                        costLine = obj.optString("costLine", "").takeIf { it.isNotBlank() && it != "null" },
                        createdAt = createdAt,
                        updatedAt = updatedAt,
                    )
                }
                "approval" -> {
                    val rObj = obj.optJSONObject("receipt")
                    val receipt = if (rObj != null) {
                        val iArr = rObj.optJSONArray("items")
                        val items = buildList {
                            if (iArr != null) {
                                for (i in 0 until iArr.length()) {
                                    val it = iArr.optJSONObject(i) ?: continue
                                    add(ChatReceiptItem(it.optString("name", ""), it.optString("amount", "")))
                                }
                            }
                        }
                        ChatReceipt(
                            button = rObj.optString("button", ""),
                            items = items,
                            moreCount = rObj.optInt("moreCount", 0),
                            amount = rObj.optString("amount", "").takeIf { it.isNotBlank() && it != "null" },
                            total = rObj.optString("total", "").takeIf { it.isNotBlank() && it != "null" },
                        )
                    } else null
                    Approval(
                        cardId = cardId,
                        approvalId = obj.optString("approvalId", ""),
                        approvalKind = obj.optString("approvalKind", "pay"),
                        status = status,
                        host = obj.optString("host", ""),
                        tail = obj.optString("tail", "").takeIf { it.isNotBlank() && it != "null" },
                        label = obj.optString("label", "").takeIf { it.isNotBlank() && it != "null" },
                        owner = obj.optString("owner", "").takeIf { it.isNotBlank() && it != "null" },
                        receipt = receipt,
                        resolvedBy = obj.optString("resolvedBy", "").takeIf { it.isNotBlank() && it != "null" },
                        disclaimer = obj.optString("disclaimer", "").takeIf { it.isNotBlank() && it != "null" },
                        screenshotPath = obj.optString("screenshotPath", "").takeIf { it.isNotBlank() && it != "null" },
                        expiresAt = obj.optString("expiresAt", "").takeIf { it.isNotBlank() && it != "null" },
                        createdAt = createdAt,
                        updatedAt = updatedAt,
                    )
                }
                "secret_ask" -> SecretAsk(
                    cardId = cardId,
                    requestId = obj.optString("requestId", ""),
                    secretKind = obj.optString("secretKind", obj.optString("askKind", "login")).ifBlank { "login" },
                    label = obj.optString("label", "安全凭据"),
                    reason = obj.optString("reason", ""),
                    host = obj.optString("host", "").takeIf { it.isNotBlank() && it != "null" },
                    status = status,
                    tail = obj.optString("tail", "").takeIf { it.isNotBlank() && it != "null" },
                    owner = obj.optString("owner", "").takeIf { it.isNotBlank() && it != "null" },
                    canSave = obj.optBoolean("can_save", obj.optBoolean("canSave", false)),
                    saved = if (obj.has("saved") && !obj.isNull("saved")) obj.optBoolean("saved") else null,
                    expiresAt = obj.optString("expires_at", obj.optString("expiresAt", "")).takeIf { it.isNotBlank() && it != "null" },
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                )
                "computer_takeover" -> {
                    val vArr = obj.optJSONArray("viewerUrls")
                    val viewers = buildList {
                        if (vArr != null) {
                            for (i in 0 until vArr.length()) {
                                val v = vArr.optJSONObject(i) ?: continue
                                val u = v.optString("url", "").takeIf { it.isNotBlank() && it != "null" } ?: continue
                                val lbl = v.optString("label", "").takeIf { it.isNotBlank() && it != "null" } ?: "打开画面"
                                add(ChatViewerUrl(lbl, u))
                            }
                        }
                    }
                    val url = viewers.firstOrNull()?.url
                    Takeover(
                        cardId = cardId,
                        takeoverId = obj.optString("takeoverId", ""),
                        tool = obj.optString("tool", "agent_desktop"),
                        status = status,
                        reason = obj.optString("reason", "").takeIf { it.isNotBlank() && it != "null" },
                        primaryViewerUrl = url,
                        viewerUrls = viewers,
                        screenshotPath = obj.optString("screenshotPath", "").takeIf { it.isNotBlank() && it != "null" },
                        resolvedBy = obj.optString("resolvedBy", "").takeIf { it.isNotBlank() && it != "null" },
                        expiresAt = obj.optString("expiresAt", "").takeIf { it.isNotBlank() && it != "null" },
                        createdAt = createdAt,
                        updatedAt = updatedAt,
                    )
                }
                "workbench_confirm" -> {
                    val action = obj.optString("action", "high_risk_change").ifBlank { "high_risk_change" }
                    val defaultLabel = when (action) {
                        "dispatch" -> "正式派单"
                        "complete" -> "结单（DONE）"
                        "merge_tasks" -> "合并任务"
                        "kill" -> "强制中止执行器（kill）"
                        else -> "高敏工作台变更"
                    }
                    WorkBenchConfirm(
                        cardId = cardId,
                        confirmId = obj.optString("confirmId", cardId.removePrefix("wb_confirm:")),
                        action = action,
                        actionLabel = obj.optString("actionLabel", "").takeIf { it.isNotBlank() && it != "null" } ?: defaultLabel,
                        summary = obj.optString("summary", "").takeIf { it.isNotBlank() && it != "null" } ?: defaultLabel,
                        targetLabel = obj.optString("targetLabel", "").takeIf { it.isNotBlank() && it != "null" },
                        executorLabel = obj.optString("executorLabel", "").takeIf { it.isNotBlank() && it != "null" },
                        executorOnline = if (obj.has("executorOnline") && !obj.isNull("executorOnline")) obj.optBoolean("executorOnline") else null,
                        reason = obj.optString("reason", "").takeIf { it.isNotBlank() && it != "null" },
                        warning = obj.optString("warning", "").takeIf { it.isNotBlank() && it != "null" },
                        taskId = obj.optString("taskId", "").takeIf { it.isNotBlank() && it != "null" },
                        status = status,
                        resolvedBy = obj.optString("resolvedBy", "").takeIf { it.isNotBlank() && it != "null" },
                        resultText = obj.optString("resultText", "").takeIf { it.isNotBlank() && it != "null" },
                        expiresAt = obj.optString("expiresAt", "").takeIf { it.isNotBlank() && it != "null" },
                        createdAt = createdAt,
                        updatedAt = updatedAt,
                    )
                }
                else -> null
            }
        }
    }
}

sealed class ChatTurnItem {
    abstract val id: String
    abstract val at: String

    data class User(
        override val id: String,
        override val at: String,
        val text: String,
        val images: Int,
        val system: Boolean,
    ) : ChatTurnItem()

    data class Assistant(
        override val id: String,
        override val at: String,
        val parts: List<ChatStepPart>,
        val model: String?,
        val error: String?,
        val durationMs: Long?,
        val cost: Double?,
    ) : ChatTurnItem()

    data class Notice(
        override val id: String,
        override val at: String,
        val text: String,
        val ref: String?,
    ) : ChatTurnItem()

    data class FileMsg(
        override val id: String,
        override val at: String,
        val file: ChatSentFile,
    ) : ChatTurnItem()

    data class CardMsg(
        override val id: String,
        override val at: String,
        val card: ChatCard,
    ) : ChatTurnItem()

    companion object {
        fun fromJson(obj: JSONObject?): ChatTurnItem? {
            if (obj == null) return null
            val kind = obj.optString("kind", "")
            val id = obj.optString("id", "").ifBlank { "k-${System.nanoTime()}" }
            val at = obj.optString("at", "")
            return when (kind) {
                "user" -> User(
                    id = id,
                    at = at,
                    text = obj.optString("text", ""),
                    images = obj.optInt("images", 0),
                    system = obj.optBoolean("system", false),
                )
                "assistant" -> {
                    val pArr = obj.optJSONArray("parts")
                    val parts = buildList {
                        if (pArr != null) {
                            for (i in 0 until pArr.length()) {
                                val p = pArr.optJSONObject(i) ?: continue
                                when (p.optString("kind", "")) {
                                    "text" -> {
                                        val t = p.optString("text", "")
                                        if (t.isNotEmpty()) add(ChatStepPart.Text(t))
                                    }
                                    "thinking" -> {
                                        val t = p.optString("text", "")
                                        if (t.isNotEmpty()) add(ChatStepPart.Thinking(t))
                                    }
                                    "tool" -> {
                                        val resObj = p.optJSONObject("result")
                                        val tr = if (resObj != null) {
                                            ChatToolResult(
                                                text = resObj.optString("text", ""),
                                                isError = resObj.optBoolean("isError", false),
                                                durationMs = if (resObj.has("durationMs") && !resObj.isNull("durationMs")) resObj.optLong("durationMs") else null,
                                                images = resObj.optInt("images", 0).coerceAtLeast(0),
                                                entryId = resObj.optString("entryId", "").takeIf { it != "null" }.orEmpty(),
                                            )
                                        } else null
                                        val argsRaw = p.opt("args")?.toString().orEmpty().take(240)
                                        add(
                                            ChatStepPart.Tool(
                                                callId = p.optString("callId", "$i"),
                                                name = p.optString("name", "tool"),
                                                argsSummary = if (argsRaw == "null") "" else argsRaw,
                                                result = tr,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    val uObj = obj.optJSONObject("usage")
                    Assistant(
                        id = id,
                        at = at,
                        parts = parts,
                        model = obj.optString("model", "").takeIf { it.isNotBlank() && it != "null" },
                        error = obj.optString("error", "").takeIf { it.isNotBlank() && it != "null" },
                        durationMs = if (obj.has("durationMs") && !obj.isNull("durationMs")) obj.optLong("durationMs") else null,
                        cost = if (uObj != null && uObj.has("cost") && !uObj.isNull("cost")) uObj.optDouble("cost") else null,
                    )
                }
                "notice" -> Notice(
                    id = id,
                    at = at,
                    text = obj.optString("text", ""),
                    ref = obj.optString("ref", "").takeIf { it.isNotBlank() && it != "null" },
                )
                "file" -> {
                    val f = obj.optJSONObject("file") ?: return null
                    FileMsg(
                        id = id,
                        at = at,
                        file = ChatSentFile(
                            kind = f.optString("kind", "document"),
                            path = f.optString("path", ""),
                            name = f.optString("name", "文件"),
                            caption = f.optString("caption", "").takeIf { it.isNotBlank() && it != "null" },
                        ),
                    )
                }
                "card" -> {
                    val c = ChatCard.fromJson(obj.optJSONObject("card")) ?: return null
                    CardMsg(id = id, at = at, card = c)
                }
                else -> null
            }
        }
    }
}

data class ChatSessionView(
    val summary: ChatSessionSummary,
    val items: List<ChatTurnItem>,
    val from: Int,
    val total: Int,
    val modelProvider: String,
    val modelId: String,
    val thinkingLevel: String,
    val contextTokens: Int?,
)

data class ChatModelEntry(val provider: String, val providerTitle: String, val id: String, val name: String)

data class ChatModelsState(
    val models: List<ChatModelEntry>,
    val thinkingLevels: List<Pair<String, String>>,
)

data class ChatOutgoingImage(
    val data: String,
    val mimeType: String,
    val displayName: String = "photo.jpg",
    val sizeBytes: Int = 0,
)
data class ChatOutgoingFile(val name: String, val mimeType: String, val data: String, val size: Long)
data class ChatOutgoingVoice(val name: String, val mimeType: String, val data: String, val durationSec: Int)

data class ChatSendAck(
    val queued: Int = 0,
    val duplicate: Boolean = false,
)

data class ChatPendingSend(
    val clientId: String,
    val text: String,
    val note: String,
    val at: String,
    val sentAtMs: Long = System.currentTimeMillis(),
    val knownUserIds: Set<String> = emptySet(),
    val imageCount: Int = 0,
    val fileCount: Int = 0,
    val isVoice: Boolean = false,
    val acked: Boolean = false,
    val queued: Boolean = false,
    val failed: Boolean = false,
    val error: String? = null,
    val retryImages: List<ChatOutgoingImage> = emptyList(),
    val retryFiles: List<ChatOutgoingFile> = emptyList(),
    val retryVoice: ChatOutgoingVoice? = null,
)

data class GeminiAccountLedger(
    val account: String,
    val credit: String,
    val balance: String,
    val expires: String,
    val source: String,
    val note: String,
    val updatedAt: String,
)

private val FMT_HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val FMT_MD_HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d HH:mm", Locale.getDefault())

fun parseIsoInstantOrNull(iso: String?): Instant? {
    val clean = iso?.trim().orEmpty()
    if (clean.isEmpty() || clean == "null") return null
    return runCatching { Instant.parse(clean) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(clean).toInstant() }.getOrNull()
}

/**
 * Formats an ISO-8601 timestamp in the device's local timezone (matching home-console's `hhmm()`).
 * Today -> `HH:mm`; other days -> `M/d HH:mm`.
 */
fun formatChatTimeHhmm(iso: String): String {
    val inst = parseIsoInstantOrNull(iso) ?: return ""
    val zone = ZoneId.systemDefault()
    val zdt = inst.atZone(zone)
    val today = LocalDate.now(zone)
    return if (zdt.toLocalDate() == today) zdt.format(FMT_HHMM) else zdt.format(FMT_MD_HHMM)
}

fun formatTokensShort(n: Int): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> "${n / 1_000}k"
    else -> "$n"
}

fun parseChatItemsArray(arr: JSONArray?): List<ChatTurnItem> = buildList {
    if (arr != null) {
        for (i in 0 until arr.length()) {
            ChatTurnItem.fromJson(arr.optJSONObject(i))?.let { add(it) }
        }
    }
}

private val USER_SAVED_IMAGE_NOTE_RE = Regex("""\n*\[用户发来 \d+ 张图片，已保存：[^\]]*\]\s*$""")
private val RESULT_IMAGE_PATH_RE = Regex(
    """(?:^|[\s"'`(=:])((?:[A-Za-z]:)?/[^\s"'`<>()]+?\.(?:png|jpe?g|gif|webp|bmp))(?=$|[\s"'`<>),;])""",
    RegexOption.IGNORE_CASE,
)

/**
 * Strips the gateway's trailing saved-image note (`[用户发来 N 张图片，已保存：…]`) when inline thumbnails are rendered.
 */
fun stripUserSavedImageNote(text: String, imageCount: Int): String =
    if (imageCount > 0) text.replace(USER_SAVED_IMAGE_NOTE_RE, "").trimEnd() else text

/**
 * Extracts absolute image file paths referenced in tool results or messages (matching home-console's `imagePathsInResult`).
 */
fun extractImagePathsInText(text: String?): List<String> {
    if (text.isNullOrBlank()) return emptyList()
    val found = LinkedHashSet<String>()
    for (m in RESULT_IMAGE_PATH_RE.findAll(text)) {
        val path = m.groupValues[1]
        if (!path.split('/').contains("..")) {
            found.add(path)
            if (found.size >= 12) break
        }
    }
    return found.toList()
}

/**
 * Pretty-prints JSON or MCP `{ content: [{ type: "text", text: "..." }] }` tool results (matching home-console's `prettyResult`).
 */
fun prettyToolResultText(text: String): String {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return ""
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return text
    return runCatching {
        if (trimmed.startsWith("{")) {
            val obj = JSONObject(trimmed)
            val content = obj.optJSONArray("content")
            if (content != null && content.length() > 0) {
                var allText = true
                val sb = StringBuilder()
                for (i in 0 until content.length()) {
                    val c = content.optJSONObject(i)
                    if (c == null || c.optString("type") != "text") {
                        allText = false
                        break
                    }
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(c.optString("text", ""))
                }
                if (allText) {
                    val inner = sb.toString().trim()
                    return@runCatching when {
                        inner.startsWith("{") -> runCatching { JSONObject(inner).toString(2) }.getOrDefault(inner)
                        inner.startsWith("[") -> runCatching { JSONArray(inner).toString(2) }.getOrDefault(inner)
                        else -> inner
                    }
                }
            }
            obj.toString(2)
        } else {
            JSONArray(trimmed).toString(2)
        }
    }.getOrDefault(text)
}

fun isToolResultTruncated(text: String): Boolean = text.contains("\n…（共 ")
