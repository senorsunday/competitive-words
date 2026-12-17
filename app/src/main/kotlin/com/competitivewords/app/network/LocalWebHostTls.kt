package com.competitivewords.app.network

import com.competitivewords.app.data.SecretStorageCipher
import com.competitivewords.core.crypto.SelfSignedCertificate
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * The Local Web Host's HTTPS identity: one self-signed certificate per device, kept so its
 * fingerprint stays the same between games. The private key is stored encrypted with the device's
 * Keystore key, like the other device secrets.
 */
internal class LocalWebHostTls private constructor(
    val sslContext: SSLContext,
    /** SHA-256 of the certificate, as browsers show it in the certificate details. */
    val fingerprint: String
) {
    companion object {
        private const val FILE_NAME = "web_host_tls.json"
        private const val COMMON_NAME = "Competitive Words host"
        // Renew well before expiry so a game never starts on a certificate about to lapse.
        private const val RENEW_BEFORE_MS = 30L * 24 * 60 * 60 * 1000

        private var cached: Pair<String, LocalWebHostTls>? = null

        /** Drops the in-memory copy, so the next call reads the stored file again. */
        internal fun forgetLoaded() = synchronized(this) { cached = null }

        fun loadOrCreate(dir: File): LocalWebHostTls = synchronized(this) {
            val file = File(dir, FILE_NAME)
            // Reuse the loaded identity while its file is still there (a data wipe removes it).
            cached?.let { (path, tls) -> if (path == file.absolutePath && file.isFile) return tls }
            val stored = runCatching { load(file) }.getOrNull()
            val tls = stored ?: run {
                val gen = SelfSignedCertificate.generate(COMMON_NAME)
                save(file, gen)
                build(gen.privateKeyPkcs8, gen.certificateDer)
            }
            cached = file.absolutePath to tls
            tls
        }

        private fun load(file: File): LocalWebHostTls? {
            if (!file.isFile) return null
            val json = SecretStorageCipher.decrypt(file.readText()) ?: return null
            val o = JSONObject(json)
            val key = Base64.getDecoder().decode(o.getString("key"))
            val cert = Base64.getDecoder().decode(o.getString("cert"))
            val x509 = parse(cert)
            if (x509.notAfter.before(Date(System.currentTimeMillis() + RENEW_BEFORE_MS))) return null
            return build(key, cert)
        }

        private fun save(file: File, gen: SelfSignedCertificate.Generated) {
            val o = JSONObject()
                .put("key", Base64.getEncoder().encodeToString(gen.privateKeyPkcs8))
                .put("cert", Base64.getEncoder().encodeToString(gen.certificateDer))
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(SecretStorageCipher.encrypt(o.toString()))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }

        private fun parse(der: ByteArray): X509Certificate =
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

        private fun build(keyPkcs8: ByteArray, certDer: ByteArray): LocalWebHostTls {
            val cert = parse(certDer)
            val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keyPkcs8))
            // Only held in memory; some providers refuse an empty password for a key entry.
            val password = "cw-web-host".toCharArray()
            val store = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("host", key, password, arrayOf(cert))
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(store, password)
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(kmf.keyManagers, null, null)
            return LocalWebHostTls(ctx, SelfSignedCertificate.sha256Fingerprint(certDer))
        }
    }
}
