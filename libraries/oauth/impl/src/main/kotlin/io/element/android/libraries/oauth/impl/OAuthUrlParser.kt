/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.oauth.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.auth.OAuthRedirectUrlProvider
import io.element.android.libraries.oauth.api.OAuthAction
import java.net.URLDecoder
import timber.log.Timber

fun interface OAuthUrlParser {
    fun parse(url: String): OAuthAction?
}

/**
 * Simple parser for OAuth url interception.
 * TODO Find documentation about the format.
 */
@ContributesBinding(AppScope::class)
class DefaultOAuthUrlParser(
    private val oAuthRedirectUrlProvider: OAuthRedirectUrlProvider,
) : OAuthUrlParser {
    /**
     * Return a [OAuthAction], or null if the url is not an OAuth url.
     * Note:
     * When user press button "Cancel", we get the url:
     * `io.element.android:/?error=access_denied&state=IFF1UETGye2ZA8pO`
     * On success, we get:
     * `io.element.android:/?state=IFF1UETGye2ZA8pO&code=y6X1GZeqA3xxOWcTeShgv8nkgFJXyzWB`
     */
    override fun parse(url: String): OAuthAction? {
        val redirectPrefix = oAuthRedirectUrlProvider.provide()
        if (!url.startsWith(redirectPrefix)) return null
        val query = url.substringAfter('?', missingDelimiterValue = "").substringBefore('#')
        val params = parseQueryParams(query)
        if (params["error"] == "access_denied") return OAuthAction.GoBack()
        if (!params["code"].isNullOrEmpty()) return OAuthAction.Success(url)

        // Other cases are not supported, log an error and return null
        Timber.w("Unsupported OAuth url")
        return null
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eqIndex = pair.indexOf('=')
            if (eqIndex <= 0) continue
            val key = decodeQueryComponent(pair.substring(0, eqIndex))
            val value = decodeQueryComponent(pair.substring(eqIndex + 1))
            if (key !in result) {
                result[key] = value
            }
        }
        return result
    }

    private fun decodeQueryComponent(value: String): String =
        runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)
}
