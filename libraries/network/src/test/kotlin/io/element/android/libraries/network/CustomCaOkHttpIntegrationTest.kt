/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.network

import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import io.element.android.libraries.network.di.NetworkBindingContainer
import io.element.android.libraries.network.interceptors.DynamicHttpLoggingInterceptor
import io.element.android.libraries.network.interceptors.UserAgentInterceptor
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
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
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.security.auth.x500.X500Principal
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.rustls.platformverifier.CustomCaStore

class CustomCaOkHttpIntegrationTest {
    private lateinit var tempDir: java.io.File
    private lateinit var server: HttpsServer
    private lateinit var rootPem: ByteArray
    private var serverPort: Int = 0

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("syncme-okhttp-ca-test").toFile()
        CustomCaStore.clearEvictorsForTesting()
        CustomCaStore.resetForTesting(tempDir)

        val now = System.currentTimeMillis()
        val twentyYearsMs = 20L * 365L * 86_400_000L
        val rootKey = generateEcKeyPair()
        val rootCert = buildCert(
            subjectDn = "CN=SyncMe Private Root CA",
            keyPair = rootKey,
            issuerDn = "CN=SyncMe Private Root CA",
            issuerKey = rootKey.private,
            notBefore = now - 86_400_000L,
            notAfter = now + twentyYearsMs,
            isCa = true,
            sanIp = null,
        )
        rootPem = toPem(rootCert).toByteArray(Charsets.UTF_8)

        val serverKey = generateEcKeyPair()
        val serverCert = buildCert(
            subjectDn = "CN=127.0.0.1",
            keyPair = serverKey,
            issuerDn = "CN=SyncMe Private Root CA",
            issuerKey = rootKey.private,
            notBefore = now - 86_400_000L,
            notAfter = now + twentyYearsMs,
            isCa = false,
            sanIp = "127.0.0.1",
        )

