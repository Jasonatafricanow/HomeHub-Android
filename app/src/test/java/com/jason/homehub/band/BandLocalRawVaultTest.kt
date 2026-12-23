package com.jason.homehub.band

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BandLocalRawVaultTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun retainsArchiveLocallyProtectsAgainstEmptyTombstoneAndDrainsPending() {
        val vault = BandLocalRawVault(tmp.newFolder("vault"))
        val fid1 = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x20, 0x06, 0x21)
        val fullPayload = ByteArray(128) { it.toByte() }
        val emptyTombstone = ByteArray(12) { 0x55 }

        // Save before upload -> both archive & pending contain the file (NOT yet confirmed uploaded)
        val s1 = vault.saveBatch(listOf(fid1 to fullPayload), uploadedToNas = false, nowMs = 10_000L)
        assertEquals(1, s1.archivedCount)
        assertEquals(1, s1.pendingCount)
        assertFalse(vault.isUploadedArchived(fid1))
        assertNull(vault.getUploadedArchiveTimeSec(fid1))

        // Subsequent 12B empty tombstone MUST NOT overwrite the real 128B payload
        vault.saveBatch(listOf(fid1 to emptyTombstone), uploadedToNas = false, nowMs = 20_000L)
        val pending = vault.listPending()
        assertEquals(1, pending.size)
        assertArrayEquals(fid1, pending[0].first)
        assertArrayEquals(fullPayload, pending[0].second)

        // Marking uploaded clears pending while keeping local archive copy -> returns archive capture time (10s)
        val s2 = vault.markUploaded(listOf(fid1))
        assertEquals(1, s2.archivedCount)
        assertEquals(0, s2.pendingCount)
        assertTrue(vault.listPending().isEmpty())
        assertTrue(vault.isUploadedArchived(fid1))
        assertEquals(10L, vault.getUploadedArchiveTimeSec(fid1))

        // Tombstone-only entry (<= 12B) must NEVER qualify as a confirmed uploaded archive
        val fidTomb = byteArrayOf(0x09, 0x02, 0x03, 0x04, 0x20, 0x06, 0x21)
        vault.saveBatch(listOf(fidTomb to emptyTombstone), uploadedToNas = true, nowMs = 30_000L)
        assertFalse(vault.isUploadedArchived(fidTomb))
        assertNull(vault.getUploadedArchiveTimeSec(fidTomb))
    }

    @Test
    fun prunesOldestArchiveFilesWhenExceedingByteBudget() {
        val vault = BandLocalRawVault(tmp.newFolder("vault_prune"), maxTotalBytes = 200L)
        val fidA = byteArrayOf(1, 0, 0, 0, 32, 4, 0)
        val fidB = byteArrayOf(2, 0, 0, 0, 32, 4, 0)
        val fidC = byteArrayOf(3, 0, 0, 0, 32, 4, 0)

        vault.saveBatch(listOf(fidA to ByteArray(90) { 1 }), uploadedToNas = true, nowMs = 1_000L)
        vault.saveBatch(listOf(fidB to ByteArray(90) { 2 }), uploadedToNas = true, nowMs = 2_000L)
        val st = vault.saveBatch(listOf(fidC to ByteArray(90) { 3 }), uploadedToNas = true, nowMs = 3_000L)

        // 270B > 200B budget -> oldest fidA pruned, leaving fidB + fidC (180B)
        assertEquals(2, st.archivedCount)
        assertEquals(180L, st.totalBytes)
    }
}
