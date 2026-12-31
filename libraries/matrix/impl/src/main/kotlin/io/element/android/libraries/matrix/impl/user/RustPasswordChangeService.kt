/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.user

import io.element.android.libraries.matrix.api.auth.ChangePasswordException
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Changes the signed-in user's password directly through the Matrix Client-Server API
 * (`POST /_matrix/client/v3/account/password`), handling `m.login.password` and `m.login.dummy`
 * User-Interactive Authentication flows.
 *
 * Uses a dedicated [OkHttpClient] derived from the shared client (preserving SyncMe's Custom Root
 * CA TLS configuration) with all interceptors cleared and redirects disabled so passwords and
 * bearer tokens are never logged or forwarded.
 */
internal class RustPasswordChangeService(
    homeserver: String,
    private val sessionId: UserId,
    private val sessionStore: SessionStore,
    httpClient: OkHttpClient? = null,
    private val tokenRefreshRetryDelayMillis: Long = 150L,
) {
    private val baseUrl: HttpUrl = homeserver.trimEnd('/').let { trimmed ->
        trimmed.toHttpUrlOrNull()
            ?: if (trimmed.isNotBlank()) "https://$trimmed".toHttpUrlOrNull() else null
    } ?: "https://localhost".toHttpUrl()

    private val http: OkHttpClient = (httpClient?.newBuilder() ?: OkHttpClient.Builder()).apply {
        interceptors().clear()
        connectTimeout(15, TimeUnit.SECONDS)
        readTimeout(30, TimeUnit.SECONDS)
        writeTimeout(30, TimeUnit.SECONDS)
        callTimeout(45, TimeUnit.SECONDS)
        followRedirects(false)
        followSslRedirects(false)
    }.build()

    suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
        logoutOtherDevices: Boolean,
    ): Result<Unit> {
        val initialSession = sessionStore.getSession(sessionId.value)
            ?: return Result.failure(ChangePasswordException.SessionExpired)
        val url = baseUrl.newBuilder()
            .addPathSegments("_matrix/client/v3/account/password")
            .build()

        val initialBody = JSONObject()
            .put("new_password", newPassword)
            .put("logout_devices", logoutOtherDevices)
            .toString()

        var activeAccessToken = initialSession.accessToken
        val firstAttempt = executePostWithTokenRetry(url, activeAccessToken, initialBody)
            .getOrElse { return Result.failure(it) }
        val firstResponse = firstAttempt.response
        activeAccessToken = firstAttempt.accessToken

        if (firstResponse.code in 200..299) {
            return Result.success(Unit)
        }

        val firstJson = parseJsonOrNull(firstResponse.body)
        if (firstResponse.code == 401 && firstJson?.has("flows") == true) {
            val uiaaSession = firstJson.optString("session").takeIf { it.isNotBlank() }
            val selectedStage = selectSupportedStage(firstJson.optJSONArray("flows"))
                ?: return Result.failure(ChangePasswordException.UnsupportedAuthFlow)

            val authObject = buildAuthObject(
                stage = selectedStage,
                uiaaSession = uiaaSession,
                currentPassword = currentPassword,
            )
            val secondBody = JSONObject()
                .put("new_password", newPassword)
                .put("logout_devices", logoutOtherDevices)
                .put("auth", authObject)
                .toString()

            val secondResponse = executePostWithTokenRetry(url, activeAccessToken, secondBody)
                .getOrElse { return Result.failure(it) }
                .response

            return if (secondResponse.code in 200..299) {
                Result.success(Unit)
            } else {
                Result.failure(mapFailure(secondResponse, isUiaaCompletion = true))
            }
        }

        return Result.failure(mapFailure(firstResponse, isUiaaCompletion = false))
    }

    private suspend fun executePostWithTokenRetry(
        url: HttpUrl,
        accessToken: String,
        jsonBody: String,
    ): Result<PostAttemptResult> {
        val first = runCatching { executePost(url, accessToken, jsonBody) }
            .getOrElse { return Result.failure(ChangePasswordException.Network(it)) }

        if (first.code == 401 && parseJsonOrNull(first.body)?.optString("errcode") == ERR_UNKNOWN_TOKEN) {
            delay(tokenRefreshRetryDelayMillis)
            val refreshedSession = sessionStore.getSession(sessionId.value)
                ?: return Result.failure(ChangePasswordException.SessionExpired)
            if (refreshedSession.accessToken == accessToken) {
                return Result.failure(ChangePasswordException.SessionExpired)
            }
            val retried = runCatching { executePost(url, refreshedSession.accessToken, jsonBody) }
                .getOrElse { return Result.failure(ChangePasswordException.Network(it)) }
            if (retried.code == 401 && parseJsonOrNull(retried.body)?.optString("errcode") == ERR_UNKNOWN_TOKEN) {
                return Result.failure(ChangePasswordException.SessionExpired)
            }
            return Result.success(PostAttemptResult(retried, refreshedSession.accessToken))
        }

        return Result.success(PostAttemptResult(first, accessToken))
    }

    private suspend fun executePost(
        url: HttpUrl,
        accessToken: String,
        jsonBody: String,
    ): HttpResponse = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
        )
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        HttpResponse(
                            code = it.code,
                            body = it.body.string(),
                        )
                    }
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                } catch (e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }
            }
        })
    }

    private fun selectSupportedStage(flows: JSONArray?): String? {
        if (flows == null) return null
        var supportsDummy = false
        for (i in 0 until flows.length()) {
            val stages = flows.optJSONObject(i)?.optJSONArray("stages") ?: continue
            if (stages.length() == 1) {
                when (stages.optString(0)) {
                    STAGE_PASSWORD -> return STAGE_PASSWORD
                    STAGE_DUMMY -> supportsDummy = true
                }
            }
        }
        return if (supportsDummy) STAGE_DUMMY else null
    }

    private fun buildAuthObject(
        stage: String,
        uiaaSession: String?,
        currentPassword: String,
    ): JSONObject = JSONObject().apply {
        put("type", stage)
        if (!uiaaSession.isNullOrBlank()) {
            put("session", uiaaSession)
        }
        if (stage == STAGE_PASSWORD) {
            put(
                "identifier",
                JSONObject()
                    .put("type", "m.id.user")
                    .put("user", sessionId.value),
            )
            put("password", currentPassword)
        }
    }

    private fun mapFailure(response: HttpResponse, isUiaaCompletion: Boolean): ChangePasswordException {
        val json = parseJsonOrNull(response.body)
        val errcode = json?.optString("errcode")?.takeIf { it.isNotBlank() }
        val errorMessage = json?.optString("error")?.takeIf { it.isNotBlank() }

        return when (response.code) {
            400 -> if (errcode == ERR_WEAK_PASSWORD) {
                ChangePasswordException.WeakPassword(errorMessage)
            } else {
                ChangePasswordException.Unknown(errcode, errorMessage)
            }
            401 -> when {
                errcode == ERR_UNKNOWN_TOKEN -> ChangePasswordException.SessionExpired
                isUiaaCompletion && (errcode == ERR_FORBIDDEN || json?.has("flows") == true) -> {
                    ChangePasswordException.InvalidCurrentPassword
                }
                else -> ChangePasswordException.Unknown(errcode, errorMessage)
            }
            403 -> ChangePasswordException.PasswordChangeDisabled
            429 -> {
                val retryAfterMs = json?.takeIf { it.has("retry_after_ms") }?.optLong("retry_after_ms")
                ChangePasswordException.RateLimited(retryAfterMs)
            }
            else -> ChangePasswordException.Unknown(errcode, errorMessage)
        }
    }

    private fun parseJsonOrNull(body: String): JSONObject? {
        if (body.isBlank()) return null
        return runCatching { JSONObject(body) }.getOrNull()
    }

    private data class HttpResponse(val code: Int, val body: String)
    private data class PostAttemptResult(val response: HttpResponse, val accessToken: String)

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val STAGE_PASSWORD = "m.login.password"
        const val STAGE_DUMMY = "m.login.dummy"
        const val ERR_UNKNOWN_TOKEN = "M_UNKNOWN_TOKEN"
        const val ERR_FORBIDDEN = "M_FORBIDDEN"
        const val ERR_WEAK_PASSWORD = "M_WEAK_PASSWORD"
    }
}
