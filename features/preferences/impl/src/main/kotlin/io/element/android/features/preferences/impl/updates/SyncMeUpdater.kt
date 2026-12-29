/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.element.android.features.preferences.impl.updates

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.element.android.features.preferences.impl.BuildConfig
import io.element.android.libraries.ui.strings.CommonStrings
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Process-wide updater. Offloads all disk/PackageManager work off the main thread; only verified APKs reach the Android installer. */
class SyncMeUpdater private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val preferences: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val mutableState = MutableStateFlow(UpdateState())
    internal val state = mutableState.asStateFlow()
    private val mutableAcknowledgedPrompt = MutableStateFlow<String?>(null)
    internal val acknowledgedPrompt = mutableAcknowledgedPrompt.asStateFlow()

    internal fun acknowledgePrompt(release: UpdateRelease) {
        mutableAcknowledgedPrompt.value = release.sha256
        scope.launch {
            initJob.join()
            preferences.edit().putString(KEY_ACKNOWLEDGED_PROMPT, release.sha256).apply()
        }
    }

    private val recovery = ResumableUpdateDownload(File(context.filesDir, "syncme-updates"))
    private val retry = Channel<Unit>(Channel.CONFLATED)
    private val downloads get() = context.getSystemService(DownloadManager::class.java)
    private var task: Job? = null
    private val observing = AtomicBoolean(false)
    private val downloadId = AtomicLong(-1L)
    private val installedPackage: PackageInfo by lazy { packageInfo(context.packageName) }
    private val installedCode: Long get() = PackageInfoCompat.getLongVersionCode(installedPackage)
    private val installedVersionName: String? get() = installedPackage.versionName

    private fun isCandidateNewer(release: UpdateRelease): Boolean =
        release.isNewerThan(installedCode, BuildConfig.SYNCME_BUILD_NUMBER, installedVersionName)

    private val initJob: Job = scope.launch {
        val prefs = preferences
        if (mutableAcknowledgedPrompt.value == null) {
            mutableAcknowledgedPrompt.value = prefs.getString(KEY_ACKNOWLEDGED_PROMPT, null)
        }
        val persistedId = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
        downloadId.set(persistedId)
        val saved = runCatching { UpdateRelease.parse(prefs.getString(KEY_RELEASE, null) ?: "") }.getOrNull()
        if (saved != null && isCandidateNewer(saved) && (persistedId >= 0L || persistedId == RECOVERY_DOWNLOAD)) {
            recovery.cleanupExcept(keepSha256 = saved.sha256)
            mutableState.value = UpdateState(UpdateStage.Downloading, saved)
            launchExclusiveTask {
                if (downloadId.get() == RECOVERY_DOWNLOAD) recover(saved) else monitor(saved)
            }
        } else {
            if (persistedId >= 0L) runCatching { downloads.remove(persistedId) }
            downloadId.set(-1L)
            clearDownloadStatePreferences()
            // Clean up obsolete update APKs left over from completed installs or failed transfers.
            recovery.cleanupExcept(keepSha256 = null)
            runCatching { apkFile().takeIf { it.exists() }?.delete() }
        }
    }

    private fun launchExclusiveTask(allowWhenReady: Boolean = true, block: suspend () -> Unit): Boolean =
        synchronized(stateLock) {
            if (task?.isActive == true) return false
            if (!allowWhenReady && state.value.stage in setOf(UpdateStage.Ready, UpdateStage.InstallFailed)) {
                return false
            }
            task = scope.launch {
                initJob.join()
                block()
            }
            return true
        }

    private fun isTaskActive(): Boolean = synchronized(stateLock) { task?.isActive == true }

    private fun clearDownloadStatePreferences() {
        preferences.edit()
            .remove(KEY_DOWNLOAD_ID)
            .remove(KEY_RELEASE)
            .apply()
    }

    fun observeForeground() {
        if (!observing.compareAndSet(false, true)) return
        scope.launch(Dispatchers.Main.immediate) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    check(userInitiated = false)
                }
            })
        }
    }

    internal fun check(userInitiated: Boolean = true) {
        launchExclusiveTask(allowWhenReady = false) {
            checkRelease(userInitiated = userInitiated)
        }
    }

    private suspend fun checkRelease(userInitiated: Boolean) {
        if (!userInitiated) {
            val lastCheckMs = preferences.getLong(KEY_LAST_AUTO_CHECK_MS, 0L)
            val nowMs = System.currentTimeMillis()
            if (lastCheckMs in 1..nowMs && nowMs - lastCheckMs < AUTO_CHECK_MIN_INTERVAL_MS) {
                val cached = preferences.getString(KEY_CACHED_RELEASE_JSON, null)
                    ?.let { runCatching { UpdateRelease.parse(it) }.getOrNull() }
                if (cached != null && isCandidateNewer(cached)) {
                    mutableState.value = UpdateState(UpdateStage.Available, cached)
                } else if (state.value.stage == UpdateStage.Idle) {
                    mutableState.value = UpdateState(UpdateStage.Current)
                }
                return
            }
        }
        mutableState.value = UpdateState(UpdateStage.Checking)
        try {
            val release = fetchRelease(useConditionalCache = !userInitiated)
            mutableState.value = if (isCandidateNewer(release)) {
                UpdateState(UpdateStage.Available, release)
            } else {
                UpdateState(UpdateStage.Current)
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.value = UpdateState(UpdateStage.CheckFailed)
        }
    }

    private fun fetchRelease(useConditionalCache: Boolean = false): UpdateRelease {
        var currentUrl = activeUpdateMetadataUrl()
        val initialHost = URL(currentUrl).host.lowercase()
        val cachedEtag = if (useConditionalCache) preferences.getString(KEY_CACHED_ETAG, null) else null
        val cachedJson = preferences.getString(KEY_CACHED_RELEASE_JSON, null)
        for (hop in 0..2) {
            val connection = URL(currentUrl).openConnection() as HttpsURLConnection
            try {
                if (shouldUseCustomCaForUpdaterUrl(currentUrl)) {
                    connection.sslSocketFactory = org.rustls.platformverifier.CustomCaStore.sslSocketFactory()
                }
                connection.connectTimeout = 10000
                connection.readTimeout = 15000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("Cache-Control", "no-cache")
                connection.setRequestProperty("User-Agent", "SyncMe-Android")
                if (!cachedEtag.isNullOrBlank() && !cachedJson.isNullOrBlank() && hop == 0) {
                    connection.setRequestProperty("If-None-Match", cachedEtag)
                }
                val code = connection.responseCode
                if (code in setOf(301, 302, 307, 308)) {
                    require(hop < 2)
                    val next = URL(URL(currentUrl), requireNotNull(connection.getHeaderField("Location")))
                    require(next.protocol.equals("https", ignoreCase = true) && next.host.lowercase() == initialHost)
                    currentUrl = next.toString()
                    continue
                }
                if (code == 304 && !cachedJson.isNullOrBlank()) {
                    val parsed = UpdateRelease.parse(cachedJson)
                    preferences.edit().putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis()).apply()
                    return parsed
                }
                require(code == 200)
                val bytes = connection.inputStream.use { stream ->
                    val buffer = ByteArray(MAX_RELEASE_METADATA_BYTES + 1)
                    var total = 0
                    while (total < buffer.size) {
                        val count = stream.read(buffer, total, buffer.size - total)
                        if (count < 0) break
                        total += count
                    }
                    require(total <= MAX_RELEASE_METADATA_BYTES)
                    buffer.copyOf(total)
                }
                val rawJson = bytes.toString(Charsets.UTF_8)
                val parsed = UpdateRelease.parse(rawJson)
                val etag = connection.getHeaderField("ETag")
                preferences.edit().apply {
                    putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis())
                    putString(KEY_CACHED_RELEASE_JSON, rawJson)
                    if (!etag.isNullOrBlank()) putString(KEY_CACHED_ETAG, etag) else remove(KEY_CACHED_ETAG)
                }.apply()
                return parsed
            } finally {
                connection.disconnect()
            }
        }
        error("Too many metadata redirects")
    }

    internal fun retryDownload() {
        if (isTaskActive()) retry.trySend(Unit) else download()
    }

    internal fun download() {
        val initialRelease = state.value.release ?: return
        launchExclusiveTask {
            var release = initialRelease
            try {
                mutableState.value = UpdateState(UpdateStage.Checking, release)
                release = withContext(Dispatchers.IO) { fetchRelease(useConditionalCache = false) }
                if (!isCandidateNewer(release)) {
                    mutableState.value = UpdateState(UpdateStage.Current)
                    return@launchExclusiveTask
                }
                val previousId = downloadId.get()
                if (previousId >= 0L) runCatching { downloads.remove(previousId) }
                val target = apkFile()
                withContext(Dispatchers.IO) { if (target.exists()) require(target.delete()) }
                val request = DownloadManager.Request(release.downloadUrl.toUri())
                    .setTitle(context.getString(CommonStrings.syncme_update_download_title))
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                    .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "syncme-update.apk")
                val enqueuedId = downloads.enqueue(request)
                downloadId.set(enqueuedId)
                preferences.edit()
                    .putLong(KEY_DOWNLOAD_ID, enqueuedId)
                    .putString(KEY_RELEASE, release.json)
                    .apply()
                mutableState.value = UpdateState(UpdateStage.Downloading, release)
                monitor(release)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.value = UpdateState(UpdateStage.DownloadFailed, release)
            }
        }
    }

    private suspend fun monitor(release: UpdateRelease) {
        try {
            var pausedSince = 0L
            while (true) {
                val activeId = downloadId.get()
                require(activeId >= 0L)
                val progress = withContext(Dispatchers.IO) {
                    downloads.query(DownloadManager.Query().setFilterById(activeId)).use { cursor ->
                        require(cursor.moveToFirst())
                        val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        val bytes = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                        Triple(status, bytes, reason)
                    }
                }
                val percent = (progress.second * 100 / release.size).coerceIn(0, 100).toInt()
                when (progress.first) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        mutableState.value = UpdateState(UpdateStage.Verifying, release)
                        withContext(Dispatchers.IO) {
                            stageCompletedExternalDownload(release, activeId)
                            verify(release, RECOVERY_DOWNLOAD)
                        }
                        mutableState.value = UpdateState(UpdateStage.Ready, release)
                        return
                    }
                    DownloadManager.STATUS_FAILED -> {
                        if (progress.third in setOf(
                                DownloadManager.ERROR_HTTP_DATA_ERROR,
                                DownloadManager.ERROR_CANNOT_RESUME,
                                DownloadManager.ERROR_UNHANDLED_HTTP_CODE,
                            )
                        ) {
                            beginRecovery(release, progress.second)
                            return
                        }
                        error("Download failed")
                    }
                    DownloadManager.STATUS_PAUSED -> {
                        mutableState.value = UpdateState(UpdateStage.Paused, release, percent, progress.third)
                        val now = SystemClock.elapsedRealtime()
                        if (pausedSince == 0L) pausedSince = now
                        val manual = retry.tryReceive().isSuccess
                        val stalled = now - pausedSince >= 30000 && hasNetwork() &&
                            progress.third != DownloadManager.PAUSED_QUEUED_FOR_WIFI
                        if (manual || stalled) {
                            beginRecovery(release, progress.second)
                            return
                        }
                    }
                    else -> {
                        pausedSince = 0L
                        retry.tryReceive()
                        mutableState.value = UpdateState(UpdateStage.Downloading, release, percent)
                    }
                }
                delay(1000)
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val failedId = downloadId.getAndSet(-1L)
            if (failedId >= 0L) runCatching { downloads.remove(failedId) }
            clearDownloadStatePreferences()
            mutableState.value = UpdateState(UpdateStage.DownloadFailed, release)
        }
    }

    private suspend fun beginRecovery(release: UpdateRelease, bytes: Long) {
        recovery.seed(release, apkFile(), bytes)
        val previousId = downloadId.get()
        // Persist recovery ownership before removing the old task, so process death is recoverable.
        check(preferences.edit().putLong(KEY_DOWNLOAD_ID, RECOVERY_DOWNLOAD).commit())
        downloadId.set(RECOVERY_DOWNLOAD)
        if (previousId >= 0L) runCatching { downloads.remove(previousId) }
        recover(release)
    }

    private fun hasNetwork(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private suspend fun recover(initial: UpdateRelease) {
        var release = initial
        var retryDelay = 1000L
        while (true) {
            try {
                // A completed recovery APK can still be verified and installed after reopening offline.
                if (recovery.file(release).length() == release.size) {
                    mutableState.value = UpdateState(UpdateStage.Verifying, release)
                    try {
                        verify(release, RECOVERY_DOWNLOAD)
                        mutableState.value = UpdateState(UpdateStage.Ready, release)
                        return
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        recovery.file(release).delete()
                    }
                }
                // The hosted APK can change during an outage. Refresh its identity before every attempt.
                val latest = fetchRelease(useConditionalCache = false)
                if (!isCandidateNewer(latest)) {
                    mutableState.value = UpdateState(UpdateStage.Current)
                    downloadId.set(-1L)
                    clearDownloadStatePreferences()
                    recovery.cleanupExcept(keepSha256 = null)
                    return
                }
                if (release.sha256 != latest.sha256) recovery.file(release).delete()
                release = latest
                preferences.edit().putString(KEY_RELEASE, release.json).apply()
                mutableState.value = UpdateState(UpdateStage.Downloading, release, recoveryPercent(release))
                recovery.transfer(release) { percent -> mutableState.value = UpdateState(UpdateStage.Downloading, release, percent) }
                mutableState.value = UpdateState(UpdateStage.Verifying, release)
                try {
                    verify(release, RECOVERY_DOWNLOAD)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    recovery.file(release).delete()
                    throw error
                }
                mutableState.value = UpdateState(UpdateStage.Ready, release)
                return
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.value = UpdateState(UpdateStage.Paused, release, recoveryPercent(release))
                withTimeoutOrNull(retryDelay) { retry.receive() }
                retryDelay = (retryDelay * 2).coerceAtMost(30000)
            }
        }
    }

    private fun recoveryPercent(release: UpdateRelease) = (recovery.file(release).length() * 100 / release.size).coerceIn(0, 100).toInt()

    internal fun permissionUnavailable() {
        mutableState.value = state.value.copy(stage = UpdateStage.InstallFailed)
    }

    internal fun install(activity: Context) {
        val release = state.value.release ?: return
        launchExclusiveTask {
            var verified = false
            try {
                mutableState.value = UpdateState(UpdateStage.Verifying, release)
                val uri = withContext(Dispatchers.IO) {
                    val activeId = downloadId.get()
                    if (activeId != RECOVERY_DOWNLOAD) {
                        stageCompletedExternalDownload(release, activeId)
                    }
                    verify(release, RECOVERY_DOWNLOAD)
                    FileProvider.getUriForFile(context, "${context.packageName}.updatefileprovider", recovery.file(release))
                }
                verified = true
                withContext(Dispatchers.Main) {
                    activity.startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                acknowledgePrompt(release)
                mutableState.value = UpdateState(UpdateStage.Ready, release)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (!verified) {
                    val failedId = downloadId.getAndSet(-1L)
                    if (failedId >= 0L) runCatching { downloads.remove(failedId) }
                    clearDownloadStatePreferences()
                }
                mutableState.value = UpdateState(if (verified) UpdateStage.InstallFailed else UpdateStage.DownloadFailed, release)
            }
        }
    }

    private fun stageCompletedExternalDownload(release: UpdateRelease, externalDownloadId: Long) {
        val externalFile = apkFile()
        recovery.importCompletedDownload(release, externalFile)
        // Persist internal ownership before deleting the external copy so process death stays recoverable.
        check(preferences.edit().putLong(KEY_DOWNLOAD_ID, RECOVERY_DOWNLOAD).commit())
        downloadId.set(RECOVERY_DOWNLOAD)
        if (externalDownloadId >= 0L) runCatching { downloads.remove(externalDownloadId) }
        runCatching { externalFile.delete() }
    }

    private fun apkFile(): File = File(requireNotNull(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)), "syncme-update.apk")

    private fun verify(release: UpdateRelease, activeDownloadId: Long) {
        val file = if (activeDownloadId == RECOVERY_DOWNLOAD) recovery.file(release) else apkFile()
        require(isCandidateNewer(release) && file.length() == release.size)
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        require(digest.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it) } == release.sha256)
        val archive = requireNotNull(context.packageManager.getPackageArchiveInfo(file.path, signatureFlags()))
        val pinnedCertSha256 = if (!BuildConfig.DEBUG && installedPackage.packageName == OFFICIAL_SYNCME_PACKAGE_NAME) {
            OFFICIAL_SYNCME_SIGNING_CERT_SHA256
        } else {
            null
        }
        requireCompatibleUpdate(archive, installedPackage, release.versionCode, pinnedCertSha256)
    }

    @Suppress("DEPRECATION")
    private fun packageInfo(name: String) = context.packageManager.getPackageInfo(name, signatureFlags())

    @Suppress("DEPRECATION")
    private fun signatureFlags() =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    companion object {
        private const val PREFS_NAME = "syncme_updates"
        private const val KEY_ACKNOWLEDGED_PROMPT = "acknowledged_prompt"
        private const val KEY_DOWNLOAD_ID = "download_id"
        private const val KEY_RELEASE = "release"
        private const val KEY_LAST_AUTO_CHECK_MS = "last_auto_check_ms"
        private const val KEY_CACHED_ETAG = "cached_etag"
        private const val KEY_CACHED_RELEASE_JSON = "cached_release_json"
        private const val AUTO_CHECK_MIN_INTERVAL_MS = 6 * 3_600_000L
        private const val RECOVERY_DOWNLOAD = -2L
        @Volatile private var instance: SyncMeUpdater? = null
        fun get(context: Context): SyncMeUpdater = instance ?: synchronized(this) {
            instance ?: SyncMeUpdater(context.applicationContext).also { instance = it }
        }
    }
}
