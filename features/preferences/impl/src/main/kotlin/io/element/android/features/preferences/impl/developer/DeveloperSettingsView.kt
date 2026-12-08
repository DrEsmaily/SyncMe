/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.developer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.developer.appsettings.AppDeveloperSettingsView
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.components.preferences.PreferencePage
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.diagnostics.SyncMeDiagnosticsControl
import io.element.android.libraries.ui.strings.CommonStrings
import io.mhssn.colorpicker.ColorPickerDialog
import io.mhssn.colorpicker.ColorPickerType

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DeveloperSettingsView(
    state: DeveloperSettingsState,
    onPushHistoryClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    extraOptions: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    var decryptionLogsEnabled by remember { mutableStateOf(SyncMeDiagnosticsControl.decryptionEnabled(context)) }
    var startupLogsEnabled by remember { mutableStateOf(SyncMeDiagnosticsControl.startupEnabled(context)) }
    var tlsLogsEnabled by remember { mutableStateOf(SyncMeDiagnosticsControl.tlsEnabled(context)) }
    val updateStartupLogs: (Boolean) -> Unit = { enabled ->
        SyncMeDiagnosticsControl.setStartupEnabled(context, enabled)
        startupLogsEnabled = enabled
    }
    val updateTlsLogs: (Boolean) -> Unit = { enabled ->
        SyncMeDiagnosticsControl.setTlsEnabled(context, enabled)
        tlsLogsEnabled = enabled
    }
    if (state.showLoader) {
        ProgressDialog()
    }
    if (state.markAllRoomsAsReadAction.isConfirming()) {
        ConfirmationDialog(
            title = "Are you sure you want to mark all the rooms as read?",
            content = "",
            submitText = stringResource(CommonStrings.action_yes),
            onSubmitClick = { state.eventSink(DeveloperSettingsEvent.MarkAllRoomsAsRead(needsConfirmation = false)) },
            onDismiss = { state.eventSink(DeveloperSettingsEvent.DismissMarkAllRoomsAsReadConfirmation) },
        )
    }
    (state.pushRulesAction as? AsyncAction.Failure)?.let { failure ->
        ErrorDialog(
            content = failure.error.message ?: stringResource(CommonStrings.error_unknown),
            onSubmit = { state.eventSink(DeveloperSettingsEvent.DismissPushRulesError) },
        )
    }
    BackHandler(
        enabled = !state.showLoader,
        onBack = onBackClick,
    )
    PreferencePage(
        modifier = modifier,
        onBackClick = {
            if (!state.showLoader) {
                onBackClick()
            }
        },
        title = stringResource(id = CommonStrings.common_developer_options)
    ) {
        // Only present in the existing (five-tap) developer settings.
        PreferenceCategory(title = "SyncMe diagnostics") {
            ListItem(
                content = { Text("Enable decryption diagnostics") },
                supportingContent = { Text("Off by default. Applies immediately. Records message status and sync metadata, never message text or keys.") },
                trailingContent = ListItemContent.Custom {
                    Switch(checked = decryptionLogsEnabled, onCheckedChange = {
                        decryptionLogsEnabled = it
                        SyncMeDiagnosticsControl.setDecryptionEnabled(context, it)
                    })
                },
                onClick = {
                    decryptionLogsEnabled = !decryptionLogsEnabled
                    SyncMeDiagnosticsControl.setDecryptionEnabled(context, decryptionLogsEnabled)
                },
            )
            ListItem(
                content = { Text("Decryption diagnostics") },
                supportingContent = { Text("Separate report for Waiting for this message · Copy All / Clear") },
                onClick = {
                    context.startActivity(
                        SyncMeDiagnosticsControl.createAuthorizedExportIntent(
                            packageName = context.packageName,
                            activityClassName = "io.element.android.x.MainActivity",
                            action = SyncMeDiagnosticsControl.ACTION_EXPORT_DECRYPTION,
                        ),
                    )
                },
            )
            ListItem(
                content = { Text("Enable startup logs") },
                supportingContent = { Text("Off by default. Enables main-thread watchdog and startup trace.") },
                trailingContent = ListItemContent.Custom {
                    Switch(checked = startupLogsEnabled, onCheckedChange = updateStartupLogs)
                },
                onClick = { updateStartupLogs(!startupLogsEnabled) },
            )
            ListItem(
                content = { Text("Enable SSL / TLS logs") },
                supportingContent = { Text("Off by default. Restart app to apply native Rust DEBUG and cleartext monitor.") },
                trailingContent = ListItemContent.Custom {
                    Switch(checked = tlsLogsEnabled, onCheckedChange = updateTlsLogs)
                },
                onClick = { updateTlsLogs(!tlsLogsEnabled) },
            )
            ListItem(
                content = { Text("Startup diagnostics") },
                supportingContent = { Text("Startup, main-thread stalls and timing · Copy All / Clear") },
                onClick = {
                    context.startActivity(
                        SyncMeDiagnosticsControl.createAuthorizedExportIntent(
                            packageName = context.packageName,
                            activityClassName = "io.element.android.x.MainActivity",
                            action = SyncMeDiagnosticsControl.ACTION_EXPORT_STARTUP,
                        ),
                    )
                },
            )
            ListItem(
                content = { Text("SSL / TLS audit log") },
                supportingContent = { Text("Separate request and certificate diagnostics · Copy All / Clear") },
                onClick = {
                    context.startActivity(
                        SyncMeDiagnosticsControl.createAuthorizedExportIntent(
                            packageName = context.packageName,
                            activityClassName = "io.element.android.x.MainActivity",
                            action = SyncMeDiagnosticsControl.ACTION_EXPORT_TLS,
                        ),
                    )
                },
            )
        }
        // Note: this is OK to hardcode strings in this debug screen.
        AppDeveloperSettingsView(
            state = state.appDeveloperSettingsState,
        )
        SessionCategory(
            deviceId = state.deviceId,
            onCopyToClipboard = { state.eventSink(DeveloperSettingsEvent.CopyToClipboard(it)) },
        )
        NotificationCategory(
            onPushRulesClick = { state.eventSink(DeveloperSettingsEvent.OpenPushRules) },
            onPushHistoryClick = onPushHistoryClick,
        )
        MarkAllRoomsAsReadCategory(state)

        if (state.isEnterpriseBuild) {
            PreferenceCategory(title = "Theme") {
                ListItem(
                    content = {
                        Text("Change brand color")
                    },
                    onClick = {
                        state.eventSink(DeveloperSettingsEvent.SetShowColorPicker(true))
                    }
                )
                ListItem(
                    content = {
                        Text("Reset brand color")
                    },
                    onClick = {
                        state.eventSink(DeveloperSettingsEvent.ChangeBrandColor(null))
                    }
                )
            }
        }

        extraOptions()

        val cache = state.cacheSize
        PreferenceCategory(title = "Cache") {
            ListItem(
                content = { Text("Database sizes") },
                supportingContent = {
                    if (state.databaseSizes.isLoading()) {
                        Text("Computing...")
                    } else {
                        val dbSizes = state.databaseSizes.dataOrNull()
                        if (dbSizes != null && dbSizes.isNotEmpty()) {
                            Column {
                                for ((dbName, size) in dbSizes) {
                                    Text("$dbName: $size")
                                }
                            }
                        } else {
                            Text("Unknown")
                        }
                    }
                }
            )
            ListItem(
                content = {
                    Text("Vacuum stores")
                },
                onClick = {
                    state.eventSink(DeveloperSettingsEvent.VacuumStores)
                }
            )
            ListItem(
                content = {
                    Text("Clear cache")
                },
                trailingContent = if (state.cacheSize.isLoading() || state.clearCacheAction.isLoading()) {
                    ListItemContent.Custom {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .progressSemantics()
                                .size(20.dp),
                            strokeWidth = 2.dp
                        )
                    }
                } else {
                    ListItemContent.Text(cache.dataOrNull().orEmpty())
                },
                onClick = {
                    if (state.clearCacheAction.isLoading().not()) {
                        state.eventSink(DeveloperSettingsEvent.ClearCache)
                    }
                }
            )
        }
    }
    ColorPickerDialog(
        show = state.showColorPicker,
        type = ColorPickerType.Classic(
            showAlphaBar = false,
        ),
        onDismissRequest = {
            state.eventSink(DeveloperSettingsEvent.SetShowColorPicker(false))
        },
        onPickedColor = {
            state.eventSink(DeveloperSettingsEvent.ChangeBrandColor(it))
        },
    )
}

