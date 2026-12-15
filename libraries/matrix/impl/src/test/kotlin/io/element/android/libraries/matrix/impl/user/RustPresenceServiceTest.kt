/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.user

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.matrix.api.user.PresencePriority
import io.element.android.libraries.matrix.api.user.UserPresence
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class RustPresenceServiceTest : RobolectricTest() {
    private val sessionUserId = UserId("@alice:server.org")
    private val user = UserId("@bob:example.org")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sync = MutableStateFlow(SyncState.Running)
    private val visibility = MutableStateFlow<Boolean?>(true)
    private val interactionNanos = MutableStateFlow(System.nanoTime())
    private val sharePresence = MutableStateFlow(true)
    private val failRequests = AtomicBoolean(false)
    private val rateLimited = AtomicBoolean(false)
    private val requiredBearerToken = AtomicReference<String?>(null)
    private val presence = AtomicReference("online")
    private val published = CopyOnWriteArrayList<String>()
    private val publicationAttempts = CopyOnWriteArrayList<String>()
    private val publicationFailures = AtomicInteger(0)
    private val paths = CopyOnWriteArrayList<String>()
    private val slowSnapshots = AtomicBoolean(false)
    private lateinit var sessionStore: InMemorySessionStore
    private lateinit var server: MockWebServer
    private lateinit var service: RustPresenceService

    @Before
    fun setUp() {
        sessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = sessionUserId.value, accessToken = "token-v1")))
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths.add(request.requestUrl!!.encodedPath)
                val expectedToken = requiredBearerToken.get()
                if (expectedToken != null && request.getHeader("Authorization") != "Bearer $expectedToken") {
                    return MockResponse().setResponseCode(401)
                }
                if (failRequests.get()) return MockResponse().setResponseCode(503)
                if (rateLimited.get()) return MockResponse().setResponseCode(429).setBody("""{"retry_after_ms":2000}""")
                return MockResponse().setBody("""{"presence":"${presence.get()}"}""").apply {
                    if (slowSnapshots.get()) setBodyDelay(2, TimeUnit.SECONDS)
                }
            }
        }
        server.start()
        service = RustPresenceService(
            homeserver = server.url("/").toString(),
            sessionId = sessionUserId,
            sessionStore = sessionStore,
            syncState = sync,
            visibility = visibility,
            scope = scope,
            publishOwnPresence = {
                publicationAttempts.add(it)
                if (publicationFailures.getAndUpdate { remaining -> (remaining - 1).coerceAtLeast(0) } > 0) {
                    throw java.io.IOException("Temporary publication failure")
                }
                published.add(it)
            },
            userInteractionNanos = interactionNanos,
            sharePresence = sharePresence,
            refreshIntervalMillis = { 150 },
            publicationRetryMillis = 150,
            maxConsecutiveFailures = 2,
            jitterEnabled = false,
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    @Test
    fun `two screens share registration and release only after both leave`() = runBlocking {
        service.track(setOf(user))
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        service.release(setOf(user))
        assertThat(service.states.value[user]).isEqualTo(UserPresence.Online)
        service.release(setOf(user))
        assertThat(service.states.value[user]).isEqualTo(UserPresence.Online)
        val requestsAfterRelease = paths.size
        delay(500)
        assertThat(service.states.value[user]).isEqualTo(UserPresence.Online)
        assertThat(paths.size).isEqualTo(requestsAfterRelease)
    }

    @Test
    fun `sync stop immediately removes online and late snapshot cannot restore it`() = runBlocking {
        slowSnapshots.set(true)
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        sync.value = SyncState.Offline
        eventually { service.states.value.isEmpty() }
        delay(2200)
        assertThat(service.states.value).isEmpty()
        sync.value = SyncState.Running
        eventually { service.states.value[user] == UserPresence.Online }
    }

    @Test
    fun `background requests away stops polling and keeps fresh cache across brief resume`() = runBlocking {
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        visibility.value = false
        eventually { "unavailable" in published }
        val requestsWhileBackgrounded = paths.size
        delay(400)
        assertThat(paths.size).isEqualTo(requestsWhileBackgrounded)
        assertThat(service.states.value[user]).isEqualTo(UserPresence.Online)
        visibility.value = true
        eventually { published.count { it == "online" } == 2 }
        assertThat(service.states.value[user]).isEqualTo(UserPresence.Online)
        assertThat(published).doesNotContain("offline")
    }

    @Test
    fun `single transient server failure retains cached state and sustained failures evict it`() = runBlocking {
        val resilientScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val failNextCount = AtomicInteger(0)
        val customServer = MockWebServer()
        customServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (failNextCount.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0) {
                    return MockResponse().setResponseCode(503)
                }
                return MockResponse().setBody("""{"presence":"online"}""")
            }
        }
        customServer.start()
        try {
            val resilient = RustPresenceService(
                homeserver = customServer.url("/").toString(),
                sessionId = sessionUserId,
                sessionStore = sessionStore,
                syncState = sync,
                visibility = visibility,
                scope = resilientScope,
                publishOwnPresence = {},
                refreshIntervalMillis = { 150 },
                maxConsecutiveFailures = 3,
                jitterEnabled = false,
            )
            resilient.track(setOf(user))
            eventually { resilient.states.value[user] == UserPresence.Online }
            // A single 503 must not cause the green dot to blink off.
            failNextCount.set(1)
            delay(250)
            assertThat(resilient.states.value[user]).isEqualTo(UserPresence.Online)
            // Sustained failures eventually evict the stale indicator.
            failNextCount.set(100)
            eventually { resilient.states.value.isEmpty() }
            failNextCount.set(0)
            eventually { resilient.states.value[user] == UserPresence.Online }
        } finally {
            resilientScope.cancel()
            customServer.shutdown()
        }
    }

    @Test
    fun `online changes to away from a fresh server response`() = runBlocking {
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        presence.set("unavailable")
        eventually { service.states.value[user] == UserPresence.Away }
    }

    @Test
    fun `presence never calls sync or acknowledges to device encryption messages`() = runBlocking {
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        delay(400)
        assertThat(paths).isNotEmpty()
        assertThat(paths.all { it.startsWith("/_matrix/client/v3/presence/") && it.endsWith("/status") }).isTrue()
    }

    @Test
    fun `rate limiting retains fresh state and pauses requests for other users too`() = runBlocking {
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        rateLimited.set(true)
        // Wait for one rate-limited refresh to hit 429 and activate the global cooldown.
        val before429 = paths.size
        eventually { paths.size > before429 }
        assertThat(service.states.value[user]).isEqualTo(UserPresence.Online)
        val requestsDuringCooldown = paths.size
        val otherUser = UserId("@carol:example.org")
        service.track(setOf(otherUser))
        rateLimited.set(false)
        delay(600)
        assertThat(paths.size).isEqualTo(requestsDuringCooldown)
        eventually { service.states.value[user] == UserPresence.Online && service.states.value[otherUser] == UserPresence.Online }
    }

    @Test
    fun `http 401 refreshes access token from session store and succeeds without clearing presence`() = runBlocking {
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        requiredBearerToken.set("token-v2")
        sessionStore.updateData(aSessionData(sessionId = sessionUserId.value, accessToken = "token-v2"))
        presence.set("unavailable")
        eventually { service.states.value[user] == UserPresence.Away }
    }

    @Test
    fun `local user inactivity transitions own presence to away and interaction restores online`() = runBlocking {
        val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val idleInteractions = MutableStateFlow(System.nanoTime())
        val idlePublished = CopyOnWriteArrayList<String>()
        try {
            RustPresenceService(
                homeserver = server.url("/").toString(),
                sessionId = sessionUserId,
                sessionStore = sessionStore,
                syncState = sync,
                visibility = visibility,
                scope = idleScope,
                publishOwnPresence = { idlePublished.add(it) },
                userInteractionNanos = idleInteractions,
                inactivityTimeoutMillis = 250,
                publicationRefreshMillis = 10_000,
            )
            eventually { idlePublished == listOf("online") }
            eventually { idlePublished == listOf("online", "unavailable") }
            idleInteractions.value = System.nanoTime()
            eventually { idlePublished == listOf("online", "unavailable", "online") }
        } finally {
            idleScope.cancel()
        }
    }

    @Test
    fun `disabling share presence publishes offline and stops online publication`() = runBlocking {
        eventually { published.count { it == "online" } == 1 }
        sharePresence.value = false
        eventually { published.lastOrNull() == "offline" }
        val countAfterOptOut = published.size
        delay(350)
        assertThat(published).hasSize(countAfterOptOut)
        sharePresence.value = true
        eventually { published.lastOrNull() == "online" }
    }

    @Test
    fun `high priority tier refreshes faster than low priority group tier`() = runBlocking {
        val tieredScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val highUser = UserId("@dm:example.org")
        val lowUser = UserId("@group:example.org")
        val requestedUsers = CopyOnWriteArrayList<String>()
        val tieredServer = MockWebServer()
        tieredServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestedUsers.add(request.requestUrl!!.pathSegments[4])
                return MockResponse().setBody("""{"presence":"online"}""")
            }
        }
        tieredServer.start()
        try {
            val tiered = RustPresenceService(
                homeserver = tieredServer.url("/").toString(),
                sessionId = sessionUserId,
                sessionStore = sessionStore,
                syncState = sync,
                visibility = visibility,
                scope = tieredScope,
                publishOwnPresence = {},
                tierIntervalMillis = { priority, _ ->
                    when (priority) {
                        PresencePriority.HIGH -> 80L
                        PresencePriority.MEDIUM -> 400L
                        PresencePriority.LOW -> 2_000L
                    }
                },
                jitterEnabled = false,
            )
            tiered.track(setOf(lowUser), PresencePriority.LOW)
            tiered.track(setOf(highUser), PresencePriority.HIGH)
            delay(450)
            val highPolls = requestedUsers.count { it == highUser.value }
            val lowPolls = requestedUsers.count { it == lowUser.value }
            assertThat(highPolls).isAtLeast(3)
            assertThat(lowPolls).isEqualTo(1)
        } finally {
            tieredScope.cancel()
            tieredServer.shutdown()
        }
    }

    @Test
    fun `reconnection republishes online without requiring a visibility change`() = runBlocking {
        eventually { published.count { it == "online" } == 1 }
        sync.value = SyncState.Offline
        delay(250)
        sync.value = SyncState.Running
        eventually { published.count { it == "online" } == 2 }
    }

    @Test
    fun `failed online publication retries without another lifecycle or sync change`() = runBlocking {
        eventually { published.count { it == "online" } == 1 }
        visibility.value = false
        eventually { "unavailable" in published }
        publicationFailures.set(2)
        visibility.value = true
        eventually { published.count { it == "online" } == 2 }
        assertThat(publicationAttempts.count { it == "online" }).isEqualTo(4)
        delay(400)
        assertThat(publicationAttempts.count { it == "online" }).isEqualTo(4)
    }

    @Test
    fun `sync stopping cancels retries for online publication`() = runBlocking {
        eventually { published.count { it == "online" } == 1 }
        visibility.value = false
        eventually { "unavailable" in published }
        publicationFailures.set(100)
        visibility.value = true
        eventually { publicationAttempts.count { it == "online" } >= 2 }
        sync.value = SyncState.Offline
        delay(300)
        val attemptsWhileOffline = publicationAttempts.size
        delay(500)
        assertThat(publicationAttempts).hasSize(attemptsWhileOffline)
        publicationFailures.set(0)
        sync.value = SyncState.Running
        eventually { published.count { it == "online" } == 2 }
    }

    @Test
    fun `returning to foreground cancels retries for away publication`() = runBlocking {
        eventually { published.count { it == "online" } == 1 }
        publicationFailures.set(100)
        visibility.value = false
        eventually { "unavailable" in publicationAttempts }
        visibility.value = true
        publicationFailures.set(0)
        eventually { published.count { it == "online" } == 2 }
        val awayAttempts = publicationAttempts.count { it == "unavailable" }
        delay(500)
        assertThat(publicationAttempts.count { it == "unavailable" }).isEqualTo(awayAttempts)
        assertThat(published).doesNotContain("unavailable")
    }

    @Test
    fun `foreground renewal prevents expiry and stops when sync or visibility stops`() = runBlocking {
        val renewalScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val renewalSync = MutableStateFlow(SyncState.Running)
        val renewalVisibility = MutableStateFlow<Boolean?>(true)
        val onlineAt = java.util.concurrent.atomic.AtomicLong(0)
        val renewals = AtomicInteger(0)
        try {
            RustPresenceService(
                homeserver = server.url("/").toString(),
                sessionId = sessionUserId,
                sessionStore = sessionStore,
                syncState = renewalSync,
                visibility = renewalVisibility,
                scope = renewalScope,
                publishOwnPresence = { value ->
                    if (value == "online") {
                        onlineAt.set(System.nanoTime())
                        renewals.incrementAndGet()
                    }
                },
                publicationRefreshMillis = 50,
            )
            eventually { renewals.get() >= 4 }
            delay(800)
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - onlineAt.get())).isLessThan(800L)
            renewalSync.value = SyncState.Offline
            delay(100)
            val stopped = renewals.get()
            delay(200)
            assertThat(renewals.get()).isEqualTo(stopped)
            renewalSync.value = SyncState.Running
            eventually { renewals.get() > stopped }
            renewalVisibility.value = false
            delay(1200)
            val background = renewals.get()
            delay(200)
            assertThat(renewals.get()).isEqualTo(background)
        } finally {
            renewalScope.cancel()
        }
    }

    @Test
    fun `returning row keeps a fresh status until the server reports a real change`() = runBlocking {
        val cached = cachedService()
        cached.track(setOf(user))
        eventually { cached.states.value[user] == UserPresence.Online }
        cached.release(setOf(user))
        presence.set("offline")
        slowSnapshots.set(true)
        cached.track(setOf(user))
        assertThat(cached.states.value[user]).isEqualTo(UserPresence.Online)
        eventually { cached.states.value[user] is UserPresence.Offline }
    }

    @Test
    fun `expired returning row cannot reuse its old online status`() = runBlocking {
        val cached = cachedService(maxAgeMillis = 150)
        cached.track(setOf(user))
        eventually { cached.states.value[user] == UserPresence.Online }
        cached.release(setOf(user))
        delay(300)
        slowSnapshots.set(true)
        cached.track(setOf(user))
        assertThat(cached.states.value[user]).isNull()
    }

    @Test
    fun `inactive cache is bounded and sync stop clears retained entries`() = runBlocking {
        val cached = cachedService()
        val users = (0 until 130).map { UserId("@member$it:example.org") }.toSet()
        cached.track(users)
        eventually { cached.states.value.size == users.size }
        cached.release(users)
        assertThat(cached.states.value.size).isEqualTo(128)
        sync.value = SyncState.Offline
        eventually { cached.states.value.isEmpty() }
    }

    private fun cachedService(maxAgeMillis: Long = 90_000) = RustPresenceService(
        homeserver = server.url("/").toString(),
        sessionId = sessionUserId,
        sessionStore = sessionStore,
        syncState = sync,
        visibility = visibility,
        scope = scope,
        publishOwnPresence = {},
        refreshIntervalMillis = { 150 },
        snapshotMaxAgeMillis = maxAgeMillis,
        jitterEnabled = false,
    )

    private suspend fun eventually(condition: () -> Boolean) = withTimeout(6000) {
        while (!condition()) delay(10)
    }
}
