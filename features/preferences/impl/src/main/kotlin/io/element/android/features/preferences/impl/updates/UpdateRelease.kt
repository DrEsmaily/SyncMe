/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.element.android.features.preferences.impl.updates

import io.element.android.features.preferences.impl.BuildConfig
import org.json.JSONObject

internal const val GITHUB_LATEST_RELEASE_API = "https://api.github.com/repos/DrEsmaily/SyncMe/releases/latest"
internal const val GITHUB_RELEASE_DOWNLOAD_PREFIX = "https://github.com/DrEsmaily/SyncMe/releases/download/"
internal const val MAX_RELEASE_METADATA_BYTES = 262144
internal const val OFFICIAL_SYNCME_PACKAGE_NAME = "io.syncme.app.syncmerelease"
internal const val OFFICIAL_SYNCME_SIGNING_CERT_SHA256 =
    "244313d363b9b8f7462d63968a800e76c5ec34db44cde66ae74157c51f462249"

internal fun activeUpdateMetadataUrl(): String =
    BuildConfig.SYNCME_UPDATE_METADATA_URL.ifBlank { GITHUB_LATEST_RELEASE_API }

internal fun activeAllowedApkPrefix(): String =
    BuildConfig.SYNCME_UPDATE_APK_PREFIX.ifBlank { GITHUB_RELEASE_DOWNLOAD_PREFIX }

internal fun requireAllowedDownloadUrl(url: String, allowedPrefix: String = activeAllowedApkPrefix()) {
    require(!url.contains('?') && !url.contains('#') && !url.contains('\\') && !url.contains(' ') && !url.contains('%'))
    require(!allowedPrefix.contains('?') && !allowedPrefix.contains('#') && !allowedPrefix.contains('\\') && !allowedPrefix.contains(' ') && !allowedPrefix.contains('%'))
    val prefixUri = java.net.URI(allowedPrefix)
    val urlUri = java.net.URI(url)
    require(prefixUri.scheme.equals("https", ignoreCase = true) && prefixUri.rawUserInfo == null && !prefixUri.host.isNullOrBlank())
    require(urlUri.scheme.equals("https", ignoreCase = true) && urlUri.rawUserInfo == null && !urlUri.host.isNullOrBlank())
    require(urlUri.host.equals(prefixUri.host, ignoreCase = true) && urlUri.port == prefixUri.port)
    val rawPrefixPath = prefixUri.rawPath.orEmpty().ifEmpty { "/" }
    val normalizedPrefixPath = if (rawPrefixPath.endsWith("/")) rawPrefixPath else "$rawPrefixPath/"
    val targetPath = urlUri.rawPath.orEmpty()
    require(targetPath.startsWith(normalizedPrefixPath))
    val segments = targetPath.split('/')
    require(segments.none { it == "." || it == ".." })
    require(targetPath.endsWith(".apk") && !targetPath.endsWith("-UNSIGNED.apk", ignoreCase = true))
}

