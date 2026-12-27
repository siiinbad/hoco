package com.hoco.intercom.protocol

import com.hoco.intercom.security.HocoCrypto
import com.hoco.intercom.security.ReplayWindow
import com.hoco.intercom.security.SessionCipher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HocoPacketTest {

    private val saltA = 0x112233
    private val saltB = 0x445566

    private fun testCipher(secret: String = "test-passphrase"): SessionCipher {
        return SessionCipher(HocoCrypto.deriveRoomKey(secret, "test-ssid", iterations = 1_000))
    }

    @Test
    fun encryptedControlAndIdentityPacketsRoundTrip() {
        val cipher = testCipher()
        val window = ReplayWindow()
        val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val out = ByteArray(HocoPacket.MAX_PACKET_SIZE)
        val plain = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)

        // HEARTBEAT
        var len = HocoPacket.encodeEncrypted(
            cipher, PacketType.HEARTBEAT, HocoPacket.DIRECTION_CLIENT_TO_HOST,
            saltA, 1L, senderId = 42, payload = null, payloadLength = 0, outBuffer = out
        )
        assertEquals(HocoPacket.HEADER_SIZE + HocoPacket.GCM_TAG_SIZE, len)
        var decoded = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_CLIENT_TO_HOST, null, { false }, window, out, len, plain
        )!!
        assertEquals(PacketType.HEARTBEAT, decoded.type)
        assertEquals(42, decoded.senderId)

        // HELLO
        var payLen = HocoPacket.encodeHelloPayload("Alex", scratch)
        len = HocoPacket.encodeEncrypted(
            cipher, PacketType.HELLO, HocoPacket.DIRECTION_CLIENT_TO_HOST,
            saltA, 2L, senderId = 42, payload = scratch, payloadLength = payLen, outBuffer = out
        )
        decoded = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_CLIENT_TO_HOST, saltA, { false }, window, out, len, plain
        )!!
        assertEquals("Alex", HocoPacket.decodeHelloName(plain, decoded.payloadOffset, decoded.payloadLength))

        // HELLO_ACK
        payLen = HocoPacket.encodeHelloAckPayload(1, "Van Crew", "Sam", scratch)
        val hostWindow = ReplayWindow()
        len = HocoPacket.encodeEncrypted(
            cipher, PacketType.HELLO_ACK, HocoPacket.DIRECTION_HOST_TO_CLIENT,
            saltB, 1L, senderId = 1, payload = scratch, payloadLength = payLen, outBuffer = out
        )
        decoded = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, null, { false }, hostWindow, out, len, plain
        )!!
        val ack = HocoPacket.decodeHelloAck(plain, decoded.payloadOffset, decoded.payloadLength)!!
        assertEquals(1, ack.hostPeerId)
        assertEquals("Van Crew", ack.roomName)
        assertEquals("Sam", ack.hostName)

        // CHAT + CHAT_ACK
        payLen = HocoPacket.encodeChatPayload(987654L, 42, "Alex", "Meet at gate 3!", scratch)
        len = HocoPacket.encodeEncrypted(
            cipher, PacketType.CHAT, HocoPacket.DIRECTION_CLIENT_TO_HOST,
            saltA, 3L, senderId = 42, payload = scratch, payloadLength = payLen, outBuffer = out
        )
        decoded = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_CLIENT_TO_HOST, saltA, { false }, window, out, len, plain
        )!!
        val chat = HocoPacket.decodeChatPayload(plain, decoded.payloadOffset, decoded.payloadLength)!!
        assertEquals(987654L, chat.msgId)
        assertEquals(42, chat.originPeerId)
        assertEquals("Alex", chat.senderName)
        assertEquals("Meet at gate 3!", chat.text)

        payLen = HocoPacket.encodeChatAckPayload(987654L, scratch)
        len = HocoPacket.encodeEncrypted(
            cipher, PacketType.CHAT_ACK, HocoPacket.DIRECTION_HOST_TO_CLIENT,
            saltB, 2L, senderId = 1, payload = scratch, payloadLength = payLen, outBuffer = out
        )
        decoded = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, saltB, { false }, hostWindow, out, len, plain
        )!!
        assertEquals(987654L, HocoPacket.decodeChatAck(plain, decoded.payloadOffset, decoded.payloadLength))

        // ROSTER
        val rosterEntries = listOf(
            RosterEntry(1, false, "Sam"),
            RosterEntry(42, true, "Alex")
        )
        payLen = HocoPacket.encodeRosterPayload(rosterEntries, scratch)
        len = HocoPacket.encodeEncrypted(
            cipher, PacketType.ROSTER, HocoPacket.DIRECTION_HOST_TO_CLIENT,
            saltB, 3L, senderId = 1, payload = scratch, payloadLength = payLen, outBuffer = out
        )
        decoded = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, saltB, { false }, hostWindow, out, len, plain
        )!!
        val roster = HocoPacket.decodeRosterPayload(plain, decoded.payloadOffset, decoded.payloadLength)!!
        assertEquals(rosterEntries, roster)
    }

    @Test
    fun encryptedLosslessAudioAndFecFitUnderMtuAndRoundTrip() {
        val cipher = testCipher()
        val window = ReplayWindow()
        val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val out = ByteArray(HocoPacket.MAX_PACKET_SIZE)
        val plain = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)

        val pcmSamples = ShortArray(HocoPacket.SAMPLES_PER_FRAME) { (it * 31 - 5000).toShort() }
        val pcmBytes = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)
        HocoPacket.shortsToLittleEndianBytes(pcmSamples, pcmSamples.size, pcmBytes)

        val audioPayLen = HocoPacket.encodeAudioPayload(7, 42, pcmBytes, pcmLength = pcmBytes.size, out = scratch)
        val len = HocoPacket.encodeEncrypted(
            cipher, PacketType.AUDIO, HocoPacket.DIRECTION_HOST_TO_CLIENT,
            saltA, 42L, senderId = 1, payload = scratch, payloadLength = audioPayLen, outBuffer = out
        )
        assertTrue("Encrypted 48 kHz packet ($len B) must stay below UDP MTU", len < 1200)

        val decoded = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, saltA, { false }, window, out, len, plain
        )!!
        assertEquals(7, HocoPacket.decodeAudioOrigin(plain, decoded.payloadOffset))
        assertEquals(42, HocoPacket.decodeAudioSeq(plain, decoded.payloadOffset))
        val roundTrip = ShortArray(HocoPacket.SAMPLES_PER_FRAME)
        HocoPacket.littleEndianBytesToShorts(
            plain, decoded.payloadOffset + HocoPacket.AUDIO_HEADER_SIZE, HocoPacket.PCM_BYTES_PER_FRAME, roundTrip
        )
        assertArrayEquals(pcmSamples, roundTrip)

        // AUDIO_FEC
        val fecPayLen = HocoPacket.encodeAudioFecPayload(7, 40, 4, pcmBytes, out = scratch)
        val fecLen = HocoPacket.encodeEncrypted(
            cipher, PacketType.AUDIO_FEC, HocoPacket.DIRECTION_HOST_TO_CLIENT,
            saltA, 43L, senderId = 1, payload = scratch, payloadLength = fecPayLen, outBuffer = out
        )
        assertTrue("Encrypted FEC packet ($fecLen B) must stay below UDP MTU", fecLen < 1200)
        val fecDecoded = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, saltA, { false }, window, out, fecLen, plain
        )!!
        assertEquals(7, HocoPacket.decodeFecOrigin(plain, fecDecoded.payloadOffset))
        assertEquals(40, HocoPacket.decodeFecBaseSeq(plain, fecDecoded.payloadOffset))
        assertEquals(4, HocoPacket.decodeFecCount(plain, fecDecoded.payloadOffset))
    }

    @Test
    fun rejectsTamperedWrongKeyReflectedWrongSaltReplayedAndUnpoisonedHighCounter() {
        val good = testCipher("good-passphrase")
        val bad = testCipher("bad-passphrase")
        val window = ReplayWindow()
        val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val out = ByteArray(HocoPacket.MAX_PACKET_SIZE)
        val plain = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)

        val payLen = HocoPacket.encodePeerIdPayload(55, scratch)
        val len = HocoPacket.encodeEncrypted(
            good, PacketType.PTT_START, HocoPacket.DIRECTION_CLIENT_TO_HOST,
            saltA, 5L, senderId = 55, payload = scratch, payloadLength = payLen, outBuffer = out
        )

        assertNull(HocoPacket.decodeAndDecrypt(good, HocoPacket.DIRECTION_HOST_TO_CLIENT, saltA, { false }, window, out, len, plain))
        assertNull(HocoPacket.decodeAndDecrypt(good, HocoPacket.DIRECTION_CLIENT_TO_HOST, saltB, { false }, window, out, len, plain))
        assertNull(HocoPacket.decodeAndDecrypt(good, HocoPacket.DIRECTION_CLIENT_TO_HOST, null, { it == saltA }, window, out, len, plain))
        assertNull(HocoPacket.decodeAndDecrypt(bad, HocoPacket.DIRECTION_CLIENT_TO_HOST, saltA, { false }, window, out, len, plain))

        val tampered = out.copyOf()
        tampered[18] = (tampered[18].toInt() xor 0x01).toByte() // tamper senderId in AAD
        assertNull(HocoPacket.decodeAndDecrypt(good, HocoPacket.DIRECTION_CLIENT_TO_HOST, saltA, { false }, window, tampered, len, plain))

        val forged = ByteArray(HocoPacket.MAX_PACKET_SIZE)
        val forgedLen = HocoPacket.encodeEncrypted(
            bad, PacketType.BYE, HocoPacket.DIRECTION_CLIENT_TO_HOST,
            saltA, 999_999L, senderId = 55, payload = scratch, payloadLength = payLen, outBuffer = forged
        )
        assertNull(HocoPacket.decodeAndDecrypt(good, HocoPacket.DIRECTION_CLIENT_TO_HOST, saltA, { false }, window, forged, forgedLen, plain))

        assertNotNull(HocoPacket.decodeAndDecrypt(good, HocoPacket.DIRECTION_CLIENT_TO_HOST, saltA, { false }, window, out, len, plain))
        assertNull(HocoPacket.decodeAndDecrypt(good, HocoPacket.DIRECTION_CLIENT_TO_HOST, saltA, { false }, window, out, len, plain))
    }

    @Test
    fun rosterTruncationWritesActualCountAndTruncateUtf8PreservesEmojiPairs() {
        val entries = listOf(
            RosterEntry(1, false, "HostName"),
            RosterEntry(2, true, "PartnerOne"),
            RosterEntry(3, false, "PartnerTwo")
        )
        // Small buffer fits only 1 entry (1 + 6 + 8 = 15 bytes), not 2 (15 + 16 = 31).
        val smallOut = ByteArray(20)
        val encodedLen = HocoPacket.encodeRosterPayload(entries, smallOut)
        val decoded = HocoPacket.decodeRosterPayload(smallOut, 0, encodedLen)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.size)
        assertEquals("HostName", decoded[0].name)

        // Two 4-byte emoji = 8 UTF-8 bytes; truncating to 6 bytes must yield 1 intact emoji (4 bytes), not a broken surrogate.
        val emojis = "\uD83D\uDE00\uD83D\uDE00"
        val truncated = HocoPacket.truncateUtf8(emojis, 6)
        assertEquals(4, truncated.size)
        assertEquals("\uD83D\uDE00", String(truncated, Charsets.UTF_8))
    }

    @Test
    fun joinPendingAndDeclinedRoundTripAndRejectNonEmptyPayload() {
        val cipher = testCipher()
        val window = ReplayWindow()
        val out = ByteArray(HocoPacket.MAX_PACKET_SIZE)
        val plain = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)

        var len = HocoPacket.encodeEncrypted(
            cipher, PacketType.JOIN_PENDING, HocoPacket.DIRECTION_HOST_TO_CLIENT,
            saltB, 1L, senderId = 1, payload = null, payloadLength = 0, outBuffer = out
        )
        val pending = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, null, { false }, window, out, len, plain
        )
        assertNotNull(pending)
        assertEquals(PacketType.JOIN_PENDING, pending!!.type)
        assertEquals(0, pending.payloadLength)

        len = HocoPacket.encodeEncrypted(
            cipher, PacketType.JOIN_DECLINED, HocoPacket.DIRECTION_HOST_TO_CLIENT,
            saltB, 2L, senderId = 1, payload = null, payloadLength = 0, outBuffer = out
        )
        val declined = HocoPacket.decodeAndDecrypt(
            cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, saltB, { false }, window, out, len, plain
        )
        assertNotNull(declined)
        assertEquals(PacketType.JOIN_DECLINED, declined!!.type)
        assertEquals(0, declined.payloadLength)

        // Non-empty payload must be rejected for JOIN_PENDING and JOIN_DECLINED.
        val badPay = byteArrayOf(1)
        len = HocoPacket.encodeEncrypted(
            cipher, PacketType.JOIN_PENDING, HocoPacket.DIRECTION_HOST_TO_CLIENT,
            saltB, 3L, senderId = 1, payload = badPay, payloadLength = 1, outBuffer = out
        )
        assertNull(
            HocoPacket.decodeAndDecrypt(
                cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, saltB, { false }, window, out, len, plain
            )
        )
        len = HocoPacket.encodeEncrypted(
            cipher, PacketType.JOIN_DECLINED, HocoPacket.DIRECTION_HOST_TO_CLIENT,
            saltB, 4L, senderId = 1, payload = badPay, payloadLength = 1, outBuffer = out
        )
        assertNull(
            HocoPacket.decodeAndDecrypt(
                cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, saltB, { false }, window, out, len, plain
            )
        )
    }
}
