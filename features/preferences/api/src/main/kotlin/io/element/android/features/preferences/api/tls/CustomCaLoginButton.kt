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
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.rustls.platformverifier.CustomCaStore

@Composable
fun CustomCaLoginButton(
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
    val label = if (config.hasActiveCustomTrust) {
        pluralStringResource(CommonPlurals.syncme_custom_ca_login_active, count, count)
    } else {
        stringResource(CommonStrings.syncme_custom_ca_login_action)
    }

    TextButton(
        text = label,
        size = ButtonSize.Medium,
        leadingIcon = IconSource.Vector(CompoundIcons.Verified()),
        onClick = { showSheet = true },
        modifier = modifier,
    )

    if (showSheet) {
        CustomCaManagerSheet(onDismiss = { showSheet = false })
    }
}

@PreviewsDayNight
@Composable
internal fun CustomCaLoginButtonPreview() = ElementPreview {
    CustomCaLoginButton()
}
