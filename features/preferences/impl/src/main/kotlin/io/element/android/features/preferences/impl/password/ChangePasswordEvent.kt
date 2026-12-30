/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.password

sealed interface ChangePasswordEvent {
    data class SetCurrentPassword(val value: String) : ChangePasswordEvent
    data class SetNewPassword(val value: String) : ChangePasswordEvent
    data class SetConfirmPassword(val value: String) : ChangePasswordEvent
    data class SetLogoutOtherDevices(val value: Boolean) : ChangePasswordEvent
    data object Submit : ChangePasswordEvent
    data object DismissError : ChangePasswordEvent
}
