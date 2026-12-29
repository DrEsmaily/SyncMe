// SPDX-License-Identifier: MIT OR Apache-2.0

package org.rustls.platformverifier

import com.google.common.truth.Truth.assertThat
import java.util.Base64
import org.junit.Assert.assertThrows
import org.junit.Test

class CustomCaParserTest {
    private val nowMillis = System.currentTimeMillis()
    private val twentyYearsMs = 20L * 365L * 86_400_000L

    @Test
    fun `parses 20-year RSA root CA from PEM with preamble comments`() {
        val root = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=HomeLab Root CA,O=SyncMe Private PKI",
            subjectKeyPair = TestX509CertificateBuilder.generateRsaKeyPair(2048),
            notBeforeMillis = nowMillis - 86_400_000L,
            notAfterMillis = nowMillis + twentyYearsMs,
            isCa = true,
            keyUsageBits = setOf(
                TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN,
                TestX509CertificateBuilder.KEY_USAGE_CRL_SIGN,
            ),
        )
        val pem = "# Private server root certificate\n" + root.toPem()

        val parsed = CustomCaParser.parseAndValidate(pem.toByteArray(Charsets.UTF_8), nowMillis)

        assertThat(parsed).hasSize(1)
        val cert = parsed.first()
        assertThat(cert.subjectDisplayName).isEqualTo("HomeLab Root CA")
        assertThat(cert.issuerDisplayName).isEqualTo("HomeLab Root CA")
        assertThat(cert.isRootCa).isTrue()
        assertThat(cert.keyAlgorithmDescription).isEqualTo("RSA-2048")
        assertThat(cert.sha256Fingerprint).hasLength(64)
        assertThat(cert.formattedFingerprint).contains(":")
    }

    @Test
    fun `parses ECDSA P-256 root CA with omitted KeyUsage from binary DER and raw Base64`() {
        val ecRoot = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Private EC Root CA,O=Example Org",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            notBeforeMillis = nowMillis - 86_400_000L,
            notAfterMillis = nowMillis + twentyYearsMs,
            isCa = true,
            keyUsageBits = null,
        )

        val fromDer = CustomCaParser.parseAndValidate(ecRoot.certificate.encoded, nowMillis)
        val rawBase64 = Base64.getEncoder().encodeToString(ecRoot.certificate.encoded)
        val fromBase64 = CustomCaParser.parseAndValidate(rawBase64.toByteArray(Charsets.UTF_8), nowMillis)

        assertThat(fromDer).hasSize(1)
        assertThat(fromBase64).hasSize(1)
        assertThat(fromDer.first().sha256Fingerprint).isEqualTo(fromBase64.first().sha256Fingerprint)
        assertThat(fromDer.first().keyAlgorithmDescription).isEqualTo("ECDSA P-256")
    }

    @Test
    fun `parses multi-CA PEM bundle and deduplicates identical certificates`() {
        val root = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Root CA,O=Private",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val intermediate = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Intermediate CA,O=Private",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            issuerDn = "CN=Root CA,O=Private",
            issuerPrivateKey = root.keyPair.private,
            isCa = true,
            pathLenConstraint = 0,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val bundle = root.toPem() + "\n" + intermediate.toPem() + "\n" + root.toPem()

        val parsed = CustomCaParser.parseAndValidate(bundle.toByteArray(Charsets.UTF_8), nowMillis)

        assertThat(parsed).hasSize(2)
        assertThat(parsed[0].isRootCa).isTrue()
        assertThat(parsed[1].isRootCa).isFalse()
        assertThat(parsed[1].pathLengthConstraint).isEqualTo(0)
    }

    @Test
    fun `rejects private keys immediately`() {
        val fakeKey = "-----BEGIN PRIVATE KEY-----\nMIIBVQIBADANBg==\n-----END PRIVATE KEY-----\n"
        assertThrows(CustomCaImportException.PrivateKeyRejected::class.java) {
            CustomCaParser.parseAndValidate(fakeKey.toByteArray(Charsets.UTF_8), nowMillis)
        }
    }

    @Test
    fun `rejects server leaf certificates missing CA basic constraint`() {
        val leaf = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=chat.private.example",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            isCa = false,
            extendedKeyUsageOids = listOf(TestX509CertificateBuilder.EKU_SERVER_AUTH),
            sanDnsNames = listOf("chat.private.example"),
        )
        assertThrows(CustomCaImportException.NotACaCertificate::class.java) {
            CustomCaParser.parseAndValidate(leaf.certificate.encoded, nowMillis)
        }
    }

    @Test
    fun `rejects CA certificate whose KeyUsage omits keyCertSign`() {
        val invalidCa = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Bad Usage CA",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_DIGITAL_SIGNATURE),
        )
        assertThrows(CustomCaImportException.MissingKeyCertSignUsage::class.java) {
            CustomCaParser.parseAndValidate(invalidCa.certificate.encoded, nowMillis)
        }
    }

    @Test
    fun `rejects expired and not yet valid CA certificates`() {
        val expired = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Expired CA",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            notBeforeMillis = nowMillis - 10 * 86_400_000L,
            notAfterMillis = nowMillis - 1_000L,
            isCa = true,
        )
        val future = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Future CA",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            notBeforeMillis = nowMillis + 86_400_000L,
            notAfterMillis = nowMillis + twentyYearsMs,
            isCa = true,
        )
        assertThrows(CustomCaImportException.CertificateExpired::class.java) {
            CustomCaParser.parseAndValidate(expired.certificate.encoded, nowMillis)
        }
        assertThrows(CustomCaImportException.CertificateNotYetValid::class.java) {
            CustomCaParser.parseAndValidate(future.certificate.encoded, nowMillis)
        }
    }

    @Test
    fun `rejects weak RSA-1024 and SHA-1 CA certificates`() {
        val weakRsa = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Weak RSA CA",
            subjectKeyPair = TestX509CertificateBuilder.generateRsaKeyPair(1024),
            isCa = true,
        )
        val sha1 = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=SHA1 CA",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            signatureAlgorithm = "SHA1withECDSA",
            isCa = true,
        )
        assertThrows(CustomCaImportException.WeakCryptography::class.java) {
            CustomCaParser.parseAndValidate(weakRsa.certificate.encoded, nowMillis)
        }
        assertThrows(CustomCaImportException.WeakCryptography::class.java) {
            CustomCaParser.parseAndValidate(sha1.certificate.encoded, nowMillis)
        }
    }

    @Test
    fun `rejects root CA with corrupted self-signature`() {
        val tampered = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Tampered CA",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            isCa = true,
            corruptSignature = true,
        )
        assertThrows(CustomCaImportException.InvalidSelfSignature::class.java) {
            CustomCaParser.parseAndValidate(tampered.certificate.encoded, nowMillis)
        }
    }

    @Test
    fun `rejects empty and oversized payloads`() {
        assertThrows(CustomCaImportException.EmptyInput::class.java) {
            CustomCaParser.parseAndValidate(ByteArray(0), nowMillis)
        }
        assertThrows(CustomCaImportException.InputTooLarge::class.java) {
            CustomCaParser.parseAndValidate(ByteArray(CustomCaParser.MAX_IMPORT_BYTES + 1), nowMillis)
        }
    }

    @Test
    fun `rejects forged intermediate in bundle when matching issuer is present`() {
        val root = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Root CA,O=Private",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val attackerRoot = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Attacker CA,O=Evil",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val forgedIntermediate = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Forged Intermediate,O=Evil",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            issuerDn = "CN=Root CA,O=Private",
            issuerPrivateKey = attackerRoot.keyPair.private,
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val bundle = root.toPem() + "\n" + forgedIntermediate.toPem()
        assertThrows(CustomCaImportException.InvalidIssuerSignature::class.java) {
            CustomCaParser.parseAndValidate(bundle.toByteArray(Charsets.UTF_8), nowMillis)
        }
    }

    @Test
    fun `allows standalone intermediate CA when issuer is absent from bundle`() {
        val root = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=External Root CA,O=Private",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            isCa = true,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val intermediate = TestX509CertificateBuilder.buildCertificate(
            subjectDn = "CN=Standalone Intermediate CA,O=Private",
            subjectKeyPair = TestX509CertificateBuilder.generateEcKeyPair(),
            issuerDn = "CN=External Root CA,O=Private",
            issuerPrivateKey = root.keyPair.private,
            isCa = true,
            pathLenConstraint = 0,
            keyUsageBits = setOf(TestX509CertificateBuilder.KEY_USAGE_KEY_CERT_SIGN),
        )
        val parsed = CustomCaParser.parseAndValidate(intermediate.toPem().toByteArray(Charsets.UTF_8), nowMillis)
        assertThat(parsed).hasSize(1)
        assertThat(parsed.first().isRootCa).isFalse()
    }
}
