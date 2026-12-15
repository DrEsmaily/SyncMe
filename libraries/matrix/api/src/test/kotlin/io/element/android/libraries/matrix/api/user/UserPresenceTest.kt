/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.user

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UserPresenceTest {
    @Test fun onlineIsOnlyExplicitOnline() {
        assertEquals("Online", UserPresence.Online.presenceLabel(120_000))
        assertEquals("Away", UserPresence.Away.presenceLabel(120_000))
        assertNull(UserPresence.Unknown.presenceLabel(120_000))
        assertNull(UserPresence.Offline(null).presenceLabel(120_000))
    }

    @Test fun lastSeenFromValidServerTimestamp() {
        assertEquals("Last seen just now", UserPresence.Offline(90_000).presenceLabel(120_000))
        assertEquals("Last seen 2 minutes ago", UserPresence.Offline(120_000).presenceLabel(240_000))
    }

    @Test fun futureServerTimestampIsNotAccepted() {
        assertNull(UserPresence.Offline(200_000).presenceLabel(100_000))
    }

    @Test fun approximateLastSeenBoundaries() {
        val minute = 60_000L
        val hour = 3_600_000L
        val day = 24 * hour
        val now = 1_000 * day
        val cases = listOf(
            0L to "Last seen just now",
            minute - 1 to "Last seen just now",
            minute to "Last seen 1 minute ago",
            2 * minute - 1 to "Last seen 1 minute ago",
            2 * minute to "Last seen 2 minutes ago",
            hour - 1 to "Last seen 59 minutes ago",
            hour to "Last seen 1 hour ago",
            2 * hour - 1 to "Last seen 1 hour ago",
            2 * hour to "Last seen 2 hours ago",
            5 * hour + hour / 2 to "Last seen 5 hours ago",
            day - 1 to "Last seen 23 hours ago",
            day to "Last seen 1 day ago",
            2 * day to "Last seen 2 days ago",
            7 * day - 1 to "Last seen 6 days ago",
            7 * day to "Last seen 1 week ago",
            14 * day - 1 to "Last seen 1 week ago",
            14 * day to "Last seen 2 weeks ago",
            30 * day - 1 to "Last seen 4 weeks ago",
            30 * day to "Last seen 1 month ago",
            60 * day to "Last seen 2 months ago",
            365 * day - 1 to "Last seen 12 months ago",
            365 * day to "Last seen long time ago",
            800 * day to "Last seen long time ago",
        )
        cases.forEach { (elapsed, expected) ->
            assertEquals(expected, UserPresence.Offline(now - elapsed).presenceLabel(now))
        }
        assertNull(UserPresence.Offline(0).presenceLabel(now))
        assertNull(UserPresence.Offline(-1).presenceLabel(now))
    }
}
