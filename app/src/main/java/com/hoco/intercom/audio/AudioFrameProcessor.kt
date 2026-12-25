package com.hoco.intercom.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Seam for in-place 10 ms PCM frame processing.
 * Allows plugging in RNNoise (JNI) in a later phase without touching audio/net layers.
 */
interface AudioFrameProcessor {
    fun process(samples: ShortArray, count: Int)
    fun reset() {}
}

/**
 * Voice DSP chain tuned for native 48 kHz / 10 ms speech (bypassed for bit-exact raw mode):
 * 1. 2nd-order Butterworth high-pass biquad (~100 Hz, -12 dB/oct) strips rumble and wind.
 * 2. Gentle high-shelf vocal presence boost (~+2.5 dB above 2.5 kHz) sharpens consonants.
 * 3. Smooth noise gate + gentle speech leveler for clear pauses and even volume.
 * 4. Soft limiter ceiling to prevent harsh clipping.
 */
class BasicVoiceFilter(
    sampleRate: Int = 48_000,
    cutoffHz: Float = 100f,
    presenceHz: Float = 2_500f,
    presenceGainDb: Float = 2.5f,
    private val gateThreshold: Float = 0.012f,
    private val gateFloor: Float = 0.10f,
    private val targetSpeechRms: Float = 0.18f,
    private val limiterThreshold: Float = 26_000f
) : AudioFrameProcessor {

    // High-pass biquad coefficients & state (Direct Form I).
    private val hpB0: Float
    private val hpB1: Float
    private val hpB2: Float
    private val hpA1: Float
    private val hpA2: Float
    private var hpX1 = 0f
    private var hpX2 = 0f
    private var hpY1 = 0f
    private var hpY2 = 0f

    // High-shelf presence biquad coefficients & state.
    private val hsB0: Float
    private val hsB1: Float
    private val hsB2: Float
    private val hsA1: Float
    private val hsA2: Float
    private var hsX1 = 0f
    private var hsX2 = 0f
    private var hsY1 = 0f
    private var hsY2 = 0f

    // Smoothed envelope state (reused with zero per-frame allocations).
    private var gateGain = 0.25f
    private var levelGain = 1.0f
    private var eqScratch = FloatArray(480)

    init {
        val sr = sampleRate.toDouble()
        val nyquistLimit = sr * 0.45

        // 2nd-order Butterworth HPF (Q = 1/sqrt(2)).
        val hpW0 = 2.0 * PI * cutoffHz.toDouble().coerceAtMost(nyquistLimit) / sr
        val hpCos = cos(hpW0)
        val hpAlpha = sin(hpW0) / sqrt(2.0)
        val hpA0 = 1.0 + hpAlpha
        hpB0 = (((1.0 + hpCos) * 0.5) / hpA0).toFloat()
        hpB1 = (-(1.0 + hpCos) / hpA0).toFloat()
        hpB2 = hpB0
        hpA1 = ((-2.0 * hpCos) / hpA0).toFloat()
        hpA2 = ((1.0 - hpAlpha) / hpA0).toFloat()

        // RBJ high-shelf filter (slope S = 1.0 => Q = 1/sqrt(2)).
        val amp = 10.0.pow(presenceGainDb.toDouble() / 40.0)
        val hsW0 = 2.0 * PI * presenceHz.toDouble().coerceAtMost(nyquistLimit) / sr
        val hsCos = cos(hsW0)
        val hsAlpha = sin(hsW0) * 0.5 * sqrt(2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(amp) * hsAlpha
        val hsA0 = (amp + 1.0) - (amp - 1.0) * hsCos + twoSqrtAAlpha
        hsB0 = (amp * ((amp + 1.0) + (amp - 1.0) * hsCos + twoSqrtAAlpha) / hsA0).toFloat()
        hsB1 = (-2.0 * amp * ((amp - 1.0) + (amp + 1.0) * hsCos) / hsA0).toFloat()
        hsB2 = (amp * ((amp + 1.0) + (amp - 1.0) * hsCos - twoSqrtAAlpha) / hsA0).toFloat()
        hsA1 = (2.0 * ((amp - 1.0) - (amp + 1.0) * hsCos) / hsA0).toFloat()
        hsA2 = (((amp + 1.0) - (amp - 1.0) * hsCos - twoSqrtAAlpha) / hsA0).toFloat()
    }

    override fun process(samples: ShortArray, count: Int) {
        val limit = minOf(count, samples.size)
        if (limit <= 0) return
        if (eqScratch.size < limit) {
            eqScratch = FloatArray(limit)
        }

        // Pass 1: high-pass + presence shelf + post-EQ RMS measurement.
        var sumSq = 0.0
        for (i in 0 until limit) {
            val x = samples[i].toFloat()

            val hpY = hpB0 * x + hpB1 * hpX1 + hpB2 * hpX2 - hpA1 * hpY1 - hpA2 * hpY2
            hpX2 = hpX1
            hpX1 = x
            hpY2 = hpY1
            hpY1 = hpY

            val hsY = hsB0 * hpY + hsB1 * hsX1 + hsB2 * hsX2 - hsA1 * hsY1 - hsA2 * hsY2
            hsX2 = hsX1
            hsX1 = hpY
            hsY2 = hsY1
            hsY1 = hsY

            eqScratch[i] = hsY
            val norm = hsY / 32768.0
            sumSq += norm * norm
        }

        val rms = sqrt(sumSq / limit).toFloat()

        // Smooth noise gate: fast open on speech (~5 ms), gentle ~120 ms close on pauses at 10 ms/frame.
        val targetGate = if (rms >= gateThreshold) 1.0f else gateFloor
        val prevGate = gateGain
        val gateRate = if (targetGate > prevGate) 0.50f else 0.08f
        val nextGate = prevGate + (targetGate - prevGate) * gateRate
        gateGain = nextGate

        // Gentle speech leveler active only when speech opens the gate.
        val prevLevel = levelGain
        val nextLevel = if (nextGate > 0.5f && rms > gateThreshold * 1.25f) {
            val desired = (targetSpeechRms / rms).coerceIn(0.8f, 2.2f)
            prevLevel + (desired - prevLevel) * 0.06f
        } else {
            prevLevel
        }
        levelGain = nextLevel

        // Pass 2: sample-ramped gain (no step clicks) + soft limiter.
        val invLimit = 1f / limit.toFloat()
        for (i in 0 until limit) {
            val t = (i + 1) * invLimit
            val gain = (prevGate + (nextGate - prevGate) * t) *
                (prevLevel + (nextLevel - prevLevel) * t)
            val limited = softLimit(eqScratch[i] * gain)
            samples[i] = limited.toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
    }

    override fun reset() {
        hpX1 = 0f
        hpX2 = 0f
        hpY1 = 0f
        hpY2 = 0f
        hsX1 = 0f
        hsX2 = 0f
        hsY1 = 0f
        hsY2 = 0f
        gateGain = 0.25f
        levelGain = 1.0f
    }

    private fun softLimit(sample: Float): Float {
        val magnitude = abs(sample)
        if (magnitude <= limiterThreshold) return sample
        val excess = magnitude - limiterThreshold
        val compressed = limiterThreshold + excess / (1f + excess / 4_000f)
        return if (sample >= 0f) compressed else -compressed
    }

    companion object {
        /** Returns a normalized perceptual level in [0f, 1f] for UI feedback. */
        fun computeRmsLevel(samples: ShortArray, count: Int): Float {
            val limit = minOf(count, samples.size)
            if (limit <= 0) return 0f
            var sumSq = 0.0
            for (i in 0 until limit) {
                val n = samples[i] / 32768.0
                sumSq += n * n
            }
            val rms = sqrt(sumSq / limit).toFloat()
            // Boost quiet-to-normal speech so the matte halo reacts naturally.
            return (rms * 3.5f).coerceIn(0f, 1f)
        }
    }
}
