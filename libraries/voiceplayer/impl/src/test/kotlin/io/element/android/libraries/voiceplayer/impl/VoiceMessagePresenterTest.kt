/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.voiceplayer.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.mediaplayer.test.FakeMediaPlayer
import io.element.android.libraries.voiceplayer.api.VoiceMessageEvent
import io.element.android.libraries.voiceplayer.api.VoiceMessageException
import io.element.android.libraries.voiceplayer.api.VoiceMessageState
import io.element.android.libraries.voiceplayer.api.VoiceTranscriptionState
import io.element.android.libraries.voiceplayer.impl.transcription.VoiceTranscriptionService
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class VoiceMessagePresenterTest {
    @Test
    fun `initial state has proper default values`() = runTest {
        val presenter = createVoiceMessagePresenter()
        presenter.test {
            awaitItem().let {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Play)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("1:01")
                assertThat(it.isPlaying).isFalse()
                assertThat(it.durationMs).isEqualTo(61_000)
                assertThat(it.isTranscriptionAvailable).isTrue()
                assertThat(it.transcription).isEqualTo(VoiceTranscriptionState.Hidden)
            }
        }
    }

    @Test
    fun `pressing play downloads and plays`() = runTest {
        val presenter = createVoiceMessagePresenter(
            mediaPlayer = FakeMediaPlayer(fakeTotalDurationMs = 2_000),
            duration = 2_000.milliseconds,
        )
        presenter.test {
            val initialState = awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Play)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("0:02")
            }

            initialState.eventSink(VoiceMessageEvent.PlayPause)

            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Downloading)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("0:02")
            }
            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Downloading)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("0:00")
            }
            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Pause)
                assertThat(it.progress).isEqualTo(0.5f)
                assertThat(it.time).isEqualTo("0:01")
            }
        }
    }

    @Test
    fun `pressing play downloads and fails`() = runTest {
        val analyticsService = FakeAnalyticsService()
        val presenter = createVoiceMessagePresenter(
            mediaPlayer = FakeMediaPlayer(fakeTotalDurationMs = 2_000),
            voiceMessageMediaRepo = FakeVoiceMessageMediaRepo().apply { shouldFail = true },
            analyticsService = analyticsService,
            duration = 2_000.milliseconds,
        )
        presenter.test {
            val initialState = awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Play)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("0:02")
            }

            initialState.eventSink(VoiceMessageEvent.PlayPause)

            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Downloading)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("0:02")
            }
            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Retry)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("0:02")
            }
            analyticsService.trackedErrors.first().also {
                assertThat(it).apply {
                    isInstanceOf(VoiceMessageException.PlayMessageError::class.java)
                    hasMessageThat().isEqualTo("Error while trying to play voice message")
                }
            }
        }
    }

    @Test
    fun `pressing pause while playing pauses`() = runTest {
        val presenter = createVoiceMessagePresenter(
            mediaPlayer = FakeMediaPlayer(fakeTotalDurationMs = 2_000),
            duration = 2_000.milliseconds,
        )
        presenter.test {
            val initialState = awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Play)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("0:02")
            }

            initialState.eventSink(VoiceMessageEvent.PlayPause)
            skipItems(2) // skip downloading states

            val playingState = awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Pause)
                assertThat(it.progress).isEqualTo(0.5f)
                assertThat(it.time).isEqualTo("0:01")
            }

            playingState.eventSink(VoiceMessageEvent.PlayPause)
            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Play)
                assertThat(it.progress).isEqualTo(0.5f)
                assertThat(it.time).isEqualTo("0:01")
            }
        }
    }

    @Test
    fun `content with null eventId shows disabled button and disables transcription`() = runTest {
        val presenter = createVoiceMessagePresenter(
            eventId = null,
        )
        presenter.test {
            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Disabled)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("1:01")
                assertThat(it.isTranscriptionAvailable).isFalse()
            }
        }
    }

    @Test
    fun `seeking before play`() = runTest {
        val presenter = createVoiceMessagePresenter(
            mediaPlayer = FakeMediaPlayer(fakeTotalDurationMs = 2_000),
            duration = 10_000.milliseconds,
        )
        presenter.test {
            val initialState = awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Play)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("0:10")
            }

            initialState.eventSink(VoiceMessageEvent.Seek(0.5f))

            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Play)
                assertThat(it.progress).isEqualTo(0.5f)
                assertThat(it.time).isEqualTo("0:05")
            }
        }
    }

    @Test
    fun `seeking after play`() = runTest {
        val presenter = createVoiceMessagePresenter(
            duration = 10_000.milliseconds,
        )
        presenter.test {
            val initialState = awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Play)
                assertThat(it.progress).isEqualTo(0f)
                assertThat(it.time).isEqualTo("0:10")
            }

            initialState.eventSink(VoiceMessageEvent.PlayPause)

            skipItems(2) // skip downloading states

            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Pause)
                assertThat(it.progress).isEqualTo(0.1f)
                assertThat(it.time).isEqualTo("0:01")
                it.eventSink(VoiceMessageEvent.Seek(0.5f))
            }

            awaitItem().also {
                assertThat(it.buttonType).isEqualTo(VoiceMessageState.ButtonType.Pause)
                assertThat(it.progress).isEqualTo(0.5f)
                assertThat(it.time).isEqualTo("0:05")
            }
        }
    }

    @Test
    fun `changing playback speed cycles through available speeds`() = runTest {
        val presenter = createVoiceMessagePresenter(
            duration = 10_000.milliseconds,
        )
        presenter.test {
            awaitItem().also {
                assertThat(it.playbackSpeed).isEqualTo(1.0f)
                it.eventSink(VoiceMessageEvent.ChangePlaybackSpeed)
            }
            awaitItem().also {
                assertThat(it.playbackSpeed).isEqualTo(1.5f)
                it.eventSink(VoiceMessageEvent.ChangePlaybackSpeed)
            }
            awaitItem().also {
                assertThat(it.playbackSpeed).isEqualTo(2.0f)
                it.eventSink(VoiceMessageEvent.ChangePlaybackSpeed)
            }
            awaitItem().also {
                assertThat(it.playbackSpeed).isEqualTo(0.5f)
                it.eventSink(VoiceMessageEvent.ChangePlaybackSpeed)
            }
            awaitItem().also {
                assertThat(it.playbackSpeed).isEqualTo(1.0f)
            }
        }
    }

    @Test
    fun `toggling and retrying transcription updates state and passes room context`() = runTest {
        val fakeService = FakeVoiceTranscriptionService()
        val presenter = createVoiceMessagePresenter(
            voiceTranscriptionService = fakeService,
            roomName = "SyncMe Team",
            roomTopic = "Release planning",
        )
        presenter.test {
            val initial = awaitItem()
            assertThat(initial.transcription).isEqualTo(VoiceTranscriptionState.Hidden)

            initial.eventSink(VoiceMessageEvent.ToggleTranscription)
            val expanded = awaitItem()
            assertThat(expanded.transcription).isEqualTo(
                VoiceTranscriptionState.Expanded("سلام", "fa")
            )
            assertThat(fakeService.lastRoomName).isEqualTo("SyncMe Team")
            assertThat(fakeService.lastRoomTopic).isEqualTo("Release planning")

            expanded.eventSink(VoiceMessageEvent.ToggleTranscription)
            assertThat(awaitItem().transcription).isEqualTo(
                VoiceTranscriptionState.Collapsed("سلام", "fa")
            )
        }
    }

    @Test
    fun `retry transcription forwards event to service`() = runTest {
        val fakeService = FakeVoiceTranscriptionService(
            initial = VoiceTranscriptionState.Failed(VoiceTranscriptionState.FailureReason.Generic)
        )
        val presenter = createVoiceMessagePresenter(
            voiceTranscriptionService = fakeService,
        )
        presenter.test {
            val initial = awaitItem()
            assertThat(initial.transcription).isEqualTo(
                VoiceTranscriptionState.Failed(VoiceTranscriptionState.FailureReason.Generic)
            )
            initial.eventSink(VoiceMessageEvent.RetryTranscription)
            assertThat(fakeService.retryCalls).isEqualTo(1)
            assertThat(awaitItem().transcription).isEqualTo(
                VoiceTranscriptionState.Expanded("Retried", "en")
            )
        }
    }
}

