/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.password

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.form.textFieldState
import io.element.android.libraries.designsystem.components.list.SwitchListItem
import io.element.android.libraries.designsystem.modifiers.onTabOrEnterKeyFocusNext
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.PasswordVisibilityToggle
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TextFieldValidity
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.api.auth.ChangePasswordException
import io.element.android.libraries.matrix.api.encryption.PasswordStrengthRanking
import io.element.android.libraries.ui.strings.CommonStrings

@Composable
fun ChangePasswordView(
    state: ChangePasswordState,
    onBackClick: () -> Unit,
    onPasswordChanged: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(state.changePasswordAction) {
        if (state.changePasswordAction is AsyncAction.Success) {
            onPasswordChanged()
        }
    }

    val isLoading = state.changePasswordAction.isLoading()
    val focusManager = LocalFocusManager.current
    val eventSink = state.eventSink

    var currentPasswordText by textFieldState(stateValue = state.currentPassword)
    var newPasswordText by textFieldState(stateValue = state.newPassword)
    var confirmPasswordText by textFieldState(stateValue = state.confirmPassword)

    var currentVisible by remember { mutableStateOf(false) }
    var newVisible by remember { mutableStateOf(false) }
    var confirmVisible by remember { mutableStateOf(false) }

    if (isLoading) {
        currentVisible = false
        newVisible = false
        confirmVisible = false
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(onClick = onBackClick) },
                titleStr = stringResource(CommonStrings.syncme_change_password_title),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .imePadding()
                .padding(padding)
                .consumeWindowInsets(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(CommonStrings.syncme_change_password_description),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
            )

            TextField(
                value = currentPasswordText,
                label = stringResource(CommonStrings.syncme_change_password_current_label),
                readOnly = isLoading,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .onTabOrEnterKeyFocusNext(focusManager)
                    .semantics { contentType = ContentType.Password },
                onValueChange = {
                    val sanitized = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                    currentPasswordText = sanitized
                    eventSink(ChangePasswordEvent.SetCurrentPassword(sanitized))
                },
                visualTransformation = if (currentVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    PasswordVisibilityToggle(
                        visible = currentVisible,
                        onToggle = { currentVisible = !currentVisible },
                    )
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                ),
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextField(
                    value = newPasswordText,
                    label = stringResource(CommonStrings.syncme_change_password_new_label),
                    readOnly = isLoading,
                    validity = if (state.newMatchesCurrent) TextFieldValidity.Invalid else TextFieldValidity.None,
                    supportingText = if (state.newMatchesCurrent) {
                        stringResource(CommonStrings.syncme_change_password_same_as_current)
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onTabOrEnterKeyFocusNext(focusManager)
                        .semantics { contentType = ContentType.NewPassword },
                    onValueChange = {
                        val sanitized = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                        newPasswordText = sanitized
                        eventSink(ChangePasswordEvent.SetNewPassword(sanitized))
                    },
                    visualTransformation = if (newVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        PasswordVisibilityToggle(
                            visible = newVisible,
                            onToggle = { newVisible = !newVisible },
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
                )
                state.passwordStrength?.let { ranking ->
                    PasswordStrengthIndicator(ranking = ranking)
                }
            }

            TextField(
                value = confirmPasswordText,
                label = stringResource(CommonStrings.syncme_change_password_confirm_label),
                readOnly = isLoading,
                validity = if (state.passwordsMismatch) TextFieldValidity.Invalid else TextFieldValidity.None,
                supportingText = if (state.passwordsMismatch) {
                    stringResource(CommonStrings.syncme_change_password_mismatch)
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentType = ContentType.NewPassword },
                onValueChange = {
                    val sanitized = it.filterNot { ch -> ch == '\n' || ch == '\r' }
                    confirmPasswordText = sanitized
                    eventSink(ChangePasswordEvent.SetConfirmPassword(sanitized))
                },
                visualTransformation = if (confirmVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    PasswordVisibilityToggle(
                        visible = confirmVisible,
                        onToggle = { confirmVisible = !confirmVisible },
                    )
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (state.submitEnabled) {
                            focusManager.clearFocus()
                            eventSink(ChangePasswordEvent.Submit)
                        }
                    },
                ),
            )

            Column {
                SwitchListItem(
                    headline = stringResource(CommonStrings.syncme_change_password_logout_other_devices),
                    value = state.logoutOtherDevices,
                    onChange = { eventSink(ChangePasswordEvent.SetLogoutOtherDevices(it)) },
                    enabled = !isLoading,
                )
                Text(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    text = stringResource(CommonStrings.syncme_change_password_logout_other_devices_subtitle),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }

            val failure = state.changePasswordAction as? AsyncAction.Failure
            if (failure != null) {
                ErrorBanner(message = mapChangePasswordError(failure.error))
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                text = stringResource(CommonStrings.syncme_change_password_action),
                showProgress = isLoading,
                enabled = state.submitEnabled,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    focusManager.clearFocus()
                    eventSink(ChangePasswordEvent.Submit)
                },
            )
        }
    }
}

