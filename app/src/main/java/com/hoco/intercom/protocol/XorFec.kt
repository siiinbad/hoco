package com.hoco.intercom.protocol

/**
 * 1-for-N XOR Forward Error Correction encoder for bit-exact lossless recovery
 * of any single dropped UDP audio frame per block with zero added sender latency.
 */
class XorFecEncoder(
    val groupSize: Int = 4,
    val frameBytes: Int = HocoPacket.PCM_BYTES_PER_FRAME
) {
    data class FecBlock(val baseSeq: Int, val count: Int)

    private val accum = ByteArray(frameBytes)
    private var baseSeq = 0
    private var expectedNextSeq = 0
    private var count = 0

    init {
        require(groupSize in 2..8) { "groupSize must be in 2..8" }
    }

    fun onFrame(seq: Int, pcm: ByteArray, outParity: ByteArray): FecBlock? {
        require(pcm.size >= frameBytes && outParity.size >= frameBytes) {
            "PCM/parity buffer smaller than $frameBytes bytes"
        }
        if (count > 0 && seq != expectedNextSeq) {
            reset()
        }
        if (count == 0) {
            baseSeq = seq
            expectedNextSeq = seq + 1
            System.arraycopy(pcm, 0, accum, 0, frameBytes)
            count = 1
            return null
        }

        for (i in 0 until frameBytes) {
            accum[i] = (accum[i].toInt() xor pcm[i].toInt()).toByte()
        }
        expectedNextSeq = seq + 1
        count++

        if (count == groupSize) {
            val block = FecBlock(baseSeq = baseSeq, count = count)
            System.arraycopy(accum, 0, outParity, 0, frameBytes)
            reset()
            return block
        }
        return null
    }

    fun flush(outParity: ByteArray): FecBlock? {
        require(outParity.size >= frameBytes) { "parity buffer smaller than $frameBytes bytes" }
        if (count < 2) {
            reset()
            return null
        }
        val block = FecBlock(baseSeq = baseSeq, count = count)
        System.arraycopy(accum, 0, outParity, 0, frameBytes)
        reset()
        return block
    }

    fun reset() {
        count = 0
        baseSeq = 0
        expectedNextSeq = 0
        accum.fill(0)
    }
}

/**
 * Bounded XOR FEC decoder. Stores recent raw PCM frames and pending parity blocks
 * so a single missing frame in a block is recovered bit-for-bit regardless of arrival order.
 */
class XorFecDecoder(
    val frameBytes: Int = HocoPacket.PCM_BYTES_PER_FRAME,
    private val frameRingSize: Int = 24,
    private val parityRingSize: Int = 6
) {
    private class ParityEntry(val frameBytes: Int) {
        var occupied = false
        var baseSeq = 0
        var count = 0
        val xorBytes = ByteArray(frameBytes)
    }

    private val frameSeqs = IntArray(frameRingSize)
    private val frameOccupied = BooleanArray(frameRingSize)
    private val frames = Array(frameRingSize) { ByteArray(frameBytes) }
    private val parities = Array(parityRingSize) { ParityEntry(frameBytes) }
    private var parityWriteIdx = 0

    fun onDataFrame(seq: Int, pcm: ByteArray, offset: Int, outRecovered: ByteArray): Int? {
        storeFrame(seq, pcm, offset)
        // Check whether any pending parity block can now recover its single missing frame.
        for (entry in parities) {
            if (!entry.occupied) continue
            val delta = seq - entry.baseSeq
            if (delta !in 0 until entry.count) continue
            val recovered = tryRecover(entry.baseSeq, entry.count, entry.xorBytes, 0, outRecovered)
            if (recovered != null) {
                entry.occupied = false
                storeFrame(recovered, outRecovered, 0)
                return recovered
            }
        }
        return null
    }

    fun onParityFrame(
        baseSeq: Int,
        count: Int,
        parity: ByteArray,
        offset: Int,
        outRecovered: ByteArray
    ): Int? {
        if (count !in 2..8) return null
        val present = countPresentFrames(baseSeq, count)
        if (present >= count) {
            return null // Complete block already received; nothing to recover.
        }
        if (present == count - 1) {
            val recovered = tryRecover(baseSeq, count, parity, offset, outRecovered)
            if (recovered != null) {
                storeFrame(recovered, outRecovered, 0)
            }
            return recovered
        }
        // Save parity block until more data frames arrive.
        val slot = parities[parityWriteIdx]
        parityWriteIdx = (parityWriteIdx + 1) % parityRingSize
        slot.occupied = true
        slot.baseSeq = baseSeq
        slot.count = count
        System.arraycopy(parity, offset, slot.xorBytes, 0, frameBytes)
        return null
    }

    fun reset() {
        frameOccupied.fill(false)
        for (entry in parities) {
            entry.occupied = false
        }
        parityWriteIdx = 0
    }

    private fun storeFrame(seq: Int, pcm: ByteArray, offset: Int) {
        val idx = Math.floorMod(seq, frameRingSize)
        frameSeqs[idx] = seq
        frameOccupied[idx] = true
        System.arraycopy(pcm, offset, frames[idx], 0, frameBytes)
    }

    private fun findFrame(seq: Int): ByteArray? {
        val idx = Math.floorMod(seq, frameRingSize)
        return if (frameOccupied[idx] && frameSeqs[idx] == seq) frames[idx] else null
    }

    private fun countPresentFrames(baseSeq: Int, count: Int): Int {
        var present = 0
        for (i in 0 until count) {
            if (findFrame(baseSeq + i) != null) present++
        }
        return present
    }

    private fun tryRecover(
        baseSeq: Int,
        count: Int,
        parity: ByteArray,
        parityOffset: Int,
        outRecovered: ByteArray
    ): Int? {
        var missingSeq: Int? = null
        for (i in 0 until count) {
            val s = baseSeq + i
            if (findFrame(s) == null) {
                if (missingSeq != null) return null // More than one missing frame.
                missingSeq = s
            }
        }
        val targetSeq = missingSeq ?: return null
        System.arraycopy(parity, parityOffset, outRecovered, 0, frameBytes)
        for (i in 0 until count) {
            val s = baseSeq + i
            if (s == targetSeq) continue
            val frame = findFrame(s) ?: return null
            for (b in 0 until frameBytes) {
                outRecovered[b] = (outRecovered[b].toInt() xor frame[b].toInt()).toByte()
            }
        }
        return targetSeq
    }
}