private class FakeVoiceTranscriptionService(
    initial: VoiceTranscriptionState = VoiceTranscriptionState.Hidden,
    override val isAvailable: Boolean = true,
) : VoiceTranscriptionService {
    val stateFlow = MutableStateFlow(initial)
    var lastRoomName: String? = null
    var lastRoomTopic: String? = null
    var retryCalls: Int = 0

    override fun observeState(sessionId: SessionId, eventId: EventId): StateFlow<VoiceTranscriptionState> =
        stateFlow.asStateFlow()

    override fun toggleTranscription(
        sessionId: SessionId,
        eventId: EventId,
        mediaRepo: VoiceMessageMediaRepo,
        roomName: String?,
        roomTopic: String?,
    ) {
        lastRoomName = roomName
        lastRoomTopic = roomTopic
        stateFlow.value = when (val cur = stateFlow.value) {
            is VoiceTranscriptionState.Expanded -> VoiceTranscriptionState.Collapsed(cur.text, cur.detectedLanguage)
            is VoiceTranscriptionState.Collapsed -> VoiceTranscriptionState.Expanded(cur.text, cur.detectedLanguage)
            else -> VoiceTranscriptionState.Expanded("سلام", "fa")
        }
    }

    override fun retryTranscription(
        sessionId: SessionId,
        eventId: EventId,
        mediaRepo: VoiceMessageMediaRepo,
        roomName: String?,
        roomTopic: String?,
    ) {
        retryCalls++
        lastRoomName = roomName
        lastRoomTopic = roomTopic
        stateFlow.value = VoiceTranscriptionState.Expanded("Retried", "en")
    }
}