@Composable
private fun SessionCategory(
    deviceId: DeviceId,
    onCopyToClipboard: (String) -> Unit,
) {
    PreferenceCategory(title = "Session") {
        ListItem(
            content = { Text("DeviceId") },
            supportingContent = { Text(text = deviceId.value) },
            onClick = { onCopyToClipboard(deviceId.value) }
        )
    }
}

@Composable
private fun MarkAllRoomsAsReadCategory(state: DeveloperSettingsState) {
    PreferenceCategory(title = "Room list") {
        ListItem(
            content = {
                Text("Mark all rooms as read")
            },
            supportingContent = {
                Text(
                    text = """
                        This will send a private read receipt and a read marker in every room you are part of. 
                        It's a long running operation that might get rate limited.
                        It will run in the background but the app must be alive for it to finish.
                        """.trimIndent(),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            },
            enabled = !state.showLoader,
            onClick = {
                state.eventSink(DeveloperSettingsEvent.MarkAllRoomsAsRead(needsConfirmation = true))
            },
        )
    }
}

@Composable
private fun NotificationCategory(
    onPushRulesClick: () -> Unit,
    onPushHistoryClick: () -> Unit,
) {
    PreferenceCategory(title = stringResource(id = R.string.screen_notification_settings_title)) {
        ListItem(
            content = {
                Text("Push rules")
            },
            onClick = onPushRulesClick,
        )
        ListItem(
            content = {
                Text(stringResource(R.string.troubleshoot_notifications_entry_point_push_history_title))
            },
            onClick = onPushHistoryClick,
        )
    }
}

@PreviewsDayNight
@Composable
internal fun DeveloperSettingsViewPreview(
    @PreviewParameter(DeveloperSettingsStatePreviewParam::class) state: DeveloperSettingsState
) = ElementPreview {
    DeveloperSettingsView(
        state = state,
        onPushHistoryClick = {},
        onBackClick = {},
    )
}
