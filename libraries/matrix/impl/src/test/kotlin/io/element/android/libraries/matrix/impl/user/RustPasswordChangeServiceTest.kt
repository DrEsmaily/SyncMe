/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.user

import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.element.android.libraries.matrix.api.auth.ChangePasswordException
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class RustPasswordChangeServiceTest : RobolectricTest() {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val receivedRequests = CopyOnWriteArrayList<RecordedRequest>()
    private var handler: (RecordedRequest) -> Pair<Int, String> = { 200 to "{}" }

    @Before
    fun setUp() {
        receivedRequests.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val recorded = exchange.record()
            receivedRequests.add(recorded)
            val (code, body) = handler(recorded)
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `direct 200 succeeds without UIAA`() = runTest {
        handler = { 200 to "{}" }
        val service = createService(accessToken = "tok-1")

        val result = service.changePassword("old-pass", "new-strong-pass", logoutOtherDevices = true)

        assertThat(result.isSuccess).isTrue()
        assertThat(receivedRequests).hasSize(1)
        assertThat(receivedRequests[0].path).isEqualTo("/_matrix/client/v3/account/password")
        assertThat(receivedRequests[0].authHeader).isEqualTo("Bearer tok-1")
        val json = JSONObject(receivedRequests[0].body)
        assertThat(json.getString("new_password")).isEqualTo("new-strong-pass")
        assertThat(json.getBoolean("logout_devices")).isTrue()
        assertThat(json.has("auth")).isFalse()
    }

    @Test
    fun `UIAA password flow completes with user identifier and logout_devices`() = runTest {
        handler = { req ->
            if (receivedRequests.size == 1) {
                401 to """{"session":"uiaa-123","flows":[{"stages":["m.login.password"]}],"params":{}}"""
            } else {
                200 to "{}"
            }
        }
        val service = createService()

        val result = service.changePassword("current-secret", "brand-new-secret", logoutOtherDevices = false)

        assertThat(result.isSuccess).isTrue()
        assertThat(receivedRequests).hasSize(2)
        val secondBody = JSONObject(receivedRequests[1].body)
        assertThat(secondBody.getString("new_password")).isEqualTo("brand-new-secret")
        assertThat(secondBody.getBoolean("logout_devices")).isFalse()
        val auth = secondBody.getJSONObject("auth")
        assertThat(auth.getString("type")).isEqualTo("m.login.password")
        assertThat(auth.getString("session")).isEqualTo("uiaa-123")
        assertThat(auth.getString("password")).isEqualTo("current-secret")
        val identifier = auth.getJSONObject("identifier")
        assertThat(identifier.getString("type")).isEqualTo("m.id.user")
        assertThat(identifier.getString("user")).isEqualTo(USER_ID.value)
    }

    @Test
    fun `UIAA dummy flow succeeds when password stage is not offered`() = runTest {
        handler = { _ ->
            if (receivedRequests.size == 1) {
                401 to """{"session":"dummy-sess","flows":[{"stages":["m.login.dummy"]}]}"""
            } else {
                200 to "{}"
            }
        }
        val service = createService()

        val result = service.changePassword("ignored", "new-pass", logoutOtherDevices = true)

        assertThat(result.isSuccess).isTrue()
        assertThat(receivedRequests).hasSize(2)
        val auth = JSONObject(receivedRequests[1].body).getJSONObject("auth")
        assertThat(auth.getString("type")).isEqualTo("m.login.dummy")
        assertThat(auth.getString("session")).isEqualTo("dummy-sess")
        assertThat(auth.has("password")).isFalse()
    }

    @Test
    fun `wrong current password during UIAA maps to InvalidCurrentPassword`() = runTest {
        handler = { _ ->
            if (receivedRequests.size == 1) {
                401 to """{"session":"uiaa-1","flows":[{"stages":["m.login.password"]}]}"""
            } else {
                401 to """{"session":"uiaa-1","errcode":"M_FORBIDDEN","error":"Invalid password","flows":[{"stages":["m.login.password"]}]}"""
            }
        }
        val service = createService()

        val result = service.changePassword("wrong", "new-pass", logoutOtherDevices = true)

        assertThat(result.exceptionOrNull()).isEqualTo(ChangePasswordException.InvalidCurrentPassword)
    }

    @Test
    fun `weak password maps to WeakPassword`() = runTest {
        handler = { 400 to """{"errcode":"M_WEAK_PASSWORD","error":"Too short"}""" }
        val service = createService()

        val result = service.changePassword("old", "123", logoutOtherDevices = false)

        val err = result.exceptionOrNull() as ChangePasswordException.WeakPassword
        assertThat(err.serverMessage).isEqualTo("Too short")
    }

    @Test
    fun `rate limit maps to RateLimited`() = runTest {
        handler = { 429 to """{"errcode":"M_LIMIT_EXCEEDED","retry_after_ms":4500}""" }
        val service = createService()

        val result = service.changePassword("old", "new", logoutOtherDevices = false)

        val err = result.exceptionOrNull() as ChangePasswordException.RateLimited
        assertThat(err.retryAfterMs).isEqualTo(4500L)
    }

    @Test
    fun `unsupported UIAA flow maps to UnsupportedAuthFlow`() = runTest {
        handler = { 401 to """{"session":"s","flows":[{"stages":["m.login.sso"]}]}""" }
        val service = createService()

        val result = service.changePassword("old", "new", logoutOtherDevices = false)

        assertThat(result.exceptionOrNull()).isEqualTo(ChangePasswordException.UnsupportedAuthFlow)
    }

    @Test
    fun `403 maps to PasswordChangeDisabled`() = runTest {
        handler = { 403 to """{"errcode":"M_FORBIDDEN","error":"Password changes disabled"}""" }
        val service = createService()

        val result = service.changePassword("old", "new", logoutOtherDevices = false)

        assertThat(result.exceptionOrNull()).isEqualTo(ChangePasswordException.PasswordChangeDisabled)
    }

    @Test
    fun `M_UNKNOWN_TOKEN retries once after session store token refresh`() = runTest {
        val store = InMemorySessionStore(listOf(sessionData(accessToken = "expired-tok")))
        handler = { req ->
            if (req.authHeader == "Bearer expired-tok") {
                runBlocking { store.updateData(sessionData(accessToken = "fresh-tok")) }
                401 to """{"errcode":"M_UNKNOWN_TOKEN","error":"Expired"}"""
            } else {
                200 to "{}"
            }
        }
        val service = RustPasswordChangeService(
            homeserver = baseUrl,
            sessionId = USER_ID,
            sessionStore = store,
            tokenRefreshRetryDelayMillis = 0L,
        )

        val result = service.changePassword("old", "new", logoutOtherDevices = true)

        assertThat(result.isSuccess).isTrue()
        assertThat(receivedRequests.map { it.authHeader }).containsExactly("Bearer expired-tok", "Bearer fresh-tok").inOrder()
    }

    private fun createService(accessToken: String = "valid-token"): RustPasswordChangeService {
        val store = InMemorySessionStore(listOf(sessionData(accessToken = accessToken)))
        return RustPasswordChangeService(
            homeserver = baseUrl,
            sessionId = USER_ID,
            sessionStore = store,
            tokenRefreshRetryDelayMillis = 0L,
        )
    }

    private fun sessionData(accessToken: String) = aSessionData(
        sessionId = USER_ID.value,
        accessToken = accessToken,
    ).copy(homeserverUrl = baseUrl)

    private fun HttpExchange.record(): RecordedRequest = RecordedRequest(
        path = requestURI.path,
        authHeader = requestHeaders.getFirst("Authorization"),
        body = requestBody.bufferedReader(Charsets.UTF_8).readText(),
    )

    private data class RecordedRequest(
        val path: String,
        val authHeader: String?,
        val body: String,
    )

    private companion object {
        val USER_ID = UserId("@alice:example.org")
    }
}
