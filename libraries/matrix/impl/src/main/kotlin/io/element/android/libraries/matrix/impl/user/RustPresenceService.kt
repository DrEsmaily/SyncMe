/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.user

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.matrix.api.user.PresencePriority
import io.element.android.libraries.matrix.api.user.UserPresence
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.EnumMap
import java.util.PriorityQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val IDLE_ONLINE_TO_AWAY_MILLIS = 300_000L

/** Bounded tiered presence GETs only: never acknowledges to-device messages owned by SDK sync. */
internal class RustPresenceService(
    homeserver: String,
    private val sessionId: UserId,
    private val sessionStore: SessionStore,
    syncState: StateFlow<SyncState>,
    visibility: StateFlow<Boolean?>,
    private val scope: CoroutineScope,
    private val publishOwnPresence: suspend (String) -> Unit,
    httpClient: OkHttpClient? = null,
    userInteractionNanos: StateFlow<Long> = MutableStateFlow(System.nanoTime()),
    sharePresence: Flow<Boolean> = MutableStateFlow(true),
    private val refreshIntervalMillis: ((Int) -> Long)? = null,
    private val tierIntervalMillis: (PresencePriority, Int) -> Long = { priority, activeVisibleCount ->
        when (priority) {
            PresencePriority.HIGH -> 6_000L
            PresencePriority.MEDIUM -> when {
                activeVisibleCount <= 10 -> 8_000L
                activeVisibleCount <= 24 -> 12_000L
                else -> 20_000L
            }
            PresencePriority.LOW -> 90_000L
        }
    },
    private val inactivityTimeoutMillis: Long = 180_000L,
    private val publicationRetryMillis: Long = 2_000L,
    private val publicationRefreshMillis: Long = 60_000L,
    private val snapshotMaxAgeMillis: Long = 180_000L,
    private val maxConsecutiveFailures: Int = 3,
    private val jitterEnabled: Boolean = true,
    private val nanoClock: () -> Long = System::nanoTime,
) {
    private data class QueuedSnapshot(
        val user: UserId,
        val epoch: Long,
        val priority: PresencePriority,
        val sequence: Long,
    ) : Comparable<QueuedSnapshot> {
        override fun compareTo(other: QueuedSnapshot): Int {
            val byPriority = priority.ordinal.compareTo(other.priority.ordinal)
            return if (byPriority != 0) byPriority else sequence.compareTo(other.sequence)
        }
    }

    private data class OwnPresenceTarget(
        val foreground: Boolean?,
        val sync: SyncState,
        val shareEnabled: Boolean,
        val userActive: Boolean,
    )

    private val base = homeserver.trimEnd('/').let { trimmed ->
        trimmed.toHttpUrlOrNull()
            ?: if (trimmed.isNotBlank()) "https://$trimmed".toHttpUrlOrNull() else null
    } ?: "https://localhost".toHttpUrl()
    private val http = (httpClient?.newBuilder() ?: OkHttpClient.Builder()).apply {
        interceptors().clear()
        connectTimeout(5, TimeUnit.SECONDS)
        readTimeout(10, TimeUnit.SECONDS)
        callTimeout(12, TimeUnit.SECONDS)
        followRedirects(false)
        followSslRedirects(false)
    }.build()

    private val registrations = mutableMapOf<UserId, EnumMap<PresencePriority, Int>>()
    private val queue = PriorityQueue<QueuedSnapshot>()
    private val queuePermits = Channel<Unit>(Channel.UNLIMITED)
    private val schedulerWakeup = Channel<Unit>(Channel.CONFLATED)
    private val pending = mutableMapOf<Pair<UserId, Long>, PresencePriority>()
    private val observedAtNanos = mutableMapOf<UserId, Long>()
    private val lastAttemptAtNanos = mutableMapOf<UserId, Long>()
    private val consecutiveFailures = mutableMapOf<UserId, Int>()
    private var enqueueSequence = 0L
    private var generation = 0L
    private var running = false
    private val cooldownUntilNanos = AtomicLong(0)
    private val mutableStates = MutableStateFlow<Map<UserId, UserPresence>>(emptyMap())
    val states: StateFlow<Map<UserId, UserPresence>> = mutableStates
    private val isUserActive: StateFlow<Boolean>

    init {
        isUserActive = channelFlow {
            userInteractionNanos.collectLatest { lastNanos ->
                send(true)
                if (inactivityTimeoutMillis in 1 until Long.MAX_VALUE) {
                    val elapsedMs = TimeUnit.NANOSECONDS.toMillis((nanoClock() - lastNanos).coerceAtLeast(0L))
                    delay((inactivityTimeoutMillis - elapsedMs).coerceAtLeast(0L))
                    send(false)
                }
            }
        }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, true)

        // Bound HTTP concurrency, serving HIGH priority (active DM/profile) ahead of LOW group samples.
        repeat(4) {
            scope.launch {
                for (permit in queuePermits) {
                    val item = synchronized(registrations) {
                        val next = queue.poll() ?: return@synchronized null
                        if (pending[next.user to next.epoch] != next.priority) null else next
                    } ?: continue
                    val (user, epoch, _) = item
                    try {
                        if (!isCurrent(user, epoch)) continue
                        val content = request(user, epoch) ?: continue
                        synchronized(registrations) {
                            if (isCurrent(user, epoch)) {
                                val parsed = presenceFromJson(content, System.currentTimeMillis())
                                val previous = mutableStates.value[user]
                                val parsedLastSeen = (parsed as? UserPresence.Offline)?.lastSeenAt
                                val previousLastSeen = (previous as? UserPresence.Offline)?.lastSeenAt
                                val stabilized = if (
                                    parsedLastSeen != null &&
                                    previousLastSeen != null &&
                                    kotlin.math.abs(parsedLastSeen - previousLastSeen) < 30_000L
                                ) {
                                    previous
                                } else {
                                    parsed
                                }
                                if (previous != stabilized) {
                                    mutableStates.value += user to stabilized
                                }
                                val now = nanoClock()
                                observedAtNanos[user] = now
                                lastAttemptAtNanos[user] = now
                                consecutiveFailures.remove(user)
                                trimSnapshots()
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (error is RateLimited) {
                            val until = nanoClock() + TimeUnit.MILLISECONDS.toNanos(error.retryMs)
                            cooldownUntilNanos.updateAndGet { previous -> maxOf(previous, until) }
                            schedulerWakeup.trySend(Unit)
                            continue
                        }
                        synchronized(registrations) {
                            if (isCurrent(user, epoch)) {
                                val failures = (consecutiveFailures[user] ?: 0) + 1
                                consecutiveFailures[user] = failures
                                trimSnapshots()
                                // Stale-while-revalidate: keep fresh cached state across transient network glitches,
                                // and evict only after repeated consecutive failures or snapshot expiry.
                                if (failures >= maxConsecutiveFailures || user !in observedAtNanos) {
                                    mutableStates.value -= user
                                    observedAtNanos.remove(user)
                                }
                            }
                        }
                    } finally {
                        synchronized(registrations) { pending.remove(user to epoch) }
                    }
                }
            }
        }

        val stableVisibility = channelFlow {
            visibility.collectLatest { foreground ->
                if (foreground == false) delay(1_000)
                send(foreground)
            }
        }.stateIn(scope, SharingStarted.Eagerly, null)

        val sharePresenceState = sharePresence
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, true)

        scope.launch {
            var wasActive = isUserActive.value
            isUserActive.collect { active ->
                if (active && !wasActive) {
                    synchronized(registrations) {
                        if (running) {
                            lastAttemptAtNanos.clear()
                            schedulerWakeup.trySend(Unit)
                        }
                    }
                }
                wasActive = active
            }
        }

        scope.launch {
            combine(stableVisibility, syncState, sharePresenceState, isUserActive) { foreground, sync, share, active ->
                OwnPresenceTarget(foreground, sync, share, active)
            }.distinctUntilChanged().collectLatest { target ->
                if (target.foreground == null) return@collectLatest
                if (!target.shareEnabled) {
                    if (target.sync != SyncState.Running) return@collectLatest
                    publishWithRetry("offline", renew = false)
                    return@collectLatest
                }
                if (target.foreground && target.sync != SyncState.Running) return@collectLatest
                val desired = if (target.foreground && target.userActive) "online" else "unavailable"
                publishWithRetry(desired, renew = desired == "online")
            }
        }

        scope.launch {
            combine(syncState, stableVisibility) { sync, foreground -> sync to foreground }
                .distinctUntilChanged()
                .collectLatest { (sync, foreground) ->
                    val synced = sync == SyncState.Running
                    val enabled = synced && foreground == true
                    synchronized(registrations) {
                        generation++
                        running = enabled
                        queue.clear()
                        pending.clear()
                        schedulerWakeup.tryReceive()
                        if (!synced) {
                            // Never show online indicators when Matrix sync itself is disconnected.
                            mutableStates.value = emptyMap()
                            observedAtNanos.clear()
                            lastAttemptAtNanos.clear()
                            consecutiveFailures.clear()
                        } else {
                            // Across background/foreground transitions while synced, drop only expired snapshots
                            // so returning screens render fresh cached presence immediately without flickering.
                            trimSnapshots()
                            if (enabled) {
                                // Force an immediate background revalidation on resume while keeping fresh cache visible.
                                lastAttemptAtNanos.clear()
                            }
                        }
                    }
                    if (enabled) {
                        try {
                            while (kotlin.coroutines.coroutineContext.isActive) {
                                val sleepMillis = synchronized(registrations) {
                                    trimSnapshots()
                                    scheduleDueSnapshotsLocked()
                                }
                                withTimeoutOrNull(sleepMillis) {
                                    schedulerWakeup.receive()
                                }
                            }
                        } finally {
                            synchronized(registrations) {
                                generation++
                                running = false
                                queue.clear()
                                pending.clear()
                            }
                        }
                    }
                }
        }
    }

    private suspend fun publishWithRetry(desiredState: String, renew: Boolean) {
        var retryMillis = publicationRetryMillis
        while (kotlin.coroutines.coroutineContext.isActive) {
            try {
                publishOwnPresence(desiredState)
                if (!renew) break
                retryMillis = publicationRetryMillis
                delay(publicationRefreshMillis)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                delay(retryMillis)
                retryMillis = (retryMillis * 2).coerceAtMost(30_000L)
            }
        }
    }

    private fun effectivePriorityLocked(user: UserId): PresencePriority? {
        val tiers = registrations[user] ?: return null
        return PresencePriority.entries.firstOrNull { (tiers[it] ?: 0) > 0 }
    }

    private fun activeVisibleRegistrationCountLocked(): Int {
        var count = 0
        for (user in registrations.keys) {
            val priority = effectivePriorityLocked(user)
            if (priority == PresencePriority.HIGH || priority == PresencePriority.MEDIUM) {
                count++
            }
        }
        return count
    }

    private fun effectiveIntervalMillisLocked(user: UserId, priority: PresencePriority): Long {
        val baseMillis = refreshIntervalMillis?.invoke(registrations.size)
            ?: tierIntervalMillis(priority, activeVisibleRegistrationCountLocked())
        val adaptiveMillis = if (refreshIntervalMillis == null && !isUserActive.value) {
            (baseMillis * 5L) / 2L
        } else {
            baseMillis
        }
        if (!jitterEnabled || refreshIntervalMillis != null) return adaptiveMillis
        val bucket = (user.value.hashCode() and 0xFF) / 255.0
        return (adaptiveMillis * (0.92 + bucket * 0.16)).toLong().coerceAtLeast(1_000L)
    }

    @androidx.annotation.VisibleForTesting
    internal fun isCoolingDown(): Boolean = cooldownUntilNanos.get() > nanoClock()

    private fun scheduleDueSnapshotsLocked(): Long {
        if (registrations.isEmpty()) return 2_000L
        val now = nanoClock()
        val cooldownRemainingNanos = cooldownUntilNanos.get() - now
        if (cooldownRemainingNanos > 0L) {
            return TimeUnit.NANOSECONDS.toMillis(cooldownRemainingNanos).coerceIn(25L, 5_000L)
        }
        var nextWaitMillis = 5_000L
        for (user in registrations.keys) {
            val priority = effectivePriorityLocked(user) ?: continue
            val intervalMillis = effectiveIntervalMillisLocked(user, priority)
            val intervalNanos = TimeUnit.MILLISECONDS.toNanos(intervalMillis)
            val referenceNanos = lastAttemptAtNanos[user] ?: observedAtNanos[user]
            if (referenceNanos == null || now - referenceNanos >= intervalNanos) {
                enqueueLocked(user, priority)
                nextWaitMillis = minOf(nextWaitMillis, intervalMillis.coerceIn(25L, 5_000L))
            } else {
                val remainingMillis = TimeUnit.NANOSECONDS.toMillis(intervalNanos - (now - referenceNanos))
                nextWaitMillis = minOf(nextWaitMillis, remainingMillis.coerceAtLeast(25L))
            }
        }
        return nextWaitMillis.coerceIn(25L, 5_000L)
    }

    // Called only while holding registrations' monitor.
    private fun enqueueLocked(user: UserId, priority: PresencePriority) {
        val key = user to generation
        val existing = pending[key]
        if (existing == null || priority.ordinal < existing.ordinal) {
            pending[key] = priority
            queue.add(QueuedSnapshot(user, generation, priority, enqueueSequence++))
            queuePermits.trySend(Unit)
        }
    }

    fun track(users: Set<UserId>, priority: PresencePriority = PresencePriority.MEDIUM) {
        synchronized(registrations) {
            trimSnapshots()
            val now = nanoClock()
            val coolingDown = cooldownUntilNanos.get() > now
            var shouldWakeScheduler = false
            users.forEach { user ->
                val previousPriority = effectivePriorityLocked(user)
                val tiers = registrations.getOrPut(user) { EnumMap(PresencePriority::class.java) }
                tiers[priority] = (tiers[priority] ?: 0) + 1
                val currentPriority = effectivePriorityLocked(user) ?: priority
                if (previousPriority == null || currentPriority.ordinal < previousPriority.ordinal) {
                    shouldWakeScheduler = true
                }
                if (running && !coolingDown) {
                    val upgradedPriority = previousPriority != null && currentPriority.ordinal < previousPriority.ordinal
                    val lastObserved = observedAtNanos[user]
                    val needsImmediateFetch = previousPriority == null ||
                        lastObserved == null ||
                        (upgradedPriority && now - lastObserved >= TimeUnit.MILLISECONDS.toNanos(3_000L))
                    if (needsImmediateFetch) {
                        enqueueLocked(user, currentPriority)
                    }
                }
            }
            if (running && shouldWakeScheduler) {
                schedulerWakeup.trySend(Unit)
            }
        }
    }

    /** Revalidate currently tracked users whose snapshot or last attempt is older than [minAgeMillis]. */
    fun refreshIfStale(users: Set<UserId>, minAgeMillis: Long = 2_000L) {
        if (users.isEmpty()) return
        val minAgeNanos = TimeUnit.MILLISECONDS.toNanos(minAgeMillis.coerceAtLeast(0L))
        synchronized(registrations) {
            if (!running) return
            val now = nanoClock()
            if (cooldownUntilNanos.get() > now) {
                schedulerWakeup.trySend(Unit)
                return
            }
            var woke = false
            for (user in users) {
                val priority = effectivePriorityLocked(user) ?: continue
                val lastRef = lastAttemptAtNanos[user] ?: observedAtNanos[user]
                if (lastRef == null || now - lastRef >= minAgeNanos) {
                    enqueueLocked(user, priority)
                    woke = true
                }
            }
            if (woke) {
                schedulerWakeup.trySend(Unit)
            }
        }
    }

    fun release(users: Set<UserId>, priority: PresencePriority = PresencePriority.MEDIUM) = synchronized(registrations) {
        users.forEach { user ->
            val tiers = registrations[user] ?: return@forEach
            val count = tiers[priority] ?: return@forEach
            if (count > 1) {
                tiers[priority] = count - 1
            } else {
                tiers.remove(priority)
            }
            if (tiers.isEmpty()) {
                registrations.remove(user)
            }
        }
        trimSnapshots()
    }

    // Called only while holding registrations' monitor. Returning rows can reuse a fresh
    // server response, but scrolling never extends its age or keeps unlimited users cached.
    private fun trimSnapshots() {
        val oldest = nanoClock() - TimeUnit.MILLISECONDS.toNanos(snapshotMaxAgeMillis)
        val fresh = observedAtNanos.filterValues { it >= oldest }
        val recentInactive = fresh.entries
            .filter { it.key !in registrations }
            .sortedByDescending { it.value }
            .take(128)
            .map { it.key }
            .toSet()
        val retained = fresh.keys.filter { it in registrations || it in recentInactive }.toSet()
        observedAtNanos.keys.retainAll(retained)
        lastAttemptAtNanos.keys.retainAll(registrations.keys)
        consecutiveFailures.keys.retainAll(registrations.keys)
        mutableStates.value = mutableStates.value.filterKeys { it in retained }
    }

    private fun isCurrent(user: UserId, epoch: Long): Boolean = synchronized(registrations) {
        running && epoch == generation && user in registrations
    }

    private suspend fun request(user: UserId, epoch: Long): JSONObject? {
        delay(((cooldownUntilNanos.get() - nanoClock()) / 1_000_000).coerceAtLeast(0))
        if (!isCurrent(user, epoch)) return null
        synchronized(registrations) {
            if (isCurrent(user, epoch)) {
                lastAttemptAtNanos[user] = nanoClock()
            }
        }
        val session = sessionStore.getSession(sessionId.value) ?: return null
        if (!isCurrent(user, epoch)) return null
        val url = base.newBuilder().addPathSegments("_matrix/client/v3/presence")
            .addPathSegment(user.value).addPathSegment("status").build()
        return try {
            executeGet(url, session.accessToken)
        } catch (unauthorized: Unauthorized) {
            // Token may have just been refreshed by the Matrix SDK; re-read SessionStore once before failing.
            delay(150)
            if (!isCurrent(user, epoch)) return null
            val refreshed = sessionStore.getSession(sessionId.value) ?: throw unauthorized
            if (refreshed.accessToken == session.accessToken) throw unauthorized
            executeGet(url, refreshed.accessToken)
        }
    }

    private suspend fun executeGet(url: HttpUrl, accessToken: String): JSONObject =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $accessToken")
                    .build(),
            )
            call.timeout().timeout(5, TimeUnit.SECONDS)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val content = response.use {
                            val body = it.body.string()
                            if (it.code == 401) throw Unauthorized()
                            if (it.code == 429) {
                                throw RateLimited(
                                    runCatching { JSONObject(body).optLong("retry_after_ms", 15_000) }
                                        .getOrDefault(15_000)
                                        .coerceIn(2_000, 120_000),
                                )
                            }
                            if (!it.isSuccessful) throw IOException("Presence HTTP ${it.code}")
                            JSONObject(body)
                        }
                        if (continuation.isActive) continuation.resume(content)
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            })
        }

    private class RateLimited(val retryMs: Long) : IOException()
    private class Unauthorized : IOException("Presence HTTP 401")
}

internal fun presenceFromJson(content: JSONObject, nowMillis: Long): UserPresence = when (content.optString("presence")) {
    "online" -> {
        val currentlyActive = content.optBoolean("currently_active", true)
        val idleMillis = content.optLong("last_active_ago", -1L)
        if (!currentlyActive && idleMillis in IDLE_ONLINE_TO_AWAY_MILLIS..nowMillis) {
            UserPresence.Away
        } else {
            UserPresence.Online
        }
    }
    "unavailable" -> UserPresence.Away
    "offline" -> {
        val elapsed = content.optLong("last_active_ago", -1L)
        UserPresence.Offline(if (elapsed in 0..nowMillis) nowMillis - elapsed else null)
    }
    else -> UserPresence.Unknown
}
