package com.hoco.intercom.protocol

/**
 * Bounded jitter buffer ordered by sequence number (handles wraparound).
 * Buffers [targetDepth] frames (default 30 ms at 10 ms/frame) before starting playout.
 */
class JitterBuffer(
    private val frameSize: Int = HocoPacket.SAMPLES_PER_FRAME,
    private val capacity: Int = 8,
    private val targetDepth: Int = 3
) {
    private val slots = Array(capacity) { ShortArray(frameSize) }
    private val slotSeqs = IntArray(capacity)
    private val slotOccupied = BooleanArray(capacity)

    private var primed = false
    private var nextSeq = 0
    private var bufferedCount = 0

    init {
        require(capacity >= targetDepth && targetDepth >= 1) {
            "capacity ($capacity) must be >= targetDepth ($targetDepth) >= 1"
        }
    }

    @Synchronized
    fun push(seq: Int, pcm: ShortArray, count: Int = pcm.size) {
        val copyLen = minOf(count, frameSize)
        if (!primed) {
            if (bufferedCount == 0) {
                nextSeq = seq
            } else {
                val delta = seq - nextSeq
                if (delta < 0) {
                    nextSeq = seq
                } else if (delta >= capacity) {
                    clearSlots()
                    nextSeq = seq
                }
            }
        } else {
            val delta = seq - nextSeq
            if (delta < 0) {
                return // Too late; already played past this frame.
            }
            if (delta >= capacity) {
                // Big jump (new talk burst or long outage): resync smoothly to this packet.
                clearSlots()
                nextSeq = seq
                primed = false
            }
        }

        val index = Math.floorMod(seq, capacity)
        if (slotOccupied[index] && slotSeqs[index] == seq) {
            return // Duplicate frame.
        }
        val wasOccupied = slotOccupied[index]
        if (wasOccupied) {
            // Slot collision means we drifted far ahead; only replace older frame.
            if (seq - slotSeqs[index] <= 0) return
        } else {
            bufferedCount++
        }

        System.arraycopy(pcm, 0, slots[index], 0, copyLen)
        if (copyLen < frameSize) {
            slots[index].fill(0, copyLen, frameSize)
        }
        slotSeqs[index] = seq
        slotOccupied[index] = true

        if (!primed && bufferedCount >= targetDepth) {
            primed = true
        }
    }

    @Synchronized
    fun poll(out: ShortArray): Boolean {
        if (!primed) return false

        val index = Math.floorMod(nextSeq, capacity)
        val hasFrame = slotOccupied[index] && slotSeqs[index] == nextSeq
        if (hasFrame) {
            val copyLen = minOf(out.size, frameSize)
            System.arraycopy(slots[index], 0, out, 0, copyLen)
            slotOccupied[index] = false
            bufferedCount--
            nextSeq++
            return true
        }

        // Frame missing: advance sequence so the next arrived frame plays on time.
        nextSeq++
        if (bufferedCount == 0) {
            primed = false
        }
        return false
    }

    @Synchronized
    fun reset() {
        clearSlots()
        primed = false
        nextSeq = 0
    }

    private fun clearSlots() {
        slotOccupied.fill(false)
        bufferedCount = 0
    }
}
