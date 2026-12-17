package com.competitivewords.app

import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.LocalWebHostTls
import com.competitivewords.core.crypto.SelfSignedCertificate
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import java.nio.file.Files
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class LocalWebHostHttpsTest {

    /** Accepts any server certificate and records it, so the test can check the fingerprint itself. */
    private class RecordingTrust : X509TrustManager {
        @Volatile var seen: X509Certificate? = null
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?) { seen = chain[0] }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    @Test
    fun webHostServesHttpsWithAStableCertificate() {
        val dir = Files.createTempDirectory("cw-tls").toFile()
        try {
            LocalWebHostTls.forgetLoaded()
            val tls = LocalWebHostTls.loadOrCreate(dir)
            // The identity survives a restart: reading it back gives the same certificate.
            LocalWebHostTls.forgetLoaded()
            assertEquals(tls.fingerprint, LocalWebHostTls.loadOrCreate(dir).fingerprint)

            val bridge = AppTestFixtures.StubWebHostBridge(
                ruleset = Ruleset.classic(),
                seatsProvider = { listOf(PlayerSeat(0, "host-pk", "Host", PlayerKind.HUMAN)) },
                versionProvider = { 1L }
            )
            val server = LocalWebHostServer({ "<html>secure</html>".toByteArray() }, bridge, tls.sslContext)
            val started = CountDownLatch(1)
            var port = -1
            var urls = emptyList<String>()
            server.start(
                preferredPort = 0,
                bindAddress = InetAddress.getLoopbackAddress(),
                onStarted = { p, u -> port = p; urls = u; started.countDown() }
            )
            assertTrue(started.await(5, TimeUnit.SECONDS))
            try {
                assertEquals(listOf("https://127.0.0.1:$port"), urls)

                val trust = RecordingTrust()
                val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
                val conn = URL("https://127.0.0.1:$port/").openConnection() as HttpsURLConnection
                conn.sslSocketFactory = ctx.socketFactory
                conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
                conn.connectTimeout = 5_000
                conn.readTimeout = 5_000
                assertEquals(200, conn.responseCode)
                assertTrue(conn.inputStream.bufferedReader().readText().contains("secure"))
                conn.disconnect()
                assertEquals(
                    "The browser sees the certificate whose fingerprint the host shows",
                    tls.fingerprint,
                    SelfSignedCertificate.sha256Fingerprint(trust.seen!!.encoded)
                )

                // Plain HTTP to the HTTPS port gets no page.
                Socket(InetAddress.getLoopbackAddress(), port).use { s ->
                    s.soTimeout = 15_000
                    s.getOutputStream().write("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                    val reply = runCatching { s.getInputStream().readBytes() }.getOrDefault(ByteArray(0))
                    if (String(reply, Charsets.ISO_8859_1).contains("secure")) fail("Plain HTTP must not be served")
                }
            } finally {
                server.close()
            }
        } finally {
            LocalWebHostTls.forgetLoaded()
            dir.deleteRecursively()
        }
    }
}
