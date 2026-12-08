/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.user

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.sync.SyncState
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
    private val user = UserId("@bob:example.org")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sync = MutableStateFlow(SyncState.Running)
    private val visibility = MutableStateFlow<Boolean?>(true)
    private val failRequests = AtomicBoolean(false)
    private val rateLimited = AtomicBoolean(false)
    private val presence = AtomicReference("online")
    private val published = CopyOnWriteArrayList<String>()
    private val publicationAttempts = CopyOnWriteArrayList<String>()
    private val publicationFailures = AtomicInteger(0)
    private val paths = CopyOnWriteArrayList<String>()
    private val slowSnapshots = AtomicBoolean(false)
    private lateinit var server: MockWebServer
    private lateinit var service: RustPresenceService

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths.add(request.requestUrl!!.encodedPath)
                if (failRequests.get()) return MockResponse().setResponseCode(503)
                if (rateLimited.get()) return MockResponse().setResponseCode(429).setBody("""{"retry_after_ms":2000}""")
                return MockResponse().setBody("""{"presence":"${presence.get()}"}""").apply {
                    if (slowSnapshots.get()) setBodyDelay(2, TimeUnit.SECONDS)
                }
            }
        }
        server.start()
        service = RustPresenceService(
            server.url("/").toString(),
            UserId("@alice:server.org"),
            InMemorySessionStore(listOf(aSessionData())),
            sync,
            visibility,
            scope,
            publishOwnPresence = {
                publicationAttempts.add(it)
                if (publicationFailures.getAndUpdate { remaining -> (remaining - 1).coerceAtLeast(0) } > 0) {
                    throw java.io.IOException("Temporary publication failure")
                }
                published.add(it)
            },
            refreshIntervalMillis = { 200 },
            publicationRetryMillis = 200,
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
        delay(700)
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
    fun `background requests away and foreground restores online without forced offline`() = runBlocking {
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        visibility.value = false
        eventually { "unavailable" in published }
        eventually { service.states.value.isEmpty() }
        visibility.value = true
        eventually { published.count { it == "online" } == 2 }
        eventually { service.states.value[user] == UserPresence.Online }
        assertThat(published).doesNotContain("offline")
    }

    @Test
    fun `server failure clears presence and later successful snapshots restore it`() = runBlocking {
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        failRequests.set(true)
        eventually { service.states.value.isEmpty() }
        failRequests.set(false)
        eventually { service.states.value[user] == UserPresence.Online }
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
        delay(500)
        assertThat(paths).isNotEmpty()
        assertThat(paths.all { it.startsWith("/_matrix/client/v3/presence/") && it.endsWith("/status") }).isTrue()
    }

    @Test
    fun `rate limiting clears stale state and pauses requests for other users too`() = runBlocking {
        service.track(setOf(user))
        eventually { service.states.value[user] == UserPresence.Online }
        rateLimited.set(true)
        eventually { service.states.value.isEmpty() }
        val requestsBefore = paths.size
        val otherUser = UserId("@carol:example.org")
        service.track(setOf(otherUser))
        rateLimited.set(false)
        delay(700)
        assertThat(paths.size).isEqualTo(requestsBefore)
        eventually { service.states.value[user] == UserPresence.Online && service.states.value[otherUser] == UserPresence.Online }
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
        delay(500)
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
        delay(700)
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
        delay(700)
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
                server.url("/").toString(), UserId("@alice:server.org"),
                InMemorySessionStore(listOf(aSessionData())), renewalSync, renewalVisibility, renewalScope,
                publishOwnPresence = { value ->
                    if (value == "online") {
                        onlineAt.set(System.nanoTime())
                        renewals.incrementAndGet()
                    }
                },
                publicationRefreshMillis = 50,
            )
            eventually { renewals.get() >= 4 }
            // A one-shot publication would expire while ordinary sync remains Running.
            delay(1000)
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
        server.url("/").toString(), UserId("@alice:server.org"),
        InMemorySessionStore(listOf(aSessionData())), sync, visibility, scope,
        publishOwnPresence = {},
        refreshIntervalMillis = { 200 },
        snapshotMaxAgeMillis = maxAgeMillis,
    )

    private suspend fun eventually(condition: () -> Boolean) = withTimeout(6000) {
        while (!condition()) delay(10)
    }
}
