package com.hoco.intercom.security

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated encryption (AES-256-GCM) and replay protection primitives.
 * Uses only standard JDK/Android crypto APIs — zero third-party dependencies.
 */
object HocoCrypto {
    const val KEY_BITS = 256
    const val NONCE_SIZE = 12
    const val GCM_TAG_BITS = 128
    const val GCM_TAG_BYTES = 16
    const val DEFAULT_PBKDF2_ITERATIONS = 100_000
    const val ROOM_CODE_LENGTH = 10
    const val MAX_SESSION_SALT = 0xFFFFFF

    private val secureRandom = SecureRandom()

    /** Generates an unambiguous 10-char room code (~49.5 bits entropy, resists offline table attacks). */
    fun generateRoomCode(length: Int = ROOM_CODE_LENGTH): String {
        require(length in 4..32) { "length must be in 4..32" }
        val chars = CharArray(length) {
            PASSPHRASE_ALPHABET[secureRandom.nextInt(PASSPHRASE_ALPHABET.length)]
        }
        return String(chars)
    }

    /** Strips formatting dashes/spaces and validates an exact room code. */
    fun normalizeRoomCode(raw: String, expectedLength: Int = ROOM_CODE_LENGTH): String? {
        val clean = raw.lowercase().filter { it != '-' && !it.isWhitespace() }
        if (clean.length != expectedLength) return null
        return if (clean.all { it in PASSPHRASE_ALPHABET }) clean else null
    }

    fun formatRoomCode(code: String): String {
        val clean = code.lowercase().filter { it != '-' && !it.isWhitespace() }
        return if (clean.length == ROOM_CODE_LENGTH) {
            "${clean.substring(0, 5)}-${clean.substring(5, 10)}"
        } else {
            code
        }
    }

    fun generatePassphrase(length: Int = 8): String {
        require(length in 8..63) { "length must be in 8..63" }
        val chars = CharArray(length) {
            PASSPHRASE_ALPHABET[secureRandom.nextInt(PASSPHRASE_ALPHABET.length)]
        }
        return String(chars)
    }

    private const val PASSPHRASE_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

    /** Generates a random non-zero 24-bit per-transport salt to keep GCM nonces unique across rejoins. */
    fun generateSessionSalt(): Int {
        return secureRandom.nextInt(MAX_SESSION_SALT) + 1
    }

    /** Generates a client peerId in 2..MAX_SESSION_SALT so it never collides with host peerId 1. */
    fun generatePeerId(): Int {
        return secureRandom.nextInt(MAX_SESSION_SALT - 1) + 2
    }

    fun deriveRoomKey(
        secret: String,
        saltContext: String,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS
    ): SecretKey {
        require(secret.isNotEmpty()) { "secret must not be empty" }
        val salt = "hoco-v2:$saltContext".toByteArray(Charsets.UTF_8)
        val chars = secret.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        val keyBytes = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
        return try {
            SecretKeySpec(keyBytes, "AES")
        } finally {
            keyBytes.fill(0)
        }
    }

    /**
     * Builds a unique 12-byte GCM nonce: [direction:1][sessionSalt:3 BE][counter:8 BE].
     * Distinct direction bytes and per-transport salts prevent nonce reuse across peers and rejoins.
     */
    fun buildGcmNonce(direction: Byte, sessionSalt: Int, counter: Long, outNonce: ByteArray) {
        require(outNonce.size >= NONCE_SIZE) { "outNonce must be at least $NONCE_SIZE bytes" }
        require(sessionSalt in 1..MAX_SESSION_SALT) { "sessionSalt must be in 1..$MAX_SESSION_SALT" }
        outNonce[0] = direction
        outNonce[1] = ((sessionSalt ushr 16) and 0xFF).toByte()
        outNonce[2] = ((sessionSalt ushr 8) and 0xFF).toByte()
        outNonce[3] = (sessionSalt and 0xFF).toByte()
        outNonce[4] = ((counter ushr 56) and 0xFF).toByte()
        outNonce[5] = ((counter ushr 48) and 0xFF).toByte()
        outNonce[6] = ((counter ushr 40) and 0xFF).toByte()
        outNonce[7] = ((counter ushr 32) and 0xFF).toByte()
        outNonce[8] = ((counter ushr 24) and 0xFF).toByte()
        outNonce[9] = ((counter ushr 16) and 0xFF).toByte()
        outNonce[10] = ((counter ushr 8) and 0xFF).toByte()
        outNonce[11] = (counter and 0xFF).toByte()
    }
}

