/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ogg.OggExtractor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext

/**
 * Decodes local voice message files (Ogg/Opus, AAC/M4A, MP3, WAV, FLAC, WebM) into streaming
 * 16 kHz mono `float32` PCM chunks using Android's built-in `MediaExtractor` + `MediaCodec`,
 * with a Media3 `OggExtractor` fallback for older Android API levels (API 24–28).
 */
@OptIn(UnstableApi::class)
class VoiceAudioDecoder {
    suspend fun decodeToPcm16k(
        file: File,
        onChunk: suspend (samples: FloatArray) -> Unit,
    ) {
        val ctx = currentCoroutineContext()
        val primaryError = try {
            decodeWithMediaExtractor(file, ctx, onChunk)
            return
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Timber.w(e, "MediaExtractor decode failed; checking Ogg/Opus fallback")
            e
        }

        if (isOggContainer(file)) {
            decodeOggWithMedia3Fallback(file, ctx, onChunk)
        } else {
            throw primaryError
        }
    }

    private suspend fun decodeWithMediaExtractor(
        file: File,
        ctx: CoroutineContext,
        onChunk: suspend (samples: FloatArray) -> Unit,
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val audioTrackIndex = findAudioTrack(extractor)
                ?: error("No audio track found in voice message")
            extractor.selectTrack(audioTrackIndex)
            val format = extractor.getTrackFormat(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: error("Missing MIME type in audio track")
            if (!mime.startsWith("audio/")) {
                error("Track MIME is not audio: $mime")
            }

            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                streamRawExtractor(extractor, format, ctx, onChunk)
                return
            }

            val localCodec = MediaCodec.createDecoderByType(mime)
            codec = localCodec
            localCodec.configure(format, null, null, 0)
            localCodec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var resampler = buildResampler(format)
            var totalOutSamples = 0L

            while (!outputDone) {
                ctx.ensureActive()
                if (!inputDone) {
                    val inIndex = localCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inputBuffer = localCodec.getInputBuffer(inIndex) ?: continue
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            localCodec.queueInputBuffer(
                                inIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            localCodec.queueInputBuffer(
                                inIndex,
                                0,
                                sampleSize,
                                extractor.sampleTime.coerceAtLeast(0L),
                                0,
                            )
                            extractor.advance()
                        }
                    }
                }

                val outIndex = localCodec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        resampler = buildResampler(localCodec.outputFormat)
                    }
                    outIndex >= 0 -> {
                        val outputBuffer = localCodec.getOutputBuffer(outIndex)
                        if (outputBuffer != null && bufferInfo.size > 0) {
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val chunk = resampler.processPcm16(outputBuffer)
                            if (chunk.isNotEmpty()) {
                                totalOutSamples += chunk.size
                                onChunk(chunk)
                            }
                        }
                        localCodec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                            totalOutSamples >= MAX_DECODED_SAMPLES
                        ) {
                            outputDone = true
                        }
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private suspend fun streamRawExtractor(
        extractor: MediaExtractor,
        format: MediaFormat,
        ctx: CoroutineContext,
        onChunk: suspend (samples: FloatArray) -> Unit,
    ) {
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        if (encoding != AudioFormat.ENCODING_PCM_16BIT) {
            error("Unsupported raw PCM encoding: $encoding")
        }
        val resampler = buildResampler(format)
        val buffer = ByteBuffer.allocate(64 * 1024)
        var totalOutSamples = 0L
        while (totalOutSamples < MAX_DECODED_SAMPLES) {
            ctx.ensureActive()
            buffer.clear()
            val read = extractor.readSampleData(buffer, 0)
            if (read <= 0) break
            buffer.position(0)
            buffer.limit(read)
            val chunk = resampler.processPcm16(buffer)
            if (chunk.isNotEmpty()) {
                totalOutSamples += chunk.size
                onChunk(chunk)
            }
            extractor.advance()
        }
    }

