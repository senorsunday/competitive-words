package com.competitivewords.core

import com.competitivewords.core.crypto.SelfSignedCertificate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory

class SelfSignedCertificateTest {

    private fun parse(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

    @Test
    fun generatedCertificateParsesAndVerifiesWithItsOwnKey() {
        val now = 1_800_000_000_000L
        val gen = SelfSignedCertificate.generate("Competitive Words host", validDays = 3650, nowMs = now)
        val cert = parse(gen.certificateDer)
        cert.verify(cert.publicKey)
        cert.checkValidity(java.util.Date(now))
        assertEquals(3, cert.version)
        assertEquals("CN=Competitive Words host", cert.subjectX500Principal.name)
        assertEquals(cert.subjectX500Principal, cert.issuerX500Principal)
        assertEquals(-1, cert.basicConstraints)
        assertTrue(cert.keyUsage[0])
        assertEquals(listOf("1.3.6.1.5.5.7.3.1"), cert.extendedKeyUsage)
        assertTrue(cert.notAfter.time > now + 3000L * 24 * 60 * 60 * 1000)
        // The key decodes and matches the certificate.
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(gen.privateKeyPkcs8))
        assertEquals("EC", key.algorithm)
        val fp = SelfSignedCertificate.sha256Fingerprint(gen.certificateDer)
        assertTrue(fp, Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}").matches(fp))
    }

    @Test
    fun validityPast2049UsesGeneralizedTime() {
        val gen = SelfSignedCertificate.generate("late", validDays = 40 * 365, nowMs = 1_800_000_000_000L)
        val cert = parse(gen.certificateDer)
        cert.verify(cert.publicKey)
        assertTrue(cert.notAfter.toInstant().atZone(java.time.ZoneOffset.UTC).year >= 2050)
    }

    @Test
    fun tlsHandshakeSucceedsWithTheGeneratedCertificate() {
        val gen = SelfSignedCertificate.generate("Competitive Words host")
        val cert = parse(gen.certificateDer)
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(gen.privateKeyPkcs8))
        val password = CharArray(0)
        val serverStore = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("host", key, password, arrayOf(cert))
        }
        val serverCtx = SSLContext.getInstance("TLS").apply {
            init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).also { it.init(serverStore, password) }.keyManagers, null, null)
        }
        val clientStore = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setCertificateEntry("host", cert)
        }
        val clientCtx = SSLContext.getInstance("TLS").apply {
            init(null, TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).also { it.init(clientStore) }.trustManagers, null)
        }
        val server = serverCtx.serverSocketFactory.createServerSocket(0, 1, InetAddress.getLoopbackAddress()) as SSLServerSocket
        val pool = Executors.newSingleThreadExecutor()
        try {
            val echoed = pool.submit<ByteArray> {
                server.accept().use { s -> val b = s.getInputStream().readNBytes(5); s.getOutputStream().write(b); b }
            }
            (clientCtx.socketFactory.createSocket(InetAddress.getLoopbackAddress(), server.localPort) as SSLSocket).use { c ->
                c.startHandshake()
                assertArrayEquals(gen.certificateDer, c.session.peerCertificates[0].encoded)
                c.getOutputStream().write("hello".toByteArray())
                assertEquals("hello", String(c.getInputStream().readNBytes(5)))
            }
            assertEquals("hello", String(echoed.get(10, TimeUnit.SECONDS)))
        } finally {
            server.close()
            pool.shutdownNow()
        }
    }
}
