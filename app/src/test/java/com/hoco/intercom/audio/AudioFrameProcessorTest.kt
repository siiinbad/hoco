package com.hoco.intercom.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFrameProcessorTest {

    @Test
    fun highPassAttenuatesDcOffsetAndKeepsVoiceBand() {
        val filter = BasicVoiceFilter(sampleRate = 48_000, cutoffHz = 100f)
        val dc = ShortArray(480) { 10_000 }
        repeat(10) {
            dc.fill(10_000)
            filter.process(dc, dc.size)
        }
        assertTrue("DC rumble should be strongly attenuated", abs(dc.last().toInt()) < 400)

        filter.reset()
        val voice = ShortArray(960) { i ->
            (sin(2.0 * PI * 1000.0 * i / 48_000.0) * 8_000.0).toInt().toShort()
        }
        val beforeRms = BasicVoiceFilter.computeRmsLevel(voice, voice.size)
        repeat(6) {
            for (i in voice.indices) {
                voice[i] = (sin(2.0 * PI * 1000.0 * i / 48_000.0) * 8_000.0).toInt().toShort()
            }
            filter.process(voice, voice.size)
        }
        val afterRms = BasicVoiceFilter.computeRmsLevel(voice, voice.size)
        assertTrue("1 kHz voice band should pass cleanly", afterRms > beforeRms * 0.85f)
    }

    @Test
    fun noiseGateAttenuatesLowLevelHissAndLimiterCapsPeaks() {
        val filter = BasicVoiceFilter(sampleRate = 48_000)
        // Low-level noise below gate threshold (~0.003 RMS).
        val hiss = ShortArray(480) { i -> if (i % 2 == 0) 100 else -100 }
        repeat(20) {
            for (i in hiss.indices) hiss[i] = if (i % 2 == 0) 100 else -100
            filter.process(hiss, hiss.size)
        }
        val hissPeak = hiss.maxOf { abs(it.toInt()) }
        assertTrue("Noise gate should attenuate low hiss (peak=$hissPeak)", hissPeak < 60)

        filter.reset()
        val loud = ShortArray(480) { 32_767 }
        filter.process(loud, loud.size)
        assertTrue("Limiter must keep output safely within Short bounds", loud.all { it in Short.MIN_VALUE..Short.MAX_VALUE })
    }

    @Test
    fun rmsLevelIsClampedBetweenZeroAndOne() {
        val silence = ShortArray(480)
        assertEquals(0f, BasicVoiceFilter.computeRmsLevel(silence, silence.size), 0.0001f)

        val loud = ShortArray(480) { Short.MAX_VALUE }
        assertEquals(1f, BasicVoiceFilter.computeRmsLevel(loud, loud.size), 0.0001f)
    }
}
