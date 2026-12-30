/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.voiceplayer.api

import androidx.compose.ui.tooling.preview.PreviewParameterProvider

open class VoiceMessageStatePreviewParam : PreviewParameterProvider<VoiceMessageState> {
    override val values: Sequence<VoiceMessageState>
        get() = sequenceOf(
            aVoiceMessageState(
                VoiceMessageState.ButtonType.Downloading,
                progress = 0f,
                time = "0:00",
            ),
            aVoiceMessageState(
                VoiceMessageState.ButtonType.Retry,
                progress = 0.5f,
                time = "0:01",
            ),
            aVoiceMessageState(
                VoiceMessageState.ButtonType.Play,
                progress = 1f,
                time = "1:00",
                showCursor = true,
            ),
            aVoiceMessageState(
                VoiceMessageState.ButtonType.Pause,
                progress = 0.2f,
                time = "10:00",
                showCursor = true,
                isPlaying = true,
                durationMs = 0,
            ),
            aVoiceMessageState(
                VoiceMessageState.ButtonType.Disabled,
                progress = 0.2f,
                time = "30:00",
            ),
            aVoiceMessageState(
                VoiceMessageState.ButtonType.Play,
                progress = 0f,
                time = "0:24",
                transcription = VoiceTranscriptionState.Transcribing(
                    partialText = "در حال تبدیل پیام صوتی…",
                    progress = 0.45f,
                ),
            ),
            aVoiceMessageState(
                VoiceMessageState.ButtonType.Play,
                progress = 0f,
                time = "0:18",
                transcription = VoiceTranscriptionState.Expanded(
                    text = "سلام، امروز ساعت پنج جلسه داریم. لطفاً فایل نهایی را قبلش ارسال کن.",
                    detectedLanguage = "fa",
                ),
            ),
            aVoiceMessageState(
                VoiceMessageState.ButtonType.Play,
                progress = 0f,
                time = "0:12",
                transcription = VoiceTranscriptionState.Expanded(
                    text = "Hey, can you review the release notes before we ship the update today?",
                    detectedLanguage = "en",
                ),
            ),
            aVoiceMessageState(
                VoiceMessageState.ButtonType.Play,
                progress = 0f,
                time = "0:06",
                transcription = VoiceTranscriptionState.Failed(
                    reason = VoiceTranscriptionState.FailureReason.NoSpeech,
                ),
            ),
        )
}

fun aVoiceMessageState(
    buttonType: VoiceMessageState.ButtonType = VoiceMessageState.ButtonType.Play,
    progress: Float = 0f,
    time: String = "1:00",
    showCursor: Boolean = false,
    isPlaying: Boolean = false,
    playbackSpeed: Float = 1.0f,
    durationMs: Long = 60_000,
    isTranscriptionAvailable: Boolean = true,
    transcription: VoiceTranscriptionState = VoiceTranscriptionState.Hidden,
) = VoiceMessageState(
    buttonType = buttonType,
    progress = progress,
    time = time,
    showCursor = showCursor,
    isPlaying = isPlaying,
    playbackSpeed = playbackSpeed,
    durationMs = durationMs,
    isTranscriptionAvailable = isTranscriptionAvailable,
    transcription = transcription,
    eventSink = {},
)
