// SPDX-License-Identifier: MIT OR Apache-2.0

package org.rustls.platformverifier

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Before
import org.junit.Test

class CustomCaStoreAndVerifierTest : RobolectricTest() {
    private lateinit var tempDir: File
    private val nowMillis = System.currentTimeMillis()
    private val twentyYearsMs = 20L * 365L * 86_400_000L
    private val fifteenYearsMs = 15L * 365L * 86_400_000L

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("syncme-custom-ca-test").toFile()
        CustomCaStore.clearEvictorsForTesting()
        CustomCaStore.resetForTesting(tempDir)
        CertificateVerifier.resetForTesting()
    }

    @After
    fun tearDown() {
        CustomCaStore.clearEvictorsForTesting()
        CustomCaStore.resetForTesting(null)
        CertificateVerifier.resetForTesting()
        tempDir.deleteRecursively()
    }

    @Test
    fun `persists enable state and certificates and rejects tampered files on reload`() {
        val root = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Persisted Root CA,O=Private",
            subjectKeyPair = TestX509CertificateBuilder.generateRsaKeyPair(2048),
            notAfterMillis = nowMillis + twentyYearsMs,
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )

        var evictions = 0
        val repo = CustomCaRepository(tempDir, onTrustChanged = { evictions += 1 })
        val summary = repo.importCertificates(root.toPem().toByteArray(Charsets.UTF_8), nowMillis)

        assertThat(summary.imported).hasSize(1)
        assertThat(summary.duplicateCount).isEqualTo(0)
        assertThat(repo.config.value.isEnabled).isTrue()
        assertThat(evictions).isEqualTo(1)

        val duplicateSummary = repo.importCertificates(root.certificate.encoded, nowMillis)
        assertThat(duplicateSummary.imported).isEmpty()
        assertThat(duplicateSummary.duplicateCount).isEqualTo(1)

        repo.setEnabled(false)
        assertThat(evictions).isEqualTo(3)

        val reloadedDisabled = CustomCaRepository(tempDir)
        assertThat(reloadedDisabled.config.value.isEnabled).isFalse()
        assertThat(reloadedDisabled.config.value.certificates).hasSize(1)

        // Tamper with stored DER file; reload must ignore it.
        val fp = summary.imported.first().sha256Fingerprint
        val storedFile = File(File(tempDir, "certs"), "$fp.der")
        val bytes = storedFile.readBytes()
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0x01).toByte()
        storedFile.writeBytes(bytes)

        val reloadedTampered = CustomCaRepository(tempDir)
        assertThat(reloadedTampered.config.value.certificates).isEmpty()
        assertThat(reloadedTampered.config.value.isEnabled).isFalse()
    }

    @Test
    fun `verifier toggles trust instantaneously for 20-year root CA and 15-year SAN leaf`() {
        val root = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Twenty Year Root CA",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            notBeforeMillis = nowMillis - 86_400_000L,
            notAfterMillis = nowMillis + twentyYearsMs,
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val leaf = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=chat.private.example",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            issuerDn = "CN=Twenty Year Root CA",
            issuerPrivateKey = root.keyPair.private,
            notBeforeMillis = nowMillis - 86_400_000L,
            notAfterMillis = nowMillis + fifteenYearsMs,
            isCa = false,
            extendedKeyUsageOids = listOf(TestX509CertificateBuilder.EKU_SERVER_AUTH),
            sanDnsNames = listOf("chat.private.example"),
        )
        val otherRoot = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Other Untrusted Root CA",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            isCa = true,
        )
        val otherLeaf = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=chat.private.example",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            issuerDn = "CN=Other Untrusted Root CA",
            issuerPrivateKey = otherRoot.keyPair.private,
            isCa = false,
            extendedKeyUsageOids = listOf(TestX509CertificateBuilder.EKU_SERVER_AUTH),
            sanDnsNames = listOf("chat.private.example"),
        )

        // Not yet imported -> UnknownCert (3)
        assertThat(verifyChain(arrayOf(leaf.certificate.encoded), "chat.private.example")).isEqualTo(3)

        // Import -> enabled automatically -> Ok (0)
        CustomCaStore.importCertificates(root.toPem().toByteArray(Charsets.UTF_8), nowMillis)
        assertThat(verifyChain(arrayOf(leaf.certificate.encoded), "chat.private.example")).isEqualTo(0)

        // Unrelated CA leaf still fails -> UnknownCert (3)
        assertThat(verifyChain(arrayOf(otherLeaf.certificate.encoded), "chat.private.example")).isEqualTo(3)

        // Wrong EKU still fails -> InvalidExtension (6)
        assertThat(
            verifyChain(
                chain = arrayOf(leaf.certificate.encoded),
                serverName = "chat.private.example",
                allowedEkus = arrayOf(TestX509CertificateBuilder.EKU_CLIENT_AUTH),
            ),
        ).isEqualTo(6)

        // Expired leaf still fails -> Expired (2)
        assertThat(
            verifyChain(
                chain = arrayOf(leaf.certificate.encoded),
                serverName = "chat.private.example",
                time = leaf.certificate.notAfter.time + 1_000L,
            ),
        ).isEqualTo(2)

        // Disable toggle -> immediately rejected again -> UnknownCert (3)
        CustomCaStore.setEnabled(false)
        assertThat(verifyChain(arrayOf(leaf.certificate.encoded), "chat.private.example")).isEqualTo(3)

        // Re-enable toggle -> immediately trusted again -> Ok (0)
        CustomCaStore.setEnabled(true)
        assertThat(verifyChain(arrayOf(leaf.certificate.encoded), "chat.private.example")).isEqualTo(0)

        // Remove -> immediately rejected and auto-disabled -> UnknownCert (3)
        val fp = CustomCaStore.config.value.certificates.first().sha256Fingerprint
        CustomCaStore.removeCertificate(fp)
        assertThat(CustomCaStore.config.value.isEnabled).isFalse()
        assertThat(verifyChain(arrayOf(leaf.certificate.encoded), "chat.private.example")).isEqualTo(3)
    }

    @Test
    fun `verifier validates three-tier root intermediate leaf chain`() {
        val root = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Root CA",
            subjectKeyPair = TestX509CertificateBuilder.generateRsaKeyPair(2048),
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val intermediate = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Intermediate CA",
            subjectKeyPair = TestX509CertificateBuilder.generateRsaKeyPair(2048),
            issuerDn = "CN=Root CA",
            issuerPrivateKey = root.keyPair.private,
            isCa = true,
            pathLenConstraint = 0,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val leaf = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=matrix.private.example",
            subjectKeyPair = TestX509CertificateBuilder.generateRsaKeyPair(2048),
            issuerDn = "CN=Intermediate CA",
            issuerPrivateKey = intermediate.keyPair.private,
            isCa = false,
            extendedKeyUsageOids = listOf(TestX509CertificateBuilder.EKU_SERVER_AUTH),
            sanDnsNames = listOf("matrix.private.example"),
        )

        CustomCaStore.importCertificates(root.toPem().toByteArray(Charsets.UTF_8), nowMillis)

        // Missing intermediate fails closed before the intermediate is ever presented.
        assertThat(
            verifyChain(
                chain = arrayOf(leaf.certificate.encoded),
                serverName = "matrix.private.example",
            ),
        ).isEqualTo(3)

        // Full chain [leaf, intermediate] succeeds with only Root CA trusted.
        assertThat(
            verifyChain(
                chain = arrayOf(leaf.certificate.encoded, intermediate.certificate.encoded),
                serverName = "matrix.private.example",
            ),
        ).isEqualTo(0)

        // Disabling and re-enabling rebuilds a fresh trust snapshot without cached intermediates.
        CustomCaStore.setEnabled(false)
        CustomCaStore.setEnabled(true)
        assertThat(
            verifyChain(
                chain = arrayOf(leaf.certificate.encoded),
                serverName = "matrix.private.example",
            ),
        ).isEqualTo(3)
    }

    @Test
    fun `custom CA snapshot automatically expires at runtime without manual reload`() {
        val shortRoot = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Short Lived Root CA",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            notBeforeMillis = nowMillis - 86_400_000L,
            notAfterMillis = nowMillis + 60_000L,
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        var evictions = 0
        val repo = CustomCaRepository(tempDir, onTrustChanged = { evictions += 1 })
        repo.importCertificates(shortRoot.toPem().toByteArray(Charsets.UTF_8), nowMillis)

        assertThat(repo.currentSnapshot(nowMillis)).isNotNull()
        assertThat(repo.currentSnapshot(nowMillis + 61_000L)).isNull()
        assertThat(evictions).isEqualTo(2)
        assertThat(CustomCaStore.compositeTrustManager()).isInstanceOf(javax.net.ssl.X509ExtendedTrustManager::class.java)
    }

    private fun verifyChain(
        chain: Array<ByteArray>,
        serverName: String,
        time: Long = nowMillis,
        allowedEkus: Array<String> = arrayOf(TestX509CertificateBuilder.EKU_SERVER_AUTH),
    ): Int {
        val method = CertificateVerifier::class.java.getDeclaredMethod(
            "verifyCertificateChain",
            Context::class.java,
            String::class.java,
            String::class.java,
            Array<String>::class.java,
            ByteArray::class.java,
            Long::class.javaPrimitiveType,
            Array<ByteArray>::class.java,
        ).apply { isAccessible = true }
        val result = method.invoke(
            null,
            ApplicationProvider.getApplicationContext<Context>(),
            serverName,
            "RSA",
            allowedEkus,
            null,
            time,
            chain,
        )
        return result.javaClass.getDeclaredField("code").apply { isAccessible = true }.getInt(result)
    }
}
