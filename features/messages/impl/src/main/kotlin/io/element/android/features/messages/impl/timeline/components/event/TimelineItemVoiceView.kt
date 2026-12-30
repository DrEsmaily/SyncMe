/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.components.event

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVoiceContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVoiceContentPreviewParam
import io.element.android.libraries.designsystem.atomic.atoms.PlaybackSpeedButton
import io.element.android.libraries.designsystem.components.media.WaveformPlaybackView
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.ui.media.contentvalidation.ContentValidationValue
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import io.element.android.libraries.voiceplayer.api.VoiceMessageEvent
import io.element.android.libraries.voiceplayer.api.VoiceMessageState
import io.element.android.libraries.voiceplayer.api.VoiceMessageStatePreviewParam
import io.element.android.libraries.voiceplayer.api.VoiceTranscriptionState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun TimelineItemVoiceView(
    state: VoiceMessageState,
    content: TimelineItemVoiceContent,
    onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit,
    contentValidationValue: ContentValidationValue,
    modifier: Modifier = Modifier,
) {
    fun playPause() {
        state.eventSink(VoiceMessageEvent.PlayPause)
    }

    val a11y = stringResource(CommonStrings.common_voice_message)
    val a11yActionLabel = stringResource(
        when (state.buttonType) {
            VoiceMessageState.ButtonType.Play -> CommonStrings.a11y_play
            VoiceMessageState.ButtonType.Pause -> CommonStrings.a11y_pause
            VoiceMessageState.ButtonType.Downloading -> CommonStrings.common_downloading
            VoiceMessageState.ButtonType.Retry -> CommonStrings.action_retry
            VoiceMessageState.ButtonType.Disabled -> CommonStrings.error_unknown
        }
    )

    val showTranscriptSection = state.transcription is VoiceTranscriptionState.Transcribing ||
        state.transcription is VoiceTranscriptionState.Expanded ||
        state.transcription is VoiceTranscriptionState.Failed

    Column(
        modifier = modifier.onSizeChanged {
            onContentLayoutChange(
                ContentAvoidingLayoutData(
                    contentWidth = it.width,
                    contentHeight = it.height,
                )
            )
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clearAndSetSemantics {
                        contentDescription = a11y
                        if (state.buttonType == VoiceMessageState.ButtonType.Disabled) {
                            disabled()
                        } else if (state.buttonType in listOf(VoiceMessageState.ButtonType.Play, VoiceMessageState.ButtonType.Pause)) {
                            onClick(label = a11yActionLabel) {
                                playPause()
                                true
                            }
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isTalkbackActive()) {
                    if (contentValidationValue.isValid()) {
                        when (state.buttonType) {
                            VoiceMessageState.ButtonType.Play -> PlayButton(onClick = ::playPause)
                            VoiceMessageState.ButtonType.Pause -> PauseButton(onClick = ::playPause)
                            VoiceMessageState.ButtonType.Downloading -> ProgressButton()
                            VoiceMessageState.ButtonType.Retry -> RetryButton(onClick = ::playPause)
                            VoiceMessageState.ButtonType.Disabled -> PlayButton(onClick = {}, enabled = false)
                        }
                    } else {
                        ProgressButton(displayImmediately = true)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    PlaybackSpeedButton(
                        speed = state.playbackSpeed,
                        onClick = { state.eventSink(VoiceMessageEvent.ChangePlaybackSpeed) },
                    )
                    Text(
                        text = state.time,
                        color = ElementTheme.colors.textSecondary,
                        style = ElementTheme.typography.fontBodySmMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                WaveformPlaybackView(
                    showCursor = state.showCursor,
                    playbackProgress = state.progress,
                    waveform = content.waveform,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp),
                    isPlaying = state.isPlaying,
                    durationMs = state.durationMs,
                    playbackSpeed = state.playbackSpeed,
                    seekEnabled = !isTalkbackActive(),
                    onSeek = { state.eventSink(VoiceMessageEvent.Seek(it)) },
                )
            }

            if (state.isTranscriptionAvailable && contentValidationValue.isValid()) {
                Spacer(Modifier.width(8.dp))
                TranscribeToggleButton(
                    transcription = state.transcription,
                    onClick = { state.eventSink(VoiceMessageEvent.ToggleTranscription) },
                )
            }
        }

        AnimatedVisibility(
            visible = showTranscriptSection,
            enter = expandVertically(animationSpec = tween(220)) + fadeIn(animationSpec = tween(180)),
            exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(animationSpec = tween(120)),
        ) {
            VoiceTranscriptPanel(
                transcription = state.transcription,
                onRetry = { state.eventSink(VoiceMessageEvent.RetryTranscription) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun TranscribeToggleButton(
    transcription: VoiceTranscriptionState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isTranscribing = transcription is VoiceTranscriptionState.Transcribing
    val isExpanded = transcription is VoiceTranscriptionState.Expanded
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val infiniteTransition = rememberInfiniteTransition(label = "transcribe_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "transcribe_border_alpha",
    )

    val containerColor by animateColorAsState(
        targetValue = when {
            isPressed -> ElementTheme.colors.bgActionPrimaryRest.copy(alpha = 0.22f)
            isExpanded || isTranscribing -> ElementTheme.colors.bgActionPrimaryRest.copy(alpha = 0.14f)
            else -> ElementTheme.colors.bgCanvasDefault
        },
        animationSpec = tween(durationMillis = 120),
        label = "transcribe_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isTranscribing -> ElementTheme.colors.iconAccentPrimary.copy(alpha = pulseAlpha)
            isExpanded -> ElementTheme.colors.iconAccentPrimary.copy(alpha = 0.45f)
            else -> ElementTheme.colors.borderInteractiveSecondary.copy(alpha = 0.65f)
        },
        animationSpec = tween(durationMillis = 140),
        label = "transcribe_border",
    )
    val contentColor = if (isExpanded || isTranscribing) {
        ElementTheme.colors.iconAccentPrimary
    } else {
        ElementTheme.colors.iconSecondary
    }
    val actionDescription = stringResource(
        when (transcription) {
            is VoiceTranscriptionState.Expanded -> CommonStrings.syncme_voice_transcribe_collapse
            is VoiceTranscriptionState.Collapsed -> CommonStrings.syncme_voice_transcribe_expand
            is VoiceTranscriptionState.Transcribing -> CommonStrings.syncme_voice_transcribe_cancel
            VoiceTranscriptionState.Hidden,
            is VoiceTranscriptionState.Failed -> CommonStrings.syncme_voice_transcribe_action
        }
    )

    val pillShape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .widthIn(min = 34.dp)
            .height(28.dp)
            .clip(pillShape)
            .background(color = containerColor, shape = pillShape)
            .border(width = 1.dp, color = borderColor, shape = pillShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = actionDescription,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp)
            .clearAndSetSemantics {
                contentDescription = actionDescription
                onClick(label = actionDescription) {
                    onClick()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = when {
                isTranscribing -> TranscribeIconMode.Loading
                isExpanded -> TranscribeIconMode.Collapse
                else -> TranscribeIconMode.Transcribe
            },
            transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(100)) },
            label = "transcribe_icon",
        ) { mode ->
            when (mode) {
                TranscribeIconMode.Loading -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = contentColor,
                        strokeWidth = 2.dp,
                    )
                }
                TranscribeIconMode.Collapse -> {
                    Icon(
                        imageVector = CompoundIcons.ChevronUp(),
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
                TranscribeIconMode.Transcribe -> {
                    // Always render →A left-to-right even in RTL UI locales so the glyph matches Telegram.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Canvas(modifier = Modifier.size(width = 9.dp, height = 10.dp)) {
                                val midY = size.height / 2f
                                val stroke = 1.4.dp.toPx()
                                drawLine(
                                    color = contentColor,
                                    start = Offset(0f, midY),
                                    end = Offset(size.width - 0.5.dp.toPx(), midY),
                                    strokeWidth = stroke,
                                    cap = StrokeCap.Round,
                                )
                                drawLine(
                                    color = contentColor,
                                    start = Offset(size.width - 3.2.dp.toPx(), midY - 3.dp.toPx()),
                                    end = Offset(size.width - 0.5.dp.toPx(), midY),
                                    strokeWidth = stroke,
                                    cap = StrokeCap.Round,
                                )
                                drawLine(
                                    color = contentColor,
                                    start = Offset(size.width - 3.2.dp.toPx(), midY + 3.dp.toPx()),
                                    end = Offset(size.width - 0.5.dp.toPx(), midY),
                                    strokeWidth = stroke,
                                    cap = StrokeCap.Round,
                                )
                            }
                            Text(
                                text = "A",
                                color = contentColor,
                                style = ElementTheme.typography.fontBodySmMedium.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 14.sp,
                                ),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class TranscribeIconMode {
    Transcribe,
    Loading,
    Collapse,
}

@Composable
private fun VoiceTranscriptPanel(
    transcription: VoiceTranscriptionState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = ElementTheme.colors.borderInteractiveSecondary.copy(alpha = 0.35f),
        )
        Spacer(Modifier.height(6.dp))
        when (transcription) {
            is VoiceTranscriptionState.Transcribing -> {
                if (transcription.partialText.isNotBlank()) {
                    Text(
                        text = transcription.partialText,
                        color = ElementTheme.colors.textPrimary,
                        style = ElementTheme.typography.fontBodyMdRegular.copy(
                            textDirection = TextDirection.Content,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                }
                val percent = (transcription.progress * 100f).roundToInt().coerceIn(0, 100)
                val statusLabel = if (percent > 0) {
                    "${stringResource(CommonStrings.syncme_voice_transcribe_in_progress)} $percent%"
                } else {
                    stringResource(CommonStrings.syncme_voice_transcribe_in_progress)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        color = ElementTheme.colors.iconAccentPrimary,
                        strokeWidth = 1.6.dp,
                    )
                    Text(
                        text = statusLabel,
                        color = ElementTheme.colors.textSecondary,
                        style = ElementTheme.typography.fontBodySmRegular,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            is VoiceTranscriptionState.Expanded -> {
                val clipboardManager = LocalClipboardManager.current
                var copied by remember(transcription.text) { mutableStateOf(false) }
                LaunchedEffect(copied) {
                    if (copied) {
                        delay(1800L)
                        copied = false
                    }
                }
                Text(
                    text = transcription.text,
                    color = ElementTheme.colors.textPrimary,
                    style = ElementTheme.typography.fontBodyMdRegular.copy(
                        textDirection = TextDirection.Content,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val langBadge = transcription.detectedLanguage?.uppercase()?.takeIf { it.isNotBlank() }
                    if (langBadge != null) {
                        Text(
                            text = langBadge,
                            color = ElementTheme.colors.textSecondary,
                            style = ElementTheme.typography.fontBodyXsMedium,
                            modifier = Modifier
                                .background(
                                    color = ElementTheme.colors.bgCanvasDefault,
                                    shape = RoundedCornerShape(4.dp),
                                )
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    val copyShape = RoundedCornerShape(6.dp)
                    val copyDescription = stringResource(
                        if (copied) CommonStrings.syncme_voice_transcribe_copied else CommonStrings.syncme_voice_transcribe_copy
                    )
                    Row(
                        modifier = Modifier
                            .clip(copyShape)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = copyDescription,
                                onClick = {
                                    clipboardManager.setText(AnnotatedString(transcription.text))
                                    copied = true
                                },
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (copied) CompoundIcons.Check() else CompoundIcons.Copy(),
                            contentDescription = null,
                            tint = if (copied) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = copyDescription,
                            color = if (copied) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.textSecondary,
                            style = ElementTheme.typography.fontBodyXsMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
            is VoiceTranscriptionState.Failed -> {
                val message = stringResource(
                    when (transcription.reason) {
                        VoiceTranscriptionState.FailureReason.NoSpeech -> CommonStrings.syncme_voice_transcribe_no_speech
                        VoiceTranscriptionState.FailureReason.Generic -> CommonStrings.syncme_voice_transcribe_error
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = message,
                        color = ElementTheme.colors.textSecondary,
                        style = ElementTheme.typography.fontBodySmRegular,
                        modifier = Modifier.weight(1f),
                    )
                    val retryShape = RoundedCornerShape(6.dp)
                    Row(
                        modifier = Modifier
                            .clip(retryShape)
                            .clickable(role = Role.Button, onClick = onRetry)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = CompoundIcons.Restart(),
                            contentDescription = null,
                            tint = ElementTheme.colors.iconAccentPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(CommonStrings.syncme_voice_transcribe_retry),
                            color = ElementTheme.colors.iconAccentPrimary,
                            style = ElementTheme.typography.fontBodyXsMedium,
                        )
                    }
                }
            }
            VoiceTranscriptionState.Hidden,
            is VoiceTranscriptionState.Collapsed -> Unit
        }
    }
}

@Composable
private fun PlayButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    CustomIconButton(
        onClick = onClick,
        enabled = enabled,
    ) {
        ControlIcon(
            imageVector = CompoundIcons.PlaySolid(),
            contentDescription = stringResource(id = CommonStrings.a11y_play),
        )
    }
}

@Composable
private fun PauseButton(
    onClick: () -> Unit,
) {
    CustomIconButton(
        onClick = onClick,
    ) {
        ControlIcon(
            imageVector = CompoundIcons.PauseSolid(),
            contentDescription = stringResource(id = CommonStrings.a11y_pause),
        )
    }
}

@Composable
private fun RetryButton(
    onClick: () -> Unit,
) {
    CustomIconButton(
        onClick = onClick,
    ) {
        ControlIcon(
            imageVector = CompoundIcons.Restart(),
            contentDescription = stringResource(id = CommonStrings.action_retry),
        )
    }
}

@Composable
private fun ControlIcon(
    imageVector: ImageVector,
    contentDescription: String?,
) {
    Icon(
        modifier = Modifier.padding(vertical = 10.dp),
        imageVector = imageVector,
        contentDescription = contentDescription,
    )
}

/**
 * Progress button is shown when the voice message is being downloaded.
 *
 * The progress indicator is optimistic and displays a pause button (which
 * indicates the audio is playing) for 2 seconds before revealing the
 * actual progress indicator.
 */
@Composable
private fun ProgressButton(
    displayImmediately: Boolean = false,
) {
    var canDisplay by remember { mutableStateOf(displayImmediately) }
    LaunchedEffect(Unit) {
        delay(2000L)
        canDisplay = true
    }
    CustomIconButton(
        onClick = {},
        enabled = false,
    ) {
        if (canDisplay) {
            CircularProgressIndicator(
                modifier = Modifier
                    .padding(2.dp)
                    .size(16.dp),
                color = ElementTheme.colors.iconSecondary,
                strokeWidth = 2.dp,
            )
        } else {
            ControlIcon(
                imageVector = CompoundIcons.PauseSolid(),
                contentDescription = stringResource(id = CommonStrings.a11y_pause),
            )
        }
    }
}

@Composable
private fun CustomIconButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .background(color = ElementTheme.colors.bgCanvasDefault, shape = CircleShape)
            .size(36.dp),
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = ElementTheme.colors.iconSecondary,
            disabledContentColor = ElementTheme.colors.iconDisabled,
        ),
        content = content,
    )
}

open class TimelineItemVoiceViewParametersPreviewParam : PreviewParameterProvider<TimelineItemVoiceViewParameters> {
    private val voiceMessageStateProvider = VoiceMessageStatePreviewParam()
    private val timelineItemVoiceContentProvider = TimelineItemVoiceContentPreviewParam()
    override val values: Sequence<TimelineItemVoiceViewParameters>
        get() = timelineItemVoiceContentProvider.values.flatMap { content ->
            voiceMessageStateProvider.values.map { state ->
                TimelineItemVoiceViewParameters(
                    state = state,
                    content = content,
                )
            }
        }
}

data class TimelineItemVoiceViewParameters(
    val state: VoiceMessageState,
    val content: TimelineItemVoiceContent,
)

@PreviewsDayNight
@Composable
internal fun TimelineItemVoiceViewPreview(
    @PreviewParameter(TimelineItemVoiceViewParametersPreviewParam::class) timelineItemVoiceViewParameters: TimelineItemVoiceViewParameters,
) = ElementPreview {
    TimelineItemVoiceView(
        state = timelineItemVoiceViewParameters.state,
        content = timelineItemVoiceViewParameters.content,
        onContentLayoutChange = {},
        contentValidationValue = ContentValidationValue.Valid,
    )
}

@PreviewsDayNight
@Composable
internal fun TimelineItemVoiceViewUnifiedPreview() = ElementPreview {
    val timelineItemVoiceViewParametersProvider = TimelineItemVoiceViewParametersPreviewParam()
    Column {
        timelineItemVoiceViewParametersProvider.values.forEach {
            TimelineItemVoiceView(
                state = it.state,
                content = it.content,
                onContentLayoutChange = {},
                contentValidationValue = ContentValidationValue.Valid,
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun ProgressButtonPreview() = ElementPreview {
    Row {
        ProgressButton(displayImmediately = true)
        ProgressButton(displayImmediately = false)
    }
}
