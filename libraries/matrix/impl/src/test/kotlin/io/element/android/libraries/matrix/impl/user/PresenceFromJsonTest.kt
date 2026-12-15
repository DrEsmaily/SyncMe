/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.user

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.user.UserPresence
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.json.JSONObject
import org.junit.Test

class PresenceFromJsonTest : RobolectricTest() {
    @Test
    fun `explicit online and unavailable map to online and away with sustained server inactivity promotion`() {
        assertThat(presenceFromJson(JSONObject("""{"presence":"online","currently_active":false}"""), 1000)).isEqualTo(UserPresence.Online)
        assertThat(
            presenceFromJson(
                JSONObject("""{"presence":"online","currently_active":false,"last_active_ago":120000}"""),
                1_000_000,
            ),
        ).isEqualTo(UserPresence.Online)
        assertThat(
            presenceFromJson(
                JSONObject("""{"presence":"online","currently_active":false,"last_active_ago":300000}"""),
                1_000_000,
            ),
        ).isEqualTo(UserPresence.Away)
        assertThat(
            presenceFromJson(
                JSONObject("""{"presence":"online","currently_active":true,"last_active_ago":600000}"""),
                1_000_000,
            ),
        ).isEqualTo(UserPresence.Online)
        assertThat(presenceFromJson(JSONObject("""{"presence":"unavailable"}"""), 1000)).isEqualTo(UserPresence.Away)
        assertThat(presenceFromJson(JSONObject(), 1000)).isEqualTo(UserPresence.Unknown)
        assertThat(presenceFromJson(JSONObject("""{"presence":"busy"}"""), 1000)).isEqualTo(UserPresence.Unknown)
    }

    @Test
    fun `offline last seen rejects missing negative and overflowing ages`() {
        for (age in listOf(-1L, 2000L, Long.MAX_VALUE)) {
            assertThat(presenceFromJson(JSONObject().put("presence", "offline").put("last_active_ago", age), 1000))
                .isEqualTo(UserPresence.Offline(null))
        }
        assertThat(presenceFromJson(JSONObject("""{"presence":"offline","last_active_ago":100}"""), 1000))
            .isEqualTo(UserPresence.Offline(900))
    }
}
