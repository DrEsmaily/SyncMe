/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.presence

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.PresencePriority

/** A screen owns one subscription, independent of changes to its visible rows or priority tier. */
internal class PresenceSubscription(
    private val track: (Set<UserId>, PresencePriority) -> Unit,
    private val release: (Set<UserId>, PresencePriority) -> Unit,
) {
    constructor(
        track: (Set<UserId>) -> Unit,
        release: (Set<UserId>) -> Unit,
    ) : this(
        track = { users, _ -> track(users) },
        release = { users, _ -> release(users) },
    )

    private var users: Set<UserId> = emptySet()
    private var priority: PresencePriority = PresencePriority.MEDIUM

    fun update(next: Set<UserId>, nextPriority: PresencePriority = PresencePriority.MEDIUM) {
        if (next == users && nextPriority == priority) return
        if (nextPriority != priority) {
            if (next.isNotEmpty()) track(next, nextPriority)
            if (users.isNotEmpty()) release(users, priority)
            users = next.toSet()
            priority = nextPriority
            return
        }
        val added = next - users
        val removed = users - next
        if (added.isNotEmpty()) track(added, priority)
        if (removed.isNotEmpty()) release(removed, priority)
        users = next.toSet()
    }

    fun dispose() {
        if (users.isNotEmpty()) release(users, priority)
        users = emptySet()
    }
}
