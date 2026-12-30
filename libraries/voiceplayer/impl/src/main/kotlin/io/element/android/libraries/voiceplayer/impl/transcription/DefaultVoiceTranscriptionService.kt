/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import io.element.android.libraries.voiceplayer.api.VoiceTranscriptionState
import io.element.android.libraries.voiceplayer.impl.VoiceMessageMediaRepo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultVoiceTranscriptionService(
    @ApplicationContext private val context: Context,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val modelStore: TinyAsrModelStore,
    private val cache: VoiceTranscriptionCache,
    sessionObserver: SessionObserver,
) : VoiceTranscriptionService {
    private val audioDecoder = VoiceAudioDecoder()
    private val inferenceDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val engineMutex = Mutex()
    private val states = ConcurrentHashMap<String, MutableStateFlow<VoiceTranscriptionState>>()
    private val activeJobs = ConcurrentHashMap<String, Job>()

    @Volatile
    private var bundleHandle: Long = 0L

    @Volatile
    private var idleReleaseJob: Job? = null

    override val isAvailable: Boolean
        get() = TinyAsrNative.isAvailable

    init {
        sessionObserver.addListener(object : SessionListener {
            override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) {
                val prefix = "$userId|"
                activeJobs.entries.removeIf { (key, job) ->
                    if (key.startsWith(prefix)) {
                        job.cancel()
                        true
                    } else {
                        false
                    }
                }
                states.keys.removeIf { it.startsWith(prefix) }
            }
        })

        context.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                ) {
                    appScope.launch { releaseModelsIfIdle() }
                }
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Android API")
            override fun onLowMemory() {
                appScope.launch { releaseModelsIfIdle() }
            }
        })
    }

    override fun observeState(sessionId: SessionId, eventId: EventId): StateFlow<VoiceTranscriptionState> {
        return stateFlowFor(sessionId, eventId).asStateFlow()
    }

    override fun toggleTranscription(
        sessionId: SessionId,
        eventId: EventId,
        mediaRepo: VoiceMessageMediaRepo,
        roomName: String?,
        roomTopic: String?,
    ) {
        if (!isAvailable) return
        val key = keyFor(sessionId, eventId)
        val flow = stateFlowFor(sessionId, eventId)
        when (val current = flow.value) {
            is VoiceTranscriptionState.Expanded -> {
                flow.value = VoiceTranscriptionState.Collapsed(
                    text = current.text,
                    detectedLanguage = current.detectedLanguage,
                )
            }
            is VoiceTranscriptionState.Collapsed -> {
                flow.value = VoiceTranscriptionState.Expanded(
                    text = current.text,
                    detectedLanguage = current.detectedLanguage,
                )
            }
            is VoiceTranscriptionState.Transcribing -> {
                activeJobs.remove(key)?.cancel()
                flow.value = VoiceTranscriptionState.Hidden
            }
            VoiceTranscriptionState.Hidden,
            is VoiceTranscriptionState.Failed -> {
                startTranscription(
                    key = key,
                    flow = flow,
                    sessionId = sessionId,
                    eventId = eventId,
                    mediaRepo = mediaRepo,
                    roomName = roomName,
                    roomTopic = roomTopic,
                    skipCache = false,
                )
            }
        }
    }

    override fun retryTranscription(
        sessionId: SessionId,
        eventId: EventId,
        mediaRepo: VoiceMessageMediaRepo,
        roomName: String?,
        roomTopic: String?,
    ) {
        if (!isAvailable) return
        val key = keyFor(sessionId, eventId)
        val flow = stateFlowFor(sessionId, eventId)
        startTranscription(
            key = key,
            flow = flow,
            sessionId = sessionId,
            eventId = eventId,
            mediaRepo = mediaRepo,
            roomName = roomName,
            roomTopic = roomTopic,
            skipCache = true,
        )
    }

    private fun startTranscription(
        key: String,
        flow: MutableStateFlow<VoiceTranscriptionState>,
        sessionId: SessionId,
        eventId: EventId,
        mediaRepo: VoiceMessageMediaRepo,
        roomName: String?,
        roomTopic: String?,
        skipCache: Boolean,
    ) {
        activeJobs.remove(key)?.cancel()
        val job = appScope.launch {
            if (!skipCache) {
                cache.get(sessionId, eventId)?.let { cached ->
                    flow.value = VoiceTranscriptionState.Expanded(
                        text = cached.text,
                        detectedLanguage = cached.detectedLanguage,
                    )
                    return@launch
                }
            }

            flow.value = VoiceTranscriptionState.Transcribing(partialText = "", progress = 0f)
            try {
                val localFile = mediaRepo.getMediaFile().getOrElse { error ->
                    throw error
                }
                val result = runInference(
                    audioFile = localFile,
                    roomName = roomName,
                    roomTopic = roomTopic,
                    onPartial = { partial, progress ->
                        flow.value = VoiceTranscriptionState.Transcribing(
                            partialText = partial,
                            progress = progress.coerceIn(0f, 1f),
                        )
                    },
                )
                if (result == null || result.text.isBlank()) {
                    flow.value = VoiceTranscriptionState.Failed(VoiceTranscriptionState.FailureReason.NoSpeech)
                } else {
                    cache.put(sessionId, eventId, result)
                    flow.value = VoiceTranscriptionState.Expanded(
                        text = result.text,
                        detectedLanguage = result.detectedLanguage,
                    )
                }
            } catch (e: CancellationException) {
                flow.value = VoiceTranscriptionState.Hidden
                throw e
            } catch (e: Throwable) {
                Timber.e(e, "Voice message transcription failed")
                flow.value = VoiceTranscriptionState.Failed(VoiceTranscriptionState.FailureReason.Generic)
            }
        }
        activeJobs[key] = job
        job.invokeOnCompletion {
            activeJobs.remove(key, job)
        }
    }

    private suspend fun runInference(
        audioFile: java.io.File,
        roomName: String?,
        roomTopic: String?,
        onPartial: (partialText: String, progress: Float) -> Unit,
    ): CachedTranscript? = engineMutex.withLock {
        idleReleaseJob?.cancel()
        idleReleaseJob = null

        try {
            val models = modelStore.ensureModelsReady()
            withContext(inferenceDispatcher) {
                val handle = ensureLoadedLocked(models)
                val assembler = TinyAsrTranscriptAssembler()

                val lidBuffer = FloatArray(LID_MAX_SAMPLES)
                var lidFilled = 0
                var fileHandle = 0L
                var detectedLang: String? = null
                var chunkCount = 0

                fun drainReady() {
                    if (fileHandle == 0L) return
                    var updated = false
                    while (true) {
                        val json = TinyAsrNative.nativeFileNext(fileHandle) ?: break
                        if (assembler.appendJsonChunk(json)) {
                            updated = true
                        }
                    }
                    val progress = TinyAsrNative.nativeFileProgress(fileHandle).takeIf { it >= 0f } ?: 0f
                    if (updated || progress > 0f) {
                        onPartial(assembler.currentText(), progress)
                    }
                }

                try {
                    audioDecoder.decodeToPcm16k(audioFile) { chunk ->
                        coroutineContext.ensureActive()
                        if (detectedLang == "") return@decodeToPcm16k
                        chunkCount++
                        if (fileHandle == 0L) {
                            val remaining = LID_MAX_SAMPLES - lidFilled
                            val copyLen = minOf(remaining, chunk.size)
                            if (copyLen > 0) {
                                System.arraycopy(chunk, 0, lidBuffer, lidFilled, copyLen)
                                lidFilled += copyLen
                            }
                            if (lidFilled >= LID_MAX_SAMPLES) {
                                val lang = TinyAsrNative.nativeDetectLanguage(
                                    bundleHandle = handle,
                                    pcm16k = lidBuffer,
                                    length = lidFilled,
                                    candidates = CANDIDATE_LANGUAGES,
                                )
                                if (lang.isBlank()) {
                                    detectedLang = ""
                                    return@decodeToPcm16k
                                }
                                detectedLang = lang
                                fileHandle = TinyAsrNative.nativeFileNew(
                                    bundleHandle = handle,
                                    lang = lang,
                                    beam = DEFAULT_BEAM,
                                    title = roomName,
                                    description = roomTopic,
                                    caption = null,
                                )
                                TinyAsrNative.nativeFilePush(fileHandle, lidBuffer, lidFilled)
                                drainReady()
                                val leftover = chunk.size - copyLen
                                if (leftover > 0) {
                                    val tail = chunk.copyOfRange(copyLen, chunk.size)
                                    TinyAsrNative.nativeFilePush(fileHandle, tail, tail.size)
                                    drainReady()
                                }
                            }
                        } else {
                            TinyAsrNative.nativeFilePush(fileHandle, chunk, chunk.size)
                            drainReady()
                        }
                    }

                    // Handle short clips (< 30 seconds) where LID buffer did not fill completely.
                    if (fileHandle == 0L && lidFilled > 0 && detectedLang == null) {
                        val lang = TinyAsrNative.nativeDetectLanguage(
                            bundleHandle = handle,
                            pcm16k = lidBuffer,
                            length = lidFilled,
                            candidates = CANDIDATE_LANGUAGES,
                        )
                        if (lang.isBlank()) {
                            return@withContext null
                        }
                        detectedLang = lang
                        fileHandle = TinyAsrNative.nativeFileNew(
                            bundleHandle = handle,
                            lang = lang,
                            beam = DEFAULT_BEAM,
                            title = roomName,
                            description = roomTopic,
                            caption = null,
                        )
                        TinyAsrNative.nativeFilePush(fileHandle, lidBuffer, lidFilled)
                        drainReady()
                    }

                    if (fileHandle == 0L || chunkCount == 0) {
                        return@withContext null
                    }

                    TinyAsrNative.nativeFileFinish(fileHandle)
                    drainReady()

                    val finalText = assembler.currentText()
                    if (finalText.isBlank()) {
                        null
                    } else {
                        CachedTranscript(
                            text = finalText,
                            detectedLanguage = detectedLang?.ifBlank { null },
                        )
                    }
                } finally {
                    if (fileHandle != 0L) {
                        TinyAsrNative.nativeFileFree(fileHandle)
                    }
                }
            }
        } finally {
            scheduleIdleRelease()
        }
    }

    private fun ensureLoadedLocked(models: TinyAsrModelPaths): Long {
        if (bundleHandle != 0L) return bundleHandle
        val loaded = TinyAsrNative.nativeLoadModels(
            asrPath = models.asrFile.absolutePath,
            vadPath = models.vadFile.absolutePath,
            paraPath = models.paraFile?.absolutePath,
            lidPath = models.lidFile.absolutePath,
        )
        if (loaded == 0L) error("TinyASR returned a null model handle")
        bundleHandle = loaded
        return loaded
    }

    private fun scheduleIdleRelease() {
        idleReleaseJob?.cancel()
        idleReleaseJob = appScope.launch {
            delay(IDLE_RELEASE_TIMEOUT_MS)
            releaseModelsIfIdle()
        }
    }

    private suspend fun releaseModelsIfIdle() {
        if (!engineMutex.tryLock()) return
        try {
            val handle = bundleHandle
            if (handle != 0L) {
                bundleHandle = 0L
                withContext(inferenceDispatcher) {
                    TinyAsrNative.nativeFreeModels(handle)
                }
            }
        } finally {
            engineMutex.unlock()
        }
    }

    private fun stateFlowFor(sessionId: SessionId, eventId: EventId): MutableStateFlow<VoiceTranscriptionState> {
        val key = keyFor(sessionId, eventId)
        return states.getOrPut(key) { MutableStateFlow(VoiceTranscriptionState.Hidden) }
    }

    private fun keyFor(sessionId: SessionId, eventId: EventId): String = "${sessionId.value}|${eventId.value}"

    companion object {
        private const val CANDIDATE_LANGUAGES = "fa,en"
        private const val DEFAULT_BEAM = 4
        // First 30 seconds at 16 kHz for spoken language identification.
        private const val LID_MAX_SAMPLES = 30 * AudioPcmResampler.TARGET_SAMPLE_RATE
        private const val IDLE_RELEASE_TIMEOUT_MS = 60_000L
    }
}
