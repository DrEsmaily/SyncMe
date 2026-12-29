// SPDX-License-Identifier: MIT OR Apache-2.0

package org.rustls.platformverifier

import android.annotation.SuppressLint
import android.net.http.X509TrustManagerExtensions
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertPathBuilder
import java.security.cert.CertPathBuilderException
import java.security.cert.CertStore
import java.security.cert.CertificateException
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.PKIXCertPathBuilderResult
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * Immutable snapshot of an active custom CA trust anchor set.
 */
internal class CustomTrustSnapshot(
    val trustManager: X509TrustManager,
    val extensions: X509TrustManagerExtensions,
    val acceptedIssuers: Array<X509Certificate>,
    val earliestNotAfterMillis: Long,
)

/**
 * Adapts a standard [X509TrustManager] so Android's [X509TrustManagerExtensions] can call the
 * 3-argument hostname-aware method in both Android and JVM/Robolectric unit-test environments.
 */
@SuppressLint("CustomX509TrustManager")
internal class PlatformX509TrustManagerAdapter(
    private val delegate: X509TrustManager,
    private val keyStore: KeyStore?,
) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        delegate.checkClientTrusted(chain, authType)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        delegate.checkServerTrusted(chain, authType)
    }

    @Suppress("unused")
    @Throws(CertificateException::class)
    fun checkServerTrusted(
        chain: Array<X509Certificate>,
        authType: String,
        host: String,
    ): List<X509Certificate> {
        if (chain.isEmpty()) throw CertificateException("Certificate chain is empty")
        val target = chain[0]
        target.checkValidity()
        if (keyStore == null) {
            delegate.checkServerTrusted(chain, authType)
            return chain.toList()
        }
        return try {
            val selector = X509CertSelector().apply { certificate = target }
            val params = PKIXBuilderParameters(keyStore, selector).apply {
                isRevocationEnabled = false
                addCertStore(CertStore.getInstance("Collection", CollectionCertStoreParameters(chain.toList())))
            }
            val result = CertPathBuilder.getInstance("PKIX").build(params)
            val pathCerts = result.certPath.certificates.map { it as X509Certificate }
            val anchorCert = (result as? PKIXCertPathBuilderResult)?.trustAnchor?.trustedCert
            val fullChain = if (anchorCert != null && pathCerts.none { it.encoded.contentEquals(anchorCert.encoded) }) {
                pathCerts + anchorCert
            } else {
                pathCerts
            }
            for (cert in fullChain) {
                cert.checkValidity()
            }
            fullChain
        } catch (e: CertPathBuilderException) {
            throw CertificateException("Failed to build certificate path to custom trust anchor", e)
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.acceptedIssuers
}

internal fun createPlatformTrustManager(keyStore: KeyStore?): X509TrustManager? {
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    factory.init(keyStore)
    return factory.trustManagers.firstOrNull { it is X509TrustManager } as? X509TrustManager
}

internal fun createTrustManagerExtensions(
    trustManager: X509TrustManager,
    keyStore: KeyStore?,
): X509TrustManagerExtensions {
    return try {
        X509TrustManagerExtensions(trustManager)
    } catch (_: IllegalArgumentException) {
        X509TrustManagerExtensions(PlatformX509TrustManagerAdapter(trustManager, keyStore))
    }
}

/**
 * Delegating [X509ExtendedTrustManager] that validates against system CAs first and only consults
 * the currently active custom CA snapshot when system validation rejects the chain.
 */
@SuppressLint("CustomX509TrustManager")
class CompositeX509TrustManager internal constructor(
    private val customSnapshotProvider: () -> CustomTrustSnapshot?,
) : X509ExtendedTrustManager() {
    private val systemTrustManager: X509TrustManager = checkNotNull(createPlatformTrustManager(null)) {
        "System X509TrustManager unavailable"
    }
    private val systemExtensions: X509TrustManagerExtensions =
        createTrustManagerExtensions(systemTrustManager, null)

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        systemTrustManager.checkClientTrusted(chain, authType)
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) {
        val extended = systemTrustManager as? X509ExtendedTrustManager
        if (extended != null) {
            extended.checkClientTrusted(chain, authType, socket)
        } else {
            systemTrustManager.checkClientTrusted(chain, authType)
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) {
        val extended = systemTrustManager as? X509ExtendedTrustManager
        if (extended != null) {
            extended.checkClientTrusted(chain, authType, engine)
        } else {
            systemTrustManager.checkClientTrusted(chain, authType)
        }
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        try {
            systemTrustManager.checkServerTrusted(chain, authType)
        } catch (systemError: CertificateException) {
            val custom = customSnapshotProvider() ?: throw systemError
            // Validate via the 3-arg extensions helper so RSA and ECDSA roots work identically
            // across Android Conscrypt and JVM providers.
            val verified: List<X509Certificate>? = custom.extensions.checkServerTrusted(chain, authType, "")
            if (verified != null) {
                verifyChainValidity(verified)
            } else {
                custom.trustManager.checkServerTrusted(chain, authType)
                verifyChainValidity(chain.asList())
            }
        }
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) {
        try {
            val extended = systemTrustManager as? X509ExtendedTrustManager
            if (extended != null) {
                extended.checkServerTrusted(chain, authType, socket)
            } else {
                systemTrustManager.checkServerTrusted(chain, authType)
            }
        } catch (systemError: CertificateException) {
            val custom = customSnapshotProvider() ?: throw systemError
            val peerHost = (socket as? SSLSocket)?.handshakeSession?.peerHost
                ?: socket.inetAddress?.hostName.orEmpty()
            val verified: List<X509Certificate>? = custom.extensions.checkServerTrusted(chain, authType, peerHost)
            if (verified != null) {
                verifyChainValidity(verified)
            } else {
                val customExtended = custom.trustManager as? X509ExtendedTrustManager
                if (customExtended != null) {
                    customExtended.checkServerTrusted(chain, authType, socket)
                } else {
                    custom.trustManager.checkServerTrusted(chain, authType)
                }
                verifyChainValidity(chain.asList())
            }
        }
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) {
        try {
            val extended = systemTrustManager as? X509ExtendedTrustManager
            if (extended != null) {
                extended.checkServerTrusted(chain, authType, engine)
            } else {
                systemTrustManager.checkServerTrusted(chain, authType)
            }
        } catch (systemError: CertificateException) {
            val custom = customSnapshotProvider() ?: throw systemError
            val peerHost = engine.handshakeSession?.peerHost ?: engine.peerHost.orEmpty()
            val verified: List<X509Certificate>? = custom.extensions.checkServerTrusted(chain, authType, peerHost)
            if (verified != null) {
                verifyChainValidity(verified)
            } else {
                val customExtended = custom.trustManager as? X509ExtendedTrustManager
                if (customExtended != null) {
                    customExtended.checkServerTrusted(chain, authType, engine)
                } else {
                    custom.trustManager.checkServerTrusted(chain, authType)
                }
                verifyChainValidity(chain.asList())
            }
        }
    }

    @Suppress("unused")
    @Throws(CertificateException::class)
    fun checkServerTrusted(
        chain: Array<X509Certificate>,
        authType: String,
        host: String,
    ): List<X509Certificate> {
        return try {
            systemExtensions.checkServerTrusted(chain, authType, host)
        } catch (systemError: CertificateException) {
            val custom = customSnapshotProvider() ?: throw systemError
            val verified: List<X509Certificate>? = custom.extensions.checkServerTrusted(chain, authType, host)
            if (verified != null) {
                verifyChainValidity(verified)
                verified
            } else {
                custom.trustManager.checkServerTrusted(chain, authType)
                verifyChainValidity(chain.asList())
                chain.toList()
            }
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> {
        val systemIssuers = systemTrustManager.acceptedIssuers
        val customIssuers = customSnapshotProvider()?.acceptedIssuers ?: return systemIssuers
        return systemIssuers + customIssuers
    }

    private fun verifyChainValidity(chain: List<X509Certificate>) {
        for (cert in chain) {
            cert.checkValidity()
        }
    }
}

/**
 * [SSLSocketFactory] that delegates every socket creation to the latest hot-reloaded factory.
 */
internal class DynamicSslSocketFactory(
    private val delegateProvider: () -> SSLSocketFactory,
) : SSLSocketFactory() {
    override fun getDefaultCipherSuites(): Array<String> = delegateProvider().defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = delegateProvider().supportedCipherSuites

    @Throws(IOException::class)
    override fun createSocket(): Socket = delegateProvider().createSocket()

    @Throws(IOException::class)
    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
        delegateProvider().createSocket(s, host, port, autoClose)

    @Throws(IOException::class)
    override fun createSocket(host: String, port: Int): Socket =
        delegateProvider().createSocket(host, port)

    @Throws(IOException::class)
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        delegateProvider().createSocket(host, port, localHost, localPort)

    @Throws(IOException::class)
    override fun createSocket(host: InetAddress, port: Int): Socket =
        delegateProvider().createSocket(host, port)

    @Throws(IOException::class)
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        delegateProvider().createSocket(address, port, localAddress, localPort)
}