fun TestScope.createVoiceMessagePresenter(
    mediaPlayer: FakeMediaPlayer = FakeMediaPlayer(),
    voiceMessageMediaRepo: VoiceMessageMediaRepo = FakeVoiceMessageMediaRepo(),
    voiceTranscriptionService: VoiceTranscriptionService = FakeVoiceTranscriptionService(),
    analyticsService: AnalyticsService = FakeAnalyticsService(),
    voicePlayerStore: VoicePlayerStore = InMemoryVoicePlayerStore(),
    sessionId: SessionId = SessionId("@alice:example.org"),
    eventId: EventId? = EventId("\$anEventId"),
    filename: String = "filename doesn't really matter for a voice message",
    duration: Duration = 61_000.milliseconds,
    contentUri: String = "mxc://matrix.org/1234567890abcdefg",
    mimeType: String = MimeTypes.Ogg,
    mediaSource: MediaSource = MediaSource(contentUri),
    roomName: String? = null,
    roomTopic: String? = null,
) = VoiceMessagePresenter(
    analyticsService = analyticsService,
    sessionCoroutineScope = this,
    player = DefaultVoiceMessagePlayer(
        mediaPlayer = mediaPlayer,
        voiceMessageMediaRepoFactory = { _, _, _ -> voiceMessageMediaRepo },
        eventId = eventId,
        mediaSource = mediaSource,
        mimeType = mimeType,
        filename = filename
    ),
    mediaRepo = voiceMessageMediaRepo,
    voiceTranscriptionService = voiceTranscriptionService,
    voicePlayerStore = voicePlayerStore,
    sessionId = sessionId,
    eventId = eventId,
    duration = duration,
    roomNameProvider = { roomName },
    roomTopicProvider = { roomTopic },
)
