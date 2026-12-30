/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.preferences.impl.password

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.auth.ChangePasswordException
import io.element.android.libraries.matrix.api.encryption.PasswordStrengthRanking
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.pressBack
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

class ChangePasswordViewTest : RobolectricTest() {
    @Test
    fun `clicking back triggers onBackClick`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(
                state = aChangePasswordState(eventSink = EventsRecorder(expectEvents = false)),
                onBackClick = callback,
            )
            pressBack()
        }
    }

    @Test
    fun `submit button disabled when form incomplete`() = runAndroidComposeUiTest {
        setView(
            state = aChangePasswordState(eventSink = EventsRecorder(expectEvents = false)),
        )
        val currentActivity = requireNotNull(activity)
        onNodeWithText(currentActivity.getString(CommonStrings.syncme_change_password_action)).assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "h1080dp")
    fun `submit button emits Submit event when valid`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<ChangePasswordEvent>()
        setView(
            state = aChangePasswordState(
                currentPassword = "old",
                newPassword = "new-strong-password",
                confirmPassword = "new-strong-password",
                passwordStrength = PasswordStrengthRanking.Strong,
                eventSink = eventsRecorder,
            ),
        )
        val currentActivity = requireNotNull(activity)
        onNodeWithText(currentActivity.getString(CommonStrings.syncme_change_password_strength_strong)).assertExists()
        onNodeWithText(currentActivity.getString(CommonStrings.syncme_change_password_action))
            .assertIsEnabled()
            .performClick()
        eventsRecorder.assertSingle(ChangePasswordEvent.Submit)
    }

    @Test
    @Config(qualifiers = "h1080dp")
    fun `displays mismatch error and invalid current password banner`() = runAndroidComposeUiTest {
        setView(
            state = aChangePasswordState(
                currentPassword = "old",
                newPassword = "new-a",
                confirmPassword = "new-b",
                changePasswordAction = AsyncAction.Failure(ChangePasswordException.InvalidCurrentPassword),
                eventSink = EventsRecorder(expectEvents = false),
            ),
        )
        val currentActivity = requireNotNull(activity)
        onNodeWithText(currentActivity.getString(CommonStrings.syncme_change_password_mismatch)).assertExists()
        onNodeWithText(currentActivity.getString(CommonStrings.syncme_change_password_error_invalid_current)).assertExists()
        onNodeWithText(currentActivity.getString(CommonStrings.syncme_change_password_action)).assertIsNotEnabled()
    }

    @Test
    fun `success action invokes onPasswordChanged once`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(
                state = aChangePasswordState(
                    changePasswordAction = AsyncAction.Success(Unit),
                    eventSink = EventsRecorder(expectEvents = false),
                ),
                onPasswordChanged = callback,
            )
            waitForIdle()
        }
    }
}

private fun AndroidComposeUiTest<ComponentActivity>.setView(
    state: ChangePasswordState,
    onBackClick: () -> Unit = EnsureNeverCalled(),
    onPasswordChanged: () -> Unit = EnsureNeverCalled(),
) {
    setContent {
        ChangePasswordView(
            state = state,
            onBackClick = onBackClick,
            onPasswordChanged = onPasswordChanged,
        )
    }
}
