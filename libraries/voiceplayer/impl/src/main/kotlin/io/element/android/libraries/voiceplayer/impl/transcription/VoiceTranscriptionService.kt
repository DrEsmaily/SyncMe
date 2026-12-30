/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.voiceplayer.api.VoiceTranscriptionState
import io.element.android.libraries.voiceplayer.impl.VoiceMessageMediaRepo
import kotlinx.coroutines.flow.StateFlow

/**
 * Coordinates on-device offline speech-to-text transcription for voice messages.
 */
interface VoiceTranscriptionService {
    /** Whether the bundled TinyASR native library is available on this device ABI. */
    val isAvailable: Boolean

    /** Observes the live transcription UI state for a specific voice message event. */
    fun observeState(sessionId: SessionId, eventId: EventId): StateFlow<VoiceTranscriptionState>

    /**
     * Toggles transcription state:
     * - `Hidden` / `Failed` -> expands from cache or starts offline transcription.
     * - `Expanded` -> collapses without discarding cached text.
     * - `Collapsed` -> expands immediately.
     * - `Transcribing` -> cancels the active job and returns to `Hidden`.
     */
    fun toggleTranscription(
        sessionId: SessionId,
        eventId: EventId,
        mediaRepo: VoiceMessageMediaRepo,
        roomName: String?,
        roomTopic: String?,
    )

    /** Retries transcription after a failure. */
    fun retryTranscription(
        sessionId: SessionId,
        eventId: EventId,
        mediaRepo: VoiceMessageMediaRepo,
        roomName: String?,
        roomTopic: String?,
    )
}
