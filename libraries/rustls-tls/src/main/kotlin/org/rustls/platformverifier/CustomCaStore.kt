// SPDX-License-Identifier: MIT OR Apache-2.0

package org.rustls.platformverifier

import android.content.Context
import android.net.http.X509TrustManagerExtensions
import androidx.annotation.VisibleForTesting
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.Properties
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * Thread-safe persistent repository for user-imported private CA certificates and their
 * opt-in enable/disable flag. Stored exclusively inside app-private internal storage with
 * owner-only file permissions.
 */
class CustomCaRepository(
    private val baseDir: File,
    private val onTrustChanged: () -> Unit = {},
) {
    private val certsDir = File(baseDir, "certs")
    private val configFile = File(baseDir, "config.properties")
    private val lock = Any()

    @Volatile
    private var activeSnapshot: CustomTrustSnapshot? = null

    private val trustManager = CompositeX509TrustManager { activeSnapshot }

    @Volatile
    private var activeSslSocketFactory: SSLSocketFactory = buildSslSocketFactory(trustManager)

    private val mutableConfig = MutableStateFlow(CustomCaConfig(isEnabled = false, certificates = persistentListOf()))
    val config: StateFlow<CustomCaConfig> = mutableConfig.asStateFlow()

    init {
        synchronized(lock) {
            loadFromDiskLocked(nowMillis = System.currentTimeMillis())
        }
    }

    internal fun currentSnapshot(nowMillis: Long = System.currentTimeMillis()): CustomTrustSnapshot? {
        val current = activeSnapshot ?: return null
        if (nowMillis <= current.earliestNotAfterMillis) return current
        synchronized(lock) {
            val locked = activeSnapshot ?: return null
            if (nowMillis <= locked.earliestNotAfterMillis) return locked
            applySnapshotLocked(mutableConfig.value, nowMillis)
            notifyTrustChanged()
            return activeSnapshot
        }
    }

    fun compositeTrustManager(): CompositeX509TrustManager = trustManager

    fun currentSslSocketFactory(): SSLSocketFactory = activeSslSocketFactory

    fun setEnabled(enabled: Boolean): CustomCaConfig = synchronized(lock) {
        val current = mutableConfig.value
        val nextEnabled = enabled && current.certificates.isNotEmpty()
        if (current.isEnabled == nextEnabled) return current
        val next = current.copy(isEnabled = nextEnabled)
        persistConfigLocked(next)
        applySnapshotLocked(next, System.currentTimeMillis())
        notifyTrustChanged()
        next
    }

    @Throws(CustomCaImportException::class)
    fun previewImport(
        rawBytes: ByteArray,
        nowMillis: Long = System.currentTimeMillis(),
    ): ImmutableList<CustomCaCertificate> = CustomCaParser.parseAndValidate(rawBytes, nowMillis)

    @Throws(CustomCaImportException::class)
    fun importCertificates(
        rawBytes: ByteArray,
        nowMillis: Long = System.currentTimeMillis(),
    ): CustomCaImportSummary = synchronized(lock) {
        val parsed = CustomCaParser.parseAndValidate(rawBytes, nowMillis)
        val current = mutableConfig.value
        val existingValid = current.certificates.filter {
            !it.isExpiredAt(nowMillis) && !it.isNotYetValidAt(nowMillis)
        }
        CustomCaParser.verifyMatchingIssuers(parsed, existingValid + parsed)
        val existingByFp = current.certificates.associateBy { it.sha256Fingerprint }.toMutableMap()
        val newlyImported = ArrayList<CustomCaCertificate>(parsed.size)
        var duplicateCount = 0

        ensureDirLocked(certsDir)
        for (cert in parsed) {
            if (cert.sha256Fingerprint in existingByFp) {
                duplicateCount += 1
            } else {
                writeAtomicOwnerOnly(File(certsDir, "${cert.sha256Fingerprint}.der"), cert.derBytes())
                existingByFp[cert.sha256Fingerprint] = cert
                newlyImported.add(cert)
            }
        }

        val updatedList = existingByFp.values.toImmutableList()
        // Importing a certificate enables custom CA trust automatically so it works immediately.
        val next = CustomCaConfig(isEnabled = updatedList.isNotEmpty(), certificates = updatedList)
        persistConfigLocked(next)
        applySnapshotLocked(next, nowMillis)
        notifyTrustChanged()
        CustomCaImportSummary(
            imported = newlyImported.toImmutableList(),
            duplicateCount = duplicateCount,
        )
    }

    fun removeCertificate(sha256Fingerprint: String): CustomCaConfig = synchronized(lock) {
        val normalized = sha256Fingerprint.lowercase()
        val current = mutableConfig.value
        val updated = current.certificates.filterNot { it.sha256Fingerprint == normalized }.toImmutableList()
        if (updated.size == current.certificates.size) return current
        runCatching { File(certsDir, "$normalized.der").delete() }
        val next = CustomCaConfig(
            isEnabled = current.isEnabled && updated.isNotEmpty(),
            certificates = updated,
        )
        persistConfigLocked(next)
        applySnapshotLocked(next, System.currentTimeMillis())
        notifyTrustChanged()
        next
    }

    fun clearAll(): CustomCaConfig = synchronized(lock) {
        if (certsDir.isDirectory) {
            certsDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
        val next = CustomCaConfig(isEnabled = false, certificates = persistentListOf())
        persistConfigLocked(next)
        applySnapshotLocked(next, System.currentTimeMillis())
        notifyTrustChanged()
        next
    }

    /**
     * Re-evaluates the in-memory trust snapshot at [nowMillis] without modifying disk state.
     */
    @VisibleForTesting
    internal fun refreshSnapshotForTime(nowMillis: Long) = synchronized(lock) {
        applySnapshotLocked(mutableConfig.value, nowMillis)
        notifyTrustChanged()
    }

    private fun loadFromDiskLocked(nowMillis: Long) {
        if (!configFile.isFile) {
            applySnapshotLocked(CustomCaConfig(isEnabled = false, certificates = persistentListOf()), nowMillis)
            return
        }
        val props = Properties()
        try {
            configFile.inputStream().use { props.load(it) }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to read custom CA config; resetting to disabled")
            applySnapshotLocked(CustomCaConfig(isEnabled = false, certificates = persistentListOf()), nowMillis)
            return
        }
        val savedEnabled = props.getProperty(KEY_ENABLED, "false").toBoolean()
        val fingerprints = props.getProperty(KEY_FINGERPRINTS, "")
            .split(',')
            .map { it.trim().lowercase() }
            .filter { SHA256_REGEX.matches(it) }
            .distinct()

        val loadedCerts = ArrayList<CustomCaCertificate>(fingerprints.size)
        for (fp in fingerprints) {
            val file = File(certsDir, "$fp.der")
            if (!file.isFile || file.length() <= 0 || file.length() > CustomCaParser.MAX_IMPORT_BYTES) {
                continue
            }
            val bytes = try {
                file.readBytes()
            } catch (_: Exception) {
                continue
            }
            // Reject any tampered file whose SHA-256 no longer matches its stored fingerprint.
            if (CustomCaParser.sha256Hex(bytes) != fp) {
                Timber.tag(TAG).w("Ignoring tampered custom CA file for fingerprint %s", fp.take(12))
                continue
            }
            val cert = CustomCaParser.parseStoredDer(bytes) ?: continue
            loadedCerts.add(cert)
        }

        val effectiveEnabled = savedEnabled && loadedCerts.isNotEmpty()
        val config = CustomCaConfig(
            isEnabled = effectiveEnabled,
            certificates = loadedCerts.toImmutableList(),
        )
        applySnapshotLocked(config, nowMillis)
    }

    private fun persistConfigLocked(config: CustomCaConfig) {
        ensureDirLocked(baseDir)
        val content = buildString {
            append(KEY_ENABLED).append('=').append(config.isEnabled).append('\n')
            append(KEY_FINGERPRINTS).append('=')
            append(config.certificates.joinToString(",") { it.sha256Fingerprint })
            append('\n')
        }
        writeAtomicOwnerOnly(configFile, content.toByteArray(Charsets.UTF_8))
    }

    private fun applySnapshotLocked(config: CustomCaConfig, nowMillis: Long) {
        val snapshot = if (config.hasActiveCustomTrust) {
            val usableCerts = config.certificates.filter {
                !it.isExpiredAt(nowMillis) && !it.isNotYetValidAt(nowMillis)
            }
            if (usableCerts.isEmpty()) {
                null
            } else {
                buildTrustSnapshot(usableCerts)
            }
        } else {
            null
        }
        activeSnapshot = snapshot
        activeSslSocketFactory = buildSslSocketFactory(trustManager)
        mutableConfig.value = config
    }

    private fun buildTrustSnapshot(certs: List<CustomCaCertificate>): CustomTrustSnapshot? = try {
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            certs.forEach { cert ->
                setCertificateEntry("ca_${cert.sha256Fingerprint}", cert.x509Certificate)
            }
        }
        val tm = createPlatformTrustManager(keyStore) ?: return null
        val extensions = createTrustManagerExtensions(tm, keyStore)
        CustomTrustSnapshot(
            trustManager = tm,
            extensions = extensions,
            acceptedIssuers = certs.map { it.x509Certificate }.toTypedArray(),
            earliestNotAfterMillis = certs.minOf { it.notAfterMillis },
        )
    } catch (e: Exception) {
        Timber.tag(TAG).e(e, "Failed to build custom CA trust snapshot; failing closed")
        null
    }

    private fun notifyTrustChanged() {
        onTrustChanged()
    }

    private fun ensureDirLocked(dir: File) {
        if (!dir.exists()) {
            dir.mkdirs()
        }
        runCatching {
            dir.setReadable(false, false)
            dir.setReadable(true, true)
            dir.setWritable(false, false)
            dir.setWritable(true, true)
            dir.setExecutable(false, false)
            dir.setExecutable(true, true)
        }
    }

    private fun writeAtomicOwnerOnly(target: File, data: ByteArray) {
        val parent = target.parentFile
        if (parent != null) ensureDirLocked(parent)
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(data)
            out.fd.sync()
        }
        runCatching {
            tmp.setReadable(false, false)
            tmp.setReadable(true, true)
            tmp.setWritable(false, false)
            tmp.setWritable(true, true)
        }
        if (!tmp.renameTo(target)) {
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "Failed to persist custom CA file: ${target.name}" }
        }
        runCatching {
            target.setReadable(false, false)
            target.setReadable(true, true)
            target.setWritable(false, false)
            target.setWritable(true, true)
        }
    }

    private fun buildSslSocketFactory(manager: CompositeX509TrustManager): SSLSocketFactory {
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<TrustManager>(manager), null)
        return sslContext.socketFactory
    }

    private companion object {
        const val TAG = "syncme-custom-ca"
        const val KEY_ENABLED = "enabled"
        const val KEY_FINGERPRINTS = "fingerprints"
        val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
    }
}

