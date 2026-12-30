/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.api.tls

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.rustls.platformverifier.CustomCaStore

private const val MIN_ADAPTIVE_FONT_SP = 10.5f
private const val FONT_STEP_SP = 0.5f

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

    val pillShape = RoundedCornerShape(24.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val containerColor by animateColorAsState(
        targetValue = when {
            isPressed -> ElementTheme.colors.bgSubtlePrimary
            config.hasActiveCustomTrust -> ElementTheme.colors.bgSubtleSecondary
            else -> Color.Transparent
        },
        label = "customCaButtonContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isPressed || config.hasActiveCustomTrust -> ElementTheme.colors.borderInteractivePrimary
            else -> ElementTheme.colors.borderInteractiveSecondary
        },
        label = "customCaButtonBorder",
    )

    val baseStyle = ElementTheme.typography.fontBodyMdMedium
    val initialFontSp = remember(baseStyle) {
        baseStyle.fontSize.value.takeIf { it > 0f } ?: 14f
    }
    var containerWidthPx by remember { mutableIntStateOf(0) }
    var fontSizeSp by remember(label, containerWidthPx, initialFontSp) {
        mutableFloatStateOf(initialFontSp)
    }
    var allowMultiLineFallback by remember(label, containerWidthPx, initialFontSp) {
        mutableStateOf(false)
    }

    Row(
        modifier = modifier
            .onSizeChanged { size ->
                if (size.width != containerWidthPx) {
                    containerWidthPx = size.width
                }
            }
            .heightIn(min = 42.dp)
            .clip(pillShape)
            .background(color = containerColor, shape = pillShape)
            .border(width = 1.dp, color = borderColor, shape = pillShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = { showSheet = true },
            )
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = CompoundIcons.Verified(),
            contentDescription = null,
            tint = ElementTheme.colors.textPrimary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            color = ElementTheme.colors.textPrimary,
            style = baseStyle.copy(
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp + 4f).sp,
            ),
            maxLines = if (allowMultiLineFallback) 2 else 1,
            softWrap = allowMultiLineFallback,
            overflow = TextOverflow.Clip,
            textAlign = TextAlign.Center,
            onTextLayout = { layoutResult ->
                if (!allowMultiLineFallback && layoutResult.didOverflowWidth) {
                    if (fontSizeSp > MIN_ADAPTIVE_FONT_SP) {
                        fontSizeSp = (fontSizeSp - FONT_STEP_SP).coerceAtLeast(MIN_ADAPTIVE_FONT_SP)
                    } else {
                        allowMultiLineFallback = true
                    }
                }
            },
        )
    }

    if (showSheet) {
        CustomCaManagerSheet(onDismiss = { showSheet = false })
    }
}

@PreviewsDayNight
@Composable
internal fun CustomCaLoginButtonPreview() = ElementPreview {
    CustomCaLoginButton(
        modifier = Modifier.fillMaxWidth(),
    )
}
