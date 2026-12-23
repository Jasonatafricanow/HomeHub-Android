package com.jason.homehub.band

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.data.SportTrackUploadResult
import com.jason.homehub.health.HealthConnectSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale

data class SportsTrackSyncSnapshot(
    val syncing: Boolean = false,
    val folderBound: Boolean = false,
    val folderLabel: String = "",
    val lastSyncLabel: String = "",
    val lastStatus: String = "",
    val uploadedTotal: Int = 0,
    val lastError: String = "",
)

data class SportsTrackBatchResult(
    val ok: Boolean,
    val uploadedCount: Int = 0,
    val skippedDuplicateCount: Int = 0,
    val failedCount: Int = 0,
    val mergedCount: Int = 0,
    val healthConnectSynced: Boolean = false,
    val message: String,
    val items: List<SportTrackUploadResult> = emptyList(),
)

/**
 * Pure-JVM helpers for pro-sports `.FIT` / `.GPX` detection, SHA-256 deduplication,
 * and SAF tree URI label formatting.
 */
object SportsTrackSyncHelper {
    const val MAX_TRACK_BYTES = 16 * 1024 * 1024
    const val MAX_STORED_HASHES = 500

    fun isSupportedTrackFilename(name: String): Boolean {
        val clean = name.trim().lowercase(Locale.US)
        return clean.endsWith(".fit") || clean.endsWith(".gpx")
    }

    fun isSafeExternalShareUri(scheme: String?, authority: String?, packageName: String): Boolean {
        if (!scheme.equals("content", ignoreCase = true)) return false
        val auth = authority?.trim()?.lowercase(Locale.US).orEmpty()
        if (auth.isEmpty()) return false
        val pkg = packageName.trim().lowercase(Locale.US)
        if (pkg.isNotEmpty() && (auth == "$pkg.fileprovider" || auth == pkg || auth.startsWith("$pkg."))) {
            return false
        }
        return true
    }

