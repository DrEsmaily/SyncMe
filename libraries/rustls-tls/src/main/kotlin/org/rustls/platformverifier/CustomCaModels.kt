// SPDX-License-Identifier: MIT OR Apache-2.0

package org.rustls.platformverifier

import java.security.cert.X509Certificate
import kotlinx.collections.immutable.ImmutableList

/**
 * Validated metadata and X.509 certificate representation for a user-trusted private CA certificate.
 */
class CustomCaCertificate(
    val sha256Fingerprint: String,
    val formattedFingerprint: String,
    val subjectDisplayName: String,
    val subjectDn: String,
    val issuerDisplayName: String,
    val issuerDn: String,
    val serialNumberHex: String,
    val notBeforeMillis: Long,
    val notAfterMillis: Long,
    val isRootCa: Boolean,
    val pathLengthConstraint: Int?,
    val keyAlgorithmDescription: String,
    val signatureAlgorithm: String,
    internal val x509Certificate: X509Certificate,
) {
    fun derBytes(): ByteArray = x509Certificate.encoded

    fun isExpiredAt(timeMillis: Long): Boolean = timeMillis > notAfterMillis

    fun isNotYetValidAt(timeMillis: Long): Boolean = timeMillis < notBeforeMillis

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CustomCaCertificate) return false
        return sha256Fingerprint == other.sha256Fingerprint
    }

    override fun hashCode(): Int = sha256Fingerprint.hashCode()
}

/**
 * Immutable snapshot of the opt-in Custom Root CA configuration.
 */
data class CustomCaConfig(
    val isEnabled: Boolean,
    val certificates: ImmutableList<CustomCaCertificate>,
) {
    val hasActiveCustomTrust: Boolean
        get() = isEnabled && certificates.isNotEmpty()
}

/**
 * Summary returned after saving validated CA certificates to disk.
 */
data class CustomCaImportSummary(
    val imported: ImmutableList<CustomCaCertificate>,
    val duplicateCount: Int,
)

/**
 * Typed validation failures raised while parsing or importing user-supplied CA material.
 */
sealed class CustomCaImportException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class EmptyInput : CustomCaImportException("Certificate input is empty.")

    class InputTooLarge : CustomCaImportException("Certificate input exceeds the maximum allowed size.")

    class PrivateKeyRejected : CustomCaImportException("Private keys are not allowed. Import only the public CA certificate.")

    class InvalidCertificateFormat(cause: Throwable? = null) :
        CustomCaImportException("Unrecognized or malformed X.509 certificate data.", cause)

    class NotACaCertificate(val subject: String) :
        CustomCaImportException("Certificate \"$subject\" is not a Certificate Authority (missing X.509v3 CA:TRUE).")

    class MissingKeyCertSignUsage(val subject: String) :
        CustomCaImportException("Certificate \"$subject\" is missing the keyCertSign key usage flag.")

    class CertificateExpired(val subject: String, val expiredAtMillis: Long) :
        CustomCaImportException("Certificate \"$subject\" has expired.")

    class CertificateNotYetValid(val subject: String, val validFromMillis: Long) :
        CustomCaImportException("Certificate \"$subject\" is not yet valid.")

    class WeakCryptography(val subject: String, val detail: String) :
        CustomCaImportException("Certificate \"$subject\" uses weak cryptography ($detail).")

    class InvalidSelfSignature(val subject: String, cause: Throwable? = null) :
        CustomCaImportException("Root CA certificate \"$subject\" failed self-signature verification.", cause)

    class InvalidIssuerSignature(val subject: String, cause: Throwable? = null) :
        CustomCaImportException("CA certificate \"$subject\" failed signature verification against its matching issuer.", cause)

    class TooManyCertificates : CustomCaImportException("Bundle exceeds the maximum number of CA certificates.")
}
