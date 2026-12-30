/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.voiceplayer.impl.transcription

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

data class TinyAsrModelPaths(
    val asrFile: File,
    val vadFile: File,
    val lidFile: File,
    val paraFile: File?,
)

@Serializable
private data class BundledManifest(
    @SerialName("version") val version: String,
    @SerialName("files") val files: List<BundledModelEntry>,
)

@Serializable
private data class BundledModelEntry(
    @SerialName("name") val name: String,
    @SerialName("extractedName") val extractedName: String,
    @SerialName("size") val size: Long,
    @SerialName("sha256") val sha256: String,
    @SerialName("extractedSize") val extractedSize: Long? = null,
)

/**
 * Copies the bundled TinyASR `en-fa` model pack from APK assets into app-private
 * storage (`filesDir/syncme-asr/v1/`) exactly once per manifest version stamp.
 */
@SingleIn(AppScope::class)
@Inject
class TinyAsrModelStore(
    @ApplicationContext private val context: Context,
) {
    private val extractMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun ensureModelsReady(): TinyAsrModelPaths = extractMutex.withLock {
        withContext(Dispatchers.IO) {
            val rawManifest = context.assets.open("$ASSET_DIR/manifest.json").use {
                it.bufferedReader(Charsets.UTF_8).readText()
            }
            val manifest = json.decodeFromString<BundledManifest>(rawManifest)
            val stamp = buildStamp(manifest)

            val targetDir = File(context.filesDir, "$STORAGE_DIR/v${manifest.version}").apply {
                mkdirs()
            }
            val stampFile = File(targetDir, STAMP_FILE_NAME)

            val alreadyReady = stampFile.isFile &&
                stampFile.readText(Charsets.UTF_8).trim() == stamp &&
                manifest.files.all { entry ->
                    val expected = entry.extractedSize
                    File(targetDir, entry.extractedName).let { f ->
                        f.isFile && if (expected != null) f.length() == expected else f.length() > 0L
                    }
                }

            if (!alreadyReady) {
                targetDir.listFiles()?.forEach { existing ->
                    if (existing.name.endsWith(".tmp")) {
                        existing.delete()
                    }
                }
                for (entry in manifest.files) {
                    val dest = File(targetDir, entry.extractedName)
                    val tmp = File(targetDir, "${entry.extractedName}.tmp")
                    context.assets.open("$ASSET_DIR/${entry.extractedName}").use { assetStream ->
                        tmp.outputStream().use { out ->
                            assetStream.copyTo(out, bufferSize = 64 * 1024)
                        }
                    }
                    setOwnerOnlyPermissions(tmp)
                    if (dest.exists() && !dest.delete()) {
                        tmp.delete()
                        error("Failed to replace existing model file: ${dest.name}")
                    }
                    if (!tmp.renameTo(dest)) {
                        tmp.delete()
                        error("Failed to move extracted model file into place: ${dest.name}")
                    }
                }
                stampFile.writeText(stamp, Charsets.UTF_8)
                setOwnerOnlyPermissions(stampFile)
            }

            val byName = manifest.files.associateBy { it.extractedName }
            val asr = File(targetDir, requireNotNull(byName[ASR_FILE]).extractedName)
            val vad = File(targetDir, requireNotNull(byName[VAD_FILE]).extractedName)
            val lid = File(targetDir, requireNotNull(byName[LID_FILE]).extractedName)
            val para = byName[PARA_FILE]?.let { File(targetDir, it.extractedName) }?.takeIf { it.isFile }
            TinyAsrModelPaths(
                asrFile = asr,
                vadFile = vad,
                lidFile = lid,
                paraFile = para,
            )
        }
    }

    private fun buildStamp(manifest: BundledManifest): String =
        manifest.version + ":" + manifest.files.joinToString("|") { "${it.name}=${it.sha256}" }

    private fun setOwnerOnlyPermissions(file: File) {
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
        file.setExecutable(false, false)
    }

    companion object {
        private const val ASSET_DIR = "tinyasr"
        private const val STORAGE_DIR = "syncme-asr"
        private const val STAMP_FILE_NAME = ".manifest-stamp"
        private const val ASR_FILE = "en-fa.tzf"
        private const val VAD_FILE = "silero_vad.onnx"
        private const val LID_FILE = "tinylid.bin"
        private const val PARA_FILE = "tinypar.tpar"
    }
}