@Composable
private fun PasswordStrengthIndicator(ranking: PasswordStrengthRanking) {
    val (fraction, labelRes, color) = when (ranking) {
        PasswordStrengthRanking.VeryWeak -> Triple(
            0.2f,
            CommonStrings.syncme_change_password_strength_very_weak,
            ElementTheme.colors.iconCriticalPrimary,
        )
        PasswordStrengthRanking.Weak -> Triple(
            0.4f,
            CommonStrings.syncme_change_password_strength_weak,
            ElementTheme.colors.iconCriticalPrimary,
        )
        PasswordStrengthRanking.Fair -> Triple(
            0.6f,
            CommonStrings.syncme_change_password_strength_fair,
            ElementTheme.colors.iconSecondary,
        )
        PasswordStrengthRanking.Strong -> Triple(
            0.8f,
            CommonStrings.syncme_change_password_strength_strong,
            ElementTheme.colors.iconSuccessPrimary,
        )
        PasswordStrengthRanking.VeryStrong -> Triple(
            1f,
            CommonStrings.syncme_change_password_strength_very_strong,
            ElementTheme.colors.iconSuccessPrimary,
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(ElementTheme.colors.bgSubtleSecondary),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
        Text(
            text = stringResource(labelRes),
            style = ElementTheme.typography.fontBodyXsMedium,
            color = color,
        )
    }
}

@Composable
private fun ErrorBanner(message: String) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ElementTheme.colors.bgCriticalSubtle, shape)
            .border(1.dp, ElementTheme.colors.borderCriticalSubtle, shape)
            .padding(12.dp),
    ) {
        Text(
            text = message,
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textCriticalPrimary,
        )
    }
}

@Composable
private fun mapChangePasswordError(error: Throwable): String = when (error) {
    is ChangePasswordException.InvalidCurrentPassword ->
        stringResource(CommonStrings.syncme_change_password_error_invalid_current)
    is ChangePasswordException.WeakPassword ->
        stringResource(CommonStrings.syncme_change_password_error_weak)
    is ChangePasswordException.PasswordChangeDisabled ->
        stringResource(CommonStrings.syncme_change_password_error_disabled)
    is ChangePasswordException.UnsupportedAuthFlow ->
        stringResource(CommonStrings.syncme_change_password_error_unsupported_flow)
    is ChangePasswordException.RateLimited ->
        stringResource(CommonStrings.syncme_change_password_error_rate_limited)
    is ChangePasswordException.SessionExpired ->
        stringResource(CommonStrings.syncme_change_password_error_session_expired)
    is ChangePasswordException.Network ->
        stringResource(CommonStrings.syncme_change_password_error_network)
    else -> stringResource(CommonStrings.syncme_change_password_error_unknown)
}

@PreviewsDayNight
@Composable
internal fun ChangePasswordViewPreview(
    @PreviewParameter(ChangePasswordStatePreviewParam::class) state: ChangePasswordState,
) = ElementPreview {
    ChangePasswordView(
        state = state,
        onBackClick = {},
        onPasswordChanged = {},
    )
}
