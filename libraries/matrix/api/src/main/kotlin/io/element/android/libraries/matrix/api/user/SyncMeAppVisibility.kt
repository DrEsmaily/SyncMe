/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.user

import io.element.android.libraries.matrix.api.diagnostics.DecryptionDiagnostics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.TimeUnit

/**
 * Process-local foreground and user-activity hint for Matrix presence.
 * null means no Activity lifecycle transition has been observed yet.
 */
object SyncMeAppVisibility {
    private val throttleNanos = TimeUnit.SECONDS.toNanos(5)
    private val mutableIsForeground = MutableStateFlow<Boolean?>(null)
    val isForeground: StateFlow<Boolean?> = mutableIsForeground

    private val mutableLastInteractionNanos = MutableStateFlow(System.nanoTime())
    val lastInteractionNanos: StateFlow<Long> = mutableLastInteractionNanos

    fun setForeground(value: Boolean) {
        if (mutableIsForeground.value != value) {
            DecryptionDiagnostics.record(
                if (value) {
                    DecryptionDiagnostics.Stage.FOREGROUND
                } else {
                    DecryptionDiagnostics.Stage.BACKGROUND
                },
            )
        }
        if (value) {
            mutableLastInteractionNanos.value = System.nanoTime()
        }
        mutableIsForeground.value = value
    }

    /** Throttled interaction timestamp so continuous touch/scroll frames do not flood observers. */
    fun onUserInteraction(nowNanos: Long = System.nanoTime()) {
        val previous = mutableLastInteractionNanos.value
        if (nowNanos - previous >= throttleNanos || nowNanos < previous) {
            mutableLastInteractionNanos.value = nowNanos
        }
    }
}
