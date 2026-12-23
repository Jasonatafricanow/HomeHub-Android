package com.jason.homehub.band

import java.io.File
import java.util.Locale

data class RawVaultStats(
    val archivedCount: Int = 0,
    val pendingCount: Int = 0,
    val totalBytes: Long = 0L,
)

/**
 * Phone-local raw `.bin` retention vault + offline outbox for Mi Band 11 activity/sleep/sport files.
 *
 * Guarantees triple durability (Band Flash + Phone Disk + NAS):
 * - Every fetched `(fileId, rawBytes)` is atomically persisted into `archive/<fidHex>.bin` first
 *   (protecting non-empty files from being overwritten by 12-byte empty band tombstones).
 * - Before NAS confirms persistence, a copy is placed in `pending/<fidHex>.bin` and automatically
 *   retried on reconnect / heartbeat.
 * - Automatic ring-buffer pruning caps local disk footprint (default 30 days / 50 MB).
 */
class BandLocalRawVault(
    private val rootDir: File,
    private val maxRetentionMs: Long = DEFAULT_MAX_RETENTION_MS,
    private val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val archiveDir = File(rootDir, "archive")
    private val pendingDir = File(rootDir, "pending")
    private val lock = Any()

    fun saveBatch(
        files: List<Pair<ByteArray, ByteArray>>,
        uploadedToNas: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): RawVaultStats = synchronized(lock) {
        archiveDir.mkdirs()
        pendingDir.mkdirs()
        for ((fidBytes, rawBytes) in files) {
            if (fidBytes.size != 7 || rawBytes.isEmpty()) continue
            val name = "${toHex(fidBytes)}.bin"
            val archFile = File(archiveDir, name)
            val pendFile = File(pendingDir, name)
            if (uploadedToNas) {
                if (writeProtected(archFile, rawBytes, nowMs) && pendFile.exists()) {
                    pendFile.delete()
                }
            } else {
                // Crash-safe write order: persist `pending/` FIRST so `archive/` can NEVER exist
                // without `pending/` for an un-uploaded file (prevents false isUploadedArchived skip+ACK!).
                if (writeProtected(pendFile, rawBytes, nowMs)) {
                    writeProtected(archFile, rawBytes, nowMs)
                }
            }
        }
        pruneLocked(nowMs)
        statsLocked()
    }

    fun listPending(limit: Int = 20): List<Pair<ByteArray, ByteArray>> = synchronized(lock) {
        val dir = pendingDir
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".bin") }
            ?.sortedBy { it.lastModified() }
            ?: return emptyList()
        val out = mutableListOf<Pair<ByteArray, ByteArray>>()
        for (f in files) {
            if (out.size >= limit.coerceAtLeast(1)) break
            val fidHex = f.name.removeSuffix(".bin")
            val fid = fromHex(fidHex) ?: continue
            if (fid.size != 7) continue
            val bytes = runCatching { f.readBytes() }.getOrNull() ?: continue
            if (bytes.isEmpty()) continue
            out.add(fid to bytes)
        }
        out
    }

    fun markUploaded(fileIds: List<ByteArray>): RawVaultStats = synchronized(lock) {
        for (fid in fileIds) {
            if (fid.size != 7) continue
            val pendFile = File(pendingDir, "${toHex(fid)}.bin")
            if (pendFile.exists()) pendFile.delete()
        }
        statsLocked()
    }

    /**
     * Returns the epoch-second timestamp when [fidBytes] was archived locally (with a non-tombstone
     * payload and no pending offline copy remaining), or `null` if not confirmed uploaded.
     *
     * Callers MUST compare `archivedAtSec - fid.tsSec` (not `nowSec - fid.tsSec`) when checking
     * immutability so a stale early snapshot of a still-growing DailyDetails/SleepDetails file is
     * never mistaken for a complete immutable archive.
     */
    fun getUploadedArchiveTimeSec(fidBytes: ByteArray): Long? = synchronized(lock) {
        if (fidBytes.size != 7) return null
        val name = "${toHex(fidBytes)}.bin"
        val arch = File(archiveDir, name)
        val pend = File(pendingDir, name)
        if (!arch.isFile || arch.length() <= EMPTY_TOMBSTONE_MAX_BYTES || pend.exists()) {
            return null
        }
        val mtimeMs = arch.lastModified()
        if (mtimeMs <= 0L) null else mtimeMs / 1000L
    }

    fun isUploadedArchived(fidBytes: ByteArray): Boolean = getUploadedArchiveTimeSec(fidBytes) != null

    fun stats(): RawVaultStats = synchronized(lock) { statsLocked() }

    private fun writeProtected(target: File, rawBytes: ByteArray, nowMs: Long): Boolean {
        // Never let a 12-byte empty tombstone overwrite a real payload for the same fileId
        if (target.isFile && rawBytes.size <= EMPTY_TOMBSTONE_MAX_BYTES && target.length() > rawBytes.size) {
            return true
        }
        val tmp = File(target.parentFile, "${target.name}.tmp")
        return runCatching {
            tmp.writeBytes(rawBytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(rawBytes)
                tmp.delete()
            }
            target.setLastModified(nowMs)
            target.isFile && target.length() > 0L
        }.getOrDefault(false)
    }

    private fun pruneLocked(nowMs: Long) {
        if (!archiveDir.isDirectory) return
        val files = archiveDir.listFiles { f -> f.isFile && f.name.endsWith(".bin") }
            ?.sortedBy { it.lastModified() }
            ?.toMutableList()
            ?: return
        val cutoff = nowMs - maxRetentionMs
        val iter = files.iterator()
        while (iter.hasNext()) {
            val f = iter.next()
            if (f.lastModified() in 1 until cutoff) {
                f.delete()
                iter.remove()
            }
        }
        var total = files.sumOf { it.length() }
        var idx = 0
        while (total > maxTotalBytes && idx < files.size) {
            val f = files[idx++]
            total -= f.length()
            f.delete()
        }
    }

    private fun statsLocked(): RawVaultStats {
        val archFiles = archiveDir.listFiles { f -> f.isFile && f.name.endsWith(".bin") }.orEmpty()
        val pendFiles = pendingDir.listFiles { f -> f.isFile && f.name.endsWith(".bin") }.orEmpty()
        val totalBytes = archFiles.sumOf { it.length() } + pendFiles.sumOf { it.length() }
        return RawVaultStats(
            archivedCount = archFiles.size,
            pendingCount = pendFiles.size,
            totalBytes = totalBytes,
        )
    }

    companion object {
        private const val EMPTY_TOMBSTONE_MAX_BYTES = 12
        const val DEFAULT_MAX_RETENTION_MS = 30L * 24L * 3600L * 1000L
        const val DEFAULT_MAX_TOTAL_BYTES = 50L * 1024L * 1024L

        fun toHex(bytes: ByteArray): String =
            bytes.joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xFF) }

        fun fromHex(hex: String): ByteArray? {
            val clean = hex.trim()
            if (clean.length != 14) return null
            return runCatching {
                ByteArray(7) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            }.getOrNull()
        }
    }
}
