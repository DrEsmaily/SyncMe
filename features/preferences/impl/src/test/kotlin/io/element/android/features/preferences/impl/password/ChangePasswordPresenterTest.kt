/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.password

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.auth.ChangePasswordException
import io.element.android.libraries.matrix.api.encryption.PasswordStrengthEstimate
import io.element.android.libraries.matrix.api.encryption.PasswordStrengthRanking
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakePasswordStrengthEstimator
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class ChangePasswordPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `present - initial state disables submit`() = runTest {
        createPresenter().test {
            val state = awaitItem()
            assertThat(state.currentPassword).isEmpty()
            assertThat(state.newPassword).isEmpty()
            assertThat(state.confirmPassword).isEmpty()
            assertThat(state.logoutOtherDevices).isFalse()
            assertThat(state.passwordStrength).isNull()
            assertThat(state.submitEnabled).isFalse()
            assertThat(state.passwordsMismatch).isFalse()
            assertThat(state.newMatchesCurrent).isFalse()
        }
    }

    @Test
    fun `present - estimates strength and validates mismatch and same-as-current`() = runTest {
        createPresenter(
            passwordStrengthEstimator = FakePasswordStrengthEstimator { _, _ ->
                PasswordStrengthEstimate(PasswordStrengthRanking.Strong, 12.0, 0.8)
            },
        ).test {
            val initial = awaitItem()
            initial.eventSink(ChangePasswordEvent.SetCurrentPassword("old\npass"))
            val withCurrent = consumeItemsUntilPredicate { it.currentPassword == "oldpass" }.last()
            assertThat(withCurrent.submitEnabled).isFalse()

            withCurrent.eventSink(ChangePasswordEvent.SetNewPassword("oldpass"))
            val sameState = consumeItemsUntilPredicate { it.newMatchesCurrent }.last()
            assertThat(sameState.submitEnabled).isFalse()

            sameState.eventSink(ChangePasswordEvent.SetNewPassword("new-strong"))
            val mismatchInput = consumeItemsUntilPredicate { it.newPassword == "new-strong" }.last()
            assertThat(mismatchInput.passwordStrength).isEqualTo(PasswordStrengthRanking.Strong)
            mismatchInput.eventSink(ChangePasswordEvent.SetConfirmPassword("different"))
            val mismatch = consumeItemsUntilPredicate { it.passwordsMismatch }.last()
            assertThat(mismatch.submitEnabled).isFalse()

            mismatch.eventSink(ChangePasswordEvent.SetConfirmPassword("new-strong"))
            val ready = consumeItemsUntilPredicate { it.submitEnabled }.last()
            assertThat(ready.passwordsMismatch).isFalse()
            assertThat(ready.newMatchesCurrent).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - submit success clears passwords and posts snackbar`() = runTest {
        var capturedArgs: Triple<String, String, Boolean>? = null
        val snackbarDispatcher = SnackbarDispatcher()
        createPresenter(
            matrixClient = FakeMatrixClient(
                changePasswordResult = { current, new, logout ->
                    capturedArgs = Triple(current, new, logout)
                    Result.success(Unit)
                },
            ),
            snackbarDispatcher = snackbarDispatcher,
        ).test {
            val s0 = awaitItem()
            s0.eventSink(ChangePasswordEvent.SetCurrentPassword("old"))
            s0.eventSink(ChangePasswordEvent.SetNewPassword("new-pass"))
            s0.eventSink(ChangePasswordEvent.SetConfirmPassword("new-pass"))
            s0.eventSink(ChangePasswordEvent.SetLogoutOtherDevices(true))
            val ready = consumeItemsUntilPredicate { it.submitEnabled && it.logoutOtherDevices }.last()
            ready.eventSink(ChangePasswordEvent.Submit)

            val done = consumeItemsUntilPredicate { it.changePasswordAction is AsyncAction.Success }.last()
            assertThat(capturedArgs).isEqualTo(Triple("old", "new-pass", true))
            assertThat(done.currentPassword).isEmpty()
            assertThat(done.newPassword).isEmpty()
            assertThat(done.confirmPassword).isEmpty()
            assertThat(snackbarDispatcher.snackbarMessage.first()?.messageResId)
                .isEqualTo(CommonStrings.syncme_change_password_success)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - submit failure retains state and clears error on edit`() = runTest {
        createPresenter(
            matrixClient = FakeMatrixClient(
                changePasswordResult = { _, _, _ -> Result.failure(ChangePasswordException.InvalidCurrentPassword) },
            ),
        ).test {
            val s0 = awaitItem()
            s0.eventSink(ChangePasswordEvent.SetCurrentPassword("wrong"))
            s0.eventSink(ChangePasswordEvent.SetNewPassword("new-pass"))
            s0.eventSink(ChangePasswordEvent.SetConfirmPassword("new-pass"))
            val ready = consumeItemsUntilPredicate { it.submitEnabled }.last()
            ready.eventSink(ChangePasswordEvent.Submit)

            val failed = consumeItemsUntilPredicate { it.changePasswordAction is AsyncAction.Failure }.last()
            assertThat((failed.changePasswordAction as AsyncAction.Failure).error)
                .isEqualTo(ChangePasswordException.InvalidCurrentPassword)

            failed.eventSink(ChangePasswordEvent.SetCurrentPassword("fixed"))
            val cleared = consumeItemsUntilPredicate { it.changePasswordAction is AsyncAction.Uninitialized }.last()
            assertThat(cleared.currentPassword).isEqualTo("fixed")
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun createPresenter(
        matrixClient: FakeMatrixClient = FakeMatrixClient(),
        passwordStrengthEstimator: FakePasswordStrengthEstimator = FakePasswordStrengthEstimator { _, _ ->
            PasswordStrengthEstimate(PasswordStrengthRanking.Fair, 6.0, 0.5)
        },
        snackbarDispatcher: SnackbarDispatcher = SnackbarDispatcher(),
    ) = ChangePasswordPresenter(
        matrixClient = matrixClient,
        passwordStrengthEstimator = passwordStrengthEstimator,
        snackbarDispatcher = snackbarDispatcher,
    )
}
