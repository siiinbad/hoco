package com.hoco.intercom.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HocoCryptoTest {

    @Test
    fun sealAndOpenRoundTripWithAad() {
        val key = HocoCrypto.deriveRoomKey("correct-horse-battery", "hoco-room-1", iterations = 1_000)
        val cipher = SessionCipher(key)
        val aad = byteArrayOf(0x48, 0x43, 0x02, 0x04, 0x00, 0x00, 0x00, 0x00)
        val plain = "hello-intercom".toByteArray()
        val out = ByteArray(plain.size + HocoCrypto.GCM_TAG_BYTES)

        val sealedLen = cipher.seal(0, 0x123456, 1L, aad, 0, aad.size, plain, 0, plain.size, out, 0)
        assertEquals(plain.size + HocoCrypto.GCM_TAG_BYTES, sealedLen)

        val recovered = ByteArray(plain.size)
        val openLen = cipher.open(0, 0x123456, 1L, aad, 0, aad.size, out, 0, sealedLen, recovered)
        assertEquals(plain.size, openLen)
        assertArrayEquals(plain, recovered)

        // Different sessionSalt with same counter must fail authentication.
        assertEquals(-1, cipher.open(0, 0x654321, 1L, aad, 0, aad.size, out, 0, sealedLen, recovered))
    }

    @Test
    fun rejectsTamperedCiphertextTamperedAadAndWrongKey() {
        val key = HocoCrypto.deriveRoomKey("room-secret-123", "room-a", iterations = 1_000)
        val wrongKey = HocoCrypto.deriveRoomKey("room-secret-999", "room-a", iterations = 1_000)
        val wrongSalt = HocoCrypto.deriveRoomKey("room-secret-123", "room-b", iterations = 1_000)

        val cipher = SessionCipher(key)
        val aad = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val plain = byteArrayOf(10, 20, 30, 40)
        val out = ByteArray(plain.size + HocoCrypto.GCM_TAG_BYTES)
        val sealedLen = cipher.seal(1, 0x00ABCD, 7L, aad, 0, aad.size, plain, 0, plain.size, out, 0)
        val recovered = ByteArray(plain.size)

        val flippedCipher = out.copyOf()
        flippedCipher[0] = (flippedCipher[0].toInt() xor 0x01).toByte()
        assertEquals(-1, cipher.open(1, 0x00ABCD, 7L, aad, 0, aad.size, flippedCipher, 0, sealedLen, recovered))

        val flippedTag = out.copyOf()
        flippedTag[sealedLen - 1] = (flippedTag[sealedLen - 1].toInt() xor 0x80).toByte()
        assertEquals(-1, cipher.open(1, 0x00ABCD, 7L, aad, 0, aad.size, flippedTag, 0, sealedLen, recovered))

        val flippedAad = aad.copyOf()
        flippedAad[3] = (flippedAad[3].toInt() xor 0x02).toByte()
        assertEquals(-1, cipher.open(1, 0x00ABCD, 7L, flippedAad, 0, flippedAad.size, out, 0, sealedLen, recovered))

        assertEquals(-1, SessionCipher(wrongKey).open(1, 0x00ABCD, 7L, aad, 0, aad.size, out, 0, sealedLen, recovered))
        assertEquals(-1, SessionCipher(wrongSalt).open(1, 0x00ABCD, 7L, aad, 0, aad.size, out, 0, sealedLen, recovered))
    }

    @Test
    fun replayWindowHandlesReorderDuplicatesAndTooOld() {
        val window = ReplayWindow()

        assertFalse(window.canAccept(0L))
        assertFalse(window.canAccept(-5L))

        assertTrue(window.canAccept(1L))
        window.markAccepted(1L)
        assertFalse(window.canAccept(1L))

        // Out-of-order jump within window.
        assertTrue(window.canAccept(10L))
        window.markAccepted(10L)
        assertTrue(window.canAccept(5L))
        window.markAccepted(5L)
        assertFalse(window.canAccept(5L))

        // Unauthenticated check does NOT advance the window.
        assertTrue(window.canAccept(500L))
        assertTrue(window.canAccept(6L))

        // Once 500 is authenticated, old counters fall outside the 256-packet window.
        window.markAccepted(500L)
        assertFalse(window.canAccept(500L - ReplayWindow.WINDOW_SIZE))
        assertTrue(window.canAccept(500L - ReplayWindow.WINDOW_SIZE + 1L))

        // Cross-word boundary checks (64, 128, 192, 255).
        window.markAccepted(436L)
        assertFalse(window.canAccept(436L))
        assertTrue(window.canAccept(372L))
        window.markAccepted(372L)
        assertFalse(window.canAccept(372L))
        window.markAccepted(564L) // shifts across full 64-bit word boundary
        assertFalse(window.canAccept(500L))
        assertFalse(window.canAccept(436L))
        assertFalse(window.canAccept(372L))
        assertTrue(window.canAccept(309L))
        assertFalse(window.canAccept(308L))
    }

    @Test
    fun generateRoomCodeFormatsNormalizesAndVaries() {
        val codes = (0 until 20).map { HocoCrypto.generateRoomCode() }
        codes.forEach { code ->
            assertEquals(HocoCrypto.ROOM_CODE_LENGTH, code.length)
            assertEquals(code, HocoCrypto.normalizeRoomCode(code))
            val formatted = HocoCrypto.formatRoomCode(code)
            assertEquals(11, formatted.length)
            assertEquals('-', formatted[5])
            assertEquals(code, HocoCrypto.normalizeRoomCode(formatted.uppercase()))
        }
        assertNotEquals(1, codes.toSet().size)
        assertEquals(null, HocoCrypto.normalizeRoomCode("short"))
        assertEquals(null, HocoCrypto.normalizeRoomCode("0123456789")) // '0' and '1' excluded from alphabet
    }

    @Test
    fun generatePeerIdNeverReturnsHostDefaultId() {
        repeat(200) {
            val id = HocoCrypto.generatePeerId()
            assertTrue("Peer id $id must be >= 2", id >= 2)
            assertTrue("Peer id $id must be <= MAX_SESSION_SALT", id <= HocoCrypto.MAX_SESSION_SALT)
        }
    }

    @Test
    fun generatePassphraseReturnsValidAsciiAndVaries() {
        val defaultPassphrases = (0 until 20).map { HocoCrypto.generatePassphrase() }
        defaultPassphrases.forEach { p ->
            assertEquals(8, p.length)
            assertTrue(p.all { it.code in 0x20..0x7E })
        }
        assertNotEquals(1, defaultPassphrases.toSet().size)

        val longer = HocoCrypto.generatePassphrase(16)
        assertEquals(16, longer.length)
        assertTrue(longer.all { it.code in 0x20..0x7E })
    }
}
