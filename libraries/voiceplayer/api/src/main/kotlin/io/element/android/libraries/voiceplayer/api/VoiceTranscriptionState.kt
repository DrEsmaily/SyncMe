/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.api

import androidx.compose.runtime.Immutable

/**
 * UI state of on-device offline speech-to-text transcription for a single voice message.
 */
@Immutable
sealed interface VoiceTranscriptionState {
    /** Transcript has not been requested or was cancelled. */
    data object Hidden : VoiceTranscriptionState

    /** Offline transcription is actively decoding and streaming text. */
    data class Transcribing(
        val partialText: String,
        val progress: Float,
    ) : VoiceTranscriptionState

    /** Transcript is ready and expanded below the waveform. */
    data class Expanded(
        val text: String,
        val detectedLanguage: String?,
    ) : VoiceTranscriptionState

    /** Transcript is ready and collapsed; tapping the button expands it immediately. */
    data class Collapsed(
        val text: String,
        val detectedLanguage: String?,
    ) : VoiceTranscriptionState

    /** Transcription failed or no recognizable speech was found. */
    data class Failed(
        val reason: FailureReason,
    ) : VoiceTranscriptionState

    enum class FailureReason {
        NoSpeech,
        Generic,
    }
}
