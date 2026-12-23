/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.user

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test

class SyncMeAppVisibilityTest {
    @After
    fun tearDown() {
        SyncMeAppVisibility.setForeground(false)
    }

    @Test
    fun `overlapping activity recreation keeps foreground true until last activity stops`() {
        val oldActivity = Any()
        val newActivity = Any()

        SyncMeAppVisibility.onActivityStarted(oldActivity)
        assertThat(SyncMeAppVisibility.isForeground.value).isTrue()

        SyncMeAppVisibility.onActivityStarted(newActivity)
        assertThat(SyncMeAppVisibility.isForeground.value).isTrue()

        SyncMeAppVisibility.onActivityStopped(oldActivity)
        assertThat(SyncMeAppVisibility.isForeground.value).isTrue()

        SyncMeAppVisibility.onActivityStopped(newActivity)
        assertThat(SyncMeAppVisibility.isForeground.value).isFalse()
    }

    @Test
    fun `user interaction does not restore foreground after last activity stops`() {
        val activity = Any()
        SyncMeAppVisibility.onActivityStarted(activity)
        assertThat(SyncMeAppVisibility.isForeground.value).isTrue()

        SyncMeAppVisibility.onActivityStopped(activity)
        assertThat(SyncMeAppVisibility.isForeground.value).isFalse()

        SyncMeAppVisibility.onUserInteraction()
        assertThat(SyncMeAppVisibility.isForeground.value).isFalse()
    }
}
