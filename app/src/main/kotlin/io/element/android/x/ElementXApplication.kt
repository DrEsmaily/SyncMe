/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.x

import android.app.Application
import android.os.Build
import android.os.StrictMode
import androidx.compose.material3.ComposeMaterial3Flags.isAnchoredDraggableComponentsStrictOffsetCheckEnabled
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.startup.AppInitializer
import androidx.work.Configuration
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.createGraphFactory
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.di.DependencyInjectionGraphOwner
import io.element.android.libraries.matrix.api.SdkMetadata
import io.element.android.libraries.matrix.api.diagnostics.StartupTrace
import io.element.android.libraries.matrix.api.diagnostics.SyncMeDiagnosticsControl
import io.element.android.libraries.matrix.api.diagnostics.TlsAudit
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.x.di.AppGraph
import io.element.android.x.di.ApplicationBindings
import io.element.android.x.info.logApplicationInfo
import io.element.android.x.initializer.CacheCleanerInitializer
import io.element.android.x.initializer.CrashInitializer
import io.element.android.x.initializer.PlatformInitializer
import java.util.concurrent.Executors

class ElementXApplication : Application(), DependencyInjectionGraphOwner, Configuration.Provider {
    override val graph: AppGraph = createGraphFactory<AppGraph.Factory>().create(this)

    override val workManagerConfiguration: Configuration = Configuration.Builder()
        .setWorkerFactory(MetroWorkerFactory(graph.workerProviders))
        .build()

    @Inject lateinit var sdkMetadata: SdkMetadata

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate() {
        super.onCreate()
        // Both opt-in diagnostics are OFF on first install. Disabled probes
        // do not run background samplers or emit trace files.
        io.element.android.libraries.matrix.api.diagnostics.DecryptionDiagnostics.configure(this, SyncMeDiagnosticsControl.decryptionEnabled(this))
        StartupTrace.initResetTrace(this)
        StartupTrace.setEnabled(this, SyncMeDiagnosticsControl.startupEnabled(this))
        val tlsEnabled = SyncMeDiagnosticsControl.tlsEnabled(this)
        TlsAudit.setEnabled(this, tlsEnabled)
        if (tlsEnabled) enableTlsAuditCleartextHints()
        val customCaConfig = org.rustls.platformverifier.CustomCaStore.initialize(this)
        TlsAudit.record(
            "CUSTOM_CA_INITIALIZED",
            "enabled=${customCaConfig.isEnabled} count=${customCaConfig.certificates.size}",
        )

        io.element.android.features.preferences.impl.updates.SyncMeUpdater.get(this).observeForeground()
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
                override fun onActivityStarted(activity: android.app.Activity) {
                    io.element.android.libraries.matrix.api.user.SyncMeAppVisibility.onActivityStarted(activity)
                }
                override fun onActivityResumed(activity: android.app.Activity) = Unit
                override fun onActivityPaused(activity: android.app.Activity) = Unit
                override fun onActivityStopped(activity: android.app.Activity) {
                    io.element.android.libraries.matrix.api.user.SyncMeAppVisibility.onActivityStopped(activity)
                }
                override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
                override fun onActivityDestroyed(activity: android.app.Activity) = Unit
            },
        )

        enableStrictMode()

        AppInitializer.getInstance(this).apply {
            initializeComponent(CrashInitializer::class.java)
            initializeComponent(PlatformInitializer::class.java)
            initializeComponent(CacheCleanerInitializer::class.java)
        }

        bindings<ApplicationBindings>().inject(this)
        logApplicationInfo(this, sdkMetadata.sdkGitSha)

        // Disable the strict offset check for anchored draggable components, as it can cause issues with bottom sheets.
        // Remove once https://issuetracker.google.com/issues/477038695 is fixed.
        isAnchoredDraggableComponentsStrictOffsetCheckEnabled = false
    }

    /**
     * Observe cleartext requests (including possible HTTP OCSP/CRL endpoints)
     * without blocking them. This is a VM-wide Android hint, not a native
     * packet capture: it may miss requests from Rust or WebView.
     */
    private fun enableTlsAuditCleartextHints() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val listenerExecutor = Executors.newSingleThreadExecutor { task ->
                Thread(task, "syncme-cleartext-detector").apply { isDaemon = true }
            }
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectCleartextNetwork()
                    .penaltyListener(listenerExecutor) { violation ->
                        val frames = violation.stackTrace.take(12)
                            .joinToString("|") { it.className + "." + it.methodName + ":" + it.lineNumber }
                        TlsAudit.record("ANDROID_CLEARTEXT_NETWORK", "origin_stack=" + frames)
                    }
                    .build()
            )
            TlsAudit.record("ANDROID_CLEARTEXT_MONITOR_ENABLED", "vm_strictmode_available=true")
        } else {
            TlsAudit.record("ANDROID_CLEARTEXT_MONITOR_UNAVAILABLE", "requires_API_28")
        }
    }

    private fun enableStrictMode() {
        // Workaround to avoid NetworkOnMainThreadException when using the network on the main thread.
        // This is a temporary solution to rustls doing the certificate verification using blocking network requests.
        // It should be removed once the underlying issue is fixed.
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectNetwork()
                .penaltyLog()
                .build()
        )
    }
}
