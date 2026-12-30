/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.password

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.auth.ChangePasswordException
import io.element.android.libraries.matrix.api.encryption.PasswordStrengthRanking

open class ChangePasswordStatePreviewParam : PreviewParameterProvider<ChangePasswordState> {
    override val values: Sequence<ChangePasswordState>
        get() = sequenceOf(
            aChangePasswordState(),
            aChangePasswordState(
                currentPassword = "current-password",
                newPassword = "very-strong-passphrase-2026",
                confirmPassword = "very-strong-passphrase-2026",
                passwordStrength = PasswordStrengthRanking.Strong,
            ),
            aChangePasswordState(
                currentPassword = "current-password",
                newPassword = "weak",
                confirmPassword = "different",
                passwordStrength = PasswordStrengthRanking.Weak,
            ),
            aChangePasswordState(
                currentPassword = "current-password",
                newPassword = "new-password",
                confirmPassword = "new-password",
                changePasswordAction = AsyncAction.Failure(ChangePasswordException.InvalidCurrentPassword),
            ),
        )
}

fun aChangePasswordState(
    currentPassword: String = "",
    newPassword: String = "",
    confirmPassword: String = "",
    logoutOtherDevices: Boolean = false,
    passwordStrength: PasswordStrengthRanking? = null,
    changePasswordAction: AsyncAction<Unit> = AsyncAction.Uninitialized,
    eventSink: (ChangePasswordEvent) -> Unit = {},
) = ChangePasswordState(
    currentPassword = currentPassword,
    newPassword = newPassword,
    confirmPassword = confirmPassword,
    logoutOtherDevices = logoutOtherDevices,
    passwordStrength = passwordStrength,
    changePasswordAction = changePasswordAction,
    eventSink = eventSink,
)
