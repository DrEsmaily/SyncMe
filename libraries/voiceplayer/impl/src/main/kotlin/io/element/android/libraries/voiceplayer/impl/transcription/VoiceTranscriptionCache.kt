/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class CachedTranscript(
    val text: String,
    val detectedLanguage: String?,
)

/**
 * Per-account transcript cache stored in app-private internal storage (`0600`) and
 * excluded from Android backups. Automatically wiped when a session logs out.
 */
@SingleIn(AppScope::class)
@Inject
class VoiceTranscriptionCache(
    @ApplicationContext private val context: Context,
    sessionObserver: SessionObserver,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val sessions = HashMap<String, LinkedHashMap<String, CachedTranscript>>()
    private val cacheRoot: File by lazy {
        File(context.filesDir, CACHE_SUBDIR).apply { mkdirs() }
    }

    init {
        sessionObserver.addListener(object : SessionListener {
            override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) {
                clearSession(userId)
            }
        })
    }

    suspend fun get(sessionId: SessionId, eventId: EventId): CachedTranscript? = mutex.withLock {
        val map = loadSessionLocked(sessionId.value)
        map[eventId.value]
    }

    suspend fun put(sessionId: SessionId, eventId: EventId, transcript: CachedTranscript) = mutex.withLock {
        val map = loadSessionLocked(sessionId.value)
        map.remove(eventId.value)
        map[eventId.value] = transcript
        while (map.size > MAX_ENTRIES_PER_SESSION) {
            val oldest = map.entries.iterator()
            if (oldest.hasNext()) {
                oldest.next()
                oldest.remove()
            } else {
                break
            }
        }
        persistSessionLocked(sessionId.value, map)
    }

    suspend fun clearSession(sessionKey: String) = mutex.withLock {
        sessions.remove(sessionKey)
        withContext(Dispatchers.IO) {
            sessionFile(sessionKey).delete()
        }
    }

    private suspend fun loadSessionLocked(sessionKey: String): LinkedHashMap<String, CachedTranscript> {
        sessions[sessionKey]?.let { return it }
        val loaded = withContext(Dispatchers.IO) {
            val file = sessionFile(sessionKey)
            if (!file.isFile) {
                LinkedHashMap()
            } else {
                runCatching {
                    val decoded = json.decodeFromString<Map<String, CachedTranscript>>(file.readText(Charsets.UTF_8))
                    LinkedHashMap(decoded)
                }.getOrElse {
                    file.delete()
                    LinkedHashMap()
                }
            }
        }
        sessions[sessionKey] = loaded
        return loaded
    }

    private suspend fun persistSessionLocked(sessionKey: String, map: Map<String, CachedTranscript>) {
        withContext(Dispatchers.IO) {
            val file = sessionFile(sessionKey)
            val tmp = File(cacheRoot, "${file.name}.tmp")
            val serialized = json.encodeToString(map)
            tmp.writeText(serialized, Charsets.UTF_8)
            tmp.setReadable(false, false)
            tmp.setReadable(true, true)
            tmp.setWritable(false, false)
            tmp.setWritable(true, true)
            tmp.setExecutable(false, false)
            if (file.exists() && !file.delete()) {
                tmp.delete()
                return@withContext
            }
            if (!tmp.renameTo(file)) {
                tmp.delete()
            }
        }
    }

    private fun sessionFile(sessionKey: String): File =
        File(cacheRoot, "${sha256Hex(sessionKey)}.json")

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                append(HEX_DIGITS[(b.toInt() ushr 4) and 0x0F])
                append(HEX_DIGITS[b.toInt() and 0x0F])
            }
        }
    }

    companion object {
        private const val CACHE_SUBDIR = "syncme-asr/cache"
        private const val MAX_ENTRIES_PER_SESSION = 500
        private const val HEX_DIGITS = "0123456789abcdef"
    }
}
