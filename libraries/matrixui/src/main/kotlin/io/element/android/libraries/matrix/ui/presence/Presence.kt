/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.presence

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.architecture.appyx.LocalMoleculeLifecycleOwner
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.LastSeenAge
import io.element.android.libraries.matrix.api.user.OnlineMemberCount
import io.element.android.libraries.matrix.api.user.PresencePriority
import io.element.android.libraries.matrix.api.user.UserPresence
import io.element.android.libraries.matrix.api.user.lastSeenAge
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay

/**
 * Bounded snapshots for visible users in caller order (without alphabetical truncation bias),
 * released while the hosting molecule node is stashed or disposed; one shared session stream.
 */
@Composable
fun MatrixClient.observePresence(
    users: Set<UserId>,
    priority: PresencePriority = PresencePriority.MEDIUM,
    maxTracked: Int = 128,
): Map<UserId, UserPresence> {
    val cap = maxTracked.coerceIn(0, 128)
    val visibleUsers = users.asSequence().take(cap).toSet()
    val moleculeLifecycleOwner = LocalMoleculeLifecycleOwner.current
    val isActive = if (moleculeLifecycleOwner != null) {
        val lifecycleState by moleculeLifecycleOwner.lifecycle.currentStateFlow.collectAsState()
        lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    } else {
        true
    }
    val subscription = remember(this) {
        PresenceSubscription(
            track = { tracked, tier -> trackPresence(tracked, tier) },
            release = { released, tier -> releasePresence(released, tier) },
        )
    }
    DisposableEffect(subscription) {
        onDispose { subscription.dispose() }
    }
    SideEffect {
        if (isActive) {
            subscription.update(visibleUsers, priority)
        } else {
            subscription.dispose()
        }
    }
    val states by presenceStates.collectAsState()
    return states
}

@Composable
private fun rememberMinuteTickerMillis(): Long {
    val nowMillis by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            delay(60_000L)
            value = System.currentTimeMillis()
        }
    }
    return nowMillis
}

@Composable
fun UserPresence.toPresenceText(): String? = when (this) {
    UserPresence.Unknown -> null
    UserPresence.Online -> stringResource(CommonStrings.syncme_presence_online)
    UserPresence.Away -> stringResource(CommonStrings.syncme_presence_away)
    is UserPresence.Offline -> {
        val nowMillis = rememberMinuteTickerMillis()
        when (val age = lastSeenAge(nowMillis)) {
            null -> null
            LastSeenAge.JustNow -> stringResource(CommonStrings.syncme_presence_last_seen_just_now)
            is LastSeenAge.Minutes -> pluralStringResource(CommonPlurals.syncme_presence_last_seen_minutes, age.count, age.count)
            is LastSeenAge.Hours -> pluralStringResource(CommonPlurals.syncme_presence_last_seen_hours, age.count, age.count)
            is LastSeenAge.Days -> pluralStringResource(CommonPlurals.syncme_presence_last_seen_days, age.count, age.count)
            is LastSeenAge.Weeks -> pluralStringResource(CommonPlurals.syncme_presence_last_seen_weeks, age.count, age.count)
            is LastSeenAge.Months -> pluralStringResource(CommonPlurals.syncme_presence_last_seen_months, age.count, age.count)
            LastSeenAge.LongTimeAgo -> stringResource(CommonStrings.syncme_presence_last_seen_long_ago)
        }
    }
}

@Composable
fun OnlineMemberCount?.toPresenceText(): String? = this?.let {
    pluralStringResource(
        if (isComplete) CommonPlurals.syncme_presence_online_count else CommonPlurals.syncme_presence_online_count_partial,
        online,
        online,
    )
}

@Composable
fun PresenceIndicator(presence: UserPresence, modifier: Modifier = Modifier) {
    if (presence != UserPresence.Online && presence != UserPresence.Away) return
    val label = presence.toPresenceText() ?: return
    val color = when (presence) {
        UserPresence.Online -> ElementTheme.colors.iconSuccessPrimary
        UserPresence.Away -> ElementTheme.colors.iconWarningPrimary
    }
    Box(modifier.size(10.dp).background(color, CircleShape).semantics { contentDescription = label })
}

@Composable
fun PresenceStatus(presence: UserPresence, modifier: Modifier = Modifier) {
    val label = presence.toPresenceText() ?: return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        PresenceIndicator(presence)
        Text(label, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
    }
}

@PreviewsDayNight
@Composable
internal fun OnlinePresencePreview() = ElementPreview { PresenceStatus(UserPresence.Online) }

@PreviewsDayNight
@Composable
internal fun AwayPresencePreview() = ElementPreview { PresenceStatus(UserPresence.Away) }

@PreviewsDayNight
@Composable
internal fun OfflinePresencePreview() = ElementPreview { PresenceStatus(UserPresence.Offline(null)) }

@PreviewsDayNight
@Composable
internal fun RecentlySeenPresencePreview() = ElementPreview {
    PresenceStatus(UserPresence.Offline(System.currentTimeMillis() - 30 * 60_000L))
}

@PreviewsDayNight
@Composable
internal fun SeenDaysAgoPresencePreview() = ElementPreview {
    PresenceStatus(UserPresence.Offline(System.currentTimeMillis() - 5 * 86_400_000L))
}

@PreviewsDayNight
@Composable
internal fun SeenWeeksAgoPresencePreview() = ElementPreview {
    PresenceStatus(UserPresence.Offline(System.currentTimeMillis() - 15 * 86_400_000L))
}

@PreviewsDayNight
@Composable
internal fun SeenMonthsAgoPresencePreview() = ElementPreview {
    PresenceStatus(UserPresence.Offline(System.currentTimeMillis() - 40 * 86_400_000L))
}

@PreviewsDayNight
@Composable
internal fun SeenHoursAgoPresencePreview() = ElementPreview {
    PresenceStatus(UserPresence.Offline(System.currentTimeMillis() - 5 * 3_600_000L))
}

@PreviewsDayNight
@Composable
internal fun SeenLongTimeAgoPresencePreview() = ElementPreview {
    PresenceStatus(UserPresence.Offline(System.currentTimeMillis() - 400 * 86_400_000L))
}
