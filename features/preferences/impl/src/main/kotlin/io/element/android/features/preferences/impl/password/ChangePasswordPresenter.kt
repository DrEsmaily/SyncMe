/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.password

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.encryption.PasswordStrengthEstimator
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.launch

@Inject
class ChangePasswordPresenter(
    private val matrixClient: MatrixClient,
    private val passwordStrengthEstimator: PasswordStrengthEstimator,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Presenter<ChangePasswordState> {
    @Composable
    override fun present(): ChangePasswordState {
        val coroutineScope = rememberCoroutineScope()
        var currentPassword by remember { mutableStateOf("") }
        var newPassword by remember { mutableStateOf("") }
        var confirmPassword by remember { mutableStateOf("") }
        var logoutOtherDevices by remember { mutableStateOf(false) }
        var action by remember { mutableStateOf<AsyncAction<Unit>>(AsyncAction.Uninitialized) }

        val userInputs = remember(matrixClient.sessionId) {
            listOf(matrixClient.sessionId.value)
        }
        val passwordStrength = remember(newPassword, userInputs) {
            if (newPassword.isEmpty()) {
                null
            } else {
                runCatching {
                    passwordStrengthEstimator.estimate(newPassword, userInputs).ranking
                }.getOrNull()
            }
        }

        fun handleEvent(event: ChangePasswordEvent) {
            when (event) {
                is ChangePasswordEvent.SetCurrentPassword -> {
                    currentPassword = event.value.sanitizePassword()
                    if (action is AsyncAction.Failure) action = AsyncAction.Uninitialized
                }
                is ChangePasswordEvent.SetNewPassword -> {
                    newPassword = event.value.sanitizePassword()
                    if (action is AsyncAction.Failure) action = AsyncAction.Uninitialized
                }
                is ChangePasswordEvent.SetConfirmPassword -> {
                    confirmPassword = event.value.sanitizePassword()
                    if (action is AsyncAction.Failure) action = AsyncAction.Uninitialized
                }
                is ChangePasswordEvent.SetLogoutOtherDevices -> {
                    logoutOtherDevices = event.value
                }
                ChangePasswordEvent.DismissError -> {
                    if (action is AsyncAction.Failure) action = AsyncAction.Uninitialized
                }
                ChangePasswordEvent.Submit -> {
                    val canSubmit = currentPassword.isNotEmpty() &&
                        newPassword.isNotEmpty() &&
                        confirmPassword.isNotEmpty() &&
                        newPassword == confirmPassword &&
                        newPassword != currentPassword &&
                        !action.isLoading()
                    if (!canSubmit) return

                    val submittedCurrent = currentPassword
                    val submittedNew = newPassword
                    val shouldLogoutOthers = logoutOtherDevices
                    action = AsyncAction.Loading
                    coroutineScope.launch {
                        matrixClient.changePassword(
                            currentPassword = submittedCurrent,
                            newPassword = submittedNew,
                            logoutOtherDevices = shouldLogoutOthers,
                        ).onSuccess {
                            currentPassword = ""
                            newPassword = ""
                            confirmPassword = ""
                            action = AsyncAction.Success(Unit)
                            snackbarDispatcher.post(SnackbarMessage(CommonStrings.syncme_change_password_success))
                        }.onFailure { error ->
                            action = AsyncAction.Failure(error)
                        }
                    }
                }
            }
        }

        return ChangePasswordState(
            currentPassword = currentPassword,
            newPassword = newPassword,
            confirmPassword = confirmPassword,
            logoutOtherDevices = logoutOtherDevices,
            passwordStrength = passwordStrength,
            changePasswordAction = action,
            eventSink = ::handleEvent,
        )
    }

    private fun String.sanitizePassword(): String = filterNot { it == '\n' || it == '\r' }
}
