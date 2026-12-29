// SPDX-License-Identifier: MIT OR Apache-2.0

package org.rustls.platformverifier

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.security.auth.x500.X500Principal
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * Parses and strictly validates X.509v3 Root and Intermediate CA certificates supplied as
 * PEM (single or bundle), Base64-encoded DER, or binary DER/PKCS#7.
 *
 * Long-lived private PKI lifetimes (for example 10-20+ years) are supported without restriction.
 */
object CustomCaParser {
    const val MAX_IMPORT_BYTES: Int = 256 * 1024
    const val MAX_BUNDLE_CERTS: Int = 32
    private const val CLOCK_SKEW_TOLERANCE_MS: Long = 5 * 60_000L
    private const val KEY_USAGE_KEY_CERT_SIGN_BIT: Int = 5

    private val privateKeyMarkers = listOf(
        "PRIVATE KEY-----",
        "BEGIN RSA PRIVATE",
        "BEGIN EC PRIVATE",
        "BEGIN DSA PRIVATE",
        "BEGIN OPENSSH PRIVATE",
        "BEGIN ENCRYPTED PRIVATE",
    )

    private val pemBlockRegex = Regex(
        pattern = "-----BEGIN (?:TRUSTED )?CERTIFICATE-----(.*?)-----END (?:TRUSTED )?CERTIFICATE-----",
        options = setOf(RegexOption.DOT_MATCHES_ALL),
    )

    private val weakSignatureOids = setOf(
        "1.2.840.113549.1.1.2", // md2WithRSAEncryption
        "1.2.840.113549.1.1.4", // md5WithRSAEncryption
        "1.2.840.113549.1.1.5", // sha1WithRSAEncryption
        "1.2.840.10045.4.1", // ecdsa-with-SHA1
        "1.2.840.10040.4.3", // id-dsa-with-sha1
    )

    private val certFactory: CertificateFactory
        get() = CertificateFactory.getInstance("X.509")

    /**
     * Parses [rawBytes] and enforces all CA structural, key strength, signature, and validity rules.
     */
    @Throws(CustomCaImportException::class)
    fun parseAndValidate(
        rawBytes: ByteArray,
        nowMillis: Long = System.currentTimeMillis(),
    ): ImmutableList<CustomCaCertificate> = parseInternal(
        rawBytes = rawBytes,
        nowMillis = nowMillis,
        enforceValidityWindow = true,
    )

    /**
     * Loads a previously persisted DER certificate from internal storage.
     *
     * Structural, key-strength, and self-signature checks remain enforced, while already-saved
     * certificates that later expire are still returned so users can inspect and remove them.
     * Active TLS trust still excludes expired anchors and validates leaf expiry.
     */
    internal fun parseStoredDer(derBytes: ByteArray): CustomCaCertificate? = try {
        val parsed = parseInternal(
            rawBytes = derBytes,
            nowMillis = System.currentTimeMillis(),
            enforceValidityWindow = false,
        )
        parsed.singleOrNull()
    } catch (_: CustomCaImportException) {
        null
    }

    private fun parseInternal(
        rawBytes: ByteArray,
        nowMillis: Long,
        enforceValidityWindow: Boolean,
    ): ImmutableList<CustomCaCertificate> {
        if (rawBytes.isEmpty()) throw CustomCaImportException.EmptyInput()
        if (rawBytes.size > MAX_IMPORT_BYTES) throw CustomCaImportException.InputTooLarge()

        val asLatin1 = String(rawBytes, Charsets.ISO_8859_1)
        if (privateKeyMarkers.any { marker -> asLatin1.contains(marker, ignoreCase = true) }) {
            throw CustomCaImportException.PrivateKeyRejected()
        }

        val x509Certs = decodeCertificates(rawBytes, asLatin1)
        if (x509Certs.isEmpty()) throw CustomCaImportException.InvalidCertificateFormat()
        if (x509Certs.size > MAX_BUNDLE_CERTS) throw CustomCaImportException.TooManyCertificates()

        val validated = ArrayList<CustomCaCertificate>(x509Certs.size)
        val seenFingerprints = HashSet<String>(x509Certs.size)
        for (cert in x509Certs) {
            val model = validateAndConvert(cert, nowMillis, enforceValidityWindow)
            if (seenFingerprints.add(model.sha256Fingerprint)) {
                validated.add(model)
            }
        }
        if (enforceValidityWindow) {
            verifyMatchingIssuers(validated, validated)
        }
        return validated.toImmutableList()
    }

