/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.element.android.features.preferences.impl.updates

import android.content.pm.PackageInfo
import android.content.pm.Signature
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertThrows
import org.junit.Test
import org.robolectric.annotation.Config

@Config(sdk = [26])
@Suppress("DEPRECATION")
class UpdateReleaseTest : RobolectricTest() {
    private val sampleUrl = "${GITHUB_RELEASE_DOWNLOAD_PREFIX}v1.5.5-build287/SyncMe-1.5.5-build287-ARM64.apk"

    private fun githubReleaseJson(
        tag: String = "v1.5.5-build287",
        assetName: String = "SyncMe-1.5.5-build287-ARM64.apk",
        assetUrl: String = sampleUrl,
        digest: String = "sha256:${"a".repeat(64)}",
        size: Long = 73861532L,
        draft: Boolean = false,
        prerelease: Boolean = false,
    ) = JSONObject()
        .put("tag_name", tag)
        .put("draft", draft)
        .put("prerelease", prerelease)
        .put(
            "assets",
            JSONArray()
                .put(JSONObject().put("name", "SHA256SUMS").put("size", 98).put("digest", "sha256:${"b".repeat(64)}").put("browser_download_url", "${GITHUB_RELEASE_DOWNLOAD_PREFIX}v1.5.5-build287/SHA256SUMS"))
                .put(JSONObject().put("name", assetName).put("size", size).put("digest", digest).put("browser_download_url", assetUrl)),
        )

    private fun directManifest() = JSONObject()
        .put("version", "1.5.5")
        .put("versionCode", 202612092L)
        .put("size", 73746021L)
        .put("sha256", "a".repeat(64))
        .put("url", sampleUrl)

    @Test
    fun `GitHub release payload parses signed ARM64 APK metadata and build number`() {
        val release = UpdateRelease.parse(githubReleaseJson().toString())
        assertThat(release.version).isEqualTo("1.5.5")
        assertThat(release.buildNumber).isEqualTo(287)
        assertThat(release.versionCode).isNull()
        assertThat(release.size).isEqualTo(73861532L)
        assertThat(release.sha256).isEqualTo("a".repeat(64))
        assertThat(release.downloadUrl).isEqualTo(sampleUrl)
        assertThat(release.isNewerThan(202611222L, installedBuildNumber = 286, installedVersionName = "1.5.4")).isTrue()
        assertThat(release.isNewerThan(202611222L, installedBuildNumber = 287, installedVersionName = "1.5.5")).isFalse()

        val withBodyCode = UpdateRelease.parse(
            githubReleaseJson().put("body", "Official release\nAPK versionCode: 202612082\n").toString(),
        )
        assertThat(withBodyCode.versionCode).isEqualTo(202612082L)
        // Even if buildNumber is higher, a non-increasing versionCode is rejected before downloading.
        assertThat(withBodyCode.isNewerThan(202612082L, installedBuildNumber = 286, installedVersionName = "1.5.4")).isFalse()

        val withMarkdownCode = UpdateRelease.parse(
            githubReleaseJson().put(
                "body",
                "- **Package identifier:** `io.syncme.app.syncmerelease` (`versionCode` `202612152`, `arm64-v8a`).",
            ).toString(),
        )
        assertThat(withMarkdownCode.versionCode).isEqualTo(202612152L)
    }