/**
 * Per-session AES-256-GCM cipher with separate seal/open instances and scratch nonces.
 */
class SessionCipher(private val key: SecretKey) {
    private val encCipher: Cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val decCipher: Cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val encNonce = ByteArray(HocoCrypto.NONCE_SIZE)
    private val decNonce = ByteArray(HocoCrypto.NONCE_SIZE)

    @Synchronized
    fun seal(
        direction: Byte,
        sessionSalt: Int,
        counter: Long,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
        plaintext: ByteArray?,
        plaintextOffset: Int,
        plaintextLength: Int,
        outBuf: ByteArray,
        outOffset: Int
    ): Int {
        HocoCrypto.buildGcmNonce(direction, sessionSalt, counter, encNonce)
        encCipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(HocoCrypto.GCM_TAG_BITS, encNonce))
        encCipher.updateAAD(aad, aadOffset, aadLength)
        return if (plaintext != null && plaintextLength > 0) {
            encCipher.doFinal(plaintext, plaintextOffset, plaintextLength, outBuf, outOffset)
        } else {
            encCipher.doFinal(EMPTY_BYTES, 0, 0, outBuf, outOffset)
        }
    }

    /**
     * Authenticates and decrypts into [outPlaintext]. Returns plaintext byte count,
     * or -1 on authentication failure (tampered, wrong key, wrong salt, or wrong AAD).
     */
    @Synchronized
    fun open(
        direction: Byte,
        sessionSalt: Int,
        counter: Long,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
        ciphertext: ByteArray,
        ciphertextOffset: Int,
        ciphertextLength: Int,
        outPlaintext: ByteArray
    ): Int {
        if (ciphertextLength < HocoCrypto.GCM_TAG_BYTES) return -1
        HocoCrypto.buildGcmNonce(direction, sessionSalt, counter, decNonce)
        return try {
            decCipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(HocoCrypto.GCM_TAG_BITS, decNonce))
            decCipher.updateAAD(aad, aadOffset, aadLength)
            decCipher.doFinal(ciphertext, ciphertextOffset, ciphertextLength, outPlaintext, 0)
        } catch (_: Throwable) {
            -1
        }
    }

    private companion object {
        val EMPTY_BYTES = ByteArray(0)
    }
}

/**
 * 256-packet sliding anti-replay window (tolerates multi-peer counter strides across 8 peers).
 * Split into [canAccept] and [markAccepted] so unauthenticated packets can never poison the window.
 */
class ReplayWindow {
    private var highestCounter: Long = 0L
    private val words = LongArray(WORDS)

    @Synchronized
    fun canAccept(counter: Long): Boolean {
        if (counter <= 0L) return false
        if (highestCounter == 0L) return true
        val diff = counter - highestCounter
        if (diff > 0L) return true
        val age = -diff
        if (age >= WINDOW_SIZE) return false
        val idx = age.toInt()
        return (words[idx ushr 6] and (1L shl (idx and 63))) == 0L
    }

    @Synchronized
    fun markAccepted(counter: Long) {
        if (counter <= 0L) return
        if (highestCounter == 0L) {
            highestCounter = counter
            words.fill(0L)
            words[0] = 1L
            return
        }
        val diff = counter - highestCounter
        if (diff > 0L) {
            if (diff >= WINDOW_SIZE) {
                words.fill(0L)
                words[0] = 1L
            } else {
                val shift = diff.toInt()
                val wordShift = shift ushr 6
                val bitShift = shift and 63
                for (i in WORDS - 1 downTo 0) {
                    val src = i - wordShift
                    words[i] = when {
                        src < 0 -> 0L
                        bitShift == 0 -> words[src]
                        else -> {
                            val hi = words[src] shl bitShift
                            val lo = if (src - 1 >= 0) words[src - 1] ushr (64 - bitShift) else 0L
                            hi or lo
                        }
                    }
                }
                words[0] = words[0] or 1L
            }
            highestCounter = counter
        } else {
            val age = -diff
            if (age < WINDOW_SIZE) {
                val idx = age.toInt()
                words[idx ushr 6] = words[idx ushr 6] or (1L shl (idx and 63))
            }
        }
    }

    @Synchronized
    fun reset() {
        highestCounter = 0L
        words.fill(0L)
    }

    companion object {
        private const val WORDS = 4
        const val WINDOW_SIZE = 256L
    }
}
