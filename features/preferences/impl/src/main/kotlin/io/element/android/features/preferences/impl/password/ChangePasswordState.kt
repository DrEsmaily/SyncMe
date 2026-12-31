/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.password

import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.encryption.PasswordStrengthRanking

data class ChangePasswordState(
    val currentPassword: String,
    val newPassword: String,
    val confirmPassword: String,
    val logoutOtherDevices: Boolean,
    val passwordStrength: PasswordStrengthRanking?,
    val changePasswordAction: AsyncAction<Unit>,
    val eventSink: (ChangePasswordEvent) -> Unit,
) {
    val passwordsMismatch: Boolean
        get() = confirmPassword.isNotEmpty() && newPassword != confirmPassword

    val newMatchesCurrent: Boolean
        get() = newPassword.isNotEmpty() && currentPassword.isNotEmpty() && newPassword == currentPassword

    val submitEnabled: Boolean
        get() = currentPassword.isNotEmpty() &&
            newPassword.isNotEmpty() &&
            confirmPassword.isNotEmpty() &&
            !passwordsMismatch &&
            !newMatchesCurrent &&
            !changePasswordAction.isLoading()
}