    @Test
    fun `draft prerelease unsigned and mismatched-build GitHub releases are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateRelease.parse(githubReleaseJson(draft = true).toString())
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateRelease.parse(githubReleaseJson(prerelease = true).toString())
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateRelease.parse(
                githubReleaseJson(
                    assetName = "SyncMe-1.5.5-build287-ARM64-UNSIGNED.apk",
                    assetUrl = "${GITHUB_RELEASE_DOWNLOAD_PREFIX}v1.5.5-build287/SyncMe-1.5.5-build287-ARM64-UNSIGNED.apk",
                ).toString(),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateRelease.parse(
                githubReleaseJson(
                    tag = "v1.5.5-build288",
                    assetName = "SyncMe-1.5.5-build287-ARM64.apk",
                ).toString(),
            )
        }
    }

    @Test
    fun `direct manifest preserves explicit package versionCode and hash`() {
        val release = UpdateRelease.parse(directManifest().toString())
        assertThat(release.version).isEqualTo("1.5.5")
        assertThat(release.versionCode).isEqualTo(202612092L)
        assertThat(release.size).isEqualTo(73746021L)
        assertThat(release.sha256).isEqualTo("a".repeat(64))
    }

    @Test
    fun `download URL cannot switch repository host path traversal or protocol`() {
        listOf(
            "http://github.com/DrEsmaily/SyncMe/releases/download/v1.5.5/SyncMe.apk",
            "https://github.com/other/repo/releases/download/v1.5.5/SyncMe.apk",
            "https://example.org/SyncMe.apk",
            "$sampleUrl?alternate=true",
            "${GITHUB_RELEASE_DOWNLOAD_PREFIX}../other/SyncMe.apk",
            "${GITHUB_RELEASE_DOWNLOAD_PREFIX}%2e%2e/%2e%2e/other/repo/SyncMe.apk",
            "https://github.com@evil.org/DrEsmaily/SyncMe/releases/download/v1.5.5/SyncMe.apk",
        ).forEach { url ->
            assertThrows(IllegalArgumentException::class.java) {
                UpdateRelease.parse(directManifest().put("url", url).toString())
            }
        }
        // Prefix without trailing slash must not allow authority confusion.
        assertThrows(IllegalArgumentException::class.java) {
            requireAllowedDownloadUrl(
                url = "https://updates.example.com.attacker.tld/SyncMe.apk",
                allowedPrefix = "https://updates.example.com",
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            requireAllowedDownloadUrl(
                url = "https://updates.example.com@attacker.tld/SyncMe.apk",
                allowedPrefix = "https://updates.example.com",
            )
        }
    }

    @Test
    fun `malformed hash zero size oversized file and invalid version are rejected`() {
        listOf("sha256" to "bad", "size" to 0, "size" to 536870913L, "versionCode" to -1, "version" to "<b>new</b>").forEach { (key, value) ->
            assertThrows(IllegalArgumentException::class.java) { UpdateRelease.parse(directManifest().put(key, value).toString()) }
        }
        assertThrows(IllegalArgumentException::class.java) { UpdateRelease.parse(" ".repeat(MAX_RELEASE_METADATA_BYTES + 1)) }
    }

    private fun info(code: Int, name: String = "io.syncme.app.syncmerelease", signer: String = "001122") = PackageInfo().apply {
        packageName = name
        versionCode = code
        signatures = arrayOf(Signature(signer))
    }

    @Test
    fun `newer package signed by the installed signer is accepted with or without predeclared versionCode`() {
        requireCompatibleUpdate(info(2), info(1), 2L)
        requireCompatibleUpdate(info(2), info(1), null)
        val expectedPin = java.security.MessageDigest.getInstance("SHA-256")
            .digest(Signature("001122").toByteArray())
            .joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
        requireCompatibleUpdate(info(2), info(1), 2L, pinnedSigningCertSha256 = expectedPin)
        assertThrows(IllegalArgumentException::class.java) {
            requireCompatibleUpdate(info(2), info(1), 2L, pinnedSigningCertSha256 = OFFICIAL_SYNCME_SIGNING_CERT_SHA256)
        }
    }

    @Test
    fun `different package signer wrong version and downgrade are rejected`() {
        listOf(info(2, name = "other.app"), info(2, signer = "112233"), info(3), info(1)).forEach { archive ->
            assertThrows(IllegalArgumentException::class.java) { requireCompatibleUpdate(archive, info(1), 2L) }
        }
        assertThrows(IllegalArgumentException::class.java) { requireCompatibleUpdate(info(1), info(2), 1L) }
        assertThrows(IllegalArgumentException::class.java) { requireCompatibleUpdate(info(1), info(2), null) }
        assertThrows(IllegalArgumentException::class.java) { requireCompatibleUpdate(info(2).apply { signatures = emptyArray() }, info(1), 2L) }
    }
}