    fun isFitMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        return bytes[8] == '.'.code.toByte() &&
            bytes[9] == 'F'.code.toByte() &&
            bytes[10] == 'I'.code.toByte() &&
            bytes[11] == 'T'.code.toByte()
    }

    fun isGpxMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val limit = minOf(bytes.size, 1024)
        var offset = 0
        if (limit >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            offset = 3
        }
        for (i in offset until limit) {
            if (bytes[i] == 0.toByte()) return false
        }
        var rest = String(bytes, offset, limit - offset, Charsets.UTF_8).trimStart()
        if (!rest.startsWith("<")) return false
        if (rest.startsWith("<?xml", ignoreCase = true)) {
            val endDecl = rest.indexOf("?>")
            if (endDecl < 0) return false
            rest = rest.substring(endDecl + 2).trimStart()
        }
        while (rest.startsWith("<!--")) {
            val endComment = rest.indexOf("-->")
            if (endComment < 0) return false
            rest = rest.substring(endComment + 3).trimStart()
        }
        if (!rest.startsWith("<gpx", ignoreCase = true)) return false
        if (rest.length == 4) return true
        val next = rest[4]
        return next == ' ' || next == '>' || next == '\t' || next == '\r' || next == '\n' || next == '/'
    }

    fun isValidTrackBytes(bytes: ByteArray): Boolean = isFitMagic(bytes) || isGpxMagic(bytes)

    fun inferFallbackFilename(rawName: String?, bytes: ByteArray): String {
        val clean = rawName?.trim().orEmpty()
        if (clean.isNotBlank() && isSupportedTrackFilename(clean)) {
            return clean
        }
        return if (isFitMagic(bytes)) {
            if (clean.isNotBlank()) "${clean.substringBeforeLast('.')}.fit" else "garmin_activity.fit"
        } else {
            if (clean.isNotBlank()) "${clean.substringBeforeLast('.')}.gpx" else "sport_track.gpx"
        }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun parseHashSet(rawJson: String): LinkedHashSet<String> {
        val out = LinkedHashSet<String>()
        if (rawJson.isBlank()) return out
        runCatching {
            val arr = JSONArray(rawJson)
            for (i in 0 until arr.length()) {
                val h = arr.optString(i, "").trim().lowercase(Locale.US)
                if (h.length == 64) out.add(h)
            }
        }
        return out
    }

    fun serializeHashSet(hashes: Collection<String>, maxEntries: Int = MAX_STORED_HASHES): String {
        val list = hashes.map { it.trim().lowercase(Locale.US) }.filter { it.length == 64 }.distinct()
        val kept = if (list.size > maxEntries) list.takeLast(maxEntries) else list
        return JSONArray(kept).toString()
    }

    fun extractTreeDisplayName(treeUriString: String): String {
        if (treeUriString.isBlank()) return ""
        val decoded = runCatching {
            java.net.URLDecoder.decode(treeUriString.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(treeUriString)
        val afterTree = decoded.substringAfter("/tree/", decoded)
        val clean = afterTree.substringAfter(":", afterTree).trim('/')
        return clean.ifBlank { afterTree.ifBlank { "已选目录" } }
    }
}

private data class ScannedTrackDoc(
    val uri: Uri,
    val displayName: String,
    val lastModifiedMs: Long,
    val sizeBytes: Long,
)

/**
 * Coordinates pro-sports `.FIT` / `.GPX` track ingestion from:
 * 1. A user-bound SAF export directory (e.g. Gadgetbridge / Garmin export folder),
 * 2. Direct file picker selection, or
 * 3. Android Share Intent (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`).
 *
 * Every uploaded track is sent to NAS (`/_miband/api/mobile/sports/upload-track`), where it is
 * archived losslessly and fused with concurrent Mi Band 11 HR/workout data without double-counting,
 * followed immediately by an incremental Google Health Connect push.
 */
object SportsTrackSyncManager {
    private val syncMutex = Mutex()
    private val _state = MutableStateFlow(SportsTrackSyncSnapshot())
    val state: StateFlow<SportsTrackSyncSnapshot> = _state.asStateFlow()

    fun hydrateFromPrefs(prefs: HubPrefs) {
        val cur = _state.value
        val uri = prefs.sportsExportTreeUri
        val label = prefs.sportsExportTreeLabel.ifBlank { SportsTrackSyncHelper.extractTreeDisplayName(uri) }
        _state.value = cur.copy(
            folderBound = uri.isNotBlank(),
            folderLabel = label,
            lastSyncLabel = prefs.sportsLastSyncLabel(),
            lastStatus = prefs.sportsLastSyncStatus,
            uploadedTotal = prefs.sportsUploadedTotal,
        )
    }

    fun bindExportFolder(context: Context, prefs: HubPrefs, treeUri: Uri): String {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        val uriStr = treeUri.toString()
        val label = SportsTrackSyncHelper.extractTreeDisplayName(uriStr)
        prefs.sportsExportTreeUri = uriStr
        prefs.sportsExportTreeLabel = label
        hydrateFromPrefs(prefs)
        return label
    }

    fun clearExportFolder(prefs: HubPrefs) {
        prefs.sportsExportTreeUri = ""
        prefs.sportsExportTreeLabel = ""
        hydrateFromPrefs(prefs)
    }

    suspend fun syncExportFolder(
        context: Context,
        prefs: HubPrefs,
        client: HubGatewayClient,
        triggerHealthConnect: Boolean = true,
        maxFilesPerRun: Int = 20,
    ): SportsTrackBatchResult = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext SportsTrackBatchResult(ok = false, message = "请先配置中枢网关与令牌")
        }
        val treeStr = prefs.sportsExportTreeUri
        if (treeStr.isBlank()) {
            return@withContext SportsTrackBatchResult(ok = false, message = "请先绑定佳明 / Gadgetbridge 导出目录")
        }
        syncMutex.withLock {
            _state.value = _state.value.copy(syncing = true, lastError = "")
            try {
                val treeUri = Uri.parse(treeStr)
                val docs = scanTreeForTracks(context, treeUri)
                if (docs.isEmpty()) {
                    val msg = "目录中暂无 .FIT / .GPX 文件"
                    finishPrefs(prefs, msg, err = "")
                    return@withLock SportsTrackBatchResult(ok = true, message = msg)
                }

                // Process newest files first so fresh workouts always sync immediately even in big archive folders
                val ordered = docs.sortedByDescending { it.lastModifiedMs }
                val knownHashes = SportsTrackSyncHelper.parseHashSet(prefs.sportsUploadedHashesJson)
                val uploadedItems = mutableListOf<SportTrackUploadResult>()
                var skipped = 0
                var failed = 0
                var merged = 0
                var lastErr = ""

                for (doc in ordered) {
                    if (uploadedItems.size >= maxFilesPerRun) break
                    val bytes = readUriBytes(context, doc.uri)
                    if (bytes == null || bytes.isEmpty()) {
                        failed += 1
                        lastErr = "读取 ${doc.displayName} 失败"
                        continue
                    }
                    if (!SportsTrackSyncHelper.isValidTrackBytes(bytes)) {
                        failed += 1
                        lastErr = "${doc.displayName} 不是有效的 Garmin .FIT 或 .GPX 文件"
                        continue
                    }
                    val hash = SportsTrackSyncHelper.sha256Hex(bytes)
                    if (hash in knownHashes) {
                        skipped += 1
                        continue
                    }
                    val fname = SportsTrackSyncHelper.inferFallbackFilename(doc.displayName, bytes)
                    val uploadRes = client.uploadSportTrack(filename = fname, rawBytes = bytes)
                    uploadRes.onSuccess { res ->
                        knownHashes.add(hash)
                        uploadedItems.add(res)
                        if (res.mergedWithMiBand11) merged += 1
                    }.onFailure { err ->
                        failed += 1
                        lastErr = err.message ?: "上传 ${doc.displayName} 失败"
                    }
                }

                if (uploadedItems.isNotEmpty()) {
                    prefs.sportsUploadedHashesJson = SportsTrackSyncHelper.serializeHashSet(knownHashes)
                    prefs.sportsUploadedTotal = prefs.sportsUploadedTotal + uploadedItems.size
                }

                var hcSynced = false
                if (uploadedItems.isNotEmpty() && triggerHealthConnect) {
                    val hcRes = runCatching {
                        HealthConnectSyncManager.syncIncremental(context, prefs, client, maxPages = 6)
                    }.getOrNull()
                    hcSynced = hcRes?.ok == true
                }

                val msg = buildSummaryMessage(
                    uploadedItems = uploadedItems,
                    skipped = skipped,
                    failed = failed,
                    merged = merged,
                    hcSynced = hcSynced,
                    lastErr = lastErr,
                )
                finishPrefs(prefs, msg, err = if (failed > 0 && uploadedItems.isEmpty()) lastErr else "")
                SportsTrackBatchResult(
                    ok = failed == 0 || uploadedItems.isNotEmpty(),
                    uploadedCount = uploadedItems.size,
                    skippedDuplicateCount = skipped,
                    failedCount = failed,
                    mergedCount = merged,
                    healthConnectSynced = hcSynced,
                    message = msg,
                    items = uploadedItems,
                )
            } catch (e: SecurityException) {
                val msg = "目录读取权限已失效，请重新绑定导出目录"
                finishPrefs(prefs, msg, err = msg)
                SportsTrackBatchResult(ok = false, failedCount = 1, message = msg)
            } catch (e: Exception) {
                val msg = e.message ?: "扫描导出目录失败"
                finishPrefs(prefs, msg, err = msg)
                SportsTrackBatchResult(ok = false, failedCount = 1, message = msg)
            }
        }
    }

    suspend fun importUris(
        context: Context,
        prefs: HubPrefs,
        client: HubGatewayClient,
        uris: List<Uri>,
        triggerHealthConnect: Boolean = true,
    ): SportsTrackBatchResult = withContext(Dispatchers.IO) {
        if (!prefs.hasCredentials()) {
            return@withContext SportsTrackBatchResult(ok = false, message = "请先配置中枢网关与令牌")
        }
        if (uris.isEmpty()) {
            return@withContext SportsTrackBatchResult(ok = false, message = "未选择任何运动文件")
        }
        syncMutex.withLock {
            _state.value = _state.value.copy(syncing = true, lastError = "")
            try {
                val knownHashes = SportsTrackSyncHelper.parseHashSet(prefs.sportsUploadedHashesJson)
                val uploadedItems = mutableListOf<SportTrackUploadResult>()
                var failed = 0
                var merged = 0
                var lastErr = ""

                for (uri in uris) {
                    if (!SportsTrackSyncHelper.isSafeExternalShareUri(uri.scheme, uri.authority, context.packageName)) {
                        failed += 1
                        lastErr = "不支持的文件来源（仅接受外部 content:// 分享）"
                        continue
                    }
                    val rawName = queryDisplayName(context, uri)
                    val bytes = readUriBytes(context, uri)
                    if (bytes == null || bytes.isEmpty()) {
                        failed += 1
                        lastErr = "无法读取所选文件（可能超过 16MB 或无权限）"
                        continue
                    }
                    if (!SportsTrackSyncHelper.isValidTrackBytes(bytes)) {
                        failed += 1
                        lastErr = "仅支持有效的 Garmin .FIT 或 .GPX 运动轨迹文件"
                        continue
                    }
                    val fname = SportsTrackSyncHelper.inferFallbackFilename(rawName, bytes)
                    val hash = SportsTrackSyncHelper.sha256Hex(bytes)
                    val res = client.uploadSportTrack(filename = fname, rawBytes = bytes)
                    res.onSuccess { r ->
                        knownHashes.add(hash)
                        uploadedItems.add(r)
                        if (r.mergedWithMiBand11) merged += 1
                    }.onFailure { err ->
                        failed += 1
                        lastErr = err.message ?: "上传 $fname 失败"
                    }
                }

                if (uploadedItems.isNotEmpty()) {
                    prefs.sportsUploadedHashesJson = SportsTrackSyncHelper.serializeHashSet(knownHashes)
                    prefs.sportsUploadedTotal = prefs.sportsUploadedTotal + uploadedItems.size
                }

                var hcSynced = false
                if (uploadedItems.isNotEmpty() && triggerHealthConnect) {
                    val hcRes = runCatching {
                        HealthConnectSyncManager.syncIncremental(context, prefs, client, maxPages = 6)
                    }.getOrNull()
                    hcSynced = hcRes?.ok == true
                }

                val msg = buildSummaryMessage(
                    uploadedItems = uploadedItems,
                    skipped = 0,
                    failed = failed,
                    merged = merged,
                    hcSynced = hcSynced,
                    lastErr = lastErr,
                )
                finishPrefs(prefs, msg, err = if (failed > 0 && uploadedItems.isEmpty()) lastErr else "")
                SportsTrackBatchResult(
                    ok = failed == 0 || uploadedItems.isNotEmpty(),
                    uploadedCount = uploadedItems.size,
                    failedCount = failed,
                    mergedCount = merged,
                    healthConnectSynced = hcSynced,
                    message = msg,
                    items = uploadedItems,
                )
            } catch (e: Exception) {
                val msg = e.message ?: "导入运动文件失败"
                finishPrefs(prefs, msg, err = msg)
                SportsTrackBatchResult(ok = false, failedCount = 1, message = msg)
            }
        }
    }

    private fun finishPrefs(prefs: HubPrefs, statusMsg: String, err: String) {
        prefs.sportsLastSyncAtMs = System.currentTimeMillis()
        prefs.sportsLastSyncStatus = statusMsg
        val uri = prefs.sportsExportTreeUri
        _state.value = SportsTrackSyncSnapshot(
            syncing = false,
            folderBound = uri.isNotBlank(),
            folderLabel = prefs.sportsExportTreeLabel.ifBlank { SportsTrackSyncHelper.extractTreeDisplayName(uri) },
            lastSyncLabel = prefs.sportsLastSyncLabel(),
            lastStatus = statusMsg,
            uploadedTotal = prefs.sportsUploadedTotal,
            lastError = err,
        )
    }

    private fun buildSummaryMessage(
        uploadedItems: List<SportTrackUploadResult>,
        skipped: Int,
        failed: Int,
        merged: Int,
        hcSynced: Boolean,
        lastErr: String,
    ): String {
        if (uploadedItems.isEmpty()) {
            return when {
                failed > 0 -> "同步失败：$lastErr"
                skipped > 0 -> "已是最新（已跳过 $skipped 份重复文件）"
                else -> "暂无新增运动文件"
            }
        }
        val lead = if (uploadedItems.size == 1) {
            "已合拢：${uploadedItems.first().shortSummaryZh()}"
        } else {
            val mText = if (merged > 0) "，其中 $merged 场与手环11无缝合拢" else ""
            "已上传 ${uploadedItems.size} 份专业运动记录$mText"
        }
        val suffix = buildList {
            if (hcSynced) add("已推 Health Connect")
            if (failed > 0) add("失败 $failed 份")
        }
        return if (suffix.isNotEmpty()) "$lead · ${suffix.joinToString(" · ")}" else lead
    }

    private fun scanTreeForTracks(context: Context, treeUri: Uri, maxDepth: Int = 3): List<ScannedTrackDoc> {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val out = mutableListOf<ScannedTrackDoc>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )

        fun walk(parentDocId: String, depth: Int) {
            if (depth > maxDepth || out.size >= 400) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idxId = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val idxName = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val idxMime = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val idxMod = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val idxSize = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext() && out.size < 400) {
                    val docId = if (idxId >= 0) cursor.getString(idxId).orEmpty() else continue
                    val name = if (idxName >= 0) cursor.getString(idxName).orEmpty() else ""
                    val mime = if (idxMime >= 0) cursor.getString(idxMime).orEmpty() else ""
                    val modMs = if (idxMod >= 0) cursor.getLong(idxMod) else 0L
                    val size = if (idxSize >= 0) cursor.getLong(idxSize) else 0L
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        walk(docId, depth + 1)
                    } else if (
                        SportsTrackSyncHelper.isSupportedTrackFilename(name) &&
                        size in 1L..SportsTrackSyncHelper.MAX_TRACK_BYTES.toLong()
                    ) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        out.add(ScannedTrackDoc(docUri, name, modMs, size))
                    }
                }
            }
        }

        walk(rootDocId, 0)
        return out
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
    }.getOrNull()

    private fun readUriBytes(context: Context, uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(16 * 1024)
            val baos = ByteArrayOutputStream()
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > SportsTrackSyncHelper.MAX_TRACK_BYTES) return null
                baos.write(buf, 0, n)
            }
            baos.toByteArray()
        }
    }.getOrNull()
}
