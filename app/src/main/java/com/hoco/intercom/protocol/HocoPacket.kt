package com.hoco.intercom.protocol

import com.hoco.intercom.security.HocoCrypto
import com.hoco.intercom.security.ReplayWindow
import com.hoco.intercom.security.SessionCipher

enum class PacketType(val code: Byte) {
    HELLO(1),
    HELLO_ACK(2),
    HEARTBEAT(3),
    AUDIO(4),
    PTT_START(5),
    PTT_STOP(6),
    BYE(7),
    CHAT(8),
    CHAT_ACK(9),
    ROSTER(10),
    AUDIO_FEC(11),
    JOIN_PENDING(12),
    JOIN_DECLINED(13);

    companion object {
        fun fromCode(code: Byte): PacketType? = entries.firstOrNull { it.code == code }
    }
}

data class DecodedPacket(
    val type: PacketType,
    val sessionSalt: Int,
    val counter: Long,
    val senderId: Int,
    val payloadOffset: Int,
    val payloadLength: Int
)

data class HelloAckPayload(
    val hostPeerId: Int,
    val roomName: String,
    val hostName: String
)

data class ChatPayload(
    val msgId: Long,
    val originPeerId: Int,
    val senderName: String,
    val text: String
)

data class RosterEntry(
    val peerId: Int,
    val isTalking: Boolean,
    val name: String
)

/**
 * Authenticated UDP wire format v3 (AES-256-GCM):
 * AAD Header (20 B):
 *   [magic:2][version:1][type:1][direction:1][sessionSalt:3 BE][counter:8 BE][senderId:4 BE]
 * Encrypted Payload (<= 1024 B) + 16 B GCM tag (total <= 1060 B < 1200 B MTU):
 *   - AUDIO:     [originPeerId:4 BE][audioSeq:4 BE][pcm:960 B] (48 kHz / 10 ms lossless PCM)
 *   - AUDIO_FEC: [originPeerId:4 BE][baseSeq:4 BE][count:2 BE][xorParity:960 B]
 *   - PTT / BYE: [originPeerId:4 BE]
 *   - HELLO:     [nameLen:1][nameUtf8:<=24]
 *   - HELLO_ACK: [hostPeerId:4 BE][roomLen:1][roomUtf8:<=48][hostNameLen:1][hostNameUtf8:<=24]
 *   - HEARTBEAT: 0 B
 *   - CHAT:      [msgId:8 BE][originPeerId:4 BE][nameLen:1][nameUtf8:<=24][textLen:2 BE][textUtf8:<=500]
 *   - CHAT_ACK:  [msgId:8 BE]
 *   - ROSTER:    [count:1] + count * [peerId:4 BE][talking:1][nameLen:1][nameUtf8:<=24]
 */
object HocoPacket {
    const val MAGIC: Int = 0x4843 // "HC"
    const val VERSION: Byte = 3
    const val HEADER_SIZE: Int = 20
    const val GCM_TAG_SIZE: Int = HocoCrypto.GCM_TAG_BYTES // 16
    const val AUDIO_HEADER_SIZE: Int = 8 // originPeerId:4 + audioSeq:4
    const val AUDIO_FEC_HEADER_SIZE: Int = 10 // originPeerId:4 + baseSeq:4 + count:2
    const val DEFAULT_PORT: Int = 48721

    const val DIRECTION_HOST_TO_CLIENT: Byte = 0
    const val DIRECTION_CLIENT_TO_HOST: Byte = 1

    const val SAMPLE_RATE: Int = 48_000
    const val FRAME_MS: Int = 10
    const val SAMPLES_PER_FRAME: Int = (SAMPLE_RATE * FRAME_MS) / 1000 // 480
    const val PCM_BYTES_PER_FRAME: Int = SAMPLES_PER_FRAME * 2 // 960
    const val MAX_PLAINTEXT_SIZE: Int = 1024
    const val MAX_PACKET_SIZE: Int = 1200

    const val MAX_NAME_BYTES: Int = 24
    const val MAX_ROOM_NAME_BYTES: Int = 48
    const val MAX_CHAT_BYTES: Int = 500

