/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.element.android.features.preferences.impl.updates

import io.element.android.features.preferences.impl.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val DEFAULT_ALLOWED_CDN_REDIRECT_HOSTS = setOf(
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
)

internal fun allowedRedirectHosts(allowedApkPrefix: String = activeAllowedApkPrefix()): Set<String> {
    val prefixHost = runCatching {
        URL(allowedApkPrefix).takeIf { it.protocol.equals("https", ignoreCase = true) }?.host?.lowercase()
    }.getOrNull()?.takeIf { it.isNotBlank() }
    return if (prefixHost != null) DEFAULT_ALLOWED_CDN_REDIRECT_HOSTS + prefixHost else DEFAULT_ALLOWED_CDN_REDIRECT_HOSTS
}

internal fun shouldUseCustomCaForUpdaterUrl(
    url: String,
    customMetadataUrl: String = BuildConfig.SYNCME_UPDATE_METADATA_URL,
    customApkPrefix: String = BuildConfig.SYNCME_UPDATE_APK_PREFIX,
): Boolean {
    val host = runCatching { URL(url).host.lowercase() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false
    if (host == "api.github.com" || host in DEFAULT_ALLOWED_CDN_REDIRECT_HOSTS || host.endsWith(".githubusercontent.com")) {
        return false
    }
    val customHosts = buildSet {
        if (customMetadataUrl.isNotBlank()) {
            runCatching { URL(customMetadataUrl).host.lowercase() }.getOrNull()?.takeIf { it.isNotBlank() }?.let(::add)
        }
        if (customApkPrefix.isNotBlank()) {
            runCatching { URL(customApkPrefix).host.lowercase() }.getOrNull()?.takeIf { it.isNotBlank() }?.let(::add)
        }
    }
    return host in customHosts
}

private fun applyOwnerOnlyDirPermissions(dir: File) {
    runCatching {
        dir.setReadable(false, false)
        dir.setReadable(true, true)
        dir.setWritable(false, false)
        dir.setWritable(true, true)
        dir.setExecutable(false, false)
        dir.setExecutable(true, true)
    }
}

private fun applyOwnerOnlyFilePermissions(file: File) {
    runCatching {
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
    }
}

/** App-owned recovery transfer. Partial files survive process death; only verify() can authorize installation. */
internal class ResumableUpdateDownload(
    private val directory: File,
    private val allowedApkPrefix: String = activeAllowedApkPrefix(),
    private val connect: (String) -> HttpsURLConnection = { url -> URL(url).openConnection() as HttpsURLConnection },
) {
    fun file(release: UpdateRelease): File = File(directory, "${release.sha256}.apk")

    fun cleanupExcept(keepSha256: String? = null) {
        if (!directory.isDirectory) return
        val keepName = keepSha256?.let { "$it.apk" }
        directory.listFiles { f -> f.isFile && (f.name.endsWith(".apk") || f.name.endsWith(".tmp")) && f.name != keepName }
            ?.forEach { runCatching { it.delete() } }
    }

    fun seed(release: UpdateRelease, source: File, downloadedBytes: Long) {
        directory.mkdirs()
        applyOwnerOnlyDirPermissions(directory)
        val target = file(release)
        // DownloadManager may preallocate the full file. Copy only its confirmed byte count.
        if (target.exists() || !source.exists() || downloadedBytes <= 0) return
        source.inputStream().use { input ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(65536)
                var remaining = minOf(downloadedBytes, source.length(), release.size)
                while (remaining > 0) {
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    remaining -= count
                }
                output.fd.sync()
            }
        }
        applyOwnerOnlyFilePermissions(target)
    }

    /**
     * Stages a completed external download into owner-only (0600) internal storage before
     * verification and installation, eliminating the API 24-29 external-storage TOCTOU window.
     */
    fun importCompletedDownload(release: UpdateRelease, externalSource: File): File {
        check(directory.isDirectory || directory.mkdirs())
        applyOwnerOnlyDirPermissions(directory)
        val target = file(release)
        val tmp = File(directory, "${release.sha256}.apk.tmp")
        if (tmp.exists()) tmp.delete()
        try {
            externalSource.inputStream().use { input ->
                FileOutputStream(tmp).use { output ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > release.size) throw IOException("Update exceeds declared size")
                        output.write(buffer, 0, count)
                    }
                    if (total != release.size) throw IOException("Update size mismatch during staging")
                    output.fd.sync()
                }
            }
            applyOwnerOnlyFilePermissions(tmp)
            if (!tmp.renameTo(target)) {
                if (target.exists()) target.delete()
                check(tmp.renameTo(target)) { "Failed to stage update APK into internal storage" }
            }
            applyOwnerOnlyFilePermissions(target)
            return target
        } catch (error: Exception) {
            runCatching { tmp.delete() }
            throw error
        }
    }

    private fun openTransferConnection(initialUrl: String, offset: Long): HttpsURLConnection {
        val permittedHosts = allowedRedirectHosts(allowedApkPrefix)
        var currentUrl = initialUrl
        for (hop in 0..3) {
            val connection = connect(currentUrl)
            var keepOpen = false
            try {
                if (shouldUseCustomCaForUpdaterUrl(currentUrl)) {
                    connection.sslSocketFactory = org.rustls.platformverifier.CustomCaStore.sslSocketFactory()
                }
                connection.connectTimeout = 10000
                connection.readTimeout = 15000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("Cache-Control", "no-cache")
                connection.setRequestProperty("User-Agent", "SyncMe-Android")
                if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    if (hop == 3) throw IOException("Too many update redirects")
                    val location = connection.getHeaderField("Location")
                        ?.takeIf { it.isNotBlank() }
                        ?: throw IOException("Missing update redirect target")
                    val resolved = URL(URL(currentUrl), location)
                    if (!resolved.protocol.equals("https", ignoreCase = true) ||
                        resolved.host.lowercase() !in permittedHosts
                    ) {
                        throw IOException("Disallowed update redirect host or scheme")
                    }
                    currentUrl = resolved.toString()
                    continue
                }
                keepOpen = true
                return connection
            } finally {
                if (!keepOpen) connection.disconnect()
            }
        }
        throw IOException("Too many update redirects")
    }

    suspend fun transfer(release: UpdateRelease, onProgress: (Int) -> Unit) {
        check(directory.isDirectory || directory.mkdirs())
        val target = file(release)
        val offset = target.length().takeIf { it <= release.size } ?: run {
            check(target.delete())
            0L
        }
        if (offset == release.size) return
        val connection = openTransferConnection(release.downloadUrl, offset)
        try {
            val status = connection.responseCode
            val append = status == 206
            if (append) {
                val range = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(connection.getHeaderField("Content-Range").orEmpty())
                    ?: throw IOException("Invalid update content range")
                if (range.groupValues[1].toLongOrNull() != offset || range.groupValues[3].toLongOrNull() != release.size ||
                    range.groupValues[2].toLongOrNull() != release.size - 1) throw IOException("Unexpected update content range")
            } else if (status != 200) {
                throw IOException("Update transfer unavailable")
            }
            val encoding = connection.getHeaderField("Content-Encoding")
            if (encoding != null && !encoding.equals("identity", ignoreCase = true)) throw IOException("Encoded update transfer")
            val expected = if (append) release.size - offset else release.size
            val length = connection.getHeaderField("Content-Length")?.toLongOrNull()
            if (length != null && length != expected) throw IOException("Update size changed")
            // A server that ignores Range returns 200: replace, never append a second APK.
            connection.inputStream.use { input ->
                FileOutputStream(target, append).use { output ->
                    val buffer = ByteArray(65536)
                    var total = if (append) offset else 0L
                    var progress = -1
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (total + count > release.size) throw IOException("Update exceeds declared size")
                        output.write(buffer, 0, count)
                        total += count
                        val percent = (total * 100 / release.size).toInt()
                        if (percent != progress) { progress = percent; onProgress(percent) }
                    }
                    output.fd.sync()
                    if (total != release.size) throw IOException("Update transfer interrupted")
                }
            }
        } finally { connection.disconnect() }
    }
}
