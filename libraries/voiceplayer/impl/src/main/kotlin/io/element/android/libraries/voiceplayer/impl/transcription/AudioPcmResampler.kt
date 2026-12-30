/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

/**
 * Stateful streaming PCM converter that downmixes interleaved 16-bit signed PCM frames
 * (any channel count) to mono `float32` in `[-1.0, 1.0]` and resamples to 16 kHz.
 *
 * Carrying the fractional phase offset across calls prevents clicks or dropped samples
 * at `MediaCodec` output buffer boundaries.
 */
class AudioPcmResampler(
    private val inputSampleRate: Int,
    private val channelCount: Int,
    private val outputSampleRate: Int = TARGET_SAMPLE_RATE,
) {
    private val step: Double
    private var nextInputPos: Double = 0.0
    private var hasPrevSample: Boolean = false
    private var prevSample: Float = 0f

    init {
        require(inputSampleRate > 0) { "inputSampleRate must be positive: $inputSampleRate" }
        require(channelCount > 0) { "channelCount must be positive: $channelCount" }
        require(outputSampleRate > 0) { "outputSampleRate must be positive: $outputSampleRate" }
        step = inputSampleRate.toDouble() / outputSampleRate.toDouble()
    }

    /**
     * Converts a little-endian 16-bit PCM [ByteBuffer] slice (`position..limit`) into
     * resampled mono float samples at [outputSampleRate].
     */
    fun processPcm16(buffer: ByteBuffer): FloatArray {
        val duplicate = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val totalShorts = duplicate.remaining() / 2
        val frameCount = totalShorts / channelCount
        if (frameCount <= 0) return FloatArray(0)

        val mono = FloatArray(frameCount)
        val invChannels = 1f / (channelCount * 32768f)
        for (i in 0 until frameCount) {
            var sum = 0
            for (ch in 0 until channelCount) {
                sum += duplicate.short.toInt()
            }
            mono[i] = (sum * invChannels).coerceIn(-1f, 1f)
        }
        return processMono(mono, frameCount)
    }

    /**
     * Converts a mono float chunk (`0 until frameCount`) at [inputSampleRate] into
     * [outputSampleRate] samples.
     */
    fun processMono(mono: FloatArray, frameCount: Int = mono.size): FloatArray {
        if (frameCount <= 0) return FloatArray(0)
        if (inputSampleRate == outputSampleRate) {
            return mono.copyOf(frameCount)
        }

        val estimated = ceil((frameCount + 1) / step).toInt() + 2
        val out = FloatArray(estimated)
        var outCount = 0

        if (step > 1.0) {
            // Downsampling with box-averaged anti-aliasing window centered around nextInputPos.
            while (nextInputPos < frameCount) {
                val center = nextInputPos
                val start = (center - step * 0.5).toInt().coerceAtLeast(if (hasPrevSample) -1 else 0)
                val end = (center + step * 0.5).toInt().coerceAtMost(frameCount - 1)
                var sum = 0f
                var weight = 0
                for (i in start..end) {
                    val sample = if (i < 0) prevSample else mono[i]
                    sum += sample
                    weight++
                }
                if (outCount >= out.size) break
                out[outCount++] = if (weight > 0) sum / weight else mono[center.toInt().coerceIn(0, frameCount - 1)]
                nextInputPos += step
            }
        } else {
            // Upsampling with linear interpolation.
            while (nextInputPos < frameCount) {
                val idx = nextInputPos.toInt()
                val frac = (nextInputPos - idx).toFloat()
                val a = when {
                    idx < 0 -> prevSample
                    else -> mono[idx]
                }
                val b = when {
                    idx + 1 < frameCount -> mono[idx + 1]
                    else -> mono[frameCount - 1]
                }
                if (outCount >= out.size) break
                out[outCount++] = a + (b - a) * frac
                nextInputPos += step
            }
        }

        prevSample = mono[frameCount - 1]
        hasPrevSample = true
        nextInputPos -= frameCount
        return out.copyOf(outCount)
    }

    companion object {
        const val TARGET_SAMPLE_RATE: Int = 16_000
    }
}