    fun encodeEncrypted(
        cipher: SessionCipher,
        type: PacketType,
        direction: Byte,
        sessionSalt: Int,
        counter: Long,
        senderId: Int,
        payload: ByteArray? = null,
        payloadLength: Int = 0,
        outBuffer: ByteArray
    ): Int {
        require(sessionSalt in 1..HocoCrypto.MAX_SESSION_SALT) { "sessionSalt out of range" }
        require(counter > 0L) { "counter must be positive" }
        require(payloadLength in 0..MAX_PLAINTEXT_SIZE) { "payloadLength $payloadLength out of bounds" }
        if (payloadLength > 0) {
            require(payload != null && payloadLength <= payload.size) { "payload buffer too small" }
        }

        val totalNeeded = HEADER_SIZE + payloadLength + GCM_TAG_SIZE
        require(totalNeeded <= outBuffer.size && totalNeeded <= MAX_PACKET_SIZE) {
            "Packet size $totalNeeded exceeds buffer or MAX_PACKET_SIZE"
        }

        outBuffer[0] = ((MAGIC ushr 8) and 0xFF).toByte()
        outBuffer[1] = (MAGIC and 0xFF).toByte()
        outBuffer[2] = VERSION
        outBuffer[3] = type.code
        outBuffer[4] = direction
        outBuffer[5] = ((sessionSalt ushr 16) and 0xFF).toByte()
        outBuffer[6] = ((sessionSalt ushr 8) and 0xFF).toByte()
        outBuffer[7] = (sessionSalt and 0xFF).toByte()
        writeLongBE(outBuffer, 8, counter)
        writeIntBE(outBuffer, 16, senderId)

        val sealedLen = cipher.seal(
            direction = direction,
            sessionSalt = sessionSalt,
            counter = counter,
            aad = outBuffer,
            aadOffset = 0,
            aadLength = HEADER_SIZE,
            plaintext = if (payloadLength > 0) payload else null,
            plaintextOffset = 0,
            plaintextLength = payloadLength,
            outBuf = outBuffer,
            outOffset = HEADER_SIZE
        )
        return HEADER_SIZE + sealedLen
    }

    fun decodeAndDecrypt(
        cipher: SessionCipher,
        expectedDirection: Byte,
        expectedSessionSalt: Int?,
        isSaltRetired: (Int) -> Boolean = { false },
        replayWindow: ReplayWindow,
        packetBuf: ByteArray,
        length: Int,
        outPlaintext: ByteArray
    ): DecodedPacket? {
        val maxEncryptedSize = HEADER_SIZE + MAX_PLAINTEXT_SIZE + GCM_TAG_SIZE
        if (length < HEADER_SIZE + GCM_TAG_SIZE || length > packetBuf.size || length > maxEncryptedSize) {
            return null
        }
        val magic = ((packetBuf[0].toInt() and 0xFF) shl 8) or (packetBuf[1].toInt() and 0xFF)
        if (magic != MAGIC) return null
        if (packetBuf[2] != VERSION) return null
        val type = PacketType.fromCode(packetBuf[3]) ?: return null
        val direction = packetBuf[4]
        if (direction != expectedDirection) return null

        val sessionSalt = ((packetBuf[5].toInt() and 0xFF) shl 16) or
            ((packetBuf[6].toInt() and 0xFF) shl 8) or
            (packetBuf[7].toInt() and 0xFF)
        if (sessionSalt == 0) return null

        val isFreshSalt = expectedSessionSalt == null
        if (!isFreshSalt) {
            if (sessionSalt != expectedSessionSalt) return null
        } else if (isSaltRetired(sessionSalt)) {
            return null
        }

        val counter = readLongBE(packetBuf, 8)
        if (counter <= 0L) return null
        if (!isFreshSalt && !replayWindow.canAccept(counter)) return null

        val senderId = readIntBE(packetBuf, 16)

        val plainLen = cipher.open(
            direction = direction,
            sessionSalt = sessionSalt,
            counter = counter,
            aad = packetBuf,
            aadOffset = 0,
            aadLength = HEADER_SIZE,
            ciphertext = packetBuf,
            ciphertextOffset = HEADER_SIZE,
            ciphertextLength = length - HEADER_SIZE,
            outPlaintext = outPlaintext
        )
        if (plainLen < 0) return null

        // Enforce fixed-size expectations for frame/heartbeat packets.
        when (type) {
            PacketType.AUDIO -> if (plainLen != AUDIO_HEADER_SIZE + PCM_BYTES_PER_FRAME) return null
            PacketType.AUDIO_FEC -> if (plainLen != AUDIO_FEC_HEADER_SIZE + PCM_BYTES_PER_FRAME) return null
            PacketType.HEARTBEAT, PacketType.JOIN_PENDING, PacketType.JOIN_DECLINED -> if (plainLen != 0) return null
            PacketType.CHAT_ACK -> if (plainLen != 8) return null
            PacketType.PTT_START, PacketType.PTT_STOP, PacketType.BYE -> if (plainLen != 4) return null
            else -> if (plainLen > MAX_PLAINTEXT_SIZE) return null
        }

        // Only reset/advance the replay window after GCM authentication succeeds.
        if (isFreshSalt) {
            replayWindow.reset()
        }
        replayWindow.markAccepted(counter)

        return DecodedPacket(
            type = type,
            sessionSalt = sessionSalt,
            counter = counter,
            senderId = senderId,
            payloadOffset = 0,
            payloadLength = plainLen
        )
    }