    private suspend fun decodeOggWithMedia3Fallback(
        file: File,
        ctx: CoroutineContext,
        onChunk: suspend (samples: FloatArray) -> Unit,
    ) {
        val packets = ArrayList<Pair<Long, ByteArray>>()
        var trackFormat: Format? = null
        val raf = RandomAccessFile(file, "r")
        try {
            val fileLength = raf.length()
            val extractor = OggExtractor()
            val collector = object : TrackOutput {
                private val currentSample = java.io.ByteArrayOutputStream()

                override fun format(format: Format) {
                    trackFormat = format
                }

                override fun sampleData(
                    input: DataReader,
                    length: Int,
                    allowEndOfInput: Boolean,
                    sampleDataPart: Int,
                ): Int {
                    val tmp = ByteArray(length)
                    val read = input.read(tmp, 0, length)
                    if (read > 0) currentSample.write(tmp, 0, read)
                    return read
                }

                override fun sampleData(
                    data: ParsableByteArray,
                    length: Int,
                    sampleDataPart: Int,
                ) {
                    val tmp = ByteArray(length)
                    data.readBytes(tmp, 0, length)
                    currentSample.write(tmp)
                }

                override fun sampleMetadata(
                    timeUs: Long,
                    flags: Int,
                    size: Int,
                    offset: Int,
                    cryptoData: TrackOutput.CryptoData?,
                ) {
                    val bytes = currentSample.toByteArray()
                    currentSample.reset()
                    if (bytes.isNotEmpty()) {
                        packets.add(timeUs.coerceAtLeast(0L) to bytes)
                    }
                }
            }
            val output = object : ExtractorOutput {
                override fun track(id: Int, type: Int): TrackOutput = collector
                override fun endTracks() = Unit
                override fun seekMap(seekMap: SeekMap) = Unit
            }
            extractor.init(output)

            var input = DefaultExtractorInput(raf.asDataReader(), 0L, fileLength)
            val positionHolder = PositionHolder()
            while (true) {
                ctx.ensureActive()
                val result = extractor.read(input, positionHolder)
                if (result == Extractor.RESULT_END_OF_INPUT) break
                if (result == Extractor.RESULT_SEEK) {
                    raf.seek(positionHolder.position)
                    input = DefaultExtractorInput(raf.asDataReader(), positionHolder.position, fileLength)
                }
            }
            extractor.release()
        } finally {
            runCatching { raf.close() }
        }

        val resolvedFormat = trackFormat ?: error("Media3 OggExtractor found no audio format")
        val mime = when (resolvedFormat.sampleMimeType) {
            MimeTypes.AUDIO_OPUS -> MediaFormat.MIMETYPE_AUDIO_OPUS
            MimeTypes.AUDIO_VORBIS -> MediaFormat.MIMETYPE_AUDIO_VORBIS
            MimeTypes.AUDIO_FLAC -> MediaFormat.MIMETYPE_AUDIO_FLAC
            else -> error("Unsupported Ogg codec: ${resolvedFormat.sampleMimeType}")
        }
        val sampleRate = resolvedFormat.sampleRate.takeIf { it > 0 } ?: 48_000
        val channels = resolvedFormat.channelCount.takeIf { it > 0 } ?: 1
        val mediaFormat = MediaFormat.createAudioFormat(mime, sampleRate, channels).apply {
            resolvedFormat.initializationData.forEachIndexed { idx, bytes ->
                setByteBuffer("csd-$idx", ByteBuffer.wrap(bytes))
            }
        }

        var codec: MediaCodec? = null
        try {
            val localCodec = MediaCodec.createDecoderByType(mime)
            codec = localCodec
            localCodec.configure(mediaFormat, null, null, 0)
            localCodec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var packetIndex = 0
            var inputDone = false
            var outputDone = false
            var resampler = AudioPcmResampler(sampleRate, channels)
            var totalOutSamples = 0L

            while (!outputDone) {
                ctx.ensureActive()
                if (!inputDone) {
                    val inIndex = localCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuffer = localCodec.getInputBuffer(inIndex) ?: continue
                        inBuffer.clear()
                        if (packetIndex >= packets.size) {
                            localCodec.queueInputBuffer(
                                inIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            val (timeUs, data) = packets[packetIndex++]
                            if (data.size <= inBuffer.remaining()) {
                                inBuffer.put(data)
                                localCodec.queueInputBuffer(inIndex, 0, data.size, timeUs, 0)
                            }
                        }
                    }
                }

                val outIndex = localCodec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        resampler = buildResampler(localCodec.outputFormat)
                    }
                    outIndex >= 0 -> {
                        val outBuffer = localCodec.getOutputBuffer(outIndex)
                        if (outBuffer != null && bufferInfo.size > 0) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val chunk = resampler.processPcm16(outBuffer)
                            if (chunk.isNotEmpty()) {
                                totalOutSamples += chunk.size
                                onChunk(chunk)
                            }
                        }
                        localCodec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                            totalOutSamples >= MAX_DECODED_SAMPLES
                        ) {
                            outputDone = true
                        }
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun buildResampler(format: MediaFormat): AudioPcmResampler {
        val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else {
            AudioPcmResampler.TARGET_SAMPLE_RATE
        }
        val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else {
            1
        }
        return AudioPcmResampler(
            inputSampleRate = sampleRate.coerceAtLeast(1),
            channelCount = channels.coerceAtLeast(1),
        )
    }

    private fun isOggContainer(file: File): Boolean = runCatching {
        file.inputStream().use { stream ->
            val header = ByteArray(4)
            stream.read(header) == 4 &&
                header[0] == 'O'.code.toByte() &&
                header[1] == 'g'.code.toByte() &&
                header[2] == 'g'.code.toByte() &&
                header[3] == 'S'.code.toByte()
        }
    }.getOrDefault(false)

    private fun RandomAccessFile.asDataReader(): DataReader = DataReader { buffer, offset, length ->
        val read = this.read(buffer, offset, length)
        if (read < 0) C.RESULT_END_OF_INPUT else read
    }

    companion object {
        private const val CODEC_TIMEOUT_US = 10_000L
        // Safety cap: 60 minutes at 16 kHz.
        private const val MAX_DECODED_SAMPLES = 60L * 60L * AudioPcmResampler.TARGET_SAMPLE_RATE
    }
}
