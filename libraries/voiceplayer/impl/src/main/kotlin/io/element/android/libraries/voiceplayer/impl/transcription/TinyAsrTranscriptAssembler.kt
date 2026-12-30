/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class TinyAsrWordJson(
    @SerialName("text") val text: String,
    @SerialName("start") val start: Double = 0.0,
    @SerialName("end") val end: Double = 0.0,
    @SerialName("join") val join: Boolean = false,
)

/**
 * Incrementally parses JSON word arrays emitted by `tinyasr_file_next` and formats clean
 * human-readable Persian/English text while honoring `join` flags and `tinypar` paragraph breaks.
 */
class TinyAsrTranscriptAssembler {
    private val builder = StringBuilder()

    fun appendJsonChunk(jsonChunk: String): Boolean {
        if (jsonChunk.isBlank()) return false
        val words = runCatching {
            parser.decodeFromString<List<TinyAsrWordJson>>(jsonChunk)
        }.getOrElse { return false }
        if (words.isEmpty()) return false

        var changed = false
        for (word in words) {
            val raw = word.text
            if (raw.isEmpty()) continue
            if (raw == "\n" || raw == "\n\n") {
                val trimmedEnd = builder.trimEnd { it == ' ' || it == '\t' }.length
                builder.setLength(trimmedEnd)
                if (builder.isNotEmpty() && !builder.endsWith('\n')) {
                    builder.append(raw)
                    changed = true
                }
                continue
            }

            if (builder.isNotEmpty()) {
                val last = builder.last()
                val needsSpace = !word.join && last != ' ' && last != '\n' && !raw.startsWith(' ')
                if (needsSpace) {
                    builder.append(' ')
                }
            }
            builder.append(raw)
            changed = true
        }
        return changed
    }

    fun currentText(): String = builder.toString().trim()

    companion object {
        private val parser = Json {
            ignoreUnknownKeys = true
        }

        private val rtlCodes = setOf("fa", "ar", "he", "ur", "ku-sorani", "ps")

        /**
         * Returns `true` when the detected language code or text content is predominantly RTL.
         */
        fun isRtlLanguage(lang: String?, text: String): Boolean {
            if (!lang.isNullOrBlank() && lang.lowercase() in rtlCodes) {
                return true
            }
            for (ch in text) {
                if (ch.isLetter()) {
                    val dir = Character.getDirectionality(ch)
                    return dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                        dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
                }
            }
            return false
        }
    }
}
