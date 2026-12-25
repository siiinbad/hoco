package com.hoco.intercom.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JitterBufferTest {

    private fun frame(value: Short) = ShortArray(4) { value }

    @Test
    fun waitsForTargetDepthThenPlaysInOrder() {
        val jb = JitterBuffer(frameSize = 4, capacity = 8, targetDepth = 3)
        val out = ShortArray(4)

        jb.push(0, frame(10))
        assertFalse(jb.poll(out))
        jb.push(1, frame(20))
        assertFalse(jb.poll(out))
        jb.push(2, frame(30))

        assertTrue(jb.poll(out))
        assertEquals(10, out[0].toInt())
        assertTrue(jb.poll(out))
        assertEquals(20, out[0].toInt())
        assertTrue(jb.poll(out))
        assertEquals(30, out[0].toInt())
        assertFalse(jb.poll(out))
    }

    @Test
    fun reordersOutOfOrderFramesAndDropsDuplicatesAndLate() {
        val jb = JitterBuffer(frameSize = 4, capacity = 8, targetDepth = 3)
        val out = ShortArray(4)

        jb.push(10, frame(100))
        jb.push(12, frame(120))
        jb.push(11, frame(110))
        jb.push(11, frame(999)) // duplicate must be ignored

        assertTrue(jb.poll(out))
        assertEquals(100, out[0].toInt())
        jb.push(9, frame(50)) // late frame must be ignored
        assertTrue(jb.poll(out))
        assertEquals(110, out[0].toInt())
        assertTrue(jb.poll(out))
        assertEquals(120, out[0].toInt())
    }

    @Test
    fun gapReturnsFalseThenContinuesWithNextFrame() {
        val jb = JitterBuffer(frameSize = 4, capacity = 8, targetDepth = 3)
        val out = ShortArray(4)

        jb.push(1, frame(1))
        jb.push(3, frame(3))
        jb.push(4, frame(4))

        assertTrue(jb.poll(out))
        assertEquals(1, out[0].toInt())
        assertFalse(jb.poll(out)) // seq 2 missing
        assertTrue(jb.poll(out))
        assertEquals(3, out[0].toInt())
    }

    @Test
    fun resetClearsBufferedState() {
        val jb = JitterBuffer(frameSize = 4, capacity = 8, targetDepth = 2)
        val out = ShortArray(4)

        jb.push(0, frame(7))
        jb.push(1, frame(8))
        jb.reset()

        assertFalse(jb.poll(out))
    }

    @Test
    fun handlesWraparoundWhileBuffering() {
        val jb = JitterBuffer(frameSize = 4, capacity = 8, targetDepth = 3)
        val out = ShortArray(4)

        jb.push(Int.MIN_VALUE, frame(20))
        jb.push(Int.MAX_VALUE, frame(10))
        jb.push(Int.MIN_VALUE + 1, frame(30))

        assertTrue(jb.poll(out))
        assertEquals(10, out[0].toInt())
        assertTrue(jb.poll(out))
        assertEquals(20, out[0].toInt())
        assertTrue(jb.poll(out))
        assertEquals(30, out[0].toInt())
    }

    @Test
    fun resyncsOnLargeJumpWhileBuffering() {
        val jb = JitterBuffer(frameSize = 4, capacity = 8, targetDepth = 3)
        val out = ShortArray(4)

        jb.push(10, frame(10))
        jb.push(50, frame(50))
        jb.push(51, frame(51))
        jb.push(52, frame(52))

        assertTrue(jb.poll(out))
        assertEquals(50, out[0].toInt())
        assertTrue(jb.poll(out))
        assertEquals(51, out[0].toInt())
        assertTrue(jb.poll(out))
        assertEquals(52, out[0].toInt())
    }
}