internal data class UpdateRelease(
    val version: String,
    val versionCode: Long?,
    val size: Long,
    val sha256: String,
    val json: String,
    val downloadUrl: String = "${GITHUB_RELEASE_DOWNLOAD_PREFIX}v$version/SyncMe-$version-ARM64.apk",
    val buildNumber: Int? = null,
) {
    fun isNewerThan(installedVersionCode: Long, installedBuildNumber: Int, installedVersionName: String?): Boolean {
        if (versionCode != null) return versionCode > installedVersionCode
        if (buildNumber != null && installedBuildNumber > 0) return buildNumber > installedBuildNumber
        return compareSemver(version, installedVersionName.orEmpty()) > 0
    }

    companion object {
        private val versionPattern = Regex("[0-9]+(\\.[0-9]+){1,3}")
        private val tagPattern = Regex("^v?([0-9]+(?:\\.[0-9]+){1,3})(?:-build([1-9][0-9]*))?$")
        private val assetBuildPattern = Regex("-build([1-9][0-9]*)(?:-|\\.)")
        private val bodyVersionCodePattern =
            Regex("(?:^|[\\s(])`?(?:APK\\s+)?versionCode`?(?:\\s*[:=]\\s*|\\s+)`?([1-9][0-9]{0,9})`?(?=[\\s),.]|$)", RegexOption.IGNORE_CASE)
        private val sha256Pattern = Regex("[0-9a-f]{64}")

        fun parse(json: String, allowedApkPrefix: String = activeAllowedApkPrefix()): UpdateRelease {
            require(json.length <= MAX_RELEASE_METADATA_BYTES)
            val data = JSONObject(json)
            return if (data.has("assets")) {
                parseGitHubRelease(data, json, allowedApkPrefix)
            } else {
                parseDirectManifest(data, json, allowedApkPrefix)
            }
        }

        private fun parseGitHubRelease(data: JSONObject, rawJson: String, allowedApkPrefix: String): UpdateRelease {
            require(!data.optBoolean("draft", false) && !data.optBoolean("prerelease", false))
            val tagMatch = tagPattern.matchEntire(data.getString("tag_name").trim())
                ?: throw IllegalArgumentException("Unsupported release tag format")
            val version = tagMatch.groupValues[1]
            require(version.matches(versionPattern) && version.length <= 32)
            val tagBuild = tagMatch.groupValues[2].takeIf { it.isNotEmpty() }?.toInt()

            val assets = data.getJSONArray("assets")
            val candidates = mutableListOf<JSONObject>()
            for (index in 0 until assets.length()) {
                val asset = assets.getJSONObject(index)
                val name = asset.optString("name")
                if (name.endsWith(".apk") && !name.endsWith("-UNSIGNED.apk", ignoreCase = true)) {
                    candidates.add(asset)
                }
            }
            val selected = candidates.singleOrNull { it.getString("name").contains("ARM64", ignoreCase = true) }
                ?: candidates.singleOrNull()
                ?: throw IllegalArgumentException("Release must contain one unambiguous signed APK asset")

            val assetName = selected.getString("name")
            val assetBuild = assetBuildPattern.find(assetName)?.groupValues?.get(1)?.toInt()
            if (tagBuild != null && assetBuild != null) {
                require(tagBuild == assetBuild) { "Release tag build and APK filename build must match" }
            }
            val bodyCode = bodyVersionCodePattern.find(data.optString("body", ""))
                ?.groupValues?.get(1)?.toLongOrNull()
                ?.takeIf { it in 1..2_100_000_000L }
            val size = selected.getLong("size")
            val digest = selected.getString("digest").lowercase()
            require(digest.startsWith("sha256:")) { "Release asset must provide a SHA-256 digest" }
            val hash = digest.removePrefix("sha256:")
            val downloadUrl = selected.getString("browser_download_url")
            require(size in 1..536870912L && hash.matches(sha256Pattern))
            requireAllowedDownloadUrl(downloadUrl, allowedApkPrefix)
            return UpdateRelease(
                version = version,
                versionCode = bodyCode,
                size = size,
                sha256 = hash,
                json = rawJson,
                downloadUrl = downloadUrl,
                buildNumber = tagBuild ?: assetBuild,
            )
        }

        private fun parseDirectManifest(data: JSONObject, rawJson: String, allowedApkPrefix: String): UpdateRelease {
            val version = data.getString("version")
            val code = data.getLong("versionCode")
            val size = data.getLong("size")
            val hash = data.getString("sha256").lowercase()
            val downloadUrl = data.getString("url")
            val build = data.optInt("buildNumber", 0).takeIf { it > 0 }
            require(version.matches(versionPattern) && version.length <= 32)
            require(code in 1..2100000000L && size in 1..536870912L && hash.matches(sha256Pattern))
            requireAllowedDownloadUrl(downloadUrl, allowedApkPrefix)
            return UpdateRelease(
                version = version,
                versionCode = code,
                size = size,
                sha256 = hash,
                json = rawJson,
                downloadUrl = downloadUrl,
                buildNumber = build,
            )
        }

        internal fun compareSemver(candidate: String, installed: String): Int {
            val cleanInstalled = installed.substringBefore('-').trim()
            if (!cleanInstalled.matches(versionPattern)) return 0
            val left = candidate.split('.').map { it.toIntOrNull() ?: 0 }
            val right = cleanInstalled.split('.').map { it.toIntOrNull() ?: 0 }
            val maxLen = maxOf(left.size, right.size)
            for (i in 0 until maxLen) {
                val a = left.getOrElse(i) { 0 }
                val b = right.getOrElse(i) { 0 }
                if (a != b) return a.compareTo(b)
            }
            return 0
        }
    }
}

internal enum class UpdateStage { Idle, Checking, Current, Available, Downloading, Paused, Verifying, Ready, CheckFailed, DownloadFailed, InstallFailed }
internal data class UpdateState(val stage: UpdateStage = UpdateStage.Idle, val release: UpdateRelease? = null, val percent: Int? = null, val pauseReason: Int? = null)

@Suppress("DEPRECATION")
internal fun requireCompatibleUpdate(
    archive: android.content.pm.PackageInfo,
    installed: android.content.pm.PackageInfo,
    versionCode: Long? = null,
    pinnedSigningCertSha256: String? = null,
) {
    fun signerDigests(info: android.content.pm.PackageInfo): Set<String> {
        val rawSigners = if (android.os.Build.VERSION.SDK_INT >= 28) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) return emptySet()
            signingInfo.apkContentsSigners
        } else {
            info.signatures
        }.orEmpty()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        return rawSigners.map { sig ->
            digest.reset()
            digest.digest(sig.toByteArray()).joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
        }.toSet()
    }
    val archiveCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(archive)
    val installedCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(installed)
    require(archive.packageName == installed.packageName)
    if (versionCode != null) {
        require(archiveCode == versionCode)
    }
    require(archiveCode > installedCode)
    val archiveSigners = signerDigests(archive)
    val installedSigners = signerDigests(installed)
    require(archiveSigners.isNotEmpty() && archiveSigners == installedSigners)
    if (pinnedSigningCertSha256 != null) {
        require(archiveSigners == setOf(pinnedSigningCertSha256.lowercase(java.util.Locale.ROOT)))
    }
}