    // ---- Payload encode / decode helpers ----

    fun encodeAudioPayload(
        originPeerId: Int,
        audioSeq: Int,
        pcm: ByteArray,
        pcmOffset: Int = 0,
        pcmLength: Int,
        out: ByteArray
    ): Int {
        require(pcmLength == PCM_BYTES_PER_FRAME && pcmOffset >= 0 && pcmOffset + pcmLength <= pcm.size) {
            "AUDIO payload requires $PCM_BYTES_PER_FRAME PCM bytes"
        }
        require(out.size >= AUDIO_HEADER_SIZE + pcmLength) { "AUDIO scratch buffer too small" }
        writeIntBE(out, 0, originPeerId)
        writeIntBE(out, 4, audioSeq)
        System.arraycopy(pcm, pcmOffset, out, AUDIO_HEADER_SIZE, pcmLength)
        return AUDIO_HEADER_SIZE + pcmLength
    }

    fun decodeAudioOrigin(buf: ByteArray, offset: Int): Int = readIntBE(buf, offset)
    fun decodeAudioSeq(buf: ByteArray, offset: Int): Int = readIntBE(buf, offset + 4)

    fun encodeAudioFecPayload(
        originPeerId: Int,
        baseSeq: Int,
        count: Int,
        parity: ByteArray,
        parityOffset: Int = 0,
        parityLength: Int = PCM_BYTES_PER_FRAME,
        out: ByteArray
    ): Int {
        require(parityLength == PCM_BYTES_PER_FRAME && parityOffset >= 0 && parityOffset + parityLength <= parity.size) {
            "AUDIO_FEC payload requires $PCM_BYTES_PER_FRAME parity bytes"
        }
        require(count in 2..8) { "AUDIO_FEC count must be in 2..8" }
        require(out.size >= AUDIO_FEC_HEADER_SIZE + parityLength) { "AUDIO_FEC scratch buffer too small" }
        writeIntBE(out, 0, originPeerId)
        writeIntBE(out, 4, baseSeq)
        out[8] = ((count ushr 8) and 0xFF).toByte()
        out[9] = (count and 0xFF).toByte()
        System.arraycopy(parity, parityOffset, out, AUDIO_FEC_HEADER_SIZE, parityLength)
        return AUDIO_FEC_HEADER_SIZE + parityLength
    }

    fun decodeFecOrigin(buf: ByteArray, offset: Int): Int = readIntBE(buf, offset)
    fun decodeFecBaseSeq(buf: ByteArray, offset: Int): Int = readIntBE(buf, offset + 4)
    fun decodeFecCount(buf: ByteArray, offset: Int): Int =
        ((buf[offset + 8].toInt() and 0xFF) shl 8) or (buf[offset + 9].toInt() and 0xFF)

    fun encodePeerIdPayload(peerId: Int, out: ByteArray): Int {
        writeIntBE(out, 0, peerId)
        return 4
    }

    fun decodePeerIdPayload(buf: ByteArray, offset: Int, length: Int): Int? {
        if (length != 4) return null
        return readIntBE(buf, offset)
    }

