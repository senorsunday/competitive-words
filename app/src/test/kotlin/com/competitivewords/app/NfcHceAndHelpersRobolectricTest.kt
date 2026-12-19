package com.competitivewords.app

import android.Manifest
import com.competitivewords.app.network.CompetitiveWordsNfcHceService
import com.competitivewords.app.network.NfcHcePayloadStore
import com.competitivewords.app.ui.ShareCacheFiles
import com.competitivewords.app.ui.nearbyRuntimePermissions
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Robolectric unit tests for previously untested platform/helper components:
 * - [NfcHcePayloadStore] & [CompetitiveWordsNfcHceService] ISO-DEP APDU protocol, chunked reads,
 *   monotonic TTL expiration, and mid-tap payload replacement safety
 * - [ShareCacheFiles] unique export tokens & stale cache pruning
 * - [nearbyRuntimePermissions] Android 13+ permission set
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NfcHceAndHelpersRobolectricTest {

    @After
    fun tearDown() {
        NfcHcePayloadStore.clear()
        NfcHcePayloadStore.clockMs = { android.os.SystemClock.elapsedRealtime() }
    }

    private fun buildSelectAidApdu(aid: ByteArray = NfcHcePayloadStore.AID_BYTES): ByteArray {
        val out = ByteArray(5 + aid.size)
        out[0] = 0x00
        out[1] = 0xA4.toByte()
        out[2] = 0x04
        out[3] = 0x00
        out[4] = aid.size.toByte()
        aid.copyInto(out, 5)
        return out
    }

    private fun buildReadBinaryApdu(offset: Int, maxLen: Int): ByteArray = byteArrayOf(
        0x00,
        0xB0.toByte(),
        ((offset ushr 8) and 0xFF).toByte(),
        (offset and 0xFF).toByte(),
        (maxLen and 0xFF).toByte()
    )

    @Test
    fun nfcHceService_transfersMultiChunkPayloadAndFiresOnTapServedOnce() {
        var nowMs = 1_000L
        NfcHcePayloadStore.clockMs = { nowMs }
        val servedCount = AtomicInteger(0)

        // > 240 bytes so transfer requires multiple READ BINARY chunks
        val expectedText = "CWT3:" + "PAYLOAD_SEGMENT_".repeat(35)
        NfcHcePayloadStore.setPayloadText(
            text = expectedText,
            ttlMs = 30_000L,
            onServed = { servedCount.incrementAndGet() }
        )

        val service = CompetitiveWordsNfcHceService()

        // 1. SELECT AID returns 2-byte big-endian payload length + 90 00
        val selectResp = service.processCommandApdu(buildSelectAidApdu(), null)
        assertEquals(4, selectResp.size)
        assertEquals(0x90.toByte(), selectResp[2])
        assertEquals(0x00.toByte(), selectResp[3])
        val advertisedLen = ((selectResp[0].toInt() and 0xFF) shl 8) or (selectResp[1].toInt() and 0xFF)
        assertEquals(expectedText.toByteArray(StandardCharsets.UTF_8).size, advertisedLen)

        // 2. Read in 100-byte chunks and reassemble
        val collected = ByteArray(advertisedLen)
        var offset = 0
        while (offset < advertisedLen) {
            val resp = service.processCommandApdu(buildReadBinaryApdu(offset, 100), null)
            assertTrue(resp.size >= 2)
            assertEquals(0x90.toByte(), resp[resp.size - 2])
            assertEquals(0x00.toByte(), resp[resp.size - 1])
            val chunkLen = resp.size - 2
            resp.copyInto(collected, offset, 0, chunkLen)
            offset += chunkLen
        }

        assertEquals(expectedText, String(collected, StandardCharsets.UTF_8))
        assertEquals("onTapServed must fire exactly once on full contiguous transfer", 1, servedCount.get())

        // Re-reading a chunk on the same tap must NOT double-fire onTapServed
        service.processCommandApdu(buildReadBinaryApdu(0, 32), null)
        assertEquals(1, servedCount.get())
    }

    @Test
    fun nfcHceService_enforcesTtlExpiryAidMatchingMidTapReplacementAndBounds() {
        var nowMs = 10_000L
        NfcHcePayloadStore.clockMs = { nowMs }
        val service = CompetitiveWordsNfcHceService()

        // Empty store -> SELECT returns 6A 82 (File not found)
        assertArrayEquals(
            byteArrayOf(0x6A.toByte(), 0x82.toByte()),
            service.processCommandApdu(buildSelectAidApdu(), null)
        )

        // Oversized payload is rejected
        var threwOverflow = false
        try {
            NfcHcePayloadStore.setPayloadText("X".repeat(NfcHcePayloadStore.MAX_HCE_PAYLOAD_BYTES + 1))
        } catch (_: IllegalArgumentException) {
            threwOverflow = true
        }
        assertTrue("Payload > MAX_HCE_PAYLOAD_BYTES must throw IllegalArgumentException", threwOverflow)

        // Store valid payload with 5s TTL
        NfcHcePayloadStore.setPayloadText("CWJ2:FIRST_INVITE", ttlMs = 5_000L)

        // Wrong AID -> 6A 82
        val wrongAid = byteArrayOf(0xF0.toByte(), 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07)
        assertFalse(NfcHcePayloadStore.matchesSelectAidApdu(buildSelectAidApdu(wrongAid)))
        assertArrayEquals(
            byteArrayOf(0x6A.toByte(), 0x82.toByte()),
            service.processCommandApdu(buildSelectAidApdu(wrongAid), null)
        )

        // Null / short APDU -> 67 00 (Wrong length)
        assertArrayEquals(
            byteArrayOf(0x67.toByte(), 0x00.toByte()),
            service.processCommandApdu(null, null)
        )
        assertArrayEquals(
            byteArrayOf(0x67.toByte(), 0x00.toByte()),
            service.processCommandApdu(byteArrayOf(0x00, 0xA4.toByte()), null)
        )

        // Unknown INS -> 6D 00
        assertArrayEquals(
            byteArrayOf(0x6D.toByte(), 0x00.toByte()),
            service.processCommandApdu(byteArrayOf(0x00, 0xCC.toByte(), 0x00, 0x00), null)
        )

        // Valid SELECT then out-of-bounds offset -> 67 00
        val okSelect = service.processCommandApdu(buildSelectAidApdu(), null)
        assertEquals(0x90.toByte(), okSelect[2])
        assertArrayEquals(
            byteArrayOf(0x67.toByte(), 0x00.toByte()),
            service.processCommandApdu(buildReadBinaryApdu(offset = 999, maxLen = 32), null)
        )

        // Replacing active payload mid-transfer invalidates previous SELECT (prevents stitching)
        NfcHcePayloadStore.setPayloadText("CWJ2:SECOND_INVITE", ttlMs = 5_000L)
        assertArrayEquals(
            byteArrayOf(0x6A.toByte(), 0x82.toByte()),
            service.processCommandApdu(buildReadBinaryApdu(offset = 0, maxLen = 16), null)
        )

        // After SELECT + onDeactivated, READ BINARY fails with 6A 82 until re-SELECTed
        assertEquals(0x90.toByte(), service.processCommandApdu(buildSelectAidApdu(), null)[2])
        service.onDeactivated(0)
        assertArrayEquals(
            byteArrayOf(0x6A.toByte(), 0x82.toByte()),
            service.processCommandApdu(buildReadBinaryApdu(offset = 0, maxLen = 16), null)
        )

        // Advance monotonic clock past TTL -> payload auto-expires and clears
        nowMs += 6_000L
        assertEquals(0, NfcHcePayloadStore.activePayload.size)
        assertArrayEquals(
            byteArrayOf(0x6A.toByte(), 0x82.toByte()),
            service.processCommandApdu(buildSelectAidApdu(), null)
        )
    }

    @Test
    fun shareCacheFiles_generatesUniqueTokensAndPrunesOnlyStaleFiles() {
        val t1 = ShareCacheFiles.uniqueToken()
        val t2 = ShareCacheFiles.uniqueToken()
        assertEquals(12, t1.length)
        assertEquals(12, t2.length)
        assertNotEquals(t1, t2)
        assertTrue(t1.all { it.isLetterOrDigit() })

        val dir = Files.createTempDirectory("share_cache_test").toFile()
        try {
            val nowMs = 10_000_000_000L
            val staleFile = File(dir, "old_export.gif").apply {
                writeText("stale")
                setLastModified(nowMs - TimeUnit.HOURS.toMillis(30))
            }
            val recentFile = File(dir, "recent_export.gif").apply {
                writeText("fresh")
                setLastModified(nowMs - TimeUnit.HOURS.toMillis(2))
            }
            val nestedDir = File(dir, "keep_dir").apply {
                mkdirs()
                setLastModified(nowMs - TimeUnit.DAYS.toMillis(10))
            }

            ShareCacheFiles.pruneStale(dir, nowMs = nowMs)

            assertFalse("Files older than 24h must be deleted", staleFile.exists())
            assertTrue("Recent files within 24h must be preserved", recentFile.exists())
            assertTrue("Subdirectories must not be deleted", nestedDir.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun nearbyRuntimePermissions_onSdk36RequestsBluetoothAndNearbyWifiWithoutLocation() {
        val perms = nearbyRuntimePermissions().toSet()
        assertTrue(Manifest.permission.BLUETOOTH_ADVERTISE in perms)
        assertTrue(Manifest.permission.BLUETOOTH_CONNECT in perms)
        assertTrue(Manifest.permission.BLUETOOTH_SCAN in perms)
        assertTrue(Manifest.permission.NEARBY_WIFI_DEVICES in perms)
        assertFalse(Manifest.permission.ACCESS_FINE_LOCATION in perms)
    }
}