    /**
     * For every non-root certificate whose issuer subject matches at least one certificate in
     * [candidates], require that at least one matching issuer cryptographically verifies it.
     */
    internal fun verifyMatchingIssuers(
        certificates: List<CustomCaCertificate>,
        candidates: List<CustomCaCertificate>,
    ) {
        for (cert in certificates) {
            if (cert.isRootCa) continue
            val matchingIssuers = candidates.filter { candidate ->
                candidate.sha256Fingerprint != cert.sha256Fingerprint &&
                    candidate.x509Certificate.subjectX500Principal == cert.x509Certificate.issuerX500Principal
            }
            if (matchingIssuers.isEmpty()) continue
            var lastError: Exception? = null
            val verified = matchingIssuers.any { issuer ->
                try {
                    cert.x509Certificate.verify(issuer.x509Certificate.publicKey)
                    true
                } catch (e: Exception) {
                    lastError = e
                    false
                }
            }
            if (!verified) {
                throw CustomCaImportException.InvalidIssuerSignature(cert.subjectDisplayName, lastError)
            }
        }
    }

    private fun decodeCertificates(rawBytes: ByteArray, asLatin1: String): List<X509Certificate> {
        val factory = certFactory
        val pemMatches = pemBlockRegex.findAll(asLatin1).toList()
        if (pemMatches.isNotEmpty()) {
            val certs = ArrayList<X509Certificate>(pemMatches.size)
            for (match in pemMatches) {
                val base64Body = match.groupValues[1].filterNot { it.isWhitespace() }
                if (base64Body.isEmpty()) {
                    throw CustomCaImportException.InvalidCertificateFormat()
                }
                val der = try {
                    Base64.getDecoder().decode(base64Body)
                } catch (e: IllegalArgumentException) {
                    throw CustomCaImportException.InvalidCertificateFormat(e)
                }
                certs.add(parseSingleDer(factory, der))
            }
            return certs
        }

        // Reject PEM-like input that contained a BEGIN header without a valid certificate block.
        if (asLatin1.contains("-----BEGIN ", ignoreCase = true)) {
            throw CustomCaImportException.InvalidCertificateFormat()
        }

        // Try direct binary DER / PKCS#7 certificate stream first.
        val binaryCerts = try {
            factory.generateCertificates(ByteArrayInputStream(rawBytes))
                .mapNotNull { it as? X509Certificate }
        } catch (_: CertificateException) {
            emptyList()
        }
        if (binaryCerts.isNotEmpty()) {
            return binaryCerts
        }

        // Fallback: raw Base64-encoded DER text without PEM header/footer lines.
        val stripped = asLatin1.filterNot { it.isWhitespace() }
        if (stripped.isNotEmpty() && stripped.all { it.isBase64Char() }) {
            val decoded = try {
                Base64.getDecoder().decode(stripped)
            } catch (e: IllegalArgumentException) {
                throw CustomCaImportException.InvalidCertificateFormat(e)
            }
            val certs = try {
                factory.generateCertificates(ByteArrayInputStream(decoded))
                    .mapNotNull { it as? X509Certificate }
            } catch (e: CertificateException) {
                throw CustomCaImportException.InvalidCertificateFormat(e)
            }
            if (certs.isNotEmpty()) return certs
        }

        throw CustomCaImportException.InvalidCertificateFormat()
    }

    private fun parseSingleDer(factory: CertificateFactory, der: ByteArray): X509Certificate = try {
        factory.generateCertificate(ByteArrayInputStream(der)) as? X509Certificate
            ?: throw CustomCaImportException.InvalidCertificateFormat()
    } catch (e: CertificateException) {
        throw CustomCaImportException.InvalidCertificateFormat(e)
    }

    private fun validateAndConvert(
        cert: X509Certificate,
        nowMillis: Long,
        enforceValidityWindow: Boolean,
    ): CustomCaCertificate {
        val subjectDn = cert.subjectX500Principal.getName(X500Principal.RFC2253)
        val issuerDn = cert.issuerX500Principal.getName(X500Principal.RFC2253)
        val subjectName = extractDisplayName(cert.subjectX500Principal)
        val issuerName = extractDisplayName(cert.issuerX500Principal)

        // Require X.509v3 and BasicConstraints CA:TRUE.
        val basicConstraints = cert.basicConstraints
        if (cert.version < 3 || basicConstraints < 0) {
            throw CustomCaImportException.NotACaCertificate(subjectName)
        }

        // When KeyUsage is present, bit 5 (keyCertSign) must be asserted for a CA certificate.
        // Omitted KeyUsage is allowed because standard OpenSSL v3_ca root configs may omit it.
        val keyUsage = cert.keyUsage
        if (keyUsage != null && (keyUsage.size <= KEY_USAGE_KEY_CERT_SIGN_BIT || !keyUsage[KEY_USAGE_KEY_CERT_SIGN_BIT])) {
            throw CustomCaImportException.MissingKeyCertSignUsage(subjectName)
        }

        if (enforceValidityWindow) {
            val notAfter = cert.notAfter.time
            val notBefore = cert.notBefore.time
            if (nowMillis > notAfter) {
                throw CustomCaImportException.CertificateExpired(subjectName, notAfter)
            }
            if (nowMillis + CLOCK_SKEW_TOLERANCE_MS < notBefore) {
                throw CustomCaImportException.CertificateNotYetValid(subjectName, notBefore)
            }
        }

        // Reject obsolete signature hashes and undersized public keys.
        val sigAlgName = cert.sigAlgName.orEmpty()
        val sigAlgOid = cert.sigAlgOID.orEmpty()
        if (isWeakSignatureAlgorithm(sigAlgName, sigAlgOid)) {
            throw CustomCaImportException.WeakCryptography(subjectName, sigAlgName.ifBlank { sigAlgOid })
        }

        val keyDesc = validateAndDescribePublicKey(cert, subjectName)

        // Verify self-issued Root CA signatures immediately.
        val isRootCa = cert.subjectX500Principal == cert.issuerX500Principal
        if (isRootCa) {
            try {
                cert.verify(cert.publicKey)
            } catch (e: Exception) {
                throw CustomCaImportException.InvalidSelfSignature(subjectName, e)
            }
        }

        val fingerprint = sha256Hex(cert.encoded)
        val formattedFingerprint = fingerprint.uppercase().chunked(2).joinToString(":")
        val pathLength = basicConstraints.takeIf { it != Int.MAX_VALUE }

        return CustomCaCertificate(
            sha256Fingerprint = fingerprint,
            formattedFingerprint = formattedFingerprint,
            subjectDisplayName = subjectName,
            subjectDn = subjectDn,
            issuerDisplayName = issuerName,
            issuerDn = issuerDn,
            serialNumberHex = cert.serialNumber.toString(16).uppercase(),
            notBeforeMillis = cert.notBefore.time,
            notAfterMillis = cert.notAfter.time,
            isRootCa = isRootCa,
            pathLengthConstraint = pathLength,
            keyAlgorithmDescription = keyDesc,
            signatureAlgorithm = sigAlgName.ifBlank { sigAlgOid },
            x509Certificate = cert,
        )
    }

