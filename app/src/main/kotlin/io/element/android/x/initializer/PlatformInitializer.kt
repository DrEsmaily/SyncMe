/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.x.initializer

import android.annotation.SuppressLint
import android.content.Context
import android.system.Os
import android.util.Log
import androidx.startup.Initializer
import io.element.android.features.rageshake.api.logs.createWriteToFilesConfiguration
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.matrix.api.tracing.TracingConfiguration
import io.element.android.libraries.matrix.api.tracing.LogLevel
import io.element.android.libraries.matrix.api.diagnostics.TlsAudit
import io.element.android.libraries.matrix.api.diagnostics.SyncMeDiagnosticsControl
import io.element.android.libraries.matrix.api.tracing.WriteToFilesConfiguration
import io.element.android.x.di.AppBindings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import timber.log.Timber

private const val ELEMENT_X_TARGET = "elementx"

class PlatformInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        // Init the SDK with the Android Context, so it can be used with rustls and other Android specific features
        runCatchingExceptions {
            org.matrix.rustsdk.Android.init(context)
        }.onFailure {
            // We can't log this to Timber since the logs aren't initialized yet, so we log it to Logcat instead
            @SuppressLint("LogNotTimber")
            Log.e("PlatformInitializer", "Failed to init the SDK with an Android Context. The app probably won't work properly.", it)
        }

        val appBindings = context.bindings<AppBindings>()
        val tracingService = appBindings.tracingService()
        val platformService = appBindings.platformService()
        val bugReporter = appBindings.bugReporter()
        Timber.plant(tracingService.createTimberTree(ELEMENT_X_TARGET))
        val preferencesStore = appBindings.preferencesStore()
        val featureFlagService = appBindings.featureFlagService()
        val logLevel = runBlocking { preferencesStore.getTracingLogLevelFlow().first() }
        val tlsAuditEnabled = SyncMeDiagnosticsControl.tlsEnabled(context)
        // Diagnostic-only build: capture SDK recovery and crypto decisions from process startup.
        val resetTraceEnabled = SyncMeDiagnosticsControl.startupEnabled(context)
        // Keep the native SDK's existing baseline behavior when diagnostics are
        // disabled, but do NOT force DEBUG, activate extra network targets, or
        // run the audit-specific event capture in normal operation.
        val auditLogDirectory = java.io.File(context.filesDir, "syncme-native-audit-logs")
        if (!tlsAuditEnabled && !resetTraceEnabled) {
            runCatching { if (auditLogDirectory.exists()) auditLogDirectory.deleteRecursively() }
        }
        val auditTargets = if (tlsAuditEnabled) listOf(
            "matrix_sdk::http_client",
            "matrix_sdk::client",
            "reqwest",
            "hyper",
            "rustls",
            "hickory_resolver",
        ) else emptyList()
        if (tlsAuditEnabled) {
            TlsAudit.record(
                "RUST_TRACING_CONFIG",
                "network_targets=" + auditTargets.joinToString(",") +
                    " level=DEBUG native_log_files=files/syncme-native-audit-logs",
            )
        }
        val resetTargets = if (resetTraceEnabled) listOf(
            "matrix_sdk::encryption",
            "matrix_sdk::encryption::backups",
            "matrix_sdk::encryption::recovery",
            "matrix_sdk_crypto",
            "matrix_sdk::client",
            "matrix_sdk::sync",
            "matrix_sdk::event_cache",
        ) else emptyList()
        val effectiveLevel = if (tlsAuditEnabled || resetTraceEnabled) LogLevel.DEBUG else logLevel
        val configuredLogPacks = runBlocking { preferencesStore.getTracingLogPacksFlow().first() }
        val tracingConfiguration = TracingConfiguration(
            writesToLogcat = runBlocking { featureFlagService.isFeatureEnabled(FeatureFlags.PrintLogsToLogcat) },
            writesToFilesConfiguration = if (tlsAuditEnabled || resetTraceEnabled) {
                WriteToFilesConfiguration.Enabled(
                    directory = auditLogDirectory.also { it.mkdirs() }.absolutePath,
                    filenamePrefix = if (resetTraceEnabled) "syncme-reset-rust" else "logs",
                    numberOfFiles = 8,
                )
            } else {
                bugReporter.createWriteToFilesConfiguration()
            },
            logLevel = effectiveLevel,
            extraTargets = listOf(ELEMENT_X_TARGET) + auditTargets + resetTargets,
            traceLogPacks = configuredLogPacks,
            sdkSentryDsn = appBindings.sentrySdkDsn()?.value?.takeIf { it.isNotBlank() },
        )
        bugReporter.setCurrentTracingLogLevel(effectiveLevel.name)

        // Init the tracing service with the configuration so we have logging enabled as soon as possible
        platformService.init(tracingConfiguration)
        // Also set env variable for rust back trace
        Os.setenv("RUST_BACKTRACE", "1", true)
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = mutableListOf()
}