    fun encodeHelloPayload(displayName: String, out: ByteArray): Int {
        val nameBytes = truncateUtf8(displayName, MAX_NAME_BYTES)
        out[0] = nameBytes.size.toByte()
        System.arraycopy(nameBytes, 0, out, 1, nameBytes.size)
        return 1 + nameBytes.size
    }

    fun decodeHelloName(buf: ByteArray, offset: Int, length: Int): String {
        if (length < 1) return "Member"
        val nameLen = buf[offset].toInt() and 0xFF
        if (nameLen == 0 || offset + 1 + nameLen > offset + length) return "Member"
        return String(buf, offset + 1, nameLen, Charsets.UTF_8).ifBlank { "Member" }
    }

    fun encodeHelloAckPayload(
        hostPeerId: Int,
        roomName: String,
        hostName: String,
        out: ByteArray
    ): Int {
        val roomBytes = truncateUtf8(roomName, MAX_ROOM_NAME_BYTES)
        val hostBytes = truncateUtf8(hostName, MAX_NAME_BYTES)
        var pos = 0
        writeIntBE(out, pos, hostPeerId); pos += 4
        out[pos++] = roomBytes.size.toByte()
        System.arraycopy(roomBytes, 0, out, pos, roomBytes.size); pos += roomBytes.size
        out[pos++] = hostBytes.size.toByte()
        System.arraycopy(hostBytes, 0, out, pos, hostBytes.size); pos += hostBytes.size
        return pos
    }

    fun decodeHelloAck(buf: ByteArray, offset: Int, length: Int): HelloAckPayload? {
        val end = offset + length
        if (length < 6) return null
        var pos = offset
        val hostPeerId = readIntBE(buf, pos); pos += 4
        val roomLen = buf[pos++].toInt() and 0xFF
        if (pos + roomLen + 1 > end) return null
        val roomName = String(buf, pos, roomLen, Charsets.UTF_8); pos += roomLen
        val hostLen = buf[pos++].toInt() and 0xFF
        if (pos + hostLen > end) return null
        val hostName = String(buf, pos, hostLen, Charsets.UTF_8).ifBlank { "Host" }
        return HelloAckPayload(hostPeerId = hostPeerId, roomName = roomName, hostName = hostName)
    }

    fun encodeChatPayload(
        msgId: Long,
        originPeerId: Int,
        senderName: String,
        text: String,
        out: ByteArray
    ): Int {
        val nameBytes = truncateUtf8(senderName, MAX_NAME_BYTES)
        val textBytes = truncateUtf8(text, MAX_CHAT_BYTES)
        var pos = 0
        writeLongBE(out, pos, msgId); pos += 8
        writeIntBE(out, pos, originPeerId); pos += 4
        out[pos++] = nameBytes.size.toByte()
        System.arraycopy(nameBytes, 0, out, pos, nameBytes.size); pos += nameBytes.size
        out[pos++] = ((textBytes.size ushr 8) and 0xFF).toByte()
        out[pos++] = (textBytes.size and 0xFF).toByte()
        System.arraycopy(textBytes, 0, out, pos, textBytes.size); pos += textBytes.size
        return pos
    }

    fun decodeChatPayload(buf: ByteArray, offset: Int, length: Int): ChatPayload? {
        val end = offset + length
        if (length < 15) return null
        var pos = offset
        val msgId = readLongBE(buf, pos); pos += 8
        val originPeerId = readIntBE(buf, pos); pos += 4
        val nameLen = buf[pos++].toInt() and 0xFF
        if (pos + nameLen + 2 > end) return null
        val senderName = String(buf, pos, nameLen, Charsets.UTF_8).ifBlank { "Member" }
        pos += nameLen
        val textLen = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
        pos += 2
        if (textLen == 0 || pos + textLen > end) return null
        val text = String(buf, pos, textLen, Charsets.UTF_8)
        return ChatPayload(msgId = msgId, originPeerId = originPeerId, senderName = senderName, text = text)
    }

    fun encodeChatAckPayload(msgId: Long, out: ByteArray): Int {
        writeLongBE(out, 0, msgId)
        return 8
    }

    fun decodeChatAck(buf: ByteArray, offset: Int, length: Int): Long? {
        if (length != 8) return null
        return readLongBE(buf, offset)
    }