    private fun isWeakSignatureAlgorithm(name: String, oid: String): Boolean {
        if (oid in weakSignatureOids) return true
        val upper = name.uppercase()
        return upper.contains("MD2") ||
            upper.contains("MD5") ||
            upper.contains("SHA1") ||
            upper.contains("SHA-1")
    }

    private fun validateAndDescribePublicKey(cert: X509Certificate, subjectName: String): String {
        return when (val key = cert.publicKey) {
            is RSAPublicKey -> {
                val bits = key.modulus.bitLength()
                if (bits < 2048) {
                    throw CustomCaImportException.WeakCryptography(subjectName, "RSA-$bits")
                }
                "RSA-$bits"
            }
            is ECPublicKey -> {
                val bits = key.params?.order?.bitLength() ?: 0
                if (bits < 224) {
                    throw CustomCaImportException.WeakCryptography(subjectName, "ECDSA-$bits")
                }
                "ECDSA P-$bits"
            }
            else -> {
                val alg = key.algorithm.orEmpty().uppercase()
                if (alg.contains("ED25519") || alg.contains("ED448") || alg == "EDDSA") {
                    key.algorithm
                } else {
                    throw CustomCaImportException.WeakCryptography(subjectName, key.algorithm.ifBlank { "unknown" })
                }
            }
        }
    }

    internal fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hexChars = "0123456789abcdef"
        val out = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }

    internal fun extractDisplayName(principal: X500Principal): String {
        val dn = principal.getName(X500Principal.RFC2253)
        val attributes = parseRfc2253Attributes(dn)
        return attributes["CN"]?.takeIf { it.isNotBlank() }
            ?: attributes["O"]?.takeIf { it.isNotBlank() }
            ?: attributes["OU"]?.takeIf { it.isNotBlank() }
            ?: dn
    }

    private fun parseRfc2253Attributes(dn: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val parts = ArrayList<String>()
        val current = StringBuilder()
        var escaped = false
        var inQuotes = false
        for (ch in dn) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' -> {
                    current.append(ch)
                    escaped = true
                }
                ch == '"' -> {
                    inQuotes = !inQuotes
                    current.append(ch)
                }
                (ch == ',' || ch == '+') && !inQuotes -> {
                    parts.add(current.toString())
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) parts.add(current.toString())
        for (part in parts) {
            val eqIndex = part.indexOf('=')
            if (eqIndex <= 0) continue
            val key = part.substring(0, eqIndex).trim().uppercase()
            val rawValue = part.substring(eqIndex + 1).trim()
            val value = unescapeRfc2253Value(rawValue)
            if (key !in result && value.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    private fun unescapeRfc2253Value(raw: String): String {
        val stripped = if (raw.length >= 2 && raw.startsWith('"') && raw.endsWith('"')) {
            raw.substring(1, raw.length - 1)
        } else {
            raw
        }
        val out = StringBuilder(stripped.length)
        var i = 0
        while (i < stripped.length) {
            val ch = stripped[i]
            if (ch == '\\' && i + 1 < stripped.length) {
                val next = stripped[i + 1]
                out.append(next)
                i += 2
            } else {
                out.append(ch)
                i += 1
            }
        }
        return out.toString().trim()
    }

    private fun Char.isBase64Char(): Boolean =
        this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9' || this == '+' || this == '/' || this == '='
}
