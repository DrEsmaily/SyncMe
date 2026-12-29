/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.share.impl

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.IntentCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.share.api.ShareIntentData
import io.element.android.features.share.api.ShareIntentHandler
import io.element.android.features.share.api.UriToShare
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeAny
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeApplication
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeAudio
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeFile
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeImage
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeText
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeVideo
import io.element.android.libraries.di.annotations.ApplicationContext
import java.io.File
import timber.log.Timber

@ContributesBinding(AppScope::class)
class DefaultShareIntentHandler(
    @ApplicationContext private val context: Context,
) : ShareIntentHandler {
    override fun handleIncomingShareIntent(
        intent: Intent,
    ): ShareIntentData? {
        val type = intent.resolveType(context) ?: return null
        val uris = getIncomingUris(intent, type)
        return when {
            uris.isEmpty() && type == MimeTypes.PlainText -> handlePlainText(intent)
            uris.isNotEmpty() ||
                type.isMimeTypeImage() ||
                type.isMimeTypeVideo() ||
                type.isMimeTypeAudio() ||
                type.isMimeTypeApplication() ||
                type.isMimeTypeFile() ||
                type.isMimeTypeText() ||
                type.isMimeTypeAny() -> {
                ShareIntentData.Uris(
                    text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotEmpty() },
                    uris = uris,
                )
            }
            else -> null
        }
    }

    private fun handlePlainText(intent: Intent): ShareIntentData.PlainText? {
        val content = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        return if (content?.isNotEmpty() == true) {
            ShareIntentData.PlainText(content)
        } else {
            null
        }
    }

    /**
     * Use this function to retrieve files which are shared from another application or internally
     * by using android.intent.action.SEND or android.intent.action.SEND_MULTIPLE actions.
     */
    private fun getIncomingUris(intent: Intent, fallbackMimeType: String): List<UriToShare> {
        val uriList = mutableListOf<Uri>()
        if (intent.action == Intent.ACTION_SEND) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?.let { uriList.add(it) }
        } else if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?.let { uriList.addAll(it) }
        }
        return uriList
            .filter { uri ->
                val allowed = isSafeIncomingShareUri(uri)
                if (!allowed) {
                    Timber.w("Rejected unsafe incoming share URI with scheme=%s", uri.scheme)
                }
                allowed
            }
            .map { uri ->
                // The value in fallbackMimeType can be wrong, especially if several uris were received
                // in the same intent (i.e. 'image/*'). We need to check the mime type of each uri.
                val mimeType = context.contentResolver.getType(uri) ?: fallbackMimeType
                UriToShare(
                    uri = uri,
                    mimeType = mimeType,
                )
            }
    }

    private fun isSafeIncomingShareUri(uri: Uri): Boolean = when (uri.scheme) {
        ContentResolver.SCHEME_CONTENT -> {
            val authority = uri.authority ?: return false
            val pkg = context.packageName
            when {
                authority == "$pkg.fileprovider" -> {
                    val path = uri.path ?: return false
                    path.startsWith("/cache/temp/media/") &&
                        !path.contains('\\') &&
                        path.split('/').none { it == ".." || it == "." }
                }
                authority == pkg || authority.startsWith("$pkg.") -> false
                else -> true
            }
        }
        ContentResolver.SCHEME_FILE -> {
            val rawPath = uri.path ?: return false
            val canonical = runCatching { File(rawPath).canonicalPath }.getOrNull() ?: return false
            val blockedRoots = buildList {
                context.applicationInfo.dataDir?.let { add(File(it).canonicalPath) }
                context.filesDir.parentFile?.let { add(it.canonicalPath) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    context.createDeviceProtectedStorageContext().dataDir?.let { add(it.canonicalPath) }
                }
            }.distinct()
            blockedRoots.none { root -> canonical == root || canonical.startsWith("$root${File.separator}") }
        }
        else -> false
    }
}
