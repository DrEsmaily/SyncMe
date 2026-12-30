/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import timber.log.Timber

/**
 * Low-level JNI bridge to the vendored TinyASR (`dkaraush/tinyasr`) + TinyLID native library.
 *
 * Loading is guarded so unsupported ABIs (and JVM unit tests) report [isAvailable] = `false`
 * without crashing the app.
 */
object TinyAsrNative {
    val isAvailable: Boolean = runCatching {
        System.loadLibrary("tinyasr_jni")
        nativeVersion() >= 10
    }.onFailure { error ->
        Timber.w(error, "TinyASR native library unavailable on this device/ABI")
    }.getOrDefault(false)

    external fun nativeVersion(): Int

    external fun nativeLoadModels(
        asrPath: String,
        vadPath: String,
        paraPath: String?,
        lidPath: String,
    ): Long

    external fun nativeFreeModels(bundleHandle: Long)

    external fun nativeDetectLanguage(
        bundleHandle: Long,
        pcm16k: FloatArray,
        length: Int,
        candidates: String,
    ): String

    external fun nativeFileNew(
        bundleHandle: Long,
        lang: String,
        beam: Int,
        title: String?,
        description: String?,
        caption: String?,
    ): Long

    external fun nativeFilePush(
        fileHandle: Long,
        pcm16k: FloatArray,
        length: Int,
    )

    external fun nativeFileFinish(fileHandle: Long)

    external fun nativeFileNext(fileHandle: Long): String?

    external fun nativeFileProgress(fileHandle: Long): Float

    external fun nativeFileFree(fileHandle: Long)
}
