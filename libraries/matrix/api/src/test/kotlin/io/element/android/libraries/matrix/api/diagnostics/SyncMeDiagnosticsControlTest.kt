/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.diagnostics

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SyncMeDiagnosticsControlTest {
    @Test
    fun `authorized token succeeds once and cannot be replayed`() {
        val token = SyncMeDiagnosticsControl.issueExportToken(SyncMeDiagnosticsControl.ACTION_EXPORT_TLS)

        val first = SyncMeDiagnosticsControl.consumeAuthorizedExportAction(
            SyncMeDiagnosticsControl.ACTION_EXPORT_TLS,
            token,
        )
        val replay = SyncMeDiagnosticsControl.consumeAuthorizedExportAction(
            SyncMeDiagnosticsControl.ACTION_EXPORT_TLS,
            token,
        )

        assertThat(first).isEqualTo(SyncMeDiagnosticsControl.ACTION_EXPORT_TLS)
        assertThat(replay).isNull()
    }

    @Test
    fun `unauthenticated or forged external export requests are rejected`() {
        assertThat(
            SyncMeDiagnosticsControl.consumeAuthorizedExportAction(
                SyncMeDiagnosticsControl.ACTION_EXPORT_DECRYPTION,
                null,
            ),
        ).isNull()

        val realToken = SyncMeDiagnosticsControl.issueExportToken(SyncMeDiagnosticsControl.ACTION_EXPORT_STARTUP)
        assertThat(
            SyncMeDiagnosticsControl.consumeAuthorizedExportAction(
                SyncMeDiagnosticsControl.ACTION_EXPORT_STARTUP,
                "forged-token",
            ),
        ).isNull()
        assertThat(
            SyncMeDiagnosticsControl.consumeAuthorizedExportAction(
                SyncMeDiagnosticsControl.ACTION_EXPORT_STARTUP,
                realToken,
            ),
        ).isNull()
    }

    @Test
    fun `token bound to one diagnostic action is rejected for another action`() {
        val token = SyncMeDiagnosticsControl.issueExportToken(SyncMeDiagnosticsControl.ACTION_EXPORT_DECRYPTION)

        val mismatched = SyncMeDiagnosticsControl.consumeAuthorizedExportAction(
            SyncMeDiagnosticsControl.ACTION_EXPORT_TLS,
            token,
        )

        assertThat(mismatched).isNull()
    }

    @Test
    fun `unsupported export action throws IllegalArgumentException`() {
        val error = runCatching {
            SyncMeDiagnosticsControl.issueExportToken("android.intent.action.VIEW")
        }.exceptionOrNull()

        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
    }
}
