package com.hoco.intercom.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class XorFecTest {

    private fun makeFrame(seed: Int, size: Int = HocoPacket.PCM_BYTES_PER_FRAME): ByteArray =
        ByteArray(size) { i -> ((seed * 73 + i * 19) and 0xFF).toByte() }

    @Test
    fun recoversEverySingleDroppedPositionBitExact() {
        for (dropped in 0 until 4) {
            val enc = XorFecEncoder(groupSize = 4)
            val dec = XorFecDecoder()
            val frames = (0 until 4).map { makeFrame(it + 10) }
            val parity = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)
            val recovered = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)

            var block: XorFecEncoder.FecBlock? = null
            for (i in 0 until 4) {
                block = enc.onFrame(100 + i, frames[i], parity)
            }
            assertNotNull(block)
            assertEquals(100, block!!.baseSeq)
            assertEquals(4, block.count)

            for (i in 0 until 4) {
                if (i == dropped) continue
                assertNull(dec.onDataFrame(100 + i, frames[i], 0, recovered))
            }

            val seq = dec.onParityFrame(block.baseSeq, block.count, parity, 0, recovered)
            assertEquals("Should recover seq ${100 + dropped}", 100 + dropped, seq)
            assertArrayEquals("Recovered PCM must be bit-exact", frames[dropped], recovered)
        }
    }

    @Test
    fun recoversWhenParityArrivesBeforeLastDataFrame() {
        val enc = XorFecEncoder(groupSize = 4)
        val dec = XorFecDecoder()
        val frames = (0 until 4).map { makeFrame(it + 50) }
        val parity = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)
        val recovered = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)

        var block: XorFecEncoder.FecBlock? = null
        for (i in 0 until 4) {
            block = enc.onFrame(200 + i, frames[i], parity)
        }

        // Only frames 200 and 202 arrived before parity (frame 201 lost, 203 delayed).
        assertNull(dec.onDataFrame(200, frames[0], 0, recovered))
        assertNull(dec.onDataFrame(202, frames[2], 0, recovered))
        assertNull(dec.onParityFrame(block!!.baseSeq, block.count, parity, 0, recovered))

        // Once 203 arrives, decoder immediately recovers 201 bit-for-bit.
        val seq = dec.onDataFrame(203, frames[3], 0, recovered)
        assertEquals(201, seq)
        assertArrayEquals(frames[1], recovered)
    }

    @Test
    fun flushProtectsPartialBlockAndTwoDropsReturnNull() {
        val enc = XorFecEncoder(groupSize = 4)
        val dec = XorFecDecoder()
        val f0 = makeFrame(1)
        val f1 = makeFrame(2)
        val f2 = makeFrame(3)
        val parity = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)
        val recovered = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)

        assertNull(enc.onFrame(10, f0, parity))
        assertNull(enc.onFrame(11, f1, parity))
        assertNull(enc.onFrame(12, f2, parity))
        val flushed = enc.flush(parity)
        assertNotNull(flushed)
        assertEquals(10, flushed!!.baseSeq)
        assertEquals(3, flushed.count)

        // Single drop recovered.
        assertNull(dec.onDataFrame(10, f0, 0, recovered))
        assertNull(dec.onDataFrame(12, f2, 0, recovered))
        assertEquals(11, dec.onParityFrame(10, 3, parity, 0, recovered))
        assertArrayEquals(f1, recovered)

        // Two drops in a fresh decoder cannot recover.
        val dec2 = XorFecDecoder()
        assertNull(dec2.onDataFrame(10, f0, 0, recovered))
        assertNull(dec2.onParityFrame(10, 3, parity, 0, recovered))
    }
}
