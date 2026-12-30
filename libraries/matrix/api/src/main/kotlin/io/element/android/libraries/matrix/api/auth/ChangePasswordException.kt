/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.auth

/**
 * Typed failure reasons returned by [io.element.android.libraries.matrix.api.MatrixClient.changePassword].
 */
sealed class ChangePasswordException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    data object InvalidCurrentPassword : ChangePasswordException("Invalid current password")
    data class WeakPassword(val serverMessage: String?) : ChangePasswordException(serverMessage ?: "Password is too weak")
    data object PasswordChangeDisabled : ChangePasswordException("Password change is disabled on this homeserver")
    data object UnsupportedAuthFlow : ChangePasswordException("Homeserver requires an unsupported authentication flow")
    data class RateLimited(val retryAfterMs: Long?) : ChangePasswordException("Too many requests")
    data object SessionExpired : ChangePasswordException("Session token expired")
    data class Network(override val cause: Throwable) : ChangePasswordException("Network error", cause)
    data class Unknown(val errcode: String?, val serverMessage: String?) : ChangePasswordException(serverMessage ?: errcode ?: "Unknown error")
}