    fun encodeRosterPayload(entries: List<RosterEntry>, out: ByteArray): Int {
        val capped = entries.take(32)
        var pos = 1
        var written = 0
        for (entry in capped) {
            val nameBytes = truncateUtf8(entry.name, MAX_NAME_BYTES)
            if (pos + 6 + nameBytes.size > out.size) break
            writeIntBE(out, pos, entry.peerId); pos += 4
            out[pos++] = if (entry.isTalking) 1 else 0
            out[pos++] = nameBytes.size.toByte()
            System.arraycopy(nameBytes, 0, out, pos, nameBytes.size); pos += nameBytes.size
            written++
        }
        out[0] = written.toByte()
        return pos
    }

    fun decodeRosterPayload(buf: ByteArray, offset: Int, length: Int): List<RosterEntry>? {
        val end = offset + length
        if (length < 1) return null
        var pos = offset
        val count = buf[pos++].toInt() and 0xFF
        val result = ArrayList<RosterEntry>(count)
        for (i in 0 until count) {
            if (pos + 6 > end) return null
            val peerId = readIntBE(buf, pos); pos += 4
            val isTalking = buf[pos++] != 0.toByte()
            val nameLen = buf[pos++].toInt() and 0xFF
            if (pos + nameLen > end) return null
            val name = String(buf, pos, nameLen, Charsets.UTF_8).ifBlank { "Member" }
            pos += nameLen
            result.add(RosterEntry(peerId = peerId, isTalking = isTalking, name = name))
        }
        return result
    }

    fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
        val trimmed = text.trim()
        val full = trimmed.toByteArray(Charsets.UTF_8)
        if (full.size <= maxBytes) return full
        var end = trimmed.length
        while (end > 0) {
            // Never split a UTF-16 surrogate pair (e.g., emoji).
            if (Character.isHighSurrogate(trimmed[end - 1])) {
                end--
                continue
            }
            val bytes = trimmed.substring(0, end).toByteArray(Charsets.UTF_8)
            if (bytes.size <= maxBytes) return bytes
            end--
        }
        return ByteArray(0)
    }

    fun shortsToLittleEndianBytes(samples: ShortArray, count: Int, outBytes: ByteArray) {
        require(count >= 0 && count <= samples.size) { "count out of bounds" }
        require(outBytes.size >= count * 2) { "outBytes too small" }
        var j = 0
        for (i in 0 until count) {
            val s = samples[i].toInt()
            outBytes[j++] = (s and 0xFF).toByte()
            outBytes[j++] = ((s ushr 8) and 0xFF).toByte()
        }
    }

    fun littleEndianBytesToShorts(
        bytes: ByteArray,
        offset: Int,
        byteCount: Int,
        outSamples: ShortArray
    ): Int {
        require(offset >= 0 && byteCount >= 0 && offset + byteCount <= bytes.size) {
            "byte range out of bounds"
        }
        val sampleCount = byteCount / 2
        require(outSamples.size >= sampleCount) { "outSamples too small" }
        var b = offset
        for (i in 0 until sampleCount) {
            val lo = bytes[b++].toInt() and 0xFF
            val hi = bytes[b++].toInt()
            outSamples[i] = ((hi shl 8) or lo).toShort()
        }
        return sampleCount
    }

    private fun writeIntBE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 24) and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 3] = (value and 0xFF).toByte()
    }

    private fun readIntBE(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 24) or
            ((buf[offset + 1].toInt() and 0xFF) shl 16) or
            ((buf[offset + 2].toInt() and 0xFF) shl 8) or
            (buf[offset + 3].toInt() and 0xFF)
    }

    private fun writeLongBE(buf: ByteArray, offset: Int, value: Long) {
        buf[offset] = ((value ushr 56) and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 48) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 40) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 32) and 0xFF).toByte()
        buf[offset + 4] = ((value ushr 24) and 0xFF).toByte()
        buf[offset + 5] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 6] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 7] = (value and 0xFF).toByte()
    }

    private fun readLongBE(buf: ByteArray, offset: Int): Long {
        return ((buf[offset].toLong() and 0xFFL) shl 56) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 48) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 40) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 32) or
            ((buf[offset + 4].toLong() and 0xFFL) shl 24) or
            ((buf[offset + 5].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 6].toLong() and 0xFFL) shl 8) or
            (buf[offset + 7].toLong() and 0xFFL)
    }
}
