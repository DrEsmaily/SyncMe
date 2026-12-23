/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.presence

import androidx.compose.runtime.InternalComposeApi
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.appyx.LocalMoleculeLifecycleOwner
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.PresencePriority
import io.element.android.libraries.matrix.api.user.UserPresence
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.tests.testutils.FakeLifecycleOwner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class, InternalComposeApi::class)
class ObservePresenceLifecycleTest {
    @Test
    fun `stashed molecule lifecycle releases tracked users and resubscribes on return`() = runTest(UnconfinedTestDispatcher()) {
        val user = UserId("@alice:example.org")
        val events = mutableListOf<String>()
        val client = object : MatrixClient by FakeMatrixClient() {
            override val presenceStates: StateFlow<Map<UserId, UserPresence>> = MutableStateFlow(emptyMap())

            override fun trackPresence(userIds: Set<UserId>, priority: PresencePriority) {
                events.add("track:${priority.name}:${userIds.joinToString(",") { it.value }}")
            }

            override fun releasePresence(userIds: Set<UserId>, priority: PresencePriority) {
                events.add("release:${priority.name}:${userIds.joinToString(",") { it.value }}")
            }
        }
        val owner = FakeLifecycleOwner(Lifecycle.State.RESUMED)

        moleculeFlow(RecompositionMode.Immediate) {
            val lifecycleState by owner.lifecycle.currentStateFlow.collectAsState()
            currentComposer.startProvider(LocalMoleculeLifecycleOwner provides owner)
            val presence = client.observePresence(setOf(user), PresencePriority.MEDIUM)
            currentComposer.endProvider()
            presence to lifecycleState
        }.test {
            awaitItem()
            assertThat(events).containsExactly("track:MEDIUM:@alice:example.org").inOrder()

            owner.givenState(Lifecycle.State.CREATED)
            testScheduler.runCurrent()
            assertThat(owner.lifecycle.currentStateFlow.value).isEqualTo(Lifecycle.State.CREATED)
            assertThat(expectMostRecentItem().second).isEqualTo(Lifecycle.State.CREATED)
            assertThat(events).containsExactly(
                "track:MEDIUM:@alice:example.org",
                "release:MEDIUM:@alice:example.org",
            ).inOrder()

            owner.givenState(Lifecycle.State.RESUMED)
            testScheduler.runCurrent()
            assertThat(owner.lifecycle.currentStateFlow.value).isEqualTo(Lifecycle.State.RESUMED)
            assertThat(expectMostRecentItem().second).isEqualTo(Lifecycle.State.RESUMED)
            assertThat(events).containsExactly(
                "track:MEDIUM:@alice:example.org",
                "release:MEDIUM:@alice:example.org",
                "track:MEDIUM:@alice:example.org",
            ).inOrder()

            cancelAndIgnoreRemainingEvents()
        }

        assertThat(events).containsExactly(
            "track:MEDIUM:@alice:example.org",
            "release:MEDIUM:@alice:example.org",
            "track:MEDIUM:@alice:example.org",
            "release:MEDIUM:@alice:example.org",
        ).inOrder()
    }
}
