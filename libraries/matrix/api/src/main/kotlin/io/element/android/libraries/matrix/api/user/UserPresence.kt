/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.user

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.core.UserId

/** Only an explicit server "online" response (not idle past threshold) can show a green indicator. */
@Immutable
sealed interface UserPresence {
    data object Unknown : UserPresence
    data object Online : UserPresence
    data object Away : UserPresence
    data class Offline(val lastSeenAt: Long?) : UserPresence
}

/** Polling tier so active direct chats refresh quickly without flooding large group rooms. */
enum class PresencePriority {
    HIGH,
    MEDIUM,
    LOW,
}

@Immutable
sealed interface LastSeenAge {
    data object JustNow : LastSeenAge
    data class Minutes(val count: Int) : LastSeenAge
    data class Hours(val count: Int) : LastSeenAge
    data class Days(val count: Int) : LastSeenAge
    data class Weeks(val count: Int) : LastSeenAge
    data class Months(val count: Int) : LastSeenAge
    data object LongTimeAgo : LastSeenAge
}

fun UserPresence.Offline.lastSeenAge(nowMillis: Long): LastSeenAge? {
    val seen = lastSeenAt
    if (seen == null || seen <= 0L || seen > nowMillis) return null
    val elapsed = nowMillis - seen
    val minutes = elapsed / 60_000L
    val hours = elapsed / 3_600_000L
    val days = elapsed / 86_400_000L
    return when {
        minutes == 0L -> LastSeenAge.JustNow
        hours == 0L -> LastSeenAge.Minutes(minutes.toInt())
        days == 0L -> LastSeenAge.Hours(hours.toInt())
        days < 7 -> LastSeenAge.Days(days.toInt())
        days < 30 -> LastSeenAge.Weeks((days / 7).toInt())
        days < 365 -> LastSeenAge.Months((days / 30).toInt())
        else -> LastSeenAge.LongTimeAgo
    }
}

/** English last-seen formatting using elapsed time, completed units, 30-day months and a 365-day year. */
fun UserPresence.presenceLabel(nowMillis: Long): String? = when (this) {
    UserPresence.Unknown -> null
    UserPresence.Online -> "Online"
    UserPresence.Away -> "Away"
    is UserPresence.Offline -> when (val age = lastSeenAge(nowMillis)) {
        null -> null
        LastSeenAge.JustNow -> "Last seen just now"
        is LastSeenAge.Minutes -> lastSeenElapsed(age.count, "minute")
        is LastSeenAge.Hours -> lastSeenElapsed(age.count, "hour")
        is LastSeenAge.Days -> lastSeenElapsed(age.count, "day")
        is LastSeenAge.Weeks -> lastSeenElapsed(age.count, "week")
        is LastSeenAge.Months -> lastSeenElapsed(age.count, "month")
        LastSeenAge.LongTimeAgo -> "Last seen long time ago"
    }
}

private fun lastSeenElapsed(count: Int, unit: String): String =
    "Last seen $count $unit${if (count == 1) "" else "s"} ago"

/** An incomplete count is a lower bound, and must never be presented as an exact total. */
@Immutable
data class OnlineMemberCount(val online: Int, val isComplete: Boolean)

fun Map<UserId, UserPresence>.onlineMemberCount(
    joinedUserIds: Set<UserId>,
    joinedMembersCount: Long,
): OnlineMemberCount? {
    val online = joinedUserIds.count { this[it] == UserPresence.Online }
    val complete = joinedUserIds.size.toLong() == joinedMembersCount && joinedUserIds.isNotEmpty() &&
        joinedUserIds.all { this[it] != null && this[it] != UserPresence.Unknown }
    return if (online > 0 || complete) OnlineMemberCount(online, complete) else null
}
