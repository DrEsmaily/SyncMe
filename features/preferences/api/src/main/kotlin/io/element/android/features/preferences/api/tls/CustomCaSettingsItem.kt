/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.api.tls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.rustls.platformverifier.CustomCaStore

@Composable
fun CustomCaSettingsItem(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isInspectionMode = LocalInspectionMode.current
    var showSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(context, isInspectionMode) {
        if (!isInspectionMode) {
            withContext(Dispatchers.IO) {
                CustomCaStore.ensureInitialized(context)
            }
        }
    }

    val configFlow = remember { CustomCaStore.config }
    val config by configFlow.collectAsState()

    val count = config.certificates.size
    val subtitle = when {
        config.hasActiveCustomTrust ->
            pluralStringResource(CommonPlurals.syncme_custom_ca_subtitle_active, count, count)
        count > 0 ->
            pluralStringResource(CommonPlurals.syncme_custom_ca_subtitle_off_saved, count, count)
        else ->
            stringResource(CommonStrings.syncme_custom_ca_subtitle_off_empty)
    }

    ListItem(
        modifier = modifier,
        content = { Text(stringResource(CommonStrings.syncme_custom_ca_title)) },
        supportingContent = { Text(subtitle) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Verified())),
        onClick = { showSheet = true },
    )

    if (showSheet) {
        CustomCaManagerSheet(onDismiss = { showSheet = false })
    }
}

@PreviewsDayNight
@Composable
internal fun CustomCaSettingsItemPreview() = ElementPreview {
    CustomCaSettingsItem()
}