        val password = "test-password".toCharArray()
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, password)
            setKeyEntry("server", serverKey.private, password, arrayOf(serverCert, rootCert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, password)
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, null)
        }

        server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            httpsConfigurator = HttpsConfigurator(sslContext)
            createContext("/health") { exchange ->
                val body = "ok".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }
        serverPort = server.address.port
    }

    @After
    fun tearDown() {
        server.stop(0)
        CustomCaStore.clearEvictorsForTesting()
        CustomCaStore.resetForTesting(null)
        tempDir.deleteRecursively()
    }

    @Test
    fun `okhttp client hot reloads custom CA and evicts keep-alive connections on disable and clear`() {
        val userAgent = mockk<UserAgentInterceptor>(relaxed = true) {
            every { intercept(any()) } answers {
                val chain = firstArg<okhttp3.Interceptor.Chain>()
                chain.proceed(chain.request())
            }
        }
        val logging = mockk<DynamicHttpLoggingInterceptor>(relaxed = true) {
            every { intercept(any()) } answers {
                val chain = firstArg<okhttp3.Interceptor.Chain>()
                chain.proceed(chain.request())
            }
        }
        val client = NetworkBindingContainer.providesOkHttpClient(userAgent, logging)
        val request = Request.Builder().url("https://127.0.0.1:$serverPort/health").build()

        // 1. Untrusted before import
        assertThrows(SSLHandshakeException::class.java) {
            client.newCall(request).execute().close()
        }

        // 2. Immediately trusted on import (auto-enabled, no client rebuild)
        CustomCaStore.importCertificates(rootPem)
        client.newCall(request).execute().use { response ->
            assertThat(response.code).isEqualTo(200)
            assertThat(response.body.string()).isEqualTo("ok")
        }

        // 3. Disabling evicts keep-alive socket immediately so the very next call fails TLS
        CustomCaStore.setEnabled(false)
        assertThrows(SSLHandshakeException::class.java) {
            client.newCall(request).execute().close()
        }

        // 4. Re-enabling works immediately
        CustomCaStore.setEnabled(true)
        client.newCall(request).execute().use { response ->
            assertThat(response.code).isEqualTo(200)
        }

        // 5. Removing all certificates immediately closes keep-alive sockets and fails closed
        CustomCaStore.clearAll()
        assertThrows(SSLHandshakeException::class.java) {
            client.newCall(request).execute().close()
        }
    }

    @Test
    fun `http logging interceptor redacts Authorization header and skips non-debuggable builds`() {
        val prefs = mockk<io.element.android.libraries.preferences.api.store.AppPreferencesStore> {
            every { getTracingLogLevelFlow() } returns kotlinx.coroutines.flow.flowOf(io.element.android.libraries.matrix.api.tracing.LogLevel.TRACE)
        }
        val releaseBuildMeta = mockk<io.element.android.libraries.core.meta.BuildMeta> {
            every { isDebuggable } returns false
        }
        val spyLogging = mockk<okhttp3.logging.HttpLoggingInterceptor>(relaxed = true)
        val interceptor = DynamicHttpLoggingInterceptor(
            appPreferencesStore = prefs,
            loggingInterceptor = spyLogging,
            buildMeta = releaseBuildMeta,
        )
        val chain = mockk<okhttp3.Interceptor.Chain> {
            val req = Request.Builder().url("https://example.org/").header("Authorization", "Bearer secret").build()
            every { request() } returns req
            every { proceed(req) } returns okhttp3.Response.Builder()
                .request(req)
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .build()
        }
        val response = interceptor.intercept(chain)
        assertThat(response.code).isEqualTo(200)
        io.mockk.verify(exactly = 0) { spyLogging.intercept(any()) }

        // Check actual interceptor returned by NetworkBindingContainer
        val realInterceptor = NetworkBindingContainer.providesHttpLoggingInterceptor()
        val headersField = okhttp3.logging.HttpLoggingInterceptor::class.java.getDeclaredField("headersToRedact").apply {
            isAccessible = true
        }
        @Suppress("UNCHECKED_CAST")
        val redacted = headersField.get(realInterceptor) as Set<String>
        assertThat(redacted).contains("Authorization")
        assertThat(redacted).contains("Proxy-Authorization")
        assertThat(redacted).contains("Cookie")
        assertThat(redacted).contains("Set-Cookie")
    }

    private fun generateEcKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun toPem(cert: X509Certificate): String {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray(Charsets.US_ASCII)).encodeToString(cert.encoded)
        return "-----BEGIN CERTIFICATE-----\n$body\n-----END CERTIFICATE-----\n"
    }

    private fun buildCert(
        subjectDn: String,
        keyPair: KeyPair,
        issuerDn: String,
        issuerKey: PrivateKey,
        notBefore: Long,
        notAfter: Long,
        isCa: Boolean,
        sanIp: String?,
    ): X509Certificate {
        val sigAlgId = derSeq(listOf(derOid("1.2.840.10045.4.3.2")))
        val exts = mutableListOf<ByteArray>()
        val bcVal = derSeq(if (isCa) listOf(derBool(true)) else emptyList())
        exts.add(derExt("2.5.29.19", critical = isCa, value = bcVal))
        if (isCa) {
            exts.add(derExt("2.5.29.15", critical = true, value = derBitString(byteArrayOf(0x06), 1)))
        } else {
            exts.add(derExt("2.5.29.37", critical = false, value = derSeq(listOf(derOid("1.3.6.1.5.5.7.3.1")))))
        }
        if (sanIp != null) {
            exts.add(derExt("2.5.29.17", critical = false, value = derSeq(listOf(derTag(0x87, InetAddress.getByName(sanIp).address)))))
        }
        val tbs = derSeq(
            listOf(
                derTag(0xA0, derInt(BigInteger.valueOf(2))),
                derInt(BigInteger.valueOf(System.nanoTime() and Long.MAX_VALUE).max(BigInteger.ONE)),
                sigAlgId,
                X500Principal(issuerDn).encoded,
                derSeq(listOf(derTime(notBefore), derTime(notAfter))),
                X500Principal(subjectDn).encoded,
                keyPair.public.encoded,
                derTag(0xA3, derSeq(exts)),
            ),
        )
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(issuerKey)
            update(tbs)
        }.sign()
        val der = derSeq(listOf(tbs, sigAlgId, derBitString(sig, 0)))
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    private fun derExt(oid: String, critical: Boolean, value: ByteArray): ByteArray =
        derSeq(
            buildList {
                add(derOid(oid))
                if (critical) add(derBool(true))
                add(derTag(0x04, value))
            },
        )

    private fun derTime(millis: Long): ByteArray {
        val utc = TimeZone.getTimeZone("UTC")
        val year = SimpleDateFormat("yyyy", Locale.US).apply { timeZone = utc }.format(Date(millis)).toInt()
        return if (year in 1950..2049) {
            derTag(0x17, SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }.format(Date(millis)).toByteArray(Charsets.US_ASCII))
        } else {
            derTag(0x18, SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }.format(Date(millis)).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun derSeq(items: List<ByteArray>): ByteArray =
        derTag(0x30, ByteArrayOutputStream().apply { items.forEach { write(it) } }.toByteArray())

    private fun derInt(v: BigInteger): ByteArray = derTag(0x02, v.toByteArray())
    private fun derBool(v: Boolean): ByteArray = derTag(0x01, byteArrayOf(if (v) 0xFF.toByte() else 0x00))
    private fun derBitString(bytes: ByteArray, unused: Int): ByteArray =
        derTag(0x03, ByteArray(bytes.size + 1).also { it[0] = unused.toByte(); System.arraycopy(bytes, 0, it, 1, bytes.size) })

    private fun derOid(oid: String): ByteArray {
        val parts = oid.split('.').map { it.toInt() }
        val out = ByteArrayOutputStream()
        out.write(parts[0] * 40 + parts[1])
        for (i in 2 until parts.size) {
            var v = parts[i]
            val stack = ArrayDeque<Int>()
            stack.addFirst(v and 0x7F)
            v = v ushr 7
            while (v > 0) {
                stack.addFirst((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            stack.forEach { out.write(it) }
        }
        return derTag(0x06, out.toByteArray())
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        if (content.size < 128) {
            out.write(content.size)
        } else {
            val bytes = mutableListOf<Byte>()
            var rem = content.size
            while (rem > 0) {
                bytes.add(0, (rem and 0xFF).toByte())
                rem = rem ushr 8
            }
            out.write(0x80 or bytes.size)
            bytes.forEach { out.write(it.toInt()) }
        }
        out.write(content)
        return out.toByteArray()
    }
}
