/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.diagnostics

import android.content.Context
import android.content.Intent
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference

/**
 * User-controlled, persisted diagnostic switches. All probes are OFF on a fresh
 * installation. Changes apply to dedicated SyncMe audit instrumentation;
 * native Rust tracing verbosity is fixed when the SDK starts, so it needs
 * an app process restart after toggling.
 */
object SyncMeDiagnosticsControl {
    const val ACTION_EXPORT_DECRYPTION = "io.syncme.EXPORT_DECRYPTION_DIAGNOSTICS"
    const val ACTION_EXPORT_STARTUP = "io.syncme.EXPORT_STARTUP_TRACE"
    const val ACTION_EXPORT_TLS = "io.syncme.EXPORT_TLS_AUDIT"

    private const val EXTRA_EXPORT_TOKEN = "io.syncme.extra.DIAGNOSTICS_TOKEN"
    private const val PREFS = "syncme-diagnostics-settings-v1"
    private const val STARTUP = "startup_enabled"
    private const val TLS = "tls_enabled"
    private const val DECRYPTION = "decryption_enabled"

    private val exportActions = setOf(
        ACTION_EXPORT_DECRYPTION,
        ACTION_EXPORT_STARTUP,
        ACTION_EXPORT_TLS,
    )
    private val secureRandom = SecureRandom()
    private val pendingExport = AtomicReference<Pair<String, String>?>(null)

    fun isDiagnosticsExportAction(action: String?): Boolean = action in exportActions

    internal fun issueExportToken(action: String): String {
        require(action in exportActions) { "Unsupported diagnostics export action: $action" }
        val tokenBytes = ByteArray(32).also(secureRandom::nextBytes)
        val token = tokenBytes.joinToString("") { "%02x".format(it) }
        pendingExport.set(action to token)
        return token
    }

    /**
     * Issues a single-use, in-process authorized [Intent] so external apps cannot
     * trigger diagnostic dialogs on an exported launcher Activity.
     */
    fun createAuthorizedExportIntent(
        packageName: String,
        activityClassName: String,
        action: String,
    ): Intent {
        val token = issueExportToken(action)
        return Intent(action)
            .setClassName(packageName, activityClassName)
            .putExtra(EXTRA_EXPORT_TOKEN, token)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    /**
     * Verifies and atomically consumes a single-use diagnostics export token.
     */
    fun consumeAuthorizedExportAction(action: String?, candidateToken: String?): String? {
        if (action == null || action !in exportActions) return null
        val issued = pendingExport.getAndSet(null) ?: return null
        if (candidateToken == null || issued.first != action) return null
        val matches = MessageDigest.isEqual(
            issued.second.toByteArray(Charsets.UTF_8),
            candidateToken.toByteArray(Charsets.UTF_8),
        )
        return if (matches) action else null
    }

    fun consumeAuthorizedExportAction(intent: Intent?): String? {
        val action = intent?.action ?: return null
        if (action !in exportActions) return null
        val token = runCatching { intent.getStringExtra(EXTRA_EXPORT_TOKEN) }.getOrNull()
        return consumeAuthorizedExportAction(action, token)
    }

    fun decryptionEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DECRYPTION, false)

    fun setDecryptionEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DECRYPTION, enabled).apply()
        DecryptionDiagnostics.configure(context, enabled)
    }

    fun startupEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(STARTUP, false)

    fun tlsEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(TLS, false)

    fun setStartupEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(STARTUP, enabled).apply()
        StartupTrace.setEnabled(context.applicationContext, enabled)
    }

    fun setTlsEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(TLS, enabled).apply()
        TlsAudit.setEnabled(context.applicationContext, enabled)
    }
}
