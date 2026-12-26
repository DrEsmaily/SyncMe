// SPDX-License-Identifier: MIT OR Apache-2.0

package org.rustls.platformverifier

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.security.auth.x500.X500Principal

/**
 * Pure-JDK ASN.1 DER X.509v3 certificate generator for unit and TLS integration tests.
 * Uses only standard `java.security` APIs with no external or internal JDK dependencies.
 */
internal object TestX509CertificateBuilder {
    data class GeneratedCertificate(
        val certificate: X509Certificate,
        val keyPair: KeyPair,
    ) {
        fun toPem(label: String = "CERTIFICATE"): String {
            val base64 = Base64.getMimeEncoder(64, "\n".toByteArray(Charsets.US_ASCII))
                .encodeToString(certificate.encoded)
            return "-----BEGIN $label-----\n$base64\n-----END $label-----\n"
        }
    }

    fun generateRsaKeyPair(bits: Int = 2048): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(bits) }.generateKeyPair()

    fun generateEcKeyPair(curve: String = "secp256r1"): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()

    fun buildCertificate(
        subjectDn: String,
        subjectKeyPair: KeyPair,
        issuerDn: String = subjectDn,
        issuerPrivateKey: PrivateKey = subjectKeyPair.private,
        signatureAlgorithm: String = defaultSignatureAlgorithm(issuerPrivateKey),
        serialNumber: BigInteger = BigInteger.valueOf(System.nanoTime() and Long.MAX_VALUE).max(BigInteger.ONE),
        notBeforeMillis: Long = System.currentTimeMillis() - 86_400_000L,
        notAfterMillis: Long = System.currentTimeMillis() + 20L * 365L * 86_400_000L,
        isCa: Boolean = false,
        pathLenConstraint: Int? = null,
        includeBasicConstraints: Boolean = true,
        keyUsageBits: Set<Int>? = null,
        extendedKeyUsageOids: List<String> = emptyList(),
        sanDnsNames: List<String> = emptyList(),
        sanIpAddresses: List<String> = emptyList(),
        corruptSignature: Boolean = false,
    ): GeneratedCertificate {
        val sigAlgId = algorithmIdentifierDer(signatureAlgorithm)
        val extensions = mutableListOf<ByteArray>()

        if (includeBasicConstraints) {
            val bcValue = derSequence(
                buildList {
                    if (isCa) add(derBoolean(true))
                    if (isCa && pathLenConstraint != null) {
                        add(derInteger(BigInteger.valueOf(pathLenConstraint.toLong())))
                    }
                },
            )
            extensions.add(derExtension("2.5.29.19", critical = isCa, value = bcValue))
        }

        if (keyUsageBits != null) {
            extensions.add(derExtension("2.5.29.15", critical = true, value = derKeyUsageBitString(keyUsageBits)))
        }

        if (extendedKeyUsageOids.isNotEmpty()) {
            val ekuSeq = derSequence(extendedKeyUsageOids.map { derOid(it) })
            extensions.add(derExtension("2.5.29.37", critical = false, value = ekuSeq))
        }

        if (sanDnsNames.isNotEmpty() || sanIpAddresses.isNotEmpty()) {
            val entries = buildList {
                sanDnsNames.forEach { dns ->
                    add(derTag(0x82, dns.toByteArray(Charsets.US_ASCII)))
                }
                sanIpAddresses.forEach { ip ->
                    add(derTag(0x87, InetAddress.getByName(ip).address))
                }
            }
            extensions.add(derExtension("2.5.29.17", critical = false, value = derSequence(entries)))
        }

        val tbs = derSequence(
            buildList {
                // Version v3 = [0] EXPLICIT INTEGER 2
                add(derTag(0xA0, derInteger(BigInteger.valueOf(2))))
                add(derInteger(serialNumber))
                add(sigAlgId)
                add(X500Principal(issuerDn).encoded)
                add(derSequence(listOf(derTime(notBeforeMillis), derTime(notAfterMillis))))
                add(X500Principal(subjectDn).encoded)
                add(subjectKeyPair.public.encoded)
                if (extensions.isNotEmpty()) {
                    add(derTag(0xA3, derSequence(extensions)))
                }
            },
        )

        val signer = Signature.getInstance(signatureAlgorithm)
        signer.initSign(issuerPrivateKey)
        signer.update(tbs)
        val sigBytes = signer.sign().copyOf()
        if (corruptSignature && sigBytes.isNotEmpty()) {
            sigBytes[sigBytes.lastIndex] = (sigBytes[sigBytes.lastIndex].toInt() xor 0xFF).toByte()
        }

        val fullDer = derSequence(
            listOf(
                tbs,
                sigAlgId,
                derBitString(sigBytes, unusedBits = 0),
            ),
        )
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(fullDer)) as X509Certificate
        return GeneratedCertificate(certificate = cert, keyPair = subjectKeyPair)
    }

    const val KEY_USAGE_DIGITAL_SIGNATURE = 0
    const val KEY_USAGE_KEY_ENCIPHERMENT = 2
    const val KEY_USAGE_KEY_CERT_SIGN = 5
    const val KEY_USAGE_CRL_SIGN = 6
    const val EKU_SERVER_AUTH = "1.3.6.1.5.5.7.3.1"
    const val EKU_CLIENT_AUTH = "1.3.6.1.5.5.7.3.2"

    private fun defaultSignatureAlgorithm(key: PrivateKey): String = when (key.algorithm.uppercase()) {
        "EC" -> "SHA256withECDSA"
        else -> "SHA256withRSA"
    }

    private fun algorithmIdentifierDer(alg: String): ByteArray = when (alg.uppercase()) {
        "SHA1WITHRSA" -> derSequence(listOf(derOid("1.2.840.113549.1.1.5"), derNull()))
        "SHA256WITHRSA" -> derSequence(listOf(derOid("1.2.840.113549.1.1.11"), derNull()))
        "SHA384WITHRSA" -> derSequence(listOf(derOid("1.2.840.113549.1.1.12"), derNull()))
        "SHA256WITHECDSA" -> derSequence(listOf(derOid("1.2.840.10045.4.3.2")))
        "SHA384WITHECDSA" -> derSequence(listOf(derOid("1.2.840.10045.4.3.3")))
        "SHA1WITHECDSA" -> derSequence(listOf(derOid("1.2.840.10045.4.1")))
        else -> error("Unsupported test signature algorithm: $alg")
    }

    private fun derExtension(oid: String, critical: Boolean, value: ByteArray): ByteArray =
        derSequence(
            buildList {
                add(derOid(oid))
                if (critical) add(derBoolean(true))
                add(derOctetString(value))
            },
        )

    private fun derKeyUsageBitString(bits: Set<Int>): ByteArray {
        val maxBit = bits.maxOrNull() ?: return derBitString(byteArrayOf(0), 0)
        val byteCount = (maxBit / 8) + 1
        val out = ByteArray(byteCount)
        for (bit in bits) {
            out[bit / 8] = (out[bit / 8].toInt() or (1 shl (7 - (bit % 8)))).toByte()
        }
        val unused = (byteCount * 8) - (maxBit + 1)
        return derBitString(out, unused)
    }

    private fun derTime(millis: Long): ByteArray {
        val utc = TimeZone.getTimeZone("UTC")
        val year = SimpleDateFormat("yyyy", Locale.US).apply { timeZone = utc }.format(Date(millis)).toInt()
        return if (year in 1950..2049) {
            val formatted = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }.format(Date(millis))
            derTag(0x17, formatted.toByteArray(Charsets.US_ASCII))
        } else {
            val formatted = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }.format(Date(millis))
            derTag(0x18, formatted.toByteArray(Charsets.US_ASCII))
        }
    }

    private fun derSequence(items: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        items.forEach { out.write(it) }
        return derTag(0x30, out.toByteArray())
    }

    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())

    private fun derBoolean(value: Boolean): ByteArray = derTag(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0x00))

    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

    private fun derOctetString(value: ByteArray): ByteArray = derTag(0x04, value)

    private fun derBitString(bytes: ByteArray, unusedBits: Int): ByteArray {
        val content = ByteArray(bytes.size + 1)
        content[0] = unusedBits.toByte()
        System.arraycopy(bytes, 0, content, 1, bytes.size)
        return derTag(0x03, content)
    }

    private fun derOid(oid: String): ByteArray {
        val parts = oid.split('.').map { it.toInt() }
        val out = ByteArrayOutputStream()
        out.write(parts[0] * 40 + parts[1])
        for (i in 2 until parts.size) {
            var value = parts[i]
            val stack = ArrayDeque<Int>()
            stack.addFirst(value and 0x7F)
            value = value ushr 7
            while (value > 0) {
                stack.addFirst((value and 0x7F) or 0x80)
                value = value ushr 7
            }
            stack.forEach { out.write(it) }
        }
        return derTag(0x06, out.toByteArray())
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        if (len < 128) {
            out.write(len)
        } else {
            val lenBytes = mutableListOf<Byte>()
            var rem = len
            while (rem > 0) {
                lenBytes.add(0, (rem and 0xFF).toByte())
                rem = rem ushr 8
            }
            out.write(0x80 or lenBytes.size)
            lenBytes.forEach { out.write(it.toInt()) }
        }
        out.write(content)
        return out.toByteArray()
    }
}