/**
 * Process-wide coordinator bridging the persisted [CustomCaRepository] into both the
 * JNI `rustls-platform-verifier` path and OkHttp's dynamic TLS configuration.
 */
object CustomCaStore {
    private const val STORAGE_DIR_NAME = "syncme-custom-ca"

    @Volatile
    private var repository: CustomCaRepository? = null
    private val initLock = Any()

    private val connectionEvictors = CopyOnWriteArrayList<() -> Unit>()
    private val mutableConfig = MutableStateFlow(CustomCaConfig(isEnabled = false, certificates = persistentListOf()))
    val config: StateFlow<CustomCaConfig> = mutableConfig.asStateFlow()

    private val sharedCompositeTrustManager = CompositeX509TrustManager { repository?.currentSnapshot() }
    private val defaultSslSocketFactory: SSLSocketFactory by lazy {
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(sharedCompositeTrustManager), null)
        }.socketFactory
    }
    private val sharedSslSocketFactory = DynamicSslSocketFactory {
        repository?.currentSslSocketFactory() ?: defaultSslSocketFactory
    }

    fun initialize(context: Context): CustomCaConfig {
        val repo = repository ?: synchronized(initLock) {
            repository ?: createRepository(File(context.applicationContext.filesDir, STORAGE_DIR_NAME)).also { created ->
                repository = created
                mutableConfig.value = created.config.value
            }
        }
        return repo.config.value
    }

    fun ensureInitialized(context: Context): CustomCaStore {
        initialize(context)
        return this
    }

    fun compositeTrustManager(): CompositeX509TrustManager = sharedCompositeTrustManager

    fun sslSocketFactory(): SSLSocketFactory = sharedSslSocketFactory

    fun registerConnectionEvictor(evictor: () -> Unit) {
        connectionEvictors.add(evictor)
    }

    internal fun currentTrustManagerExtensions(nowMillis: Long = System.currentTimeMillis()): X509TrustManagerExtensions? =
        repository?.currentSnapshot(nowMillis)?.extensions

    fun setEnabled(enabled: Boolean): CustomCaConfig {
        val repo = requireNotNull(repository) { "CustomCaStore must be initialized before changing settings." }
        return repo.setEnabled(enabled).also { mutableConfig.value = it }
    }

    @Throws(CustomCaImportException::class)
    fun previewImport(
        rawBytes: ByteArray,
        nowMillis: Long = System.currentTimeMillis(),
    ): ImmutableList<CustomCaCertificate> = CustomCaParser.parseAndValidate(rawBytes, nowMillis)

    @Throws(CustomCaImportException::class)
    fun importCertificates(
        rawBytes: ByteArray,
        nowMillis: Long = System.currentTimeMillis(),
    ): CustomCaImportSummary {
        val repo = requireNotNull(repository) { "CustomCaStore must be initialized before importing certificates." }
        return repo.importCertificates(rawBytes, nowMillis).also {
            mutableConfig.value = repo.config.value
        }
    }

    fun removeCertificate(sha256Fingerprint: String): CustomCaConfig {
        val repo = requireNotNull(repository) { "CustomCaStore must be initialized before removing certificates." }
        return repo.removeCertificate(sha256Fingerprint).also { mutableConfig.value = it }
    }

    fun clearAll(): CustomCaConfig {
        val repo = requireNotNull(repository) { "CustomCaStore must be initialized before clearing certificates." }
        return repo.clearAll().also { mutableConfig.value = it }
    }

    @VisibleForTesting
    fun resetForTesting(storageDir: File? = null) {
        synchronized(initLock) {
            val created = storageDir?.let { createRepository(it) }
            repository = created
            mutableConfig.value = created?.config?.value
                ?: CustomCaConfig(isEnabled = false, certificates = persistentListOf())
        }
        dispatchEvictors()
    }

    @VisibleForTesting
    fun clearEvictorsForTesting() {
        connectionEvictors.clear()
    }

    private fun createRepository(storageDir: File): CustomCaRepository =
        CustomCaRepository(
            baseDir = storageDir,
            onTrustChanged = ::dispatchEvictors,
        )

    private fun dispatchEvictors() {
        for (evictor in connectionEvictors) {
            runCatching { evictor() }
        }
    }
}
