/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioPcmResamplerTest {
    @Test
    fun `downsamples 48 kHz stereo PCM16 to 16 kHz mono float32 continuously across chunks`() {
        val resampler = AudioPcmResampler(inputSampleRate = 48_000, channelCount = 2)
        val totalFrames = 4_800 // 100 ms at 48 kHz -> 1600 samples at 16 kHz
        val chunkFrames = 600
        var totalOutput = 0

        repeat(totalFrames / chunkFrames) {
            val buf = ByteBuffer.allocate(chunkFrames * 2 * 2).order(ByteOrder.LITTLE_ENDIAN)
            repeat(chunkFrames) {
                buf.putShort(16384) // +0.5 left
                buf.putShort(-16384) // -0.5 right -> mono average = 0.0
            }
            buf.flip()
            val out = resampler.processPcm16(buf)
            totalOutput += out.size
            for (s in out) {
                assertThat(s).isWithin(1e-4f).of(0f)
            }
        }
        assertThat(totalOutput).isEqualTo(1_600)
    }

    @Test
    fun `passes 16 kHz mono audio through scaled to minus1 to plus1`() {
        val resampler = AudioPcmResampler(inputSampleRate = 16_000, channelCount = 1)
        val buf = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(Short.MIN_VALUE)
        buf.putShort(0)
        buf.putShort(16384)
        buf.flip()
        val out = resampler.processPcm16(buf)
        assertThat(out).hasLength(3)
        assertThat(out[0]).isWithin(1e-4f).of(-1f)
        assertThat(out[1]).isWithin(1e-4f).of(0f)
        assertThat(out[2]).isWithin(1e-4f).of(0.5f)
    }
}
